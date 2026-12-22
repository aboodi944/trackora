package com.example.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.unit.dp
import com.example.R

/** Short, optional sounds for a scan, a completed handover and a problem. On by default; off in Settings. */
object SoundFeedback {
    enum class Cue { SCAN, DONE, WARNING }

    private const val PREFS = "trackora2_sounds"
    private const val KEY_ENABLED = "enabled"

    @Volatile private var pool: SoundPool? = null
    private var ids: Map<Cue, Int> = emptyMap()

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply()
    }

    @Synchronized private fun pool(context: Context): SoundPool {
        pool?.let { return it }
        val created = SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build())
            .build()
        val app = context.applicationContext
        ids = mapOf(
            Cue.SCAN to created.load(app, R.raw.scan_glass, 1),
            Cue.DONE to created.load(app, R.raw.done_bloom, 1),
            Cue.WARNING to created.load(app, R.raw.warn_glass_low, 1)
        )
        pool = created
        return created
    }

    fun play(context: Context, cue: Cue) {
        if (!enabled(context)) return
        val sound = ids[cue] ?: 0
        val target = pool(context)
        if (sound != 0) target.play(sound, 0.7f, 0.7f, 1, 0, 1f)
    }
}

@Composable
fun SoundFeedbackSettingRow(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(SoundFeedback.enabled(context)) }
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(R.string.sounds_title), modifier = Modifier.testTag("settings_sounds_label"))
        Switch(checked = on, onCheckedChange = {
            on = it
            SoundFeedback.setEnabled(context, it)
        }, modifier = Modifier.testTag("settings_sounds"))
    }
}
