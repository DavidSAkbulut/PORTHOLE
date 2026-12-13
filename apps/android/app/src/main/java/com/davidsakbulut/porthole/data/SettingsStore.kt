package com.davidsakbulut.porthole.data

import android.content.Context
import com.davidsakbulut.porthole.i18n.Localized
import com.davidsakbulut.porthole.pairing.Pairing

data class Settings(
    val pointerSpeed: Float = 1.6f,
    val haptics: Boolean = true,
    val keepScreenOn: Boolean = false,
    val autoReconnect: Boolean = true,
    /** One of [Localized.choices]. */
    val language: String = Localized.SYSTEM,
)

/** Remembers the paired PC and the user's settings between launches. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadPairing(): Pairing? {
        val host = prefs.getString("host", null) ?: return null
        val token = prefs.getString("token", null) ?: return null
        return Pairing(
            transport = prefs.getString("transport", "wifi") ?: "wifi",
            host = host,
            port = prefs.getInt("port", Pairing.DEFAULT_PORT),
            token = token,
            name = prefs.getString("name", host) ?: host,
            channel = prefs.getInt("channel", 0),
        )
    }

    fun savePairing(p: Pairing) {
        prefs.edit()
            .putString("transport", p.transport)
            .putString("host", p.host)
            .putInt("port", p.port)
            .putString("token", p.token)
            .putString("name", p.name)
            .putInt("channel", p.channel)
            .apply()
    }

    fun clearPairing() {
        prefs.edit().remove("transport").remove("host").remove("port").remove("token").remove("name").remove("channel").apply()
    }

    fun loadSettings() = Settings(
        pointerSpeed = prefs.getFloat("pointer_speed", 1.6f),
        haptics = prefs.getBoolean("haptics", true),
        keepScreenOn = prefs.getBoolean("keep_screen_on", false),
        autoReconnect = prefs.getBoolean("auto_reconnect", true),
        language = Localized.normalize(prefs.getString(KEY_LANGUAGE, Localized.SYSTEM)),
    )

    fun saveSettings(s: Settings) {
        prefs.edit()
            .putFloat("pointer_speed", s.pointerSpeed)
            .putBoolean("haptics", s.haptics)
            .putBoolean("keep_screen_on", s.keepScreenOn)
            .putBoolean("auto_reconnect", s.autoReconnect)
            .putString(KEY_LANGUAGE, s.language)
            .apply()
    }

    companion object {
        private const val PREFS = "porthole"
        private const val KEY_LANGUAGE = "language"

        /** The stored language choice, readable before any activity or ViewModel exists. */
        fun language(context: Context): String? =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LANGUAGE, Localized.SYSTEM)
    }
}
