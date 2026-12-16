package com.example.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SavedAssetViewStoreTest {
    private lateinit var preferences: android.content.SharedPreferences
    private lateinit var store: SavedAssetViewStore
    private val owner = WorkspaceScope.Account("fixture-a")
    private val other = WorkspaceScope.Account("fixture-b")
    private val view = SavedAssetView("Repairs", "001", AssetCategory.LAPTOP, AssetAvailability.MAINTENANCE, true)

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        preferences = context.getSharedPreferences("test_saved_view_${java.util.UUID.randomUUID()}", Context.MODE_PRIVATE)
        store = SavedAssetViewStore(preferences)
    }

    @Test fun persistsAllFiltersAcrossNewStoreInstances() {
        assertEquals(ViewSaveResult.SAVED, store.save(owner, view.copy(name = "  Repairs  ")))
        assertEquals(listOf(view), SavedAssetViewStore(preferences).load(owner))
    }

    @Test fun isolationBetweenAccountsAndGuest() {
        assertEquals(ViewSaveResult.SAVED, store.save(owner, view))
        assertTrue(store.load(other).isEmpty())
        assertTrue(store.load(WorkspaceScope.GUEST).isEmpty())
        assertEquals(ViewSaveResult.SAVED, store.save(other, view.copy(query = "other")))
        assertFalse(store.remove(WorkspaceScope.GUEST, view.name))
        assertTrue(store.remove(other, view.name))
        assertEquals(listOf(view), store.load(owner))
        assertTrue(store.load(other).isEmpty())
    }

    @Test fun duplicatesAndInvalidViewsNeverOverwrite() {
        assertEquals(ViewSaveResult.SAVED, store.save(owner, view))
        assertEquals(ViewSaveResult.DUPLICATE, store.save(owner, view.copy(name = "repairs", query = "bad")))
        assertEquals(ViewSaveResult.INVALID, store.save(owner, view.copy(name = " ")))
        assertEquals(ViewSaveResult.INVALID, store.save(owner, view.copy(query = "x".repeat(257))))
        assertEquals(listOf(view), store.load(owner))
    }

    @Test fun boundedListAndSafeDelete() {
        repeat(SavedAssetViewStore.MAX_VIEWS) {
            assertEquals(ViewSaveResult.SAVED, store.save(owner, view.copy(name = "View $it")))
        }
        assertEquals(ViewSaveResult.LIMIT, store.save(owner, view))
        assertTrue(store.remove(owner, "View 0"))
        assertEquals(ViewSaveResult.SAVED, store.save(owner, view))
        assertEquals(SavedAssetViewStore.MAX_VIEWS, store.load(owner).size)
    }

    @Test fun corruptedStorageCannotBeSilentlyOverwritten() {
        assertEquals(ViewSaveResult.SAVED, store.save(owner, view))
        val key = preferences.all.keys.single()
        assertTrue(preferences.edit().putString(key, "{bad json").commit())
        assertEquals(ViewSaveResult.STORAGE_ERROR, store.save(owner, view.copy(name = "Replacement")))
        assertEquals("{bad json", preferences.getString(key, null))
        assertTrue(store.load(other).isEmpty())
    }
}
