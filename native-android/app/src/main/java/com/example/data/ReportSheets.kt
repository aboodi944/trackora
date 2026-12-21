package com.example.data

/**
 * Row builders for the Licenses and Custody sheets of the multi-sheet XLSX export.
 * Each returns a header row followed by data rows, ready for [XlsxSheet].
 */
object ReportSheets {
    const val LICENSES_SHEET = "Licenses"
    const val CUSTODY_SHEET = "Custody"

    val LICENSE_HEADERS = listOf(
        "Name", "Vendor", "Category", "Total Seats", "Used Seats", "Annual Cost", "Renewal Date", "Notes", "Archived"
    )

    val CUSTODY_HEADERS = listOf(
        "Asset Tag", "Person", "Due Date", "Original Due Date", "Extensions", "Created At", "Updated At"
    )

    /** Licenses sorted by name, case-insensitive, then id so the order is stable. */
    fun licenseRows(licenses: List<SoftwareLicense>): List<List<String>> {
        val body = licenses
            .sortedWith(compareBy<SoftwareLicense>({ it.name.lowercase() }, { it.id }))
            .map { l ->
                listOf(
                    l.name,
                    l.vendor,
                    l.category,
                    l.totalSeats.toString(),
                    l.usedSeats.toString(),
                    formatMilli(l.annualCostMilli),
                    l.renewalDate,
                    l.notes,
                    if (l.archived) "Yes" else "No"
                )
            }
        return listOf(LICENSE_HEADERS) + body
    }

    /** Custody loans sorted by due date, then asset tag, so overdue items come first. */
    fun custodyRows(loans: List<CustodyLoan>): List<List<String>> {
        val body = loans
            .sortedWith(compareBy<CustodyLoan>({ it.dueDate }, { it.assetTag.lowercase() }, { it.assignmentEventId }))
            .map { c ->
                listOf(
                    c.assetTag,
                    c.personName,
                    c.dueDate,
                    c.originalDueDate,
                    c.extensions.toString(),
                    c.createdAt.toString(),
                    c.updatedAt.toString()
                )
            }
        return listOf(CUSTODY_HEADERS) + body
    }

    /** Thousandths to a plain decimal with three places, e.g. 12500 -> "12.500". */
    internal fun formatMilli(milli: Long): String {
        val sign = if (milli < 0) "-" else ""
        val abs = if (milli < 0) -milli else milli
        return "%s%d.%03d".format(sign, abs / 1000, abs % 1000)
    }
}
