package com.example.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.CustodyDocument
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CustodyBatchMigrationTest {
    @Test fun existingTwoPointZeroCustodyRecordAndLockSurviveNullableBatchColumn() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "custody-batch-${System.nanoTime()}.db"
        val event = CustodyEvent("scope-a", "signed-1", CustodyEvent.ASSIGN,
            "asset-1", "LT-0001", "00001", "person-1", "Fixture person", "E-1",
            "Good", "Charger", "0.1,0.1;0.5,0.5", "Fixture issuer", "0.1,0.1;0.5,0.5", 100)
        val lock = ActiveCustody(event.workspaceId, event.assetId, event.id, event.personId, event.createdAt)
        val code = CustodyDocument.recordCode(event)
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11, AppDatabase.MIGRATION_11_12, AppDatabase.MIGRATION_12_13, AppDatabase.MIGRATION_13_14, AppDatabase.MIGRATION_14_15, AppDatabase.MIGRATION_15_16, AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18).allowMainThreadQueries().build()
        try {
            val initial = open()
            try {
                initial.custodyDao().insertEvent(event)
                initial.custodyDao().insertActive(lock)
            } finally { initial.close() }
            // Only the synthetic 2.0 fixture is converted to the previous schema shape.
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL("DROP TABLE company_branding")
                db.execSQL("ALTER TABLE custody_events DROP COLUMN brandingLogoPngBase64")
                db.execSQL("ALTER TABLE custody_events DROP COLUMN brandingName")
                db.execSQL("ALTER TABLE custody_events DROP COLUMN batchId")
                db.version = 4
            }
            val db = open()
            try {
                val restored = db.custodyDao().event(event.workspaceId, event.id)!!
                assertEquals(event, restored)
                assertEquals(code, CustodyDocument.recordCode(restored))
                assertEquals(lock, db.custodyDao().active(event.workspaceId, event.assetId))
                assertNull(db.custodyDao().event("scope-b", event.id))
            } finally { db.close() }
        } finally { context.deleteDatabase(name) }
    }
}
