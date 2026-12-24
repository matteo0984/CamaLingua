package com.geminiscreentranslator

import com.geminiscreentranslator.instant.Area
import com.geminiscreentranslator.live.Fingerprint
import com.geminiscreentranslator.live.Pixels
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PatchMatcherTest {
    private val width = 300
    private val height = 600
    private val text = Area(20, 300, 220, 330)

    /** Pagina alta con "lettere" casuali ma sempre uguali, vista a partire da [scroll]. */
    private fun view(scroll: Int): Pixels {
        val random = Random(7)
        val page = Array(200) { BooleanArray(100) { random.nextInt(3) == 0 } }
        return Pixels(width, height, IntArray(width * height) { index ->
            val y = index / width + scroll
            if (page[y / 6 % 200][index % width / 3]) 0xFFFFFFFF.toInt() else 0xFF101010.toInt()
        })
    }

    @Test
    fun findsTextAfterScroll() = listOf(0, 1, 37, 250, -120).forEach { scroll ->
        assertEquals("$scroll", -scroll, Fingerprint.of(text, view(200)).findShift(view(200 + scroll), 0, listOf(0)))
    }

    @Test
    fun missesTextThatLeftTheScreen() =
        assertNull(Fingerprint.of(text, view(0)).findShift(view(400), 0, listOf(0)))

    @Test
    fun almostEqualTextIsNotConfused() {
        val changed = view(0)
        for (y in 306 until 326) for (x in 190 until 206) changed.colors[y * width + x] = changed.colors[y * width + x] xor 0xEFEFEF
        assertNull(Fingerprint.of(text, view(0)).findShift(changed, 0, listOf(0)))
    }

    @Test
    fun takenPositionIsSkipped() =
        assertNull(Fingerprint.of(text, view(0)).findShift(view(0), 0, listOf(0)) { it != 0 })
}
