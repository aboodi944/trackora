package com.example

import android.content.Context
import com.example.data.SyncOutcome
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelProvider
import android.content.res.Configuration
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertHeightIsAtLeast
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
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.AssetRepository
import com.example.ui.AssetViewModel
import com.example.ui.theme.MyApplicationTheme
import org.junit.After
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TrackoraUiRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var db: AppDatabase
    private val store = ViewModelStore()
    private lateinit var viewModel: AssetViewModel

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

    @After
    fun tearDown() {
        store.clear()
        db.close()
    }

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

    private fun checkOriginalMoreMenu(darkTheme: Boolean) {
        val scope = viewModel.inventoryState.value.scope
        val opened = mutableListOf<String>()
        val labels = mutableMapOf<String, Pair<String, String>>()
        val destinations = listOf(
            Triple("open_people", R.string.people_title, R.string.menu_people_sub),
            Triple("open_custody", R.string.custody_title, R.string.menu_custody_sub),
            Triple("open_reminders", R.string.reminders_title, R.string.menu_reminders_sub),
            Triple("open_loans", R.string.loans_title, R.string.menu_loans_sub),
            Triple("open_reservations", R.string.reservations_title, R.string.menu_reservations_sub),
            Triple("open_repairs", R.string.repairs_report_title, R.string.menu_repairs_sub),
            Triple("open_locations", R.string.locations_title, R.string.menu_locations_sub),
            Triple("open_consumables", R.string.stock_title, R.string.menu_stock_sub),
            Triple("open_licenses", R.string.licenses_title, R.string.menu_licenses_sub),
            Triple("open_data", R.string.data_title, R.string.menu_data_sub)
        )
        composeRule.setContent {
            MyApplicationTheme(darkTheme = darkTheme) {
                val context = androidx.compose.ui.platform.LocalContext.current
                androidx.compose.runtime.SideEffect {
                    destinations.forEach { (tag, title, subtitle) ->
                        labels[tag] = context.getString(title) to context.getString(subtitle)
                    }
                }
                com.example.ui.screens.SettingsScreen(
                    viewModel,
                    onPeople = { opened += "open_people" },
                    onCustody = { opened += "open_custody" },
                    onReminders = { opened += "open_reminders" },
                    onLoans = { opened += "open_loans" },
                    onReservations = { opened += "open_reservations" },
                    onRepairs = { opened += "open_repairs" },
                    onLocations = { opened += "open_locations" },
                    onConsumables = { opened += "open_consumables" },
                    onLicenses = { opened += "open_licenses" },
                    onData = { opened += "open_data" }
                )
            }
        }
        composeRule.waitForIdle()
        destinations.forEach { (tag, _, _) ->
            val (title, subtitle) = labels.getValue(tag)
            composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
                .assertHeightIsAtLeast(64.dp)
                .assertTextContains(title).assertTextContains(subtitle)
                .performClick()
        }
        composeRule.runOnIdle {
            assertTrue(opened == destinations.map { it.first })
            assertTrue(viewModel.inventoryState.value.scope == scope)
        }
    }

    @Test @Config(qualifiers = "en-w360dp-h800dp")
    fun originalMoreMenuKeepsAllOperationActionsOnCompactPhone() = checkOriginalMoreMenu(false)

    @Test @Config(qualifiers = "ar-ldrtl-w360dp-h800dp")
    fun originalMoreMenuKeepsAllOperationActionsInArabicDark() = checkOriginalMoreMenu(true)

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
}
