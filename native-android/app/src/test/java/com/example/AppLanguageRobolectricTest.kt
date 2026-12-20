package com.example

import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import androidx.test.core.app.ApplicationProvider
import com.example.ui.AppLanguage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32, 36], qualifiers = "en")
class AppLanguageRobolectricTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val original = Locale.getDefault()

    @After fun reset() {
        AppLanguage.set(context, "")
        context.getSharedPreferences("trackora2_language", Context.MODE_PRIVATE).edit().clear().commit()
        Locale.setDefault(original)
    }

    @Test fun followsPhoneLanguageByDefault() {
        assertEquals("", AppLanguage.current(context))
        assertEquals("Home", AppLanguage.wrap(context).getString(R.string.nav_home))
    }

    @Test fun everySupportedLanguageHasItsOwnStrings() {
        val expected = mapOf("en" to "Home", "ar" to "الرئيسية", "es" to "Inicio", "fr" to "Accueil",
            "fa" to "خانه", "ja" to "ホーム")
        for ((tag, _) in AppLanguage.supported) {
            AppLanguage.set(context, tag)
            assertEquals(tag, AppLanguage.current(context))
            assertEquals(tag, expected[tag], AppLanguage.wrap(context).getString(R.string.nav_home))
        }
    }

    @Test fun rightToLeftLanguagesFlipLayout() {
        for (tag in listOf("ar", "fa")) {
            AppLanguage.set(context, tag)
            assertEquals(android.view.View.LAYOUT_DIRECTION_RTL,
                AppLanguage.wrap(context).resources.configuration.layoutDirection)
        }
        AppLanguage.set(context, "ja")
        assertEquals(android.view.View.LAYOUT_DIRECTION_LTR,
            AppLanguage.wrap(context).resources.configuration.layoutDirection)
    }

    @Test @Config(sdk = [36])
    fun legacyPreferenceMigratesOnceAndPlatformSelectionRemainsAuthoritative() {
        val prefs = context.getSharedPreferences("trackora2_language", Context.MODE_PRIVATE)
        val manager = requireNotNull(context.getSystemService(LocaleManager::class.java))
        manager.applicationLocales = LocaleList.getEmptyLocaleList()
        prefs.edit().clear().putString("tag", "fa").commit()

        AppLanguage.migrateLegacyChoice(context)
        assertEquals("fa", AppLanguage.current(context))
        assertEquals("fa", manager.applicationLocales.toLanguageTags())

        // An external change from Android Settings must not be overwritten by the old choice.
        manager.applicationLocales = LocaleList.forLanguageTags("fr")
        AppLanguage.migrateLegacyChoice(context)
        assertEquals("fr", AppLanguage.current(context))
        AppLanguage.set(context, "")
        assertEquals("", manager.applicationLocales.toLanguageTags())
        AppLanguage.migrateLegacyChoice(context)
        assertEquals("", AppLanguage.current(context))
    }

    @Test @Config(sdk = [36])
    fun migrationPreservesExistingAndroidSettingsChoice() {
        val prefs = context.getSharedPreferences("trackora2_language", Context.MODE_PRIVATE)
        prefs.edit().clear().putString("tag", "fa").commit()
        val manager = requireNotNull(context.getSystemService(LocaleManager::class.java))
        manager.applicationLocales = LocaleList.forLanguageTags("ar")
        AppLanguage.migrateLegacyChoice(context)
        assertEquals("ar", AppLanguage.current(context))
    }

    @Test @Config(sdk = [32])
    fun legacyWrapperDoesNotChangeProcessLocaleAndSystemSelectionRestoresBaseContext() {
        val before = Locale.getDefault()
        AppLanguage.set(context, "ar")
        assertEquals("الرئيسية", AppLanguage.wrap(context).getString(R.string.nav_home))
        assertEquals(before, Locale.getDefault())
        AppLanguage.set(context, "")
        assertEquals(context, AppLanguage.wrap(context))
        assertEquals("Home", AppLanguage.wrap(context).getString(R.string.nav_home))
    }

    @Test fun unknownLanguageFallsBackToPhone() {
        AppLanguage.set(context, "xx")
        assertEquals("", AppLanguage.current(context))
    }
}
