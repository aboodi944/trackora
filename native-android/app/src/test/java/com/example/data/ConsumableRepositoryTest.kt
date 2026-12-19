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
class ConsumableRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var stock: ConsumableRepository
    private val scope = WorkspaceScope.Account("stock-a")
    private val other = WorkspaceScope.Account("stock-b")
    private var sequence = 0

    @Before fun open() {
        db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext())
        stock = ConsumableRepository(db, clock = { 100L + sequence }, id = { "id-${++sequence}" })
    }

    @After fun close() = db.close()

    @Test fun createRecordsOpeningMovementAndBlocksDuplicates() = runBlocking {
        val item = (stock.create(scope, "  Toner   HP 26A ", "Store", "٥", "2") { true } as StockResult.Saved).item
        assertEquals("Toner HP 26A", item.name)
        assertEquals(5L, item.quantity)
        assertFalse(item.isLow)
        assertEquals(listOf(5L), stock.movements(scope).first().map { it.change })
        assertEquals(StockResult.Duplicate, stock.create(scope, "toner hp 26a", "STORE", "1", "0") { true })
        assertTrue(stock.create(scope, "Toner HP 26A", "Branch 2", "0", "1") { true } is StockResult.Saved)
        assertTrue(stock.create(other, "Toner HP 26A", "Store", "0", "0") { true } is StockResult.Saved)
        assertEquals(2, stock.items(scope).first().size)
    }

    @Test fun validation() = runBlocking {
        assertEquals(StockResult.NameRequired, stock.create(scope, " ", "Store", "1", "1") { true })
        assertEquals(StockResult.LocationRequired, stock.create(scope, "Mouse", " ", "1", "1") { true })
        assertEquals(StockResult.InvalidNumber, stock.create(scope, "Mouse", "Store", "-1", "1") { true })
        assertEquals(StockResult.InvalidNumber, stock.create(scope, "Mouse", "Store", "1.5", "1") { true })
        assertEquals(StockResult.TooLong, stock.create(scope, "x".repeat(101), "Store", "1", "1") { true })
        assertEquals(StockResult.WorkspaceChanged, stock.create(scope, "Mouse", "Store", "1", "1") { false })
        assertTrue(stock.items(scope).first().isEmpty())
    }

    @Test fun movementsNeverGoNegativeAndUseExactRevision() = runBlocking {
        val item = (stock.create(scope, "Cable", "Store", "3", "2") { true } as StockResult.Saved).item
        assertEquals(StockResult.Insufficient, stock.move(scope, item.id, item.revision, -4) { true })
        val out = (stock.move(scope, item.id, item.revision, -2) { true } as StockResult.Saved).item
        assertEquals(1L, out.quantity)
        assertTrue(out.isLow)
        assertEquals(StockResult.Stale, stock.move(scope, item.id, item.revision, 5) { true })
        val back = (stock.move(scope, item.id, out.revision, 10) { true } as StockResult.Saved).item
        assertEquals(11L, back.quantity)
        assertEquals(StockResult.InvalidNumber, stock.move(scope, item.id, back.revision, 0) { true })
        assertEquals(StockResult.NotFound, stock.move(other, item.id, back.revision, 1) { true })
        val history = stock.movements(scope).first()
        assertEquals(listOf(10L, -2L, 3L), history.map { it.change })
        assertEquals(11L, history.first().quantityAfter)
        assertEquals(11L, stock.items(scope).first().single().quantity)
    }

    @Test fun minimumChange() = runBlocking {
        val item = (stock.create(scope, "Battery", "Store", "4", "2") { true } as StockResult.Saved).item
        val raised = (stock.setMinimum(scope, item.id, item.revision, "10") { true } as StockResult.Saved).item
        assertTrue(raised.isLow)
        assertEquals(StockResult.InvalidNumber, stock.setMinimum(scope, item.id, raised.revision, "x") { true })
        assertEquals(StockResult.Stale, stock.setMinimum(scope, item.id, item.revision, "1") { true })
    }
}
