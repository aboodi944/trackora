package com.example.data

import java.util.Locale

enum class AssetCategory(val storageKey: String) {
    LAPTOP("LAPTOP"),
    DESKTOP("DESKTOP"),
    SERVER("SERVER"),
    MONITOR("MONITOR"),
    MOBILE("MOBILE"),
    NETWORK("NETWORK"),
    PERIPHERAL("PERIPHERAL"),
    OTHER("OTHER");

    companion object {
        fun fromStorageKey(key: String): AssetCategory {
            return entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: OTHER
        }
    }
}

enum class AssetAvailability(val storageKey: String) {
    AVAILABLE("AVAILABLE"),
    ASSIGNED("ASSIGNED"),
    MAINTENANCE("MAINTENANCE"),
    RESERVED("RESERVED"),
    RETIRED("RETIRED"),
    MISSING("MISSING");

    companion object {
        fun fromStorageKey(key: String): AssetAvailability {
            return entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: AVAILABLE
        }
    }
}

sealed interface WorkspaceScope {
    val id: String
    val isGuest: Boolean

    data object Default : WorkspaceScope {
        override val id: String = "default"
        override val isGuest: Boolean = false
    }

    data object Guest : WorkspaceScope {
        override val id: String = "guest"
        override val isGuest: Boolean = true
    }

    data class Account(val uid: String) : WorkspaceScope {
        override val id: String = "account_$uid"
        override val isGuest: Boolean = false
    }

    companion object {
        val DEFAULT: WorkspaceScope = Default
        val GUEST: WorkspaceScope = Guest

        val entries: List<WorkspaceScope> = listOf(Default, Guest)

        fun fromId(id: String): WorkspaceScope {
            return when {
                id == "guest" -> GUEST
                id.startsWith("account_") -> Account(id.removePrefix("account_"))
                else -> DEFAULT
            }
        }
    }
}

data class AssetDraft(
    val assetTag: String = "",
    val manufacturer: String = "",
    val model: String = "",
    val serialNumber: String = "",
    val location: String = "",
    val category: AssetCategory = AssetCategory.LAPTOP,
    val availability: AssetAvailability = AssetAvailability.AVAILABLE
)

enum class AssetValidationError(val limit: Int = 0) {
    TAG_REQUIRED,
    MANUFACTURER_REQUIRED,
    MODEL_REQUIRED,
    TAG_TOO_LONG(80), MANUFACTURER_TOO_LONG(120), MODEL_TOO_LONG(160),
    SERIAL_TOO_LONG(128), LOCATION_TOO_LONG(200)
}

sealed interface AssetWriteResult {
    data class Success(val asset: AssetEntity) : AssetWriteResult
    data class ValidationFailed(val errors: Set<AssetValidationError>) : AssetWriteResult
    data object DuplicateTag : AssetWriteResult
    data class StaleVersion(val currentVersion: Long) : AssetWriteResult
    data object NotFound : AssetWriteResult
    data object WorkspaceSessionMismatch : AssetWriteResult
    data object CustodyRequired : AssetWriteResult
    data object CustodyLocked : AssetWriteResult
    /** The subscription plan's device limit is reached. */
    data class PlanLimit(val limit: Int) : AssetWriteResult
}

object AssetValidator {
    fun trimTag(raw: String): String = raw.trim()

    fun normalizeTag(raw: String): String = raw.trim().lowercase(Locale.ROOT)

    fun normalizeSerial(raw: String): String = raw.trim()

    fun validate(draft: AssetDraft): Set<AssetValidationError> {
        val errors = linkedSetOf<AssetValidationError>()
        if (draft.assetTag.trim().isEmpty()) {
            errors += AssetValidationError.TAG_REQUIRED
        }
        if (draft.manufacturer.trim().isEmpty()) {
            errors += AssetValidationError.MANUFACTURER_REQUIRED
        }
        if (draft.model.trim().isEmpty()) {
            errors += AssetValidationError.MODEL_REQUIRED
        }
        fun checkLength(value: String, error: AssetValidationError) {
            if (value.trim().length > error.limit) errors += error
        }
        checkLength(draft.assetTag, AssetValidationError.TAG_TOO_LONG)
        checkLength(draft.manufacturer, AssetValidationError.MANUFACTURER_TOO_LONG)
        checkLength(draft.model, AssetValidationError.MODEL_TOO_LONG)
        checkLength(draft.serialNumber, AssetValidationError.SERIAL_TOO_LONG)
        checkLength(draft.location, AssetValidationError.LOCATION_TOO_LONG)
        return errors
    }
}
