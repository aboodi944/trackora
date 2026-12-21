package com.example.data

/**
 * Decides whether "Clear local data" may run. Clearing this device is only safe when nothing is
 * waiting to reach the cloud: asset changes in the outbox and feature-record changes both count.
 */
object LocalClearGuard {
    data class Check(val assetPending: Int, val featurePending: Int) {
        val allowed: Boolean get() = assetPending == 0 && featurePending == 0
        val total: Int get() = assetPending + featurePending
    }

    fun check(assetPending: Int, featurePending: Int): Check = Check(
        assetPending = assetPending.coerceAtLeast(0),
        featurePending = featurePending.coerceAtLeast(0)
    )
}
