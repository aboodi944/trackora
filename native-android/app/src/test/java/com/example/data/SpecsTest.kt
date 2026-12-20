package com.example.data

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SpecsTest {
    private lateinit var db: AppDatabase
    private val scope = WorkspaceScope.Account("specs-a")

    @Before fun open() { db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext()) }
    @After fun close() = db.close()

    @Test fun saveValidateAndUpdate() = runBlocking {
        val asset = (AssetRepository(db.assetDao(), clock = { 1L }) { "a1" }
            .createAsset(scope.id, AssetDraft(assetTag = "S-1", manufacturer = "Dell", model = "XPS")) as AssetWriteResult.Success).asset
        val repo = SpecsRepository(db) { 5L }
        val base = AssetSpecs(scope.id, asset.id, processor = " i7 ", ram = "16 GB", macAddress = "aa-bb-cc-dd-ee-ff", ipAddress = "10.0.0.5")
        val saved = (repo.save(scope, asset.id, null, base) { true } as SpecsResult.Saved).specs
        assertEquals("i7", saved.processor)
        assertEquals("AA:BB:CC:DD:EE:FF", saved.macAddress)
        assertEquals(SpecsResult.InvalidMac, repo.save(scope, asset.id, saved.revision, base.copy(macAddress = "zz")) { true })
        assertEquals(SpecsResult.InvalidIp, repo.save(scope, asset.id, saved.revision, base.copy(ipAddress = "300.1.1.1")) { true })
        assertEquals(SpecsResult.TooLong, repo.save(scope, asset.id, saved.revision, base.copy(ram = "x".repeat(121))) { true })
        assertEquals(SpecsResult.Stale, repo.save(scope, asset.id, null, base) { true })
        val v6 = (repo.save(scope, asset.id, saved.revision, base.copy(ipAddress = "fe80::1")) { true } as SpecsResult.Saved).specs
        assertEquals("fe80::1", repo.forAsset(scope, asset.id).first()!!.ipAddress)
        assertEquals(2L, v6.revision)
        assertEquals(SpecsResult.NotFound, repo.save(scope, "missing", null, base) { true })
    }
}
