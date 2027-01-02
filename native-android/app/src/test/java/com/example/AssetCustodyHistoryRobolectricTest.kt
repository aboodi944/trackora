package com.example

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.AssetViewModel
import com.example.ui.screens.AssetCustodyHistoryRecords
import com.example.ui.screens.AssetDetailScreen
import com.example.ui.screens.LocalFinancialsRepository
import com.example.ui.screens.LocalLoanRepository
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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

private val historyA = WorkspaceScope.DEFAULT
private val historyB = WorkspaceScope.GUEST
private const val eventTime = 1798880400000L

private fun historyAsset(scope: WorkspaceScope, tag: String) = AssetEntity(
    id = "shared", workspaceId = scope.id, assetTag = tag, normalizedTag = AssetValidator.normalizeTag(tag),
    manufacturer = "Fixture", model = "Device", serialNumber = "000042",
    category = AssetCategory.LAPTOP.storageKey, availability = AssetAvailability.AVAILABLE.storageKey,
    createdAt = 1L, updatedAt = 1L
)

private fun historyEvent(scope: WorkspaceScope, id: String, assetId: String = "shared",
                         name: String = "Fixture person", kind: String = CustodyEvent.ASSIGN,
                         time: Long = eventTime, assignment: String? = null,
                         condition: String = "Intact", notes: String = "Fixture note") = CustodyEvent(
    workspaceId = scope.id, id = id, kind = kind, assetId = assetId, assetTag = "000010",
    serialNumber = "000042", personId = "fixture-person", personName = name, employeeId = "000007",
    condition = condition, notes = notes, custodianSignature = "0,0;1,1",
    issuerName = "Fixture", issuerSignature = "0,0;1,1", createdAt = time, assignmentEventId = assignment
)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssetCustodyHistoryProjectionTest {
    @Test fun historyIsBoundedExactScopedAndDeterministicallyOrderedWithoutPayloads() {
        val db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext<Context>())
        try {
            runBlocking {
                val repo = LoanRepository(db)
                val dao = db.custodyDao()
                assertTrue(repo.assetCustodyHistory(historyA, "shared").first().isEmpty())
                // Same local IDs across workspace/asset boundaries, equal timestamps for tie ordering.
                dao.insertEvent(historyEvent(historyB, "19", name = "Foreign workspace", time = eventTime + 100))
                dao.insertEvent(historyEvent(historyA, "other", assetId = "elsewhere", name = "Other asset", time = eventTime + 100))
                for (i in 0 until 20) {
                    val id = i.toString().padStart(2, '0')
                    dao.insertEvent(historyEvent(historyA, id, time = eventTime + i / 2))
                }
                val twenty = repo.assetCustodyHistory(historyA, "shared").first()
                assertEquals((19 downTo 0).map { it.toString().padStart(2, '0') }, twenty.map { it.id })
                assertEquals(AssetCustodyHistoryEvent(historyA.id, "shared", "19", CustodyEvent.ASSIGN,
                    "Fixture person", "000007", "Intact", "Fixture note", eventTime + 9), twenty.first())
                for (i in 20 until 25) {
                    dao.insertEvent(historyEvent(historyA, i.toString(), time = eventTime + i / 2))
                }
                val last = historyEvent(historyA, "return", kind = CustodyEvent.RETURN,
                    assignment = "24", time = eventTime + 12, notes = "Returned unchanged")
                dao.insertEvent(last.copy(brandingLogoPngBase64 = "fixture".repeat(100_000)))
                val preview = repo.assetCustodyHistory(historyA, "shared").first()
                assertEquals(listOf("return") + (24 downTo 5).map { it.toString().padStart(2, '0') }, preview.map { it.id })
                assertEquals(CustodyEvent.RETURN, preview.first().kind)
                assertEquals("Returned unchanged", preview.first().notes)
                assertTrue(preview.all { it.workspaceId == historyA.id && it.assetId == "shared" && it.employeeId == "000007" })
                assertEquals("Foreign workspace", repo.assetCustodyHistory(historyB, "shared").first().single().personName)
                assertEquals("Other asset", repo.assetCustodyHistory(historyA, "elsewhere").first().single().personName)
            }
        } finally { db.close() }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-w360dp-h900dp")
class AssetCustodyHistoryRobolectricTest {
    private val ui = createComposeRule()
    private val store = ViewModelStore()
    private lateinit var db: AppDatabase
    private val mounted = mutableStateOf(true)
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @get:Rule val rules: TestRule = RuleChain.outerRule(object : ExternalResource() {
        override fun after() {
            try { store.clear() }
            finally { if (this@AssetCustodyHistoryRobolectricTest::db.isInitialized) db.close() }
        }
    }).around(ui)

    private fun model(): AssetViewModel {
        db = AppDatabase.createInMemory(context)
        runBlocking {
            db.assetDao().insertAsset(historyAsset(historyA, "000010"))
            db.assetDao().insertAsset(historyAsset(historyB, "000020"))
        }
        return ViewModelProvider(store, AssetViewModel.provideFactory(
            AssetRepository(db.assetDao()), FakeAuthGateway()))[AssetViewModel::class.java]
    }

    private fun show(model: AssetViewModel, large: Boolean = false) {
        val repository = LoanRepository(db)
        val financials = FinancialsRepository(db)
        ui.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, if (large) 2f else density.fontScale),
                LocalLoanRepository provides repository,
                LocalFinancialsRepository provides financials
            ) {
                MyApplicationTheme(darkTheme = large) {
                    if (mounted.value) AssetDetailScreen(model, "shared", {}, {})
                }
            }
        }
    }

    private fun awaitText(tag: String, expected: String) {
        ui.waitUntil(10_000) {
            ui.onAllNodes(hasTestTag(tag) and hasText(expected, substring = false), useUnmergedTree = true)
                .fetchSemanticsNodes().size == 1
        }
        ui.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo().assertIsDisplayed().assertTextEquals(expected)
    }

    private fun toggle() {
        ui.waitUntil(10_000) { ui.onAllNodes(hasTestTag("detail_custody_history_toggle")).fetchSemanticsNodes().size == 1 }
        ui.onNodeWithTag("detail_custody_history_toggle").performScrollTo().assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp).performClick()
    }

    private fun unmount() {
        ui.runOnIdle { mounted.value = false }
        ui.waitForIdle()
        ui.onNodeWithTag("detail_custody_history_card").assertDoesNotExist()
    }

    @Test fun historyIsOnDemandObservesReturnsAndNeverRevivesOldGeneration() {
        val vm = model()
        runBlocking {
            db.custodyDao().insertEvent(historyEvent(historyA, "assignment", name = "Fixture A"))
            db.custodyDao().insertEvent(historyEvent(historyB, "assignment", name = "Fixture B"))
            db.custodyDao().insertEvent(historyEvent(historyA, "other", assetId = "different", name = "Other asset"))
        }
        show(vm)
        ui.waitUntil(10_000) { ui.onAllNodes(hasTestTag("detail_custody_history_toggle")).fetchSemanticsNodes().size == 1 }
        ui.onNodeWithTag("detail_custody_history_card").assertDoesNotExist()
        toggle()
        awaitText("detail_history_assignment_person_value", "Fixture A")
        awaitText("detail_history_assignment_employee_value", "000007")
        ui.onNodeWithText("Fixture B").assertDoesNotExist()
        ui.onNodeWithText("Other asset").assertDoesNotExist()
        runBlocking {
            db.custodyDao().insertEvent(historyEvent(historyA, "return", name = "Fixture A",
                kind = CustodyEvent.RETURN, assignment = "assignment", time = eventTime + 1))
        }
        awaitText("detail_history_return_kind", context.getString(R.string.detail_history_return))
        ui.onNodeWithTag("detail_history_assignment_event").assertExists()
        toggle()
        ui.onNodeWithTag("detail_custody_history_card").assertDoesNotExist()
        toggle()
        awaitText("detail_history_return_kind", context.getString(R.string.detail_history_return))

        val generation = vm.inventoryState.value.generation
        ui.runOnIdle { vm.setWorkspace(historyB) }
        ui.waitUntil(10_000) {
            vm.inventoryState.value.scope == historyB &&
                ui.onAllNodes(hasTestTag("detail_custody_history_toggle")).fetchSemanticsNodes().isEmpty()
        }
        ui.onNodeWithText("Fixture A").assertDoesNotExist()
        ui.runOnIdle { vm.setWorkspace(historyA) }
        ui.waitForIdle()
        assertEquals(generation + 2, vm.inventoryState.value.generation)
        ui.onNodeWithTag("detail_custody_history_toggle").assertDoesNotExist()
        ui.onNodeWithText("Fixture A").assertDoesNotExist()

        ui.runOnIdle { vm.setWorkspace(historyB) }
        ui.waitForIdle()
        unmount()
        ui.runOnIdle { mounted.value = true }
        toggle()
        awaitText("detail_history_assignment_person_value", "Fixture B")
        ui.onNodeWithTag("detail_history_return_event").assertDoesNotExist()
        ui.onNodeWithText("Fixture A").assertDoesNotExist()
        unmount()
    }

    @Test fun historyFlowDistinguishesLoadingEmptyForeignRowsAndFailure() {
        val emissions = MutableStateFlow<Result<List<AssetCustodyHistoryEvent>>?>(null)
        val flow = emissions.filterNotNull().map { it.getOrThrow() }
        ui.setContent {
            MyApplicationTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    AssetCustodyHistoryRecords(historyA, "shared", flow) { true }
                }
            }
        }
        awaitText("detail_history_message", context.getString(R.string.detail_history_loading))
        emissions.value = Result.success(emptyList())
        awaitText("detail_history_message", context.getString(R.string.detail_history_empty))
        val foreign = AssetCustodyHistoryEvent(historyB.id, "shared", "one", CustodyEvent.ASSIGN,
            "Foreign fixture", "000007", "", "", 0L)
        emissions.value = Result.success(listOf(foreign))
        awaitText("detail_history_message", context.getString(R.string.detail_history_error))
        ui.onNodeWithText("Foreign fixture").assertDoesNotExist()
        emissions.value = Result.success(listOf(foreign.copy(workspaceId = historyA.id, assetId = "wrong")))
        awaitText("detail_history_message", context.getString(R.string.detail_history_error))
        ui.onNodeWithText("Foreign fixture").assertDoesNotExist()
        emissions.value = Result.success(listOf(foreign.copy(workspaceId = historyA.id, kind = "UNKNOWN", personName = "")))
        awaitText("detail_history_one_kind", context.getString(R.string.detail_history_unknown_kind))
        awaitText("detail_history_one_date", context.getString(R.string.detail_history_unknown_date))
        ui.onNodeWithTag("detail_history_one_person_value").assertDoesNotExist()
        emissions.value = Result.failure(IllegalStateException("synthetic failure"))
        awaitText("detail_history_message", context.getString(R.string.detail_history_error))
        ui.onNodeWithTag("detail_history_one_event").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "ar-ldrtl-w360dp-h900dp")
    fun historyArabicTwoTimesTextWrapsAndTruncationIsExplicit() {
        val vm = model()
        val name = "اسم الموظف التجريبي الطويل في قسم تقنية المعلومات"
        val notes = "ملاحظات تجريبية طويلة حول حالة المعدات ومستلزمات التسليم والاستلام"
        runBlocking {
            for (i in 0 until 20) {
                db.custodyDao().insertEvent(historyEvent(historyA, "old-" + i.toString().padStart(2, '0'),
                    name = "", time = eventTime - 20 + i, condition = "", notes = ""))
            }
            db.custodyDao().insertEvent(historyEvent(historyA, "newest", name = name, notes = notes))
        }
        show(vm, large = true)
        toggle()
        awaitText("detail_history_truncated", context.getString(R.string.detail_history_truncated))
        val fields = listOf("detail_history_newest_person_value" to name,
            "detail_history_newest_employee_value" to "000007", "detail_history_newest_notes_value" to notes)
        for ((tag, value) in fields) {
            awaitText(tag, value)
            val layouts = mutableListOf<TextLayoutResult>()
            ui.onNodeWithTag(tag, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            assertTrue("$tag layouts: " + layouts.map { "size=${it.size}, lines=${it.lineCount}, overflow=${it.hasVisualOverflow}" },
                layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
        }
        ui.onNodeWithTag("detail_history_old-00_event").assertDoesNotExist()
        ui.onNodeWithTag("detail_history_old-01_event").assertExists()
        toggle()
        ui.onNodeWithTag("detail_custody_history_card").assertDoesNotExist()
        unmount()
    }
}
