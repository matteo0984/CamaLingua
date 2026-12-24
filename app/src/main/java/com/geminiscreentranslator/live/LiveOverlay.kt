package com.geminiscreentranslator.live

import android.content.Context
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.hardware.input.InputManager
import android.os.Build
import android.view.View
import android.view.WindowManager
import com.geminiscreentranslator.overlay.Patch

/**
 * Traduzioni sopra l'app in uso, che continua a ricevere i tocchi. Da Android 12 questo è
 * permesso solo alle finestre abbastanza trasparenti: [opacity] è il massimo consentito.
 */
class LiveOverlay(context: Context) {
    private val manager = context.getSystemService(WindowManager::class.java)
    private val patches = mutableListOf<Patch>()
    private val origin = IntArray(2)
    private var attached = false
    private var visible = true

    val opacity: Float = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch.coerceIn(0.5f, 0.8f)
    } else {
        0.8f
    }

    private val view = object : View(context) {
        override fun onDraw(canvas: Canvas) {
            if (!visible) return
            getLocationOnScreen(origin)
            canvas.translate(-origin[0].toFloat(), -origin[1].toFloat())
            for (patch in patches) canvas.drawBitmap(patch.bitmap, patch.area.left.toFloat(), patch.area.top.toFloat(), null)
        }
    }

    fun attach() {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            alpha = opacity
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        manager.addView(view, params)
        attached = true
    }

    fun show(current: List<Patch>) {
        patches.clear()
        patches += current
        view.invalidate()
    }

    fun setVisible(value: Boolean) {
        if (visible == value) return
        visible = value
        view.invalidate()
    }

    fun detach() {
        if (attached) runCatching { manager.removeView(view) }
        attached = false
        patches.clear()
    }
}
