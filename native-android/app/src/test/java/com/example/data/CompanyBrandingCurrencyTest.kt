package com.example.data

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CompanyBrandingCurrencyTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: CompanyBrandingRepository
    private val scope = WorkspaceScope.Account("currency-a")

    @Before fun open() {
        db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext())
        repo = CompanyBrandingRepository(db)
    }

    @After fun close() = db.close()

    @Test
    fun newWorkspaceDefaultsToKwdAndCurrencyCanBeChanged() = runBlocking {
        val first = repo.save(scope, null, "Acme", null, 1L, null) { true } as CompanyBrandingResult.Saved
        assertEquals("KWD", first.value.currencyCode)
        val second = repo.save(scope, first.value.revision, "Acme", null, 2L, "usd") { true } as CompanyBrandingResult.Saved
        assertEquals("USD", second.value.currencyCode)
        assertEquals("USD", repo.observe(scope).first()!!.currencyCode)
    }

    @Test
    fun saveWithoutCurrencyKeepsTheCurrent() = runBlocking {
        val first = repo.save(scope, null, "Acme", null, 1L, "EUR") { true } as CompanyBrandingResult.Saved
        val second = repo.save(scope, first.value.revision, "Acme 2", null, 2L, null) { true } as CompanyBrandingResult.Saved
        assertEquals("EUR", second.value.currencyCode)
    }

    @Test
    fun unknownCurrencyIsRejected() = runBlocking {
        assertEquals(CompanyBrandingResult.Invalid, repo.save(scope, null, "Acme", null, 1L, "XYZ") { true })
    }
}
