package com.geminiscreentranslator

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.geminiscreentranslator.overlay.UserMessage
import com.geminiscreentranslator.service.ScreenTranslateService

/** Activity invisibile che chiede il consenso alla cattura e lo passa al servizio. */
class CapturePermissionActivity : ComponentActivity() {
    private val request = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode != RESULT_OK || data == null) {
            UserMessage.show(this, "Senza il permesso di cattura non posso tradurre lo schermo.")
        } else if (!ScreenTranslateService.startWithProjection(this, data)) {
            UserMessage.show(this, "Impossibile avviare la cattura dello schermo. Riprova.")
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        runCatching { request.launch(captureIntent()) }.onFailure {
            UserMessage.show(this, "Questo dispositivo non supporta la cattura dello schermo.")
            finish()
        }
    }

    private fun captureIntent(): Intent {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        // Da Android 14 l'utente potrebbe condividere una sola app: qui serve tutto lo schermo.
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
    }
}
