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
class LoanMigrationTest {
    @Test fun versionTenReservationsSurviveAndLoansStartEmpty() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "loans-${System.nanoTime()}.db"
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_10_11, AppDatabase.MIGRATION_11_12, AppDatabase.MIGRATION_12_13, AppDatabase.MIGRATION_13_14, AppDatabase.MIGRATION_14_15, AppDatabase.MIGRATION_15_16, AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18)
            .allowMainThreadQueries().build()
        try {
            val current = open()
            try {
                current.reservationDao().insert(AssetReservation("scope-a", "booking-1", "asset-1", "0042", "000123",
                    ReservationKind.EMPLOYEE.key, "Sara", "2027-01-10", "2027-01-12", ReservationState.BOOKED.key, 1, 10, 10))
            } finally { current.close() }
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null,
                SQLiteDatabase.OPEN_READWRITE).use { sqlite ->
                sqlite.execSQL("DROP TABLE custody_loans")
                sqlite.version = 10
            }
            val migrated = open()
            try {
                assertEquals("Sara", migrated.reservationDao().observe("scope-a").first().single().recipient)
                assertTrue(migrated.loanDao().observe("scope-a").first().isEmpty())
            } finally { migrated.close() }
        } finally { context.deleteDatabase(name) }
    }
}
