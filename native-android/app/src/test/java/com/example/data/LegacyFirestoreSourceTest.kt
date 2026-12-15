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
}
