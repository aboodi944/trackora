package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction

enum class OrganizationRole(val storageKey: String) {
    OWNER("OWNER"),
    ADMIN("ADMIN"),
    ASSET_MANAGER("ASSET_MANAGER"),
    CUSTODY_MANAGER("CUSTODY_MANAGER"),
    AUDITOR("AUDITOR"),
    VIEWER("VIEWER");

    companion object {
        fun fromStorageKey(value: String): OrganizationRole? =
            entries.firstOrNull { it.storageKey == value }
    }
}

enum class OrganizationPermission {
    ASSET_READ,
    ASSET_WRITE,
    PEOPLE_READ,
    PEOPLE_WRITE,
    CUSTODY_WRITE,
    AUDIT_WRITE,
    LOCATION_WRITE,
    REPORT_EXPORT,
    MEMBER_MANAGE,
    OWNER_MANAGE,
    ORGANIZATION_SETTINGS
}

/** Explicit deny-by-default matrix. Adding a permission requires a source change and tests. */
object OrganizationAccessPolicy {
    private val read = setOf(OrganizationPermission.ASSET_READ, OrganizationPermission.PEOPLE_READ)
    private val operational = read + setOf(
        OrganizationPermission.ASSET_WRITE,
        OrganizationPermission.PEOPLE_WRITE,
        OrganizationPermission.CUSTODY_WRITE,
        OrganizationPermission.LOCATION_WRITE,
        OrganizationPermission.REPORT_EXPORT
    )
    private val all = OrganizationPermission.entries.toSet()

    fun permissions(role: OrganizationRole): Set<OrganizationPermission> = when (role) {
        OrganizationRole.OWNER -> all
        OrganizationRole.ADMIN -> all - OrganizationPermission.OWNER_MANAGE
        OrganizationRole.ASSET_MANAGER -> operational
        OrganizationRole.CUSTODY_MANAGER -> read + setOf(
            OrganizationPermission.PEOPLE_WRITE,
            OrganizationPermission.CUSTODY_WRITE,
            OrganizationPermission.REPORT_EXPORT
        )
        OrganizationRole.AUDITOR -> read + setOf(
            OrganizationPermission.AUDIT_WRITE,
            OrganizationPermission.REPORT_EXPORT
        )
        OrganizationRole.VIEWER -> read
    }

    fun permits(role: OrganizationRole, permission: OrganizationPermission): Boolean =
        permission in permissions(role)
}

enum class OrganizationMemberStatus(val storageKey: String) {
    ACTIVE("ACTIVE"), SUSPENDED("SUSPENDED")
}

/** A member row accepted only as part of one complete, verified remote snapshot. */
data class VerifiedOrganizationMember(
    val uid: String,
    val role: OrganizationRole,
    val status: OrganizationMemberStatus,
    val revision: Long
)

/**
 * Transport boundary for a complete server-authorized membership snapshot. The local app cannot
 * create invitations, promote itself, or edit this cache. A future cloud adapter must construct
 * this only after authenticated server/rules verification.
 */
data class VerifiedOrganizationSnapshot(
    val organizationId: String,
    val revision: Long,
    val issuedAt: Long,
    val validUntil: Long,
    val members: List<VerifiedOrganizationMember>
)

@Entity(
    tableName = "organization_memberships",
    primaryKeys = ["organizationId", "uid"],
    indices = [Index(value = ["organizationId", "roleKey"])]
)
data class OrganizationMembershipRow(
    val organizationId: String,
    val uid: String,
    val roleKey: String,
    val statusKey: String,
    val memberRevision: Long,
    val snapshotRevision: Long,
    val issuedAt: Long,
    val validUntil: Long
)

@Dao
interface OrganizationAccessDao {
    @Query("SELECT * FROM organization_memberships WHERE organizationId = :organization ORDER BY uid")
    suspend fun list(organization: String): List<OrganizationMembershipRow>

    @Query("SELECT * FROM organization_memberships WHERE organizationId = :organization AND uid = :uid LIMIT 1")
    suspend fun get(organization: String, uid: String): OrganizationMembershipRow?

    @Query("SELECT MAX(snapshotRevision) FROM organization_memberships WHERE organizationId = :organization")
    suspend fun latestRevision(organization: String): Long?

    @Query("DELETE FROM organization_memberships WHERE organizationId = :organization")
    suspend fun deleteOrganization(organization: String)

    @Insert
    suspend fun insertAll(rows: List<OrganizationMembershipRow>)
}

@Database(entities = [OrganizationMembershipRow::class], version = 1, exportSchema = false)
abstract class OrganizationAccessDatabase : RoomDatabase() {
    abstract fun dao(): OrganizationAccessDao

    companion object {
        const val DATABASE_NAME = "trackora_2_organization_access.db"
        @Volatile private var instance: OrganizationAccessDatabase? = null

        fun get(context: Context): OrganizationAccessDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                OrganizationAccessDatabase::class.java,
                DATABASE_NAME
            ).build().also { instance = it }
        }

        fun inMemory(context: Context): OrganizationAccessDatabase = Room.inMemoryDatabaseBuilder(
            context.applicationContext,
            OrganizationAccessDatabase::class.java
        ).build()
    }
}

sealed interface OrganizationAccessUpdate {
    data object Saved : OrganizationAccessUpdate
    data object Invalid : OrganizationAccessUpdate
    data object Stale : OrganizationAccessUpdate
    data object SessionChanged : OrganizationAccessUpdate
}

enum class OrganizationAccessDenial {
    INVALID_SCOPE, SESSION_CHANGED, NOT_A_MEMBER, SUSPENDED, EXPIRED, PERMISSION_DENIED
}

sealed interface OrganizationAccessDecision {
    data class Granted(val role: OrganizationRole) : OrganizationAccessDecision
    data class Denied(val reason: OrganizationAccessDenial) : OrganizationAccessDecision
}

/** Local cache and evaluator for verified snapshots; it is not an invitation or role editor. */
class OrganizationAccessRepository(private val database: OrganizationAccessDatabase) {
    private val dao = database.dao()

    suspend fun applyVerifiedSnapshot(
        organizationId: String,
        authenticatedUid: String,
        snapshot: VerifiedOrganizationSnapshot,
        now: Long,
        isCurrent: () -> Boolean
    ): OrganizationAccessUpdate = try {
        database.withTransaction {
            if (!isCurrent()) return@withTransaction OrganizationAccessUpdate.SessionChanged
            if (!validSnapshot(organizationId, authenticatedUid, snapshot, now)) {
                return@withTransaction OrganizationAccessUpdate.Invalid
            }
            val latest = dao.latestRevision(organizationId)
            if (latest != null && snapshot.revision <= latest) return@withTransaction OrganizationAccessUpdate.Stale
            if (!isCurrent()) return@withTransaction OrganizationAccessUpdate.SessionChanged
            val rows = snapshot.members.map {
                OrganizationMembershipRow(
                    organizationId = organizationId,
                    uid = it.uid,
                    roleKey = it.role.storageKey,
                    statusKey = it.status.storageKey,
                    memberRevision = it.revision,
                    snapshotRevision = snapshot.revision,
                    issuedAt = snapshot.issuedAt,
                    validUntil = snapshot.validUntil
                )
            }
            dao.deleteOrganization(organizationId)
            dao.insertAll(rows)
            if (!isCurrent()) throw SessionChangedRollback()
            OrganizationAccessUpdate.Saved
        }
    } catch (_: SessionChangedRollback) {
        OrganizationAccessUpdate.SessionChanged
    }

    suspend fun authorize(
        organizationId: String,
        authenticatedUid: String,
        permission: OrganizationPermission,
        now: Long,
        isCurrent: () -> Boolean
    ): OrganizationAccessDecision = database.withTransaction {
        if (!validId(organizationId)) return@withTransaction OrganizationAccessDecision.Denied(OrganizationAccessDenial.INVALID_SCOPE)
        if (!isCurrent()) return@withTransaction OrganizationAccessDecision.Denied(OrganizationAccessDenial.SESSION_CHANGED)
        val row = dao.get(organizationId, authenticatedUid)
            ?: return@withTransaction OrganizationAccessDecision.Denied(OrganizationAccessDenial.NOT_A_MEMBER)
        if (!isCurrent()) return@withTransaction OrganizationAccessDecision.Denied(OrganizationAccessDenial.SESSION_CHANGED)
        if (row.statusKey != OrganizationMemberStatus.ACTIVE.storageKey) {
            return@withTransaction OrganizationAccessDecision.Denied(OrganizationAccessDenial.SUSPENDED)
        }
        if (now !in row.issuedAt until row.validUntil) {
            return@withTransaction OrganizationAccessDecision.Denied(OrganizationAccessDenial.EXPIRED)
        }
        val role = OrganizationRole.fromStorageKey(row.roleKey)
            ?: return@withTransaction OrganizationAccessDecision.Denied(OrganizationAccessDenial.NOT_A_MEMBER)
        if (!OrganizationAccessPolicy.permits(role, permission)) {
            OrganizationAccessDecision.Denied(OrganizationAccessDenial.PERMISSION_DENIED)
        } else OrganizationAccessDecision.Granted(role)
    }

    suspend fun cachedMembers(organizationId: String, isCurrent: () -> Boolean): List<OrganizationMembershipRow>? =
        database.withTransaction {
            if (!validId(organizationId) || !isCurrent()) return@withTransaction null
            dao.list(organizationId).takeIf { isCurrent() }
        }

    private fun validSnapshot(
        organizationId: String,
        authenticatedUid: String,
        snapshot: VerifiedOrganizationSnapshot,
        now: Long
    ): Boolean {
        if (!validId(organizationId) || !validUid(authenticatedUid) || snapshot.organizationId != organizationId) return false
        if (snapshot.revision <= 0 || snapshot.issuedAt < 0 || snapshot.issuedAt > now + CLOCK_SKEW_MS) return false
        if (snapshot.validUntil <= now || snapshot.validUntil <= snapshot.issuedAt ||
            snapshot.validUntil - snapshot.issuedAt > MAX_VALIDITY_MS) return false
        if (snapshot.members.isEmpty() || snapshot.members.size > MAX_MEMBERS) return false
        if (snapshot.members.map { it.uid }.toSet().size != snapshot.members.size) return false
        if (snapshot.members.any { !validUid(it.uid) || it.revision <= 0 }) return false
        if (snapshot.members.none { it.uid == authenticatedUid && it.status == OrganizationMemberStatus.ACTIVE }) return false
        return snapshot.members.any { it.role == OrganizationRole.OWNER && it.status == OrganizationMemberStatus.ACTIVE }
    }

    private fun validId(value: String) = ORGANIZATION_ID.matches(value)
    private fun validUid(value: String) = ACCOUNT_ID.matches(value)

    private class SessionChangedRollback : RuntimeException()

    companion object {
        const val MAX_MEMBERS = 500
        const val MAX_VALIDITY_MS = 24L * 60 * 60 * 1000
        const val CLOCK_SKEW_MS = 5L * 60 * 1000
        private val ORGANIZATION_ID = Regex("[A-Za-z0-9_-]{8,128}")
        private val ACCOUNT_ID = Regex("[A-Za-z0-9_-]{1,128}")
    }
}
