package com.geminiscreentranslator.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import com.geminiscreentranslator.R
import com.geminiscreentranslator.data.SettingsStore
import com.geminiscreentranslator.instant.Area
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Pulsante circolare trascinabile con l'anello di caricamento attorno.
 * Se è disattivato (uso con la sola scorciatoia) compare soltanto durante l'attesa.
 */
class FloatingButton(
    private val context: Context,
    private val onTap: () -> Unit,
    private val onLongPress: () -> Unit,
) {
    private val manager = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private val size = dp(56)
    private val margin = dp(4)

    private var enabled = false
    private var loading = false
    private var live = false
    private var attached = false
    private var snap: ValueAnimator? = null

    private val spinner = ProgressBar(context).apply {
        indeterminateTintList = ColorStateList.valueOf(0xFFB4C5FF.toInt())
        visibility = View.GONE
    }

    private val circleBackground = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(IDLE_COLOR)
        setStroke(dp(1), Color.argb(120, 255, 255, 255))
    }

    private val view = FrameLayout(context).apply {
        val circle = ImageView(context).apply {
            setImageResource(R.drawable.ic_translate)
            background = circleBackground
            setPadding(dp(11), dp(11), dp(11), dp(11))
        }
        addView(circle, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER))
        addView(spinner, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        contentDescription = "Traduci lo schermo"
        alpha = IDLE_ALPHA
        setOnClickListener { onTap() }
        setOnTouchListener(DragListener())
        // Evita che il trascinamento dal bordo venga preso per il gesto Indietro.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                v.systemGestureExclusionRects = listOf(Rect(0, 0, v.width, v.height))
            }
        }
    }

    private val params = WindowManager.LayoutParams(
        size, size,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START }

    fun show() {
        enabled = true
        update()
    }

    fun hide() {
        enabled = false
        update()
    }

    fun setLoading(value: Boolean) {
        loading = value
        spinner.visibility = if (value) View.VISIBLE else View.GONE
        view.alpha = if (value) 1f else IDLE_ALPHA
        update()
    }

    /** Verde e fermo durante la traduzione continua: un'animazione sembrerebbe un movimento della pagina. */
    fun setLive(value: Boolean) {
        live = value
        circleBackground.setColor(if (value) LIVE_COLOR else IDLE_COLOR)
        view.contentDescription = if (value) "Ferma la traduzione" else "Traduci lo schermo"
        update()
    }

    /** Riporta il pulsante sopra le finestre aggiunte dopo. */
    fun bringToFront() {
        if (!attached) return
        runCatching { manager.removeView(view) }
        attached = false
        update()
    }

    /** Zona dello schermo coperta dal pulsante. */
    fun areaOnScreen(): Area? {
        if (!attached) return null
        val (x, y) = IntArray(2).also(view::getLocationOnScreen)
        return Area(x, y, x + view.width, y + view.height)
    }

    fun setHiddenForCapture(hidden: Boolean) {
        view.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
    }

    fun onScreenChanged() {
        if (!attached) return
        snap?.cancel()
        placeAtSavedPosition()
        runCatching { manager.updateViewLayout(view, params) }
    }

    fun destroy() {
        enabled = false
        loading = false
        live = false
        update()
    }

    private fun update() {
        val wanted = enabled || loading || live
        if (wanted == attached) return
        if (wanted) {
            placeAtSavedPosition()
            // Fallisce se il permesso di sovrapposizione è stato appena revocato.
            attached = runCatching { manager.addView(view, params) }.isSuccess
        } else {
            snap?.cancel()
            runCatching { manager.removeView(view) }
            attached = false
        }
    }

    private fun placeAtSavedPosition() {
        val (width, height) = area()
        params.x = edgeX(SettingsStore.bubbleOnRight, width)
        params.y = (SettingsStore.bubbleYFraction * (height - size)).roundToInt().coerceIn(0, maxOf(0, height - size))
    }

    private fun edgeX(right: Boolean, width: Int) = if (right) width - size - margin else margin

    /** Area utile (senza barre di sistema) in cui è posizionata la finestra. */
    private fun area(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = manager.maximumWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout(),
            )
            return metrics.bounds.width() - insets.left - insets.right to
                metrics.bounds.height() - insets.top - insets.bottom
        }
        val metrics = context.resources.displayMetrics
        return metrics.widthPixels to metrics.heightPixels
    }

    private fun snapToEdge() {
        val (width, height) = area()
        val right = params.x + size / 2 > width / 2
        SettingsStore.bubbleOnRight = right
        SettingsStore.bubbleYFraction = (params.y.toFloat() / maxOf(1, height - size)).coerceIn(0f, 1f)
        snap = ValueAnimator.ofInt(params.x, edgeX(right, width)).apply {
            duration = 180
            addUpdateListener {
                params.x = it.animatedValue as Int
                if (attached) runCatching { manager.updateViewLayout(view, params) }
            }
            start()
        }
    }

    private fun dp(value: Int) = (value * density).roundToInt()

    private inner class DragListener : View.OnTouchListener {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var dragging = false
        private var longPressed = false
        private val longPress = Runnable {
            longPressed = true
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onLongPress()
        }

        @SuppressLint("ClickableViewAccessibility") // Il tocco semplice passa da performClick.
        override fun onTouch(v: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snap?.cancel()
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                    longPressed = false
                    v.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!dragging && hypot(dx, dy) > slop) {
                        dragging = true
                        v.removeCallbacks(longPress)
                    }
                    if (dragging && attached) {
                        val (width, height) = area()
                        params.x = (startX + dx).roundToInt().coerceIn(0, maxOf(0, width - size))
                        params.y = (startY + dy).roundToInt().coerceIn(0, maxOf(0, height - size))
                        runCatching { manager.updateViewLayout(view, params) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    v.removeCallbacks(longPress)
                    if (dragging) snapToEdge() else if (!longPressed) v.performClick()
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(longPress)
                    snapToEdge()
                }
            }
            return true
        }
    }

    private companion object {
        const val IDLE_ALPHA = 0.65f
        const val IDLE_COLOR = 0xFF3B5BDB.toInt()
        const val LIVE_COLOR = 0xFF2B8A3E.toInt()
    }
}
