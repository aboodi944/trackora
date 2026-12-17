package com.example.data

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocationTransferRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var repository: LocationTransferRepository
    private val scope = WorkspaceScope.Account("locations-a")
    private val other = WorkspaceScope.Account("locations-b")
    private var sequence = 0

    @Before fun open() {
        db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext())
        repository = LocationTransferRepository(db, clock = { 100L }, id = { "generated-${++sequence}" })
    }

    @After fun close() = db.close()

    private suspend fun location(
        owner: WorkspaceScope = scope,
        name: String = "Main Office",
        code: String = "HQ"
    ): LocationEntity {
        val result = repository.saveLocation(owner, null, null, LocationDraft(name, code), isCurrent = { true })
        assertTrue(result is LocationResult.Saved)
        return (result as LocationResult.Saved).location
    }

    private suspend fun asset(
        owner: WorkspaceScope = scope,
        tag: String = "0007",
        serial: String = "00001234",
        location: String = "Store"
    ): AssetEntity {
        val repo = AssetRepository(db.assetDao(), clock = { 10L }, idGenerator = { "asset-${++sequence}" })
        val result = repo.createAsset(owner.id, AssetDraft(
            assetTag = tag, manufacturer = "Framework", model = "16",
            serialNumber = serial, location = location
        ))
        assertTrue(result is AssetWriteResult.Success)
        return (result as AssetWriteResult.Success).asset
    }

    @Test fun directoriesAreWorkspaceScopedAndRejectDuplicateNameOrCode() = runBlocking {
        val first = location(name = "Clinic A", code = "C-001")
        assertEquals(LocationResult.DuplicateName, repository.saveLocation(
            scope, null, null, LocationDraft("  CLINIC A  ", "C-002")) { true })
        assertEquals(LocationResult.DuplicateCode, repository.saveLocation(
            scope, null, null, LocationDraft("Clinic B", " c-001 ")) { true })
        val foreign = location(other, "Clinic A", "C-001")
        assertNotEquals(first.workspaceId, foreign.workspaceId)
        assertEquals(listOf(first), repository.locations(scope).first())
        assertEquals(listOf(foreign), repository.locations(other).first())
    }

    @Test fun updateAndArchiveUseExactRevisionAndProtectLocationsInUse() = runBlocking {
        val original = location()
        val updated = repository.saveLocation(scope, original.id, original.revision,
            LocationDraft("Main Campus", "HQ", "Ground floor")) { true } as LocationResult.Saved
        assertEquals(2, updated.location.revision)
        assertEquals(LocationResult.Stale, repository.saveLocation(
            scope, original.id, original.revision, LocationDraft("Old edit")) { true })
        asset(location = "Main Campus")
        assertEquals(LocationResult.InUse, repository.setArchived(
            scope, original.id, updated.location.revision, true) { true })
        assertFalse(repository.locations(scope).first().single().archived)
    }

    @Test fun transferAtomicallyUpdatesAssetOutboxAndImmutableScopedHistory() = runBlocking {
        val destination = location(name = "Branch 02", code = "B-02")
        val original = asset()
        val before = db.assetDao().pendingByVersion(scope.id)
        val result = repository.transfer(
            scope, original.id, original.version, destination.id, destination.revision,
            performedBy = "IT Supervisor", notes = "Approved move", isCurrent = { true }
        ) as TransferResult.Saved

        assertEquals("0007", result.event.assetTag)
        assertEquals("00001234", result.event.serialNumber)
        assertEquals("Store", result.event.fromLocationName)
        assertEquals("Branch 02", result.event.toLocationName)
        assertEquals(original.version + 1, result.asset.version)
        val stored = db.assetDao().getAssetById(scope.id, original.id)!!
        assertEquals("Branch 02", stored.location)
        assertEquals(original.version + 1, stored.version)

        val after = db.assetDao().pendingByVersion(scope.id)
        assertEquals(before.size + 1, after.size)
        val mutation = after.single { it.entityId == original.id && it.targetVersion == original.version + 1 }
        assertEquals(SyncMutationEntity.OP_UPDATE, mutation.operation)
        val payload = JSONObject(mutation.payloadJson)
        assertEquals("Branch 02", payload.getString("location"))
        assertEquals("00001234", payload.getString("serialNumber"))
        assertEquals(stored.version, payload.getLong("version"))
        assertEquals(listOf(result.event), repository.transferHistory(scope, original.id) { true })
        assertTrue(repository.transferHistory(other, original.id) { true }!!.isEmpty())
    }

    @Test fun staleForeignArchivedAndSameDestinationSelectionsNeverWrite() = runBlocking {
        val destination = location()
        val original = asset(location = destination.name)
        val pending = db.assetDao().pendingByVersion(scope.id)

        assertEquals(TransferResult.AlreadyThere, repository.transfer(
            scope, original.id, original.version, destination.id, destination.revision,
            "Operator", "", isCurrent = { true }))
        assertEquals(TransferResult.Stale, repository.transfer(
            scope, original.id, original.version + 1, destination.id, destination.revision,
            "Operator", "", isCurrent = { true }))
        assertEquals(TransferResult.DestinationUnavailable, repository.transfer(
            other, original.id, original.version, destination.id, destination.revision,
            "Operator", "", isCurrent = { true }))
        assertTrue(repository.transfers(scope).first().isEmpty())
        assertEquals(pending, db.assetDao().pendingByVersion(scope.id))
    }

    @Test fun activeCustodyBlocksTransferWithoutEventAssetOrOutboxChanges() = runBlocking {
        val destination = location()
        val original = asset()
        db.custodyDao().insertEvent(CustodyEvent(
            workspaceId = scope.id, id = "assignment", kind = CustodyEvent.ASSIGN,
            assetId = original.id, assetTag = original.assetTag, serialNumber = original.serialNumber,
            personId = "person", personName = "Mina", employeeId = "E-1",
            condition = "Good", notes = "", custodianSignature = "0.1,0.1;0.2,0.2",
            issuerName = "IT", issuerSignature = "0.1,0.1;0.2,0.2", createdAt = 20
        ))
        db.custodyDao().insertActive(ActiveCustody(scope.id, original.id, "assignment", "person", 20))
        val pending = db.assetDao().pendingByVersion(scope.id)
        assertEquals(TransferResult.CustodyLocked, repository.transfer(
            scope, original.id, original.version, destination.id, destination.revision,
            "Operator", "", isCurrent = { true }))
        assertEquals(original, db.assetDao().getAssetById(scope.id, original.id))
        assertTrue(repository.transfers(scope).first().isEmpty())
        assertEquals(pending, db.assetDao().pendingByVersion(scope.id))
    }

    @Test fun workspaceChangeAfterWritesRollsBackAssetEventAndOutbox() = runBlocking {
        val destination = location()
        val original = asset()
        val pending = db.assetDao().pendingByVersion(scope.id)
        var checks = 0
        val result = repository.transfer(
            scope, original.id, original.version, destination.id, destination.revision,
            "Operator", "", isCurrent = { ++checks < 3 }
        )
        assertEquals(TransferResult.WorkspaceChanged, result)
        assertEquals(3, checks)
        assertEquals(original, db.assetDao().getAssetById(scope.id, original.id))
        assertTrue(repository.transfers(scope).first().isEmpty())
        assertEquals(pending, db.assetDao().pendingByVersion(scope.id))
    }

    @Test fun historyUsesBothAssetAndWorkspaceEvenWhenIdsAreReused() = runBlocking {
        val first = location(scope, "Site A")
        val second = location(other, "Site B")
        val fixture = asset()
        val foreign = fixture.copy(workspaceId = other.id, location = "Foreign store")
        db.assetDao().insertAsset(foreign)
        val local = repository.transfer(scope, fixture.id, fixture.version, first.id,
            first.revision, "Local operator", "") { true } as TransferResult.Saved
        val remote = repository.transfer(other, foreign.id, foreign.version, second.id,
            second.revision, "Foreign operator", "") { true } as TransferResult.Saved
        assertEquals(listOf(local.event), repository.transferHistory(scope, fixture.id) { true })
        assertEquals(listOf(remote.event), repository.transferHistory(other, fixture.id) { true })
        assertTrue(repository.transferHistory(scope, "unrelated-asset") { true }!!.isEmpty())
        assertNotEquals(local.event.recordCode(), remote.event.recordCode())
    }

    @Test fun invalidInputAndReadGuardFailClosed() = runBlocking {
        val destination = location()
        val original = asset()
        assertEquals(TransferResult.Invalid, repository.transfer(
            scope, original.id, original.version, destination.id, destination.revision,
            " ", "", isCurrent = { true }))
        assertEquals(TransferResult.WorkspaceChanged, repository.transfer(
            scope, original.id, original.version, destination.id, destination.revision,
            "Operator", "", isCurrent = { false }))
        assertNull(repository.transferHistory(scope, original.id) { false })
        assertTrue(repository.transfers(scope).first().isEmpty())
    }
}
