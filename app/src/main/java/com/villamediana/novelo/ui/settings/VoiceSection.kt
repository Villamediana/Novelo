package com.villamediana.novelo.ui.settings

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.villamediana.novelo.R
import com.villamediana.novelo.settings.t
import com.villamediana.novelo.ui.components.Group
import com.villamediana.novelo.ui.components.NoveloIcons
import com.villamediana.novelo.ui.theme.NoveloColors
import com.villamediana.novelo.wake.WakePrefs
import com.villamediana.novelo.wake.WakeService

/**
 * Ajustes › Comando de voz (1.85): "Novelo" with the phone locked, and a conversation right now to try it.
 * Turning it on asks what it needs: the microphone, the notifications (the listening one has to show) and,
 * once, to be let off the battery saving (Android otherwise cuts its network when the phone sleeps).
 */
@Composable
fun VoiceSection() {
    val context = LocalContext.current
    val on by WakePrefs.flow(context).collectAsStateWithLifecycle()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        if (got[Manifest.permission.RECORD_AUDIO] != false && hasMic(context)) {
            WakePrefs.set(context, true)
            spareBattery(context)
        }
    }

    fun turn(want: Boolean) {
        if (!want) return WakePrefs.set(context, false)
        val needs = buildList {
            if (!hasMic(context)) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needs.isNotEmpty()) return ask.launch(needs.toTypedArray())
        WakePrefs.set(context, true)
        spareBattery(context)
    }

    Group(
        Modifier,
        {
            Row(
                Modifier.fillMaxWidth()
                    .clickable { turn(on != true) }
                    .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)
                    .testTag("voice-wake"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(t(R.string.voice_wake), style = MaterialTheme.typography.titleMedium, color = NoveloColors.Text)
                    Text(t(if (on == true) R.string.voice_wake_on else R.string.voice_wake_off), style = MaterialTheme.typography.bodySmall, color = NoveloColors.TextMuted, modifier = Modifier.padding(top = 2.dp))
                }
                Switch(
                    checked = on == true,
                    onCheckedChange = ::turn,
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = NoveloColors.Accent,
                        checkedThumbColor = NoveloColors.OnAccent,
                        uncheckedTrackColor = NoveloColors.Surface2,
                        uncheckedThumbColor = NoveloColors.TextFaint,
                        uncheckedBorderColor = NoveloColors.Surface2,
                    ),
                )
            }
        },
        { Line(t(R.string.voice_talk_now), t(R.string.voice_talk_now_sub), onClick = { if (hasMic(context)) WakeService.talkNow(context) else ask.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) }, trailing = { Icon(NoveloIcons.Chevron, null, tint = NoveloColors.TextFaint, modifier = Modifier.size(18.dp)) }) },
    )
    Text(t(R.string.voice_about), style = MaterialTheme.typography.bodySmall, color = NoveloColors.TextMuted, modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 10.dp))
}

/** Ajustes › Comando de voz in a few words. */
@Composable
internal fun voiceSummary(): String {
    val on by WakePrefs.flow(LocalContext.current).collectAsStateWithLifecycle()
    return t(if (on == true) R.string.voice_summary_on else R.string.voice_summary_off)
}

private fun hasMic(context: android.content.Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/** Once: Android's own question to let the app off the battery saving (so the conversation has network with the phone asleep). */
@SuppressLint("BatteryLife")
private fun spareBattery(context: android.content.Context) {
    val pm = context.getSystemService(PowerManager::class.java) ?: return
    if (pm.isIgnoringBatteryOptimizations(context.packageName)) return
    runCatching {
        context.startActivity(Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
