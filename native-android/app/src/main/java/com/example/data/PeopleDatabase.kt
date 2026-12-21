package com.example.data

import android.content.Context
import androidx.room.*
import java.util.Locale
import java.util.UUID

data class PersonDraft(
    val name: String = "", val employeeId: String = "", val workEmail: String = "",
    val department: String = "", val notes: String = ""
) {
    fun cleaned() = PersonDraft(name.trim(), employeeId.trim(), workEmail.trim(), department.trim(), notes.trim())
    fun isValid(): Boolean {
        val d = cleaned()
        fun valid(value: String, max: Int, multiline: Boolean = false) =
            value.length <= max && value.none { it.isISOControl() && !(multiline && it == '\n') }
        return d.name.isNotBlank() && valid(d.name, 120) && valid(d.employeeId, 80) &&
            valid(d.workEmail, 254) && valid(d.department, 120) && valid(d.notes, 1000, true) &&
            (d.workEmail.isEmpty() || d.workEmail.matches(Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")))
    }
}

private fun normalized(value: String) = value.trim().lowercase(Locale.ROOT).ifEmpty { null }

@Entity(
    tableName = "people", primaryKeys = ["workspaceId", "id"],
    indices = [Index(value = ["workspaceId", "normalizedEmployeeId"], unique = true),
        Index(value = ["workspaceId", "normalizedEmail"], unique = true)]
)
data class PersonRow(
    val workspaceId: String, val id: String, val name: String, val employeeId: String, val workEmail: String,
    val department: String, val notes: String, val normalizedEmployeeId: String?, val normalizedEmail: String?,
    val createdAt: Long, val updatedAt: Long, val revision: Long = 1, val archived: Boolean = false
) {
    fun draft() = PersonDraft(name, employeeId, workEmail, department, notes)
    fun matches(query: String): Boolean = listOf(name, employeeId, workEmail, department)
        .any { it.contains(query.trim(), ignoreCase = true) }
}

@Dao
interface PeopleDao {
    @Query("SELECT * FROM people WHERE workspaceId = :workspace ORDER BY name COLLATE NOCASE, id")
    suspend fun list(workspace: String): List<PersonRow>
    @Query("SELECT * FROM people WHERE workspaceId = :workspace AND id = :id LIMIT 1")
    suspend fun get(workspace: String, id: String): PersonRow?
    @Query("""SELECT COUNT(*) FROM people WHERE workspaceId = :workspace AND id != :id
        AND ((:employee IS NOT NULL AND normalizedEmployeeId = :employee) OR
        (:email IS NOT NULL AND normalizedEmail = :email))""")
    suspend fun duplicates(workspace: String, id: String, employee: String?, email: String?): Int
    @Insert suspend fun insert(row: PersonRow)
    @Update suspend fun update(row: PersonRow): Int
}

@Database(entities = [PersonRow::class], version = 1, exportSchema = false)
abstract class PeopleDatabase : RoomDatabase() {
    abstract fun dao(): PeopleDao
    companion object {
        @Volatile private var instance: PeopleDatabase? = null
        fun get(context: Context): PeopleDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, PeopleDatabase::class.java,
                "trackora_2_people.db").build().also { instance = it }
        }
        fun inMemory(context: Context): PeopleDatabase = Room.inMemoryDatabaseBuilder(
            context.applicationContext, PeopleDatabase::class.java).build()
    }
}

sealed interface PeopleResult {
    data object Saved : PeopleResult
    data object Invalid : PeopleResult
    data object Duplicate : PeopleResult
    data object Stale : PeopleResult
    data object Unavailable : PeopleResult
    data object InCustody : PeopleResult
}

/** Local-only directory; no asset mutation or implicit identity merging. */
class PeopleRepository(
    private val db: PeopleDatabase,
    private val activeCustody: suspend (WorkspaceScope, String) -> Int = { _, _ -> 0 }
) {
    private val dao = db.dao()
    suspend fun load(scope: WorkspaceScope, isCurrent: () -> Boolean): List<PersonRow>? = db.withTransaction {
        if (!isCurrent()) return@withTransaction null
        dao.list(scope.id).takeIf { isCurrent() }
    }

    suspend fun get(scope: WorkspaceScope, id: String, isCurrent: () -> Boolean): PersonRow? = db.withTransaction {
        if (!isCurrent()) return@withTransaction null
        dao.get(scope.id, id)?.takeIf { isCurrent() }
    }

    suspend fun save(
        scope: WorkspaceScope, expected: PersonRow?, input: PersonDraft, now: Long, isCurrent: () -> Boolean
    ): PeopleResult = CustodyWriteLock.lock { db.withTransaction {
        if (!isCurrent() || (expected != null && expected.workspaceId != scope.id)) return@withTransaction PeopleResult.Unavailable
        val d = input.cleaned()
        if (!d.isValid()) return@withTransaction PeopleResult.Invalid
        val old = if (expected == null) null else dao.get(scope.id, expected.id)
        if (expected != null && (old == null || old.revision != expected.revision || old.archived)) return@withTransaction PeopleResult.Stale
        val id = old?.id ?: UUID.randomUUID().toString()
        val employee = normalized(d.employeeId)
        val email = normalized(d.workEmail)
        if (dao.duplicates(scope.id, id, employee, email) > 0) return@withTransaction PeopleResult.Duplicate
        if (!isCurrent()) return@withTransaction PeopleResult.Unavailable
        val row = PersonRow(scope.id, id, d.name, d.employeeId, d.workEmail, d.department, d.notes,
            employee, email, old?.createdAt ?: now, now, (old?.revision ?: 0) + 1, false)
        if (old == null) dao.insert(row) else check(dao.update(row) == 1)
        PeopleResult.Saved
    } }

    /** Applies a previewed import in one transaction. Rows that clash with data stored since the preview are skipped. */
    suspend fun importPeople(
        scope: WorkspaceScope, rows: List<PeopleImportRow>, now: Long, isCurrent: () -> Boolean
    ): PeopleImportOutcome? = CustodyWriteLock.lock { db.withTransaction {
        if (!isCurrent()) return@withTransaction null
        var created = 0
        var updated = 0
        var skipped = 0
        for (row in rows) {
            val d = row.draft.cleaned()
            val old = row.existing?.let { dao.get(scope.id, it.id) }
            if (!d.isValid() || (row.existing != null && old == null)) { skipped++; continue }
            val employee = normalized(d.employeeId)
            val email = normalized(d.workEmail)
            val id = old?.id ?: UUID.randomUUID().toString()
            if (dao.duplicates(scope.id, id, employee, email) > 0) { skipped++; continue }
            if (old == null) {
                dao.insert(PersonRow(scope.id, id, d.name, d.employeeId, d.workEmail, d.department, d.notes,
                    employee, email, now, now))
                created++
            } else {
                check(dao.update(old.copy(name = d.name, employeeId = d.employeeId, workEmail = d.workEmail,
                    department = d.department, notes = d.notes, normalizedEmployeeId = employee,
                    normalizedEmail = email, updatedAt = now, revision = old.revision + 1)) == 1)
                updated++
            }
        }
        PeopleImportOutcome(created, updated, skipped)
    } }

    suspend fun setArchived(
        scope: WorkspaceScope, expected: PersonRow, archived: Boolean, now: Long, isCurrent: () -> Boolean
    ): PeopleResult = CustodyWriteLock.lock { db.withTransaction {
        if (!isCurrent() || expected.workspaceId != scope.id) return@withTransaction PeopleResult.Unavailable
        val old = dao.get(scope.id, expected.id)
        if (old == null || old.revision != expected.revision || old.archived == archived) return@withTransaction PeopleResult.Stale
        if (archived && activeCustody(scope, old.id) > 0) return@withTransaction PeopleResult.InCustody
        if (!isCurrent()) return@withTransaction PeopleResult.Unavailable
        check(dao.update(old.copy(archived = archived, updatedAt = now, revision = old.revision + 1)) == 1)
        PeopleResult.Saved
    } }
}
