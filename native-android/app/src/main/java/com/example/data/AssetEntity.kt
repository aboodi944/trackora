package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "assets",
    indices = [
        Index(value = ["workspaceId", "assetTag"], unique = true)
    ]
)
data class AssetEntity(
    @PrimaryKey
    val id: String, // Stable UUID ID
    val workspaceId: String, // e.g. "default", "hq", "guest"
    val assetTag: String, // Trimmed case-insensitive unique per workspace
    val normalizedTag: String, // Uppercase trimmed for unique index check
    val manufacturer: String,
    val model: String,
    val serialNumber: String = "", // Preserves leading zeros
    val location: String = "",
    val category: String, // Laptop, Monitor, Mobile, Network, Other
    val availability: String, // Available, Assigned, Maintenance, Retired
    val isArchived: Boolean = false,
    val version: Int = 1, // Atomic edit version check
    val updatedAt: Long = System.currentTimeMillis(),
    val pendingSync: Boolean = true // Durable pending mutation tracking for future Firebase sync
)
