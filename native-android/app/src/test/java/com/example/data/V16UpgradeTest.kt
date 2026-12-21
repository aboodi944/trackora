package com.example.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Upgrades a real version-16 file (branding table without currencyCode, no loan extension table)
 * through the v17 and v18 migrations, and checks the saved data survives with KWD as the default.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class V16UpgradeTest {
    @Test
    fun v16BrandingSurvivesUpgradeWithKwdDefault() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "v16-${System.nanoTime()}.db"
        try {
            // Build a file that looks like version 16: the table as it was before currency existed.
            val seed = Room.databaseBuilder(context, AppDatabase::class.java, name).allowMainThreadQueries().build()
            seed.openHelper.writableDatabase.let { sqlite ->
                sqlite.execSQL("DROP TABLE company_branding")
                sqlite.execSQL("DROP TABLE IF EXISTS custody_loan_extensions")
                sqlite.execSQL("""CREATE TABLE company_branding (workspaceId TEXT NOT NULL, companyName TEXT NOT NULL,
                    logoPngBase64 TEXT, revision INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
                    PRIMARY KEY(workspaceId))""")
                sqlite.execSQL("INSERT INTO company_branding VALUES ('ws-old', 'Old Co', NULL, 3, 99)")
            }
            seed.close()
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use {
                it.version = 16
            }

            val upgraded = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18)
                .allowMainThreadQueries().build()
            try {
                val branding = upgraded.brandingDao().observe("ws-old").first()
                assertNotNull(branding)
                assertEquals("Old Co", branding!!.companyName)
                assertEquals(3L, branding.revision)
                assertEquals("KWD", branding.currencyCode)
                assertEquals(0, upgraded.loanExtensionDao().lastSeq("ws-old", "assign-1"))
            } finally { upgraded.close() }
        } finally { context.deleteDatabase(name) }
    }
}
