package com.example.data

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
class PeopleImportRepositoryTest {
    private lateinit var db: PeopleDatabase
    private lateinit var repo: PeopleRepository
    private val a = WorkspaceScope.Account("people-import-a")
    private val csv = "Name,Employee ID,Work Email,Department\nSara,E-1,sara@co.com,Ops\nOmar,E-2,,IT\n,E-3,,\n"

    @Before fun setup() {
        db = PeopleDatabase.inMemory(ApplicationProvider.getApplicationContext())
        repo = PeopleRepository(db)
    }
    @After fun close() { db.close() }

    @Test fun importingTheSameFileTwiceUpdatesInsteadOfDuplicating() = runBlocking {
        val first = PeopleCsv.preview(csv, repo.load(a) { true }!!)
        assertEquals(PeopleImportOutcome(2, 0, 0), repo.importPeople(a, first.rows, 10, { true }))

        val second = PeopleCsv.preview(csv, repo.load(a) { true }!!)
        assertEquals(0, second.creates)
        assertEquals(PeopleImportOutcome(0, 2, 0), repo.importPeople(a, second.rows, 20, { true }))

        val people = repo.load(a) { true }!!
        assertEquals(2, people.size)
        val sara = people.single { it.employeeId == "E-1" }
        assertEquals(10L, sara.createdAt)
        assertEquals(20L, sara.updatedAt)
    }

    @Test fun updatePreservesArchivedStateAndBumpsRevision() = runBlocking {
        repo.importPeople(a, PeopleCsv.preview(csv, emptyList()).rows, 10, { true })
        val before = repo.load(a) { true }!!.single { it.employeeId == "E-1" }
        repo.setArchived(a, before, true, 11) { true }
        val archivedRow = repo.load(a) { true }!!.single { it.employeeId == "E-1" }

        val update = PeopleCsv.preview("Name,Employee ID\nSara Q,E-1\n", repo.load(a) { true }!!)
        assertEquals(PeopleImportOutcome(0, 1, 0), repo.importPeople(a, update.rows, 30, { true }))

        val after = repo.load(a) { true }!!.single { it.employeeId == "E-1" }
        assertEquals("Sara Q", after.name)
        assertTrue(after.archived)
        assertEquals(archivedRow.revision + 1, after.revision)
    }

    @Test fun rowThatClashesWithStoredDataIsSkipped() = runBlocking {
        repo.importPeople(a, PeopleCsv.preview("Name,Employee ID\nSara,E-1\n", emptyList()).rows, 10, { true })
        val stale = listOf(PeopleImportRow(2, PersonDraft("New", "E-1", "", "", ""), null))
        assertEquals(PeopleImportOutcome(0, 0, 1), repo.importPeople(a, stale, 20, { true }))
        assertEquals(1, repo.load(a) { true }!!.size)
    }

    @Test fun importDoesNothingForAnotherWorkspace() = runBlocking {
        val b = WorkspaceScope.Account("people-import-b")
        repo.importPeople(a, PeopleCsv.preview(csv, emptyList()).rows, 10, { true })
        assertTrue(repo.load(b) { true }!!.isEmpty())
    }
}
