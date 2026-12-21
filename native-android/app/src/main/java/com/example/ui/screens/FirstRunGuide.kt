package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.R

private const val ONBOARDING_PREFS = "trackora2_onboarding"
private const val ONBOARDING_DONE = "first_run_guide_done"

/** Shows the four-step welcome once on a fresh install; Skip or Get started marks it done. */
@Composable
fun FirstRunGuideHost() {
    val prefs = LocalContext.current.getSharedPreferences(ONBOARDING_PREFS, android.content.Context.MODE_PRIVATE)
    var open by remember { mutableStateOf(!prefs.getBoolean(ONBOARDING_DONE, false)) }
    if (!open) return
    val finish = {
        prefs.edit().putBoolean(ONBOARDING_DONE, true).apply()
        open = false
    }
    FirstRunGuide(onFinish = finish)
}

@Composable
fun FirstRunGuide(onFinish: () -> Unit) {
    val titles = listOf(R.string.firstrun_1_title, R.string.firstrun_2_title, R.string.firstrun_3_title, R.string.firstrun_4_title)
    val bodies = listOf(R.string.firstrun_1_body, R.string.firstrun_2_body, R.string.firstrun_3_body, R.string.firstrun_4_body)
    var step by remember { mutableIntStateOf(0) }
    val last = step == titles.lastIndex

    AlertDialog(
        onDismissRequest = { },
        properties = DialogProperties(dismissOnClickOutside = false, dismissOnBackPress = true),
        modifier = Modifier.testTag("firstrun_guide"),
        title = { Text(stringResource(R.string.firstrun_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.firstrun_progress, step + 1, titles.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("firstrun_progress"))
                Text(stringResource(titles[step]), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("firstrun_step_title"))
                Text(stringResource(bodies[step]), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            Button(
                onClick = { if (last) onFinish() else step++ },
                modifier = Modifier.heightIn(min = 48.dp).testTag(if (last) "firstrun_finish" else "firstrun_next")
            ) { Text(stringResource(if (last) R.string.firstrun_finish else R.string.firstrun_next)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onFinish, modifier = Modifier.testTag("firstrun_skip")) {
                    Text(stringResource(R.string.firstrun_skip))
                }
                if (step > 0) TextButton(onClick = { step-- }, modifier = Modifier.testTag("firstrun_back")) {
                    Text(stringResource(R.string.firstrun_back))
                }
            }
        }
    )
}
