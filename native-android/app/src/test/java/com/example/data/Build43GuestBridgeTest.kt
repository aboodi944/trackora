package com.example.data

import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Build43GuestBridgeTest {
    private val db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext())
    private val dao = db.assetDao()
    private val guest = WorkspaceScope.DEFAULT.id
    private val token = LocalUpgradeGeneration()
    private var active: LocalUpgradeGeneration? = token
    private val route = "trackora_guest_route_v1"
    private val assets = "trackora_local_assets_v1"
    private val raw = """[{"id":"desk","ownerUid":null,"tag":"جهاز-١","manufacturer":"A","model":"B",
        "serialNumber":"00035","location":"Lab","category":"desktop","status":"available",
        "version":1,"updatedAt":100,"deleted":false}]"""
    private val store = mutableMapOf(assets to raw)

    @After fun close() = db.close()

    private suspend fun runImport(before: (Int, List<String>) -> Unit = { _, _ -> }): UpgradeResult {
        var calls = 0
        return Build43GuestBridge.importGuest(db, token, { active }) { keys ->
            before(++calls, keys)
            JSONArray(keys.map { store[it] }).toString()
        }
    }

    @Test fun onlyStandalonePackagesWithMatchingFlagsMayReadStorage() {
        val debug = ApplicationInfo.FLAG_DEBUGGABLE
        assertTrue(Build43GuestBridge.allowed("com.trackora.itassets", 0))
        assertTrue(Build43GuestBridge.allowed("com.trackora.itassets", ApplicationInfo.FLAG_HAS_CODE))
        assertFalse(Build43GuestBridge.allowed("com.example", 0))
        assertFalse(Build43GuestBridge.allowed("com.trackora.itassets.preview", 0))
        assertFalse(Build43GuestBridge.allowed("com.trackora.itassets", debug))
        assertFalse(Build43GuestBridge.allowed("com.example", debug))
        assertFalse(Build43GuestBridge.allowed("com.trackora.itassets.debug", 0))
        assertTrue(Build43GuestBridge.allowed("com.trackora.itassets.debug", debug))
    }

    @Test fun readsOnlyActiveGuestAndNeverQueuesUploads() = runBlocking {
        store[route] = """{"active":3,"pending":[]}"""
        store["$assets:3"] = raw
        store[assets] = "invalid old generation"
        val reads = mutableSetOf<String>()
        assertEquals(UpgradeResult.Success(1, 0), runImport { _, keys -> reads.addAll(keys) })
        assertEquals(setOf(route, "$assets:3", "trackora_local_licenses_v1:3", "trackora_sync_outbox_v2_local:3",
            "trackora_legacy_adopted_v1", "assetpulse_fleet_v1", "assetpulse_licenses_v1", "trackora_sync_outbox_v1"), reads)
        assertEquals(UpgradeResult.Success(0, 1), runImport())
        assertEquals("00035", dao.getAssetById(guest, "desk")?.serialNumber)
        assertEquals("جهاز-١", dao.getAssetById(guest, "desk")?.assetTag)
        assertTrue(dao.pendingByVersion(guest).isEmpty())
        assertEquals(0, dao.workspaceAssetCount(WorkspaceScope.Account("elsewhere").id))
    }

    @Test fun deletionAfterAnImportCannotSilentlyKeepOrRemoveAnAsset() = runBlocking {
        assertEquals(UpgradeResult.Success(1, 0), runImport())
        val original = requireNotNull(dao.getAssetById(guest, "desk"))
        val another = raw.replace("desk\"", "printer\"").replace("جهاز-١", "جهاز-٢")
        val deleted = """{"id":"desk","ownerUid":null,"deleted":true,"version":2,"updatedAt":200,"deletedAt":200}"""
        store[assets] = another.dropLast(1) + ",$deleted]"
        assertEquals(UpgradeResult.Failed.CONFLICT, runImport())
        assertEquals(original, dao.getAssetById(guest, "desk"))
        assertNull(dao.getAssetById(guest, "printer"))
        assertTrue(dao.pendingByVersion(guest).isEmpty())
        store[assets] = another.dropLast(1) + "," + raw.drop(1)
        assertEquals(UpgradeResult.Success(1, 1), runImport())
    }

    @Test fun tombstoneDoesNotLookOutsideDefaultWorkspace() = runBlocking {
        assertEquals(UpgradeResult.Success(1, 0), runImport())
        val other = WorkspaceScope.Account("elsewhere").id
        val privateRow = requireNotNull(dao.getAssetById(guest, "desk")).copy(id = "other", workspaceId = other)
        dao.insertAsset(privateRow)
        store[assets] = """[{"id":"other","deleted":true,"version":2,"updatedAt":200}]"""
        assertEquals(UpgradeResult.Success(0, 0), runImport())
        assertEquals(privateRow, dao.getAssetById(other, "other"))
        assertTrue(dao.pendingByVersion(other).isEmpty())
    }

    @Test fun storageErrorsAreNeverSuccessfulFreshInstalls() = runBlocking {
        store.clear()
        assertEquals(UpgradeResult.ReviewRequired, runImport())
        for (response in listOf(null, "null", "[]", "[false]", "broken", "x".repeat(2000001))) {
            assertEquals(UpgradeResult.Failed.STORAGE,
                Build43GuestBridge.importGuest(db, token, { active }) { response })
        }
        assertEquals(0, dao.workspaceAssetCount(guest))
    }

    @Test fun unresolvedTransfersAndOwnedAssetsNeverImport() = runBlocking {
        store[route] = """{"active":1,"pending":[{"generation":0,"uid":"prior"}]}"""
        store["$assets:1"] = raw
        assertEquals(UpgradeResult.ReviewRequired, runImport())
        store.remove(route)
        store[assets] = raw.replace("null", "\"owner\"")
        assertTrue(runImport() is UpgradeResult.Failed)
        assertEquals(0, dao.workspaceAssetCount(guest))
    }

    @Test fun routeSwitchDuringCaptureStopsBeforeInsert() = runBlocking {
        assertEquals(UpgradeResult.Failed.CONFLICT, runImport { call, _ ->
            if (call == 2) store[route] = """{"active":1,"pending":[]}"""
        })
        assertEquals(0, dao.workspaceAssetCount(guest))
    }

    @Test fun liveChangeAfterInsertRollsBackAndCanRetry() = runBlocking {
        assertEquals(UpgradeResult.Failed.CONFLICT, runImport { call, _ ->
            if (call == 3) store[assets] = raw.replace("Lab", "New")
        })
        assertEquals(0, dao.workspaceAssetCount(guest))
        assertEquals(UpgradeResult.Success(1, 0), runImport())
        assertEquals("New", dao.getAssetById(guest, "desk")?.location)
    }

    @Test fun loginDuringFinalReadRevertsGuestWrites() = runBlocking {
        assertEquals(UpgradeResult.Failed.SESSION, runImport { call, _ ->
            if (call == 3) active = LocalUpgradeGeneration()
        })
        assertEquals(0, dao.workspaceAssetCount(guest))
    }

    @Test fun cancellationDuringFinalReadRevertsGuestWrites() = runBlocking {
        try {
            runImport { call, _ -> if (call == 3) throw CancellationException("stop") }
            fail("Cancellation swallowed")
        } catch (_: CancellationException) { }
        assertEquals(0, dao.workspaceAssetCount(guest))
    }
}
