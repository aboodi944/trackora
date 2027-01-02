package com.example

import com.example.data.AssetEntity
import com.example.data.AssetCategory
import com.example.data.AssetAvailability
import com.example.data.WorkspaceScope
import com.example.ui.screens.InventorySort
import com.example.ui.screens.compareInventoryTagNaturally
import com.example.ui.screens.inventoryTagComparator
import com.example.ui.screens.sortInventoryAssets
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class InventorySortTest {
    private fun asset(id: String, tag: String) = AssetEntity(
        id = id, workspaceId = WorkspaceScope.DEFAULT.id, assetTag = tag, normalizedTag = tag,
        manufacturer = "Fixture", model = "Device", serialNumber = "000042",
        category = AssetCategory.LAPTOP.storageKey, availability = AssetAvailability.AVAILABLE.storageKey,
        createdAt = 1, updatedAt = 1
    )

    @Test fun digitRunsCompareWithoutOverflowAndAcrossScripts() {
        fun before(a: String, b: String) = assertTrue("$a before $b", compareInventoryTagNaturally(a, b) < 0)
        before("TAG-2", "TAG-10")
        before("TAG-10", "TAG-100")
        before("X-" + "9".repeat(40), "X-1" + "0".repeat(40))
        assertEquals(0, compareInventoryTagNaturally("TAG-02", "tag-2"))
        assertEquals(0, compareInventoryTagNaturally("TAG-٠٢", "tag-۲"))
        before("TAG-۲", "TAG-١٠")
        before("1a", "01b") // equal numeric value must not override a different suffix
        before("001", "1a")
        before("A-1", "A0")
        before("A0", "A1")
        before("A1", "AA")
        assertEquals(0, compareInventoryTagNaturally("00", "٠"))
    }

    @Test fun tagOrderIsTotalForMixedAndVeryLongIdentifiers() {
        val tags = listOf("", "0", "00", "01", "1", "1a", "01b", "A-1", "a-1",
            "A-02", "A-10", "9".repeat(32), "1" + "0".repeat(32), "أصل-٢",
            "أصل-10", "é-2", "e-2", "TAG-02", "TAG-02", "TAG-٢", "TAG-۲", "TAG-\uD835\uDFD0")
        val assets = tags.mapIndexed { index, tag -> asset("id-$index", tag) }
        for (descending in listOf(false, true)) {
            val cmp = inventoryTagComparator(descending)
            fun sign(n: Int) = n.compareTo(0)
            for (x in assets) {
                assertEquals(0, cmp.compare(x, x))
                for (y in assets) {
                    assertEquals(-sign(cmp.compare(y, x)), sign(cmp.compare(x, y)))
                    for (z in assets) if (cmp.compare(x, y) <= 0 && cmp.compare(y, z) <= 0) {
                        assertTrue(cmp.compare(x, z) <= 0)
                    }
                }
            }
            val expected = assets.sortedWith(cmp).map { it.id }
            repeat(25) { seed -> assertEquals(expected, assets.shuffled(Random(seed)).sortedWith(cmp).map { it.id }) }
        }
    }

    @Test fun sortingKeepsExistingDefaultOrderExactTagsAndDeterministicTies() {
        val input = listOf(asset("ten", "TAG-10"), asset("two", "TAG-2"),
            asset("padded-z", "TAG-02"), asset("padded-a", "TAG-02"), asset("one", "TAG-001"))
        assertSame(input, sortInventoryAssets(input, InventorySort.RECENTLY_UPDATED))
        val asc = sortInventoryAssets(input, InventorySort.TAG_ASC)
        val desc = sortInventoryAssets(input, InventorySort.TAG_DESC)
        assertEquals(listOf("one", "padded-a", "padded-z", "two", "ten"), asc.map { it.id })
        assertEquals(listOf("ten", "padded-a", "padded-z", "two", "one"), desc.map { it.id })
        assertEquals(input.associateBy { it.id }, asc.associateBy { it.id })
        assertEquals(input.associateBy { it.id }, desc.associateBy { it.id })
        assertTrue(asc.all { it.serialNumber == "000042" })
    }
}
