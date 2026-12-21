package com.example.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node

/**
 * Reads the first worksheet of an .xlsx file as text rows, so it can go through the same import
 * preview as CSV. Handles inline strings (what this app writes) and shared strings (what Excel
 * writes). Formulas are not evaluated; their stored values are used. DTDs are rejected.
 */
object XlsxReader {
    private const val MAX_UNPACKED_BYTES = 8 * 1024 * 1024

    fun isXlsx(bytes: ByteArray): Boolean = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()

    fun firstSheetRows(bytes: ByteArray): List<List<String>> {
        val parts = unzip(bytes)
        val sheet = parts["xl/worksheets/sheet1.xml"]
            ?: parts.keys.filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }.minOrNull()?.let { parts[it] }
            ?: throw IllegalArgumentException("No worksheet found")
        val shared = parts["xl/sharedStrings.xml"]?.let { sharedStrings(it) }.orEmpty()
        return sheetRows(sheet, shared)
    }

    private fun unzip(bytes: ByteArray): Map<String, String> {
        val out = linkedMapOf<String, String>()
        var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                while (true) {
                    val n = zip.read(chunk)
                    if (n < 0) break
                    total += n
                    require(total <= MAX_UNPACKED_BYTES) { "Workbook is too large" }
                    buffer.write(chunk, 0, n)
                }
                if (entry.name.startsWith("xl/")) out[entry.name] = buffer.toString(Charsets.UTF_8.name())
            }
        }
        return out
    }

    private fun parse(xml: String) = documentBuilder().parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))

    private fun documentBuilder() = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        isExpandEntityReferences = false
    }.newDocumentBuilder()

    private fun sharedStrings(xml: String): List<String> {
        val items = parse(xml).getElementsByTagNameNS("*", "si")
        return (0 until items.length).map { i -> textOf(items.item(i) as Element) }
    }

    private fun sheetRows(xml: String, shared: List<String>): List<List<String>> {
        val rows = parse(xml).getElementsByTagNameNS("*", "row")
        val out = mutableListOf<List<String>>()
        for (i in 0 until rows.length) {
            val row = rows.item(i) as Element
            val cells = mutableMapOf<Int, String>()
            val children = row.childNodes
            for (j in 0 until children.length) {
                val node = children.item(j)
                if (node.nodeType != Node.ELEMENT_NODE || node.localName != "c") continue
                val cell = node as Element
                val column = columnIndex(cell.getAttribute("r"))
                cells[column] = cellValue(cell, shared)
            }
            if (cells.isNotEmpty() && cells.values.any { it.isNotBlank() }) {
                val width = (cells.keys.maxOrNull() ?: -1) + 1
                out += List(width) { cells[it].orEmpty() }
            }
        }
        return out
    }

    private fun cellValue(cell: Element, shared: List<String>): String = when (cell.getAttribute("t")) {
        "s" -> textOf(cell, "v").toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
        "inlineStr" -> textOf(cell.elementByName("is") ?: cell)
        else -> textOf(cell, "v")
    }

    private fun Element.elementByName(name: String): Element? {
        val nodes = childNodes
        for (k in 0 until nodes.length) {
            val node = nodes.item(k)
            if (node.nodeType == Node.ELEMENT_NODE && node.localName == name) return node as Element
        }
        return null
    }

    private fun textOf(parent: Element, name: String? = null): String {
        val target = if (name == null) parent else parent.elementByName(name) ?: return ""
        val nodes = target.getElementsByTagNameNS("*", "t")
        if (nodes.length == 0) return target.textContent.orEmpty()
        return (0 until nodes.length).joinToString("") { nodes.item(it).textContent.orEmpty() }
    }

    /** "C5" -> 2 (zero-based). "AA1" -> 26. */
    internal fun columnIndex(reference: String): Int {
        var n = 0
        for (ch in reference.takeWhile { it.isLetter() }) n = n * 26 + (ch.uppercaseChar() - 'A' + 1)
        return n - 1
    }
}
