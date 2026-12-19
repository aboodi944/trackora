package com.example.data

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FinancialsTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: FinancialsRepository
    private lateinit var assets: AssetRepository
    private val scope = WorkspaceScope.Account("fin-a")
    private var sequence = 0

    @Before fun open() {
        db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext())
        repo = FinancialsRepository(db) { 500L }
        assets = AssetRepository(db.assetDao(), clock = { 10L }, idGenerator = { "asset-${++sequence}" })
    }

    @After fun close() = db.close()

    private suspend fun device() = (assets.createAsset(scope.id, AssetDraft(assetTag = "FIN$sequence",
        manufacturer = "Dell", model = "XPS")) as AssetWriteResult.Success).asset

    @Test fun saveAndUpdateWithExactRevision() = runBlocking {
        val asset = device()
        val draft = FinancialsDraft("2026-01-15", "2028-01-15", "1,200.5", "200", "٢٤")
        val first = (repo.save(scope, asset.id, null, draft) { true } as FinancialsResult.Saved).financials
        assertEquals(1_200_500L, first.purchaseCostMilli)
        assertEquals(200_000L, first.residualValueMilli)
        assertEquals(24, first.lifespanMonths)
        assertEquals(FinancialsResult.Stale, repo.save(scope, asset.id, null, draft) { true })
        val second = (repo.save(scope, asset.id, first.revision, draft.copy(purchaseCost = "1500")) { true }
            as FinancialsResult.Saved).financials
        assertEquals(1_500_000L, second.purchaseCostMilli)
        assertEquals(second, repo.forAsset(scope, asset.id).first())
        assertEquals(FinancialsResult.NotFound, repo.save(scope, "missing", null, draft) { true })
        assertEquals(FinancialsResult.WorkspaceChanged, repo.save(scope, asset.id, second.revision, draft) { false })
    }

    @Test fun validation() = runBlocking {
        val asset = device()
        fun d(p: String = "", w: String = "", c: String = "", r: String = "", l: String = "36") = FinancialsDraft(p, w, c, r, l)
        assertEquals(FinancialsResult.InvalidPurchaseDate, repo.save(scope, asset.id, null, d(p = "2026-13-01")) { true })
        assertEquals(FinancialsResult.InvalidWarrantyDate, repo.save(scope, asset.id, null, d(w = "soon")) { true })
        assertEquals(FinancialsResult.InvalidCost, repo.save(scope, asset.id, null, d(c = "-5")) { true })
        assertEquals(FinancialsResult.InvalidResidual, repo.save(scope, asset.id, null, d(c = "5", r = "1.2345")) { true })
        assertEquals(FinancialsResult.ResidualAboveCost, repo.save(scope, asset.id, null, d(c = "5", r = "6")) { true })
        assertEquals(FinancialsResult.InvalidLifespan, repo.save(scope, asset.id, null, d(l = "0")) { true })
        assertEquals(FinancialsResult.InvalidLifespan, repo.save(scope, asset.id, null, d(l = "601")) { true })
        val blank = (repo.save(scope, asset.id, null, d(l = "")) { true } as FinancialsResult.Saved).financials
        assertEquals(36, blank.lifespanMonths)
        assertEquals(0L, blank.purchaseCostMilli)
    }

    @Test fun straightLineDepreciationAndWarranty() {
        val f = AssetFinancials("w", "a", "2025-01-20", "2027-02-15", 1_200_000, 200_000, 20, 1, 0)
        val mid = FinancialRules.depreciation(f, "2026-01-05")
        assertEquals(12, mid.elapsedMonths)
        assertEquals(50_000L, mid.monthlyMilli)
        assertEquals(600_000L, mid.accumulatedMilli)
        assertEquals(600_000L, mid.bookValueMilli)
        assertEquals(60, mid.percent)
        assertFalse(mid.fullyDepreciated)
        val end = FinancialRules.depreciation(f, "2027-06-01")
        assertEquals(200_000L, end.bookValueMilli)
        assertEquals(100, end.percent)
        assertTrue(end.fullyDepreciated)
        assertEquals(0, FinancialRules.depreciation(f, "2024-12-01").elapsedMonths)
        assertEquals(WarrantyState.ACTIVE, FinancialRules.warrantyState(f, "2026-10-01"))
        assertEquals(WarrantyState.EXPIRING, FinancialRules.warrantyState(f, "2027-01-10"))
        assertEquals(WarrantyState.EXPIRED, FinancialRules.warrantyState(f, "2027-02-16"))
        assertEquals(WarrantyState.NONE, FinancialRules.warrantyState(f.copy(warrantyExpires = ""), "2027-02-16"))
    }

    @Test fun warrantyRemindersSkipArchivedAndOldExpiries() {
        val live = AssetEntity(id = "a1", workspaceId = "w", assetTag = "LAP-1", normalizedTag = "LAP-1", manufacturer = "Dell",
            model = "XPS", category = "LAPTOP", availability = "AVAILABLE", createdAt = 0, updatedAt = 0)
        val archived = live.copy(id = "a2", assetTag = "LAP-2", normalizedTag = "LAP-2", isArchived = true)
        val old = live.copy(id = "a3", assetTag = "LAP-3", normalizedTag = "LAP-3")
        val fin = listOf(
            AssetFinancials("w", "a1", "", "2027-01-20", 0, 0, 36, 1, 0),
            AssetFinancials("w", "a2", "", "2027-01-20", 0, 0, 36, 1, 0),
            AssetFinancials("w", "a3", "", "2026-10-01", 0, 0, 36, 1, 0)
        )
        val result = ReminderRules.build("2027-01-10", emptyList(), emptyList(), emptySet(), emptyList(), emptyList(),
            fin, listOf(live, archived, old))
        assertEquals(listOf("a1"), result.map { it.id })
        assertEquals(ReminderKind.WARRANTY, result.single().kind)
        assertEquals(10L, result.single().days)
    }
}
