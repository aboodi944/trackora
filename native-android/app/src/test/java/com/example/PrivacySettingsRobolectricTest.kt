package com.example

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.example.ui.screens.PrivacyAndAccountCard
import com.example.ui.screens.TrackoraPublicLinks
import com.example.ui.screens.TrackoraPublicPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PrivacySettingsRobolectricTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `privacy actions are available without sign in and use fixed pages`() {
        val opened = mutableListOf<TrackoraPublicPage>()
        compose.setContent {
            MaterialTheme { PrivacyAndAccountCard { opened += it; true } }
        }

        compose.onNodeWithTag("privacy_account_card").assertIsDisplayed()
        compose.onNodeWithTag("open_privacy_policy").performClick()
        compose.onNodeWithTag("open_account_deletion").performClick()

        assertEquals(
            listOf(TrackoraPublicPage.PRIVACY_POLICY, TrackoraPublicPage.ACCOUNT_DELETION),
            opened
        )
        assertTrue(TrackoraPublicPage.PRIVACY_POLICY.url.startsWith("https://"))
        assertTrue(TrackoraPublicPage.ACCOUNT_DELETION.url.startsWith("https://"))
    }

    @Test fun `failed browser launch shows feedback`() {
        compose.setContent {
            MaterialTheme { PrivacyAndAccountCard { false } }
        }
        compose.onNodeWithTag("open_account_deletion").performClick()
        compose.onNodeWithTag("privacy_link_error").assertIsDisplayed()
    }

    @Test fun `external intent is browsable and contains no account data`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()

        assertTrue(TrackoraPublicLinks.open(activity, TrackoraPublicPage.ACCOUNT_DELETION))

        val intent = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertTrue(intent.categories.contains(Intent.CATEGORY_BROWSABLE))
        assertEquals(TrackoraPublicPage.ACCOUNT_DELETION.url, intent.dataString)
        assertEquals(null, intent.data?.query)
    }
}
