package com.geminiscreentranslator

import com.geminiscreentranslator.service.ShortcutDetector
import com.geminiscreentranslator.service.ShortcutMode.BOTH_VOLUME_KEYS
import com.geminiscreentranslator.service.ShortcutMode.DOUBLE_VOLUME_DOWN
import com.geminiscreentranslator.service.VolumeKey
import com.geminiscreentranslator.service.VolumeKey.DOWN
import com.geminiscreentranslator.service.VolumeKey.UP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutDetectorTest {
    private val events = mutableListOf<String>()
    private var timer: Long? = null
    private val detector = ShortcutDetector(object : ShortcutDetector.Host {
        override fun trigger() { events += "traduci" }
        override fun adjustVolume(key: VolumeKey) { events += key.name }
        override fun setTimer(delayMs: Long?) { timer = delayMs }
    })

    private fun fire() { timer = null; detector.onTimer() }

    @Test fun `doppia pressione traduce senza toccare il volume`() {
        for (down in listOf(true, false, true, false)) assertTrue(detector.onKey(DOUBLE_VOLUME_DOWN, DOWN, down))
        assertEquals(listOf("traduci"), events)
        assertNull(timer)
    }

    @Test fun `pressione singola abbassa il volume una volta`() {
        repeat(2) {
            detector.onKey(DOUBLE_VOLUME_DOWN, DOWN, true)
            detector.onKey(DOUBLE_VOLUME_DOWN, DOWN, false)
            fire()
        }
        assertEquals(listOf("DOWN", "DOWN"), events)
        assertNull(timer)
    }

    @Test fun `tasto tenuto premuto ripete fino al rilascio`() {
        detector.onKey(DOUBLE_VOLUME_DOWN, DOWN, true)
        detector.onKey(DOUBLE_VOLUME_DOWN, DOWN, true)
        fire(); fire(); fire()
        detector.onKey(DOUBLE_VOLUME_DOWN, DOWN, false)
        assertEquals(listOf("DOWN", "DOWN", "DOWN"), events)
        assertNull(timer)
    }

    @Test fun `volume su passa al sistema e interrompe la sequenza`() {
        detector.onKey(DOUBLE_VOLUME_DOWN, DOWN, true)
        detector.onKey(DOUBLE_VOLUME_DOWN, DOWN, false)
        assertFalse(detector.onKey(DOUBLE_VOLUME_DOWN, UP, true))
        detector.onKey(DOUBLE_VOLUME_DOWN, DOWN, true)
        assertEquals(listOf("DOWN"), events)
    }

    @Test fun `entrambi i tasti tenuti premuti traducono una volta`() {
        detector.onKey(BOTH_VOLUME_KEYS, UP, true)
        detector.onKey(BOTH_VOLUME_KEYS, DOWN, true)
        assertEquals(ShortcutDetector.HOLD_MS, timer)
        fire()
        detector.onKey(BOTH_VOLUME_KEYS, UP, false)
        detector.onKey(BOTH_VOLUME_KEYS, DOWN, false)
        assertEquals(listOf("traduci"), events)
        detector.onKey(BOTH_VOLUME_KEYS, UP, true)
        detector.onKey(BOTH_VOLUME_KEYS, UP, false)
        assertEquals(listOf("traduci", "UP"), events)
    }

    @Test fun `rilascio anticipato annulla`() {
        detector.onKey(BOTH_VOLUME_KEYS, UP, true)
        detector.onKey(BOTH_VOLUME_KEYS, DOWN, true)
        detector.onKey(BOTH_VOLUME_KEYS, UP, false)
        assertNull(timer)
        detector.onKey(BOTH_VOLUME_KEYS, DOWN, false)
        assertEquals(emptyList<String>(), events)
    }
}
