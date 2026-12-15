package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "assets",
    indices = [
        Index(
            name = "index_assets_workspaceId_normalizedTag",
            value = ["workspaceId", "normalizedTag"],
            unique = true
        ),
        Index(
            name = "index_assets_workspaceId_isArchived_updatedAt",
            value = ["workspaceId", "isArchived", "updatedAt"]
        )
    ]
)
data class AssetEntity(
    @PrimaryKey
    val id: String,
    val workspaceId: String,
    val assetTag: String,
    val normalizedTag: String,
    val manufacturer: String,
    val model: String,
    val serialNumber: String = "",
    val location: String = "",
    val category: String,
    val availability: String,
    val isArchived: Boolean = false,
    val archivedAt: Long? = null,
    val version: Long = 1L,
    val createdAt: Long,
    val updatedAt: Long
)
