package com.example.data

import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LegacyFirestoreSourceTest {
    private val uid = "user_55"
    private val token = OutboxSession(uid)
    private var current: OutboxSession? = token
    private var auth: String? = uid
    private var project = com.example.BuildConfig.LEGACY_PROJECT
    private val ok = LegacyAssetBatch(uid, false, false, true, emptyList())
    private val requests = mutableListOf<LegacyReadRequest>()
    private fun source(fetch: suspend () -> LegacyAssetBatch = { ok }) =
        LegacyFirestoreSource({ project }, { auth }, { current }) { request ->
            requests.add(request)
            fetch()
        }

    @Test fun offlineWorkspaceRequiresVerifiedGoogleIdentity() {
        assertEquals(uid, eligibleAccountUid(uid, true, false, true))
        assertNull(eligibleAccountUid(uid, false, false, true))
        assertNull(eligibleAccountUid(uid, true, true, true))
        assertNull(eligibleAccountUid(uid, true, false, false))
    }

    @Test fun invalidAccountIdsCannotOpenOfflineWorkspace() {
        for (bad in listOf(null, "", " ", "local", "user/other", "a".repeat(129))) {
            assertNull(eligibleAccountUid(bad, true, false, true))
        }
        val longest = "a".repeat(128)
        assertEquals(longest, eligibleAccountUid(longest, true, false, true))
    }

    @Test fun readMatchesBuild43AndNeverUsesCacheFallback() = runBlocking {
        assertSame(ok, source().fetchBatch(token))
        assertEquals(LegacyReadRequest(com.example.BuildConfig.LEGACY_PROJECT,
            com.example.BuildConfig.LEGACY_DATABASE,
            "users/user_55/assets", "ownerUid", "user_55", Source.SERVER), requests.single())
    }

    @Test fun wrongProjectBlocksRead() = runBlocking {
        project = "another-app"
        assertNull(source().fetchBatch(token))
        assertTrue(requests.isEmpty())
    }

    @Test fun uidAndSessionMustBothMatchBeforeAccess() = runBlocking {
        auth = null
        assertNull(source().fetchBatch(token))
        auth = "other"
        assertNull(source().fetchBatch(token))
        auth = uid
        current = OutboxSession(uid)
        assertNull(source().fetchBatch(token))
        assertTrue(requests.isEmpty())
    }

    @Test fun invalidPathsCannotReachFetch() = runBlocking {
        for (id in listOf("", "local", " ", "a/b", "../user", "a".repeat(129))) {
            val bad = OutboxSession(id)
            current = bad
            auth = id
            assertNull(source().fetchBatch(bad))
        }
        assertTrue(requests.isEmpty())
    }

    @Test fun sameUserReloginDropsOldResult() = runBlocking {
        assertNull(source { current = OutboxSession(uid); ok }.fetchBatch(token))
        assertEquals(1, requests.size)
    }

    @Test fun firebaseUserChangedDuringRead() = runBlocking {
        assertNull(source { auth = "other"; ok }.fetchBatch(token))
        assertEquals(1, requests.size)
    }

    @Test fun unverifiedMetadataIsNeverUpgradedToServerConfirmation() = runBlocking {
        for (batch in listOf(ok.copy(fromCache = true), ok.copy(hasPendingWrites = true),
            ok.copy(complete = false), ok.copy(ownerUid = "other"))) {
            assertSame(batch, source { batch }.fetchBatch(token))
        }
    }

    @Test fun cancellationIsPropagated() = runBlocking {
        try {
            source { throw CancellationException() }.fetchBatch(token)
            fail("Cancellation lost")
        } catch (_: CancellationException) {
            assertEquals(1, requests.size)
        }
    }

    @Test fun confirmedTagsRejectsNormalizedCollisions() {
        val batch = LegacyAssetBatch(uid, false, false, true, listOf(
            LegacyDocument("doc1", mapOf("id" to "doc1", "ownerUid" to uid, "tag" to "Asset1", "deleted" to false)),
            LegacyDocument("doc2", mapOf("id" to "doc2", "ownerUid" to uid, "tag" to "asset1", "deleted" to false))
        ))
        assertNull(LegacyFirestoreSource.confirmedTags(batch, uid))
    }

    @Test fun confirmedTagsRejectsInvalidMetadataAndIdentity() {
        assertNull(LegacyFirestoreSource.confirmedTags(ok.copy(fromCache = true), uid))
        assertNull(LegacyFirestoreSource.confirmedTags(ok.copy(hasPendingWrites = true), uid))
        assertNull(LegacyFirestoreSource.confirmedTags(ok.copy(complete = false), uid))
        assertNull(LegacyFirestoreSource.confirmedTags(ok.copy(ownerUid = "other"), uid))
        val badDoc = ok.copy(documents = listOf(LegacyDocument("doc1", mapOf("id" to "doc2", "ownerUid" to uid, "tag" to "Tag", "deleted" to false))))
        assertNull(LegacyFirestoreSource.confirmedTags(badDoc, uid))
    }

    @Test fun confirmedTagsRejectsRepeatedIds() {
        val batch = LegacyAssetBatch(uid, false, false, true, listOf(
            LegacyDocument("doc1", mapOf("id" to "doc1", "ownerUid" to uid, "tag" to "Tag1", "deleted" to false)),
            LegacyDocument("doc1", mapOf("id" to "doc1", "ownerUid" to uid, "tag" to "Tag2", "deleted" to false))
        ))
        assertNull(LegacyFirestoreSource.confirmedTags(batch, uid))
    }

    @Test fun confirmedTagsAcceptsValidTombstones() {
        val batch = LegacyAssetBatch(uid, false, false, true, listOf(
            LegacyDocument("doc1", mapOf("id" to "doc1", "ownerUid" to uid, "tag" to "Tag1", "deleted" to true)),
            LegacyDocument("doc2", mapOf("id" to "doc2", "ownerUid" to uid, "tag" to "Tag2", "deleted" to false))
        ))
        val map = LegacyFirestoreSource.confirmedTags(batch, uid)
        assertNotNull(map)
        assertEquals("doc2", map?.get(AssetValidator.normalizeTag("Tag2")))
        assertNull(map?.get(AssetValidator.normalizeTag("Tag1")))
    }
}
