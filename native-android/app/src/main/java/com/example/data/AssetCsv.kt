package com.example.data

/**
 * CSV export and import of devices (Trackora 1.x "Import assets" / export), 2.0 data only.
 *
 * Export writes UTF-8 with a BOM so Excel opens Arabic text correctly. Import accepts the 1.x
 * column names, validates every row first, and reports problems by row number before anything
 * is written. Existing tags are skipped, never overwritten.
 */
object CsvCodec {
    fun parse(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        val body = text.removePrefix("\uFEFF")
        while (i < body.length) {
            val c = body[i]
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < body.length && body[i + 1] == '"') { field.append('"'); i++ } else quoted = false
                } else field.append(c)
            } else when (c) {
                '"' -> if (field.isEmpty()) quoted = true else field.append(c)
                ',' -> { row += field.toString(); field.clear() }
                '\r' -> Unit
                '\n' -> { row += field.toString(); field.clear(); rows += row; row = mutableListOf() }
                else -> field.append(c)
            }
            i++
        }
        if (quoted) throw IllegalArgumentException("Unclosed quoted field")
        if (field.isNotEmpty() || row.isNotEmpty()) { row += field.toString(); rows += row }
        return rows.filter { r -> r.any { it.isNotBlank() } }
    }

    fun escape(value: String): String {
        // Neutralize spreadsheet formulas so exported text cannot run as a formula in Excel.
        val safe = if (value.isNotEmpty() && value[0] in "=+-@\t\r") "'$value" else value
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }

    fun write(rows: List<List<String>>): String =
        "\uFEFF" + rows.joinToString("\r\n") { r -> r.joinToString(",") { escape(it) } } + "\r\n"
}

data class ImportRow(val line: Int, val draft: AssetDraft, val financials: FinancialsDraft?, val specs: AssetSpecs? = null)

data class ImportPreview(
    val rows: List<ImportRow>,
    val duplicates: List<String>,
    val errors: List<ImportError>
) {
    val canImport: Boolean get() = errors.isEmpty() && rows.isNotEmpty()
}

data class ImportError(val line: Int, val problem: ImportProblem, val detail: String = "")

enum class ImportProblem {
    FILE_EMPTY, TOO_MANY_ROWS, MISSING_COLUMNS, EXTRA_COLUMNS, UNREADABLE,
    TAG_REQUIRED, MANUFACTURER_REQUIRED, MODEL_REQUIRED, TOO_LONG, BAD_STATUS, ASSIGNED_NEEDS_CUSTODY,
    BAD_DATE, BAD_NUMBER, DUPLICATE_IN_FILE, BAD_SPEC
}

object AssetCsv {
    const val MAX_ROWS = 2_000
    const val MAX_BYTES = 5 * 1024 * 1024

    val HEADERS = listOf(
        "Asset Tag", "Serial Number", "Manufacturer", "Model", "Category", "Status", "Location",
        "Purchase Date", "Warranty Expires", "Purchase Cost", "Residual Value", "Lifespan Months",
        "Processor", "RAM", "Storage", "Operating System", "MAC Address", "IP Address", "Department", "Notes"
    )

    private val STATUS = mapOf(
        "available" to AssetAvailability.AVAILABLE, "maintenance" to AssetAvailability.MAINTENANCE,
        "reserved" to AssetAvailability.RESERVED, "retired" to AssetAvailability.RETIRED,
        "missing" to AssetAvailability.MISSING
    )

    fun export(assets: List<AssetEntity>, financials: List<AssetFinancials>, specs: List<AssetSpecs> = emptyList()): String =
        CsvCodec.write(exportRows(assets, financials, specs))

    /** Header row followed by one row per asset, shared by the CSV and XLSX exports. */
    fun exportRows(assets: List<AssetEntity>, financials: List<AssetFinancials>, specs: List<AssetSpecs> = emptyList()): List<List<String>> {
        val byAsset = financials.associateBy { it.assetId }
        val specsByAsset = specs.associateBy { it.assetId }
        return listOf(HEADERS) + assets.sortedBy { it.assetTag.lowercase() }.map { a ->
            val f = byAsset[a.id]
            listOf(
                a.assetTag, a.serialNumber, a.manufacturer, a.model, a.category.lowercase(),
                a.availability.lowercase().let { if (it == "assigned") "in_use" else it }, a.location,
                f?.purchaseDate.orEmpty(), f?.warrantyExpires.orEmpty(),
                f?.let { RepairRules.formatCost(it.purchaseCostMilli) }.orEmpty(),
                f?.let { RepairRules.formatCost(it.residualValueMilli) }.orEmpty(),
                f?.lifespanMonths?.toString().orEmpty()
            ) + specsByAsset[a.id].let { sp ->
                listOf(sp?.processor, sp?.ram, sp?.storage, sp?.operatingSystem, sp?.macAddress, sp?.ipAddress,
                    sp?.department, sp?.notes).map { it.orEmpty() }
            }
        }
    }

    fun template(): String = CsvCodec.write(templateRows())

    internal fun templateRows(): List<List<String>> = listOf(HEADERS, listOf(
        "LAP-001", "SN12345", "Dell", "Latitude 7440", "laptop", "available", "Head office",
        "2026-01-15", "2029-01-15", "450", "50", "36",
        "Intel Core i7", "16 GB", "512 GB SSD", "Windows 11", "AA:BB:CC:DD:EE:FF", "10.0.0.20", "IT", ""
    ))

    private fun key(header: String) = header.trim().lowercase()
        .replace(Regex("\\s*\\([a-z]{3}\\)$"), "").replace(Regex("[ _.-]"), "")

    /** Validates a whole file against the existing tags; nothing is written. */
    fun preview(text: String, existingTags: Set<String>): ImportPreview {
        val data = try { CsvCodec.parse(text) } catch (_: IllegalArgumentException) {
            return ImportPreview(emptyList(), emptyList(), listOf(ImportError(0, ImportProblem.UNREADABLE)))
        }
        if (data.size < 2) return ImportPreview(emptyList(), emptyList(), listOf(ImportError(0, ImportProblem.FILE_EMPTY)))
        if (data.size - 1 > MAX_ROWS) return ImportPreview(emptyList(), emptyList(), listOf(ImportError(0, ImportProblem.TOO_MANY_ROWS)))
        val keys = data[0].map(::key)
        fun index(vararg names: String) = keys.indexOfFirst { it in names }
        val col = mapOf(
            "tag" to index("assettag", "tag", "barcode", "assetbarcodetag"),
            "serial" to index("serialnumber", "serial", "sn", "serialno"),
            "manufacturer" to index("manufacturer", "brand", "make"),
            "model" to index("model", "modelname"),
            "category" to index("category", "type"),
            "status" to index("status"),
            "location" to index("location", "room"),
            "purchaseDate" to index("purchasedate"),
            "warranty" to index("warrantyexpires", "warrantyexpiry"),
            "cost" to index("cost", "purchasecost", "purchaseprice"),
            "residual" to index("residualvalue", "salvagevalue"),
            "lifespan" to index("lifespan", "lifespanmonths"),
            "processor" to index("processor", "cpu"),
            "ram" to index("ram", "memory"),
            "storage" to index("storage", "disk"),
            "os" to index("operatingsystem", "os"),
            "mac" to index("macaddress", "mac"),
            "ip" to index("ipaddress", "ip"),
            "department" to index("department", "dept"),
            "notes" to index("notes")
        )
        if (col.getValue("tag") < 0 || col.getValue("manufacturer") < 0 || col.getValue("model") < 0) {
            return ImportPreview(emptyList(), emptyList(), listOf(ImportError(1, ImportProblem.MISSING_COLUMNS)))
        }
        val normalizedExisting = existingTags.map { AssetValidator.normalizeTag(it) }.toSet()
        val seen = mutableSetOf<String>()
        val rows = mutableListOf<ImportRow>()
        val duplicates = mutableListOf<String>()
        val errors = mutableListOf<ImportError>()
        data.drop(1).forEachIndexed { index, r ->
            val line = index + 2
            if (r.size > keys.size) { errors += ImportError(line, ImportProblem.EXTRA_COLUMNS); return@forEachIndexed }
            fun v(name: String) = col.getValue(name).takeIf { it >= 0 }?.let { r.getOrNull(it) }?.trim().orEmpty()
            val tag = v("tag")
            val status = v("status").lowercase().ifEmpty { "available" }
            val availability = STATUS[status]
            when {
                tag.isEmpty() -> errors += ImportError(line, ImportProblem.TAG_REQUIRED)
                v("manufacturer").isEmpty() -> errors += ImportError(line, ImportProblem.MANUFACTURER_REQUIRED, tag)
                v("model").isEmpty() -> errors += ImportError(line, ImportProblem.MODEL_REQUIRED, tag)
                status == "in_use" || status == "assigned" -> errors += ImportError(line, ImportProblem.ASSIGNED_NEEDS_CUSTODY, tag)
                availability == null -> errors += ImportError(line, ImportProblem.BAD_STATUS, tag)
                else -> {
                    val draft = AssetDraft(
                        assetTag = tag, manufacturer = v("manufacturer"), model = v("model"), serialNumber = v("serial"),
                        location = v("location"), category = AssetCategory.fromStorageKey(v("category")), availability = availability
                    )
                    if (AssetValidator.validate(draft).isNotEmpty()) {
                        errors += ImportError(line, ImportProblem.TOO_LONG, tag); return@forEachIndexed
                    }
                    val normalized = AssetValidator.normalizeTag(tag)
                    if (!seen.add(normalized)) { errors += ImportError(line, ImportProblem.DUPLICATE_IN_FILE, tag); return@forEachIndexed }
                    if (normalized in normalizedExisting) { duplicates += tag; return@forEachIndexed }
                    val fin = FinancialsDraft(v("purchaseDate"), v("warranty"), v("cost"), v("residual"), v("lifespan"))
                    val hasFin = listOf(fin.purchaseDate, fin.warrantyExpires, fin.purchaseCost, fin.residualValue, fin.lifespanMonths).any { it.isNotEmpty() }
                    if (hasFin) {
                        when (FinancialRules.parse(fin)) {
                            FinancialsResult.InvalidPurchaseDate, FinancialsResult.InvalidWarrantyDate ->
                                { errors += ImportError(line, ImportProblem.BAD_DATE, tag); return@forEachIndexed }
                            is FinancialRules.Parsed -> Unit
                            else -> { errors += ImportError(line, ImportProblem.BAD_NUMBER, tag); return@forEachIndexed }
                        }
                    }
                    val spec = SpecRules.clean(AssetSpecs("", "", processor = v("processor"), ram = v("ram"), storage = v("storage"),
                        operatingSystem = v("os"), macAddress = v("mac"), ipAddress = v("ip"), department = v("department"), notes = v("notes")))
                    if (!spec.isEmpty() && SpecRules.validate(spec) != null) {
                        errors += ImportError(line, ImportProblem.BAD_SPEC, tag); return@forEachIndexed
                    }
                    rows += ImportRow(line, draft, if (hasFin) fin else null, spec.takeIf { !it.isEmpty() })
                }
            }
        }
        return ImportPreview(rows, duplicates, errors)
    }
}

data class ImportOutcome(val created: Int, val skipped: Int, val failed: Int, val interrupted: Boolean)

/** Writes a reviewed preview one device at a time through the normal create path (sync outbox included). */
class DeviceImporter(
    private val create: suspend (AssetDraft) -> AssetWriteResult?,
    private val financials: FinancialsRepository,
    private val scope: WorkspaceScope,
    private val specs: SpecsRepository? = null,
    private val isCurrent: () -> Boolean
) {
    suspend fun run(preview: ImportPreview, onProgress: (Int) -> Unit = {}): ImportOutcome {
        var created = 0; var skipped = 0; var failed = 0
        for ((index, row) in preview.rows.withIndex()) {
            if (!isCurrent()) return ImportOutcome(created, skipped, failed, true)
            when (val result = create(row.draft)) {
                null -> return ImportOutcome(created, skipped, failed, true)
                is AssetWriteResult.Success -> {
                    created++
                    row.financials?.let { f ->
                        if (financials.save(scope, result.asset.id, null, f, isCurrent) !is FinancialsResult.Saved) failed++
                    }
                    row.specs?.let { sp ->
                        if (specs != null && specs.save(scope, result.asset.id, null, sp, isCurrent) !is SpecsResult.Saved) failed++
                    }
                }
                AssetWriteResult.DuplicateTag -> skipped++
                else -> failed++
            }
            onProgress(index + 1)
        }
        return ImportOutcome(created, skipped + preview.duplicates.size, failed, false)
    }
}
