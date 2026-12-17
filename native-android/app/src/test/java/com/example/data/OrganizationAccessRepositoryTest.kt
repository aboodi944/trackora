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
class OrganizationAccessRepositoryTest {
    private lateinit var db: OrganizationAccessDatabase
    private lateinit var repository: OrganizationAccessRepository
    private val orgA = "clinic_A1"
    private val orgB = "clinic_B2"
    private val owner = VerifiedOrganizationMember("owner_uid", OrganizationRole.OWNER, OrganizationMemberStatus.ACTIVE, 1)
    private val viewer = VerifiedOrganizationMember("viewer_uid", OrganizationRole.VIEWER, OrganizationMemberStatus.ACTIVE, 1)

    @Before fun setup() {
        db = OrganizationAccessDatabase.inMemory(ApplicationProvider.getApplicationContext())
        repository = OrganizationAccessRepository(db)
    }

    @After fun close() { db.close() }

    private fun snapshot(
        org: String = orgA,
        revision: Long = 1,
        members: List<VerifiedOrganizationMember> = listOf(owner, viewer),
        issuedAt: Long = 1_000,
        validUntil: Long = 10_000
    ) = VerifiedOrganizationSnapshot(org, revision, issuedAt, validUntil, members)

    @Test fun roleMatrixIsExplicitAndDenyByDefault() {
        assertEquals(OrganizationPermission.entries.toSet(), OrganizationAccessPolicy.permissions(OrganizationRole.OWNER))
        assertFalse(OrganizationAccessPolicy.permits(OrganizationRole.ADMIN, OrganizationPermission.OWNER_MANAGE))
        assertTrue(OrganizationAccessPolicy.permits(OrganizationRole.ADMIN, OrganizationPermission.MEMBER_MANAGE))
        assertTrue(OrganizationAccessPolicy.permits(OrganizationRole.ASSET_MANAGER, OrganizationPermission.ASSET_WRITE))
        assertFalse(OrganizationAccessPolicy.permits(OrganizationRole.ASSET_MANAGER, OrganizationPermission.AUDIT_WRITE))
        assertTrue(OrganizationAccessPolicy.permits(OrganizationRole.CUSTODY_MANAGER, OrganizationPermission.CUSTODY_WRITE))
        assertFalse(OrganizationAccessPolicy.permits(OrganizationRole.CUSTODY_MANAGER, OrganizationPermission.ASSET_WRITE))
        assertTrue(OrganizationAccessPolicy.permits(OrganizationRole.AUDITOR, OrganizationPermission.AUDIT_WRITE))
        assertFalse(OrganizationAccessPolicy.permits(OrganizationRole.AUDITOR, OrganizationPermission.CUSTODY_WRITE))
        assertEquals(
            setOf(OrganizationPermission.ASSET_READ, OrganizationPermission.PEOPLE_READ),
            OrganizationAccessPolicy.permissions(OrganizationRole.VIEWER)
        )
    }

    @Test fun verifiedSnapshotIsScopedAndAuthorizesExactMember() = runBlocking {
        assertEquals(OrganizationAccessUpdate.Saved, repository.applyVerifiedSnapshot(orgA, owner.uid, snapshot(), 2_000) { true })
        assertEquals(
            OrganizationAccessDecision.Granted(OrganizationRole.OWNER),
            repository.authorize(orgA, owner.uid, OrganizationPermission.OWNER_MANAGE, 3_000) { true }
        )
        assertEquals(
            OrganizationAccessDecision.Denied(OrganizationAccessDenial.PERMISSION_DENIED),
            repository.authorize(orgA, viewer.uid, OrganizationPermission.ASSET_WRITE, 3_000) { true }
        )
        assertEquals(
            OrganizationAccessDecision.Granted(OrganizationRole.VIEWER),
            repository.authorize(orgA, viewer.uid, OrganizationPermission.ASSET_READ, 3_000) { true }
        )
        assertEquals(
            OrganizationAccessDecision.Denied(OrganizationAccessDenial.NOT_A_MEMBER),
            repository.authorize(orgB, owner.uid, OrganizationPermission.ASSET_READ, 3_000) { true }
        )
    }

    @Test fun invalidOrOwnerlessSnapshotsNeverReplaceCache() = runBlocking {
        repository.applyVerifiedSnapshot(orgA, owner.uid, snapshot(), 2_000) { true }
        val baseline = repository.cachedMembers(orgA) { true }
        val invalid = listOf(
            snapshot(org = orgB, revision = 2),
            snapshot(revision = 2, members = listOf(viewer)),
            snapshot(revision = 2, members = listOf(owner, owner)),
            snapshot(revision = 2, members = listOf(owner.copy(revision = 0))),
            snapshot(
                revision = 2,
                issuedAt = 2_000 + OrganizationAccessRepository.CLOCK_SKEW_MS + 1,
                validUntil = 2_000 + OrganizationAccessRepository.CLOCK_SKEW_MS + 2_000
            ),
            snapshot(revision = 2, issuedAt = 1_000, validUntil = 1_000 + OrganizationAccessRepository.MAX_VALIDITY_MS + 1)
        )
        for (candidate in invalid) {
            assertEquals(OrganizationAccessUpdate.Invalid, repository.applyVerifiedSnapshot(orgA, owner.uid, candidate, 2_000) { true })
            assertEquals(baseline, repository.cachedMembers(orgA) { true })
        }
    }

    @Test fun replacementIsMonotonicAtomicAndRevokesMissingMembers() = runBlocking {
        assertEquals(OrganizationAccessUpdate.Saved, repository.applyVerifiedSnapshot(orgA, owner.uid, snapshot(), 2_000) { true })
        assertEquals(OrganizationAccessUpdate.Stale, repository.applyVerifiedSnapshot(orgA, owner.uid, snapshot(), 2_000) { true })
        val next = snapshot(revision = 2, members = listOf(owner.copy(revision = 2)))
        assertEquals(OrganizationAccessUpdate.Saved, repository.applyVerifiedSnapshot(orgA, owner.uid, next, 2_000) { true })
        assertEquals(listOf(owner.uid), repository.cachedMembers(orgA) { true }!!.map { it.uid })
        assertEquals(
            OrganizationAccessDecision.Denied(OrganizationAccessDenial.NOT_A_MEMBER),
            repository.authorize(orgA, viewer.uid, OrganizationPermission.ASSET_READ, 3_000) { true }
        )
        assertEquals(OrganizationAccessUpdate.SessionChanged,
            repository.applyVerifiedSnapshot(orgA, owner.uid, snapshot(revision = 3), 2_000) { false })
        assertEquals(2L, repository.cachedMembers(orgA) { true }!!.single().snapshotRevision)
        var checks = 0
        assertEquals(OrganizationAccessUpdate.SessionChanged,
            repository.applyVerifiedSnapshot(orgA, owner.uid, snapshot(revision = 3), 2_000) { ++checks < 3 })
        assertEquals(2L, repository.cachedMembers(orgA) { true }!!.single().snapshotRevision)
    }

    @Test fun suspendedExpiredAndChangedSessionsFailClosed() = runBlocking {
        val suspendedViewer = viewer.copy(status = OrganizationMemberStatus.SUSPENDED)
        repository.applyVerifiedSnapshot(orgA, owner.uid, snapshot(members = listOf(owner, suspendedViewer)), 2_000) { true }
        assertEquals(
            OrganizationAccessDecision.Denied(OrganizationAccessDenial.SUSPENDED),
            repository.authorize(orgA, viewer.uid, OrganizationPermission.ASSET_READ, 3_000) { true }
        )
        assertEquals(
            OrganizationAccessDecision.Denied(OrganizationAccessDenial.EXPIRED),
            repository.authorize(orgA, owner.uid, OrganizationPermission.ASSET_READ, 10_000) { true }
        )
        assertEquals(
            OrganizationAccessDecision.Denied(OrganizationAccessDenial.SESSION_CHANGED),
            repository.authorize(orgA, owner.uid, OrganizationPermission.ASSET_READ, 3_000) { false }
        )
        assertNull(repository.cachedMembers(orgA) { false })
    }

    @Test fun separateOrganizationCachePersistsAcrossReopen() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "organization_access_fixture_${java.util.UUID.randomUUID()}.db"
        var disk = Room.databaseBuilder(context, OrganizationAccessDatabase::class.java, name).build()
        try {
            val first = OrganizationAccessRepository(disk)
            assertEquals(OrganizationAccessUpdate.Saved, first.applyVerifiedSnapshot(orgA, owner.uid, snapshot(), 2_000) { true })
            assertEquals(OrganizationAccessUpdate.Saved,
                first.applyVerifiedSnapshot(orgB, owner.uid, snapshot(org = orgB), 2_000) { true })
            disk.close()
            disk = Room.databaseBuilder(context, OrganizationAccessDatabase::class.java, name).build()
            val reopened = OrganizationAccessRepository(disk)
            assertEquals(2, listOfNotNull(reopened.cachedMembers(orgA) { true }, reopened.cachedMembers(orgB) { true }).size)
            assertTrue(reopened.cachedMembers("other_org") { true }!!.isEmpty())
            assertEquals(orgA, reopened.cachedMembers(orgA) { true }!!.first().organizationId)
            assertEquals(orgB, reopened.cachedMembers(orgB) { true }!!.first().organizationId)
        } finally {
            disk.close()
            context.deleteDatabase(name)
        }
    }
}
