package com.example.data

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FeatureSyncTest {
    private class FakeCloud : RemoteRecordStore {
        val rows = linkedMapOf<String, RemoteRecord>()
        var online = true
        var puts = 0
        override suspend fun list(uid: String) = if (online) rows.values.toList() else null
        override suspend fun put(uid: String, record: RemoteRecord): Boolean {
            if (!online) return false
            puts++; rows[record.id] = record; return true
        }
    }

    private val scope = WorkspaceScope.Account("syncUser")
    private lateinit var a: AppDatabase
    private lateinit var b: AppDatabase
    private val cloud = FakeCloud()

    @Before fun open() {
        a = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext())
        b = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext())
    }
    @After fun close() { a.close(); b.close() }

    private fun sync(db: AppDatabase) = runBlocking {
        val tables = FeatureSync.TABLES.filter { it != "people" }.associateWith { db.openHelper.writableDatabase }
        FeatureSync(db, tables, cloud, clock = { 50L }).sync(scope) { true }
    }

    @Test fun recordsTravelBetweenDevicesWithEditsAndRemovals() = runBlocking {
        val stockA = ConsumableRepository(a, id = { "item-1" })
        stockA.create(scope, "Toner", "Store", "3", "1") { true }
        val firstA = sync(a)
        assertFalse(firstA.failed)
        assertEquals(2, firstA.uploaded) // the item and its opening movement

        assertEquals(2, sync(b).applied)
        val stockB = ConsumableRepository(b, id = { "move-b" })
        val onB = stockB.items(scope).first().single()
        assertEquals("Toner", onB.name)
        assertEquals(scope.id, onB.workspaceId)

        // Nothing changed: a second pass uploads and applies nothing.
        assertEquals(FeatureSyncReport(0, 0, false), sync(a))

        stockB.move(scope, onB.id, onB.revision, -2) { true }
        assertEquals(2, sync(b).uploaded) // updated item + new movement
        sync(a)
        assertEquals(1L, stockA.items(scope).first().single().quantity)
        assertEquals(2, stockA.movements(scope).first().size)

        // A removal on one device becomes a tombstone and removes the row on the other.
        val seatsA = a.openHelper.writableDatabase
        seatsA.execSQL("INSERT INTO license_seats(workspaceId, licenseId, personId, personName, assignedAt) VALUES (?, 'lic', 'p1', 'Sara', 1)", arrayOf(scope.id))
        sync(a); sync(b)
        assertEquals(1, b.licenseSeatDao().observe(scope.id).first().size)
        seatsA.execSQL("DELETE FROM license_seats WHERE workspaceId = ?", arrayOf(scope.id))
        sync(a)
        assertTrue(cloud.rows.values.any { it.table == "license_seats" && it.deleted && it.json.isEmpty() })
        sync(b)
        assertTrue(b.licenseSeatDao().observe(scope.id).first().isEmpty())
    }

    @Test fun firstSyncPrefersCloudAndLaterConflictsPreferThisDevice() = runBlocking {
        val sql = "INSERT OR REPLACE INTO license_seats(workspaceId, licenseId, personId, personName, assignedAt) VALUES (?, 'lic', 'p1', ?, 1)"
        a.openHelper.writableDatabase.execSQL(sql, arrayOf(scope.id, "Cloud name"))
        sync(a)
        b.openHelper.writableDatabase.execSQL(sql, arrayOf(scope.id, "Local name"))
        sync(b)
        assertEquals("Cloud name", b.licenseSeatDao().observe(scope.id).first().single().personName)
        // Both change after syncing: the device that syncs wins.
        a.openHelper.writableDatabase.execSQL(sql, arrayOf(scope.id, "From A"))
        b.openHelper.writableDatabase.execSQL(sql, arrayOf(scope.id, "From B"))
        sync(a); sync(b); sync(a)
        assertEquals("From B", a.licenseSeatDao().observe(scope.id).first().single().personName)
        assertEquals("From B", b.licenseSeatDao().observe(scope.id).first().single().personName)
    }

    @Test fun offlineOrStaleWorkspaceChangesNothing() = runBlocking {
        ConsumableRepository(a, id = { "x" }).create(scope, "Cable", "Store", "1", "0") { true }
        cloud.online = false
        assertTrue(sync(a).failed)
        assertTrue(cloud.rows.isEmpty())
        cloud.online = true
        val tables = FeatureSync.TABLES.filter { it != "people" }.associateWith { a.openHelper.writableDatabase }
        assertTrue(FeatureSync(a, tables, cloud).sync(scope) { false }.failed)
        assertTrue(cloud.rows.isEmpty())
        assertTrue(a.recordSyncDao().all(scope.id).isEmpty())
        assertEquals(2, sync(a).uploaded)
    }
}
