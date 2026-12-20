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
class FinancialCloudTest {
    private lateinit var db: AppDatabase
    private val uid = "finUser"

    @Before fun open() { db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext()) }
    @After fun close() = db.close()

    private fun doc(id: String, tag: String, extra: Map<String, Any?>) = LegacyDocument(id, mapOf(
        "id" to id, "ownerUid" to uid, "tag" to tag, "manufacturer" to "Dell", "model" to "XPS",
        "location" to "HQ", "serialNumber" to "SN", "category" to "laptop", "status" to "available",
        "version" to 1L, "updatedAt" to 5000L, "deleted" to false
    ) + extra)

    @Test fun parsesLegacyFieldsAndIgnoresEmptyDefaults() {
        val r = FinancialCloud.fromDocument(mapOf("purchaseDate" to "2024-03-15T00:00:00.000Z", "purchaseCost" to 450.25,
            "residualValue" to 50L, "lifespanMonths" to 48L, "warrantyExpires" to "2027-03-15"))!!
        assertEquals(RemoteFinancials("2024-03-15", "2027-03-15", 450_250, 50_000, 48), r)
        assertTrue(r.meaningful)
        val defaults = FinancialCloud.fromDocument(mapOf("purchaseDate" to "2026-01-01", "purchaseCost" to 0L,
            "residualValue" to 0L, "lifespanMonths" to 36L, "warrantyExpires" to ""))!!
        assertFalse(defaults.meaningful)
        assertNull(FinancialCloud.fromDocument(mapOf("purchaseCost" to -1L, "residualValue" to 0L)))
        assertEquals(36, FinancialCloud.fromDocument(mapOf("purchaseCost" to 1L, "residualValue" to 0L, "lifespanMonths" to 9999L))!!.lifespanMonths)
        assertEquals("", FinancialCloud.fromDocument(mapOf("purchaseCost" to 1L, "residualValue" to 0L, "purchaseDate" to "bad"))!!.purchaseDate)
    }

    @Test fun accountRestoreImportsPurchaseDetailsWithoutReplacingLocalOnes() = runBlocking {
        val session = OutboxSession(uid)
        var current: OutboxSession? = session
        val fin = FinancialsRepository(db) { 7L }
        val docs = listOf(
            doc("d1", "LAP-1", mapOf("purchaseDate" to "2024-01-10", "purchaseCost" to 900L, "residualValue" to 100L,
                "lifespanMonths" to 36L, "warrantyExpires" to "2027-01-10")),
            doc("d2", "LAP-2", mapOf("purchaseDate" to "2026-01-01", "purchaseCost" to 0L, "residualValue" to 0L,
                "lifespanMonths" to 36L, "warrantyExpires" to ""))
        )
        val reader = LegacyAssetReader(AccountRestore(db) { current }, { current }, fin) {
            LegacyAssetBatch(uid, fromCache = false, hasPendingWrites = false, complete = true, documents = docs)
        }
        val result = reader.fetchAndRestore(session)
        assertTrue(result is RestoreResult.Success)
        val scope = WorkspaceScope.Account(uid)
        val imported = fin.forAsset(scope, "d1").first()!!
        assertEquals(900_000L, imported.purchaseCostMilli)
        assertEquals("2027-01-10", imported.warrantyExpires)
        assertNull(fin.forAsset(scope, "d2").first())
        // A local edit stays even when the cloud still has the old values.
        fin.save(scope, "d1", imported.revision, FinancialsDraft("2024-01-10", "2028-01-10", "950", "100", "36")) { true }
        reader.fetchAndRestore(session)
        assertEquals(950_000L, fin.forAsset(scope, "d1").first()!!.purchaseCostMilli)
    }
}
