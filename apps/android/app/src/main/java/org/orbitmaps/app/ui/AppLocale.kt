package org.orbitmaps.app.ui

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import java.util.Locale

/**
 * The app's in-app language, applied without AppCompat (the app is plain Compose
 * on a platform theme, no AppCompat) and without a new dependency.
 *
 * English is the default: an empty language tag means "follow the system
 * language", exactly the device behaviour before this existed, so nothing
 * changes for anyone who never opens the picker. A tag such as "es" or "pt-BR"
 * overrides it for this app only.
 *
 * [wrap] overrides the locale of a Context's resources (so `getString`, layout
 * direction and formatting follow the chosen language); it is applied in
 * `attachBaseContext` of the Application and every Activity. [applyDefault] sets
 * the process-wide [Locale.getDefault], which the navigation voice
 * ([org.orbitmaps.app.nav.VoiceLanguage]) and the guidance phrasing
 * ([org.orbitmaps.guidance.phrasing.Phrasebooks]) read, so the spoken language
 * follows the UI language with no extra plumbing.
 *
 * Reads the stored tag straight from SharedPreferences because attachBaseContext
 * runs before the settings store exists; [PREFS] and [KEY] mirror the store's
 * file name and `K_UI_LANGUAGE` key.
 */
object AppLocale {
    /** Follow the system language. */
    const val SYSTEM: String = ""

    /** SharedPreferences file and key, in step with settings/Settings.kt. */
    const val PREFS: String = "orbit"
    const val KEY: String = "ui_language"

    /**
     * The languages the app ships UI and voice for, English first. Matches the
     * locale resource folders (values, values-hi, …) and the guidance phrasebooks.
     */
    val supported: List<String> = listOf("en", "hi", "es", "fr", "de", "pt", "ar", "zh", "ja", "ru", "id")

    /** The device languages as they were before any override, for restoring "Follow system". */
    @Volatile
    private var systemDefault: LocaleList? = null

    /** Remember the device locales once (call as early as possible, in attachBaseContext). */
    fun rememberSystemDefault(context: Context) {
        if (systemDefault == null) {
            val configured = context.resources.configuration.locales
            if (!configured.isEmpty) systemDefault = configured
        }
    }

    /** The stored language tag ("" = follow system). */
    fun stored(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, SYSTEM) ?: SYSTEM

    /**
     * A context whose resources resolve strings in [tag]; [base] unchanged when
     * [tag] is blank (follow system). Use in attachBaseContext.
     */
    fun wrap(base: Context, tag: String): Context {
        rememberSystemDefault(base)
        if (tag.isBlank()) return base
        val locale = Locale.forLanguageTag(tag)
        val config = Configuration(base.resources.configuration)
        val list = LocaleList(locale)
        config.setLocales(list)
        return base.createConfigurationContext(config)
    }

    /**
     * Make process-wide code (the navigation voice, the guidance phrasing, units)
     * follow [tag]; a blank tag restores the remembered system default.
     */
    fun applyDefault(tag: String) {
        if (tag.isBlank()) {
            val system = systemDefault
            if (system != null && !system.isEmpty) {
                LocaleList.setDefault(system)
                Locale.setDefault(system[0])
            }
            return
        }
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        LocaleList.setDefault(LocaleList(locale))
    }

    /** The name of a language in its own script ("Español", "हिन्दी"), for the picker. */
    fun autonym(tag: String): String = when (tag) {
        "en" -> "English"
        "hi" -> "हिन्दी"
        "es" -> "Español"
        "fr" -> "Français"
        "de" -> "Deutsch"
        "pt" -> "Português"
        "ar" -> "العربية"
        "zh" -> "中文"
        "ja" -> "日本語"
        "ru" -> "Русский"
        "id" -> "Bahasa Indonesia"
        else -> Locale.forLanguageTag(tag).getDisplayName(Locale.forLanguageTag(tag))
    }
}
