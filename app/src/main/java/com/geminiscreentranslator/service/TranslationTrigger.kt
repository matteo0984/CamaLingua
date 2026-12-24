package com.geminiscreentranslator.service

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.geminiscreentranslator.CapturePermissionActivity
import com.geminiscreentranslator.data.Engine
import com.geminiscreentranslator.data.SettingsStore
import com.geminiscreentranslator.overlay.UserMessage

/** Punto d'ingresso unico per pulsante flottante e scorciatoia tasti. */
object TranslationTrigger {
    /** Richiesta di una schermata singola, da ricordare mentre si chiede il consenso alla cattura. */
    var singleScreen = false
        private set

    fun request(context: Context, single: Boolean = false) {
        singleScreen = single
        val service = ScreenTranslateService.instance
        when {
            !Settings.canDrawOverlays(context) ->
                UserMessage.show(context, "Consenti a CamaLingua di mostrarsi sopra le altre app.")
            SettingsStore.current.run { engine == Engine.GEMINI && apiKey.isBlank() } ->
                UserMessage.show(context, "Inserisci la tua Gemini API key nell'app o scegli la traduzione immediata.")
            service?.isCaptureReady == true -> service.translate()
            else -> runCatching {
                context.startActivity(
                    Intent(context, CapturePermissionActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
                )
            }.onFailure {
                UserMessage.show(context, "Impossibile chiedere il permesso di cattura: apri l'app e riprova.")
            }
        }
    }
}
