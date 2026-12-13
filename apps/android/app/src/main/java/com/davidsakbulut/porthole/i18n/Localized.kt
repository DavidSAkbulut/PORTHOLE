package com.davidsakbulut.porthole.i18n

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.davidsakbulut.porthole.data.SettingsStore
import java.util.Locale

/**
 * The app language picked in Settings: [SYSTEM] follows the phone (Turkish
 * phones get Turkish, every other language the English default resources).
 *
 * Android 13+ keeps a per-app language itself (LocaleManager), which applies
 * to every context of the app and recreates the activity on a change. Older
 * versions have no such thing, so there the stored choice is applied by
 * wrapping contexts ([context]) and the activity is recreated by hand.
 */
object Localized {
    const val SYSTEM = "system"
    const val ENGLISH = "en"
    const val TURKISH = "tr"

    /** Settings order of the language choices. */
    val choices = listOf(SYSTEM, ENGLISH, TURKISH)

    /** Maps any stored value or BCP-47 tag list to one of [choices]. */
    fun normalize(tags: String?): String {
        val first = tags?.split(',')?.firstOrNull()?.trim().orEmpty()
        return when {
            first.isEmpty() || first == SYSTEM -> SYSTEM
            first.lowercase(Locale.ROOT).startsWith(TURKISH) -> TURKISH
            else -> ENGLISH
        }
    }

    /**
     * [base] with the chosen language applied. A no-op on Android 13+ (the
     * platform already did it) and when the system language is wanted.
     */
    fun context(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val language = normalize(SettingsStore.language(base))
        if (language == SYSTEM) return base
        // Only the locale is overridden; everything else keeps following the device.
        val override = Configuration().apply { setLocale(Locale.forLanguageTag(language)) }
        return base.createConfigurationContext(override)
    }

    /** Shortcut for a string in the chosen language from any context. */
    fun string(base: Context, @StringRes id: Int, vararg args: Any): String {
        val localized = context(base)
        return if (args.isEmpty()) localized.getString(id) else localized.getString(id, *args)
    }

    /** The language Android 13+ currently applies to the app (may have been set in system settings). */
    fun platformLanguage(context: Context): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Api33.get(context) else null

    /**
     * Switches the app to [language] right away. The caller has already stored
     * it in [SettingsStore].
     */
    fun apply(activity: Activity, language: String) {
        val tag = normalize(language)
        val locales = if (tag == SYSTEM) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag)
        AppCompatDelegate.setApplicationLocales(locales)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // AppCompatDelegate only reaches LocaleManager through an AppCompatActivity,
            // and MainActivity is a plain ComponentActivity, so call it directly.
            // The platform recreates the activity itself when the language changes.
            Api33.set(activity, tag)
        } else {
            activity.recreate()
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private object Api33 {
        fun get(context: Context): String {
            val locales = context.getSystemService(LocaleManager::class.java)?.applicationLocales
            return normalize(locales?.toLanguageTags())
        }

        fun set(context: Context, tag: String) {
            val list = if (tag == SYSTEM) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
            context.getSystemService(LocaleManager::class.java)?.applicationLocales = list
        }
    }
}
