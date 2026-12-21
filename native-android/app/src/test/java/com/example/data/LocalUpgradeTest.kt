package com.example.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalUpgradeTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var dao: AssetDao
    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        db = AppDatabase.createInMemory(context)
        dao = db.assetDao()
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    private val validAssetJson = """
        [
          {
            "id": "asset-1",
            "ownerUid": null,
            "tag": "حاسوب-٠١",
            "manufacturer": "Dell",
            "model": "Latitude",
            "serialNumber": "00091",
            "location": "Room 101",
            "category": "laptop",
            "status": "in_use",
            "version": 1,
            "updatedAt": 1000000,
            "deleted": false
          }
        ]
    """.trimIndent()

    private val multiArabicAssetJson = """
        [
          {
            "id": "asset-ar-1",
            "ownerUid": null,
            "tag": "شاشة-أولى",
            "manufacturer": "إتش بي",
            "model": "مونيتر",
            "serialNumber": "00789",
            "location": "المكتب الرئيسي",
            "category": "monitor",
            "status": "available",
            "version": 2,
            "updatedAt": 2000000,
            "deleted": false
          },
          {
            "id": "asset-ar-2",
            "ownerUid": null,
            "tag": "خادم-٠٢",
            "manufacturer": "سيسكو",
            "model": "راوتر",
            "serialNumber": "00012",
            "location": "غرفة الخوادم",
            "category": "network",
            "status": "reserved",
            "version": 1,
            "updatedAt": 1500000,
            "deleted": false
          }
        ]
    """.trimIndent()

    @Test
    fun `upgrade imports valid unowned assets into default workspace successfully`() = runBlocking {
        val storage = mapOf(
            "trackora_local_assets_v1" to validAssetJson,
            "trackora_local_licenses_v1" to "[]",
            "trackora_sync_outbox_v2_local" to "[]"
        )
        val generation = LocalUpgradeGeneration()
        val upgrade = LocalUpgrade(db, { generation }) { storage[it] }

        val result = upgrade.upgrade(generation)
        assertTrue(result is UpgradeResult.Success)
        val success = result as UpgradeResult.Success
        assertEquals(1, success.inserted)
        assertEquals(0, success.unchanged)

        val asset = dao.getAssetById(WorkspaceScope.DEFAULT.id, "asset-1")
        assertEquals("حاسوب-٠١", asset?.assetTag)
        assertEquals("00091", asset?.serialNumber)
        assertEquals(AssetAvailability.ASSIGNED.storageKey, asset?.availability)
    }

    @Test
    fun `upgrade imports multiple assets with Arabic and leading zero serials successfully`() = runBlocking {
        val storage = mapOf(
            "trackora_local_assets_v1" to multiArabicAssetJson,
            "trackora_local_licenses_v1" to "[]",
            "trackora_sync_outbox_v2_local" to "[]"
        )
        val generation = LocalUpgradeGeneration()
        val upgrade = LocalUpgrade(db, { generation }) { storage[it] }

        val result = upgrade.upgrade(generation)
        assertTrue(result is UpgradeResult.Success)
        assertEquals(2, (result as UpgradeResult.Success).inserted)

        val a1 = dao.getAssetById(WorkspaceScope.DEFAULT.id, "asset-ar-1")
        assertEquals("شاشة-أولى", a1?.assetTag)
        assertEquals("00789", a1?.serialNumber)

        val a2 = dao.getAssetById(WorkspaceScope.DEFAULT.id, "asset-ar-2")
        assertEquals("خادم-٠٢", a2?.assetTag)
        assertEquals("00012", a2?.serialNumber)
    }

    @Test
    fun `repeat second attempt is idempotent and returns unchanged count`() = runBlocking {
        val storage = mapOf(
            "trackora_local_assets_v1" to validAssetJson,
            "trackora_local_licenses_v1" to "[]",
            "trackora_sync_outbox_v2_local" to "[]"
        )
        val generation = LocalUpgradeGeneration()
        val upgrade = LocalUpgrade(db, { generation }) { storage[it] }

        val r1 = upgrade.upgrade(generation)
        assertTrue(r1 is UpgradeResult.Success)
        assertEquals(1, (r1 as UpgradeResult.Success).inserted)

        val r2 = upgrade.upgrade(generation)
        assertTrue(r2 is UpgradeResult.Success)
        assertEquals(0, (r2 as UpgradeResult.Success).inserted)
        assertEquals(1, (r2 as UpgradeResult.Success).unchanged)
    }

    @Test
    fun `stale generation session fails upgrade`() = runBlocking {
        val storage = mapOf(
            "trackora_local_assets_v1" to validAssetJson,
            "trackora_local_licenses_v1" to "[]",
            "trackora_sync_outbox_v2_local" to "[]"
        )
        var currentGen = LocalUpgradeGeneration()
        val upgrade = LocalUpgrade(db, { currentGen }) { storage[it] }

        val oldGen = currentGen
        currentGen = LocalUpgradeGeneration() // rotate generation

        val result = upgrade.upgrade(oldGen)
        assertEquals(UpgradeResult.Failed.SESSION, result)
        assertTrue(dao.observeAssetsForWorkspace(WorkspaceScope.DEFAULT.id).first().isEmpty())
    }

    @Test
    fun `nonempty licenses or outbox returns ReviewRequired`() = runBlocking {
        val storage = mapOf(
            "trackora_local_assets_v1" to validAssetJson,
            "trackora_local_licenses_v1" to "[{\"id\":\"lic-1\"}]",
            "trackora_sync_outbox_v2_local" to "[]"
        )
        val generation = LocalUpgradeGeneration()
        val upgrade = LocalUpgrade(db, { generation }) { storage[it] }

        val result = upgrade.upgrade(generation)
        assertEquals(UpgradeResult.ReviewRequired, result)
        assertTrue(dao.observeAssetsForWorkspace(WorkspaceScope.DEFAULT.id).first().isEmpty())
    }

    @Test
    fun `source change during transaction causes conflict rollback`() = runBlocking {
        val storage = mapOf(
            "trackora_local_assets_v1" to validAssetJson,
            "trackora_local_licenses_v1" to "[]",
            "trackora_sync_outbox_v2_local" to "[]"
        )
        val generation = LocalUpgradeGeneration()
        var callCount = 0
        val upgrade = LocalUpgrade(db, { generation }) { key ->
            if (key == "trackora_local_assets_v1") {
                callCount++
                if (callCount > 3) {
                    // Mutate source during commit re-read inspect call inside transaction
                    "[{\"id\":\"asset-1\",\"ownerUid\":null,\"tag\":\"modified\",\"manufacturer\":\"Dell\",\"model\":\"Latitude\",\"serialNumber\":\"00091\",\"location\":\"Lab\",\"category\":\"laptop\",\"status\":\"in_use\",\"version\":1,\"updatedAt\":1000000,\"deleted\":false}]"
                } else {
                    storage[key]
                }
            } else {
                storage[key]
            }
        }

        val result = upgrade.upgrade(generation)
        assertEquals(UpgradeResult.Failed.CONFLICT, result)
        assertTrue(dao.observeAssetsForWorkspace(WorkspaceScope.DEFAULT.id).first().isEmpty())
    }

    @Test
    fun `malformed record returns invalid failure`() = runBlocking {
        val malformedJson = """
            [
              {
                "id": "bad-1",
                "ownerUid": null,
                "tag": "",
                "manufacturer": "Dell",
                "model": "Latitude",
                "serialNumber": "00091",
                "location": "Lab",
                "category": "laptop",
                "status": "in_use",
                "version": 1,
                "updatedAt": 1000000,
                "deleted": false
              }
            ]
        """.trimIndent()
        val storage = mapOf(
            "trackora_local_assets_v1" to malformedJson,
            "trackora_local_licenses_v1" to "[]",
            "trackora_sync_outbox_v2_local" to "[]"
        )
        val generation = LocalUpgradeGeneration()
        val upgrade = LocalUpgrade(db, { generation }) { storage[it] }

        val result = upgrade.upgrade(generation)
        assertEquals(UpgradeResult.Failed.INVALID, result)
    }

    @Test
    fun `cancellation is rethrown`() = runBlocking {
        val storage = mapOf(
            "trackora_local_assets_v1" to validAssetJson,
            "trackora_local_licenses_v1" to "[]",
            "trackora_sync_outbox_v2_local" to "[]"
        )
        val generation = LocalUpgradeGeneration()
        val upgrade = LocalUpgrade(db, { generation }) {
            throw CancellationException("cancelled")
        }

        try {
            upgrade.upgrade(generation)
            throw AssertionError("Expected cancellation exception")
        } catch (_: CancellationException) {
            // expected
        }
    }

    private val localKey = "trackora_local_assets_v1"
    private val destination = WorkspaceScope.DEFAULT.id
    private val generation = LocalUpgradeGeneration()
    private val one get() = validAssetJson.trim().drop(1).dropLast(1).trim()
    private val two get() = one.replace("asset-1", "asset-2").replace("حاسوب-٠١", "PC-02")
        .replace("laptop", "server").replace("in_use", "reserved")
    private suspend fun migrate(raw: String, more: Map<String, String> = emptyMap()): UpgradeResult {
        val store = mapOf(localKey to raw) + more
        return LocalUpgrade(db, { generation }) { store[it] }.upgrade(generation)
    }

    // A test-only, file-backed database. Each open gets a fresh migration generation.
    private suspend fun withDisk(name: String, block: suspend (AppDatabase, LocalUpgradeGeneration) -> Unit) {
        val disk = androidx.room.Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11, AppDatabase.MIGRATION_11_12, AppDatabase.MIGRATION_12_13, AppDatabase.MIGRATION_13_14, AppDatabase.MIGRATION_14_15, AppDatabase.MIGRATION_15_16, AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18).allowMainThreadQueries().build()
        try {
            block(disk, LocalUpgradeGeneration())
        } finally {
            disk.close()
        }
    }

    @Test fun upgradeReplayAfterReopenKeepsOfflineEditAndQueue() = runBlocking {
        val name = "upgrade-test-" + java.util.UUID.randomUUID() + ".db"
        val source = mapOf(localKey to validAssetJson)
        var queue = emptyList<SyncMutationEntity>()
        try {
            withDisk(name) { disk, token ->
                val action = LocalUpgrade(disk, { token }) { source[it] }
                assertEquals(UpgradeResult.Success(1, 0), action.upgrade(token))
            }
            withDisk(name) { disk, token ->
                val action = LocalUpgrade(disk, { token }) { source[it] }
                assertEquals(UpgradeResult.Success(0, 1), action.upgrade(token))
                val local = disk.assetDao()
                assertTrue(local.pendingByVersion(destination).isEmpty())
                val repo = AssetRepository(local, clock = { 1000001L })
                assertTrue(repo.updateAsset(destination, "asset-1", 1L,
                    AssetDraft("حاسوب-٠١", "Dell", "Latitude", "00091", "المكتب")) is AssetWriteResult.Success)
                queue = local.pendingByVersion(destination)
                assertEquals(1, queue.size)
            }
            withDisk(name) { disk, token ->
                val action = LocalUpgrade(disk, { token }) { source[it] }
                assertEquals(UpgradeResult.Failed.CONFLICT, action.upgrade(token))
                val local = disk.assetDao()
                val asset = requireNotNull(local.getAssetById(destination, "asset-1"))
                assertEquals(2L, asset.version)
                assertEquals("المكتب", asset.location)
                assertEquals("00091", asset.serialNumber)
                assertEquals(queue, local.pendingByVersion(destination))
                assertEquals(1, local.workspaceAssetCount(destination))
                assertEquals(0, local.workspaceAssetCount(WorkspaceScope.Account("other").id))
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun cancelledImportLeavesNoPartialRowsAfterReopen() = runBlocking {
        val name = "upgrade-test-" + java.util.UUID.randomUUID() + ".db"
        val raw = "[$one,$two]"
        try {
            withDisk(name) { disk, token ->
                var reads = 0
                val action = LocalUpgrade(disk, { token }) { key ->
                    if (key != localKey) null else if (++reads > 2) throw CancellationException("interrupted") else raw
                }
                try {
                    action.upgrade(token)
                    throw AssertionError("Expected cancellation")
                } catch (_: CancellationException) {
                    assertEquals(3, reads)
                }
            }
            withDisk(name) { disk, token ->
                val local = disk.assetDao()
                assertEquals(0, local.workspaceAssetCount(destination))
                val action = LocalUpgrade(disk, { token }) { if (it == localKey) raw else null }
                assertEquals(UpgradeResult.Success(2, 0), action.upgrade(token))
                assertEquals(2, local.workspaceAssetCount(destination))
                assertTrue(local.pendingByVersion(destination).isEmpty())
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun multipleRecordsAndTombstoneNeverCreateOutboundWrites() = runBlocking {
        val deleted = two.replace("asset-2", "asset-3").replace("false", "true")
        val rich = one.dropLast(1) + """, "custodyHistory":[{"name":"sample"}],"purchaseCost":10.5}"""
        val raw = "[$rich,$two,$deleted]"
        assertEquals(UpgradeResult.Success(2, 0), migrate(raw))
        assertEquals(UpgradeResult.Success(0, 2), migrate(raw))
        assertEquals("00091", dao.getAssetById(destination, "asset-1")?.serialNumber)
        assertEquals("RESERVED", dao.getAssetById(destination, "asset-2")?.availability)
        assertEquals("SERVER", dao.getAssetById(destination, "asset-2")?.category)
        assertEquals(null, dao.getAssetById(destination, "asset-3"))
        assertTrue(dao.pendingByVersion(destination).isEmpty())
    }

    @Test fun divergentLastAssetRollsBackEarlierInsert() = runBlocking {
        assertEquals(UpgradeResult.Success(1, 0), migrate("[$two]"))
        val original = dao.getAssetById(destination, "asset-2")
        val different = two.replace("Latitude", "Divergent")
        assertEquals(UpgradeResult.Failed.CONFLICT, migrate("[$one,$different]"))
        assertEquals(null, dao.getAssetById(destination, "asset-1"))
        assertEquals(original, dao.getAssetById(destination, "asset-2"))
    }

    @Test fun normalizedTagCollisionAndBadTypesRejectTheWholeBatch() = runBlocking {
        val first = one.replace("حاسوب-٠١", " pc-02 ")
        assertEquals(UpgradeResult.Failed.INVALID, migrate("[$first,$two]"))
        for (bad in listOf(two.replace("1000000", "0.3"), two.replace("reserved", "sale"),
            two.replace("1000000", "9007199254740992"), two.replace("1000000", "1.0000000000000001"),
            two.replace("server", "unknown-category"))) {
            assertEquals(UpgradeResult.Failed.INVALID, migrate("[$one,$bad]"))
        }
        assertTrue(dao.observeAssetsForWorkspace(destination).first().isEmpty())
    }

    @Test fun activeGuestRouteNeverReadsOldOrOwnedPartitions() = runBlocking {
        val reads = mutableListOf<String>()
        val source = mapOf(localKey to "[$one]", "$localKey:2" to "[$two]",
            "trackora_guest_route_v1" to """{"active":2,"pending":[]}""",
            "trackora_acct_assets_v1_other" to "[$one]")
        val result = LocalUpgrade(db, { generation }) { reads.add(it); source[it] }.upgrade(generation)
        assertEquals(UpgradeResult.Success(1, 0), result)
        assertTrue(reads.none { it.startsWith("trackora_acct_") || it == localKey })
        assertEquals(null, dao.getAssetById(destination, "asset-1"))
        assertEquals("PC-02", dao.getAssetById(destination, "asset-2")?.assetTag)
    }

    @Test fun unresolvedOwnerAndQueuedEditsDeferMigration() = runBlocking {
        val route = """{"active":1,"pending":[{"uid":"other","generation":0}]}"""
        assertEquals(UpgradeResult.ReviewRequired, migrate("[$one]", mapOf(
            "trackora_guest_route_v1" to route, "$localKey:1" to "[$two]")))
        val queue = """[{"opKey":"asset:asset-1","entityType":"asset","entityId":"asset-1","action":"upsert","payload":$one}]"""
        assertEquals(UpgradeResult.ReviewRequired,
            migrate("[$one]", mapOf("trackora_sync_outbox_v2_local" to queue)))
        assertTrue(dao.observeAssetsForWorkspace(destination).first().isEmpty())
    }

    @Test fun lateRouteSwitchRollsBackEvenWithIdenticalAssetText() = runBlocking {
        var reads = 0
        val result = LocalUpgrade(db, { generation }) { key ->
            when (key) {
                "trackora_guest_route_v1" -> if (++reads > 2) """{"active":1,"pending":[]}""" else null
                localKey, "$localKey:1" -> validAssetJson
                else -> null
            }
        }.upgrade(generation)
        assertEquals(UpgradeResult.Failed.CONFLICT, result)
        assertTrue(dao.observeAssetsForWorkspace(destination).first().isEmpty())
    }

    @Test fun cancellationOnFinalReadEscapesAndRollsBack() = runBlocking {
        var reads = 0
        val action = LocalUpgrade(db, { generation }) { key ->
            if (key != localKey) null else {
                if (++reads > 2) throw CancellationException("stopped")
                validAssetJson
            }
        }
        try {
            action.upgrade(generation)
            throw AssertionError("Cancellation swallowed")
        } catch (_: CancellationException) { }
        assertTrue(dao.observeAssetsForWorkspace(destination).first().isEmpty())
    }

    @Test fun signInDuringFinalCheckRollsBackTheTransaction() = runBlocking {
        var current: LocalUpgradeGeneration? = generation
        var reads = 0
        val result = LocalUpgrade(db, { current }) { key ->
            if (key != localKey) null else {
                if (++reads > 2) current = null
                validAssetJson
            }
        }.upgrade(generation)
        assertEquals(UpgradeResult.Failed.SESSION, result)
        assertTrue(dao.observeAssetsForWorkspace(destination).first().isEmpty())
    }
}
