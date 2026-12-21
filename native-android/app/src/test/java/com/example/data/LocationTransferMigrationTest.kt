package com.example.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocationTransferMigrationTest {
    @Test fun existingTwoPointZeroInventoryAndOutboxSurviveLocationTablesMigration() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "locations-${System.nanoTime()}.db"
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11, AppDatabase.MIGRATION_11_12, AppDatabase.MIGRATION_12_13, AppDatabase.MIGRATION_13_14, AppDatabase.MIGRATION_14_15, AppDatabase.MIGRATION_15_16, AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18)
            .allowMainThreadQueries()
            .build()
        try {
            val initial = open()
            val asset = AssetEntity(
                id = "asset-1", workspaceId = "account_a", assetTag = "0007",
                normalizedTag = "0007", manufacturer = "Framework", model = "16",
                serialNumber = "00001234", location = "Existing free text",
                category = AssetCategory.LAPTOP.storageKey,
                availability = AssetAvailability.AVAILABLE.storageKey,
                createdAt = 10, updatedAt = 10
            )
            val mutation = SyncMutationEntity(
                mutationId = "pending-1", workspaceId = asset.workspaceId, entityId = asset.id,
                operation = SyncMutationEntity.OP_CREATE, baseVersion = 0, targetVersion = 1,
                payloadJson = "{}", createdAt = 10
            )
            try {
                initial.assetDao().insertAsset(asset)
                initial.assetDao().insertMutation(mutation)
            } finally {
                initial.close()
            }

            SQLiteDatabase.openDatabase(
                context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE
            ).use { sqlite ->
                sqlite.execSQL("DROP TABLE company_branding")
                sqlite.execSQL("ALTER TABLE custody_events DROP COLUMN brandingLogoPngBase64")
                sqlite.execSQL("ALTER TABLE custody_events DROP COLUMN brandingName")
                sqlite.execSQL("DROP TABLE asset_transfer_events")
                sqlite.execSQL("DROP TABLE locations")
                sqlite.version = 5
            }

            val migrated = open()
            try {
                assertEquals(asset, migrated.assetDao().getAssetById(asset.workspaceId, asset.id))
                assertEquals(listOf(mutation), migrated.assetDao().pendingByVersion(asset.workspaceId))
                assertTrue(migrated.locationTransferDao().observeLocations(asset.workspaceId).first().isEmpty())
                assertTrue(migrated.locationTransferDao().observeTransfers(asset.workspaceId).first().isEmpty())
                assertEquals("Existing free text", migrated.assetDao().getAssetById(asset.workspaceId, asset.id)!!.location)
            } finally {
                migrated.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
