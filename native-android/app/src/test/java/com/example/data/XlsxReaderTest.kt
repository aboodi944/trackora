package com.example.data

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XlsxReaderTest {
    @Test
    fun roundTripsWhatTheWriterProduces() {
        val rows = listOf(
            listOf("Asset Tag", "Serial Number", "Notes"),
            listOf("LAP-001", "SN & <9>", "مكتب الكويت"),
            listOf("LAP-002", "", "x")
        )
        val bytes = XlsxWriter.write(listOf(XlsxSheet("Assets", rows)))
        assertTrue(XlsxReader.isXlsx(bytes))
        assertEquals(rows, XlsxReader.firstSheetRows(bytes))
    }

    @Test
    fun readsSharedStringsAndSkipsBlankRows() {
        val sheet = """<?xml version="1.0"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
            <sheetData>
            <row r="1"><c r="A1" t="s"><v>0</v></c><c r="C1" t="s"><v>1</v></c></row>
            <row r="2"><c r="A2" t="s"><v>2</v></c><c r="B2"><v>450</v></c></row>
            <row r="3"></row>
            </sheetData></worksheet>"""
        val shared = """<?xml version="1.0"?>
            <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
            <si><t>Asset Tag</t></si><si><t>Cost</t></si><si><r><t>LAP</t></r><r><t>-9</t></r></si>
            </sst>"""
        val bytes = zip(mapOf("xl/worksheets/sheet1.xml" to sheet, "xl/sharedStrings.xml" to shared))
        assertEquals(listOf(listOf("Asset Tag", "", "Cost"), listOf("LAP-9", "450")), XlsxReader.firstSheetRows(bytes))
    }

    @Test(expected = Exception::class)
    fun rejectsDoctypeDeclarations() {
        val evil = """<?xml version="1.0"?><!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]>
            <worksheet><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>&e;</t></is></c></row></sheetData></worksheet>"""
        XlsxReader.firstSheetRows(zip(mapOf("xl/worksheets/sheet1.xml" to evil)))
    }

    @Test
    fun columnReferencesMapToZeroBasedIndexes() {
        assertEquals(0, XlsxReader.columnIndex("A1"))
        assertEquals(2, XlsxReader.columnIndex("C5"))
        assertEquals(26, XlsxReader.columnIndex("AA1"))
    }

    private fun zip(parts: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            parts.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
