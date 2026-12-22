package com.cloudnest.app.player

import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Date
import java.util.Locale

@Composable
internal fun PlaybackOsd(prefs: PlaybackPreferences, position: Long, speed: Float, landscape: Boolean, modifier: Modifier) {
    if (prefs[PlaybackSwitch.OsdLandscapeOnly] && !landscape) return
    val clock = prefs[PlaybackSwitch.OsdClock]
    val battery = prefs[PlaybackSwitch.OsdBattery]
    val displaySpeed = prefs[PlaybackSwitch.OsdSpeed]
    val elapsed = prefs[PlaybackSwitch.OsdElapsed]
    if (!(clock || battery || displaySpeed || elapsed)) return

    val context = LocalContext.current
    val dateFormat = remember(context) { DateFormat.getTimeFormat(context) }
    val batteryManager = remember(context) { context.getSystemService(BatteryManager::class.java) }
    val device by produceState("", clock, battery) {
        while (clock || battery) {
            value = buildList {
                if (clock) add(dateFormat.format(Date()))
                if (battery) batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    ?.takeIf { it in 0..100 }?.let { add("电量 $it%") }
            }.joinToString("  ·  ")
            delay(if (clock) 1000 else 30_000)
        }
        value = ""
    }
    val summary = buildList {
        if (device.isNotBlank()) add(device)
        if (displaySpeed) add(String.format(Locale.ROOT, "%.1f×", speed))
        if (elapsed) add(clockText(position))
    }.joinToString("  ·  ")
    if (summary.isEmpty()) return

    val background = if (prefs[PlaybackSwitch.OsdBackground]) Modifier.background(Color.Black.copy(alpha = 0.68f),
        RoundedCornerShape(8.dp)) else Modifier
    Text(summary, modifier.then(background).padding(horizontal = 8.dp, vertical = 5.dp), color = Color.White,
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
        fontSize = prefs[PlaybackChoice.OsdSize].sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}
