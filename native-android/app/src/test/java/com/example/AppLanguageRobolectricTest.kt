package com.example

import android.content.Context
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
@Config(sdk = [36], qualifiers = "en")
class AppLanguageRobolectricTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val original = Locale.getDefault()

    @After fun reset() {
        AppLanguage.set(context, "")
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

    @Test fun unknownLanguageFallsBackToPhone() {
        AppLanguage.set(context, "xx")
        assertEquals("", AppLanguage.current(context))
    }
}
