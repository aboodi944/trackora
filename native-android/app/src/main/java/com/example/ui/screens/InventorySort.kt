package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AssetEntity

internal enum class InventorySort(val labelRes: Int) {
    RECENTLY_UPDATED(R.string.inventory_sort_recent),
    TAG_ASC(R.string.inventory_sort_tag_asc),
    TAG_DESC(R.string.inventory_sort_tag_desc)
}

// Compare integer-like decimal runs directly, including Arabic/Persian decimal digits.
// No numeric parsing, normalization, or mutation of the displayed identifier.
private data class DigitRun(val significantStart: Int, val end: Int, val significantDigits: Int)

private fun digitRun(tag: String, start: Int): DigitRun {
    var end = start
    var significantStart = start
    var significantDigits = 0
    while (end < tag.length) {
        val cp = Character.codePointAt(tag, end)
        val digit = Character.digit(cp, 10)
        if (digit < 0) break
        end += Character.charCount(cp)
        if (digit == 0 && significantDigits == 0) significantStart = end
        else significantDigits++
    }
    return DigitRun(significantStart, end, significantDigits)
}

private fun foldedCodePoint(cp: Int): Int = Character.toLowerCase(Character.toUpperCase(cp))

/** Locale-independent natural identifier order. Leading-zero and case ties are
 * deferred until after comparing every token, not allowed to outrank a suffix. */
internal fun compareInventoryTagNaturally(left: String, right: String): Int {
    var a = 0
    var b = 0
    while (a < left.length && b < right.length) {
        val ac = Character.codePointAt(left, a)
        val bc = Character.codePointAt(right, b)
        val ad = Character.digit(ac, 10)
        val bd = Character.digit(bc, 10)
        if (ad >= 0 && bd >= 0) {
            val ar = digitRun(left, a)
            val br = digitRun(right, b)
            val lengthOrder = ar.significantDigits.compareTo(br.significantDigits)
            if (lengthOrder != 0) return lengthOrder
            var ai = ar.significantStart
            var bi = br.significantStart
            repeat(ar.significantDigits) {
                val ap = Character.codePointAt(left, ai)
                val bp = Character.codePointAt(right, bi)
                val order = Character.digit(ap, 10).compareTo(Character.digit(bp, 10))
                if (order != 0) return order
                ai += Character.charCount(ap)
                bi += Character.charCount(bp)
            }
            a = ar.end
            b = br.end
        } else {
            // All decimal runs occupy the same comparison position, irrespective of script.
            val af = if (ad >= 0) '0'.code else foldedCodePoint(ac)
            val bf = if (bd >= 0) '0'.code else foldedCodePoint(bc)
            val order = af.compareTo(bf)
            if (order != 0) return order
            if ((ad >= 0) != (bd >= 0)) return if (ad >= 0) -1 else 1
            a += Character.charCount(ac)
            b += Character.charCount(bc)
        }
    }
    return (left.length - a).compareTo(right.length - b)
}

internal fun inventoryTagComparator(descending: Boolean): Comparator<AssetEntity> = Comparator { left, right ->
    val natural = if (descending) compareInventoryTagNaturally(right.assetTag, left.assetTag)
        else compareInventoryTagNaturally(left.assetTag, right.assetTag)
    if (natural != 0) natural else {
        val exact = left.assetTag.compareTo(right.assetTag)
        if (exact != 0) exact else {
            val workspace = left.workspaceId.compareTo(right.workspaceId)
            if (workspace != 0) workspace else left.id.compareTo(right.id)
        }
    }
}

/** Sorting is a presentation-only transformation of the already scoped/filtered list. */
internal fun sortInventoryAssets(assets: List<AssetEntity>, sort: InventorySort): List<AssetEntity> =
    when (sort) {
        InventorySort.RECENTLY_UPDATED -> assets
        InventorySort.TAG_ASC -> assets.sortedWith(inventoryTagComparator(descending = false))
        InventorySort.TAG_DESC -> assets.sortedWith(inventoryTagComparator(descending = true))
    }

@Composable
internal fun InventorySortButton(
    current: InventorySort,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    boundedLabel: Boolean = false,
    expanded: Boolean = false
) {
    TextButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp)
        .testTag("inventory_sort_button").semantics { selected = expanded }) {
        Text(
            stringResource(R.string.inventory_sort_summary, stringResource(current.labelRes)),
            modifier = if (boundedLabel) Modifier.fillMaxWidth() else Modifier,
            textAlign = TextAlign.Center,
            softWrap = true,
            maxLines = Int.MAX_VALUE
        )
    }
}

// Keep this chooser in the inventory's existing composition/window. A bounded
// scroll region keeps the three options and Cancel reachable at large font sizes.
@Composable
internal fun InventorySortChooser(
    current: InventorySort,
    onSelect: (InventorySort) -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).testTag("inventory_sort_chooser"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)
                .verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                stringResource(R.string.inventory_sort_title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.fillMaxWidth().semantics { heading() },
                softWrap = true
            )
            Column(modifier = Modifier.fillMaxWidth().selectableGroup()) {
                InventorySort.entries.forEach { option ->
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = current == option, onClick = { onSelect(option) },
                                role = Role.RadioButton)
                            .padding(horizontal = 4.dp, vertical = 8.dp)
                            .testTag("inventory_sort_${option.name}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RadioButton(selected = current == option, onClick = null)
                        Text(
                            stringResource(option.labelRes),
                            modifier = Modifier.weight(1f),
                            softWrap = true
                        )
                    }
                }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .testTag("inventory_sort_cancel")) {
                Text(stringResource(R.string.scan_cancel), modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center, softWrap = true)
            }
        }
    }
}
