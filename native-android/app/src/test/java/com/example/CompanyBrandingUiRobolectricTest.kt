package com.example

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.CompanyBrandingRepository
import com.example.data.WorkspaceScope
import com.example.ui.screens.CompanyBrandingCard
import com.example.ui.screens.LocalCompanyBrandingRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en")
class CompanyBrandingUiRobolectricTest {
    @get:Rule val ui = createComposeRule()

    @Test fun companyNameCanBeSavedOnlyToTheDisplayedWorkspace() {
        val db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext<Context>())
        val repository = CompanyBrandingRepository(db)
        val scope = WorkspaceScope.Account("brand-ui")
        try {
            ui.setContent {
                CompositionLocalProvider(LocalCompanyBrandingRepository provides repository) {
                    MaterialTheme { CompanyBrandingCard(scope, { true }, allowLogoPicker = false) }
                }
            }
            ui.onNodeWithTag("company_branding_card").assertIsDisplayed()
            ui.onNodeWithTag("branding_name").performTextReplacement("Fixture Business")
            ui.onNodeWithTag("branding_save").performClick()
            ui.waitUntil(10_000) { runBlocking { repository.observe(scope).first() }?.companyName == "Fixture Business" }
            assertEquals("Fixture Business", runBlocking { repository.observe(scope).first() }?.companyName)
            assertNull(runBlocking { repository.observe(WorkspaceScope.Account("other-ui")).first() })
        } finally { db.close() }
    }
}
