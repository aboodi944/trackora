package com.example.data

import android.graphics.Bitmap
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CompanyBrandingRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var repository: CompanyBrandingRepository
    private val a = WorkspaceScope.Account("brand-a")
    private val b = WorkspaceScope.Account("brand-b")

    @Before fun open() {
        db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext())
        repository = CompanyBrandingRepository(db)
    }
    @After fun close() = db.close()

    private fun logo(): String {
        val bitmap = Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888)
        return try {
            val output = ByteArrayOutputStream()
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            CompanyBrandingValidation.normalizeLogo(ByteArrayInputStream(output.toByteArray()))!!
        } finally { bitmap.recycle() }
    }

    @Test fun companyIdentityIsScopedRevisionedAndStaleWritesFailClosed() = runBlocking {
        val png = logo()
        val first = repository.save(a, null, "North Clinic", png, 10) { true }
        assertTrue(first is CompanyBrandingResult.Saved)
        val stored = repository.observe(a).first()!!
        assertEquals("North Clinic", stored.companyName)
        assertEquals(1, stored.revision)
        assertTrue(CompanyBrandingValidation.validLogo(stored.logoPngBase64))
        assertNull(repository.observe(b).first())
        assertEquals(CompanyBrandingResult.Stale,
            repository.save(a, null, "Stale name", null, 11) { true })
        assertEquals(CompanyBrandingResult.WorkspaceChanged,
            repository.save(b, null, "Other company", null, 12) { false })
        assertNull(repository.observe(b).first())
    }

    @Test fun invalidNamesAndUntrustedLogoPayloadsAreRejected() = runBlocking {
        assertEquals(CompanyBrandingResult.Invalid,
            repository.save(a, null, "X", null, 1) { true })
        assertEquals(CompanyBrandingResult.Invalid,
            repository.save(a, null, "Company\u0000", null, 1) { true })
        assertEquals(CompanyBrandingResult.Invalid,
            repository.save(a, null, "Company", "not-png", 1) { true })
        assertNull(repository.observe(a).first())
    }
}
