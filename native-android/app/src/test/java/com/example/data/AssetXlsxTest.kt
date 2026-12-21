package com.example.data

import java.util.zip.ZipInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssetXlsxTest {
    private fun asset(id: String, tag: String, location: String) = AssetEntity(
        id, "ws", tag, AssetValidator.normalizeTag(tag), "Dell", "Latitude", "SN-$id", location,
        AssetCategory.LAPTOP.storageKey, AssetAvailability.AVAILABLE.storageKey, false,
        version = 1, createdAt = 1, updatedAt = 1
    )

    private fun entries(bytes: ByteArray): Map<String, String> {
        val out = linkedMapOf<String, String>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                out[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
            }
        }
        return out
    }

    @Test fun assetsSheetUsesCsvHeadersAndSortsByTag() {
        val bytes = AssetXlsx.build(
            listOf(asset("b", "LT-2", "Lab"), asset("a", "LT-1", "Office")), emptyList()
        )
        val files = entries(bytes)
        val workbook = files.getValue("xl/workbook.xml")
        assertTrue(workbook.contains("<sheet name=\"${AssetXlsx.ASSETS_SHEET}\""))

        val sheet = files.getValue("xl/worksheets/sheet1.xml")
        assertTrue(sheet.contains(">Asset Tag</t>"))
        assertTrue(sheet.contains(">Notes</t>"))
        // Rows are sorted by tag, so LT-1 appears before LT-2.
        assertTrue(sheet.indexOf(">LT-1</t>") in 0 until sheet.indexOf(">LT-2</t>"))
    }

    @Test fun assetsSheetHasOneRowPerAssetPlusHeader() {
        val sheet = entries(AssetXlsx.build(
            listOf(asset("a", "LT-1", "Lab"), asset("b", "LT-2", "Lab")), emptyList()
        )).getValue("xl/worksheets/sheet1.xml")
        assertEquals(3, Regex("<row r=\"").findAll(sheet).count())
    }

    @Test
    fun workbookHasFourSheetsInOrder() {
        val bytes = AssetXlsx.buildWorkbook(
            assets = emptyList(), financials = emptyList(), specs = emptyList(),
            licenses = emptyList(), custody = emptyList(), audits = emptyList()
        )
        val workbook = entries(bytes)["xl/workbook.xml"] ?: error("no workbook.xml")
        val order = listOf(AssetXlsx.ASSETS_SHEET, ReportSheets.LICENSES_SHEET, ReportSheets.CUSTODY_SHEET, ReportSheets.AUDIT_SHEET)
        val positions = order.map { workbook.indexOf("name=\"$it\"") }
        assertTrue(positions.all { it >= 0 })
        assertEquals(positions.sorted(), positions)
    }

    @Test
    fun templateMatchesCsvTemplateRows() {
        val sheet = entries(AssetXlsx.template())["xl/worksheets/sheet1.xml"] ?: error("no sheet")
        assertTrue(sheet.contains("LAP-001"))
        assertTrue(sheet.contains("Asset Tag"))
        assertTrue(AssetCsv.template().removePrefix("\uFEFF").lines().first().startsWith("Asset Tag"))
    }

    @Test
    fun excelTemplateImportsThroughTheSamePreviewAsCsv() {
        val text = CsvCodec.write(XlsxReader.firstSheetRows(AssetXlsx.template()))
        val result = AssetCsv.preview(text, emptySet())
        assertTrue(result.errors.toString(), result.canImport)
        assertEquals(1, result.rows.size)
    }
}
