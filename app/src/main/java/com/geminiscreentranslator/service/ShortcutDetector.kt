package com.geminiscreentranslator.service

enum class ShortcutMode(val label: String) {
    DOUBLE_VOLUME_DOWN("Doppia pressione di Volume Giù"),
    BOTH_VOLUME_KEYS("Volume Su + Volume Giù per 0,5 secondi"),
}

enum class VolumeKey { UP, DOWN }

/**
 * Riconosce le combinazioni trattenendo i tasti per un istante: se non era una combinazione
 * chiede a [Host] di regolare il volume. Lasciar passare subito i tasti cambierebbe il
 * volume a ogni traduzione e farebbe finire il pannello del volume nello screenshot.
 */
class ShortcutDetector(private val host: Host) {
    interface Host {
        fun trigger()
        fun adjustVolume(key: VolumeKey)

        /** Sostituisce il timer in corso; null lo annulla. Alla scadenza va chiamato [onTimer]. */
        fun setTimer(delayMs: Long?)
    }

    private enum class State { IDLE, PENDING, REPEATING, HOLDING, DONE }

    private val pressed = mutableSetOf<VolumeKey>()
    private var state = State.IDLE
    private var key = VolumeKey.DOWN

    /** Restituisce true se il tasto va sottratto al sistema. */
    fun onKey(mode: ShortcutMode, key: VolumeKey, isDown: Boolean): Boolean {
        if (mode == ShortcutMode.DOUBLE_VOLUME_DOWN && key == VolumeKey.UP) {
            if (isDown && state == State.PENDING) {
                host.adjustVolume(VolumeKey.DOWN)
                reset()
            }
            return false
        }
        if (isDown) {
            if (pressed.add(key)) onPress(mode, key) // false = ripetizione automatica
        } else {
            pressed.remove(key)
            onRelease(mode)
        }
        return true
    }

    private fun onPress(mode: ShortcutMode, key: VolumeKey) {
        val isDouble = mode == ShortcutMode.DOUBLE_VOLUME_DOWN
        when {
            isDouble && state == State.PENDING -> {
                move(State.DONE, null)
                host.trigger()
            }
            pressed.size == 2 -> move(State.HOLDING, HOLD_MS)
            else -> {
                this.key = key
                move(State.PENDING, if (isDouble) DOUBLE_PRESS_MS else CHORD_MS)
            }
        }
    }

    private fun onRelease(mode: ShortcutMode) {
        when (state) {
            // Nella doppia pressione il rilascio fa parte della sequenza: decide il timer.
            State.PENDING -> if (mode == ShortcutMode.BOTH_VOLUME_KEYS) {
                host.adjustVolume(key)
                move(State.IDLE, null)
            }
            State.REPEATING -> move(State.IDLE, null)
            State.HOLDING -> move(State.DONE, null)
            State.IDLE, State.DONE -> Unit
        }
        if (state == State.DONE && pressed.isEmpty()) state = State.IDLE
    }

    fun onTimer() {
        when (state) {
            State.PENDING -> {
                host.adjustVolume(key)
                if (key in pressed) move(State.REPEATING, FIRST_REPEAT_MS) else state = State.IDLE
            }
            State.REPEATING -> {
                host.adjustVolume(key)
                move(State.REPEATING, REPEAT_MS)
            }
            State.HOLDING -> {
                move(State.DONE, null)
                host.trigger()
            }
            State.IDLE, State.DONE -> Unit
        }
    }

    fun reset() {
        pressed.clear()
        move(State.IDLE, null)
    }

    private fun move(next: State, timerMs: Long?) {
        state = next
        host.setTimer(timerMs)
    }

    companion object {
        const val DOUBLE_PRESS_MS = 350L
        const val CHORD_MS = 200L
        const val HOLD_MS = 500L
        const val FIRST_REPEAT_MS = 200L
        const val REPEAT_MS = 70L
    }
}
