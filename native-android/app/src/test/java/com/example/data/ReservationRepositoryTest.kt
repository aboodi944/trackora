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
class ReservationRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var repository: ReservationRepository
    private lateinit var assets: AssetRepository
    private val scope = WorkspaceScope.Account("reservations-a")
    private val other = WorkspaceScope.Account("reservations-b")
    private var sequence = 0
    private var today = "2027-01-10"

    @Before fun open() {
        db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext())
        repository = ReservationRepository(db, clock = { 100L }, today = { today }, id = { "booking-${++sequence}" })
        assets = AssetRepository(db.assetDao(), clock = { 10L }, idGenerator = { "asset-${++sequence}" })
    }

    @After fun close() = db.close()

    private suspend fun asset(owner: WorkspaceScope = scope, availability: AssetAvailability = AssetAvailability.AVAILABLE): AssetEntity {
        val result = assets.createAsset(owner.id, AssetDraft(assetTag = "RES$sequence", manufacturer = "Lenovo",
            model = "X1", serialNumber = "00099", location = "Store", availability = availability))
        return (result as AssetWriteResult.Success).asset
    }

    private suspend fun book(device: AssetEntity, pickup: String, due: String, name: String = "Sara") =
        repository.create(scope, device.id, ReservationKind.EMPLOYEE, name, pickup, due) { true }

    @Test fun createsInclusiveBookingWithoutChangingAsset() = runBlocking {
        val device = asset()
        val saved = (book(device, "2027-01-12", "2027-01-15", "  Sara  ") as ReservationResult.Saved).reservation
        assertEquals("Sara", saved.recipient)
        assertEquals(ReservationState.BOOKED, saved.reservationState)
        assertEquals(device.assetTag, saved.assetTag)
        val stored = db.assetDao().getAssetById(scope.id, device.id)!!
        assertEquals(device.version, stored.version)
        assertEquals(AssetAvailability.AVAILABLE.storageKey, stored.availability)
        assertEquals(listOf(saved), repository.reservations(scope).first())
        assertTrue(repository.reservations(other).first().isEmpty())
    }

    @Test fun overlappingDatesAreRejectedInclusively() = runBlocking {
        val device = asset()
        val first = (book(device, "2027-01-12", "2027-01-15") as ReservationResult.Saved).reservation
        val clash = book(device, "2027-01-15", "2027-01-20", "Omar")
        assertEquals(ReservationResult.Conflict(first), clash)
        assertTrue(book(device, "2027-01-16", "2027-01-20", "Omar") is ReservationResult.Saved)
        // Cancelled bookings free their dates.
        val cancelled = repository.cancel(scope, first.id, first.revision) { true } as ReservationResult.Saved
        assertEquals(ReservationState.CANCELLED, cancelled.reservation.reservationState)
        assertTrue(book(device, "2027-01-12", "2027-01-14", "Huda") is ReservationResult.Saved)
    }

    @Test fun validationAndAvailability() = runBlocking {
        val device = asset()
        assertEquals(ReservationResult.RecipientRequired, book(device, "2027-01-12", "2027-01-15", " "))
        assertEquals(ReservationResult.TooLong, book(device, "2027-01-12", "2027-01-15", "x".repeat(81)))
        assertEquals(ReservationResult.InvalidDates, book(device, "2027-01-09", "2027-01-15"))
        assertEquals(ReservationResult.InvalidDates, book(device, "2027-01-15", "2027-01-12"))
        assertEquals(ReservationResult.InvalidDates, book(device, "2027-02-30", "2027-03-01"))
        val reserved = asset(availability = AssetAvailability.RESERVED)
        assertEquals(ReservationResult.AssetUnavailable, book(reserved, "2027-01-12", "2027-01-15"))
        val repairs = RepairRepository(db, clock = { 50L }, id = { "repair-${++sequence}" })
        repairs.create(scope, device.id, device.version, RepairInput(issue = "Fan"), logCompleted = false) { true }
        assertEquals(ReservationResult.AssetUnavailable, book(device, "2027-01-12", "2027-01-15"))
        assertTrue(repository.reservations(scope).first().isEmpty())
    }

    @Test fun rescheduleUsesExactRevisionAndSkipsItself() = runBlocking {
        val device = asset()
        val booking = (book(device, "2027-01-12", "2027-01-15") as ReservationResult.Saved).reservation
        val moved = (repository.reschedule(scope, booking.id, booking.revision, "2027-01-14", "2027-01-18") { true }
            as ReservationResult.Saved).reservation
        assertEquals("2027-01-14", moved.pickupDate)
        assertEquals(2L, moved.revision)
        assertEquals(ReservationResult.Stale, repository.reschedule(scope, booking.id, booking.revision,
            "2027-01-20", "2027-01-21") { true })
        assertEquals(ReservationResult.NotFound, repository.cancel(other, booking.id, moved.revision) { true })
    }

    @Test fun handoverRequiresCustodyInsideWindow() = runBlocking {
        val device = asset()
        val booking = (book(device, "2027-01-10", "2027-01-12") as ReservationResult.Saved).reservation
        assertEquals(ReservationResult.NotHandedOver, repository.markHandedOver(scope, booking.id, booking.revision) { true })
        db.custodyDao().insertActive(ActiveCustody(scope.id, device.id, "assign-1", "person-1", 200L))
        val issued = (repository.markHandedOver(scope, booking.id, booking.revision) { true }
            as ReservationResult.Saved).reservation
        assertEquals(ReservationState.ISSUED, issued.reservationState)
        assertFalse(issued.isUpcoming(today))
        assertEquals(ReservationResult.Stale, repository.cancel(scope, booking.id, issued.revision) { true })
    }

    @Test fun pastBookingsBecomeHistoryAndWorkspaceChangeFailsClosed() = runBlocking {
        val device = asset()
        val booking = (book(device, "2027-01-10", "2027-01-11") as ReservationResult.Saved).reservation
        today = "2027-01-12"
        assertFalse(booking.isUpcoming(today))
        assertEquals(ReservationResult.WorkspaceChanged,
            repository.create(scope, device.id, ReservationKind.DEPARTMENT, "IT", "2027-01-20", "2027-01-21") { false })
        assertEquals(1, repository.reservations(scope).first().size)
    }
}
