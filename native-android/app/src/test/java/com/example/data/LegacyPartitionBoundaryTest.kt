package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LegacyPartitionBoundaryTest {

    @Test
    fun `long route active uses exact large integer suffix`() {
        val largeActive = 4294967296L
        val storage = mutableMapOf(
            "trackora_guest_route_v1" to """{"active":$largeActive,"pending":[{"uid":"user1","generation":100}]}""",
            "trackora_local_assets_v1:$largeActive" to """[{"id":"asset-large"}]"""
        )

        val inspector = LegacyPartitionInspector(reader = { storage[it] }, verifiedUid = null)
        val result = inspector.inspect()

        assertEquals("""[{"id":"asset-large"}]""", result.assetsJson)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `invalid verifiedUid in init throws exception`() {
        LegacyPartitionInspector(reader = { null }, verifiedUid = "local")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `blank verifiedUid in init throws exception`() {
        LegacyPartitionInspector(reader = { null }, verifiedUid = "   ")
    }

    @Test(expected = IllegalStateException::class)
    fun `blank route throws exception`() {
        val storage = mapOf("trackora_guest_route_v1" to "   ")
        val inspector = LegacyPartitionInspector(reader = { storage[it] }, verifiedUid = null)
        inspector.inspect()
    }

    @Test(expected = IllegalStateException::class)
    fun `trailing JSON content throws exception`() {
        val storage = mapOf("trackora_guest_route_v1" to """{"active":1,"pending":[]} extra""")
        val inspector = LegacyPartitionInspector(reader = { storage[it] }, verifiedUid = null)
        inspector.inspect()
    }

    @Test(expected = IllegalStateException::class)
    fun `generation out of bounds throws exception`() {
        val storage = mapOf("trackora_guest_route_v1" to """{"active":2,"pending":[{"uid":"user1","generation":2}]}""")
        val inspector = LegacyPartitionInspector(reader = { storage[it] }, verifiedUid = null)
        inspector.inspect()
    }

    @Test
    fun `same uid holding distinct past generations passes inspection`() {
        val storage = mapOf(
            "trackora_guest_route_v1" to """{"active":5,"pending":[{"uid":"user1","generation":1},{"uid":"user1","generation":3}]}"""
        )
        val inspector = LegacyPartitionInspector(reader = { storage[it] }, verifiedUid = null)
        val result = inspector.inspect()
        assertFalse(result.ownerRecovery)
    }

    @Test
    fun `ownerRecovery requires verifiedUid matching pending uid`() {
        val storage = mapOf(
            "trackora_guest_route_v1" to """{"active":5,"pending":[{"uid":"otherUser","generation":1}]}"""
        )
        val inspector1 = LegacyPartitionInspector(reader = { storage[it] }, verifiedUid = "userA")
        assertFalse(inspector1.inspect().ownerRecovery)

        val storageMatch = mapOf(
            "trackora_guest_route_v1" to """{"active":5,"pending":[{"uid":"userA","generation":1}]}"""
        )
        val inspector2 = LegacyPartitionInspector(reader = { storageMatch[it] }, verifiedUid = "userA")
        assertTrue(inspector2.inspect().ownerRecovery)
    }

    @Test(expected = IllegalStateException::class)
    fun `pending uid local is rejected`() {
        val storage = mapOf(
            "trackora_guest_route_v1" to """{"active":5,"pending":[{"uid":"local","generation":1}]}"""
        )
        val inspector = LegacyPartitionInspector(reader = { storage[it] }, verifiedUid = null)
        inspector.inspect()
    }

    private fun rejected(key: String, raw: String, uid: String? = null) {
        val error = runCatching {
            LegacyPartitionInspector({ if (it == key) raw else null }, uid).inspect()
        }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertTrue(error?.cause == null)
    }

    @Test fun rejectsSharedGenerationsAndExplicitZero() {
        val route = "trackora_guest_route_v1"
        rejected(route, """{"active":3,"pending":[{"uid":"a","generation":0},{"uid":"b","generation":0}]}""")
        rejected(route, """{"active":0,"pending":[]}""")
        rejected(route, """{"active":1}""")
        rejected(route, """{"active":1,"pending":{}}""")
        rejected(route, """{"active":9007199254740992,"pending":[]}""")
        rejected(route, """{"active":"2","pending":[]}""")
        rejected(route, """{"active":2.5,"pending":[]}""")
    }

    @Test fun queueRejectsMissingPayloadDuplicateKeysAndWrongOwners() {
        val queue = "trackora_sync_outbox_v2_a"
        val head = """{"entityId":"001","entityType":"license","opKey":"license:001","action":"delete" """
        rejected(queue, "[$head}]", "a")
        rejected(queue, """[$head,"payload":{"id":"001"}}]""", "a")
        rejected(queue, """[$head,"payload":{"id":"001","ownerUid":"b"}}]""", "a")
        val valid = """$head,"payload":{"id":"001","ownerUid":"a","extra":true}}"""
        rejected(queue, "[$valid,$valid]", "a")
        val raw = " [$valid] \n"
        assertEquals(raw, LegacyPartitionInspector({ if (it == queue) raw else null }, "a").inspect().outboxJson)
    }

    @Test fun queueRejectsUnsafeRetryAndBaseMetadata() {
        val key = "trackora_sync_outbox_v2_local"
        val op = """{"opKey":"asset:x","entityType":"asset","action":"upsert","entityId":"x","payload":{"id":"x","version":5}"""
        for (field in listOf("baseVersion", "queuedAt", "retryCount", "lastAttemptAt", "nextRetryAt")) {
            for (bad in listOf("null", "-1", "1.5", "\"1\"", "9007199254740992")) {
                rejected(key, """[$op,"$field":$bad}]""")
            }
        }
        val raw = """[$op,"baseVersion":1,"queuedAt":4294967296,"retryCount":0,"nextRetryAt":9007199254740991}]"""
        assertEquals(raw, LegacyPartitionInspector({ if (it == key) raw else null }, null).inspect().outboxJson)
    }

    @Test fun queueRejectsCorruptLicenseRevisionWithoutRewritingPendingData() {
        val key = "trackora_sync_outbox_v2_a"
        fun entry(v: String) = """[{"entityId":"x","entityType":"license","opKey":"license:x","action":"delete",
            "payload":{"id":"x","ownerUid":"a","version":$v,"deleted":true},"baseVersion":1,"retryCount":2}]"""
        for (bad in listOf("null", "-1", "0", "1.5", "\"1\"", "9007199254740992")) rejected(key, entry(bad), "a")
        val raw = entry("9007199254740991")
        assertEquals(raw, LegacyPartitionInspector({ if (it == key) raw else null }, "a").inspect().outboxJson)
    }

    @Test fun strictGuestRecordsAndEmptyInput() {
        val assets = "trackora_local_assets_v1"
        rejected(assets, """[{"id":1}]""")
        rejected(assets, """[{"id":"one","id":"two"}]""")
        rejected(assets, """[{"id":"one","ownerUid":"a"}]""")
        rejected(assets, " ")
        rejected("trackora_sync_outbox_v2_local", "")
        val raw = """[{"id":"001","ownerUid":null,"deleted":true,"extra":{"a":123}}]"""
        assertEquals(raw, LegacyPartitionInspector({ if (it == assets) raw else null }, null).inspect().assetsJson)
    }

    @Test fun diagnosticsDoNotExposeLegacyData() {
        val secret = "sensitiveExample"
        val result = LegacyPartitionInspector({ if (it == "trackora_local_assets_v1") """[{"id":"$secret"}]""" else null }, null).inspect()
        assertFalse(result.toString().contains(secret))
        val failure = runCatching { LegacyPartitionInspector({ error(secret) }, null).inspect() }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertFalse(failure!!.stackTraceToString().contains(secret))
    }
}
