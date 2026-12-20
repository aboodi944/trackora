package com.example.ui

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/** In-app language choice. An empty tag means "follow the phone's language". */
object AppLanguage {
    private const val PREFS = "trackora2_language"
    private const val KEY = "tag"
    private const val MIGRATED = "platform_locale_migrated"

    /** Supported languages, shown with their own names so anyone can find theirs. */
    val supported: List<Pair<String, String>> = listOf(
        "en" to "English",
        "ar" to "العربية",
        "es" to "Español",
        "fr" to "Français",
        "fa" to "فارسی",
        "ja" to "日本語"
    )

    private fun clean(tag: String): String = tag.takeIf { value ->
        supported.any { it.first == value }
    }.orEmpty()

    private fun preferences(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun legacyChoice(context: Context): String =
        clean(preferences(context).getString(KEY, "").orEmpty())

    fun current(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android Settings and Trackora's own picker share the same authoritative setting.
            val locales = context.getSystemService(LocaleManager::class.java)?.applicationLocales
            return clean(locales?.get(0)?.language.orEmpty())
        }
        return legacyChoice(context)
    }

    /** Move an existing 2.0 preference to Android 13+ once, without overriding an OS selection. */
    fun migrateLegacyChoice(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val prefs = preferences(context)
        if (prefs.getBoolean(MIGRATED, false)) return
        val manager = context.getSystemService(LocaleManager::class.java) ?: return
        val previous = legacyChoice(context)
        if (manager.applicationLocales.isEmpty && previous.isNotEmpty()) {
            manager.applicationLocales = LocaleList.forLanguageTags(previous)
        }
        prefs.edit().putBoolean(MIGRATED, true).commit()
    }

    fun set(context: Context, tag: String): Boolean {
        val value = clean(tag)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val manager = context.getSystemService(LocaleManager::class.java) ?: return false
            // The platform dispatches the configuration change and recreates the activity.
            manager.applicationLocales = LocaleList.forLanguageTags(value)
            preferences(context).edit().putString(KEY, value).putBoolean(MIGRATED, true).commit()
            return true
        }
        return preferences(context).edit().putString(KEY, value).commit()
    }

    /** Localized resources for older Android and explicit resource lookups. No global Locale mutation. */
    fun wrap(base: Context): Context {
        val tag = current(base)
        if (tag.isEmpty()) return base
        val locale = Locale.forLanguageTag(tag)
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(locale))
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}
