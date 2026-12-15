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
class LegacyPartitionInspectorRobolectricTest {

    @Test
    fun `valid guest route and collections pass inspection`() {
        val storage = mutableMapOf(
            "trackora_guest_route_v1" to """{"active":1,"pending":[{"uid":"user1","generation":0}]}""",
            "trackora_local_assets_v1:1" to """[{"id":"asset-1","manufacturer":"Dell","model":"XPS"}]""",
            "trackora_local_licenses_v1:1" to """[]""",
            "trackora_sync_outbox_v2_local:1" to """[{"opKey":"asset:asset-1","entityType":"asset","action":"upsert","entityId":"asset-1","payload":{"id":"asset-1"}}]"""
        )

        val inspector = LegacyPartitionInspector(reader = { storage[it] }, verifiedUid = null)
        val result = inspector.inspect()

        assertEquals("""[{"id":"asset-1","manufacturer":"Dell","model":"XPS"}]""", result.assetsJson)
        assertEquals("[]", result.licensesJson)
        assertFalse(result.ownerRecovery)
        assertFalse(result.legacyReviewNeeded)
    }

    @Test
    fun `valid account collections pass inspection with exact ownerUid and payload`() {
        val storage = mutableMapOf(
            "trackora_acct_assets_v1_userA" to """[{"id":"asset-1","ownerUid":"userA"}]""",
            "trackora_sync_outbox_v2_userA" to """[{"opKey":"asset:asset-1","entityType":"asset","action":"upsert","entityId":"asset-1","payload":{"id":"asset-1","ownerUid":"userA"}}]"""
        )

        val inspector = LegacyPartitionInspector(reader = { storage[it] }, verifiedUid = "userA")
        val result = inspector.inspect()

        assertEquals("""[{"id":"asset-1","ownerUid":"userA"}]""", result.assetsJson)
        assertTrue(result.outboxJson.contains("asset:asset-1"))
    }

    @Test(expected = IllegalStateException::class)
    fun `account collection missing ownerUid throws exception`() {
        val storage = mapOf(
            "trackora_acct_assets_v1_userA" to """[{"id":"asset-1"}]"""
        )
        val inspector = LegacyPartitionInspector(reader = { storage[it] }, verifiedUid = "userA")
        inspector.inspect()
    }

    @Test(expected = IllegalStateException::class)
    fun `malformed route JSON throws exception fail closed`() {
        val storage = mapOf(
            "trackora_guest_route_v1" to """{"active": "invalid_int", "pending": []}"""
        )
        val inspector = LegacyPartitionInspector(reader = { storage[it] }, verifiedUid = null)
        inspector.inspect()
    }

    @Test(expected = IllegalStateException::class)
    fun `duplicate ID in collection throws exception`() {
        val storage = mapOf(
            "trackora_local_assets_v1" to """[{"id":"asset-1"},{"id":"asset-1"}]"""
        )
        val inspector = LegacyPartitionInspector(reader = { storage[it] }, verifiedUid = null)
        inspector.inspect()
    }

    @Test(expected = IllegalStateException::class)
    fun `owner UID mismatch throws exception`() {
        val storage = mapOf(
            "trackora_acct_assets_v1_userA" to """[{"id":"asset-1","ownerUid":"userB"}]"""
        )
        val inspector = LegacyPartitionInspector(reader = { storage[it] }, verifiedUid = "userA")
        inspector.inspect()
    }

    @Test(expected = IllegalStateException::class)
    fun `concurrent mutation between reads throws exception`() {
        var assetReadCount = 0
        val storage = mutableMapOf(
            "trackora_local_assets_v1" to """[{"id":"asset-1"}]"""
        )
        val inspector = LegacyPartitionInspector(
            reader = { key ->
                if (key == "trackora_local_assets_v1") {
                    assetReadCount++
                    if (assetReadCount > 1) {
                        """[{"id":"asset-1"},{"id":"asset-2"}]"""
                    } else {
                        storage[key]
                    }
                } else {
                    storage[key]
                }
            },
            verifiedUid = null
        )
        inspector.inspect()
    }

    @Test
    fun `unclaimed legacy keys set legacy review flag when adopted key is absent`() {
        val storage = mapOf(
            "assetpulse_fleet_v1" to """[{"id":"legacy-1"}]"""
        )
        val inspector = LegacyPartitionInspector(reader = { storage[it] }, verifiedUid = null)
        val result = inspector.inspect()

        assertTrue(result.legacyReviewNeeded)
        assertFalse(result.ownerRecovery)
    }

    @Test(expected = IllegalStateException::class)
    fun `outbox entityId and payload id mismatch throws exception`() {
        val storage = mapOf(
            "trackora_sync_outbox_v2_local" to """[{"opKey":"asset:asset-1","entityType":"asset","action":"upsert","entityId":"asset-1","payload":{"id":"asset-2"}}]"""
        )
        val inspector = LegacyPartitionInspector(reader = { storage[it] }, verifiedUid = null)
        inspector.inspect()
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsGuestQueueKeyForAnotherRecord() {
        val raw = """[{"opKey":"asset:002","entityType":"asset","action":"upsert","entityId":"001","payload":{"id":"001"}}]"""
        LegacyPartitionInspector({ if (it == "trackora_sync_outbox_v2_local") raw else null }, null).inspect()
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsAccountLicenseDeleteWithAssetKey() {
        val raw = """[{"opKey":"asset:001","entityType":"license","action":"delete","entityId":"001","payload":{"id":"001","ownerUid":"a"}}]"""
        LegacyPartitionInspector({ if (it == "trackora_sync_outbox_v2_a") raw else null }, "a").inspect()
    }
}
