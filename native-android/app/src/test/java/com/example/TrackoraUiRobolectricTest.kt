package com.example

import android.content.Context
import com.example.data.SyncOutcome
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelProvider
import androidx.room.withTransaction
import com.example.data.ActiveCustody
import com.example.data.CustodyEvent
import android.content.res.Configuration
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.runtime.mutableStateOf
import com.example.ui.theme.ThemeMode
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.AssetRepository
import com.example.ui.AssetViewModel
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import com.example.data.AssetDraft
import com.example.data.AssetEntity
import com.example.data.AssetValidationError
import com.example.data.AssetValidator
import androidx.compose.ui.semantics.LiveRegionMode
import com.example.data.AssetCategory
import com.example.data.AssetWriteResult
import com.example.data.WorkspaceScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TrackoraUiRobolectricTest {

    private val composeRule = createComposeRule()

    private lateinit var db: AppDatabase
    private val store = ViewModelStore()
    private lateinit var viewModel: AssetViewModel

    // Dispose the Compose host and its collectors before closing the Room fixture.
    // Keep @Before inside the Compose rule so initialization runs in the same test context.
    @get:Rule
    val rules: TestRule = RuleChain.outerRule(object : ExternalResource() {
        override fun after() {
            try {
                store.clear()
            } finally {
                if (this@TrackoraUiRobolectricTest::db.isInitialized) db.close()
            }
        }
    }).around(composeRule)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        viewModel = ViewModelProvider(store, AssetViewModel.provideFactory(AssetRepository(db.assetDao()), FakeAuthGateway()))[AssetViewModel::class.java]
    }

    private fun checkSyncLabels(running: String, pending: String, off: String, outcome: SyncOutcome = SyncOutcome.RETRY) {
        val response = kotlinx.coroutines.CompletableDeferred<SyncOutcome>()
        val gateway = FakeAuthGateway("test_owner")
        val factory = AssetViewModel.provideFactory(AssetRepository(db.assetDao()), gateway) { _, _ -> response.await() }
        val account = ViewModelProvider(store, factory)["sync", AssetViewModel::class.java]
        composeRule.setContent {
            MyApplicationTheme { com.example.ui.screens.SettingsScreen(account) }
        }
        fun status(label: String) {
            composeRule.onNodeWithTag("settings_sync_status").performScrollTo().assertIsDisplayed().assertTextContains(label)
        }
        status(running)
        composeRule.runOnIdle { response.complete(outcome) }
        status(pending)
        composeRule.runOnIdle { account.stopTestSync() }
        status(off)
    }

    @Test @Config(qualifiers = "en")
    fun settingsShowsSyncAndPause() = checkSyncLabels("Syncing…", "Retry pending", "Off")

    @Test @Config(qualifiers = "ar-ldrtl")
    fun settingsShowsSyncAndPauseInArabic() = checkSyncLabels("جارٍ المزامنة…", "بانتظار إعادة المحاولة", "متوقفة")

    @Test @Config(qualifiers = "en")
    fun conflictStatus() = checkSyncLabels("Syncing…", "Sync conflict", "Off", SyncOutcome.CONFLICT)

    @Test @Config(qualifiers = "ar-ldrtl")
    fun conflictStatusArabic() = checkSyncLabels("جارٍ المزامنة…", "تعارض في المزامنة", "متوقفة", SyncOutcome.CONFLICT)

    @Test @Config(qualifiers = "en")
    fun localOnlyStatus() = checkSyncLabels("Syncing…", "Local-only assets", "Off", SyncOutcome.LOCAL_ONLY)

    @Test @Config(qualifiers = "ar-ldrtl")
    fun localOnlyStatusArabic() = checkSyncLabels("جارٍ المزامنة…", "أصول محلية فقط", "متوقفة", SyncOutcome.LOCAL_ONLY)

    @Test @Config(qualifiers = "en")
    fun appearancePickerChangesSelectedThemeWithoutChangingWorkspace() {
        val mode = mutableStateOf(ThemeMode.SYSTEM)
        val scope = viewModel.inventoryState.value.scope
        composeRule.setContent {
            MyApplicationTheme(darkTheme = mode.value.isDark(false)) {
                com.example.ui.screens.SettingsScreen(
                    viewModel, mode.value, onThemeModeChange = { mode.value = it }
                )
            }
        }
        composeRule.onNodeWithTag("theme_system").performScrollTo().assertIsSelected()
        composeRule.onNodeWithTag("theme_dark").performScrollTo().performClick().assertIsSelected()
        composeRule.onNodeWithTag("theme_light").performScrollTo().performClick().assertIsSelected()
        composeRule.runOnIdle {
            assertTrue(mode.value == ThemeMode.LIGHT)
            assertTrue(viewModel.inventoryState.value.scope == scope)
        }
    }

    @Test
    fun settingsGridAdaptsForWidthAndLargeText() {
        assertTrue(com.example.ui.screens.settingsColumnCount(319f, 1f) == 1)
        assertTrue(com.example.ui.screens.settingsColumnCount(320f, 1f) == 2)
        assertTrue(com.example.ui.screens.settingsColumnCount(619f, 1f) == 2)
        assertTrue(com.example.ui.screens.settingsColumnCount(620f, 1f) == 3)
        assertTrue(com.example.ui.screens.settingsColumnCount(800f, 1.3f) == 1)
    }

    private fun checkCompactMore(dark: Boolean, rtl: Boolean, wide: Boolean) {
        val scope = viewModel.inventoryState.value.scope
        composeRule.setContent {
            MyApplicationTheme(darkTheme = dark) { TrackoraApp(viewModel = viewModel) }
        }
        composeRule.onNodeWithTag("nav_settings").performClick().assertIsSelected()
        val people = composeRule.onNodeWithTag("open_people").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val custody = composeRule.onNodeWithTag("open_custody").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val first = people.fetchSemanticsNode().boundsInRoot
        val second = custody.fetchSemanticsNode().boundsInRoot
        assertTrue(first.top == second.top)
        assertTrue(if (rtl) first.left > second.left else first.left < second.left)
        val reminder = composeRule.onNodeWithTag("open_reminders").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        assertTrue(if (wide) reminder.top == first.top else reminder.top > first.top)

        // All real lower destinations and controls remain reachable through the real scroll container.
        listOf("open_loans", "open_reservations", "open_repairs", "open_locations",
            "open_consumables", "open_licenses", "open_plans", "open_data",
            "theme_system", "language_system", "open_privacy_policy", "open_account_deletion")
            .forEach { tag -> composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed() }
        people.performScrollTo().performClick()
        composeRule.onNodeWithTag("people_screen").assertIsDisplayed()
        composeRule.runOnIdle { assertTrue(viewModel.inventoryState.value.scope == scope) }
    }

    @Test @Config(qualifiers = "en-w360dp-h800dp")
    fun compactMoreHasTwoColumnsAndKeepsRealRoutes() = checkCompactMore(false, false, false)

    @Test @Config(qualifiers = "ar-ldrtl-w1280dp-h900dp")
    fun compactMoreUsesThreeRtlColumnsAndKeepsRealRoutes() = checkCompactMore(true, true, true)

    @Test
    fun `home starts clean and empty with no seeded assets`() {
        composeRule.setContent {
            MyApplicationTheme {
                TrackoraApp(viewModel = viewModel)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("home_empty_card").assertIsDisplayed()
        composeRule.onNodeWithTag("home_add_asset_button").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_status_card").assertIsDisplayed()
    }

    private fun checkExpressiveDashboard(darkTheme: Boolean) {
        val scope = viewModel.inventoryState.value.scope
        // A deterministic local fixture tests the display of existing business statuses:
        // no production mutations, custody bypass or other-workspace counts.
        val assigned = com.example.data.AssetEntity(
            id = "assigned", workspaceId = scope.id, assetTag = "000042", normalizedTag = "000042",
            manufacturer = "Dell", model = "Latitude", location = "Lab",
            category = com.example.data.AssetCategory.LAPTOP.storageKey,
            availability = com.example.data.AssetAvailability.ASSIGNED.storageKey,
            createdAt = 1L, updatedAt = 4L
        )
        runBlocking {
            val dao = db.assetDao()
            dao.insertAsset(assigned)
            dao.insertAsset(assigned.copy(id = "available", assetTag = "000043", normalizedTag = "000043",
                availability = com.example.data.AssetAvailability.AVAILABLE.storageKey, updatedAt = 3L))
            dao.insertAsset(assigned.copy(id = "archived", assetTag = "000044", normalizedTag = "000044",
                isArchived = true, archivedAt = 2L, updatedAt = 2L))
            dao.insertAsset(assigned.copy(id = "foreign", workspaceId = "other-fixture-workspace",
                assetTag = "000045", normalizedTag = "000045", updatedAt = 5L))
        }
        var inventoryNavigations = 0
        var scanNavigations = 0
        var addNavigations = 0
        var detailId: String? = null
        composeRule.setContent {
            MyApplicationTheme(darkTheme = darkTheme) {
                com.example.ui.screens.HomeScreen(viewModel,
                    onNavigateToAssets = { inventoryNavigations++ },
                    onNavigateToScan = { scanNavigations++ },
                    onNavigateToAdd = { addNavigations++ },
                    onNavigateToDetail = { detailId = it })
            }
        }
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasTestTag("home_active_count"), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        val expectedShare = ApplicationProvider.getApplicationContext<Context>()
            .getString(R.string.home_assigned_share, 50)
        composeRule.onNodeWithTag("home_active_count", useUnmergedTree = true).assertTextEquals("2")
        composeRule.onNodeWithTag("home_assigned_share", useUnmergedTree = true).assertTextEquals(expectedShare)
        composeRule.onNodeWithTag("home_view_assets_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("home_metric_assigned").assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertTrue(inventoryNavigations == 2)
            val inventory = viewModel.inventoryState.value
            assertTrue(inventory.scope == scope)
            assertTrue(inventory.selectedAvailability == com.example.data.AssetAvailability.ASSIGNED)
            assertTrue(inventory.computeFilteredAssets().single().id == "assigned")
        }
        composeRule.onNodeWithTag("home_scan_button").assertHeightIsAtLeast(48.dp).performClick()
        composeRule.onNodeWithTag("home_add_asset_button").assertHeightIsAtLeast(48.dp).performClick()
        composeRule.runOnIdle {
            assertTrue(scanNavigations == 1 && addNavigations == 1)
            assertTrue(viewModel.inventoryState.value.scope == scope)
            assertTrue(viewModel.inventoryState.value.selectedAvailability == null)
        }
        composeRule.onNodeWithTag("home_dashboard_list").performScrollToNode(hasTestTag("home_recent_000042"))
        composeRule.onNodeWithTag("home_recent_tag_000042", useUnmergedTree = true).assertTextEquals("000042")
        composeRule.onNodeWithTag("home_recent_000042").performClick()
        composeRule.runOnIdle { assertTrue(detailId == "assigned") }
    }

    @Test @Config(qualifiers = "en-w360dp-h900dp")
    fun expressiveDashboardShowsScopedMetricsAndRealActions() = checkExpressiveDashboard(false)

    @Test @Config(qualifiers = "ar-ldrtl-w360dp-h900dp")
    fun expressiveDashboardPreservesArabicDarkMetricsAndTag() = checkExpressiveDashboard(true)

    private fun checkOriginalHeader(darkTheme: Boolean) {
        val scope = viewModel.inventoryState.value.scope
        composeRule.setContent {
            MyApplicationTheme(darkTheme = darkTheme) {
                TrackoraApp(viewModel = viewModel)
            }
        }
        composeRule.onNodeWithTag("home_brand_title").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace_switcher_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithTag("workspace_option_${scope.id}").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("home_empty_card").assertIsDisplayed()
        composeRule.runOnIdle { assertTrue(viewModel.inventoryState.value.scope == scope) }
    }

    @Test @Config(qualifiers = "en-w360dp-h800dp")
    fun originalHeaderKeepsWorkspaceActionOnCompactPhone() = checkOriginalHeader(false)

    @Test @Config(qualifiers = "ar-ldrtl-w360dp-h800dp")
    fun originalHeaderKeepsWorkspaceActionInArabicDark() = checkOriginalHeader(true)

    @Test @Config(qualifiers = "en-w800dp-h900dp")
    fun tabletUsesOriginalCompactRailAndKeepsWorkingDestinations() {
        composeRule.setContent {
            MyApplicationTheme { TrackoraApp(viewModel = viewModel) }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("primary_navigation_compact").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_navigation").assertDoesNotExist()
        composeRule.onNodeWithTag("nav_home").assertIsSelected()

        composeRule.onNodeWithTag("nav_assets").performClick().assertIsSelected()
        composeRule.onNodeWithTag("nav_audits").performClick().assertIsSelected()
        composeRule.onNodeWithTag("audit_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_settings").performClick().assertIsSelected()
        composeRule.onNodeWithTag("nav_home").performClick().assertIsSelected()
        composeRule.onNodeWithTag("home_empty_card").assertIsDisplayed()

        // A detail/form destination must have the full screen, as on phones.
        composeRule.onNodeWithTag("home_add_asset_button").performClick()
        composeRule.onNodeWithTag("primary_navigation_compact").assertDoesNotExist()
        composeRule.onNodeWithTag("input_asset_tag").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "ar-ldrtl-w1024dp-h900dp")
    fun wideArabicDarkLayoutUsesExpandedRailAndRealNavigation() {
        composeRule.setContent {
            MyApplicationTheme(darkTheme = true) { TrackoraApp(viewModel = viewModel) }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("primary_navigation_expanded").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_navigation").assertDoesNotExist()
        composeRule.onNodeWithTag("nav_home").assertIsSelected()
        composeRule.onNodeWithTag("nav_audits").performClick().assertIsSelected()
        composeRule.onNodeWithTag("audit_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_home").performClick().assertIsSelected()
        composeRule.onNodeWithTag("home_empty_card").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "ar-ldrtl-w800dp-h320dp")
    fun compactRailInLargeArabicTextKeepsLabelsReadableAndDestinationsReachable() {
        val scope = viewModel.inventoryState.value.scope
        val context = ApplicationProvider.getApplicationContext<Context>()
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                MyApplicationTheme(darkTheme = true) { TrackoraApp(viewModel = viewModel) }
            }
        }
        composeRule.onNodeWithTag("primary_navigation_compact").assertIsDisplayed()
            .assertWidthIsAtLeast(176.dp)
        composeRule.onNodeWithTag("bottom_navigation").assertDoesNotExist()
        for ((tag, resource) in listOf(
            "nav_home" to R.string.nav_home,
            "nav_assets" to R.string.nav_assets,
            "nav_audits" to R.string.nav_audits,
            "nav_settings" to R.string.nav_settings
        )) {
            composeRule.onNodeWithTag(tag).performScrollTo()
                .assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val layouts = mutableListOf<TextLayoutResult>()
            composeRule.onNode(
                hasText(context.getString(resource), substring = false) and hasAnyAncestor(hasTestTag(tag)),
                useUnmergedTree = true
            ).assertWidthIsAtLeast(128.dp)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                    assertTrue(action(layouts))
                }
            assertTrue(tag, layouts.isNotEmpty())
            assertTrue("$tag layout: ${layouts.map { "widthOverflow=${it.didOverflowWidth}, heightOverflow=${it.didOverflowHeight}, size=${it.size}, lines=${it.lineCount}" }}",
                layouts.none { it.hasVisualOverflow })
        }
        composeRule.onNodeWithTag("nav_settings").performScrollTo().performClick().assertIsSelected()
        composeRule.onNodeWithTag("nav_home").performScrollTo().performClick().assertIsSelected()
        composeRule.runOnIdle { assertEquals(scope, viewModel.inventoryState.value.scope) }
    }

    @Test @Config(qualifiers = "en-w1280dp-h900dp")
    fun largeScreenShowsDeviceListAndDetailsSideBySide() = checkDetailTablet(dark = false)

    @Test @Config(qualifiers = "ar-ldrtl-w1280dp-h900dp")
    fun arabicDarkTabletDetailKeepsExactValuesAndMirrorsIdentityTiles() = checkDetailTablet(dark = true)

    private fun checkDetailTablet(dark: Boolean) {
        runBlocking {
            AssetRepository(db.assetDao()).createAsset(viewModel.inventoryState.value.scope.id,
                AssetDraft("IT-0901", "Dell", "Latitude", "0042", "Lab"))
        }
        composeRule.setContent { MyApplicationTheme(darkTheme = dark) { TrackoraApp(viewModel = viewModel) } }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_assets").performClick()
        composeRule.onNodeWithTag("assets_two_pane").assertIsDisplayed()
        composeRule.onNodeWithTag("assets_detail_pane").assertIsDisplayed()
        if (!dark) composeRule.onNodeWithText("Select a device to see its details here.").assertIsDisplayed()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("asset_item_IT-0901")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("asset_item_IT-0901").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("detail_serial_value")).fetchSemanticsNodes().isNotEmpty()
        }
        // The list stays on screen next to the details.
        composeRule.onNodeWithTag("asset_item_IT-0901").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_serial_value").assertTextEquals("0042")
        composeRule.onNodeWithTag("detail_location_value").assertTextEquals("Lab")
        composeRule.onNodeWithTag("detail_asset_tag_value").assertTextEquals("IT-0901")
        composeRule.onNodeWithTag("nav_assets").assertIsSelected()
        val card = composeRule.onNodeWithTag("detail_identity_card").getUnclippedBoundsInRoot()
        assertTrue(card.right - card.left <= 600.dp)
        val serial = composeRule.onNodeWithTag("detail_serial_tile").getUnclippedBoundsInRoot()
        val location = composeRule.onNodeWithTag("detail_location_tile").getUnclippedBoundsInRoot()
        assertTrue(serial.top == location.top)
        assertTrue(if (dark) serial.left > location.left else serial.left < location.left)
        val print = composeRule.onNodeWithTag("print_label_button").performScrollTo()
            .assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val metadata = composeRule.onNodeWithTag("detail_metadata_card").getUnclippedBoundsInRoot()
        assertTrue(print.getUnclippedBoundsInRoot().top < metadata.top)
        print.performClick()
        composeRule.onNodeWithTag("save_label_pdf").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "en-w360dp-h800dp")
    fun autoTagPreservesManualAndScannedValuesAndSavesOnlyOnConfirmation() {
        val opened = viewModel.inventoryState.value
        val scanner: suspend (Context) -> String? = { "0000821" }
        composeRule.setContent {
            CompositionLocalProvider(com.example.ui.screens.LocalAssetScanner provides scanner) {
                MyApplicationTheme { TrackoraApp(viewModel) }
            }
        }
        composeRule.onNodeWithTag("home_add_asset_button").performClick()
        val auto = composeRule.onNodeWithTag("auto_asset_tag")
        val tag = composeRule.onNodeWithTag("input_asset_tag")
        fun exactTag() = tag.fetchSemanticsNode().config[SemanticsProperties.EditableText].text
        auto.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertIsEnabled()
        assertEquals("", exactTag())
        tag.performTextInput("009-MANUAL")
        auto.assertIsNotEnabled()
        assertEquals("009-MANUAL", exactTag())
        tag.performTextClearance()
        composeRule.onNodeWithTag("scan_tag", useUnmergedTree = true).performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasTestTag("scan_use")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("scan_use").assertIsDisplayed().performClick()
        assertEquals("0000821", exactTag())
        auto.assertIsNotEnabled()
        tag.performTextClearance()
        auto.performScrollTo().assertIsEnabled().performClick().assertIsNotEnabled()
        val suggested = exactTag()
        assertTrue(suggested.matches(Regex("TAG-[1-9][0-9]{4}")))
        // A suggestion is not an asset, has no persisted tag, and creates no mutation.
        assertEquals(0, runBlocking { db.assetDao().workspaceAssetCount(opened.scope.id) })
        assertTrue(runBlocking { db.assetDao().getPendingMutationsForWorkspace(opened.scope.id) }.isEmpty())
        composeRule.onNodeWithTag("input_manufacturer").performScrollTo().performTextInput("Dell")
        composeRule.onNodeWithTag("input_model").performScrollTo().performTextInput("Fixture")
        composeRule.onNodeWithTag("input_serial").performScrollTo().performTextInput("000192")
        composeRule.onNodeWithTag("save_asset_button").performScrollTo().performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasTestTag("asset_form_identity_section")).fetchSemanticsNodes().isEmpty()
        }
        val saved = requireNotNull(runBlocking {
            db.assetDao().getAssetByNormalizedTag(opened.scope.id,
                com.example.data.AssetValidator.normalizeTag(suggested))
        })
        assertEquals(suggested, saved.assetTag)
        assertEquals("000192", saved.serialNumber)
        assertEquals(opened.scope.id, saved.workspaceId)

        composeRule.onNodeWithTag("nav_assets").performClick()
        val savedCard = hasTestTag("asset_item_$suggested")
        composeRule.waitUntil(10_000) {
            val cardPresent = composeRule.onAllNodes(savedCard).fetchSemanticsNodes().isNotEmpty()
            val state = viewModel.inventoryState.value
            cardPresent && state.scope == opened.scope && state.generation == opened.generation &&
                state.assets.any { it.id == saved.id }
        }
        composeRule.onNodeWithTag("asset_item_$suggested").performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasTestTag("edit_asset_button")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("edit_asset_button").performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasTestTag("input_asset_tag")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("auto_asset_tag").assertDoesNotExist()
        assertEquals(suggested, exactTag())
    }

    @Test @Config(qualifiers = "ar-ldrtl-w360dp-h800dp")
    fun autoTagRemainsReadableAndReachableWithLargeArabicText() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                MyApplicationTheme(darkTheme = true) { TrackoraApp(viewModel) }
            }
        }
        composeRule.onNodeWithTag("home_add_asset_button").performScrollTo().performClick()
        val auto = composeRule.onNodeWithTag("auto_asset_tag").performScrollTo()
            .assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule.onNode(
            hasText(context.getString(R.string.asset_auto_tag), substring = false) and
                hasAnyAncestor(hasTestTag("auto_asset_tag")),
            useUnmergedTree = true
        ).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            assertTrue(action(layouts))
        }
        assertTrue(
            "Auto Tag label: ${layouts.map {
                "widthOverflow=${it.didOverflowWidth}, heightOverflow=${it.didOverflowHeight}, " +
                    "size=${it.size}, constraints=${it.layoutInput.constraints}, lines=${it.lineCount}"
            }}",
            layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow }
        )
        auto.performClick().assertIsNotEnabled()
        val generated = composeRule.onNodeWithTag("input_asset_tag").performScrollTo()
            .fetchSemanticsNode().config[SemanticsProperties.EditableText].text
        assertTrue(generated.matches(Regex("TAG-[1-9][0-9]{4}")))
        composeRule.onNodeWithTag("scan_tag", useUnmergedTree = true).assertWidthIsAtLeast(48.dp)
    }

    private fun seedSerialFixture(tag: String, serial: String) {
        val workspace = viewModel.inventoryState.value.scope
        runBlocking {
            db.assetDao().insertAsset(AssetEntity(
                id = tag, workspaceId = workspace.id, assetTag = tag,
                normalizedTag = AssetValidator.normalizeTag(tag),
                manufacturer = "Fixture", model = "Device", serialNumber = serial,
                category = "LAPTOP", availability = "AVAILABLE", createdAt = 0L, updatedAt = 0L
            ))
        }
    }

    @Test @Config(qualifiers = "en-w360dp-h800dp")
    fun duplicateSerialAdvisoryDoesNotBlockSaveAndScanOrLengthErrorsTakePrecedence() {
        val opened = viewModel.inventoryState.value
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tooLong = "0".repeat(AssetValidationError.SERIAL_TOO_LONG.limit + 1)
        seedSerialFixture("DUP-ORIGINAL", "AB-0012")
        seedSerialFixture("DUP-LONG-FIXTURE", tooLong)
        val scanner: suspend (Context) -> String? = { "  " }
        composeRule.setContent {
            CompositionLocalProvider(com.example.ui.screens.LocalAssetScanner provides scanner) {
                MyApplicationTheme { TrackoraApp(viewModel) }
            }
        }
        composeRule.onNodeWithTag("home_add_asset_button").performClick()
        val serial = composeRule.onNodeWithTag("input_serial")
        val warning = composeRule.onNodeWithTag("duplicate_serial_warning", useUnmergedTree = true)
        val warningMatcher = hasTestTag("duplicate_serial_warning")
        warning.assertDoesNotExist()
        composeRule.onNodeWithTag("input_asset_tag").performScrollTo().performTextInput("DUP-NEW")
        composeRule.onNodeWithTag("input_manufacturer").performScrollTo().performTextInput("Dell")
        composeRule.onNodeWithTag("input_model").performScrollTo().performTextInput("Fixture")
        serial.performScrollTo().performTextInput("ab-0012")
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(warningMatcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        val expected = context.getString(R.string.asset_duplicate_serial_warning, "\u2068DUP-ORIGINAL\u2069")
        warning.performScrollTo().assertIsDisplayed().assertTextEquals(expected)
        assertEquals(LiveRegionMode.Polite, warning.fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        assertEquals("ab-0012", serial.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        composeRule.onNodeWithTag("scan_serial", useUnmergedTree = true).performScrollTo().performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText(context.getString(R.string.scan_invalid)), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        warning.assertDoesNotExist()
        serial.performScrollTo().performTextClearance()
        serial.performTextInput(tooLong)
        warning.assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.asset_length_limit, AssetValidationError.SERIAL_TOO_LONG.limit),
            useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("save_asset_button").performScrollTo().assertIsNotEnabled()
        serial.performScrollTo().performTextClearance()
        serial.performTextInput("ab-0012")
        warning.performScrollTo().assertIsDisplayed().assertTextEquals(expected)
        composeRule.onNodeWithTag("save_asset_button").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasTestTag("asset_form_identity_section")).fetchSemanticsNodes().isEmpty()
        }
        val saved = requireNotNull(runBlocking {
            db.assetDao().getAssetByNormalizedTag(opened.scope.id, "dup-new")
        })
        assertEquals("ab-0012", saved.serialNumber)
        assertEquals("DUP-NEW", saved.assetTag)
        assertEquals(opened.scope.id, saved.workspaceId)
        assertEquals("AB-0012", runBlocking {
            db.assetDao().getAssetByNormalizedTag(opened.scope.id, "dup-original")
        }?.serialNumber)
    }

    @Test @Config(qualifiers = "ar-ldrtl-w360dp-h800dp")
    fun duplicateSerialAdvisoryWrapsAtLargeArabicTextWithoutChangingIdentifier() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        seedSerialFixture("TAG-00001", "000192")
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                MyApplicationTheme(darkTheme = true) { TrackoraApp(viewModel) }
            }
        }
        composeRule.onNodeWithTag("home_add_asset_button").performScrollTo().performClick()
        val serial = composeRule.onNodeWithTag("input_serial")
        serial.performScrollTo().performTextInput("000192")
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasTestTag("duplicate_serial_warning"), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        val warning = composeRule.onNodeWithTag("duplicate_serial_warning", useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
            .assertTextEquals(context.getString(R.string.asset_duplicate_serial_warning, "\u2068TAG-00001\u2069"))
        val layouts = mutableListOf<TextLayoutResult>()
        warning.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            assertTrue(action(layouts))
        }
        assertTrue(
            "Duplicate serial warning layouts: ${layouts.map {
                "widthOverflow=${it.didOverflowWidth}, heightOverflow=${it.didOverflowHeight}, " +
                    "size=${it.size}, constraints=${it.layoutInput.constraints}, lines=${it.lineCount}"
            }}",
            layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow }
        )
        serial.performScrollTo()
        assertEquals("000192", serial.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        composeRule.onNodeWithTag("scan_serial", useUnmergedTree = true).assertWidthIsAtLeast(48.dp)
        serial.performTextClearance()
        warning.assertDoesNotExist()
    }

    @Test @Config(qualifiers = "en-w800dp-h900dp")
    fun groupedAssetFormUsesCenteredWidthAndSavesExactValues() = verifyGroupedAssetForm(false)

    @Test @Config(qualifiers = "ar-ldrtl-w360dp-h800dp")
    fun groupedAssetFormRemainsReachableInArabicDark() = verifyGroupedAssetForm(true)

    private fun verifyGroupedAssetForm(rtl: Boolean) {
        val opened = viewModel.inventoryState.value
        val scope = opened.scope
        composeRule.setContent { MyApplicationTheme(darkTheme = rtl) { TrackoraApp(viewModel) } }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_add_asset_button").performClick()
        val identity = composeRule.onNodeWithTag("asset_form_identity_section")
        val organization = composeRule.onNodeWithTag("asset_form_organization_section")
        val identityBounds = identity.getUnclippedBoundsInRoot()
        val organizationBounds = organization.getUnclippedBoundsInRoot()
        assertTrue(identityBounds.right - identityBounds.left <= 600.dp)
        assertTrue(identityBounds.left == organizationBounds.left && identityBounds.right == organizationBounds.right)
        assertTrue(identityBounds.bottom <= organizationBounds.top)
        val tag = composeRule.onNodeWithTag("input_asset_tag")
        val scan = composeRule.onNodeWithTag("scan_tag", useUnmergedTree = true)
        tag.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        scan.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val tagBounds = tag.getUnclippedBoundsInRoot()
        val scanBounds = scan.getUnclippedBoundsInRoot()
        assertTrue(if (rtl) scanBounds.left - tagBounds.left < tagBounds.right - scanBounds.right
            else tagBounds.right - scanBounds.right < scanBounds.left - tagBounds.left)
        tag.performTextInput("FORM-0008")
        composeRule.onNodeWithTag("input_manufacturer").performScrollTo().performTextInput("Dell")
        composeRule.onNodeWithTag("input_model").performScrollTo().performTextInput("Display")
        composeRule.onNodeWithTag("input_serial").performScrollTo().performTextInput("000192")
        composeRule.onNodeWithTag("scan_serial", useUnmergedTree = true).performScrollTo()
            .assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        // Preserve keyboard Next across the two surfaced groups.
        composeRule.onNodeWithTag("input_serial").performImeAction()
        composeRule.onNodeWithTag("input_location").performScrollTo().assertIsFocused().performTextInput("Lab")
        // Check the actual localized selection, not just the dropdown click.
        fun choose(pickerTag: String, optionTag: String) {
            val picker = composeRule.onNodeWithTag(pickerTag).performScrollTo().performClick()
            val option = composeRule.onNodeWithTag(optionTag)
            val label = option.fetchSemanticsNode().config[SemanticsProperties.Text].single().text
            option.performClick()
            picker.assertTextContains(label)
        }
        choose("picker_category", "category_option_MONITOR")
        choose("picker_availability", "availability_option_RESERVED")

        // Localize failures to a precise editable field before asynchronous persistence.
        for ((field, expected) in mapOf(
            "input_asset_tag" to "FORM-0008", "input_manufacturer" to "Dell",
            "input_model" to "Display", "input_serial" to "000192", "input_location" to "Lab"
        )) {
            assertEquals(field, expected, composeRule.onNodeWithTag(field)
                .fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        }

        composeRule.onNodeWithTag("cancel_asset_button").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("save_asset_button").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            .performClick()
        // Wait for the real save callback to close the form before reading Room.
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasTestTag("asset_form_identity_section")).fetchSemanticsNodes().isEmpty()
        }
        val saved = requireNotNull(runBlocking {
            db.assetDao().getAssetByNormalizedTag(scope.id, "form-0008")
        }) { "Save closed the form without creating the expected scoped asset" }
        assertEquals("FORM-0008", saved.assetTag)
        assertEquals("Dell", saved.manufacturer)
        assertEquals("Display", saved.model)
        assertEquals("000192", saved.serialNumber)
        assertEquals("Lab", saved.location)
        assertEquals("MONITOR", saved.category)
        assertEquals("RESERVED", saved.availability)
        assertEquals(scope.id, saved.workspaceId)
        // Follow the real navigation path and synchronize with the Compose host
        // while Room delivers its asynchronous inventory snapshot. A raw StateFlow
        // poll alone does not verify that the user's saved card actually appears.
        composeRule.onNodeWithTag("nav_assets").performClick()
        val savedCard = hasTestTag("asset_item_FORM-0008")
        try {
            composeRule.waitUntil(10_000) {
                val cardPresent = composeRule.onAllNodes(savedCard).fetchSemanticsNodes().isNotEmpty()
                val state = viewModel.inventoryState.value
                cardPresent && state.scope == scope && state.generation == opened.generation &&
                    state.assets.any { it.id == saved.id }
            }
        } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
            val state = viewModel.inventoryState.value
            throw AssertionError(
                "After committed form save: sameScope=${state.scope == scope}, " +
                    "sameGeneration=${state.generation == opened.generation}, " +
                    "savedInInventory=${state.assets.any { it.id == saved.id }}, " +
                    "inventoryCount=${state.assets.size}, " +
                    "cardPresent=${composeRule.onAllNodes(savedCard).fetchSemanticsNodes().isNotEmpty()}",
                failure
            )
        }
        composeRule.onNodeWithTag("asset_item_FORM-0008").assertIsDisplayed()
        composeRule.onNodeWithTag("asset_card_tag", useUnmergedTree = true).assertTextEquals("FORM-0008")
        composeRule.onNodeWithTag("asset_card_serial", useUnmergedTree = true).assertTextEquals("000192")
        val visible = viewModel.inventoryState.value.assets.single { it.id == saved.id }
        assertEquals(saved.assetTag, visible.assetTag)
        assertEquals(saved.serialNumber, visible.serialNumber)
        assertEquals(saved.location, visible.location)
        assertEquals(saved.category, visible.category)
        assertEquals(saved.availability, visible.availability)
        composeRule.runOnIdle { assertTrue(viewModel.inventoryState.value.scope == scope) }
    }

    @Test
    fun `add asset, view details with leading zero serial, and archive via confirmation dialog`() {
        composeRule.setContent {
            MyApplicationTheme {
                TrackoraApp(viewModel = viewModel)
            }
        }
        composeRule.waitForIdle()

        // Open Add Asset from Home
        composeRule.onNodeWithTag("home_add_asset_button").performClick()
        composeRule.waitForIdle()

        // Fill required fields + leading-zero serial
        composeRule.onNodeWithTag("input_asset_tag").performTextInput("IT-0500")
        composeRule.onNodeWithTag("input_manufacturer").performTextInput("HP")
        composeRule.onNodeWithTag("input_model").performTextInput("ZBook Studio")
        composeRule.onNodeWithTag("input_serial").performTextInput("0008421")
        composeRule.onNodeWithTag("save_asset_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("nav_assets")).fetchSemanticsNodes().isNotEmpty()
        }

        // Navigate to Assets tab and verify saved item appears
        composeRule.onNodeWithTag("nav_assets").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("asset_item_IT-0500")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("asset_card_tag", useUnmergedTree = true)
            .assertIsDisplayed().assertTextEquals("IT-0500")
        composeRule.onNodeWithTag("asset_card_serial", useUnmergedTree = true)
            .assertIsDisplayed().assertTextEquals("0008421")
        composeRule.onNodeWithTag("asset_item_IT-0500").assertIsDisplayed().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("detail_serial_value")).fetchSemanticsNodes().isNotEmpty()
        }

        // Detail screen preserves leading zeros in serial
        composeRule.onNodeWithTag("detail_identity_card").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_asset_tag_value").assertTextEquals("IT-0500")
        composeRule.onNodeWithTag("detail_serial_value").assertTextEquals("0008421")

        // Trigger Archive confirmation dialog and confirm
        composeRule.onNodeWithTag("archive_asset_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_archive_button").assertIsDisplayed().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("empty_assets_text")).fetchSemanticsNodes().isNotEmpty()
        }

        // Active list should now be empty; Archived filter shows archived item
        composeRule.onNodeWithTag("empty_assets_text").assertIsDisplayed()
        composeRule.onNodeWithTag("filter_archived_chip").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("asset_item_IT-0500")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("asset_item_IT-0500").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "en-w360dp-h800dp")
    fun assetControlsSearchClearAndFilterRealScopedInventory() =
        verifyExpressiveAssetControls(dark = false, rtl = false)

    @Test @Config(qualifiers = "ar-ldrtl-w360dp-h800dp")
    fun assetControlsRemainReachableInArabicDarkMode() =
        verifyExpressiveAssetControls(dark = true, rtl = true)

    private fun verifyExpressiveAssetControls(dark: Boolean, rtl: Boolean) {
        val scope = viewModel.inventoryState.value.scope
        val repo = AssetRepository(db.assetDao())
        runBlocking {
            assertTrue(repo.createAsset(scope.id, AssetDraft("0007", "HP", "Elite", "000421",
                category = AssetCategory.LAPTOP)) is AssetWriteResult.Success)
            assertTrue(repo.createAsset(scope.id, AssetDraft("0009", "Dell", "OptiPlex", "421",
                category = AssetCategory.DESKTOP)) is AssetWriteResult.Success)
            assertTrue(repo.createAsset(WorkspaceScope.Account("other_asset_controls_fixture").id,
                AssetDraft("OTHER-0007", "HP", "Elite", "000421")) is AssetWriteResult.Success)
        }
        composeRule.setContent { MyApplicationTheme(darkTheme = dark) { TrackoraApp(viewModel) } }
        composeRule.waitUntil(10_000) {
            viewModel.inventoryState.value.assets.map { it.assetTag }.toSet() == setOf("0007", "0009")
        }
        composeRule.onNodeWithTag("nav_assets").performClick()
        val search = composeRule.onNodeWithTag("search_asset_input")
        val scan = composeRule.onNodeWithTag("scan_to_find_button")
        val filters = composeRule.onNodeWithTag("toggle_filters_button")
        search.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        scan.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        filters.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertIsNotSelected()
        val searchBounds = search.getUnclippedBoundsInRoot()
        val scanBounds = scan.getUnclippedBoundsInRoot()
        assertTrue(if (rtl) scanBounds.right <= searchBounds.left else searchBounds.right <= scanBounds.left)

        fun awaitResults(vararg tags: String) {
            composeRule.waitUntil(10_000) {
                viewModel.inventoryState.value.computeFilteredAssets().map { it.assetTag }.toSet() == tags.toSet()
            }
            composeRule.waitForIdle()
        }

        search.performTextInput("000421")
        search.performImeAction()
        awaitResults("0007")
        composeRule.onNodeWithTag("asset_item_0007").assertIsDisplayed()
        composeRule.onNodeWithTag("asset_card_serial", useUnmergedTree = true).assertTextEquals("000421")
        composeRule.onNodeWithTag("asset_item_0009").assertDoesNotExist()
        composeRule.onNodeWithTag("asset_item_OTHER-0007").assertDoesNotExist()
        composeRule.onNodeWithTag("clear_search_button").assertHeightIsAtLeast(48.dp).performClick()
        awaitResults("0007", "0009")

        filters.performClick()
        composeRule.onNodeWithTag("asset_advanced_filters").assertIsDisplayed()
        composeRule.onNodeWithTag("filter_category_DESKTOP").performScrollTo().performClick().assertIsSelected()
        awaitResults("0009")
        filters.assertIsSelected().performClick()
        composeRule.onNodeWithTag("asset_advanced_filters").assertDoesNotExist()
        filters.assertIsSelected()
        composeRule.onNodeWithTag("asset_item_0009").assertIsDisplayed()
        composeRule.onNodeWithTag("asset_item_0007").assertDoesNotExist()

        filters.performClick()
        composeRule.onNodeWithTag("filter_category_all").performScrollTo().performClick().assertIsSelected()
        awaitResults("0007", "0009")
        filters.assertIsNotSelected().performClick()
        composeRule.onNodeWithTag("filter_archived_chip").performScrollTo().performClick().assertIsSelected()
        awaitResults()
        filters.assertIsSelected()
        composeRule.onNodeWithTag("asset_advanced_filters").assertDoesNotExist()
        composeRule.onNodeWithTag("empty_assets_text").assertIsDisplayed()
        composeRule.onNodeWithTag("filter_active_chip").performScrollTo().performClick().assertIsSelected()
        awaitResults("0007", "0009")
        filters.assertIsNotSelected()
        composeRule.runOnIdle { assertTrue(viewModel.inventoryState.value.scope == scope) }
    }

    private fun seedWarrantyInventory() {
        val scope = viewModel.inventoryState.value.scope
        val foreign = WorkspaceScope.Account("foreign_warranty_fixture")
        runBlocking {
            fun entry(id: String, workspace: String, archived: Boolean = false) = AssetEntity(
                id = id, workspaceId = workspace, assetTag = id, normalizedTag = AssetValidator.normalizeTag(id),
                manufacturer = "Fixture", model = "Device", serialNumber = "000192",
                category = "LAPTOP", availability = "AVAILABLE", isArchived = archived,
                createdAt = 0L, updatedAt = 0L
            )
            suspend fun finance(id: String, workspace: String, date: String) {
                db.financialsDao().insert(com.example.data.AssetFinancials(
                    workspaceId = workspace, assetId = id, purchaseDate = "", warrantyExpires = date,
                    purchaseCostMilli = 0L, residualValueMilli = 0L, lifespanMonths = 36,
                    revision = 1L, updatedAt = 0L
                ))
            }
            for ((tag, date) in listOf("W-EXPIRED" to "2026-11-30", "W-SOON" to "2026-12-31",
                "W-LATER" to "2027-01-30", "W-ARCHIVED" to "2026-11-29")) {
                db.assetDao().insertAsset(entry(tag, scope.id, tag == "W-ARCHIVED"))
                finance(tag, scope.id, date)
            }
            db.assetDao().insertAsset(entry("W-FOREIGN", foreign.id))
            finance("W-FOREIGN", foreign.id, "2026-11-30")
            finance("W-ORPHAN", scope.id, "2026-11-30")
        }
    }

    @Test @Config(qualifiers = "en-w360dp-h800dp")
    fun warrantyFiltersCountScopedInventoryAndKeepExistingCombinedView() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val opened = viewModel.inventoryState.value
        seedWarrantyInventory()
        val financials = com.example.data.FinancialsRepository(db)
        composeRule.setContent {
            CompositionLocalProvider(
                com.example.ui.screens.LocalFinancialsRepository provides financials,
                com.example.ui.screens.LocalLicenseToday provides { "2026-12-01" }
            ) { MyApplicationTheme { TrackoraApp(viewModel) } }
        }
        composeRule.onNodeWithTag("nav_assets").performClick()
        fun summary(res: Int, count: Int) {
            val label = context.getString(res, count)
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodes(hasTestTag("filter_warranty_chip") and hasText(label, substring = false))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("filter_warranty_chip").performScrollTo().assertTextContains(label)
        }
        val combined = composeRule.onNodeWithTag("filter_warranty_chip")
        val filters = composeRule.onNodeWithTag("toggle_filters_button")
        summary(R.string.filter_warranty, 3)
        combined.performClick().assertIsSelected()
        composeRule.onNodeWithTag("asset_list").performScrollToNode(hasTestTag("asset_item_W-EXPIRED"))
        composeRule.onNodeWithTag("asset_item_W-EXPIRED").assertIsDisplayed()
        composeRule.onNodeWithTag("asset_list").performScrollToNode(hasTestTag("asset_item_W-LATER"))
        composeRule.onNodeWithTag("asset_item_W-LATER").assertIsDisplayed()
        composeRule.onNodeWithTag("asset_item_W-ARCHIVED").assertDoesNotExist()
        composeRule.onNodeWithTag("asset_item_W-FOREIGN").assertDoesNotExist()

        filters.performClick()
        val expired = composeRule.onNodeWithTag("filter_warranty_EXPIRED").assertIsDisplayed()
        expired.assertTextContains(context.getString(R.string.filter_warranty_expired, 1))
        expired.performClick().assertIsSelected()
        filters.performClick()
        summary(R.string.filter_warranty_expired, 1)
        composeRule.onNodeWithTag("asset_item_W-EXPIRED").assertIsDisplayed()
        composeRule.onNodeWithTag("asset_item_W-SOON").assertDoesNotExist()
        composeRule.onNodeWithTag("asset_item_W-LATER").assertDoesNotExist()

        filters.performClick()
        val soon = composeRule.onNodeWithTag("filter_warranty_EXPIRING_30").assertIsDisplayed()
        soon.assertTextContains(context.getString(R.string.filter_warranty_expiring_30, 1))
        soon.performClick().assertIsSelected()
        filters.performClick()
        summary(R.string.filter_warranty_expiring_30, 1)
        composeRule.onNodeWithTag("asset_item_W-SOON").assertIsDisplayed()
        composeRule.onNodeWithTag("asset_item_W-EXPIRED").assertDoesNotExist()
        composeRule.onNodeWithTag("asset_item_W-LATER").assertDoesNotExist()

        val search = composeRule.onNodeWithTag("search_asset_input")
        search.performTextInput("W-EXPIRED")
        search.performImeAction()
        summary(R.string.filter_warranty_expiring_30, 1)
        composeRule.onNodeWithTag("empty_assets_text").assertIsDisplayed()
        composeRule.onNodeWithTag("clear_search_button").performClick()
        composeRule.onNodeWithTag("asset_item_W-SOON").assertIsDisplayed()

        combined.performScrollTo().performClick().assertIsNotSelected()
        summary(R.string.filter_warranty, 3)
        composeRule.onNodeWithTag("filter_archived_chip").performScrollTo().performClick().assertIsSelected()
        summary(R.string.filter_warranty, 1)
        combined.performClick().assertIsSelected()
        composeRule.onNodeWithTag("asset_item_W-ARCHIVED").assertIsDisplayed()
        composeRule.onNodeWithTag("asset_item_W-EXPIRED").assertDoesNotExist()
        composeRule.onNodeWithTag("filter_active_chip").performScrollTo().performClick().assertIsSelected()
        summary(R.string.filter_warranty, 3)
        composeRule.runOnIdle {
            assertEquals(opened.scope, viewModel.inventoryState.value.scope)
            assertEquals(opened.generation, viewModel.inventoryState.value.generation)
        }
    }

    @Test @Config(qualifiers = "ar-ldrtl-w360dp-h800dp")
    fun warrantySpecificChoicesAreReadableAtLargeArabicText() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        seedWarrantyInventory()
        val financials = com.example.data.FinancialsRepository(db)
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale = 2f),
                com.example.ui.screens.LocalFinancialsRepository provides financials,
                com.example.ui.screens.LocalLicenseToday provides { "2026-12-01" }
            ) { MyApplicationTheme(darkTheme = true) { TrackoraApp(viewModel) } }
        }
        composeRule.onNodeWithTag("nav_assets").performClick()
        val filters = composeRule.onNodeWithTag("toggle_filters_button")
        filters.performClick()
        for ((tag, res) in listOf("filter_warranty_EXPIRED" to R.string.filter_warranty_expired,
            "filter_warranty_EXPIRING_30" to R.string.filter_warranty_expiring_30)) {
            val expected = context.getString(res, 1)
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodes(hasTestTag(tag) and hasText(expected, substring = false))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val chip = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            fun assertReadable() {
                val layouts = mutableListOf<TextLayoutResult>()
                composeRule.onNode(
                    hasText(expected, substring = false) and hasAnyAncestor(hasTestTag(tag)),
                    useUnmergedTree = true
                ).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                    assertTrue(action(layouts))
                }
                assertTrue(
                    "Warranty filter ${tag}: bounds=${chip.getUnclippedBoundsInRoot()}, " +
                        "visible=${chip.fetchSemanticsNode().boundsInRoot}, layouts=${layouts.map {
                            "widthOverflow=${it.didOverflowWidth}, heightOverflow=${it.didOverflowHeight}, " +
                                "size=${it.size}, constraints=${it.layoutInput.constraints}, lines=${it.lineCount}"
                        }}",
                    layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow }
                )
            }
            assertReadable()
            chip.performClick().assertIsSelected().assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            assertReadable()
        }
        filters.performClick()
        composeRule.onNodeWithTag("asset_item_W-SOON").assertIsDisplayed()
        composeRule.onNodeWithTag("asset_item_W-EXPIRED").assertDoesNotExist()
    }

    private fun seedOverdueInventory() {
        // Follow the existing scanner fixture: seed before the inventory collector starts.
        // Keep both workspaces deterministic, even when a previous test changed navigation.
        store.clear()
        val opened = WorkspaceScope.DEFAULT
        val other = WorkspaceScope.GUEST
        fun asset(workspace: WorkspaceScope, id: String, tag: String, archived: Boolean = false) =
            AssetEntity(id = id, workspaceId = workspace.id, assetTag = tag,
                normalizedTag = AssetValidator.normalizeTag(tag), manufacturer = "Fixture", model = "Device",
                serialNumber = "000042", category = AssetCategory.LAPTOP.storageKey,
                availability = com.example.data.AssetAvailability.ASSIGNED.storageKey, isArchived = archived,
                createdAt = 0L, updatedAt = 0L)
        runBlocking {
            suspend fun seed(workspace: WorkspaceScope, id: String, tag: String, due: String, archived: Boolean = false) {
                db.assetDao().insertAsset(asset(workspace, id, tag, archived))
                db.loanDao().insert(com.example.data.CustodyLoan(workspace.id, "assign-$id", id, tag,
                    "Fixture custodian", due, due, 0, 1L, 0L, 0L))
                db.custodyDao().insertActive(ActiveCustody(workspace.id, id, "assign-$id", "fixture-person", 0L))
            }
            db.withTransaction {
                seed(opened, "shared", "L-OVERDUE", "2027-01-09")
                seed(opened, "today", "L-TODAY", "2027-01-10")
                seed(opened, "archived", "L-ARCHIVED", "2027-01-08", archived = true)
                seed(other, "shared", "L-GUEST", "2027-01-10")
            }
            assertEquals("L-GUEST", db.assetDao().getAssetById(other.id, "shared")?.assetTag)
            assertEquals("L-OVERDUE", db.assetDao().getAssetById(opened.id, "shared")?.assetTag)
        }
        viewModel = ViewModelProvider(store, AssetViewModel.provideFactory(AssetRepository(db.assetDao()), FakeAuthGateway()))[AssetViewModel::class.java]
        assertEquals(opened, viewModel.inventoryState.value.scope)
    }

    @Test @Config(qualifiers = "en-w360dp-h900dp")
    fun overdueReturnsQuickFilterResetsOnArchiveAndWorkspaceGeneration() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        seedOverdueInventory()
        val opened = viewModel.inventoryState.value
        val loans = com.example.data.LoanRepository(db)
        val financials = com.example.data.FinancialsRepository(db)
        composeRule.setContent {
            CompositionLocalProvider(
                com.example.ui.screens.LocalLoanRepository provides loans,
                com.example.ui.screens.LocalFinancialsRepository provides financials,
                com.example.ui.screens.LocalLicenseToday provides { "2027-01-10" }
            ) { MyApplicationTheme { com.example.ui.screens.AssetListScreen(viewModel, {}, {}) } }
        }
        val chipTag = "filter_overdue_returns_chip"
        val chip = composeRule.onNodeWithTag(chipTag)
        fun waitCount(count: Int) {
            val expected = context.getString(R.string.filter_overdue_returns_count, count)
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodes(hasTestTag(chipTag) and hasText(expected, substring = false))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            chip.performScrollTo().assertIsDisplayed().assertIsEnabled().assertTextContains(expected)
        }
        fun visibleAsset(tag: String) {
            composeRule.onNodeWithTag("asset_list").performScrollToNode(hasTestTag("asset_item_$tag"))
            composeRule.onNodeWithTag("asset_item_$tag").assertIsDisplayed()
        }
        waitCount(1)
        chip.performClick().assertIsSelected()
        visibleAsset("L-OVERDUE")
        composeRule.onNodeWithTag("asset_item_L-TODAY").assertDoesNotExist()
        composeRule.onNodeWithTag("asset_item_L-ARCHIVED").assertDoesNotExist()
        composeRule.onNodeWithTag("asset_item_L-GUEST").assertDoesNotExist()
        chip.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp).assertIsSelected()
        composeRule.onNodeWithTag("search_asset_input").performTextInput("L-TODAY")
        composeRule.onNodeWithTag("search_asset_input").performImeAction()
        composeRule.onNodeWithTag("empty_assets_text").assertIsDisplayed()
        chip.performScrollTo().assertIsDisplayed().assertIsSelected()
        composeRule.onNodeWithTag("clear_search_button").performClick()
        visibleAsset("L-OVERDUE")
        composeRule.onNodeWithTag("filter_archived_chip").performScrollTo().performClick()
        chip.assertDoesNotExist()
        visibleAsset("L-ARCHIVED")
        composeRule.onNodeWithTag("filter_active_chip").performScrollTo().performClick()
        waitCount(1)
        chip.assertIsNotSelected()

        fun switchTo(scope: WorkspaceScope, expectedTag: String) {
            val expectedGeneration = viewModel.inventoryState.value.generation + 1L
            composeRule.runOnIdle {
                viewModel.setWorkspace(scope)
                assertEquals(scope, viewModel.inventoryState.value.scope)
                assertEquals(expectedGeneration, viewModel.inventoryState.value.generation)
            }
            try {
                composeRule.waitUntil(10_000) {
                    // Read actual semantics first, as in the scoped custody inventory test,
                    // so the Robolectric UI and Room collector both have a chance to settle.
                    val cardPresent = composeRule.onAllNodes(hasTestTag("asset_item_$expectedTag"))
                        .fetchSemanticsNodes().isNotEmpty()
                    val current = viewModel.inventoryState.value
                    cardPresent && current.scope == scope && current.generation == expectedGeneration &&
                        current.assets.any { it.assetTag == expectedTag && it.workspaceId == scope.id } &&
                        current.assets.all { it.workspaceId == scope.id }
                }
            } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
                val actual = viewModel.inventoryState.value
                throw AssertionError("Expected ${scope.id}/$expectedGeneration/$expectedTag; " +
                    "actual scope=${actual.scope.id}, generation=${actual.generation}, " +
                    "assets=${actual.assets.map { it.workspaceId to it.assetTag }}", failure)
            }
        }
        chip.performClick().assertIsSelected()
        switchTo(WorkspaceScope.GUEST, "L-GUEST")
        waitCount(0)
        chip.assertIsNotSelected()
        visibleAsset("L-GUEST")
        composeRule.onNodeWithTag("asset_item_L-OVERDUE").assertDoesNotExist()
        switchTo(opened.scope, "L-OVERDUE")
        waitCount(1)
        chip.assertIsNotSelected()
        chip.performClick().assertIsSelected()
        val generation = viewModel.inventoryState.value.generation
        composeRule.runOnIdle {
            viewModel.setWorkspace(WorkspaceScope.GUEST)
            viewModel.setWorkspace(opened.scope)
            assertEquals(generation + 2L, viewModel.inventoryState.value.generation)
        }
        // A -> B -> A returns to the same count. The old rendered chip may
        // still report 1 while its selected state belongs to the old generation.
        // Require the actual cleared selection, count and reopened inventory together.
        val reopenedGeneration = generation + 2L
        val expected = context.getString(R.string.filter_overdue_returns_count, 1)
        composeRule.waitUntil(10_000) {
            val cleared = composeRule.onAllNodes(
                hasTestTag(chipTag) and hasText(expected, substring = false) and
                    androidx.compose.ui.test.SemanticsMatcher.expectValue(SemanticsProperties.Selected, false)
            ).fetchSemanticsNodes().size == 1
            val current = viewModel.inventoryState.value
            cleared && current.scope == opened.scope && current.generation == reopenedGeneration &&
                current.assets.all { it.workspaceId == opened.scope.id } &&
                current.assets.filterNot { it.isArchived }.map { it.assetTag }.toSet() ==
                    setOf("L-OVERDUE", "L-TODAY") && current.assets.any { it.isArchived && it.assetTag == "L-ARCHIVED" }
        }
        waitCount(1)
        chip.assertIsNotSelected()
        visibleAsset("L-TODAY")
        composeRule.onNodeWithTag("asset_item_L-GUEST").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "ar-ldrtl-w360dp-h900dp")
    fun overdueReturnsChipWrapsAndRemainsClearableAtLargeArabicText() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        seedOverdueInventory()
        val loans = com.example.data.LoanRepository(db)
        val financials = com.example.data.FinancialsRepository(db)
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale = 2f),
                com.example.ui.screens.LocalLoanRepository provides loans,
                com.example.ui.screens.LocalFinancialsRepository provides financials,
                com.example.ui.screens.LocalLicenseToday provides { "2027-01-10" }
            ) { MyApplicationTheme(darkTheme = true) { com.example.ui.screens.AssetListScreen(viewModel, {}, {}) } }
        }
        val tag = "filter_overdue_returns_chip"
        val expected = context.getString(R.string.filter_overdue_returns_count, 1)
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasTestTag(tag) and hasText(expected, substring = false))
                .fetchSemanticsNodes().isNotEmpty()
        }
        val chip = composeRule.onNodeWithTag(tag).assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        fun assertReadable() {
            val layouts = mutableListOf<TextLayoutResult>()
            composeRule.onNode(hasText(expected, substring = false) and hasAnyAncestor(hasTestTag(tag)),
                useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                assertTrue(action(layouts))
            }
            assertTrue(
                "Overdue label layouts: ${layouts.map {
                    "size=${it.size}, constraints=${it.layoutInput.constraints}, lines=${it.lineCount}, overflow=${it.hasVisualOverflow}"
                }}",
                layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow }
            )
        }
        assertReadable()
        chip.performClick().assertIsSelected().assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        assertReadable()
        chip.performClick().assertIsNotSelected().assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        assertReadable()
    }

    private fun seedPickupInventory() {
        seedOverdueInventory()
        val account = viewModel.inventoryState.value.scope
        fun booking(workspace: WorkspaceScope, assetId: String, tag: String, pickup: String) =
            com.example.data.AssetReservation(
                workspaceId = workspace.id, id = "pickup-$assetId", assetId = assetId,
                assetTag = tag, serialNumber = "000042", kind = com.example.data.ReservationKind.EMPLOYEE.key,
                recipient = "Fixture recipient", pickupDate = pickup, dueDate = pickup,
                state = com.example.data.ReservationState.BOOKED.key,
                revision = 1L, createdAt = 0L, updatedAt = 0L
            )
        runBlocking {
            db.withTransaction {
                db.reservationDao().insert(booking(account, "today", "L-TODAY", "2027-01-10"))
                db.reservationDao().insert(booking(account, "shared", "L-OVERDUE", "2027-01-11"))
                db.reservationDao().insert(booking(account, "archived", "L-ARCHIVED", "2027-01-10"))
                db.reservationDao().insert(booking(WorkspaceScope.GUEST, "shared", "L-GUEST", "2027-01-10"))
            }
        }
    }

    @Test @Config(qualifiers = "en-w360dp-h900dp")
    fun pickupsTodaySwitchAttentionAndResetAcrossArchiveAndGenerations() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        seedPickupInventory()
        val opened = viewModel.inventoryState.value.scope
        val day = mutableStateOf("2027-01-10")
        val loans = com.example.data.LoanRepository(db)
        val reservations = com.example.data.ReservationRepository(db)
        val financials = com.example.data.FinancialsRepository(db)
        composeRule.setContent {
            CompositionLocalProvider(
                com.example.ui.screens.LocalLoanRepository provides loans,
                com.example.ui.screens.LocalReservationRepository provides reservations,
                com.example.ui.screens.LocalFinancialsRepository provides financials,
                com.example.ui.screens.LocalLicenseToday provides { day.value }
            ) { MyApplicationTheme { com.example.ui.screens.AssetListScreen(viewModel, {}, {}) } }
        }
        val tag = "filter_pickups_today_chip"
        val pickup = composeRule.onNodeWithTag(tag)
        val overdue = composeRule.onNodeWithTag("filter_overdue_returns_chip")
        val count = context.getString(R.string.filter_pickups_today_count, 1)
        val overdueCount = context.getString(R.string.filter_overdue_returns_count, 1)
        fun waitPickup() {
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodes(hasTestTag(tag) and hasText(count, substring = false))
                    .fetchSemanticsNodes().size == 1
            }
            pickup.performScrollTo().assertIsDisplayed().assertIsEnabled().assertTextContains(count)
        }
        fun visibleAsset(assetTag: String, index: Int = 0) {
            composeRule.onNodeWithTag("asset_list").performScrollToIndex(index)
            composeRule.onNodeWithTag("asset_item_$assetTag").assertIsDisplayed()
        }
        waitPickup()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasTestTag("filter_overdue_returns_chip") and hasText(overdueCount, substring = false))
                .fetchSemanticsNodes().size == 1
        }
        overdue.performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
        visibleAsset("L-OVERDUE")
        pickup.performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
        overdue.performScrollTo().assertIsNotSelected().assertTextContains(overdueCount)
        visibleAsset("L-TODAY")
        composeRule.onNodeWithTag("asset_item_L-OVERDUE").assertDoesNotExist()
        composeRule.onNodeWithTag("asset_item_L-GUEST").assertDoesNotExist()
        composeRule.onNodeWithTag("asset_item_L-ARCHIVED").assertDoesNotExist()
        composeRule.onNodeWithTag("toggle_filters_button").assertIsSelected()

        // The count stays independent of other filters, including a zero-match intersection.
        composeRule.onNodeWithTag("search_asset_input").performTextInput("L-OVERDUE")
        composeRule.onNodeWithTag("search_asset_input").performImeAction()
        composeRule.onNodeWithTag("empty_assets_text").assertIsDisplayed()
        pickup.performScrollTo().assertIsSelected().assertTextContains(count)
        composeRule.onNodeWithTag("clear_search_button").performClick()
        visibleAsset("L-TODAY")
        composeRule.onNodeWithTag("filter_warranty_chip").performScrollTo().performClick()
        composeRule.onNodeWithTag("empty_assets_text").assertIsDisplayed()
        pickup.performScrollTo().assertIsSelected().assertTextContains(count)
        composeRule.onNodeWithTag("filter_warranty_chip").performScrollTo().performClick()
        visibleAsset("L-TODAY")

        // A changed local day switches the selected result without changing the selection.
        composeRule.runOnIdle { day.value = "2027-01-11" }
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasTestTag("asset_item_L-OVERDUE")).fetchSemanticsNodes().size == 1
        }
        visibleAsset("L-OVERDUE")
        pickup.performScrollTo().assertIsSelected().assertTextContains(count)
        composeRule.runOnIdle { day.value = "2027-01-10" }
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasTestTag("asset_item_L-TODAY")).fetchSemanticsNodes().size == 1
        }
        visibleAsset("L-TODAY")

        composeRule.onNodeWithTag("filter_archived_chip").performScrollTo().performClick()
        pickup.assertDoesNotExist()
        overdue.assertDoesNotExist()
        visibleAsset("L-ARCHIVED")
        composeRule.onNodeWithTag("filter_active_chip").performScrollTo().performClick()
        waitPickup()
        pickup.assertIsNotSelected()
        pickup.performClick().assertIsSelected()

        fun switchTo(workspace: WorkspaceScope, expectedTags: Set<String>) {
            val next = viewModel.inventoryState.value.generation + 1L
            composeRule.runOnIdle { viewModel.setWorkspace(workspace) }
            composeRule.waitUntil(10_000) {
                val cleared = composeRule.onAllNodes(hasTestTag(tag) and hasText(count, substring = false) and
                    androidx.compose.ui.test.SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
                    .fetchSemanticsNodes().size == 1
                val state = viewModel.inventoryState.value
                cleared && state.scope == workspace && state.generation == next &&
                    state.assets.all { it.workspaceId == workspace.id } &&
                    state.assets.filterNot { it.isArchived }.map { it.assetTag }.toSet() == expectedTags
            }
            waitPickup()
            pickup.assertIsNotSelected()
        }
        switchTo(WorkspaceScope.GUEST, setOf("L-GUEST"))
        pickup.performClick().assertIsSelected()
        visibleAsset("L-GUEST")
        composeRule.onNodeWithTag("asset_item_L-TODAY").assertDoesNotExist()
        switchTo(opened, setOf("L-OVERDUE", "L-TODAY"))
        pickup.performClick().assertIsSelected()
        val generation = viewModel.inventoryState.value.generation
        composeRule.runOnIdle {
            viewModel.setWorkspace(WorkspaceScope.GUEST)
            viewModel.setWorkspace(opened)
        }
        composeRule.waitUntil(10_000) {
            val cleared = composeRule.onAllNodes(hasTestTag(tag) and hasText(count, substring = false) and
                androidx.compose.ui.test.SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
                .fetchSemanticsNodes().size == 1
            val state = viewModel.inventoryState.value
            cleared && state.scope == opened && state.generation == generation + 2L &&
                state.assets.all { it.workspaceId == opened.id } &&
                state.assets.filterNot { it.isArchived }.map { it.assetTag }.toSet() == setOf("L-OVERDUE", "L-TODAY")
        }
        waitPickup()
        pickup.assertIsNotSelected().performClick().assertIsSelected()
        visibleAsset("L-TODAY")
        pickup.performScrollTo().performClick().assertIsNotSelected()
        visibleAsset("L-OVERDUE")
        visibleAsset("L-TODAY", 1)
    }

    @Test @Config(qualifiers = "ar-ldrtl-w360dp-h900dp")
    fun pickupsTodayChipWrapsAndRemainsReachableAtLargeArabicText() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        seedPickupInventory()
        val loans = com.example.data.LoanRepository(db)
        val reservations = com.example.data.ReservationRepository(db)
        val financials = com.example.data.FinancialsRepository(db)
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale = 2f),
                com.example.ui.screens.LocalLoanRepository provides loans,
                com.example.ui.screens.LocalReservationRepository provides reservations,
                com.example.ui.screens.LocalFinancialsRepository provides financials,
                com.example.ui.screens.LocalLicenseToday provides { "2027-01-10" }
            ) { MyApplicationTheme(darkTheme = true) { com.example.ui.screens.AssetListScreen(viewModel, {}, {}) } }
        }
        val tag = "filter_pickups_today_chip"
        val expected = context.getString(R.string.filter_pickups_today_count, 1)
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasTestTag(tag) and hasText(expected, substring = false))
                .fetchSemanticsNodes().size == 1
        }
        val chip = composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        fun assertReadable() {
            val layouts = mutableListOf<TextLayoutResult>()
            composeRule.onNode(hasText(expected, substring = false) and hasAnyAncestor(hasTestTag(tag)),
                useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                assertTrue(action(layouts))
            }
            assertTrue("Pickup label layouts: ${layouts.map {
                "size=${it.size}, constraints=${it.layoutInput.constraints}, lines=${it.lineCount}, overflow=${it.hasVisualOverflow}"
            }}", layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
        }
        assertReadable()
        chip.performClick().assertIsSelected().assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        assertReadable()
        chip.performClick().assertIsNotSelected().assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        assertReadable()
        composeRule.onNodeWithTag("filter_overdue_returns_chip").performScrollTo().assertIsDisplayed().assertIsNotSelected()
    }

    @Test @Config(qualifiers = "en-w360dp-h800dp")
    fun detailInformationFieldsAreCompactAndReadableOnPhone() = checkDetailInformationFields(false)

    @Test @Config(qualifiers = "ar-ldrtl-w360dp-h800dp")
    fun detailInformationFieldsAreCompactAndReadableAtLargeArabicText() = checkDetailInformationFields(true)

    private fun checkDetailInformationFields(largeArabic: Boolean) {
        val scope = viewModel.inventoryState.value.scope
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manufacturer = if (largeArabic) "شركة الأجهزة التجريبية" else "Fixture Devices"
        val model = if (largeArabic) "محطة اختبار طويلة الاسم" else "Model 0042"
        val saved = runBlocking {
            val repo = AssetRepository(db.assetDao())
            assertTrue(repo.createAsset(scope.id, AssetDraft(
                "00000991", manufacturer, model, "0000042", "Fixture lab",
                category = AssetCategory.LAPTOP
            )) is AssetWriteResult.Success)
            requireNotNull(db.assetDao().getAssetByNormalizedTag(scope.id, "00000991"))
        }
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(
                density.density, fontScale = if (largeArabic) 2f else 1f
            )) {
                MyApplicationTheme(darkTheme = largeArabic) {
                    com.example.ui.screens.AssetDetailScreen(viewModel, saved.id, {}, {})
                }
            }
        }
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasTestTag("detail_manufacturer_field")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("detail_asset_tag_value").assertTextEquals("00000991")
        composeRule.onNodeWithTag("detail_serial_value").assertTextEquals("0000042")
        val fields = listOf(
            Triple("manufacturer", R.string.manufacturer, manufacturer),
            Triple("model", R.string.model, model),
            Triple("category", R.string.category, context.getString(R.string.cat_laptop))
        )
        for ((index, field) in fields.withIndex()) {
            val (key, labelRes, value) = field
            val container = composeRule.onNodeWithTag("detail_${key}_field", useUnmergedTree = true)
                .performScrollTo().assertIsDisplayed()
            val label = composeRule.onNodeWithTag("detail_${key}_label", useUnmergedTree = true)
                .assertIsDisplayed().assertTextEquals(context.getString(labelRes))
            val text = composeRule.onNodeWithTag("detail_${key}_value", useUnmergedTree = true)
                .assertIsDisplayed().assertTextEquals(value)
            val labelBounds = label.getUnclippedBoundsInRoot()
            val valueBounds = text.getUnclippedBoundsInRoot()
            val fieldBounds = container.getUnclippedBoundsInRoot()
            assertTrue("$key label/value vertical gap: $labelBounds / $valueBounds",
                valueBounds.top >= labelBounds.bottom && valueBounds.top - labelBounds.bottom <= 8.dp)
            assertTrue("$key field natural height: $fieldBounds",
                fieldBounds.bottom - fieldBounds.top <=
                    (labelBounds.bottom - labelBounds.top) + (valueBounds.bottom - valueBounds.top) + 8.dp)
            if (index > 0) {
                val previous = composeRule.onNodeWithTag(
                    "detail_${fields[index - 1].first}_field", useUnmergedTree = true
                ).getUnclippedBoundsInRoot()
                assertTrue("$key field spacing: $previous / $fieldBounds",
                    fieldBounds.top >= previous.bottom && fieldBounds.top - previous.bottom <= 12.dp)
            }
            for (node in listOf(label, text)) {
                val layouts = mutableListOf<TextLayoutResult>()
                node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                    assertTrue(action(layouts))
                }
                assertTrue("$key layout: ${layouts.map { "size=${it.size}, lines=${it.lineCount}, overflow=${it.hasVisualOverflow}" }}",
                    layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
            }
        }
        composeRule.onNodeWithTag("print_label_button").performScrollTo()
            .assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        composeRule.onNodeWithTag("asset_transfer_history_button").performScrollTo().assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(scope, viewModel.inventoryState.value.scope) }
        val unchanged = requireNotNull(runBlocking { db.assetDao().getAssetByNormalizedTag(scope.id, "00000991") })
        assertEquals(saved, unchanged)
    }

    @Test @Config(qualifiers = "ar-ldrtl-w360dp-h800dp")
    fun longArabicAssetCardPreservesExactIdentifiersAndOpensRecord() {
        val scope = viewModel.inventoryState.value.scope
        val location = "المكتب الرئيسي، الطابق الثاني، قسم تقنية المعلومات"
        val result = kotlinx.coroutines.runBlocking {
            AssetRepository(db.assetDao()).createAsset(
                scope.id,
                com.example.data.AssetDraft(
                    assetTag = "0000142",
                    manufacturer = "شركة تجهيزات تقنية المعلومات",
                    model = "محطة عمل محمولة للاستخدام في القسم",
                    serialNumber = "000008421",
                    location = location
                )
            )
        }
        assertTrue(result is com.example.data.AssetWriteResult.Success)
        composeRule.setContent {
            MyApplicationTheme(darkTheme = true) { TrackoraApp(viewModel = viewModel) }
        }
        composeRule.waitUntil(10_000) {
            viewModel.inventoryState.value.assets.any { it.assetTag == "0000142" }
        }
        composeRule.onNodeWithTag("nav_assets").performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("asset_item_0000142"))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("asset_card_tag", useUnmergedTree = true)
            .assertIsDisplayed().assertTextEquals("0000142")
        composeRule.onNodeWithTag("asset_card_serial", useUnmergedTree = true)
            .assertIsDisplayed().assertTextEquals("000008421")
        composeRule.onNodeWithTag("asset_card_location", useUnmergedTree = true)
            .assertIsDisplayed().assertTextEquals(location)
        composeRule.onNodeWithTag("asset_card_status", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("asset_item_0000142").performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("detail_serial_value"))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("detail_identity_card").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_asset_tag_value").assertTextEquals("0000142")
        composeRule.onNodeWithTag("detail_serial_value").assertTextEquals("000008421")
        composeRule.onNodeWithTag("detail_location_value").assertTextEquals(location)
        composeRule.onNodeWithTag("detail_status_badge").assertIsDisplayed()
        val serial = composeRule.onNodeWithTag("detail_serial_tile").getUnclippedBoundsInRoot()
        val locationTile = composeRule.onNodeWithTag("detail_location_tile").getUnclippedBoundsInRoot()
        assertTrue(serial.top < locationTile.top)
        composeRule.onNodeWithTag("edit_asset_button").assertHeightIsAtLeast(48.dp).assertIsDisplayed()
        composeRule.onNodeWithTag("print_label_button").performScrollTo().assertHeightIsAtLeast(48.dp).assertIsDisplayed()
        composeRule.onNodeWithTag("asset_transfer_history_button").performScrollTo().assertIsDisplayed()
        composeRule.runOnIdle { assertTrue(viewModel.inventoryState.value.scope == scope) }
    }

    @Test
    fun `unsaved changes dialog guards accidental exit when form is dirty`() {
        composeRule.setContent {
            MyApplicationTheme {
                TrackoraApp(viewModel = viewModel)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("home_add_asset_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("input_asset_tag").performTextInput("UNSAVED-1")
        composeRule.onNodeWithTag("back_button").performClick()
        composeRule.waitForIdle()

        // Unsaved changes confirmation dialog appears
        composeRule.onNodeWithTag("dialog_discard_button").assertIsDisplayed()
        composeRule.onNodeWithTag("dialog_keep_editing_button").performClick()
        composeRule.waitForIdle()

        // Still on Add screen
        composeRule.onNodeWithText("UNSAVED-1").assertIsDisplayed()

        // Discard returns to Home cleanly
        composeRule.onNodeWithTag("back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dialog_discard_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_empty_card").assertIsDisplayed()
    }

    @Test
    fun `arabic rtl resources are localized and distinct from english`() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val enConfig = Configuration(baseContext.resources.configuration).apply {
            setLocale(Locale.ENGLISH)
        }
        val arConfig = Configuration(baseContext.resources.configuration).apply {
            setLocale(Locale.forLanguageTag("ar"))
        }

        val enCtx = baseContext.createConfigurationContext(enConfig)
        val arCtx = baseContext.createConfigurationContext(arConfig)

        val enAppName = enCtx.getString(R.string.app_name)
        val arAppName = arCtx.getString(R.string.app_name)
        assertNotEquals(enAppName, arAppName)
        assertTrue(arCtx.getString(R.string.confirm_archive_title).isNotBlank())
        assertTrue(arCtx.getString(R.string.unsaved_changes_title).isNotBlank())
    }

    @Test @Config(qualifiers = "en-w360dp-h800dp")
    fun currentCustodianSearchFollowsRoomAndWorkspaceGenerationWithoutRenderingTheName() {
        val a = WorkspaceScope.DEFAULT
        val b = WorkspaceScope.GUEST
        viewModel.setWorkspace(a)
        runBlocking {
            db.withTransaction {
                db.assetDao().insertAsset(inventoryCustodianAsset(a, "shared", "000071", "000099"))
                db.assetDao().insertAsset(inventoryCustodianAsset(a, "other", "000073", "99"))
                db.assetDao().insertAsset(inventoryCustodianAsset(b, "shared", "000072", "000098"))
                db.custodyDao().insertEvent(inventoryCustodianEvent(a, "same-event", "shared", "same-person", "Alice Fixture"))
                db.custodyDao().insertActive(ActiveCustody(a.id, "shared", "same-event", "same-person", 1L))
                db.custodyDao().insertEvent(inventoryCustodianEvent(b, "same-event", "shared", "same-person", "Bob Fixture"))
                db.custodyDao().insertActive(ActiveCustody(b.id, "shared", "same-event", "same-person", 1L))
            }
        }
        val financials = com.example.data.FinancialsRepository(db)
        val loans = com.example.data.LoanRepository(db)
        val reservations = com.example.data.ReservationRepository(db)
        composeRule.setContent {
            CompositionLocalProvider(
                com.example.ui.screens.LocalFinancialsRepository provides financials,
                com.example.ui.screens.LocalLoanRepository provides loans,
                com.example.ui.screens.LocalReservationRepository provides reservations,
                com.example.ui.screens.LocalLicenseToday provides { "2027-01-10" }
            ) {
                MyApplicationTheme {
                    com.example.ui.screens.AssetListScreen(viewModel, {}, {})
                }
            }
        }
        fun tagPresent(tag: String) = composeRule.onAllNodes(hasTestTag("asset_item_$tag")).fetchSemanticsNodes().isNotEmpty()
        fun awaitSnapshot(scope: WorkspaceScope, expectedGeneration: Long, expectedTag: String, expectedName: String) {
            try {
                composeRule.waitUntil(10_000) {
                    // Read real semantics on each iteration before inspecting the async Room state.
                    val cardPresent = tagPresent(expectedTag)
                    val state = viewModel.inventoryState.value
                    cardPresent && state.scope == scope && state.generation == expectedGeneration &&
                        state.currentCustodians.singleOrNull()?.let {
                            it.workspaceId == scope.id && it.assetId == "shared" && it.personName == expectedName
                        } == true && state.assets.any { it.id == "shared" && it.assetTag == expectedTag }
                }
            } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
                val state = viewModel.inventoryState.value
                throw AssertionError(
                    "Expected scoped custody fixture: sameScope=${state.scope == scope}, " +
                        "sameGeneration=${state.generation == expectedGeneration}, " +
                        "tags=${state.assets.map { it.assetTag }}, " +
                        "custodians=${state.currentCustodians.map { it.assetId to it.personName }}", failure)
            }
            composeRule.onNodeWithTag("asset_item_$expectedTag").assertIsDisplayed()
        }
        fun waitVisible(tag: String) {
            composeRule.waitUntil(10_000) {
                val present = tagPresent(tag)
                present && viewModel.inventoryState.value.computeFilteredAssets().map { it.assetTag } == listOf(tag)
            }
            composeRule.onNodeWithTag("asset_item_$tag").assertIsDisplayed()
        }
        fun searchText(): String? =
            composeRule.onAllNodes(hasTestTag("search_asset_input")).fetchSemanticsNodes()
                .singleOrNull()?.config?.get(SemanticsProperties.EditableText)?.text

        fun describeSearch(): String {
            val state = viewModel.inventoryState.value
            return "uiQuery=${searchText()}, modelQuery=${state.searchQuery}, " +
                "scope=${state.scope.id}, generation=${state.generation}, " +
                "filteredTags=${state.computeFilteredAssets().map { it.assetTag }}, " +
                "custodians=${state.currentCustodians.map { it.assetId to it.personName }}, " +
                "emptyComposed=${composeRule.onAllNodes(hasTestTag("empty_assets_text")).fetchSemanticsNodes().isNotEmpty()}"
        }

        fun awaitSearchValue(expected: String) {
            try {
                composeRule.waitUntil(10_000) {
                    val actual = searchText()
                    actual == expected && viewModel.inventoryState.value.searchQuery == expected
                }
            } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
                throw AssertionError("Expected exact search '$expected': ${describeSearch()}", failure)
            }
        }

        fun search(query: String) {
            // Don't silently clear a stale field on workspace re-entry: the reset must
            // reach both the real UI and controlled model before accepting new input.
            awaitSearchValue("")
            val node = composeRule.onNodeWithTag("search_asset_input")
            node.assertIsDisplayed().performClick().assertIsFocused()
            node.performTextInput(query)
            awaitSearchValue(query)
            node.performImeAction()
            awaitSearchValue(query)
        }
        fun clear() {
            composeRule.onNodeWithTag("clear_search_button").performClick()
            awaitSearchValue("")
        }
        fun awaitEmpty(expectedQuery: String, expectedScope: WorkspaceScope, expectedGeneration: Long) {
            try {
                composeRule.waitUntil(10_000) {
                    val emptyVisible = composeRule.onAllNodes(hasTestTag("empty_assets_text")).fetchSemanticsNodes().isNotEmpty()
                    val state = viewModel.inventoryState.value
                    emptyVisible && state.computeFilteredAssets().isEmpty() &&
                        state.scope == expectedScope && state.generation == expectedGeneration &&
                        state.searchQuery == expectedQuery && searchText() == expectedQuery
                }
            } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
                throw AssertionError("Expected empty results for '$expectedQuery' in generation $expectedGeneration: " +
                    describeSearch(), failure)
            }
            composeRule.onNodeWithTag("empty_assets_text").assertIsDisplayed()
        }

        // Observe the reset itself, not the timing of the first authorized Room response.
        // Main.immediate may already deliver the new scope's rows before setWorkspace returns.
        fun switchAndAssertReset(scope: WorkspaceScope, expectedGeneration: Long, expectedName: String) {
            composeRule.runOnIdle {
                val transitions = mutableListOf<com.example.ui.WorkspaceInventoryState>()
                val observer = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
                    viewModel.inventoryState.collect { if (it.generation == expectedGeneration) transitions.add(it) }
                }
                try {
                    viewModel.setWorkspace(scope)
                    val reset = transitions.firstOrNull()
                        ?: throw AssertionError("Missing synchronous inventory reset for generation $expectedGeneration")
                    assertEquals(scope, reset.scope)
                    assertEquals(expectedGeneration, reset.generation)
                    assertEquals("", reset.searchQuery)
                    assertTrue("Reset emitted stale custodian rows", reset.currentCustodians.isEmpty())
                    assertTrue("Reset emitted stale inventory rows", reset.assets.isEmpty())
                    val current = viewModel.inventoryState.value
                    assertEquals(scope, current.scope)
                    assertEquals(expectedGeneration, current.generation)
                    assertEquals("", current.searchQuery)
                    // Also reject a foreign/old name even if authorized data loaded synchronously.
                    (transitions + current).forEach { snapshot ->
                        assertTrue(snapshot.assets.all { it.workspaceId == scope.id })
                        assertTrue(snapshot.currentCustodians.all {
                            it.workspaceId == scope.id && it.assetId == "shared" && it.personName == expectedName
                        })
                    }
                } finally {
                    observer.cancel()
                }
            }
        }

        val generation = viewModel.inventoryState.value.generation
        awaitSnapshot(a, generation, "000071", "Alice Fixture")
        search("aLiCe")
        waitVisible("000071")
        composeRule.onNodeWithTag("asset_item_000073").assertDoesNotExist()
        composeRule.onNodeWithText("Alice Fixture").assertDoesNotExist()

        switchAndAssertReset(b, generation + 1L, "Bob Fixture")
        awaitSnapshot(b, generation + 1L, "000072", "Bob Fixture")
        search("Alice")
        awaitEmpty("Alice", b, generation + 1L)
        composeRule.onNodeWithTag("asset_item_000071").assertDoesNotExist()
        clear()
        search("bOb")
        waitVisible("000072")
        composeRule.onNodeWithText("Bob Fixture").assertDoesNotExist()

        switchAndAssertReset(a, generation + 2L, "Alice Fixture")
        awaitSnapshot(a, generation + 2L, "000071", "Alice Fixture")
        search("Alice")
        waitVisible("000071")
        runBlocking {
            db.withTransaction {
                assertEquals(1, db.custodyDao().finish(a.id, "shared", "same-event"))
                db.custodyDao().insertEvent(inventoryCustodianEvent(a, "return", "shared", "same-person",
                    "Alice Fixture", CustodyEvent.RETURN, "same-event"))
            }
        }
        awaitEmpty("Alice", a, generation + 2L)
        assertTrue(viewModel.inventoryState.value.currentCustodians.isEmpty())
        clear()
        search("000099")
        waitVisible("000071")
        composeRule.onNodeWithTag("asset_card_serial", useUnmergedTree = true).assertTextEquals("000099")
        composeRule.onNodeWithTag("asset_item_000073").assertDoesNotExist()
        composeRule.onNodeWithTag("asset_item_000072").assertDoesNotExist()
    }
}
