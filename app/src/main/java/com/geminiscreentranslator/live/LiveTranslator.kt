package com.geminiscreentranslator.live

import android.content.Context
import android.graphics.Bitmap
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.geminiscreentranslator.data.SettingsStore
import com.geminiscreentranslator.instant.Area
import com.geminiscreentranslator.instant.InstantTranslator
import com.geminiscreentranslator.overlay.FloatingButton
import com.geminiscreentranslator.overlay.Patch
import com.geminiscreentranslator.overlay.ScreenRenderer
import com.geminiscreentranslator.service.CaptureException
import com.geminiscreentranslator.service.ScreenCapturer
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Traduzione continua. Le traduzioni già fatte seguono la pagina: dopo uno scorrimento si
 * ritrova il loro testo originale e le si sposta lì, poi si traduce solo ciò che è nuovo.
 * Si nascondono unicamente mentre la pagina si muove; a pagina ferma restano sempre visibili.
 */
class LiveTranslator(
    private val context: Context,
    private val capturer: ScreenCapturer,
    private val statusBarHeight: Int,
    private val button: FloatingButton,
    private val onNotice: (String) -> Unit,
) {
    private enum class Event { SCROLL, PARTIAL, RESIZED }

    /** Traduzione visibile. */
    private class Shown(val patch: Patch, val fingerprint: Fingerprint, val since: Long) {
        /** Punti controllati per accorgersi che sotto qualcosa si è mosso, e il loro aspetto a riposo. */
        var points = IntArray(0)
        var seen: IntArray? = null
        var alteredTicks = 0
    }

    /** Lettura avviata appena la pagina sembra ferma, senza aspettare di esserne certi. */
    private class Draft(val pixels: Pixels, val reading: Deferred<InstantTranslator.Reading>)

    private val overlay = LiveOverlay(context)
    private val power = context.getSystemService(PowerManager::class.java)
    private val shown = mutableListOf<Shown>()
    /** Zone in cui il contenuto cambia di continuo sotto la traduzione: si lasciano in originale. */
    private val unstable = mutableListOf<Area>()
    private var restless = BooleanArray(MotionDetector.BANDS)
    private var lastNotice: String? = null
    private var draft: Draft? = null
    private var target = SettingsStore.current.target
    private var seenArrivals = InstantTranslator.languageArrivals.value
    private val scrollbarWidth = (10 * context.resources.displayMetrics.density).toInt()

    suspend fun run() = coroutineScope {
        overlay.attach()
        button.bringToFront()
        try {
            while (true) {
                // Un nuovo flusso solo all'avvio e quando lo schermo ruota.
                capturer.openStream().use { stream ->
                    try {
                        if (!stream.awaitFirst()) throw CaptureException("Cattura dello schermo non riuscita. Riprova.")
                        follow(stream, this@coroutineScope)
                    } finally {
                        capturer.detach()
                    }
                }
                shown.clear()
                refreshOverlay()
            }
        } finally {
            button.setHiddenForCapture(false)
            overlay.detach()
        }
    }

    private suspend fun follow(stream: FrameStream, scope: CoroutineScope) {
        var clean = captureClean(stream, scope) ?: return
        while (true) {
            val base = grid(stream) ?: return
            val current = clean
            val event = coroutineScope {
                val work = launch { translateNew(current) }
                watch(stream, base, work).also { work.cancel() }
            }
            clean = when (event) {
                Event.RESIZED -> return
                Event.SCROLL -> captureClean(stream, scope) ?: return
                Event.PARTIAL -> withContext(Dispatchers.Default) { captureUnderneath(stream, current) } ?: return
            }
        }
    }

    // --- Cattura -------------------------------------------------------------------------------

    /** Pagina in movimento: nasconde tutto, attende che si fermi e rimette le traduzioni al nuovo posto. */
    private suspend fun captureClean(stream: FrameStream, scope: CoroutineScope): Pixels? {
        overlay.setVisible(false)
        button.setHiddenForCapture(true)
        unstable.clear()
        restless = awaitStill(stream, scope) ?: return null
        val pixels = withContext(Dispatchers.Default) { stream.pixels() } ?: return null
        button.setHiddenForCapture(false)
        val before = shown.toList()
        val moved = withContext(Dispatchers.Default) { reposition(before, pixels) }
        shown.clear()
        shown += moved
        refreshOverlay()
        overlay.setVisible(true)
        if (before.isNotEmpty()) Log.i(TAG, "Continua: spostate ${moved.size} traduzioni su ${before.size}")
        return pixels
    }

    private fun reposition(before: List<Shown>, pixels: Pixels): List<Shown> {
        val shifts = mutableListOf<Int>()
        val placed = mutableListOf<Area>()
        val now = SystemClock.elapsedRealtime()
        // I testi grandi sono i più riconoscibili: indicano lo spostamento anche per i pulsanti uguali tra loro.
        return before.sortedByDescending { it.patch.text.width * it.patch.text.height }.mapNotNull { item ->
            val usual = shifts.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            val shift = item.fingerprint.findShift(pixels, statusBarHeight, listOfNotNull(usual, 0)) { candidate ->
                placed.none { overlap(item.patch.text.movedBy(candidate), it) > 0.1f }
            } ?: return@mapNotNull null
            shifts += shift
            placed += item.patch.text.movedBy(shift)
            if (item.patch.area.top + shift < 0 || item.patch.area.bottom + shift > pixels.height) return@mapNotNull null
            val patch = item.patch.movedBy(shift) { copy(pixels, it) }
            Shown(patch, item.fingerprint.movedBy(shift), now)
        }
    }

    /** Pagina ferma ma cambiata in parte: ricostruisce ciò che sta sotto le traduzioni senza nasconderle. */
    private fun captureUnderneath(stream: FrameStream, previous: Pixels): Pixels? {
        val pixels = stream.pixels() ?: return null
        if (pixels.width != previous.width || pixels.height != previous.height) return null
        for (item in shown.toList()) {
            val area = item.patch.area
            for (row in 0 until area.height) {
                item.patch.source.copyInto(
                    pixels.colors, (area.top + row) * pixels.width + area.left, row * area.width, (row + 1) * area.width,
                )
            }
        }
        button.areaOnScreen()?.let { area ->
            val left = area.left.coerceIn(0, pixels.width)
            val right = area.right.coerceIn(left, pixels.width)
            for (y in area.top.coerceAtLeast(0) until area.bottom.coerceAtMost(pixels.height)) {
                previous.colors.copyInto(pixels.colors, y * pixels.width + left, y * pixels.width + left, y * pixels.width + right)
            }
        }
        return pixels
    }

    // --- Traduzione ----------------------------------------------------------------------------

    private suspend fun translateNew(clean: Pixels) {
        val started = SystemClock.elapsedRealtime()
        val early = draft?.takeIf { isSame(it.pixels, clean) }
        if (early == null) draft?.reading?.cancel()
        draft = null
        val reading = early?.reading?.await() ?: InstantTranslator.read(toBitmap(clean), statusBarHeight)
        val outdated = findOutdated(reading, clean)
        var renderer: ScreenRenderer? = null
        var count = 0
        val notice = InstantTranslator.translate(reading, skip = { area, lineHeight -> isKnown(area, lineHeight, clean, outdated) }) { blocks ->
            val created = withContext(Dispatchers.Default) {
                val current = renderer
                    ?: ScreenRenderer(toBitmap(clean), context.resources.displayMetrics.density).also { renderer = it }
                current.patches(blocks, overlay.opacity).map { patch ->
                    Shown(patch, Fingerprint.of(patch.text, clean), SystemClock.elapsedRealtime())
                }
            }
            for (item in created) {
                // Un testo prima tagliato dal bordo ora è intero: la nuova traduzione sostituisce la vecchia.
                shown.removeAll { collide(it.patch.text, item.patch.text) }
                shown += item
            }
            refreshOverlay()
            if (count == 0) Log.i(TAG, "Continua: primo testo dopo ${SystemClock.elapsedRealtime() - started} ms${if (early != null) " (lettura anticipata)" else ""}")
            count += created.size
        }
        Log.i(TAG, "Continua: $count testi nuovi in ${SystemClock.elapsedRealtime() - started} ms")
        if (notice != null && notice != lastNotice) onNotice(notice)
        lastNotice = notice
    }

    private suspend fun toBitmap(pixels: Pixels): Bitmap = withContext(Dispatchers.Default) {
        Bitmap.createBitmap(pixels.colors, pixels.width, pixels.height, Bitmap.Config.ARGB_8888)
    }

    /** Identiche, esclusi la barra di stato e il bordo destro: lì svanisce la barra di scorrimento a pagina già ferma. */
    private suspend fun isSame(one: Pixels, other: Pixels): Boolean = withContext(Dispatchers.Default) {
        one.width == other.width && one.height == other.height &&
            (statusBarHeight * one.width until one.colors.size).all {
                one.colors[it] == other.colors[it] || it % one.width >= one.width - scrollbarWidth
            }
    }

    private fun isFrozen(before: Grid, after: Grid): Boolean {
        val columns = (after.columns * FrameStream.STEP_X - scrollbarWidth) / FrameStream.STEP_X
        return after.values.indices.all { before.values[it] == after.values[it] || it % after.columns >= columns }
    }

    /** Il riconoscimento non si può interrompere: se ne avvia uno solo, e solo su una pagina del tutto immobile. */
    private suspend fun startDraft(stream: FrameStream, scope: CoroutineScope) {
        val pixels = withContext(Dispatchers.Default) { stream.pixels() } ?: return
        draft = Draft(pixels, scope.async { InstantTranslator.read(toBitmap(pixels), statusBarHeight) })
    }

    /**
     * Dopo uno scorrimento lo stesso testo può essere diviso in paragrafi diversi: le traduzioni che
     * si sovrapporrebbero a una nuova vanno rifatte, e così quelle che a loro volta ne toccano altre.
     */
    private fun findOutdated(reading: InstantTranslator.Reading, clean: Pixels): Set<Shown> {
        val outdated = mutableSetOf<Shown>()
        do {
            val hit = reading.texts
                .filterNot { (area, lineHeight) -> isKnown(area, lineHeight, clean, outdated) }
                .flatMap { (area, _) -> shown.filter { it !in outdated && collide(it.patch.text, area) } }
        } while (outdated.addAll(hit))
        return outdated
    }

    /** Si sovrappongono davvero, non solo per l'imprecisione dei riquadri di due righe vicine. */
    private fun collide(one: Area, other: Area): Boolean =
        minOf(one.right, other.right) > maxOf(one.left, other.left) &&
            minOf(one.bottom, other.bottom) - maxOf(one.top, other.top) > 5 * context.resources.displayMetrics.density

    /** Testo già tradotto, oppure in una zona che cambia di continuo. */
    private fun isKnown(text: Area, lineHeight: Int, clean: Pixels, outdated: Set<Shown>): Boolean {
        if (restless[band(clean.height, (text.top + text.bottom) / 2)] || unstable.any { overlap(text, it) > 0.3f }) return true
        val covering = shown.filter { it !in outdated }.map { it.patch.text }.filter { overlap(text, it) > 0f }
        if (covering.sumOf { overlap(text, it).toDouble() } <= 0.7) return false
        // Tradotto quando il bordo dello schermo ne tagliava una parte: ora che è intero va rifatto.
        val margin = lineHeight * 0.25f
        return text.top >= covering.minOf { it.top } - margin && text.bottom <= covering.maxOf { it.bottom } + margin
    }

    /** Quota di [area] coperta da [other]. */
    private fun overlap(area: Area, other: Area): Float {
        val width = minOf(area.right, other.right) - maxOf(area.left, other.left)
        val height = minOf(area.bottom, other.bottom) - maxOf(area.top, other.top)
        return if (width <= 0 || height <= 0) 0f else width.toFloat() * height / (area.width.toFloat() * area.height)
    }

    private fun copy(pixels: Pixels, area: Area) = IntArray(area.width * area.height) { index ->
        pixels.colors[(area.top + index / area.width) * pixels.width + area.left + index % area.width]
    }

    private fun refreshOverlay() = overlay.show(shown.map { it.patch })

    // --- Sorveglianza --------------------------------------------------------------------------

    /** Attende che la pagina si muova, o che una sua parte cambi e poi si fermi. */
    private suspend fun watch(stream: FrameStream, base: Grid, work: Job): Event {
        val startedAt = SystemClock.elapsedRealtime()
        var previous = base
        val changedAt = LongArray(MotionDetector.BANDS)
        val absorbed = mutableSetOf<Shown>()
        while (true) {
            delay(TICK_MS)
            if (!capturer.matches(stream)) return Event.RESIZED
            if (SettingsStore.current.target != target) {
                // Lingua cambiata: si ricomincia da capo.
                target = SettingsStore.current.target
                shown.clear()
                return Event.SCROLL
            }
            val current = grid(stream) ?: return Event.RESIZED
            val now = SystemClock.elapsedRealtime()

            // Una traduzione appena comparsa entra nel riferimento quando è di sicuro sullo schermo.
            for (item in shown) {
                if (item in absorbed || now - item.since < OVERLAY_SHOWN_MS) continue
                absorbed += item
                forSamples(base, item.patch.area) { base.values[it] = current.values[it] }
                item.points = samplePoints(item.patch.area, stream.width)
                item.seen = stream.sample(item.points)
            }

            val settled = shown.filter { it.seen != null }
            val altered = settled.filter { isAltered(it, stream) }
            for (item in settled) item.alteredTicks = if (item in altered) item.alteredTicks + 1 else 0
            if (altered.isNotEmpty() && altered.size >= minOf(3, (settled.size + 1) / 2)) {
                if (settled.size > 1 || altered.first().alteredTicks > 1) {
                    Log.i(TAG, "Continua: pagina mossa (${altered.size}/${settled.size})")
                    return Event.SCROLL
                }
            }
            val broken = altered.filter { it.alteredTicks > BROKEN_TICKS }
            if (broken.isNotEmpty()) {
                unstable += broken.map { it.patch.text }
                shown -= broken.toSet()
                refreshOverlay()
                Log.i(TAG, "Continua: tolte ${broken.size} traduzioni su contenuto variabile")
            }

            val ignored = BooleanArray(base.values.size)
            for (area in shown.map { it.patch.area } + unstable + listOfNotNull(button.areaOnScreen())) {
                forSamples(base, area) { ignored[it] = true }
            }
            val sinceBase = MotionDetector.compare(base, current, ignored)
            val sinceLast = MotionDetector.compare(previous, current, ignored)
            previous = current
            for (band in changedAt.indices) if (sinceLast.changed[band]) changedAt[band] = now

            // Senza traduzioni da controllare si giudica dal resto della pagina.
            if (settled.isEmpty() && sinceBase.isScroll { !restless[it] }) {
                Log.i(TAG, "Continua: pagina mossa")
                return Event.SCROLL
            }
            if (work.isCompleted && absorbed.size >= shown.size && InstantTranslator.languageArrivals.value != seenArrivals) {
                seenArrivals = InstantTranslator.languageArrivals.value
                // L'avviso di download può aver coperto un testo, scambiato per contenuto variabile.
                unstable.clear()
                return Event.PARTIAL
            }
            if (!work.isCompleted || absorbed.size < shown.size || now - startedAt < PARTIAL_EVERY_MS) continue
            val isSettled = changedAt.indices.any {
                !restless[it] && sinceBase.changed[it] && now - changedAt[it] > PART_STILL_MS
            }
            // Un riquadro che si muoveva da solo (video in pausa) ora è fermo.
            val calmed = changedAt.indices.count { restless[it] && now - maxOf(changedAt[it], startedAt) > CALM_MS } >= 2
            if (isSettled || calmed) {
                restless = BooleanArray(changedAt.size) { now - changedAt[it] < RESTLESS_MS }
                return Event.PARTIAL
            }
        }
    }

    /** Dal poco che traspare sotto la traduzione si capisce se l'originale è ancora al suo posto. */
    private fun isAltered(item: Shown, stream: FrameStream): Boolean {
        val seen = item.seen ?: return false
        val now = stream.sample(item.points) ?: return false
        return seen.indices.count { abs(seen[it] - now[it]) > 10 } > seen.size * 0.05f
    }

    private fun samplePoints(area: Area, width: Int): IntArray {
        val button = button.areaOnScreen()
        val points = ArrayList<Int>()
        for (y in area.top + 1 until area.bottom step 5) {
            for (x in area.left + 1 until area.right step 7) {
                if (button == null || x !in button.left until button.right || y !in button.top until button.bottom) {
                    points += y * width + x
                }
            }
        }
        return points.toIntArray()
    }

    /**
     * Attende che la pagina sia ferma da un attimo e restituisce le fasce ancora in movimento
     * (video, GIF), oppure null se lo schermo è ruotato.
     */
    private suspend fun awaitStill(stream: FrameStream, scope: CoroutineScope): BooleanArray? {
        val startedAt = SystemClock.elapsedRealtime()
        var previous = grid(stream) ?: return null
        var scrolledAt = startedAt
        val changedAt = LongArray(MotionDetector.BANDS)
        var buttonVisible = false
        var movedSinceDraft = true
        draft?.reading?.cancel()
        draft = null
        while (true) {
            delay(TICK_MS)
            if (!capturer.matches(stream)) return null
            if (!power.isInteractive) {
                delay(1000)
                continue
            }
            val current = grid(stream) ?: return null
            val now = SystemClock.elapsedRealtime()
            val bands = MotionDetector.compare(previous, current)
            val isFrozen = isFrozen(previous, current)
            previous = current
            for (band in changedAt.indices) if (bands.changed[band]) changedAt[band] = now
            if (bands.isScroll()) scrolledAt = now
            if (!isFrozen) movedSinceDraft = true
            if (isFrozen && movedSinceDraft && !buttonVisible && now - startedAt >= OVERLAY_GONE_MS &&
                draft?.reading?.isActive != true
            ) {
                startDraft(stream, scope)
                movedSinceDraft = false
            }

            val isStill = now - scrolledAt >= STILL_MS && now - startedAt >= OVERLAY_GONE_MS
            // Un video grande sembra uno scorrimento senza fine: bastano alcune fasce ferme da un po'.
            val quiet = changedAt.indices.count { bands.active[it] && now - changedAt[it] > RESTLESS_MS }
            val isPartlyStill = now - startedAt > PATIENCE_MS && quiet >= 2
            if (isStill || isPartlyStill) {
                if (buttonVisible) {
                    button.setHiddenForCapture(true)
                    delay(OVERLAY_GONE_MS)
                }
                return BooleanArray(changedAt.size) {
                    // Ciò che si è fermato insieme alla pagina non è un video.
                    now - changedAt[it] < RESTLESS_MS && !(isStill && changedAt[it] <= scrolledAt)
                }
            }
            if (!buttonVisible && now - startedAt > BUTTON_BACK_MS) {
                // Con un video a tutto schermo non ci si ferma mai: deve restare possibile spegnere.
                button.setHiddenForCapture(false)
                buttonVisible = true
            }
        }
    }

    private fun band(height: Int, y: Int) = (y * MotionDetector.BANDS / height).coerceIn(0, MotionDetector.BANDS - 1)

    private suspend fun grid(stream: FrameStream): Grid? = withContext(Dispatchers.Default) {
        // La barra di stato cambia per conto suo (orologio, icone).
        stream.grid()?.also { it.values.fill(0, 0, (statusBarHeight / FrameStream.STEP_Y + 1) * it.columns) }
    }

    private inline fun forSamples(grid: Grid, area: Area, action: (Int) -> Unit) {
        val left = (area.left / FrameStream.STEP_X).coerceAtLeast(0)
        val right = (area.right / FrameStream.STEP_X + 1).coerceAtMost(grid.columns - 1)
        val top = (area.top / FrameStream.STEP_Y).coerceAtLeast(0)
        val bottom = (area.bottom / FrameStream.STEP_Y + 1).coerceAtMost(grid.rows - 1)
        for (row in top..bottom) for (column in left..right) action(row * grid.columns + column)
    }

    private companion object {
        const val TAG = "ScreenTranslate"
        const val TICK_MS = 40L
        const val STILL_MS = 140L
        const val OVERLAY_GONE_MS = 140L
        const val OVERLAY_SHOWN_MS = 300L
        const val PART_STILL_MS = 600L
        const val PARTIAL_EVERY_MS = 1500L
        const val RESTLESS_MS = 450L
        const val PATIENCE_MS = 900L
        /** Più di uno scorrimento lungo: se il pulsante riappare prima, va nascosto di nuovo e si perde tempo. */
        const val BUTTON_BACK_MS = 2500L
        const val CALM_MS = 1000L
        const val BROKEN_TICKS = 4
    }
}
