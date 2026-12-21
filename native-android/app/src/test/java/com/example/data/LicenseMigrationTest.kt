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
class LicenseMigrationTest {
    @Test fun versionEightRepairsSurviveAndLicensesStartEmpty() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "licenses-${System.nanoTime()}.db"
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11, AppDatabase.MIGRATION_11_12, AppDatabase.MIGRATION_12_13, AppDatabase.MIGRATION_13_14, AppDatabase.MIGRATION_14_15, AppDatabase.MIGRATION_15_16, AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18)
            .allowMainThreadQueries().build()
        try {
            val current = open()
            try {
                current.repairDao().insertTicket(RepairTicket("scope-a", "ticket-1", "asset-1", "0042", "000123",
                    "Fan noise", "", 0, RepairStatus.OPEN.key, false, 1, 10, 10, null))
            } finally { current.close() }
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null,
                SQLiteDatabase.OPEN_READWRITE).use { sqlite ->
                sqlite.execSQL("DROP TABLE software_licenses")
                sqlite.version = 8
            }
            val migrated = open()
            try {
                val ticket = migrated.repairDao().ticket("scope-a", "ticket-1")!!
                assertEquals("0042", ticket.assetTag)
                assertEquals("000123", ticket.serialNumber)
                assertTrue(migrated.licenseDao().observe("scope-a").first().isEmpty())
            } finally { migrated.close() }
        } finally { context.deleteDatabase(name) }
    }
}
