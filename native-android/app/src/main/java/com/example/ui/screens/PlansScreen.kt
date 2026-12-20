package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.Plan
import com.example.ui.AssetViewModel
import com.example.ui.BillingState
import com.example.ui.PlayBilling

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlansScreen(viewModel: AssetViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val enforced = remember { PlayBilling.enforced(context) }
    val billing = remember { if (enforced) PlayBilling.get(context) else null }
    val state = billing?.state?.collectAsStateWithLifecycle()?.value ?: BillingState(plan = Plan.PRO, ready = false)
    val inventory by viewModel.inventoryState.collectAsStateWithLifecycle()
    val active = inventory.assets.count { !it.isArchived }
    LaunchedEffect(billing) { billing?.connect() }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.plans_title), fontWeight = FontWeight.Bold) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_navigate_back))
                }
            }
        )
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().testTag("plans_screen"),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!enforced) {
                    Text(stringResource(R.string.plans_test_build), style = MaterialTheme.typography.bodyMedium)
                    return@Column
                }
                Text(stringResource(R.string.plans_current, planName(state.plan)),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("plans_current"))
                Text(
                    state.plan.deviceLimit?.let { stringResource(R.string.plans_usage, active, it) }
                        ?: stringResource(R.string.plans_usage_unlimited, active),
                    style = MaterialTheme.typography.bodyMedium
                )
                state.message?.let { msg ->
                    Text(stringResource(when (msg) {
                        BillingState.Message.THANKS -> R.string.plans_thanks
                        BillingState.Message.PENDING -> R.string.plans_pending
                        BillingState.Message.CANCELLED -> R.string.plans_cancelled
                        BillingState.Message.UNAVAILABLE -> R.string.plans_unavailable
                        BillingState.Message.ERROR -> R.string.plans_error
                    }), color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("plans_message"))
                }
                PlanCard(Plan.FREE, price = stringResource(R.string.plans_free_price), current = state.plan == Plan.FREE, action = null)
                Plan.paid.forEach { plan ->
                    val offer = state.offers.firstOrNull { it.plan == plan }
                    PlanCard(plan, price = offer?.price?.let { stringResource(R.string.plans_per_month, it) }
                        ?: stringResource(R.string.plans_price_loading), current = state.plan == plan,
                        action = if (offer != null && state.plan != plan) ({
                            billing?.clearMessage()
                            (context as? android.app.Activity ?: findActivity(context))?.let { billing?.buy(it, offer) }
                        }) else null)
                }
                if (!state.ready) Text(stringResource(R.string.plans_unavailable), style = MaterialTheme.typography.bodySmall)
                if (state.plan != Plan.FREE) {
                    OutlinedButton(onClick = {
                        val product = state.plan.productId ?: ""
                        val uri = Uri.parse("https://play.google.com/store/account/subscriptions?sku=$product&package=${context.packageName}")
                        try { context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
                    }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("plans_manage")) {
                        Text(stringResource(R.string.plans_manage))
                    }
                }
                Text(stringResource(R.string.plans_fine_print), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun findActivity(context: android.content.Context): android.app.Activity? {
    var c = context
    while (c is android.content.ContextWrapper) {
        if (c is android.app.Activity) return c
        c = c.baseContext
    }
    return null
}

@Composable
private fun planName(plan: Plan): String = stringResource(when (plan) {
    Plan.FREE -> R.string.plans_free
    Plan.STARTER -> R.string.plans_starter
    Plan.PRO -> R.string.plans_pro
})

@Composable
private fun PlanCard(plan: Plan, price: String, current: Boolean, action: (() -> Unit)?) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("plan_${plan.name.lowercase(java.util.Locale.ROOT)}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor =
            if (current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(planName(plan), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(price, style = MaterialTheme.typography.titleSmall)
            Text(plan.deviceLimit?.let { stringResource(R.string.plans_limit, it) } ?: stringResource(R.string.plans_unlimited),
                style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.plans_everything), style = MaterialTheme.typography.bodySmall)
            if (current) {
                Text(stringResource(R.string.plans_current_badge), color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold)
            } else if (action != null) {
                Button(onClick = action, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .testTag("plan_choose_${plan.name.lowercase(java.util.Locale.ROOT)}")) {
                    Text(stringResource(R.string.plans_choose, planName(plan)))
                }
            }
        }
    }
}
