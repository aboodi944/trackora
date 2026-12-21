package com.example.data

import org.junit.Assert.*
import org.junit.Test

class PeopleCsvTest {
    private fun stored(id: String, name: String, employee: String, email: String) = PersonRow(
        "ws", id, name, employee, email, "", "", employee.lowercase().ifEmpty { null },
        email.lowercase().ifEmpty { null }, 1, 1
    )

    private val people = listOf(
        stored("p1", "Sara", "E-1", "sara@co.com"),
        stored("p2", "Omar", "E-2", "omar@co.com")
    )

    @Test fun columnsMatchInAnyOrderAndBlankLinesAreIgnored() {
        val text = "Work Email,Unknown,Name\r\nnew@co.com,x,Nora\r\n,,\r\n"
        val preview = PeopleCsv.preview(text, people)
        assertTrue(preview.errors.isEmpty())
        assertEquals(1, preview.creates)
        assertEquals("Nora", preview.rows.single().draft.name)
        assertEquals(2, preview.rows.single().line)
    }

    @Test fun matchesExistingPersonByEmployeeIdThenEmail() {
        val text = "Name,Employee ID,Work Email\nSara A,e-1,\nOmar B,,OMAR@co.com\n"
        val preview = PeopleCsv.preview(text, people)
        assertTrue(preview.errors.isEmpty())
        assertEquals(0, preview.creates)
        assertEquals(listOf("p1", "p2"), preview.rows.map { it.existing?.id })
    }

    @Test fun flagsMissingNameAndBadEmail() {
        val text = "Name,Work Email\n,a@b.co\nLina,not-an-email\n"
        val problems = PeopleCsv.preview(text, emptyList()).errors.map { it.problem to it.line }
        assertEquals(listOf(PeopleImportProblem.NAME_REQUIRED to 2, PeopleImportProblem.INVALID_DETAILS to 3), problems)
    }

    @Test fun secondRowWithSameEmployeeIdInFileIsRejected() {
        val text = "Name,Employee ID\nA,X-9\nB,x-9\n"
        val preview = PeopleCsv.preview(text, emptyList())
        assertEquals(1, preview.creates)
        assertEquals(listOf(PeopleImportProblem.DUPLICATE_IN_FILE), preview.errors.map { it.problem })
    }

    @Test fun twoRowsForSameExistingPersonAreRejected() {
        val text = "Name,Employee ID,Work Email\nSara,E-1,\nSara again,,sara@co.com\n"
        assertEquals(listOf(PeopleImportProblem.DUPLICATE_IN_FILE), PeopleCsv.preview(text, people).errors.map { it.problem })
    }

    @Test fun idAndEmailPointingAtDifferentPeopleIsAConflict() {
        val text = "Name,Employee ID,Work Email\nMix,E-1,omar@co.com\n"
        assertEquals(listOf(PeopleImportProblem.CONFLICT), PeopleCsv.preview(text, people).errors.map { it.problem })
    }

    @Test fun missingNameColumnRejectsWholeFile() {
        val preview = PeopleCsv.preview("Employee ID\nE-5\n", emptyList())
        assertEquals(listOf(PeopleImportError(1, PeopleImportProblem.MISSING_COLUMNS)), preview.errors)
        assertTrue(preview.rows.isEmpty())
    }

    @Test fun emptyAndOversizedFilesAreRejected() {
        assertEquals(PeopleImportProblem.FILE_EMPTY, PeopleCsv.preview("Name\n", emptyList()).errors.single().problem)
        val many = "Name\n" + (1..PeopleCsv.MAX_ROWS + 1).joinToString("") { "P$it\n" }
        assertEquals(PeopleImportProblem.TOO_MANY_ROWS, PeopleCsv.preview(many, emptyList()).errors.single().problem)
    }

    @Test fun templateImportsCleanly() {
        val preview = PeopleCsv.preview(PeopleCsv.template(), emptyList())
        assertTrue(preview.errors.isEmpty())
        assertEquals(1, preview.creates)
    }
}
