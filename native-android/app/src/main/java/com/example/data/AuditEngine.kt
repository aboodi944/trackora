package com.example.data

import java.util.Locale
import java.util.UUID

/**
 * Pure 2.0 audit workflow logic; it never writes inventory or legacy data.
 * Persistence and UI sit above this engine and must guard the open generation.
 */
data class AuditObservation(val assetId: String, val tag: String, val observedLocation: String)

data class AuditDraft(
    val id: String,
    val workspaceId: String,
    // null = all locations; empty string = explicitly unassigned location
    val location: String?,
    val startedAt: Long,
    val observations: List<AuditObservation> = emptyList(),
    val mismatches: List<AuditObservation> = emptyList(),
    val unknownCodes: List<String> = emptyList()
)

enum class AuditScanStatus {
    VERIFIED, ALREADY_VERIFIED, LOCATION_MISMATCH, UNKNOWN, AMBIGUOUS, INVALID, WRONG_SCOPE
}

data class AuditScanResult(val draft: AuditDraft, val status: AuditScanStatus)

data class AuditExpectedItem(val assetId: String, val tag: String, val verified: Boolean)

data class AuditReport(
    val id: String,
    val workspaceId: String,
    val location: String?,
    val startedAt: Long,
    val completedAt: Long,
    val expected: List<AuditExpectedItem>,
    val mismatches: List<AuditObservation>,
    val unknownCodes: List<String>
) {
    val verifiedCount: Int get() = expected.count { it.verified }
    val missingCount: Int get() = expected.size - verifiedCount
}

data class AuditComparison(
    val foundAgain: List<String>,
    val stillUnverified: List<String>,
    val newlyUnverified: List<String>,
    val addedToScope: List<String>,
    val leftScope: List<String>
)

object AuditEngine {
    fun start(scope: WorkspaceScope, location: String?, now: Long, id: String = UUID.randomUUID().toString()): AuditDraft {
        require(location == null || location.length <= 200)
        require(id.isNotBlank())
        return AuditDraft(id = id, workspaceId = scope.id, location = location, startedAt = now)
    }

    private fun active(scope: WorkspaceScope, assets: List<AssetEntity>): List<AssetEntity> =
        assets.filter { it.workspaceId == scope.id && !it.isArchived }

    private fun inLocation(draft: AuditDraft, asset: AssetEntity): Boolean =
        draft.location == null || asset.location == draft.location

    private fun observation(asset: AssetEntity) = AuditObservation(asset.id, asset.assetTag, asset.location)

    private fun canonical(code: String) = code.trim().lowercase(Locale.ROOT)

    /** Input is text, never parsed as a number; leading zeroes remain significant. */
    fun scan(
        scope: WorkspaceScope, draft: AuditDraft, rawCode: String, assets: List<AssetEntity>
    ): AuditScanResult {
        if (draft.workspaceId != scope.id) return AuditScanResult(draft, AuditScanStatus.WRONG_SCOPE)
        val input = rawCode.trim()
        if (input.isEmpty() || input.length > 128 || rawCode.any { it.isISOControl() }) {
            return AuditScanResult(draft, AuditScanStatus.INVALID)
        }
        val matches = active(scope, assets).filter { asset ->
            (input.length <= 80 && canonical(asset.assetTag) == canonical(input)) ||
                (asset.serialNumber.isNotBlank() && canonical(asset.serialNumber) == canonical(input))
        }
        if (matches.size > 1) return AuditScanResult(draft, AuditScanStatus.AMBIGUOUS)
        if (matches.isEmpty()) {
            val previous = draft.unknownCodes
            val updated = if (previous.any { canonical(it) == canonical(input) }) draft else
                draft.copy(unknownCodes = previous + input)
            return AuditScanResult(updated, AuditScanStatus.UNKNOWN)
        }
        val asset = matches.single()
        val observed = observation(asset)
        val prior = draft.observations.firstOrNull { it.assetId == asset.id }
        val withoutPrior = draft.observations.filterNot { it.assetId == asset.id }
        val withoutMismatch = draft.mismatches.filterNot { it.assetId == asset.id }
        if (!inLocation(draft, asset)) {
            return AuditScanResult(
                draft.copy(observations = withoutPrior, mismatches = withoutMismatch + observed),
                AuditScanStatus.LOCATION_MISMATCH
            )
        }
        if (prior == observed && draft.mismatches.none { it.assetId == asset.id }) {
            return AuditScanResult(draft, AuditScanStatus.ALREADY_VERIFIED)
        }
        return AuditScanResult(
            draft.copy(observations = withoutPrior + observed, mismatches = withoutMismatch),
            AuditScanStatus.VERIFIED
        )
    }

    /**
     * Revalidate against current active records at completion exactly as the original workflow
     * does: moving, renaming, archiving or deleting a scanned item invalidates its verification.
     * Missing means not verified, not a command to change inventory availability.
     */
    fun review(
        scope: WorkspaceScope, draft: AuditDraft, assets: List<AssetEntity>, now: Long
    ): AuditReport? {
        if (scope.id != draft.workspaceId || now < draft.startedAt) return null
        val observedById = draft.observations.associateBy { it.assetId }
        val expected = active(scope, assets).filter { inLocation(draft, it) }
            .sortedWith(compareBy<AssetEntity> { canonical(it.assetTag) }.thenBy { it.id })
            .map { asset ->
                val scan = observedById[asset.id]
                val verified = scan != null && canonical(scan.tag) == canonical(asset.assetTag) &&
                    scan.observedLocation == asset.location
                AuditExpectedItem(asset.id, asset.assetTag, verified)
            }
        return AuditReport(
            draft.id, draft.workspaceId, draft.location, draft.startedAt, now,
            expected, draft.mismatches.toList(), draft.unknownCodes.toList()
        )
    }

    /** Reports can only be compared within the same workspace and the same target location. */
    fun compare(current: AuditReport, previous: AuditReport): AuditComparison? {
        if (current.workspaceId != previous.workspaceId || current.location != previous.location ||
            current.completedAt < previous.completedAt) return null
        val old = previous.expected.associateBy { it.assetId }
        val recent = current.expected.associateBy { it.assetId }
        return AuditComparison(
            foundAgain = current.expected.filter { it.verified && old[it.assetId]?.verified == false }.map { it.tag },
            stillUnverified = current.expected.filter { !it.verified && old[it.assetId]?.verified == false }.map { it.tag },
            newlyUnverified = current.expected.filter { !it.verified && old[it.assetId]?.verified == true }.map { it.tag },
            addedToScope = current.expected.filter { it.assetId !in old }.map { it.tag },
            leftScope = previous.expected.filter { it.assetId !in recent }.map { it.tag }
        )
    }
}
