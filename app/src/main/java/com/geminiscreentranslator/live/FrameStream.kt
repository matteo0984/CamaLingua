package com.geminiscreentranslator.live

import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import java.nio.ByteOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Flusso continuo dello schermo: conserva solo l'ultimo fotogramma, senza copiarlo finché non serve. */
class FrameStream(val width: Int, val height: Int) : AutoCloseable {
    private val thread = HandlerThread("frames").apply { start() }
    private val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
    private val first = CompletableDeferred<Unit>()
    private var latest: Image? = null
    private var closed = false

    val surface get() = reader.surface

    init {
        reader.setOnImageAvailableListener({ source ->
            synchronized(this) {
                if (closed) return@synchronized
                val image = source.acquireLatestImage() ?: return@synchronized
                latest?.close()
                latest = image
                first.complete(Unit)
            }
        }, Handler(thread.looper))
    }

    suspend fun awaitFirst(): Boolean = withTimeoutOrNull(3000) { first.await() } != null

    @Synchronized
    fun pixels(): Pixels? {
        val plane = latest?.takeUnless { closed }?.planes?.get(0) ?: return null
        val source = plane.buffer.duplicate().apply { rewind() }.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        val colors = IntArray(width * height)
        for (y in 0 until height) {
            source.position(y * (plane.rowStride / 4))
            source.get(colors, y * width, width)
        }
        // Da RGBA in memoria ad ARGB: si scambiano rosso e blu.
        for (index in colors.indices) {
            val color = colors[index]
            colors[index] = OPAQUE or (color and 0xFF00) or (color and 0xFF shl 16) or (color shr 16 and 0xFF)
        }
        return Pixels(width, height, colors)
    }

    /** Luminosità attuale dei punti indicati come y * larghezza + x. */
    @Synchronized
    fun sample(points: IntArray): IntArray? {
        val plane = latest?.takeUnless { closed }?.planes?.get(0) ?: return null
        val buffer = plane.buffer
        return IntArray(points.size) { index ->
            val offset = points[index] / width * plane.rowStride + points[index] % width * plane.pixelStride
            val red = buffer.get(offset).toInt() and 0xFF
            val green = buffer.get(offset + 1).toInt() and 0xFF
            val blue = buffer.get(offset + 2).toInt() and 0xFF
            (red + 2 * green + blue) / 4
        }
    }

    @Synchronized
    fun grid(): Grid? {
        val plane = latest?.takeUnless { closed }?.planes?.get(0) ?: return null
        val buffer = plane.buffer
        val columns = width / STEP_X
        val rows = height / STEP_Y
        val values = IntArray(columns * rows) { index ->
            val offset = index / columns * STEP_Y * plane.rowStride + index % columns * STEP_X * plane.pixelStride
            val red = buffer.get(offset).toInt() and 0xFF
            val green = buffer.get(offset + 1).toInt() and 0xFF
            val blue = buffer.get(offset + 2).toInt() and 0xFF
            (red + 2 * green + blue) / 4
        }
        return Grid(columns, rows, values)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        latest?.close()
        latest = null
        reader.close()
        thread.quitSafely()
    }

    companion object {
        private const val OPAQUE = 0xFF shl 24
        const val STEP_X = 12
        const val STEP_Y = 8
    }
}
