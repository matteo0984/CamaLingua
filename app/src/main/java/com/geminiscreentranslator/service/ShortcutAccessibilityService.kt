package com.geminiscreentranslator.service

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.geminiscreentranslator.data.SettingsStore

/** Intercetta soltanto i tasti volume; non legge il contenuto delle finestre. */
class ShortcutAccessibilityService : AccessibilityService(), ShortcutDetector.Host {
    private val handler = Handler(Looper.getMainLooper())
    private val detector = ShortcutDetector(this)
    private val timer = Runnable { detector.onTimer() }
    private var mode: ShortcutMode? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val key = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> VolumeKey.DOWN
            KeyEvent.KEYCODE_VOLUME_UP -> VolumeKey.UP
            else -> return false
        }
        val settings = SettingsStore.current
        val active = settings.shortcutEnabled && isScreenUsable() && !isInCall()
        if (!active || mode != settings.shortcutMode) detector.reset()
        mode = settings.shortcutMode
        return active && detector.onKey(settings.shortcutMode, key, event.action == KeyEvent.ACTION_DOWN)
    }

    override fun trigger() = TranslationTrigger.request(this)

    override fun adjustVolume(key: VolumeKey) {
        val direction = if (key == VolumeKey.UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        // SecurityException possibile se la regolazione attiverebbe Non disturbare.
        runCatching {
            audio().adjustSuggestedStreamVolume(
                direction, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI,
            )
        }
    }

    override fun setTimer(delayMs: Long?) {
        handler.removeCallbacks(timer)
        if (delayMs != null) handler.postDelayed(timer, delayMs)
    }

    private fun audio() = getSystemService(AudioManager::class.java)

    /** Durante squilli e chiamate i tasti restano al sistema (silenziare, volume voce). */
    private fun isInCall() = audio().mode != AudioManager.MODE_NORMAL

    private fun isScreenUsable(): Boolean =
        getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(KeyguardManager::class.java).isKeyguardLocked

    override fun onDestroy() {
        handler.removeCallbacks(timer)
        super.onDestroy()
    }

    companion object {
        fun isEnabled(context: Context): Boolean {
            val own = ComponentName(context, ShortcutAccessibilityService::class.java)
            return Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ).orEmpty().split(':').any { ComponentName.unflattenFromString(it) == own }
        }
    }
}
