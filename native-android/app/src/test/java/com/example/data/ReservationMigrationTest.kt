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
class ReservationMigrationTest {
    @Test fun versionNineLicensesSurviveAndReservationsStartEmpty() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "reservations-${System.nanoTime()}.db"
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11, AppDatabase.MIGRATION_11_12, AppDatabase.MIGRATION_12_13, AppDatabase.MIGRATION_13_14, AppDatabase.MIGRATION_14_15, AppDatabase.MIGRATION_15_16, AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18)
            .allowMainThreadQueries().build()
        try {
            val current = open()
            try {
                current.licenseDao().insert(SoftwareLicense(workspaceId = "scope-a", id = "license-1", name = "Office",
                    vendor = "Microsoft", category = LicenseCategory.PRODUCTIVITY.key, totalSeats = 10, usedSeats = 4,
                    annualCostMilli = 0, renewalDate = "", notes = "", archived = false, revision = 1,
                    createdAt = 10, updatedAt = 10))
            } finally { current.close() }
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null,
                SQLiteDatabase.OPEN_READWRITE).use { sqlite ->
                sqlite.execSQL("DROP TABLE asset_reservations")
                sqlite.version = 9
            }
            val migrated = open()
            try {
                assertEquals("Office", migrated.licenseDao().observe("scope-a").first().single().name)
                assertTrue(migrated.reservationDao().observe("scope-a").first().isEmpty())
            } finally { migrated.close() }
        } finally { context.deleteDatabase(name) }
    }
}
