package com.geminiscreentranslator.overlay

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import android.window.OnBackInvokedDispatcher
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.geminiscreentranslator.R
import com.geminiscreentranslator.data.SettingsStore
import com.geminiscreentranslator.gemini.Block
import com.geminiscreentranslator.ui.AppTheme
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** Schermata tradotta sopra le altre app: si chiude con X o Indietro. */
class TranslationPanel(private val context: Context) {
    private val manager = context.getSystemService(WindowManager::class.java)
    private var root: FrameLayout? = null
    private var owner: OverlayOwner? = null
    private var state: PanelState? = null
    private var onClosed: (() -> Unit)? = null

    val isShowing: Boolean get() = root != null

    fun show(original: Bitmap, translated: Bitmap, onClosed: () -> Unit) {
        dismiss()
        val content = PanelState()
        val lifecycle = OverlayOwner()
        val container = object : FrameLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
                if (event.action == KeyEvent.ACTION_UP) close()
                return true
            }

            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                // Con targetSdk 36 il gesto Indietro non arriva più come KEYCODE_BACK.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(
                        OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    ) { close() }
                }
            }
        }
        container.setViewTreeLifecycleOwner(lifecycle)
        container.setViewTreeSavedStateRegistryOwner(lifecycle)
        container.addView(
            ComposeView(context).apply {
                setContent {
                    AppTheme {
                        PanelContent(content, original, translated, onCopy = { copy(content) }, onClose = ::close)
                    }
                }
            },
        )
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            // Copre anche barre di sistema e notch: l'immagine combacia con lo schermo reale.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        lifecycle.resume()
        manager.addView(container, params)
        root = container
        state = content
        owner = lifecycle
        this.onClosed = onClosed
    }

    /** Aggiunge testi già disegnati sull'immagine tradotta. */
    fun add(blocks: List<Block>) {
        state?.let {
            it.blocks += blocks
            it.version++
        }
    }

    /** Messaggio dentro il pannello: i Toast finirebbero nascosti sotto questa finestra. */
    fun showMessage(text: String) {
        state?.message = text
    }

    /** Non arriveranno altri testi. */
    fun finish() {
        state?.let {
            it.loading = false
            // Senza posizioni l'immagine è rimasta uguale: l'unica vista utile è l'elenco.
            if (it.blocks.none { block -> block.box != null }) it.showText = true
        }
    }

    /** Chiusura da programma, senza avvisare chi ha aperto il pannello. */
    fun dismiss() {
        onClosed = null
        root?.let { runCatching { manager.removeView(it) } }
        root = null
        state = null
        owner?.destroy()
        owner = null
    }

    private fun close() {
        val callback = onClosed
        dismiss()
        callback?.invoke()
    }

    private fun copy(content: PanelState) {
        context.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("Traduzione", content.blocks.joinToString("\n\n") { it.plainText }))
        // Da Android 13 la conferma di copia la mostra già il sistema.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            content.message = "Traduzione copiata"
        }
    }
}

private class PanelState {
    val blocks = mutableStateListOf<Block>()
    var version by mutableIntStateOf(0)
    var loading by mutableStateOf(true)
    var showText by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
}

/** Schermata tradotta a tutto schermo, con l'elenco dei testi come vista alternativa. */
@Composable
private fun PanelContent(
    state: PanelState,
    original: Bitmap,
    translated: Bitmap,
    onCopy: () -> Unit,
    onClose: () -> Unit,
) {
    var showOriginal by remember { mutableStateOf(false) }
    var showBar by remember { mutableStateOf(true) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        ZoomableImage(
            bitmap = if (showOriginal) original else translated,
            version = { state.version },
            onTap = { showBar = !showBar },
        )
        if (state.showText) TextList(state.blocks, onDismiss = { state.showText = false })
        state.message?.let { text ->
            LaunchedEffect(text) {
                delay(4000)
                state.message = null
            }
            Surface(
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 56.dp, start = 24.dp, end = 24.dp),
                shape = RoundedCornerShape(24.dp),
                color = Color(0xF0262A33),
                contentColor = Color.White,
                shadowElevation = 6.dp,
            ) { Text(text, Modifier.padding(horizontal = 20.dp, vertical = 12.dp), fontSize = 14.sp) }
        }
        if (showBar || state.showText) {
            FloatingBar {
                if (state.loading) {
                    CircularProgressIndicator(Modifier.padding(start = 8.dp, end = 4.dp).size(18.dp), strokeWidth = 2.dp)
                }
                if (!state.showText) {
                    TextButton(onClick = { showOriginal = !showOriginal }) {
                        Text(if (showOriginal) "Traduzione" else "Originale")
                    }
                }
                TextButton(onClick = { state.showText = !state.showText }) {
                    Text(if (state.showText) "Immagine" else "Testo")
                }
                IconButton(onClick = onCopy) { Icon(painterResource(R.drawable.ic_copy), "Copia", Modifier.size(20.dp)) }
                IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_close), "Chiudi") }
            }
        }
    }
}

/** Barra trascinabile in qualsiasi punto; la posizione resta memorizzata. */
@Composable
private fun FloatingBar(content: @Composable RowScope.() -> Unit) {
    var x by remember { mutableFloatStateOf(SettingsStore.barX) }
    var y by remember { mutableFloatStateOf(SettingsStore.barY) }
    var room by remember { mutableStateOf(IntSize.Zero) }
    Surface(
        modifier = Modifier
            .layout { measurable, constraints ->
                val bar = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                val free = IntSize(constraints.maxWidth - bar.width, constraints.maxHeight - bar.height)
                room = free
                layout(constraints.maxWidth, constraints.maxHeight) {
                    bar.place((free.width * x).roundToInt(), (free.height * y).roundToInt())
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(onDragEnd = {
                    SettingsStore.barX = x
                    SettingsStore.barY = y
                }) { change, drag ->
                    change.consume()
                    x = (x + drag.x / room.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    y = (y + drag.y / room.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                }
            },
        shape = RoundedCornerShape(28.dp),
        color = Color(0xD914171E),
        contentColor = Color(0xFFE8EAF2),
        shadowElevation = 6.dp,
    ) {
        Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("⠿", Modifier.padding(start = 8.dp), color = Color(0xFF8D93A3))
            content()
        }
    }
}

/** Due dita o doppio tocco per ingrandire; [version] cambia quando il bitmap viene ridisegnato. */
@Composable
private fun ZoomableImage(bitmap: Bitmap, version: () -> Int, onTap: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val image = remember(bitmap) { bitmap.asImageBitmap() }

    fun zoom(size: IntSize, focus: Offset, pan: Offset, factor: Float) {
        val next = (scale * factor).coerceIn(1f, 5f)
        val center = Offset(size.width / 2f, size.height / 2f)
        val moved = (offset + center - focus) * (next / scale) + focus - center + pan
        val maxX = size.width * (next - 1) / 2
        val maxY = size.height * (next - 1) / 2
        offset = Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
        scale = next
    }

    val currentOnTap by rememberUpdatedState(onTap)
    Canvas(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { focus, pan, factor, _ -> zoom(size, focus, pan, factor) }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { currentOnTap() },
                    onDoubleTap = { zoom(size, it, Offset.Zero, if (scale > 1f) 1f / scale else 2.5f) },
                )
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
    ) {
        version() // Leggerlo qui fa ridisegnare l'immagine a ogni nuovo testo.
        val fit = min(size.width / image.width, size.height / image.height)
        val shown = IntSize((image.width * fit).roundToInt(), (image.height * fit).roundToInt())
        drawImage(
            image,
            dstOffset = IntOffset((size.width.roundToInt() - shown.width) / 2, (size.height.roundToInt() - shown.height) / 2),
            dstSize = shown,
        )
    }
}

@Composable
private fun TextList(blocks: List<Block>, onDismiss: () -> Unit) {
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .heightIn(max = maxHeight * 0.7f)
                // Assorbe i tocchi sul riquadro, che altrimenti lo chiuderebbero.
                .clickable(remember { MutableInteractionSource() }, indication = null) {},
            shape = RoundedCornerShape(24.dp),
            color = Color(0xEB14171E),
            contentColor = Color(0xFFE8EAF2),
        ) {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(blocks) { Text(it.plainText, fontSize = 16.sp, lineHeight = 23.sp) }
            }
        }
    }
}

/** Compose richiede un ciclo di vita che un Service non fornisce. */
private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val controller = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry

    fun resume() {
        controller.performRestore(Bundle())
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}
