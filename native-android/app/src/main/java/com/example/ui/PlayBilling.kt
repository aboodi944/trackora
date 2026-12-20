package com.example.ui

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.example.data.Plan
import com.example.data.PlanRules
import com.example.data.PlanStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PlanOffer(val plan: Plan, val price: String, val details: ProductDetails, val offerToken: String)

data class BillingState(
    val plan: Plan = Plan.FREE,
    val offers: List<PlanOffer> = emptyList(),
    val ready: Boolean = false,
    val activePurchaseToken: String? = null,
    val activeProduct: String? = null,
    val message: Message? = null
) {
    enum class Message { THANKS, PENDING, CANCELLED, UNAVAILABLE, ERROR }
}

/**
 * Google Play subscriptions. The plan is read from Play on every connection and cached so the
 * device limit also holds offline. Only the Play Store app enforces plans.
 */
class PlayBilling private constructor(context: Context) {
    private val app = context.applicationContext
    private val store = PlanStore(app)
    private val _state = MutableStateFlow(BillingState(plan = store.plan))
    val state: StateFlow<BillingState> = _state.asStateFlow()

    private val client: BillingClient = BillingClient.newBuilder(app)
        .setListener { result, purchases -> onPurchases(result, purchases) }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .build()

    fun connect() {
        if (client.isReady) { refresh(); return }
        try {
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) refresh()
                    else _state.value = _state.value.copy(ready = false)
                }
                override fun onBillingServiceDisconnected() {
                    _state.value = _state.value.copy(ready = false)
                }
            })
        } catch (_: Exception) { }
    }

    fun refresh() {
        val products = Plan.paid.mapNotNull { it.productId }.map {
            QueryProductDetailsParams.Product.newBuilder().setProductId(it)
                .setProductType(BillingClient.ProductType.SUBS).build()
        }
        client.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(products).build()) { result, queryResult ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) return@queryProductDetailsAsync
            val offers = queryResult.productDetailsList.mapNotNull { details ->
                val plan = Plan.forProduct(details.productId) ?: return@mapNotNull null
                val offer = details.subscriptionOfferDetails?.firstOrNull() ?: return@mapNotNull null
                val price = offer.pricingPhases.pricingPhaseList.lastOrNull()?.formattedPrice ?: return@mapNotNull null
                PlanOffer(plan, price, details, offer.offerToken)
            }.sortedBy { it.plan.ordinal }
            _state.value = _state.value.copy(offers = offers, ready = true)
        }
        client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()) { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) apply(purchases)
        }
    }

    private fun apply(purchases: List<Purchase>) {
        val active = purchases.filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }
        active.filter { !it.isAcknowledged }.forEach { purchase ->
            client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(purchase.purchaseToken).build()) { }
        }
        val plan = PlanRules.planFor(active.flatMap { it.products })
        val current = active.firstOrNull { p -> p.products.any { it == plan.productId } }
        store.plan = plan
        _state.value = _state.value.copy(plan = plan, activePurchaseToken = current?.purchaseToken,
            activeProduct = current?.products?.firstOrNull())
    }

    private fun onPurchases(result: BillingResult, purchases: List<Purchase>?) {
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                val list = purchases.orEmpty()
                val pending = list.any { it.purchaseState == Purchase.PurchaseState.PENDING }
                _state.value = _state.value.copy(message = if (pending) BillingState.Message.PENDING else BillingState.Message.THANKS)
                // Re-read every subscription so an upgrade or replacement is reflected exactly.
                refresh()
            }
            BillingClient.BillingResponseCode.USER_CANCELED ->
                _state.value = _state.value.copy(message = BillingState.Message.CANCELLED)
            else -> _state.value = _state.value.copy(message = BillingState.Message.ERROR)
        }
    }

    /** Starts Google Play's purchase screen. Switching between Starter and Pro replaces the old plan. */
    fun buy(activity: Activity, offer: PlanOffer): Boolean {
        if (!client.isReady) { _state.value = _state.value.copy(message = BillingState.Message.UNAVAILABLE); return false }
        val builder = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(
            BillingFlowParams.ProductDetailsParams.newBuilder()
                .setProductDetails(offer.details).setOfferToken(offer.offerToken).build()))
        val token = _state.value.activePurchaseToken
        if (token != null && _state.value.activeProduct != offer.plan.productId) {
            builder.setSubscriptionUpdateParams(BillingFlowParams.SubscriptionUpdateParams.newBuilder()
                .setOldPurchaseToken(token)
                .setSubscriptionReplacementMode(BillingFlowParams.SubscriptionUpdateParams.ReplacementMode.WITH_TIME_PRORATION)
                .build())
        }
        val result = client.launchBillingFlow(activity, builder.build())
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            _state.value = _state.value.copy(message = BillingState.Message.ERROR)
            return false
        }
        return true
    }

    fun clearMessage() { _state.value = _state.value.copy(message = null) }

    companion object {
        @Volatile private var instance: PlayBilling? = null
        fun get(context: Context): PlayBilling = instance ?: synchronized(this) {
            instance ?: PlayBilling(context).also { instance = it }
        }
        /** Plans apply only to the Play Store app; debug builds and tests are never limited. */
        fun enforced(context: Context): Boolean = context.packageName == "com.trackora.itassets"
    }
}
