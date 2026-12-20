package com.example.data

import android.content.Context

/** Subscription plans. Plans only limit how many active devices a workspace can add. */
enum class Plan(val productId: String?, val deviceLimit: Int?) {
    FREE(null, 25),
    STARTER("trackora_starter", 150),
    PRO("trackora_pro", null);

    companion object {
        val paid = listOf(STARTER, PRO)
        fun forProduct(id: String): Plan? = paid.firstOrNull { it.productId == id }
    }
}

object PlanRules {
    /** The best plan among active, purchased subscriptions; FREE when there are none. */
    fun planFor(activeProducts: Collection<String>): Plan = when {
        activeProducts.any { it == Plan.PRO.productId } -> Plan.PRO
        activeProducts.any { it == Plan.STARTER.productId } -> Plan.STARTER
        else -> Plan.FREE
    }

    /** How many more active devices may be added, or null when unlimited. */
    fun remaining(plan: Plan, activeDevices: Int): Int? = plan.deviceLimit?.let { (it - activeDevices).coerceAtLeast(0) }

    fun canAdd(plan: Plan, activeDevices: Int, adding: Int = 1): Boolean =
        plan.deviceLimit == null || activeDevices + adding <= plan.deviceLimit
}

/** Last confirmed plan, so the limit holds offline. Google Play refreshes it on every app start. */
class PlanStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("trackora2_plan", Context.MODE_PRIVATE)
    var plan: Plan
        get() = runCatching { Plan.valueOf(prefs.getString("plan", Plan.FREE.name)!!) }.getOrDefault(Plan.FREE)
        set(value) { prefs.edit().putString("plan", value.name).apply() }
}
