package com.geminiscreentranslator.instant

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.geminiscreentranslator.data.SettingsStore
import com.geminiscreentranslator.data.TargetLanguage
import com.geminiscreentranslator.gemini.Block
import com.geminiscreentranslator.gemini.Box
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class PackState { UNKNOWN, DOWNLOADING, READY, FAILED }

/** Errore con messaggio in italiano già pronto per l'utente. */
class InstantException(message: String) : Exception(message)

/** Riconosce e traduce il testo sul telefono, senza inviare la schermata. */
object InstantTranslator {
    private const val TAG = "ScreenTranslate"
    private const val DOWNLOAD_TIMEOUT_MS = 15 * 60_000L
    private const val ITALIAN = TranslateLanguage.ITALIAN
    private const val ENGLISH = TranslateLanguage.ENGLISH

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val identifier by lazy { LanguageIdentification.getClient() }
    private val translators = mutableMapOf<Pair<String, String>, Translator>()
    private val cache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, String>) = size > 1000
    }
    private val downloading = mutableSetOf<String>()
    /** Una frase in lavorazione e una pronta: di più resterebbero in coda anche dopo uno scorrimento. */
    private val modelGate = Semaphore(2)

    private val pack = MutableStateFlow(PackState.UNKNOWN)
    /** Stato del pacchetto della lingua in cui si traduce, l'unico sempre necessario. */
    val packState = pack.asStateFlow()
    /** Lingua a cui si riferisce [pack]. */
    private var packLanguage: String? = null

    private val target get() = SettingsStore.current.target

    private val arrivals = MutableStateFlow(0)
    /** Aumenta quando finisce di scaricarsi un'altra lingua: i testi lasciati in originale si possono tradurre. */
    val languageArrivals = arrivals.asStateFlow()

    private fun translator(source: String, target: String) = translators.getOrPut(source to target) {
        Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build(),
        )
    }

    /** Scarica il pacchetto se manca e carica i modelli, così la prima traduzione è già rapida. */
    fun prepare() {
        val target = target
        if (packLanguage == target && (pack.value == PackState.DOWNLOADING || pack.value == PackState.READY)) return
        packLanguage = target
        pack.value = PackState.DOWNLOADING
        // Se intanto si sceglie un'altra lingua, lo stato riguarda quella.
        fun finish(state: PackState) {
            if (packLanguage == target) pack.value = state
        }
        scope.launch {
            try {
                if (!isDownloaded(target)) download(target, ENGLISH, target)
                finish(PackState.READY)
            } catch (e: Exception) {
                Log.w(TAG, "Download pacchetto lingua fallito", e)
                finish(PackState.FAILED)
                return@launch
            }
            if (target == ENGLISH) return@launch
            runCatching { translator(ENGLISH, target).translate("Hello").await() }
                .onFailure { Log.w(TAG, "Preriscaldamento fallito", it) }
        }
    }

    /**
     * ML Kit non sempre avvisa a download concluso, e su rete mobile servono minuti:
     * si controlla direttamente se il modello è arrivato.
     */
    private suspend fun download(awaited: String, source: String, target: String) {
        val task = translator(source, target).downloadModelIfNeeded(DownloadConditions.Builder().build())
        val arrived = withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) {
            while (!isDownloaded(awaited)) {
                if (task.isComplete) task.exception?.let { throw it }
                delay(1000)
            }
            true
        }
        if (arrived != true) error("Tempo scaduto")
    }

    /** Se il pacchetto manca lo dice subito, invece di far attendere chi ha chiesto la traduzione. */
    private suspend fun ensurePack() {
        val target = target
        if (packLanguage == target && pack.value == PackState.READY) return
        if (isDownloaded(target)) {
            packLanguage = target
            pack.value = PackState.READY
            return
        }
        prepare()
        throw InstantException("Sto scaricando la lingua: ${TargetLanguage.name(target)} (circa 30 MB, serve Internet). Riprova tra qualche minuto.")
    }

    internal class Paragraph(val area: Area, val pieces: List<PictureFinder.Piece>, val lines: List<String>, val lineHeight: Int) {
        val plain = pieces.filterIsInstance<PictureFinder.Text>().joinToString(" ") { it.text }
    }

    /** Testo riconosciuto in una schermata, non ancora tradotto. */
    class Reading internal constructor(internal val screen: Bitmap, internal val paragraphs: List<Paragraph>) {
        /** Riquadro e altezza di riga di ogni testo. */
        val texts: List<Pair<Area, Int>> get() = paragraphs.map { it.area to it.lineHeight }
    }

    /** Prima metà del lavoro: può partire prima di sapere se la traduzione servirà. */
    suspend fun read(screen: Bitmap, statusBarHeight: Int): Reading = coroutineScope {
        ensurePack()
        val started = SystemClock.elapsedRealtime()
        val colors = async(Dispatchers.Default) {
            IntArray(screen.width * screen.height).also {
                screen.getPixels(it, 0, screen.width, 0, 0, screen.width, screen.height)
            }
        }
        val recognized = recognizer.process(InputImage.fromBitmap(screen, 0)).await()
        val recognizedAt = SystemClock.elapsedRealtime()
        val paragraphs = withContext(Dispatchers.Default) {
            val pictures = PictureFinder(screen.width, screen.height, colors.await())
            recognized.textBlocks.flatMap { block ->
                val lines = block.lines.mapNotNull { line ->
                    line.elements.mapNotNull { element ->
                        element.boundingBox?.let { box ->
                            val area = Area(
                                box.left.coerceIn(0, screen.width - 1), box.top.coerceIn(0, screen.height - 1),
                                box.right.coerceIn(1, screen.width), box.bottom.coerceIn(1, screen.height),
                            )
                            if (area.width > 0 && area.height > 0) Word(element.text, area) else null
                        }
                    }.takeIf { it.isNotEmpty() }?.let(::Line)
                        // Una riga tagliata dal fondo dello schermo si legge male: si traduce quando è intera.
                        ?.takeIf { it.area.bottom < screen.height - 3 }
                }
                val columns = lines.map { line ->
                    ScreenText.splitColumns(line) { from, to -> pictures.hasPicture(from, to, line) }
                }
                val groups = if (columns.all { it.size == 1 }) {
                    ScreenText.paragraphs(lines, screen.width)
                } else {
                    columns.flatten().map { listOf(it) }
                }
                groups
            }.let(ScreenText::rejoin).map { group ->
                val pieces = group.flatMap(pictures::split)
                val drawn = pieces.filterIsInstance<PictureFinder.Picture>().map { it.area }
                Paragraph((group.map { it.area } + drawn).reduce(Area::union), pieces, group.map { it.text }, group.maxOf { it.area.height })
            }.filter { it.area.top >= statusBarHeight && ScreenText.isTranslatable(it.plain) }
        }
        Log.i(TAG, "Lettura: OCR ${recognizedAt - started} ms, analisi ${SystemClock.elapsedRealtime() - recognizedAt} ms")
        Reading(screen, paragraphs)
    }

    suspend fun translate(screen: Bitmap, statusBarHeight: Int, onBlocks: suspend (List<Block>) -> Unit): String? =
        translate(read(screen, statusBarHeight), onBlocks = onBlocks)

    /**
     * [skip]: zone da non tradurre. [onBlocks] riceve i testi appena pronti, una chiamata alla volta,
     * mentre i successivi sono già in traduzione. Restituisce un avviso per l'utente, se serve.
     */
    suspend fun translate(
        reading: Reading,
        skip: (area: Area, lineHeight: Int) -> Boolean = { _, _ -> false },
        onBlocks: suspend (List<Block>) -> Unit,
    ): String? {
        val paragraphs = reading.paragraphs.filterNot { skip(it.area, it.lineHeight) }
        if (paragraphs.isEmpty()) return null

        val target = target
        val screenLanguage = languageOf(reading.paragraphs.joinToString("\n") { it.plain }, ENGLISH, target)
        var missing: String? = null
        suspend fun process(paragraph: Paragraph): Block? {
            // "Post" o "Chat" sono uguali in italiano: il glossario vale solo se lo schermo non lo è già.
            val source = when {
                target == ITALIAN && screenLanguage != ITALIAN && InterfaceGlossary.find(paragraph.plain) != null -> ENGLISH
                else -> languageOf(paragraph.plain, screenLanguage, target)
            }
            if (source == target) return null
            if (source != ENGLISH && !isDownloaded(source)) {
                downloadInBackground(source, target)
                missing = source
                return null
            }
            return translate(paragraph, source, target, reading.screen)
        }
        coroutineScope {
            val ready = Channel<Block?>(Channel.UNLIMITED)
            for (paragraph in paragraphs) launch { ready.send(process(paragraph)) }
            var left = paragraphs.size
            while (left > 0) {
                // Ciò che è già in memoria arriva tutto insieme e si mostra in un colpo solo.
                val batch = mutableListOf(ready.receive())
                while (true) {
                    // Anche un testo senza traduzione (null) va contato, altrimenti l'attesa non finisce più.
                    val next = ready.tryReceive()
                    if (!next.isSuccess) break
                    batch += next.getOrNull()
                }
                left -= batch.size
                batch.filterNotNull().takeIf { it.isNotEmpty() }?.let { onBlocks(it) }
            }
        }
        return missing?.let {
            "Scarico la lingua: ${TargetLanguage.name(it)} (circa 30 MB)."
        }
    }

    private suspend fun languages(text: String): List<Pair<String, Float>> =
        identifier.identifyPossibleLanguages(text).await().mapNotNull { found ->
            TranslateLanguage.fromLanguageTag(found.languageTag)?.let { it to found.confidence }
        }

    private suspend fun languageOf(text: String, fallback: String, target: String): String =
        LanguageChoice.choose(text, languages(text), fallback, target)

    /** L'inglese è già compreso nel traduttore. */
    private suspend fun isDownloaded(language: String): Boolean = language == ENGLISH ||
        RemoteModelManager.getInstance().isModelDownloaded(TranslateRemoteModel.Builder(language).build()).await()

    private fun downloadInBackground(language: String, target: String) {
        if (!downloading.add(language)) return
        scope.launch {
            try {
                download(language, language, target)
                Log.i(TAG, "Lingua $language pronta")
                arrivals.value++
            } catch (e: Exception) {
                Log.w(TAG, "Download lingua $language fallito", e)
            } finally {
                downloading -= language
            }
        }
    }

    /** Le parti di testo tra un'emoji e l'altra si traducono separatamente, così le emoji restano al loro posto. */
    private suspend fun translate(paragraph: Paragraph, language: String, target: String, screen: Bitmap): Block? {
        val output = StringBuilder()
        val pictures = mutableListOf<Box>()
        val pending = mutableListOf<String>()
        suspend fun flush() {
            if (pending.isEmpty()) return
            val source = pending.joinToString(" ")
            pending.clear()
            if (output.isNotEmpty()) output.append(' ')
            output.append(
                when {
                    source.none { it.isLetter() } -> source
                    else -> InterfaceGlossary.find(source).takeIf { language == ENGLISH && target == ITALIAN }
                        ?: translateText(source, language, target)
                },
            )
        }
        for (piece in paragraph.pieces) {
            when (piece) {
                is PictureFinder.Text -> if (ScreenText.isVerbatim(piece.text)) {
                    flush()
                    if (output.isNotEmpty()) output.append(' ')
                    output.append(piece.text)
                } else {
                    pending += piece.text
                }
                is PictureFinder.Picture -> {
                    flush()
                    if (output.isNotEmpty()) output.append(' ')
                    output.append(Block.PICTURE)
                    pictures += toBox(piece.area, screen)
                }
            }
        }
        flush()
        val block = Block(output.toString(), toBox(paragraph.area, screen), pictures, paragraph.lines)
        return block.takeUnless { it.plainText.isEmpty() || it.plainText.equals(paragraph.plain, ignoreCase = true) }
    }

    /** Scorrendo ricompaiono spesso gli stessi testi: tradurli una volta sola rende la risposta quasi istantanea. */
    private suspend fun translateText(source: String, language: String, target: String): String {
        val key = "$language>$target:$source"
        cache[key]?.let { return it }
        return modelGate.withPermit {
            // Se nel frattempo si scorre, la frase già iniziata si completa e resta in memoria.
            cache[key] ?: scope.async {
                translator(language, target).translate(source).await().trim().also { cache[key] = it }
            }.await()
        }
    }

    private fun toBox(area: Area, screen: Bitmap): Box {
        val left = area.left * 1000 / screen.width
        val top = area.top * 1000 / screen.height
        return Box(
            left, top,
            ((area.right * 1000 + screen.width - 1) / screen.width).coerceIn(left + 1, 1000),
            ((area.bottom * 1000 + screen.height - 1) / screen.height).coerceIn(top + 1, 1000),
        )
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
        addOnCompleteListener { task ->
            if (!continuation.isActive) return@addOnCompleteListener
            val error = task.exception
            when {
                error != null -> continuation.resumeWithException(error)
                task.isCanceled -> continuation.cancel()
                else -> continuation.resume(task.result)
            }
        }
    }
}
