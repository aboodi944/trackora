package com.example.data

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssetCsvTest {
    private lateinit var db: AppDatabase
    private lateinit var assets: AssetRepository
    private val scope = WorkspaceScope.Account("csv-a")
    private var sequence = 0

    @Before fun open() {
        db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext())
        assets = AssetRepository(db.assetDao(), clock = { 10L }, idGenerator = { "asset-${++sequence}" })
    }

    @After fun close() = db.close()

    @Test fun codecRoundTripsQuotesNewlinesAndBom() {
        val text = CsvCodec.write(listOf(listOf("a,b", "say \"hi\"", "line1\nline2", "=SUM(A1)"), listOf("مرحبا", "", "x", "y")))
        assertTrue(text.startsWith("\uFEFF"))
        val rows = CsvCodec.parse(text)
        assertEquals(listOf("a,b", "say \"hi\"", "line1\nline2", "'=SUM(A1)"), rows[0])
        assertEquals(listOf("مرحبا", "", "x", "y"), rows[1])
    }

    @Test fun previewValidatesAndSkipsExistingTags() {
        val csv = """
            Asset Tag,Manufacturer,Model,Status,Category,Purchase Date,Cost (KWD),Lifespan
            LAP-1,Dell,XPS,available,laptop,2026-01-01,450,36
            LAP-2,HP,Elite,in_use,laptop,,,
            ,HP,Elite,available,laptop,,,
            LAP-3,HP,,available,laptop,,,
            LAP-4,HP,Elite,lost,laptop,,,
            LAP-5,HP,Elite,available,laptop,2026-02-30,,
            LAP-6,HP,Elite,available,laptop,,abc,
            lap-1,HP,Elite,available,laptop,,,
            OLD-9,HP,Elite,maintenance,monitor,,,
        """.trimIndent()
        val p = AssetCsv.preview(csv, setOf("old-9"))
        assertEquals(listOf("LAP-1"), p.rows.map { it.draft.assetTag })
        assertEquals(listOf("OLD-9"), p.duplicates)
        assertEquals(
            listOf(ImportProblem.ASSIGNED_NEEDS_CUSTODY, ImportProblem.TAG_REQUIRED, ImportProblem.MODEL_REQUIRED,
                ImportProblem.BAD_STATUS, ImportProblem.BAD_DATE, ImportProblem.BAD_NUMBER, ImportProblem.DUPLICATE_IN_FILE),
            p.errors.map { it.problem }
        )
        assertEquals(listOf(3, 4, 5, 6, 7, 8, 9), p.errors.map { it.line })
        assertFalse(p.canImport)
        assertEquals("450", p.rows.single().financials!!.purchaseCost)
    }

    @Test fun previewFileLevelErrors() {
        assertEquals(ImportProblem.FILE_EMPTY, AssetCsv.preview("Asset Tag,Manufacturer,Model\n", emptySet()).errors.single().problem)
        assertEquals(ImportProblem.MISSING_COLUMNS, AssetCsv.preview("Tag,Model\nA,B\n", emptySet()).errors.single().problem)
        assertEquals(ImportProblem.UNREADABLE, AssetCsv.preview("Tag,\"Model\nA,B", emptySet()).errors.single().problem)
        val big = "Asset Tag,Manufacturer,Model\n" + (1..2001).joinToString("\n") { "T$it,A,B" }
        assertEquals(ImportProblem.TOO_MANY_ROWS, AssetCsv.preview(big, emptySet()).errors.single().problem)
        assertTrue(AssetCsv.preview(AssetCsv.template(), emptySet()).canImport)
    }

    @Test fun importerCreatesDevicesWithFinancialsAndExportsThem() = runBlocking {
        assets.createAsset(scope.id, AssetDraft(assetTag = "KEEP-1", manufacturer = "Old", model = "One"))
        val csv = AssetCsv.template() + "LAP-002,,HP,EliteBook,laptop,maintenance,Store,,,,,\n"
        val preview = AssetCsv.preview(csv, setOf("KEEP-1"))
        assertTrue(preview.canImport)
        val fin = FinancialsRepository(db) { 20L }
        val outcome = DeviceImporter({ assets.createAsset(scope.id, it) }, fin, scope) { true }.run(preview)
        assertEquals(ImportOutcome(2, 0, 0, false), outcome)
        val stored = db.assetDao().observeAssetsForWorkspace(scope.id).first()
        assertEquals(setOf("KEEP-1", "LAP-001", "LAP-002"), stored.map { it.assetTag }.toSet())
        val lap1 = stored.first { it.assetTag == "LAP-001" }
        assertEquals(450_000L, fin.forAsset(scope, lap1.id).first()!!.purchaseCostMilli)
        assertNull(fin.forAsset(scope, stored.first { it.assetTag == "LAP-002" }.id).first())
        val again = DeviceImporter({ assets.createAsset(scope.id, it) }, fin, scope) { true }.run(preview)
        assertEquals(0, again.created)
        val exported = CsvCodec.parse(AssetCsv.export(stored, fin.all(scope).first()))
        assertEquals(AssetCsv.HEADERS, exported[0])
        assertEquals(listOf("KEEP-1", "LAP-001", "LAP-002"), exported.drop(1).map { it[0] })
        assertEquals("450", exported.first { it[0] == "LAP-001" }[9])
    }

    @Test fun importerStopsWhenWorkspaceChanges() = runBlocking {
        val preview = AssetCsv.preview(AssetCsv.template(), emptySet())
        val outcome = DeviceImporter({ assets.createAsset(scope.id, it) }, FinancialsRepository(db), scope) { false }.run(preview)
        assertTrue(outcome.interrupted)
        assertEquals(0, outcome.created)
    }

    @Test fun backupDumpsOnlyThisWorkspaceAndSkipsOutbox() = runBlocking {
        assets.createAsset(scope.id, AssetDraft(assetTag = "B-1", manufacturer = "A", model = "B"))
        assets.createAsset("account_other", AssetDraft(assetTag = "B-2", manufacturer = "A", model = "B"))
        ConsumableRepository(db).create(scope, "Toner", "Store", "2", "1") { true }
        val dump = WorkspaceBackup.dump(db.openHelper.readableDatabase, scope.id)
        assertFalse(dump.has("pending_mutations"))
        assertEquals(1, dump.getJSONArray("assets").length())
        assertEquals("B-1", dump.getJSONArray("assets").getJSONObject(0).getString("assetTag"))
        assertEquals(1, dump.getJSONArray("consumables").length())
        assertEquals(1, dump.getJSONArray("stock_movements").length())
        val doc = WorkspaceBackup.document(scope.id, 5L, "test", mapOf("inventory" to dump))
        assertEquals(WorkspaceBackup.FORMAT, JSONObject(doc.toString()).getString("format"))
        assertEquals(1, WorkspaceBackup.counts(doc)["assets"])
    }

    @Test fun specsImportAndExport() = runBlocking {
        val preview = AssetCsv.preview(AssetCsv.template() + "BAD-1,,HP,Elite,laptop,available,,,,,,,,,,,zz,,,\n", emptySet())
        assertEquals(listOf(ImportProblem.BAD_SPEC), preview.errors.map { it.problem })
        val good = AssetCsv.preview(AssetCsv.template(), emptySet())
        val specs = SpecsRepository(db) { 3L }
        DeviceImporter({ assets.createAsset(scope.id, it) }, FinancialsRepository(db), scope, { true }, specs).run(good)
        val device = db.assetDao().observeAssetsForWorkspace(scope.id).first().single()
        val stored = specs.forAsset(scope, device.id).first()!!
        assertEquals("Intel Core i7", stored.processor)
        assertEquals("AA:BB:CC:DD:EE:FF", stored.macAddress)
        val exported = CsvCodec.parse(AssetCsv.export(listOf(device), emptyList(), specs.all(scope).first()))
        assertEquals("10.0.0.20", exported[1][AssetCsv.HEADERS.indexOf("IP Address")])
    }
}
