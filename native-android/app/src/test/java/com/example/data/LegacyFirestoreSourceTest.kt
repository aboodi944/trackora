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

    @Test fun readUsesV2OwnerPathAndNeverUsesCacheFallback() = runBlocking {
        assertSame(ok, source().fetchBatch(token))
        assertEquals(LegacyReadRequest(com.example.BuildConfig.LEGACY_PROJECT,
            com.example.BuildConfig.LEGACY_DATABASE,
            "trackoraV2/user_55/assets", "ownerUid", "user_55", Source.SERVER), requests.single())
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

    private fun checkedTags(id: String = "doc1", changes: Map<String, Any?> = emptyMap()): Map<String, String>? {
        val fields = mapOf("id" to id, "ownerUid" to uid, "tag" to " Tag1 ", "deleted" to false,
            "version" to 1L, "updatedAt" to 10L) + changes
        return LegacyFirestoreSource.confirmedTags(ok.copy(documents = listOf(LegacyDocument(id, fields))), uid)
    }

    @Test fun tagScanRejectsMalformedTombstones() {
        val deleted = mapOf("deleted" to true)
        assertEquals(emptyMap<String, String>(), checkedTags(changes = deleted + ("deletedAt" to 10L)))
        for (bad in listOf(null, -1L, 1.25, "10", 9_007_199_254_740_992L)) {
            assertNull(checkedTags(changes = deleted + ("deletedAt" to bad)))
        }
        assertNull(checkedTags(changes = mapOf("deletedAt" to 10L)))
    }

    @Test fun tagScanRequiresSafeVersionsAndTimesForEveryRow() {
        for (deleted in listOf(false, true)) {
            val row = mapOf("deleted" to deleted)
            assertNull(checkedTags(changes = row + ("version" to 0L)))
            for (bad in listOf(null, -1L, 1.25, "10", 9_007_199_254_740_992L)) {
                assertNull(checkedTags(changes = row + ("version" to bad)))
                assertNull(checkedTags(changes = row + ("updatedAt" to bad)))
            }
        }
    }

    @Test fun tagScanMatchesRecoveryIdentityAndTrimmedTagLimits() {
        assertEquals(mapOf("tag1" to "doc1"), checkedTags())
        assertNull(checkedTags("x/y"))
        assertNull(checkedTags("x".repeat(129), mapOf("deleted" to true)))
        assertNull(checkedTags(changes = mapOf("tag" to "x".repeat(81))))
        assertNotNull(checkedTags("x".repeat(128), mapOf("tag" to " " + "x".repeat(80) + " ")))
    }

    @Test fun confirmedTagsRejectsNormalizedCollisions() {
        val batch = LegacyAssetBatch(uid, false, false, true, listOf(
            LegacyDocument("doc1", mapOf("id" to "doc1", "ownerUid" to uid, "version" to 1L, "updatedAt" to 10L, "tag" to "Asset1", "deleted" to false)),
            LegacyDocument("doc2", mapOf("id" to "doc2", "ownerUid" to uid, "version" to 1L, "updatedAt" to 10L, "tag" to "asset1", "deleted" to false))
        ))
        assertNull(LegacyFirestoreSource.confirmedTags(batch, uid))
    }

    @Test fun confirmedTagsRejectsInvalidMetadataAndIdentity() {
        assertNull(LegacyFirestoreSource.confirmedTags(ok.copy(fromCache = true), uid))
        assertNull(LegacyFirestoreSource.confirmedTags(ok.copy(hasPendingWrites = true), uid))
        assertNull(LegacyFirestoreSource.confirmedTags(ok.copy(complete = false), uid))
        assertNull(LegacyFirestoreSource.confirmedTags(ok.copy(ownerUid = "other"), uid))
        val badDoc = ok.copy(documents = listOf(LegacyDocument("doc1", mapOf("id" to "doc2", "ownerUid" to uid, "version" to 1L, "updatedAt" to 10L, "tag" to "Tag", "deleted" to false))))
        assertNull(LegacyFirestoreSource.confirmedTags(badDoc, uid))
    }

    @Test fun confirmedTagsRejectsRepeatedIds() {
        val batch = LegacyAssetBatch(uid, false, false, true, listOf(
            LegacyDocument("doc1", mapOf("id" to "doc1", "ownerUid" to uid, "version" to 1L, "updatedAt" to 10L, "tag" to "Tag1", "deleted" to false)),
            LegacyDocument("doc1", mapOf("id" to "doc1", "ownerUid" to uid, "version" to 1L, "updatedAt" to 10L, "tag" to "Tag2", "deleted" to false))
        ))
        assertNull(LegacyFirestoreSource.confirmedTags(batch, uid))
    }

    @Test fun confirmedTagsAcceptsValidTombstones() {
        val batch = LegacyAssetBatch(uid, false, false, true, listOf(
            LegacyDocument("doc1", mapOf("id" to "doc1", "ownerUid" to uid, "version" to 1L, "updatedAt" to 10L, "tag" to "Tag1", "deleted" to true)),
            LegacyDocument("doc2", mapOf("id" to "doc2", "ownerUid" to uid, "version" to 1L, "updatedAt" to 10L, "tag" to "Tag2", "deleted" to false))
        ))
        val map = LegacyFirestoreSource.confirmedTags(batch, uid)
        assertNotNull(map)
        assertEquals("doc2", map?.get(AssetValidator.normalizeTag("Tag2")))
        assertNull(map?.get(AssetValidator.normalizeTag("Tag1")))
    }

    @Test fun digestMatchesRulesForSlashCaseAndArabic() {
        assertEquals("f48adae20d0d5a48171df61c1e470d224cdc1b3b7182cafbf8540b3edc4fa4a6",
            LegacyFirestoreSource.tagDigest(" IT/0043 "))
        assertEquals("dab1dc46aedca1ad060b651bb06173b5a5ecb914756e0bc7d6c2c1e29dcb7019",
            LegacyFirestoreSource.tagDigest("جهاز-0007"))
    }

    @Test fun competingCreateCannotTakeAnOccupiedClaim() {
        val claims = mutableMapOf<String, Map<String, Any?>>()
        fun create(id: String, tag: String) = LegacyFirestoreSource.reserveTag(id, null, tag,
            { true }, claims::get, { claims[it] = mapOf("assetId" to id) }, { error("release") })
        assertTrue(create("one", "IT/0043"))
        assertFalse(create("two", "it/0043"))
        assertEquals("one", claims.values.single()["assetId"])
    }

    @Test fun renameRequiresTheExactOldOwnerAndLiveSession() {
        val old = LegacyFirestoreSource.tagDigest("old")
        val next = LegacyFirestoreSource.tagDigest("next")
        val events = mutableListOf<String>()
        fun move(holder: String?, expire: Boolean = false): Boolean {
            var live = true
            return LegacyFirestoreSource.reserveTag("one", "old", "next", { live }, { key ->
                if (key == old && holder != null) {
                    if (expire) live = false
                    mapOf("assetId" to holder)
                } else null
            }, { events.add("create:$it") }, { events.add("delete:$it") })
        }
        assertFalse(move(null))
        assertFalse(move("other"))
        assertFalse(move("one", true))
        assertTrue(events.isEmpty())
        assertTrue(move("one"))
        assertEquals(listOf("create:$next", "delete:$old"), events)
    }

    @Test fun caseOnlyUpdateLeavesTheClaimUntouched() {
        assertTrue(LegacyFirestoreSource.reserveTag("one", "ABC", "abc", { true },
            { assertEquals(LegacyFirestoreSource.tagDigest("abc"), it); mapOf("assetId" to "one") }, { error("reserve") }, { error("release") }))
    }

    private fun verifyClaim(read: (String) -> Map<String, Any?>?) =
        LegacyFirestoreSource.reserveTag("one", "IT/007", "IT/007", { current === token },
            read, { error("unexpected reserve") }, { error("unexpected release") })

    @Test fun exactRetryRequiresExistingClaim() {
        assertFalse(verifyClaim { null })
        assertTrue(verifyClaim { mapOf("assetId" to "one") })
    }

    @Test fun exactRetryRejectsReassignedAndMalformedClaims() {
        assertFalse(verifyClaim { mapOf("assetId" to "two") })
        assertFalse(verifyClaim { mapOf("assetId" to "one", "extra" to true) })
    }

    @Test fun sessionChangedDuringClaimReadCannotAcknowledge() {
        assertFalse(verifyClaim {
            current = OutboxSession(uid)
            mapOf("assetId" to "one")
        })
        assertFalse(verifyClaim { error("stale read") })
    }
}
