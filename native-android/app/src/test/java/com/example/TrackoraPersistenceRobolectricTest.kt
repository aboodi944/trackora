package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.AssetAvailability
import com.example.data.AssetCategory
import com.example.data.AssetDraft
import com.example.data.AssetRepository
import com.example.data.AssetWriteResult
import com.example.data.SyncMutationEntity
import com.example.data.WorkspaceScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TrackoraPersistenceRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: AssetRepository
    private var currentTime = 1_700_000_000_000L

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = AppDatabase.createInMemory(context)
        repository = AssetRepository(
            assetDao = db.assetDao(),
            clock = { currentTime++ }
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `create persists asset with stable UUID, leading zero serial, and atomic pending mutation`() = runTest {
        val result = repository.createAsset(
            workspaceId = WorkspaceScope.DEFAULT.id,
            draft = AssetDraft(
                assetTag = "  IT-0001  ",
                manufacturer = " Dell ",
                model = " Latitude 7450 ",
                serialNumber = " 00042190 ",
                location = " Floor 3 ",
                category = AssetCategory.LAPTOP,
                availability = AssetAvailability.AVAILABLE
            )
        )

        assertTrue(result is AssetWriteResult.Success)
        val created = (result as AssetWriteResult.Success).asset
        assertEquals("IT-0001", created.assetTag)
        assertEquals("it-0001", created.normalizedTag)
        assertEquals("00042190", created.serialNumber)
        assertEquals(1L, created.version)
        assertFalse(created.isArchived)
        assertNull(created.archivedAt)

        val stored = repository.getAssetById(WorkspaceScope.DEFAULT.id, created.id)
        assertNotNull(stored)
        assertEquals("00042190", stored?.serialNumber)

        val mutations = repository.getPendingMutations(WorkspaceScope.DEFAULT.id)
        assertEquals(1, mutations.size)
        val mutation = mutations.first()
        assertEquals(created.id, mutation.entityId)
        assertEquals(SyncMutationEntity.OP_CREATE, mutation.operation)
        assertEquals(0L, mutation.baseVersion)
        assertEquals(1L, mutation.targetVersion)
        assertEquals(SyncMutationEntity.STATUS_PENDING, mutation.status)

        val json = JSONObject(mutation.payloadJson)
        assertEquals("00042190", json.getString("serialNumber"))
        assertEquals("IT-0001", json.getString("assetTag"))
    }

    @Test
    fun `trimmed case insensitive asset tag must be unique within workspace`() = runTest {
        val first = repository.createAsset(
            workspaceId = WorkspaceScope.DEFAULT.id,
            draft = AssetDraft(
                assetTag = "  LT-42  ",
                manufacturer = "Apple",
                model = "MacBook Pro"
            )
        )
        assertTrue(first is AssetWriteResult.Success)

        val duplicate = repository.createAsset(
            workspaceId = WorkspaceScope.DEFAULT.id,
            draft = AssetDraft(
                assetTag = "lt-42",
                manufacturer = "HP",
                model = "EliteBook"
            )
        )
        assertEquals(AssetWriteResult.DuplicateTag, duplicate)
        assertEquals(1, repository.getPendingMutations(WorkspaceScope.DEFAULT.id).size)
    }

    @Test
    fun `workspace separation isolates assets, unique tags, and pending mutations`() = runTest {
        val defaultRes = repository.createAsset(
            workspaceId = WorkspaceScope.DEFAULT.id,
            draft = AssetDraft(
                assetTag = "SHARED-01",
                manufacturer = "Cisco",
                model = "Catalyst 9300",
                serialNumber = "001122",
                category = AssetCategory.NETWORK
            )
        )
        val guestRes = repository.createAsset(
            workspaceId = WorkspaceScope.GUEST.id,
            draft = AssetDraft(
                assetTag = " shared-01 ",
                manufacturer = "Ubiquiti",
                model = "UniFi Pro",
                serialNumber = "009988",
                category = AssetCategory.NETWORK
            )
        )

        assertTrue(defaultRes is AssetWriteResult.Success)
        assertTrue(guestRes is AssetWriteResult.Success)

        val defaultList = repository.observeAssets(WorkspaceScope.DEFAULT.id).first()
        val guestList = repository.observeAssets(WorkspaceScope.GUEST.id).first()

        assertEquals(1, defaultList.size)
        assertEquals(1, guestList.size)
        assertEquals("Cisco", defaultList.first().manufacturer)
        assertEquals("Ubiquiti", guestList.first().manufacturer)

        // Cross-workspace lookup by ID returns null
        val guestId = (guestRes as AssetWriteResult.Success).asset.id
        assertNull(repository.getAssetById(WorkspaceScope.DEFAULT.id, guestId))

        // Pending mutations are strictly scoped per workspace
        assertEquals(1, repository.getPendingMutations(WorkspaceScope.DEFAULT.id).size)
        assertEquals(1, repository.getPendingMutations(WorkspaceScope.GUEST.id).size)
    }

    @Test
    fun `atomic edit enforces version check and rejects stale writes`() = runTest {
        val created = (repository.createAsset(
            workspaceId = WorkspaceScope.DEFAULT.id,
            draft = AssetDraft(
                assetTag = "MON-09",
                manufacturer = "LG",
                model = "UltraFine 27",
                serialNumber = "00055"
            )
        ) as AssetWriteResult.Success).asset

        val firstUpdate = repository.updateAsset(
            workspaceId = WorkspaceScope.DEFAULT.id,
            assetId = created.id,
            expectedVersion = 1L,
            draft = AssetDraft(
                assetTag = "MON-09",
                manufacturer = "LG",
                model = "UltraFine 27 5K",
                serialNumber = "00055",
                location = "Desk 14"
            )
        )
        assertTrue(firstUpdate is AssetWriteResult.Success)
        assertEquals(2L, (firstUpdate as AssetWriteResult.Success).asset.version)

        // Attempt stale write using outdated expectedVersion = 1L
        val staleUpdate = repository.updateAsset(
            workspaceId = WorkspaceScope.DEFAULT.id,
            assetId = created.id,
            expectedVersion = 1L,
            draft = AssetDraft(
                assetTag = "MON-09",
                manufacturer = "LG",
                model = "Stale Overwrite",
                serialNumber = "00055"
            )
        )
        assertEquals(AssetWriteResult.StaleVersion(2L), staleUpdate)

        val latest = repository.getAssetById(WorkspaceScope.DEFAULT.id, created.id)!!
        assertEquals("UltraFine 27 5K", latest.model)
        assertEquals(2L, latest.version)
        assertEquals(2, repository.getPendingMutations(WorkspaceScope.DEFAULT.id).size)
    }

    @Test
    fun `archive and restore operate via tombstones with version checks and mutations`() = runTest {
        val created = (repository.createAsset(
            workspaceId = WorkspaceScope.DEFAULT.id,
            draft = AssetDraft(
                assetTag = "MOB-77",
                manufacturer = "Google",
                model = "Pixel 9 Pro",
                serialNumber = "000999"
            )
        ) as AssetWriteResult.Success).asset

        val archivedResult = repository.setArchived(
            workspaceId = WorkspaceScope.DEFAULT.id,
            assetId = created.id,
            expectedVersion = 1L,
            archive = true
        )
        assertTrue(archivedResult is AssetWriteResult.Success)
        val archived = (archivedResult as AssetWriteResult.Success).asset
        assertTrue(archived.isArchived)
        assertNotNull(archived.archivedAt)
        assertEquals(2L, archived.version)

        // Stale archive call must fail
        val staleArchive = repository.setArchived(
            workspaceId = WorkspaceScope.DEFAULT.id,
            assetId = created.id,
            expectedVersion = 1L,
            archive = false
        )
        assertEquals(AssetWriteResult.StaleVersion(2L), staleArchive)

        // Restore with current version = 2L succeeds
        val restoredResult = repository.setArchived(
            workspaceId = WorkspaceScope.DEFAULT.id,
            assetId = created.id,
            expectedVersion = 2L,
            archive = false
        )
        assertTrue(restoredResult is AssetWriteResult.Success)
        val restored = (restoredResult as AssetWriteResult.Success).asset
        assertFalse(restored.isArchived)
        assertNull(restored.archivedAt)
        assertEquals(3L, restored.version)

        val ops = repository.getPendingMutations(WorkspaceScope.DEFAULT.id).map { it.operation }
        assertEquals(
            listOf(
                SyncMutationEntity.OP_CREATE,
                SyncMutationEntity.OP_ARCHIVE,
                SyncMutationEntity.OP_RESTORE
            ),
            ops
        )
    }

    @Test
    fun `room migration 1 to 3 preserves existing asset rows without destructive fallback`() = runTest {
        val migrationDbName = "migration_test_${System.nanoTime()}.db"
        val dbFile = context.getDatabasePath(migrationDbName)
        dbFile.parentFile?.mkdirs()

        // Create a real SQLite v1 database matching schema version 1
        val v1Db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        v1Db.execSQL(
            "CREATE TABLE IF NOT EXISTS `assets` (" +
                "`id` TEXT NOT NULL, " +
                "`workspaceId` TEXT NOT NULL, " +
                "`assetTag` TEXT NOT NULL, " +
                "`normalizedTag` TEXT NOT NULL, " +
                "`manufacturer` TEXT NOT NULL, " +
                "`model` TEXT NOT NULL, " +
                "`serialNumber` TEXT NOT NULL, " +
                "`location` TEXT NOT NULL, " +
                "`category` TEXT NOT NULL, " +
                "`availability` TEXT NOT NULL, " +
                "`isArchived` INTEGER NOT NULL, " +
                "`version` INTEGER NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`))"
        )
        v1Db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_assets_workspaceId_normalizedTag` " +
                "ON `assets` (`workspaceId`, `normalizedTag`)"
        )
        v1Db.execSQL(
            "INSERT INTO `assets` VALUES (" +
                "'uuid-legacy-1', 'default', 'LEG-001', 'leg-001', 'Lenovo', 'ThinkCentre', " +
                "'000777', 'Rack A', 'LAPTOP', 'AVAILABLE', 0, 1, 1000, 1000)"
        )
        v1Db.version = 1
        v1Db.close()

        // Open with both explicit migrations and NO destructive fallback
        val migratedRoomDb = Room.databaseBuilder(context, AppDatabase::class.java, migrationDbName)
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11, AppDatabase.MIGRATION_11_12, AppDatabase.MIGRATION_12_13, AppDatabase.MIGRATION_13_14, AppDatabase.MIGRATION_14_15, AppDatabase.MIGRATION_15_16, AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18)
            .allowMainThreadQueries()
            .build()

        try {
            val migratedRepo = AssetRepository(migratedRoomDb.assetDao())
            val legacyAsset = migratedRepo.getAssetById("default", "uuid-legacy-1")
            assertNotNull(legacyAsset)
            assertEquals("LEG-001", legacyAsset?.assetTag)
            assertEquals("000777", legacyAsset?.serialNumber)
            assertNull(legacyAsset?.archivedAt)

            // Confirm atomic update + pending_mutations table work post-migration
            val updateRes = migratedRepo.updateAsset(
                workspaceId = "default",
                assetId = "uuid-legacy-1",
                expectedVersion = 1L,
                draft = AssetDraft(
                    assetTag = "LEG-001",
                    manufacturer = "Lenovo",
                    model = "ThinkCentre M90",
                    serialNumber = "000777",
                    location = "Rack B"
                )
            )
            assertTrue(updateRes is AssetWriteResult.Success)
            assertEquals(1, migratedRepo.getPendingMutations("default").size)
        } finally {
            migratedRoomDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `atomic rollback on edit duplicate normalized tag leaves both records and pending mutations unchanged`() = runTest {
        val assetA = (repository.createAsset(
            workspaceId = WorkspaceScope.DEFAULT.id,
            draft = AssetDraft(
                assetTag = "TAG-001",
                manufacturer = "Dell",
                model = "Latitude"
            )
        ) as AssetWriteResult.Success).asset

        val assetB = (repository.createAsset(
            workspaceId = WorkspaceScope.DEFAULT.id,
            draft = AssetDraft(
                assetTag = "TAG-002",
                manufacturer = "HP",
                model = "ProBook"
            )
        ) as AssetWriteResult.Success).asset

        val mutationsBeforeCount = repository.getPendingMutations(WorkspaceScope.DEFAULT.id).size

        val editResult = repository.updateAsset(
            workspaceId = WorkspaceScope.DEFAULT.id,
            assetId = assetA.id,
            expectedVersion = assetA.version,
            draft = AssetDraft(
                assetTag = "  tag-002  ",
                manufacturer = "Dell",
                model = "Latitude Updated"
            )
        )

        assertEquals(AssetWriteResult.DuplicateTag, editResult)

        val latestA = repository.getAssetById(WorkspaceScope.DEFAULT.id, assetA.id)!!
        assertEquals("TAG-001", latestA.assetTag)
        assertEquals("tag-001", latestA.normalizedTag)
        assertEquals("Latitude", latestA.model)
        assertEquals(1L, latestA.version)

        val latestB = repository.getAssetById(WorkspaceScope.DEFAULT.id, assetB.id)!!
        assertEquals("TAG-002", latestB.assetTag)
        assertEquals("ProBook", latestB.model)
        assertEquals(1L, latestB.version)

        val mutationsAfter = repository.getPendingMutations(WorkspaceScope.DEFAULT.id)
        assertEquals(mutationsBeforeCount, mutationsAfter.size)
    }

    @Test
    fun `file backed database close and reopen after archive and restore preserves leading zero serials`() = runTest {
        val dbName = "file_backed_test_${System.nanoTime()}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        val fileDb = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .build()
        val fileRepo = AssetRepository(
            assetDao = fileDb.assetDao(),
            clock = { currentTime++ }
        )

        val createRes = fileRepo.createAsset(
            workspaceId = WorkspaceScope.DEFAULT.id,
            draft = AssetDraft(
                assetTag = "SRV-01",
                manufacturer = "Supermicro",
                model = "RackServer",
                serialNumber = "000998877",
                category = AssetCategory.NETWORK,
                availability = AssetAvailability.AVAILABLE
            )
        )
        assertTrue(createRes is AssetWriteResult.Success)
        val createdId = (createRes as AssetWriteResult.Success).asset.id

        val archiveRes = fileRepo.setArchived(
            workspaceId = WorkspaceScope.DEFAULT.id,
            assetId = createdId,
            expectedVersion = 1L,
            archive = true
        )
        assertTrue(archiveRes is AssetWriteResult.Success)

        val restoreRes = fileRepo.setArchived(
            workspaceId = WorkspaceScope.DEFAULT.id,
            assetId = createdId,
            expectedVersion = 2L,
            archive = false
        )
        assertTrue(restoreRes is AssetWriteResult.Success)

        fileDb.close()

        val reopenedDb = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .build()
        val reopenedRepo = AssetRepository(reopenedDb.assetDao())

        try {
            val reopenedAsset = reopenedRepo.getAssetById(WorkspaceScope.DEFAULT.id, createdId)
            assertNotNull(reopenedAsset)
            assertEquals("SRV-01", reopenedAsset?.assetTag)
            assertEquals("000998877", reopenedAsset?.serialNumber)
            assertFalse(reopenedAsset?.isArchived == true)
            assertNull(reopenedAsset?.archivedAt)
            assertEquals(3L, reopenedAsset?.version)
        } finally {
            reopenedDb.close()
            dbFile.delete()
        }
    }
}

