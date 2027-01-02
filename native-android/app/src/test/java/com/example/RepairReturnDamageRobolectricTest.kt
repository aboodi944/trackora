package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.AssetViewModel
import com.example.ui.screens.AssetRepairsButton
import com.example.ui.screens.LocalRepairRepository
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

private val repairA = WorkspaceScope.DEFAULT
private val repairB = WorkspaceScope.GUEST
private const val damageTime = 1798880400000L

private fun damageAsset(scope: WorkspaceScope) = AssetEntity(
    id = "shared", workspaceId = scope.id, assetTag = "0007", normalizedTag = AssetValidator.normalizeTag("0007"),
    manufacturer = "Fixture", model = "Laptop", serialNumber = "0000123",
    category = AssetCategory.LAPTOP.storageKey, availability = AssetAvailability.MAINTENANCE.storageKey,
    createdAt = 1L, updatedAt = 1L
)

private fun damageEvent(
    scope: WorkspaceScope, id: String, time: Long = damageTime, assetId: String = "shared",
    kind: String = CustodyEvent.RETURN, condition: String = "Damaged",
    notes: String = "Fixture damage"
) = CustodyEvent(
    workspaceId = scope.id, id = id, kind = kind, assetId = assetId, assetTag = "0007",
    serialNumber = "0000123", personId = "fixture-person", personName = "Fixture person",
    employeeId = "000007", condition = condition, notes = notes, custodianSignature = "0,0;1,1",
    issuerName = "Fixture", issuerSignature = "0,0;1,1", createdAt = time,
    assignmentEventId = if (kind == CustodyEvent.RETURN) "assignment-$id" else null
)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RepairReturnDamageProjectionTest {
    @Test fun latestDamageIsExactScopedAndNeverSearchesOlderEvents() {
        val db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext<Context>())
        try {
            runBlocking {
                val repo = RepairRepository(db)
                val dao = db.custodyDao()
                assertNull(repo.lastReturnDamage(repairA, "shared").first())
                val exact = "Screen cracked\nCable 000042 missing"
                dao.insertEvent(damageEvent(repairA, "shared-return", condition = " DAMAGED ", notes = exact))
                dao.insertEvent(damageEvent(repairB, "shared-return", damageTime + 10, notes = "Foreign fixture"))
                dao.insertEvent(damageEvent(repairA, "other-asset", damageTime + 20, assetId = "other", notes = "Other fixture"))
                val row = repo.lastReturnDamage(repairA, "shared").first()!!
                assertEquals(exact, row.notes)
                assertEquals(damageTime, row.createdAt)
                assertEquals(repairA.id, row.workspaceId)
                assertEquals("shared", row.assetId)
                assertEquals("Foreign fixture", repo.lastReturnDamage(repairB, "shared").first()?.notes)
                assertEquals("Other fixture", repo.lastReturnDamage(repairA, "other").first()?.notes)
                // Equal timestamps still order deterministically by ID. Later healthy return suppresses.
                dao.insertEvent(damageEvent(repairA, "z-healthy", condition = "Intact", notes = "Healthy fixture"))
                assertNull(repo.lastReturnDamage(repairA, "shared").first())
                dao.insertEvent(damageEvent(repairA, "arabic", damageTime + 1, condition = "تالف", notes = "تلف تجريبي"))
                assertEquals("تلف تجريبي", repo.lastReturnDamage(repairA, "shared").first()?.notes)
                dao.insertEvent(damageEvent(repairA, "assignment", damageTime + 2, kind = CustodyEvent.ASSIGN))
                assertNull(repo.lastReturnDamage(repairA, "shared").first())
                dao.insertEvent(damageEvent(repairA, "blank", damageTime + 3, notes = " \n "))
                assertNull(repo.lastReturnDamage(repairA, "shared").first())
            }
        } finally { db.close() }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-w360dp-h900dp")
class RepairReturnDamageRobolectricTest {
    private val ui = createComposeRule()
    private val store = ViewModelStore()
    private lateinit var db: AppDatabase
    private lateinit var repairs: RepairRepository
    private val mounted = mutableStateOf(true)
    private val available = mutableStateOf(false)
    private val archived = mutableStateOf(false)

    @get:Rule val rules: TestRule = RuleChain.outerRule(object : ExternalResource() {
        override fun after() {
            try { store.clear() }
            finally { if (this@RepairReturnDamageRobolectricTest::db.isInitialized) db.close() }
        }
    }).around(ui)

    private fun model(): AssetViewModel {
        db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext<Context>())
        repairs = RepairRepository(db)
        runBlocking {
            db.assetDao().insertAsset(damageAsset(repairA))
            db.assetDao().insertAsset(damageAsset(repairB))
        }
        return ViewModelProvider(store, AssetViewModel.provideFactory(
            AssetRepository(db.assetDao()), FakeAuthGateway()))[AssetViewModel::class.java]
    }

    private fun show(vm: AssetViewModel, large: Boolean = false) {
        ui.setContent {
            val state by vm.inventoryState.collectAsStateWithLifecycle()
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, if (large) 2f else density.fontScale),
                LocalRepairRepository provides repairs
            ) {
                MyApplicationTheme(darkTheme = large) {
                    if (mounted.value) {
                        val asset = state.assets.firstOrNull { it.id == "shared" && it.workspaceId == state.scope.id }
                        if (asset != null) {
                            key(state.scope, state.generation, asset.id) {
                                AssetRepairsButton(vm, asset.copy(
                                    availability = if (available.value) AssetAvailability.AVAILABLE.storageKey else asset.availability,
                                    isArchived = archived.value
                                ))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun await(tag: String) {
        ui.waitUntil(10_000) { ui.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size == 1 }
    }

    private fun open() {
        await("asset_repairs_button")
        ui.onNodeWithTag("asset_repairs_button").assertIsDisplayed().performClick()
        await("repairs_empty")
    }

    private fun note(expected: String) {
        ui.waitUntil(10_000) {
            ui.onAllNodes(hasTestTag("repairs_return_damage_notes") and hasText(expected, substring = false))
                .fetchSemanticsNodes().size == 1
        }
        ui.onNodeWithTag("repairs_return_damage_notes").assertTextEquals(expected)
    }

    private fun absent() {
        ui.waitUntil(10_000) { ui.onAllNodes(hasTestTag("repairs_return_damage")).fetchSemanticsNodes().isEmpty() }
        ui.onNodeWithTag("repairs_return_damage").assertDoesNotExist()
    }

    private fun unmount() {
        ui.runOnIdle { mounted.value = false }
        ui.waitForIdle()
        ui.onNodeWithTag("asset_repairs_dialog").assertDoesNotExist()
    }

    @Test fun actualPanelTracksNewestEventEligibilityAndWorkspaceGeneration() {
        val vm = model()
        runBlocking {
            db.custodyDao().insertEvent(damageEvent(repairA, "same", notes = "Fixture A 000042"))
            db.custodyDao().insertEvent(damageEvent(repairB, "same", notes = "Fixture B 000043"))
        }
        show(vm)
        open()
        note("Fixture A 000042")
        ui.onNodeWithText("Fixture B 000043").assertDoesNotExist()
        ui.runOnIdle { available.value = true }
        absent()
        ui.runOnIdle { available.value = false }
        note("Fixture A 000042")
        ui.runOnIdle { archived.value = true }
        absent()
        ui.runOnIdle { archived.value = false }
        note("Fixture A 000042")
        // A new healthy return must clear the visible damage, not revive older notes.
        runBlocking { db.custodyDao().insertEvent(damageEvent(repairA, "healthy", damageTime + 1, condition = "Intact")) }
        absent()
        runBlocking { db.custodyDao().insertEvent(damageEvent(repairA, "later", damageTime + 2, notes = "New fixture A")) }
        note("New fixture A")
        val generation = vm.inventoryState.value.generation
        ui.runOnIdle { vm.setWorkspace(repairB) }
        ui.waitUntil(10_000) {
            vm.inventoryState.value.scope == repairB &&
                ui.onAllNodes(hasTestTag("asset_repairs_dialog")).fetchSemanticsNodes().isEmpty()
        }
        open()
        note("Fixture B 000043")
        ui.onNodeWithText("New fixture A").assertDoesNotExist()
        ui.runOnIdle { vm.setWorkspace(repairA) }
        ui.waitUntil(10_000) {
            vm.inventoryState.value.scope == repairA &&
                ui.onAllNodes(hasTestTag("asset_repairs_dialog")).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(generation + 2, vm.inventoryState.value.generation)
        open()
        note("New fixture A")
        ui.onNodeWithText("Fixture B 000043").assertDoesNotExist()
        assertTrue(runBlocking { repairs.ticketsForAsset(repairA, "shared").first().isEmpty() })
        unmount()
    }

    @Test @Config(qualifiers = "ar-ldrtl-w360dp-h900dp")
    fun longArabicNoteWrapsAndDoesNotPrefillOrBlockRepairActions() {
        val vm = model()
        val notes = "تقرير تجريبي عن تلف الشاشة وفقدان كابل التوصيل\nرقم القطعة 000042 يحتاج إلى فحص"
        runBlocking { db.custodyDao().insertEvent(damageEvent(repairA, "arabic", condition = "تالف", notes = notes)) }
        show(vm, large = true)
        open()
        note(notes)
        val node = ui.onNodeWithTag("repairs_return_damage_notes")
        node.assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        assertTrue(layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
        ui.onNodeWithTag("asset_repairs_close").assertIsDisplayed()
        ui.onNodeWithTag("repairs_log_completed").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        ui.onNodeWithTag("repairs_new_ticket").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        ui.onNodeWithTag("repair_issue").assert(SemanticsMatcher.expectValue(
            SemanticsProperties.EditableText, AnnotatedString("")))
        assertTrue(runBlocking { repairs.ticketsForAsset(repairA, "shared").first().isEmpty() })
        unmount()
    }
}
