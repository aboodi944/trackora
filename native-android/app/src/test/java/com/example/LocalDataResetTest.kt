package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.LocalDataReset
import com.example.data.SyncMutationEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LocalDataResetTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun emptyDeviceIsCleared() = runBlocking {
        val outcome = LocalDataReset.clear(db)
        assertTrue(outcome is LocalDataReset.Outcome.Cleared)
    }

    @Test
    fun unsentAssetChangeBlocksClear() = runBlocking {
        db.assetDao().insertMutation(SyncMutationEntity(
            mutationId = "m1", workspaceId = "ws", entityId = "a1",
            operation = SyncMutationEntity.OP_UPDATE, baseVersion = 1, targetVersion = 2,
            payloadJson = "{}", status = SyncMutationEntity.STATUS_PENDING, createdAt = 1
        ))
        val outcome = LocalDataReset.clear(db)
        assertTrue(outcome is LocalDataReset.Outcome.Blocked)
        assertEquals(1, (outcome as LocalDataReset.Outcome.Blocked).check.assetPending)
    }
}
