package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.AssetViewModel
import com.example.ui.WorkspaceInventoryState
import com.example.ui.screens.AssetListScreen
import com.example.ui.screens.LocalAuditRepository
import com.example.ui.screens.LocalFinancialsRepository
import com.example.ui.screens.LocalLoanRepository
import com.example.ui.screens.LocalReservationRepository
import com.example.ui.screens.LocalLicenseToday
import com.example.ui.screens.inventoryNeverVerifiedIds
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-w360dp-h900dp")
class InventoryLocalAuditFilterRobolectricTest {
    private val ui = createComposeRule()
    private val store = ViewModelStore()
    private lateinit var db: AppDatabase
    private lateinit var audits: AuditDatabase
    private val a = WorkspaceScope.DEFAULT
    private val b = WorkspaceScope.GUEST
    private val chipTag = "filter_never_verified_local_chip"

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(object : ExternalResource() {
        override fun after() {
            try {
                store.clear()
            } finally {
                try {
                    if (this@InventoryLocalAuditFilterRobolectricTest::audits.isInitialized) audits.close()
                } finally {
                    if (this@InventoryLocalAuditFilterRobolectricTest::db.isInitialized) db.close()
                }
            }
        }
    }).around(ui)

    private fun asset(scope: WorkspaceScope, id: String, tag: String,
                      archived: Boolean = false, availability: AssetAvailability = AssetAvailability.AVAILABLE) =
        AssetEntity(id = id, workspaceId = scope.id, assetTag = tag, normalizedTag = AssetValidator.normalizeTag(tag),
            manufacturer = "Fixture", model = "Device", serialNumber = "000042",
            category = AssetCategory.LAPTOP.storageKey, availability = availability.storageKey,
            isArchived = archived, location = "Lab", createdAt = 0L, updatedAt = 0L)

    @Test fun complementUsesScopedStableIdsAndExcludesArchivedAndRetired() {
        val state = WorkspaceInventoryState(a, 1, assets = listOf(
            asset(a, "000001", "NEW-TAG"),
            asset(a, "000002", "000002"),
            asset(a, "retired", "RETIRED", availability = AssetAvailability.RETIRED),
            asset(a, "archived", "ARCHIVED", archived = true),
            asset(b, "000001", "OTHER-SCOPE")
        ))
        val evidence = listOf(AuditVerifiedAsset(a.id, "000001"),
            AuditVerifiedAsset(a.id, "000001"), AuditVerifiedAsset(b.id, "000002"),
            AuditVerifiedAsset(a.id, "orphan"))
        assertEquals(setOf("000002"), inventoryNeverVerifiedIds(state, evidence))
        assertEquals(emptySet<String>(), inventoryNeverVerifiedIds(state.copy(showArchived = true), evidence))
        assertEquals(setOf("000001"), inventoryNeverVerifiedIds(state.copy(scope = b, generation = 2), evidence))
        assertEquals(setOf("000002"), inventoryNeverVerifiedIds(state.copy(searchQuery = "no match"), evidence))
        assertEquals("000042", state.assets[1].serialNumber)
        assertEquals("000002", state.assets[1].assetTag)
    }

    @Test fun readProjectionRequiresCompletedExpectedVerifiedRowsAndCompositeWorkspaceJoin() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        audits = AuditDatabase.inMemory(context)
        val repo = AuditRepository(audits)
        val dao = audits.dao()
        dao.insertSession(AuditSessionRow(a.id, "shared-session", null, 1L, 2L))
        dao.insertSession(AuditSessionRow(b.id, "shared-session", null, 1L))
        dao.insertSession(AuditSessionRow(a.id, "later-draft", null, 3L))
        dao.insertSession(AuditSessionRow(a.id, "later-report", null, 3L, 4L))
        suspend fun row(scope: WorkspaceScope, session: String, id: String, kind: String, verified: Boolean) {
            dao.putItem(AuditItemRow(scope.id, session, id, kind, "000042", "Lab", verified))
        }
        row(a, "shared-session", "verified", "EXPECTED", true)
        row(a, "shared-session", "missing", "EXPECTED", false)
        row(a, "shared-session", "draft-kind", "VERIFIED", true)
        row(a, "shared-session", "mismatch", "MISMATCH", true)
        row(b, "shared-session", "foreign-draft", "EXPECTED", true)
        row(a, "later-draft", "incomplete", "EXPECTED", true)
        row(a, "later-report", "verified", "EXPECTED", false)
        row(a, "later-report", "second", "EXPECTED", true)
        row(a, "shared-session", "second", "EXPECTED", true)
        assertEquals(listOf(AuditVerifiedAsset(a.id, "second"), AuditVerifiedAsset(a.id, "verified")),
            repo.verifiedAssets(a).first())
        assertEquals(emptyList<AuditVerifiedAsset>(), repo.verifiedAssets(b).first())
        assertEquals(1, dao.markComplete(b.id, "shared-session", 5L))
        assertEquals(listOf(AuditVerifiedAsset(b.id, "foreign-draft")), repo.verifiedAssets(b).first())
        assertEquals(setOf("second", "verified"), repo.verifiedAssets(a).first().map { it.assetId }.toSet())
    }

    private fun setupFixtures(): Pair<AssetViewModel, AuditRepository> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        audits = AuditDatabase.inMemory(context)
        val model = ViewModelProvider(store, AssetViewModel.provideFactory(
            AssetRepository(db.assetDao()), FakeAuthGateway()))[AssetViewModel::class.java]
        val repo = AuditRepository(audits)
        model.setWorkspace(a)
        return model to repo
    }

    private fun content(model: AssetViewModel, repo: AuditRepository, large: Boolean = false) {
        val financials = FinancialsRepository(db)
        val loans = LoanRepository(db)
        val reservations = ReservationRepository(db)
        ui.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, if (large) 2f else density.fontScale),
                LocalAuditRepository provides repo,
                LocalFinancialsRepository provides financials,
                LocalLoanRepository provides loans,
                LocalReservationRepository provides reservations,
                LocalLicenseToday provides { "2027-01-10" }
            ) {
                MyApplicationTheme(darkTheme = large) { AssetListScreen(model, {}, {}) }
            }
        }
    }

    private fun waitCount(count: Int): String {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val expected = context.getString(R.string.filter_never_verified_local_count, count)
        ui.waitUntil(10_000) {
            ui.onAllNodes(hasTestTag(chipTag) and hasText(expected, substring = false))
                .fetchSemanticsNodes().size == 1
        }
        ui.onNodeWithTag(chipTag).performScrollTo().assertIsDisplayed().assertIsSelected().assertTextContains(expected)
        return expected
    }

    private fun clickChip() {
        ui.onNodeWithTag(chipTag).performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
    }

    @Test fun selectedFilterUpdatesOnlyAfterCompletedReportAndResetsAcrossScopesAndArchive() {
        val (model, repo) = setupFixtures()
        val verified = asset(a, "000001", "A-VERIFIED")
        val pending = asset(a, "000002", "A-PENDING")
        val archived = asset(a, "archive", "A-ARCHIVED", archived = true)
        val retired = asset(a, "retire", "A-RETIRED", availability = AssetAvailability.RETIRED)
        val guest = asset(b, "000001", "B-COLLISION")
        val all = listOf(verified, pending, archived, retired, guest)
        fun completeFirst() = runBlocking {
            val draft = requireNotNull(repo.begin(a, null, 10L) { true })
            val scan = requireNotNull(repo.scan(a, draft.id, verified.assetTag, { all }) { true })
            assertEquals(AuditScanStatus.VERIFIED, scan.status)
            val review = requireNotNull(AuditEngine.review(a, scan.draft, all, 11L))
            assertTrue(repo.finish(a, review, 11L, { all }) { true } is AuditFinishResult.Completed)
        }
        runBlocking { all.forEach { db.assetDao().insertAsset(it) } }
        completeFirst()
        content(model, repo)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val unselectedLabel = context.getString(R.string.filter_never_verified_local)
        fun awaitScope(scope: WorkspaceScope, expected: Set<String>, expectedGeneration: Long) {
            try {
                ui.waitUntil(10_000) {
                    // Synchronize Compose before inspecting the asynchronous Room snapshot.
                    val chipPresent = ui.onAllNodes(hasTestTag(chipTag) and
                        hasText(unselectedLabel, substring = false) and
                        SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
                        .fetchSemanticsNodes().size == 1
                    val state = model.inventoryState.value
                    chipPresent && state.scope == scope && state.generation == expectedGeneration &&
                        state.assets.all { it.workspaceId == scope.id } &&
                        state.assets.map { it.assetTag }.toSet() == expected
                }
            } catch (failure: ComposeTimeoutException) {
                val actual = model.inventoryState.value
                throw AssertionError("Expected ${scope.id}/$expectedGeneration/$expected; " +
                    "actual scope=${actual.scope.id}, generation=${actual.generation}, " +
                    "assets=${actual.assets.map { it.workspaceId to it.assetTag }}", failure)
            }
        }
        fun showPending() {
            waitCount(1)
            ui.onNodeWithTag("asset_list").performScrollToIndex(0)
            ui.onNodeWithTag("asset_item_A-PENDING").assertIsDisplayed()
            ui.onNodeWithTag("asset_item_A-VERIFIED").assertDoesNotExist()
            ui.onNodeWithTag("asset_item_A-RETIRED").assertDoesNotExist()
            ui.onNodeWithTag("asset_item_A-ARCHIVED").assertDoesNotExist()
        }
        val aTags = all.filter { it.workspaceId == a.id }.map { it.assetTag }.toSet()
        awaitScope(a, aTags, model.inventoryState.value.generation)
        ui.onNodeWithTag(chipTag).performScrollTo().assertIsNotSelected().assertTextEquals(unselectedLabel)
        clickChip()
        showPending()

        // Ordinary search intersects the selected attention set, not the chip count.
        val search = ui.onNodeWithTag("search_asset_input")
        search.performClick().assertIsFocused().performTextInput("A-VERIFIED")
        ui.waitUntil(10_000) {
            search.fetchSemanticsNode().config[SemanticsProperties.EditableText].text == "A-VERIFIED" &&
                model.inventoryState.value.searchQuery == "A-VERIFIED"
        }
        search.performImeAction()
        ui.waitUntil(10_000) {
            ui.onAllNodes(hasTestTag("empty_assets_text")).fetchSemanticsNodes().isNotEmpty() &&
                model.inventoryState.value.searchQuery == "A-VERIFIED"
        }
        ui.onNodeWithTag("empty_assets_text").assertIsDisplayed()
        waitCount(1)
        ui.onNodeWithTag("clear_search_button").performClick()
        ui.waitUntil(10_000) {
            search.fetchSemanticsNode().config[SemanticsProperties.EditableText].text.isEmpty() &&
                model.inventoryState.value.searchQuery.isEmpty() &&
                ui.onAllNodes(hasTestTag("asset_item_A-PENDING")).fetchSemanticsNodes().isNotEmpty()
        }
        showPending()

        ui.onNodeWithTag("filter_archived_chip").performScrollTo().performClick()
        ui.onNodeWithTag(chipTag).assertDoesNotExist()
        ui.onNodeWithTag("asset_item_A-ARCHIVED").assertIsDisplayed()
        ui.onNodeWithTag("filter_active_chip").performScrollTo().performClick()
        ui.onNodeWithTag(chipTag).performScrollTo().assertIsNotSelected().assertTextEquals(unselectedLabel)
        clickChip()
        showPending()
        val generation = model.inventoryState.value.generation
        runBlocking {
            assertEquals(verified.assetTag, db.assetDao().getAssetById(a.id, verified.id)?.assetTag)
            assertEquals(guest.assetTag, db.assetDao().getAssetById(b.id, guest.id)?.assetTag)
        }
        ui.runOnIdle {
            model.setWorkspace(b)
            assertEquals(b, model.inventoryState.value.scope)
            assertEquals(generation + 1, model.inventoryState.value.generation)
        }
        awaitScope(b, setOf("B-COLLISION"), generation + 1)
        assertEquals(generation + 1, model.inventoryState.value.generation)
        ui.onNodeWithTag(chipTag).performScrollTo().assertIsNotSelected().assertTextEquals(unselectedLabel)
        clickChip()
        waitCount(1)
        ui.onNodeWithTag("asset_list").performScrollToIndex(0)
        ui.onNodeWithTag("asset_item_B-COLLISION").assertIsDisplayed()
        ui.onNodeWithTag("asset_item_A-PENDING").assertDoesNotExist()
        ui.runOnIdle {
            model.setWorkspace(a)
            assertEquals(a, model.inventoryState.value.scope)
            assertEquals(generation + 2, model.inventoryState.value.generation)
        }
        awaitScope(a, aTags, generation + 2)
        assertEquals(generation + 2, model.inventoryState.value.generation)
        ui.onNodeWithTag(chipTag).performScrollTo().assertIsNotSelected().assertTextEquals(unselectedLabel)
        clickChip()
        showPending()

        // Draft scans are not evidence. The Flow must update after the actual atomic finish.
        val review = runBlocking {
            val draft = requireNotNull(repo.begin(a, null, 20L) { true })
            val scan = requireNotNull(repo.scan(a, draft.id, pending.assetTag, { all }) { true })
            assertEquals(AuditScanStatus.VERIFIED, scan.status)
            assertEquals(listOf(AuditVerifiedAsset(a.id, verified.id)), repo.verifiedAssets(a).first())
            requireNotNull(AuditEngine.review(a, scan.draft, all, 21L))
        }
        showPending()
        runBlocking {
            assertTrue(repo.finish(a, review, 21L, { all }) { true } is AuditFinishResult.Completed)
            assertEquals(setOf(verified.id, pending.id), repo.verifiedAssets(a).first().map { it.assetId }.toSet())
        }
        waitCount(0)
        ui.onNodeWithTag("empty_assets_text").assertIsDisplayed()
            .assertTextEquals(context.getString(R.string.filter_local_verification_empty))
        assertEquals(all.filter { it.workspaceId == a.id }.toSet(), model.inventoryState.value.assets.toSet())
        clickChip()
        ui.onNodeWithTag(chipTag).assertIsNotSelected().assertTextEquals(unselectedLabel)
    }

    @Test @Config(qualifiers = "ar-ldrtl-w360dp-h900dp")
    fun localEvidenceLabelWrapsAtTwoHundredPercentArabicFontScale() {
        val (model, repo) = setupFixtures()
        runBlocking { db.assetDao().insertAsset(asset(a, "000001", "RTL-AUDIT")) }
        content(model, repo, large = true)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val chip = ui.onNodeWithTag(chipTag)
        fun readable(expected: String) {
            chip.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            val layouts = mutableListOf<TextLayoutResult>()
            ui.onNode(hasText(expected, substring = false) and hasAnyAncestor(hasTestTag(chipTag)),
                useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
                assertTrue(it(layouts))
            }
            assertTrue("Audit label overflow: ${layouts.map { it.size to it.hasVisualOverflow }}",
                layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
        }
        ui.waitUntil(10_000) { model.inventoryState.value.assets.singleOrNull()?.assetTag == "RTL-AUDIT" &&
            ui.onAllNodes(hasTestTag(chipTag)).fetchSemanticsNodes().size == 1 }
        readable(context.getString(R.string.filter_never_verified_local))
        clickChip()
        readable(waitCount(1))
        clickChip()
        chip.assertIsNotSelected()
        readable(context.getString(R.string.filter_never_verified_local))
    }
}
