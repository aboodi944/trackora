package com.example

import com.example.data.AssetEntity
import com.example.data.AssetValidator
import com.example.data.WorkspaceScope
import com.example.ui.WorkspaceInventoryState
import com.example.ui.screens.suggestAssetTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoAssetTagTest {
    private val scope = WorkspaceScope.Account("fixture_a")
    private val other = WorkspaceScope.Account("fixture_b")
    private fun asset(tag: String, workspace: WorkspaceScope = scope, archived: Boolean = false) =
        AssetEntity(
            id = tag, workspaceId = workspace.id, assetTag = tag,
            normalizedTag = AssetValidator.normalizeTag(tag),
            manufacturer = "Fixture", model = "Device", category = "LAPTOP",
            availability = "AVAILABLE", isArchived = archived, createdAt = 0L, updatedAt = 0L
        )
    private fun inventory(assets: List<AssetEntity>) =
        WorkspaceInventoryState(scope, generation = 1L, assets = assets)

    @Test
    fun skipsNormalizedActiveAndArchivedTagsAndWrapsWithinWorkspace() {
        val snapshot = inventory(listOf(
            asset("TAG-99999"),
            asset(" tag-10000 ", archived = true),
            asset("TAG-10001", other),
            asset("TAG-01001"),
            asset("tag-１０００１")
        ))
        assertEquals("TAG-10001", suggestAssetTag(snapshot, startOffset = 89_999))
        assertEquals("TAG-10001", suggestAssetTag(snapshot, startOffset = 0))
        assertEquals("TAG-10002", suggestAssetTag(snapshot.copy(scope = other), startOffset = 1))
    }

    @Test
    fun fullFiveDigitRangeFailsClosedWithoutAnUnboundedRetry() {
        val full = (10_000..99_999).map { asset("TAG-$it") }
        assertNull(suggestAssetTag(inventory(full), startOffset = 53_000))
    }

    @Test
    fun exactOriginalFormatDoesNotDependOnLocaleOrOtherTagPrefixes() {
        val snapshot = inventory(listOf(asset("TAG-00001"), asset("ASSET-10000"), asset("TAG-+10000")))
        assertEquals("TAG-10000", suggestAssetTag(snapshot, startOffset = 0))
        assertEquals("TAG-99999", suggestAssetTag(snapshot, startOffset = 89_999))
    }
}
