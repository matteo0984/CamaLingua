package com.geminiscreentranslator.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import com.geminiscreentranslator.gemini.GeminiModels
import com.geminiscreentranslator.service.ShortcutMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class Engine { INSTANT, GEMINI }

data class Settings(
    val engine: Engine = Engine.INSTANT,
    /** Con il traduttore immediato continua a tradurre mentre si scorre. */
    val followScroll: Boolean = true,
    /** Lingua in cui tradurre. */
    val target: String = TargetLanguage.DEFAULT,
    val apiKey: String = "",
    val model: String = GeminiModels.DEFAULT,
    val floatingEnabled: Boolean = false,
    val shortcutEnabled: Boolean = false,
    val shortcutMode: ShortcutMode = ShortcutMode.DOUBLE_VOLUME_DOWN,
)

/** Impostazioni locali, condivise tra interfaccia e servizi dello stesso processo. */
object SettingsStore {
    private lateinit var prefs: SharedPreferences
    private val state = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = state.asStateFlow()
    val current: Settings get() = state.value

    fun init(context: Context) {
        prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        state.value = Settings(
            engine = Engine.entries.firstOrNull { it.name == prefs.getString("engine", null) } ?: Engine.INSTANT,
            followScroll = prefs.getBoolean("follow_scroll", true),
            target = prefs.getString("target", null)?.takeIf { it in TargetLanguage.codes } ?: TargetLanguage.DEFAULT,
            apiKey = readApiKey(),
            model = prefs.getString("model", null) ?: GeminiModels.DEFAULT,
            floatingEnabled = prefs.getBoolean("floating", false),
            shortcutEnabled = prefs.getBoolean("shortcut", false),
            shortcutMode = ShortcutMode.entries.firstOrNull { it.name == prefs.getString("shortcut_mode", null) }
                ?: ShortcutMode.DOUBLE_VOLUME_DOWN,
        )
    }

    private fun readApiKey(): String {
        val stored = prefs.getString("api_key", null) ?: return ""
        return runCatching { KeyCipher.decrypt(stored) }
            .onFailure { Log.w("SettingsStore", "API key non decifrabile, va reinserita", it) }
            .getOrDefault("")
    }

    /** Restituisce false se il Keystore del dispositivo non riesce a cifrare la chiave. */
    fun setApiKey(value: String): Boolean {
        val encrypted = if (value.isEmpty()) null else {
            runCatching { KeyCipher.encrypt(value) }.getOrElse {
                Log.e("SettingsStore", "Cifratura API key fallita", it)
                return false
            }
        }
        prefs.edit { putString("api_key", encrypted) }
        state.update { it.copy(apiKey = value) }
        return true
    }

    fun setEngine(value: Engine) {
        prefs.edit { putString("engine", value.name) }
        state.update { it.copy(engine = value) }
    }

    fun setFollowScroll(value: Boolean) {
        prefs.edit { putBoolean("follow_scroll", value) }
        state.update { it.copy(followScroll = value) }
    }

    fun setTarget(value: String) {
        prefs.edit { putString("target", value) }
        state.update { it.copy(target = value) }
    }

    fun setModel(value: String) {
        prefs.edit { putString("model", value) }
        state.update { it.copy(model = value) }
    }

    fun setFloatingEnabled(value: Boolean) {
        prefs.edit { putBoolean("floating", value) }
        state.update { it.copy(floatingEnabled = value) }
    }

    fun setShortcutEnabled(value: Boolean) {
        prefs.edit { putBoolean("shortcut", value) }
        state.update { it.copy(shortcutEnabled = value) }
    }

    fun setShortcutMode(value: ShortcutMode) {
        prefs.edit { putString("shortcut_mode", value.name) }
        state.update { it.copy(shortcutMode = value) }
    }

    /** Posizione del pulsante: lato e altezza relativa, validi anche dopo una rotazione. */
    var bubbleOnRight: Boolean
        get() = prefs.getBoolean("bubble_right", true)
        set(value) = prefs.edit { putBoolean("bubble_right", value) }

    var bubbleYFraction: Float
        get() = prefs.getFloat("bubble_y", 0.4f)
        set(value) = prefs.edit { putFloat("bubble_y", value) }

    /** Posizione della barra comandi come frazione dello spazio disponibile. */
    var barX: Float
        get() = prefs.getFloat("bar_x", 0.5f)
        set(value) = prefs.edit { putFloat("bar_x", value) }

    var barY: Float
        get() = prefs.getFloat("bar_y", 0.94f)
        set(value) = prefs.edit { putFloat("bar_y", value) }
}
