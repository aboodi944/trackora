// PROPOSED regression test for P1. Not in the repo. Drop into
// native-android/app/src/test/java/com/example/data/ once the fix lands.
// Expected to FAIL against native-2.0 today: damaged returns are not rejected and the device stays AVAILABLE.
package com.example.data

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CustodyDamagedReturnTest {
    private lateinit var inventory: AppDatabase
    private lateinit var directory: PeopleDatabase
    private lateinit var people: PeopleRepository
    private lateinit var custody: CustodyRepository
    private val scope = WorkspaceScope.Account("damage-a")
    private val signature = "0.1,0.1;0.4,0.5;0.8,0.2"
    private val handover = CustodyDraft("Good", "", signature, "IT Supervisor", signature)

    @Before fun open() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        inventory = AppDatabase.createInMemory(context)
        directory = PeopleDatabase.inMemory(context)
        people = PeopleRepository(directory) { s, id -> inventory.custodyDao().activeForPerson(s.id, id) }
        var sequence = 0
        custody = CustodyRepository(inventory, people) { "damage-event-${++sequence}" }
    }
    @After fun close() { directory.close(); inventory.close() }

    private suspend fun assignedDevice(): Pair<AssetEntity, CustodyEvent> {
        assertEquals(PeopleResult.Saved, people.save(scope, null, PersonDraft("Omar", "E-011"), 1) { true })
        val person = people.load(scope) { true }!!.single()
        val repo = AssetRepository(inventory.assetDao(), clock = { 10 }, idGenerator = { java.util.UUID.randomUUID().toString() })
        val asset = (repo.createAsset(scope.id, AssetDraft("LT-011", "Framework", "16")) as AssetWriteResult.Success).asset
        val assigned = custody.assign(scope, asset.id, asset.version, person.id, handover, 20) { true }
        return asset to (assigned as CustodyResult.Saved).event
    }

    @Test fun damagedReturnRequiresNotes() = runBlocking {
        val (asset, assignment) = assignedDevice()
        val damaged = CustodyDraft("Damaged", "", signature, "IT Supervisor", signature)
        assertEquals(CustodyResult.Invalid,
            custody.returnAsset(scope, asset.id, assignment.id, damaged, 30) { true })
        // Still on loan: nothing was written.
        assertEquals(assignment.id, inventory.custodyDao().active(scope.id, asset.id)!!.assignmentEventId)
    }

    @Test fun damagedReturnMovesDeviceToMaintenanceAndQueuesSync() = runBlocking {
        val (asset, assignment) = assignedDevice()
        val damaged = CustodyDraft("Damaged", "Screen cracked", signature, "IT Supervisor", signature)
        val pendingBefore = inventory.assetDao().pendingByVersion(scope.id).size

        assertTrue(custody.returnAsset(scope, asset.id, assignment.id, damaged, 30) { true } is CustodyResult.Saved)

        val row = inventory.assetDao().deviceRow(scope.id, asset.id)!!.visible()
        assertEquals(AssetAvailability.MAINTENANCE.storageKey, row.availability)
        assertEquals(asset.version + 1, row.version)
        assertEquals(pendingBefore + 1, inventory.assetDao().pendingByVersion(scope.id).size)
        assertEquals(null, inventory.custodyDao().active(scope.id, asset.id))
    }

    @Test fun goodReturnKeepsDeviceAvailable() = runBlocking {
        val (asset, assignment) = assignedDevice()
        assertTrue(custody.returnAsset(scope, asset.id, assignment.id, handover, 30) { true } is CustodyResult.Saved)
        assertEquals(AssetAvailability.AVAILABLE.storageKey,
            inventory.assetDao().deviceRow(scope.id, asset.id)!!.visible().availability)
    }
}
