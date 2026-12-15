package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "pending_mutations",
    indices = [
        Index(
            name = "index_pending_mutations_workspaceId_status_createdAt",
            value = ["workspaceId", "status", "createdAt"]
        ),
        Index(
            name = "index_pending_mutations_entityId",
            value = ["entityId"]
        )
    ]
)
data class SyncMutationEntity(
    @PrimaryKey
    val mutationId: String,
    val workspaceId: String,
    val entityType: String = "ASSET",
    val entityId: String,
    val operation: String,
    val baseVersion: Long,
    val targetVersion: Long,
    val payloadJson: String,
    val status: String = STATUS_PENDING,
    val createdAt: Long
) {
    companion object {
        const val OP_CREATE = "CREATE"
        const val OP_UPDATE = "UPDATE"
        const val OP_ARCHIVE = "ARCHIVE"
        const val OP_RESTORE = "RESTORE"
        const val STATUS_PENDING = "PENDING"
    }
}
