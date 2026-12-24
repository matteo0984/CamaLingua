package com.geminiscreentranslator.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat

/**
 * Messaggi all'utente. Se le notifiche sono negate Android scarta i Toast delle app in
 * background: in quel caso si mostra un riquadro equivalente come overlay.
 */
object UserMessage {
    private const val DURATION_MS = 3500L

    fun show(context: Context, message: String) {
        val app = context.applicationContext
        if (NotificationManagerCompat.from(app).areNotificationsEnabled() || !Settings.canDrawOverlays(app)) {
            Toast.makeText(app, message, Toast.LENGTH_LONG).show()
        } else {
            showOverlay(app, message)
        }
    }

    private fun showOverlay(context: Context, message: String) {
        val density = context.resources.displayMetrics.density
        val view = TextView(context).apply {
            text = message
            textSize = 14f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(0xF0262A33.toInt())
                cornerRadius = 24 * density
            }
            setPadding((20 * density).toInt(), (12 * density).toInt(), (20 * density).toInt(), (12 * density).toInt())
            maxWidth = (320 * density).toInt()
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (72 * density).toInt()
        }
        val manager = context.getSystemService(WindowManager::class.java)
        if (runCatching { manager.addView(view, params) }.isSuccess) {
            Handler(Looper.getMainLooper()).postDelayed(
                { runCatching { manager.removeView(view) } },
                DURATION_MS,
            )
        }
    }
}
