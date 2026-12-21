package com.example.data

/**
 * Builds the XLSX export. The Assets sheet uses [AssetCsv.exportRows], so it matches the CSV
 * export column for column. Licenses, Custody and Audit Status come from [ReportSheets].
 */
object AssetXlsx {
    const val ASSETS_SHEET = "Assets"

    fun build(assets: List<AssetEntity>, financials: List<AssetFinancials>, specs: List<AssetSpecs> = emptyList()): ByteArray =
        XlsxWriter.write(listOf(XlsxSheet(ASSETS_SHEET, AssetCsv.exportRows(assets, financials, specs))))

    /** Full workbook: Assets, then Licenses, Custody and Audit Status, in that order. */
    fun buildWorkbook(
        assets: List<AssetEntity>,
        financials: List<AssetFinancials>,
        specs: List<AssetSpecs>,
        licenses: List<SoftwareLicense>,
        custody: List<CustodyLoan>,
        audits: List<AuditHistoryEntry>
    ): ByteArray = XlsxWriter.write(listOf(
        XlsxSheet(ASSETS_SHEET, AssetCsv.exportRows(assets, financials, specs)),
        XlsxSheet(ReportSheets.LICENSES_SHEET, ReportSheets.licenseRows(licenses)),
        XlsxSheet(ReportSheets.CUSTODY_SHEET, ReportSheets.custodyRows(custody)),
        XlsxSheet(ReportSheets.AUDIT_SHEET, ReportSheets.auditRows(audits))
    ))

    /** Excel import template: the same headers and sample row as [AssetCsv.template]. */
    fun template(): ByteArray = XlsxWriter.write(listOf(XlsxSheet(ASSETS_SHEET, AssetCsv.templateRows())))
}
