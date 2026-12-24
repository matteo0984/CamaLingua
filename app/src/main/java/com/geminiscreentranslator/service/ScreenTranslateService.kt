package com.geminiscreentranslator.service

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.geminiscreentranslator.MainActivity
import com.geminiscreentranslator.R
import com.geminiscreentranslator.data.Engine
import com.geminiscreentranslator.data.SettingsStore
import com.geminiscreentranslator.data.TargetLanguage
import com.geminiscreentranslator.gemini.Block
import com.geminiscreentranslator.gemini.GeminiClient
import com.geminiscreentranslator.gemini.GeminiException
import com.geminiscreentranslator.instant.InstantException
import com.geminiscreentranslator.instant.InstantTranslator
import com.geminiscreentranslator.live.LiveTranslator
import com.geminiscreentranslator.overlay.FloatingButton
import com.geminiscreentranslator.overlay.ScreenRenderer
import com.geminiscreentranslator.overlay.TranslationPanel
import com.geminiscreentranslator.overlay.UserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Tiene in vita pulsante flottante e sessione di cattura. Resta attivo finché serve almeno
 * uno dei due: con la sola scorciatoia parte al primo uso, dopo il consenso alla cattura.
 */
class ScreenTranslateService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var button: FloatingButton
    private lateinit var panel: TranslationPanel
    private var projection: MediaProjection? = null
    private var capturer: ScreenCapturer? = null
    private var job: Job? = null
    private var live: Job? = null

    val isCaptureReady: Boolean get() = capturer != null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        button = FloatingButton(
            this,
            onTap = { TranslationTrigger.request(this) },
            onLongPress = { TranslationTrigger.request(this, single = true) },
        )
        panel = TranslationPanel(this)
        instance = this
        InstantTranslator.prepare()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                SettingsStore.setFloatingEnabled(false)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PROJECTION -> startProjection(intent)
            else -> if (!enterForeground(withProjection = projection != null)) {
                UserMessage.show(this, "Android ha impedito l'avvio del servizio: apri l'app e riprova.")
                stopSelf()
                return START_NOT_STICKY
            }
        }
        syncFloatingButton()
        return if (SettingsStore.current.floatingEnabled) START_STICKY else START_NOT_STICKY
    }

    /** Allinea il servizio all'interruttore del pulsante flottante. */
    fun syncFloatingButton() {
        if (SettingsStore.current.floatingEnabled && Settings.canDrawOverlays(this)) {
            button.show()
        } else {
            button.hide()
            stopIfUnused()
        }
    }

    private fun stopIfUnused() {
        val settings = SettingsStore.current
        val floating = settings.floatingEnabled && Settings.canDrawOverlays(this)
        val shortcut = settings.shortcutEnabled && projection != null
        if (!floating && !shortcut && !panel.isShowing) stopSelf()
    }

    private fun startProjection(intent: Intent) {
        val data = IntentCompat.getParcelableExtra(intent, EXTRA_DATA, Intent::class.java)
        releaseProjection()
        val started = data != null && enterForeground(withProjection = true) && runCatching {
            val manager = getSystemService(MediaProjectionManager::class.java)
            val granted = manager.getMediaProjection(Activity.RESULT_OK, data)
                ?: error("MediaProjection assente")
            granted.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        if (projection === granted) onProjectionStopped()
                    }
                },
                Handler(Looper.getMainLooper()),
            )
            projection = granted
            capturer = ScreenCapturer(this, granted)
        }.onFailure { Log.e(TAG, "Avvio MediaProjection fallito", it) }.isSuccess

        if (started) {
            // Attende che la finestra del consenso sia sparita prima di scattare.
            translate(CONSENT_DISMISS_MS)
        } else {
            enterForeground(withProjection = false)
            UserMessage.show(this, "Impossibile avviare la cattura dello schermo. Riprova.")
        }
    }

    /** L'utente (o il blocco schermo, da Android 15) ha terminato la condivisione. */
    private fun onProjectionStopped() {
        live?.cancel()
        capturer?.release()
        capturer = null
        projection = null
        enterForeground(withProjection = false)
        stopIfUnused()
    }

    private fun releaseProjection() {
        live?.cancel()
        val old = projection
        projection = null
        capturer?.release()
        capturer = null
        old?.stop()
    }

    fun translate(initialDelayMs: Long = 0) {
        if (job?.isActive == true) return
        val running = live?.takeIf { it.isActive }
        val single = TranslationTrigger.singleScreen
        if (running != null && !single) {
            running.cancel()
            return
        }
        val settings = SettingsStore.current
        if (!single && settings.engine == Engine.INSTANT && settings.followScroll) {
            startLive(initialDelayMs)
            return
        }
        job = scope.launch {
            try {
                running?.cancelAndJoin()
                delay(initialDelayMs)
                panel.dismiss()
                button.setHiddenForCapture(true)
                val capture = try {
                    delay(OVERLAY_HIDE_MS)
                    val current = capturer ?: throw CaptureException("La cattura dello schermo è stata interrotta.")
                    current.capture()
                } finally {
                    button.setHiddenForCapture(false)
                }
                button.setLoading(true)
                val renderer = withContext(Dispatchers.Default) {
                    ScreenRenderer(capture.screen, resources.displayMetrics.density)
                }
                val started = SystemClock.elapsedRealtime()
                var count = 0
                val show: suspend (List<Block>) -> Unit = { blocks ->
                    withContext(Dispatchers.Default) { renderer.add(blocks) }
                    count += blocks.size
                    if (!panel.isShowing) {
                        Log.i(TAG, "Primo testo dopo ${SystemClock.elapsedRealtime() - started} ms")
                        button.setLoading(false)
                        // Chiudere il pannello interrompe anche la traduzione ancora in corso.
                        panel.show(capture.screen, renderer.result) {
                            job?.cancel()
                            stopIfUnused()
                        }
                    }
                    panel.add(blocks)
                }
                var notice: String? = null
                if (settings.engine == Engine.GEMINI) notice = translateWithGemini(settings, capture, show)
                if (count == 0) {
                    val warning = InstantTranslator.translate(capture.screen, statusBarHeight(), onBlocks = show)
                    notice = warning ?: notice
                }
                Log.i(TAG, "$count testi in ${SystemClock.elapsedRealtime() - started} ms (${settings.engine})")
                if (count == 0 && notice == null) notice = "Nessun testo da tradurre sullo schermo."
                notice?.let(::notifyUser)
            } catch (e: CancellationException) {
                throw e
            } catch (e: InstantException) {
                notifyUser(e.message.orEmpty())
            } catch (e: CaptureException) {
                notifyUser(e.message.orEmpty())
            } catch (e: Exception) {
                Log.e(TAG, "Traduzione fallita", e)
                // Una sessione di cattura inutilizzabile va richiesta di nuovo al prossimo tocco.
                if (e is SecurityException || e is IllegalStateException) {
                    releaseProjection()
                    enterForeground(withProjection = false)
                }
                notifyUser("Si è verificato un errore imprevisto. Riprova.")
            } finally {
                button.setLoading(false)
                panel.finish()
            }
        }
    }

    /** Traduce di continuo finché non si tocca di nuovo il pulsante. */
    private fun startLive(initialDelayMs: Long) {
        val source = capturer ?: return
        live = scope.launch {
            try {
                delay(initialDelayMs)
                panel.dismiss()
                button.setLive(true)
                LiveTranslator(
                    this@ScreenTranslateService, source, statusBarHeight(), button, ::notifyUser,
                ).run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: InstantException) {
                notifyUser(e.message.orEmpty())
            } catch (e: CaptureException) {
                notifyUser(e.message.orEmpty())
            } catch (e: Exception) {
                Log.e(TAG, "Traduzione continua fallita", e)
                if (e is SecurityException || e is IllegalStateException) {
                    releaseProjection()
                    enterForeground(withProjection = false)
                }
                notifyUser("Si è verificato un errore imprevisto. Riprova.")
            } finally {
                button.setLive(false)
            }
        }
    }

    /**
     * Prova con Gemini, ma senza far aspettare: se fallisce, non trova testo o tarda a iniziare,
     * non mostra nulla e tocca al traduttore sul telefono. Restituisce l'avviso per l'utente.
     */
    private suspend fun translateWithGemini(
        settings: com.geminiscreentranslator.data.Settings,
        capture: Capture,
        show: suspend (List<Block>) -> Unit,
    ): String? = coroutineScope {
        if (!isOnline(this@ScreenTranslateService)) return@coroutineScope "Internet assente: traduzione immediata."
        val jpeg = withContext(Dispatchers.Default) { capture.jpeg() }
        val started = CompletableDeferred<Unit>()
        val request = async {
            try {
                val result = GeminiClient.translate(settings.apiKey, settings.model, TargetLanguage.name(settings.target), jpeg) {
                    started.complete(Unit)
                    show(it)
                }
                when {
                    result.blocks.isEmpty() -> null
                    result.truncated -> "La traduzione è incompleta: riprova o scorri la pagina."
                    else -> null
                }
            } catch (e: GeminiException) {
                "${e.message} Uso la traduzione immediata."
            }
        }
        val responded = withTimeoutOrNull(GEMINI_PATIENCE_MS) {
            select {
                started.onAwait { }
                request.onJoin { }
            }
        } != null
        if (responded) {
            request.await()
        } else {
            request.cancel()
            "Gemini non risponde: traduzione immediata."
        }
    }

    @SuppressLint("DiscouragedApi", "InternalInsetResource") // Un Service non riceve gli inset delle finestre.
    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id == 0) 0 else resources.getDimensionPixelSize(id)
    }

    private fun notifyUser(message: String) {
        if (panel.isShowing) panel.showMessage(message) else UserMessage.show(this, message)
    }

    private fun enterForeground(withProjection: Boolean): Boolean = runCatching {
        val type = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                val base = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                if (withProjection) base or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else base
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            else -> 0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type)
    }.onFailure { Log.e(TAG, "startForeground rifiutato", it) }.isSuccess

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Traduttore attivo", NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false) },
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ScreenTranslateService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_translate)
            .setContentTitle("CamaLingua attivo")
            .setContentText("Tocca per aprire le impostazioni")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, "Disattiva", stop)
            .build()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        button.onScreenChanged()
    }

    override fun onDestroy() {
        instance = null
        scope.cancel()
        releaseProjection()
        panel.dismiss()
        button.destroy()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ScreenTranslate"
        private const val CHANNEL = "translator"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "stop"
        private const val ACTION_PROJECTION = "projection"
        private const val EXTRA_DATA = "data"
        private const val CONSENT_DISMISS_MS = 700L
        private const val OVERLAY_HIDE_MS = 120L
        private const val GEMINI_PATIENCE_MS = 6000L

        /** Valida solo nel processo dell'app, tra onCreate e onDestroy. */
        var instance: ScreenTranslateService? = null
            private set

        fun start(context: Context): Boolean = launch(context, null)

        fun startWithProjection(context: Context, data: Intent): Boolean =
            launch(context, ACTION_PROJECTION) { putExtra(EXTRA_DATA, data) }

        private fun launch(context: Context, action: String?, extras: Intent.() -> Unit = {}): Boolean =
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, ScreenTranslateService::class.java).setAction(action).apply(extras),
                )
            }.onFailure { Log.e(TAG, "Avvio servizio fallito", it) }.isSuccess
    }
}
