package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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
class PeopleRepositoryTest {
    private lateinit var db: PeopleDatabase
    private lateinit var repo: PeopleRepository
    private val a = WorkspaceScope.Account("people-a")
    private val b = WorkspaceScope.Account("people-b")
    private val draft = PersonDraft("  Test Employee  ", " ID-01 ", "Test@example.com", "IT", "Fixture")

    @Before fun setup() {
        db = PeopleDatabase.inMemory(ApplicationProvider.getApplicationContext())
        repo = PeopleRepository(db)
    }
    @After fun close() { db.close() }
    @Test fun identityAndScopeAreIndependent() = runBlocking {
        assertEquals(PeopleResult.Saved, repo.save(a, null, draft, 1) { true })
        assertTrue(repo.load(b) { true }!!.isEmpty())
        assertTrue(repo.load(WorkspaceScope.GUEST) { true }!!.isEmpty())
        val row = repo.load(a) { true }!!.single()
        assertEquals("Test Employee", row.name)
        assertEquals("ID-01", row.employeeId)
        assertTrue(row.matches("id-01"))
        assertTrue(row.matches("EXAMPLE"))
        assertFalse(row.matches("Missing"))
        assertEquals(PeopleResult.Unavailable, repo.save(b, row, draft, 2) { true })
        assertEquals(PeopleResult.Unavailable, repo.setArchived(b, row, true, 2) { true })
        assertEquals(PeopleResult.Saved, repo.save(b, null, draft, 2) { true })
        assertNotEquals(row.id, repo.load(b) { true }!!.single().id)
    }
    @Test fun duplicateIdentitiesAreNotReusedEvenWhenArchived() = runBlocking {
        assertEquals(PeopleResult.Saved, repo.save(a, null, draft, 1) { true })
        assertEquals(PeopleResult.Duplicate, repo.save(a, null, draft.copy(employeeId = "id-01", workEmail = ""), 2) { true })
        assertEquals(PeopleResult.Duplicate, repo.save(a, null, draft.copy(employeeId = "", workEmail = " test@EXAMPLE.com "), 2) { true })
        val row = repo.load(a) { true }!!.single()
        assertEquals(PeopleResult.Saved, repo.setArchived(a, row, true, 3) { true })
        assertEquals(PeopleResult.Duplicate, repo.save(a, null, draft, 4) { true })
        repeat(2) { assertEquals(PeopleResult.Saved, repo.save(a, null, PersonDraft("Same name"), 5) { true }) }
        assertEquals(3, repo.load(a) { true }!!.size)
    }
    @Test fun editsAndArchiveRestoreRejectStaleRevision() = runBlocking {
        repo.save(a, null, draft, 1) { true }
        val row = repo.load(a) { true }!!.single()
        assertEquals(PeopleResult.Saved, repo.save(a, row, row.draft().copy(department = "Operations"), 2) { true })
        assertEquals(PeopleResult.Stale, repo.save(a, row, draft, 3) { true })
        assertEquals(PeopleResult.Stale, repo.setArchived(a, row, true, 3) { true })
        val edited = repo.load(a) { true }!!.single()
        assertEquals(row.id, edited.id)
        assertEquals(row.createdAt, edited.createdAt)
        assertEquals(2L, edited.revision)
        assertEquals("Operations", edited.department)
        assertEquals(PeopleResult.Saved, repo.setArchived(a, edited, true, 4) { true })
        val archived = repo.load(a) { true }!!.single()
        assertTrue(archived.archived)
        assertEquals(PeopleResult.Stale, repo.save(a, archived, draft, 5) { true })
        assertEquals(PeopleResult.Saved, repo.setArchived(a, archived, false, 6) { true })
        assertFalse(repo.load(a) { true }!!.single().archived)
    }
    @Test fun invalidAndClosedWorkspaceWritesDoNotPersist() = runBlocking {
        for (bad in listOf(PersonDraft(" "), draft.copy(workEmail = "invalid"), draft.copy(name = "a".repeat(121)),
            draft.copy(employeeId = "x\u0000y"), draft.copy(notes = "a".repeat(1001)))) {
            assertEquals(PeopleResult.Invalid, repo.save(a, null, bad, 1) { true })
        }
        assertEquals(PeopleResult.Unavailable, repo.save(a, null, draft, 1) { false })
        assertNull(repo.load(a) { false })
        assertTrue(repo.load(a) { true }!!.isEmpty())
        var check = 0
        assertEquals(PeopleResult.Unavailable, repo.save(a, null, draft, 1) { ++check == 1 })
        assertTrue(repo.load(a) { true }!!.isEmpty())
    }
    @Test fun directoryPersistsAcrossReopen() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "people_fixture_${java.util.UUID.randomUUID()}.db"
        var disk = Room.databaseBuilder(context, PeopleDatabase::class.java, name).build()
        try {
            PeopleRepository(disk).save(a, null, draft, 1) { true }
            val first = PeopleRepository(disk).load(a) { true }!!.single()
            disk.close()
            disk = Room.databaseBuilder(context, PeopleDatabase::class.java, name).build()
            assertEquals(first, PeopleRepository(disk).load(a) { true }!!.single())
            assertTrue(PeopleRepository(disk).load(b) { true }!!.isEmpty())
        } finally {
            disk.close()
            context.deleteDatabase(name)
        }
    }
}
