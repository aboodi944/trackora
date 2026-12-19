package com.example.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Hardware specification and notes (Trackora 1.x processor, RAM, storage, OS, MAC, IP, department, notes). */
@Entity(tableName = "asset_specs", primaryKeys = ["workspaceId", "assetId"])
data class AssetSpecs(
    val workspaceId: String,
    val assetId: String,
    val processor: String = "",
    val ram: String = "",
    val storage: String = "",
    val operatingSystem: String = "",
    val macAddress: String = "",
    val ipAddress: String = "",
    val department: String = "",
    val notes: String = "",
    val revision: Long = 1,
    val updatedAt: Long = 0
) {
    fun isEmpty() = listOf(processor, ram, storage, operatingSystem, macAddress, ipAddress, department, notes).all { it.isBlank() }
}

sealed interface SpecsResult {
    data class Saved(val specs: AssetSpecs) : SpecsResult
    data object TooLong : SpecsResult
    data object InvalidMac : SpecsResult
    data object InvalidIp : SpecsResult
    data object NotFound : SpecsResult
    data object Stale : SpecsResult
    data object WorkspaceChanged : SpecsResult
}

object SpecRules {
    const val FIELD_MAX = 120
    const val NOTES_MAX = 4000
    private val MAC = Regex("^[0-9A-Fa-f]{2}([:-][0-9A-Fa-f]{2}){5}$")
    private val IPV4 = Regex("^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$")
    private val IPV6 = Regex("^[0-9A-Fa-f:]{2,39}$")

    fun validate(s: AssetSpecs): SpecsResult? {
        val short = listOf(s.processor, s.ram, s.storage, s.operatingSystem, s.macAddress, s.ipAddress, s.department)
        if (short.any { it.length > FIELD_MAX || it.any(Char::isISOControl) } || s.notes.length > NOTES_MAX) return SpecsResult.TooLong
        if (s.macAddress.isNotEmpty() && !MAC.matches(s.macAddress)) return SpecsResult.InvalidMac
        if (s.ipAddress.isNotEmpty() && !IPV4.matches(s.ipAddress) && !(s.ipAddress.contains(':') && IPV6.matches(s.ipAddress)))
            return SpecsResult.InvalidIp
        return null
    }

    fun clean(s: AssetSpecs) = s.copy(
        processor = s.processor.trim(), ram = s.ram.trim(), storage = s.storage.trim(),
        operatingSystem = s.operatingSystem.trim(), macAddress = s.macAddress.trim().uppercase().replace('-', ':'),
        ipAddress = s.ipAddress.trim(), department = s.department.trim(), notes = s.notes.trim()
    )
}

@Dao
interface SpecsDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(s: AssetSpecs)
    @Query("SELECT * FROM asset_specs WHERE workspaceId = :workspace AND assetId = :asset LIMIT 1")
    suspend fun get(workspace: String, asset: String): AssetSpecs?
    @Query("""UPDATE asset_specs SET processor = :processor, ram = :ram, storage = :storage, operatingSystem = :os,
        macAddress = :mac, ipAddress = :ip, department = :department, notes = :notes, revision = revision + 1,
        updatedAt = :now WHERE workspaceId = :workspace AND assetId = :asset AND revision = :revision""")
    suspend fun update(workspace: String, asset: String, revision: Long, processor: String, ram: String, storage: String,
        os: String, mac: String, ip: String, department: String, notes: String, now: Long): Int
    @Query("SELECT * FROM asset_specs WHERE workspaceId = :workspace AND assetId = :asset LIMIT 1")
    fun observeOne(workspace: String, asset: String): Flow<AssetSpecs?>
    @Query("SELECT * FROM asset_specs WHERE workspaceId = :workspace")
    fun observe(workspace: String): Flow<List<AssetSpecs>>
}

class SpecsRepository(private val db: AppDatabase, private val clock: () -> Long = { System.currentTimeMillis() }) {
    private val dao get() = db.specsDao()
    fun forAsset(scope: WorkspaceScope, assetId: String) = dao.observeOne(scope.id, assetId)
    fun all(scope: WorkspaceScope) = dao.observe(scope.id)

    suspend fun save(scope: WorkspaceScope, assetId: String, expectedRevision: Long?, input: AssetSpecs,
        isCurrent: () -> Boolean): SpecsResult = SpecsWriteLock.lock {
        if (!isCurrent()) return@lock SpecsResult.WorkspaceChanged
        val clean = SpecRules.clean(input)
        SpecRules.validate(clean)?.let { return@lock it }
        try {
            db.withTransaction {
                if (!isCurrent()) return@withTransaction SpecsResult.WorkspaceChanged
                val row = db.assetDao().deviceRow(scope.id, assetId) ?: return@withTransaction SpecsResult.NotFound
                if (row.visible().isArchived) return@withTransaction SpecsResult.NotFound
                val existing = dao.get(scope.id, assetId)
                val now = maxOf(0L, clock(), existing?.updatedAt ?: 0L)
                val saved = if (existing == null) {
                    if (expectedRevision != null) return@withTransaction SpecsResult.Stale
                    clean.copy(workspaceId = scope.id, assetId = assetId, revision = 1, updatedAt = now).also { dao.insert(it) }
                } else {
                    if (expectedRevision != existing.revision) return@withTransaction SpecsResult.Stale
                    if (dao.update(scope.id, assetId, existing.revision, clean.processor, clean.ram, clean.storage,
                            clean.operatingSystem, clean.macAddress, clean.ipAddress, clean.department, clean.notes, now) != 1)
                        return@withTransaction SpecsResult.Stale
                    clean.copy(workspaceId = scope.id, assetId = assetId, revision = existing.revision + 1, updatedAt = now)
                }
                if (!isCurrent()) throw Abort(SpecsResult.WorkspaceChanged)
                SpecsResult.Saved(saved)
            }
        } catch (abort: Abort) { abort.result }
    }

    private class Abort(val result: SpecsResult) : RuntimeException()
}

object SpecsWriteLock {
    private val mutex = Mutex()
    suspend fun <T> lock(block: suspend () -> T): T = mutex.withLock { block() }
}
