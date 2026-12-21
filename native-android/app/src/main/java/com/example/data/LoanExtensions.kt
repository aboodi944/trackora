package com.example.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * One row per extension of a custody loan, with the reason given. Local only for now: it is not
 * in the feature sync list, so it does not leave the device until the sync schema is decided.
 */
@Entity(
    tableName = "custody_loan_extensions",
    primaryKeys = ["workspaceId", "assignmentEventId", "seq"]
)
data class CustodyLoanExtension(
    val workspaceId: String,
    val assignmentEventId: String,
    val seq: Int,
    val fromDate: String,
    val toDate: String,
    val reason: String,
    val createdAt: Long
) {
    companion object { const val MAX_REASON_LENGTH = 200 }
}

@Dao
interface LoanExtensionDao {
    @Insert suspend fun insert(row: CustodyLoanExtension)

    @Query("SELECT COALESCE(MAX(seq), 0) FROM custody_loan_extensions WHERE workspaceId = :workspace AND assignmentEventId = :assignment")
    suspend fun lastSeq(workspace: String, assignment: String): Int

    @Query("SELECT * FROM custody_loan_extensions WHERE workspaceId = :workspace AND assignmentEventId = :assignment ORDER BY seq")
    fun observe(workspace: String, assignment: String): Flow<List<CustodyLoanExtension>>
}
