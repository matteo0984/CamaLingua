package com.geminiscreentranslator.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.graphics.scale
import com.geminiscreentranslator.live.FrameStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** Schermata a piena risoluzione. */
class Capture(val screen: Bitmap) {
    /** Versione ridotta da inviare a Gemini. */
    fun jpeg(): ByteArray {
        val factor = MAX_SIDE.toFloat() / max(screen.width, screen.height)
        val scaled = if (factor < 1f) {
            screen.scale((screen.width * factor).roundToInt(), (screen.height * factor).roundToInt())
        } else {
            screen
        }
        return ByteArrayOutputStream().use {
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it)
            it.toByteArray()
        }
    }

    private companion object {
        const val MAX_SIDE = 1280
        const val JPEG_QUALITY = 78
    }
}

internal fun Image.toBitmap(width: Int, height: Int): Bitmap {
    val plane = planes[0]
    val padded = createBitmap(plane.rowStride / plane.pixelStride, height)
    plane.buffer.rewind()
    padded.copyPixelsFromBuffer(plane.buffer)
    return Bitmap.createBitmap(padded, 0, 0, width, height)
}

class CaptureException(message: String) : Exception(message)

/**
 * Screenshot singoli da una MediaProjection. Da Android 14 ogni consenso consente un solo
 * VirtualDisplay: lo si riusa, collegandogli una Surface soltanto durante lo scatto così
 * che tra una traduzione e l'altra non venga copiato nulla.
 */
class ScreenCapturer(private val context: Context, private val projection: MediaProjection) {
    private var display: VirtualDisplay? = null

    suspend fun capture(): Capture {
        val metrics = screenMetrics()
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        try {
            val frame = CompletableDeferred<Unit>()
            reader.setOnImageAvailableListener({ frame.complete(Unit) }, Handler(Looper.getMainLooper()))
            attach(reader.surface, width, height, metrics.densityDpi)
            withTimeoutOrNull(3000) { frame.await() }
                ?: throw CaptureException("Cattura dello schermo non riuscita. Riprova.")
            val image = reader.acquireLatestImage()
                ?: throw CaptureException("Cattura dello schermo non riuscita. Riprova.")
            return withContext(Dispatchers.Default) { image.use { encode(it, width, height) } }
        } finally {
            display?.surface = null
            reader.close()
        }
    }

    /** Collega allo schermo un flusso continuo; dopo la chiusura va chiamato [detach]. */
    fun openStream(): FrameStream {
        val metrics = screenMetrics()
        val stream = FrameStream(metrics.widthPixels, metrics.heightPixels)
        try {
            attach(stream.surface, stream.width, stream.height, metrics.densityDpi)
        } catch (e: Exception) {
            stream.close()
            throw e
        }
        return stream
    }

    fun detach() {
        display?.surface = null
    }

    /** Falso dopo una rotazione: il flusso ha ancora le vecchie dimensioni. */
    fun matches(stream: FrameStream): Boolean =
        screenMetrics().let { it.widthPixels == stream.width && it.heightPixels == stream.height }

    private fun attach(surface: Surface, width: Int, height: Int, dpi: Int) {
        val existing = display
        if (existing == null) {
            display = projection.createVirtualDisplay(
                "CamaLingua", width, height, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null,
            )
        } else {
            existing.resize(width, height, dpi)
            existing.surface = surface
        }
    }

    @Suppress("DEPRECATION") // Unica via, da un Service, per le dimensioni reali su ogni versione.
    private fun screenMetrics() = DisplayMetrics().also {
        context.getSystemService(DisplayManager::class.java)
            .getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it)
    }

    private fun encode(image: Image, width: Int, height: Int): Capture {
        val screen = image.toBitmap(width, height)
        if (isBlack(screen)) {
            throw CaptureException("Schermata nera: l'app potrebbe impedire la cattura dello schermo.")
        }
        return Capture(screen)
    }

    /** Le finestre protette (FLAG_SECURE) arrivano nere: inutile spendere una richiesta. */
    private fun isBlack(bitmap: Bitmap): Boolean {
        val top = bitmap.height / 10 // esclude la barra di stato
        for (y in top until bitmap.height - top step 8) {
            for (x in 0 until bitmap.width step 8) {
                if (bitmap[x, y] and 0xFFFFFF != 0) return false
            }
        }
        return true
    }

    fun release() {
        display?.release()
        display = null
    }
}
