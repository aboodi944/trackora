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
class RepairMigrationTest {
    @Test fun versionSevenAssetsSurviveAndRepairTablesStartEmpty() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "repairs-${System.nanoTime()}.db"
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11, AppDatabase.MIGRATION_11_12, AppDatabase.MIGRATION_12_13, AppDatabase.MIGRATION_13_14, AppDatabase.MIGRATION_14_15, AppDatabase.MIGRATION_15_16, AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18)
            .allowMainThreadQueries().build()
        try {
            val current = open()
            try {
                val created = AssetRepository(current.assetDao(), clock = { 10L }, idGenerator = { "asset-1" })
                    .createAsset("scope-a", AssetDraft(assetTag = "0042", manufacturer = "HP", model = "EliteBook",
                        serialNumber = "000123", availability = AssetAvailability.MAINTENANCE))
                assertTrue(created is AssetWriteResult.Success)
            } finally { current.close() }
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null,
                SQLiteDatabase.OPEN_READWRITE).use { sqlite ->
                sqlite.execSQL("DROP TABLE repair_events")
                sqlite.execSQL("DROP TABLE repair_tickets")
                sqlite.version = 7
            }
            val migrated = open()
            try {
                val asset = migrated.assetDao().getAssetById("scope-a", "asset-1")!!
                assertEquals("0042", asset.assetTag)
                assertEquals("000123", asset.serialNumber)
                assertEquals(AssetAvailability.MAINTENANCE.storageKey, asset.availability)
                assertTrue(migrated.repairDao().observeAll("scope-a").first().isEmpty())
                assertEquals(0, migrated.repairDao().countForAsset("scope-a", "asset-1"))
            } finally { migrated.close() }
        } finally { context.deleteDatabase(name) }
    }
}
