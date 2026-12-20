package com.example.ui

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import java.util.Locale

/** In-app language choice. An empty tag means "follow the phone's language". */
object AppLanguage {
    private const val PREFS = "trackora2_language"
    private const val KEY = "tag"

    /** Supported languages, shown with their own names so anyone can find theirs. */
    val supported: List<Pair<String, String>> = listOf(
        "en" to "English",
        "ar" to "العربية",
        "es" to "Español",
        "fr" to "Français",
        "fa" to "فارسی",
        "ja" to "日本語"
    )

    fun current(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
            .takeIf { tag -> tag.isEmpty() || supported.any { it.first == tag } }.orEmpty()

    fun set(context: Context, tag: String): Boolean {
        val clean = if (supported.any { it.first == tag }) tag else ""
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, clean).commit()
    }

    /** Returns a context whose resources use the chosen language, or [base] when following the phone. */
    fun wrap(base: Context): Context {
        val tag = current(base)
        if (tag.isEmpty()) return base
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(locale))
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}
