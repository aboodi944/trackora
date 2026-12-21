package com.example.data

import java.util.Locale

enum class PeopleImportProblem {
    FILE_EMPTY, TOO_MANY_ROWS, MISSING_COLUMNS, UNREADABLE,
    NAME_REQUIRED, INVALID_DETAILS, DUPLICATE_IN_FILE, CONFLICT
}

/** [line] is 1-based in the file; 0 means the whole file was rejected. */
data class PeopleImportError(val line: Int, val problem: PeopleImportProblem)

/** [existing] is the stored person this row updates, or null when the row adds someone new. */
data class PeopleImportRow(val line: Int, val draft: PersonDraft, val existing: PersonRow?)

data class PeopleImportPreview(val rows: List<PeopleImportRow>, val errors: List<PeopleImportError>) {
    val creates: Int get() = rows.count { it.existing == null }
    val updates: Int get() = rows.count { it.existing != null }
}

data class PeopleImportOutcome(val created: Int, val updated: Int, val skipped: Int)

/**
 * Staff list import. Columns are matched by name, in any order; unknown columns are ignored.
 * A row updates an existing person when its employee ID or work email already exists,
 * otherwise it adds a new person. Blank lines are ignored.
 */
object PeopleCsv {
    const val MAX_ROWS = 2_000

    val HEADERS = listOf("Name", "Employee ID", "Work Email", "Department", "Notes")

    fun template(): String = CsvCodec.write(templateRows())

    internal fun templateRows(): List<List<String>> = listOf(
        HEADERS,
        listOf("Sara Al-Hamad", "E-1042", "sara.alhamad@company.com", "Operations", "")
    )

    private fun key(header: String) = header.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z]"), "")
    private fun normalized(value: String) = value.trim().lowercase(Locale.ROOT).ifEmpty { null }

    fun preview(text: String, existing: List<PersonRow>): PeopleImportPreview {
        fun rejected(problem: PeopleImportProblem, line: Int = 0) =
            PeopleImportPreview(emptyList(), listOf(PeopleImportError(line, problem)))

        val data = try { CsvCodec.parse(text) } catch (_: IllegalArgumentException) {
            return rejected(PeopleImportProblem.UNREADABLE)
        }
        if (data.isEmpty()) return rejected(PeopleImportProblem.FILE_EMPTY)
        val keys = data.first().map { key(it) }
        fun index(vararg names: String) = keys.indexOfFirst { it in names }
        val name = index("name", "fullname", "employeename")
        val id = index("employeeid", "staffid", "employeenumber", "id")
        val email = index("workemail", "email", "emailaddress")
        val department = index("department", "dept")
        val notes = index("notes", "note")
        if (name < 0) return rejected(PeopleImportProblem.MISSING_COLUMNS, 1)

        val body = data.drop(1).withIndex().filter { (_, row) -> row.any { it.isNotBlank() } }
        if (body.isEmpty()) return rejected(PeopleImportProblem.FILE_EMPTY)
        if (body.size > MAX_ROWS) return rejected(PeopleImportProblem.TOO_MANY_ROWS)

        val byEmployee = existing.mapNotNull { p -> p.normalizedEmployeeId?.let { it to p } }.toMap()
        val byEmail = existing.mapNotNull { p -> p.normalizedEmail?.let { it to p } }.toMap()
        val seenEmployee = mutableSetOf<String>()
        val seenEmail = mutableSetOf<String>()
        val touched = mutableSetOf<String>()
        val rows = mutableListOf<PeopleImportRow>()
        val errors = mutableListOf<PeopleImportError>()

        fun value(col: Int, row: List<String>) = if (col < 0) "" else row.getOrNull(col)?.trim().orEmpty()

        for ((index, row) in body) {
            val line = index + 2
            fun fail(problem: PeopleImportProblem) { errors += PeopleImportError(line, problem) }
            val draft = PersonDraft(
                value(name, row), value(id, row), value(email, row), value(department, row), value(notes, row)
            ).cleaned()
            if (draft.name.isEmpty()) { fail(PeopleImportProblem.NAME_REQUIRED); continue }
            if (!draft.isValid()) { fail(PeopleImportProblem.INVALID_DETAILS); continue }

            val employee = normalized(draft.employeeId)
            val mail = normalized(draft.workEmail)
            val byId = employee?.let { byEmployee[it] }
            val byMail = mail?.let { byEmail[it] }
            val match = byId ?: byMail
            if (byId != null && byMail != null && byId.id != byMail.id) { fail(PeopleImportProblem.CONFLICT); continue }
            if ((employee != null && employee in seenEmployee) || (mail != null && mail in seenEmail) ||
                (match != null && match.id in touched)
            ) { fail(PeopleImportProblem.DUPLICATE_IN_FILE); continue }

            employee?.let { seenEmployee += it }
            mail?.let { seenEmail += it }
            match?.let { touched += it.id }
            rows += PeopleImportRow(line, draft, match)
        }
        return PeopleImportPreview(rows, errors)
    }
}
