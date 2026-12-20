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
class RepairRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var repository: RepairRepository
    private lateinit var assets: AssetRepository
    private val scope = WorkspaceScope.Account("repairs-a")
    private val other = WorkspaceScope.Account("repairs-b")
    private var sequence = 0
    private var now = 100L

    @Before fun open() {
        db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext())
        repository = RepairRepository(db, clock = { now }, id = { "generated-${++sequence}" })
        assets = AssetRepository(db.assetDao(), clock = { 10L }, idGenerator = { "asset-${++sequence}" })
    }

    @After fun close() = db.close()

    private suspend fun asset(
        owner: WorkspaceScope = scope,
        tag: String = "0007",
        availability: AssetAvailability = AssetAvailability.AVAILABLE
    ): AssetEntity {
        val result = assets.createAsset(owner.id, AssetDraft(
            assetTag = tag, manufacturer = "Dell", model = "Latitude",
            serialNumber = "00042", location = "Store", availability = availability
        ))
        assertTrue(result is AssetWriteResult.Success)
        return (result as AssetWriteResult.Success).asset
    }

    private suspend fun current(id: String, owner: WorkspaceScope = scope) = db.assetDao().getAssetById(owner.id, id)!!

    private suspend fun open(device: AssetEntity, input: RepairInput = RepairInput(issue = "Screen flicker")) =
        repository.create(scope, device.id, device.version, input, logCompleted = false) { true }

    @Test fun openingTicketMarksDeviceUnderRepairWithVersionedOutboxUpdate() = runBlocking {
        val device = asset()
        val result = open(device, RepairInput(issue = "  Screen flicker  ", cost = "12.5")) as RepairResult.Saved
        assertEquals("Screen flicker", result.ticket.issue)
        assertEquals(RepairStatus.OPEN, result.ticket.repairStatus)
        assertEquals(12_500L, result.ticket.costMilli)
        assertEquals("0007", result.ticket.assetTag)
        val stored = current(device.id)
        assertEquals(AssetAvailability.MAINTENANCE.storageKey, stored.availability)
        assertEquals(device.version + 1, stored.version)
        val mutation = assets.getPendingMutations(scope.id).last()
        assertEquals(device.id, mutation.entityId)
        assertEquals(stored.version, mutation.targetVersion)
        assertEquals("MAINTENANCE", JSONObject(mutation.payloadJson).getString("availability"))
        val activity = repository.activity(scope, result.ticket.id) { true }!!
        assertEquals(listOf(RepairStatus.OPEN), activity.map { it.repairStatus })
    }

    @Test fun onlyOneActiveTicketAndOnlyFromStock() = runBlocking {
        val device = asset()
        open(device) as RepairResult.Saved
        val again = current(device.id)
        assertEquals(RepairResult.AlreadyOpen, open(again, RepairInput(issue = "Battery")))
        val reserved = asset(tag = "0008", availability = AssetAvailability.RESERVED)
        assertEquals(RepairResult.AssetNotEligible, open(reserved))
        assertEquals(1, repository.ticketsForAsset(scope, device.id).first().size)
        assertTrue(repository.ticketsForAsset(scope, reserved.id).first().isEmpty())
    }

    @Test fun validationMatchesOriginalRules() = runBlocking {
        val device = asset()
        assertEquals(RepairResult.IssueRequired, open(device, RepairInput(issue = "   ")))
        assertEquals(RepairResult.TechnicianRequired,
            open(device, RepairInput(issue = "Fan", status = RepairStatus.IN_PROGRESS)))
        assertEquals(RepairResult.InvalidCost, open(device, RepairInput(issue = "Fan", cost = "-1")))
        assertEquals(RepairResult.InvalidCost, open(device, RepairInput(issue = "Fan", cost = "1.2345")))
        assertEquals(RepairResult.InvalidStatus,
            open(device, RepairInput(issue = "Fan", status = RepairStatus.RESOLVED)))
        assertEquals(RepairResult.TooLong, open(device, RepairInput(issue = "x".repeat(301))))
        assertEquals(AssetAvailability.AVAILABLE.storageKey, current(device.id).availability)
    }

    @Test fun costAcceptsArabicDigitsAndDecimalMarks() {
        assertEquals(12_500L, RepairRules.parseCostMilli("١٢٫٥"))
        assertEquals(7_250L, RepairRules.parseCostMilli("7,25"))
        assertEquals(0L, RepairRules.parseCostMilli(""))
        assertNull(RepairRules.parseCostMilli("abc"))
        assertEquals("12.5", RepairRules.formatCost(12_500L))
        assertEquals("40", RepairRules.formatCost(40_000L))
    }

    @Test fun progressAndResolveWithReleaseReturnsDeviceToStock() = runBlocking {
        val device = asset()
        val opened = (open(device) as RepairResult.Saved).ticket
        var asset = current(device.id)
        val started = repository.update(scope, opened.id, opened.revision, asset.version,
            RepairInput(technician = "Ali", cost = "5", status = RepairStatus.IN_PROGRESS)) { true } as RepairResult.Saved
        assertEquals(RepairStatus.IN_PROGRESS, started.ticket.repairStatus)
        assertNull(started.asset)
        asset = current(device.id)
        assertEquals(RepairResult.InvalidStatus, repository.update(scope, opened.id, started.ticket.revision,
            asset.version, RepairInput(technician = "Ali", status = RepairStatus.OPEN)) { true })
        assertEquals(RepairResult.NoteRequired, repository.update(scope, opened.id, started.ticket.revision,
            asset.version, RepairInput(technician = "Ali", status = RepairStatus.RESOLVED)) { true })
        assertEquals(RepairResult.NothingChanged, repository.update(scope, opened.id, started.ticket.revision,
            asset.version, RepairInput(technician = "Ali", cost = "5", status = RepairStatus.IN_PROGRESS)) { true })
        now = 200L
        val resolved = repository.update(scope, opened.id, started.ticket.revision, asset.version,
            RepairInput(technician = "Ali", cost = "25", status = RepairStatus.RESOLVED,
                note = "Replaced panel", releaseToStock = true)) { true } as RepairResult.Saved
        assertEquals(RepairStatus.RESOLVED, resolved.ticket.repairStatus)
        assertEquals(200L, resolved.ticket.resolvedAt)
        assertEquals(AssetAvailability.AVAILABLE.storageKey, current(device.id).availability)
        val activity = repository.activity(scope, opened.id) { true }!!
        assertEquals(listOf(RepairStatus.OPEN, RepairStatus.IN_PROGRESS, RepairStatus.RESOLVED),
            activity.map { it.repairStatus })
        assertEquals("Replaced panel", activity.last().note)
        assertEquals(RepairResult.Stale, repository.update(scope, opened.id, resolved.ticket.revision,
            current(device.id).version, RepairInput(technician = "Ali", status = RepairStatus.IN_PROGRESS)) { true })
    }

    @Test fun resolvingWithoutReleaseKeepsDeviceInMaintenance() = runBlocking {
        val device = asset()
        val opened = (open(device) as RepairResult.Saved).ticket
        val asset = current(device.id)
        val resolved = repository.update(scope, opened.id, opened.revision, asset.version,
            RepairInput(status = RepairStatus.RESOLVED, note = "Awaiting QA")) { true } as RepairResult.Saved
        assertNull(resolved.asset)
        assertEquals(AssetAvailability.MAINTENANCE.storageKey, current(device.id).availability)
        // A new ticket can be opened while it stays under maintenance.
        assertTrue(open(current(device.id), RepairInput(issue = "Keyboard")) is RepairResult.Saved)
    }

    @Test fun loggingCompletedWorkKeepsDeviceStatus() = runBlocking {
        val device = asset(availability = AssetAvailability.RESERVED)
        val logged = repository.create(scope, device.id, device.version,
            RepairInput(issue = "Battery replaced", technician = "Vendor", cost = "30"), logCompleted = true) { true }
            as RepairResult.Saved
        assertTrue(logged.ticket.loggedComplete)
        assertEquals(RepairStatus.RESOLVED, logged.ticket.repairStatus)
        assertNull(logged.asset)
        val stored = current(device.id)
        assertEquals(AssetAvailability.RESERVED.storageKey, stored.availability)
        assertEquals(device.version, stored.version)
    }

    @Test fun staleVersionsAndWorkspaceChangesFailClosed() = runBlocking {
        val device = asset()
        assertEquals(RepairResult.Stale, repository.create(scope, device.id, device.version + 5,
            RepairInput(issue = "Fan"), logCompleted = false) { true })
        assertEquals(RepairResult.WorkspaceChanged, repository.create(scope, device.id, device.version,
            RepairInput(issue = "Fan"), logCompleted = false) { false })
        assertEquals(AssetAvailability.AVAILABLE.storageKey, current(device.id).availability)
        val opened = (open(device) as RepairResult.Saved).ticket
        val asset = current(device.id)
        assertEquals(RepairResult.Stale, repository.update(scope, opened.id, opened.revision, asset.version - 1,
            RepairInput(technician = "Ali", status = RepairStatus.IN_PROGRESS)) { true })
        assertEquals(RepairResult.Stale, repository.update(scope, opened.id, opened.revision + 1, asset.version,
            RepairInput(technician = "Ali", status = RepairStatus.IN_PROGRESS)) { true })
        assertEquals(RepairStatus.OPEN, repository.ticketsForAsset(scope, device.id).first().single().repairStatus)
    }

    @Test fun ticketsAreWorkspaceScoped() = runBlocking {
        val mine = asset()
        val theirs = asset(owner = other, tag = "0007")
        val ticket = (open(mine) as RepairResult.Saved).ticket
        assertEquals(RepairResult.NotFound, repository.create(other, mine.id, mine.version,
            RepairInput(issue = "Fan"), logCompleted = false) { true })
        assertEquals(RepairResult.NotFound, repository.update(other, ticket.id, ticket.revision, theirs.version,
            RepairInput(technician = "Ali", status = RepairStatus.IN_PROGRESS)) { true })
        assertTrue(repository.allTickets(other).first().isEmpty())
        assertEquals(listOf(ticket.id), repository.allTickets(scope).first().map { it.id })
        assertTrue(repository.activity(other, ticket.id) { true }!!.isEmpty())
    }
}
