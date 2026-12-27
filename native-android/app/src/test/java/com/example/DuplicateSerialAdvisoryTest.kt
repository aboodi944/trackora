package com.example

import com.example.data.AssetEntity
import com.example.data.AssetValidator
import com.example.data.WorkspaceScope
import com.example.ui.WorkspaceInventoryState
import com.example.ui.screens.duplicateSerialAssetTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DuplicateSerialAdvisoryTest {
    private val own = WorkspaceScope.Account("serial_fixture_a")
    private val other = WorkspaceScope.Account("serial_fixture_b")
    private fun asset(
        id: String,
        tag: String,
        serial: String,
        scope: WorkspaceScope = own,
        archived: Boolean = false
    ) = AssetEntity(
        id = id, workspaceId = scope.id, assetTag = tag,
        normalizedTag = AssetValidator.normalizeTag(tag),
        manufacturer = "Fixture", model = "Device", serialNumber = serial,
        category = "LAPTOP", availability = "AVAILABLE", isArchived = archived,
        createdAt = 0L, updatedAt = 0L
    )
    private fun snapshot(vararg assets: AssetEntity) =
        WorkspaceInventoryState(own, generation = 7L, assets = assets.toList())

    @Test
    fun caseAndOuterWhitespaceCompareWithoutLosingLeadingZeros() {
        val state = snapshot(asset("one", "TAG-0001", " AB-0012 "))
        assertEquals("TAG-0001", duplicateSerialAssetTag(state, own, 7L, null, "ab-0012"))
        assertNull(duplicateSerialAssetTag(state, own, 7L, null, "AB-12"))
        assertNull(duplicateSerialAssetTag(state, own, 7L, null, "   "))
        assertEquals(" AB-0012 ", state.assets.single().serialNumber)
    }

    @Test
    fun excludesArchivedForeignAndCurrentEditButNotOtherActiveAsset() {
        val self = asset("self", "TAG-0010", "000192")
        val state = snapshot(
            self,
            asset("archive", "TAG-0001", "000192", archived = true),
            asset("foreign", "TAG-0002", "000192", scope = other)
        )
        assertNull(duplicateSerialAssetTag(state, own, 7L, "self", "000192"))
        val another = asset("another", "TAG-0020", "000192")
        assertEquals("TAG-0020", duplicateSerialAssetTag(
            state.copy(assets = state.assets + another), own, 7L, "self", "000192"
        ))
    }

    @Test
    fun mismatchedScopeAndGenerationFailClosedEvenWithMatchingRows() {
        val state = snapshot(asset("one", "TAG-0001", "000192"))
        assertNull(duplicateSerialAssetTag(state, own, 6L, null, "000192"))
        assertNull(duplicateSerialAssetTag(state, other, 7L, null, "000192"))
        assertNull(duplicateSerialAssetTag(state.copy(scope = other), own, 7L, null, "000192"))
    }

    @Test
    fun deterministicTagIgnoresInventoryOrderAndUnrelatedViewFilters() {
        val first = asset("one", "TAG-0002", "000192")
        val second = asset("two", "tag-0001", "000192")
        val state = snapshot(first, second).copy(searchQuery = "unrelated", showArchived = true)
        assertEquals("tag-0001", duplicateSerialAssetTag(state, own, 7L, null, "000192"))
        assertEquals("tag-0001", duplicateSerialAssetTag(
            state.copy(assets = state.assets.reversed()), own, 7L, null, "000192"
        ))
    }
}
