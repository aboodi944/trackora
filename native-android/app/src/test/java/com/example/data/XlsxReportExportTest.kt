// PROPOSED pure-JVM test for P2. Not in the repo. Requires a new XlsxWriter (data package) with
// API: object XlsxWriter { fun write(sheets: List<XlsxSheet>): ByteArray } and data class XlsxSheet(name, rows).
package com.example.data

import java.util.zip.ZipInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XlsxReportExportTest {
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

    @Test fun workbookHasOneSheetPerReportInOrder() {
        val bytes = XlsxWriter.write(listOf(
            XlsxSheet("Assets", listOf(listOf("Asset Tag", "Serial"), listOf("LT-1", "S-1"))),
            XlsxSheet("Licenses", listOf(listOf("Name", "Seats"))),
            XlsxSheet("Custody", listOf(listOf("Asset Tag", "Assigned To"))),
            XlsxSheet("Audit Status", listOf(listOf("Asset Tag", "Location")))
        ))
        val files = entries(bytes)
        val workbook = files.getValue("xl/workbook.xml")
        val names = Regex("<sheet name=\"([^\"]+)\"").findAll(workbook).map { it.groupValues[1] }.toList()
        assertEquals(listOf("Assets", "Licenses", "Custody", "Audit Status"), names)
        assertTrue(files.containsKey("[Content_Types].xml"))
    }

    @Test fun escapesXmlAndKeepsArabicText() {
        val bytes = XlsxWriter.write(listOf(
            XlsxSheet("Assets", listOf(listOf("Notes"), listOf("a & <b> \"c\" — مكتب")))
        ))
        val sheet = entries(bytes).getValue("xl/worksheets/sheet1.xml")
        assertTrue(sheet.contains("a &amp; &lt;b&gt; &quot;c&quot; — مكتب"))
    }

    @Test fun headerRowIsFrozen() {
        val sheet = entries(XlsxWriter.write(listOf(XlsxSheet("Assets", listOf(listOf("A"), listOf("1")))))
            ).getValue("xl/worksheets/sheet1.xml")
        assertTrue(sheet.contains("<pane ySplit=\"1\" topLeftCell=\"A2\" state=\"frozen\"/>"))
    }

    @Test fun sheetNameLimitIsEnforced() {
        val tooLong = "x".repeat(32)
        val result = runCatching { XlsxWriter.write(listOf(XlsxSheet(tooLong, listOf(listOf("A"))))) }
        assertTrue(result.isFailure)
    }
}
