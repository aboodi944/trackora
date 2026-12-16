package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.AssetViewModel
import com.example.ui.screens.LocalPeopleRepository
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en")
class PeopleUiRobolectricTest {
    @get:Rule val ui = createComposeRule()

    @Test fun directoryCanCreateSearchEditAndArchiveFromMore() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val inventory = AppDatabase.createInMemory(context)
        val people = PeopleDatabase.inMemory(context)
        val repo = PeopleRepository(people)
        val store = ViewModelStore()
        val owner = WorkspaceScope.Account("people-owner")
        try {
            val model = ViewModelProvider(store, AssetViewModel.provideFactory(AssetRepository(inventory.assetDao()),
                FakeAuthGateway(owner.uid)))[AssetViewModel::class.java]
            ui.setContent {
                CompositionLocalProvider(LocalPeopleRepository provides repo) {
                    MyApplicationTheme(darkTheme = false) { TrackoraApp(model) }
                }
            }
            ui.waitUntil(10_000) { model.inventoryState.value.scope == owner }
            fun click(tag: String) {
                ui.waitUntil(10_000) { ui.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithTag(tag).performClick()
            }
            click("nav_settings")
            click("open_people")
            click("people_add")
            ui.onNodeWithTag("people_name").performTextInput("Fixture Employee")
            click("people_save")
            ui.waitUntil(10_000) { ui.onAllNodes(hasText("Fixture Employee")).fetchSemanticsNodes().isNotEmpty() }
            val row = runBlocking { repo.load(owner) { true }!!.single() }
            ui.onNodeWithTag("people_search").performTextInput("no-match")
            ui.onNodeWithText("Fixture Employee").assertDoesNotExist()
            ui.onNodeWithTag("people_search").performTextClearance()
            click("people_edit_${row.id}")
            ui.onNodeWithTag("people_name").performTextReplacement("Updated Employee")
            click("people_save")
            ui.waitUntil(10_000) { ui.onAllNodes(hasText("Updated Employee")).fetchSemanticsNodes().isNotEmpty() }
            click("people_archive_${row.id}")
            click("people_confirm")
            ui.waitUntil(10_000) { ui.onAllNodes(hasText("Updated Employee")).fetchSemanticsNodes().isEmpty() }
            click("people_archived")
            ui.onNodeWithText("Updated Employee").assertExists()
            assertTrue(runBlocking { repo.load(owner) { true }!!.single().archived })
        } finally {
            store.clear()
            people.close()
            inventory.close()
        }
    }
}
