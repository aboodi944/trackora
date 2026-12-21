package com.example.data

/**
 * XLSX export of the asset inventory. The Assets sheet uses exactly the columns and row logic of
 * the CSV export ([AssetCsv.exportRows]), so the two formats cannot drift apart. Further sheets
 * (Licenses, Custody, Audit Status) are added on top of this workbook.
 */
object AssetXlsx {
    const val ASSETS_SHEET = "Assets"

    fun build(assets: List<AssetEntity>, financials: List<AssetFinancials>, specs: List<AssetSpecs> = emptyList()): ByteArray =
        XlsxWriter.write(listOf(XlsxSheet(ASSETS_SHEET, AssetCsv.exportRows(assets, financials, specs))))
}
