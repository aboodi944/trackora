package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "sync_mutations")
data class SyncMutationEntity(
    @PrimaryKey(autoGenerate = true)
    val mutationId: Long = 0,
    val workspaceId: String,
    val assetId: String,
    val mutationType: String, // INSERT, UPDATE, ARCHIVE
    val payloadJson: String,
    val timestamp: Long = System.currentTimeMillis()
)
