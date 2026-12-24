package com.geminiscreentranslator

import com.geminiscreentranslator.live.Grid
import com.geminiscreentranslator.live.MotionDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionDetectorTest {
    private val columns = 90
    private val rows = 320

    /** Pagina con righe di testo ogni 4 campioni; [video] riempie di valori diversi le prime righe. */
    private fun page(offset: Int = 0, video: Int = 0, videoRows: Int = 80) = Grid(
        columns, rows,
        IntArray(columns * rows) { index ->
            val row = index / columns
            val column = index % columns
            when {
                videoRows > 0 && row < videoRows && video > 0 -> (column * 7 + row * 3 + video * 40) % 256
                (row + offset) % 4 == 0 && (column * 31 + (row + offset) * 17) % 5 < 2 -> 220
                else -> 20
            }
        },
    )

    private fun changes(before: Grid, after: Grid, mask: BooleanArray? = null) =
        MotionDetector.compare(before, after, mask).changed.count { it }

    @Test
    fun samePageIsStill() = assertEquals(0, changes(page(), page()))

    @Test
    fun scrollIsDetected() = (1..3).forEach {
        assertTrue("$it", MotionDetector.compare(page(), page(offset = it)).isScroll())
    }

    @Test
    fun videoIsNotScroll() {
        val bands = MotionDetector.compare(page(video = 1), page(video = 2))
        assertEquals(4, bands.changed.count { it })
        assertFalse(bands.isScroll())
    }

    @Test
    fun scrollBelowStillVideoIsDetectedOnTranslatedBands() {
        val after = page(offset = 2).apply { page().values.copyInto(values, 0, 0, columns * 200) }
        val bands = MotionDetector.compare(page(), after)
        assertFalse(bands.isScroll())
        assertTrue(bands.isScroll { it >= 10 })
    }

    @Test
    fun blinkingCursorIsIgnored() {
        val after = page().apply { for (row in 100..104) values[row * columns + 10] = 255 }
        assertEquals(0, changes(page(), after))
    }

    @Test
    fun maskedSamplesDoNotCount() =
        assertEquals(0, changes(page(), page(offset = 2), BooleanArray(columns * rows) { true }))
}
