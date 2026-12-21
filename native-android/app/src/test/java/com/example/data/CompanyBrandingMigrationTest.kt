package com.example.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CompanyBrandingMigrationTest {
    @Test fun versionSixCustodyRowsKeepDefaultBrandAndSettingsStartEmpty() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "branding-${System.nanoTime()}.db"
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11, AppDatabase.MIGRATION_11_12, AppDatabase.MIGRATION_12_13, AppDatabase.MIGRATION_13_14, AppDatabase.MIGRATION_14_15, AppDatabase.MIGRATION_15_16, AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18)
            .allowMainThreadQueries().build()
        val signature = "0.1,0.1;0.4,0.5"
        try {
            val current = open()
            try {
                current.custodyDao().insertEvent(CustodyEvent(
                    "scope-a", "event-1", CustodyEvent.ASSIGN, "asset-1", "0007", "00007",
                    "person-1", "Fixture", "E-1", "Good", "", signature, "Issuer", signature, 10
                ))
            } finally { current.close() }
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null,
                SQLiteDatabase.OPEN_READWRITE).use { sqlite ->
                sqlite.execSQL("DROP TABLE company_branding")
                sqlite.execSQL("""CREATE TABLE custody_events_v6 (
                    workspaceId TEXT NOT NULL, id TEXT NOT NULL, kind TEXT NOT NULL,
                    assetId TEXT NOT NULL, assetTag TEXT NOT NULL, serialNumber TEXT NOT NULL,
                    personId TEXT NOT NULL, personName TEXT NOT NULL, employeeId TEXT NOT NULL,
                    condition TEXT NOT NULL, notes TEXT NOT NULL, custodianSignature TEXT NOT NULL,
                    issuerName TEXT NOT NULL, issuerSignature TEXT NOT NULL, createdAt INTEGER NOT NULL,
                    assignmentEventId TEXT, batchId TEXT, PRIMARY KEY(workspaceId, id))""")
                val columns = "workspaceId,id,kind,assetId,assetTag,serialNumber,personId,personName," +
                    "employeeId,condition,notes,custodianSignature,issuerName,issuerSignature,createdAt," +
                    "assignmentEventId,batchId"
                sqlite.execSQL("INSERT INTO custody_events_v6 ($columns) SELECT $columns FROM custody_events")
                sqlite.execSQL("DROP TABLE custody_events")
                sqlite.execSQL("ALTER TABLE custody_events_v6 RENAME TO custody_events")
                sqlite.execSQL("CREATE INDEX index_custody_events_workspaceId_assetId_createdAt ON custody_events(workspaceId,assetId,createdAt)")
                sqlite.execSQL("CREATE INDEX index_custody_events_workspaceId_personId_createdAt ON custody_events(workspaceId,personId,createdAt)")
                sqlite.execSQL("CREATE UNIQUE INDEX index_custody_events_workspaceId_assignmentEventId ON custody_events(workspaceId,assignmentEventId)")
                sqlite.version = 6
            }
            val migrated = open()
            try {
                val event = migrated.custodyDao().event("scope-a", "event-1")!!
                assertEquals(CompanyBranding.DEFAULT_NAME, event.brandingName)
                assertNull(event.brandingLogoPngBase64)
                assertNull(migrated.brandingDao().current("scope-a"))
            } finally { migrated.close() }
        } finally { context.deleteDatabase(name) }
    }
}
