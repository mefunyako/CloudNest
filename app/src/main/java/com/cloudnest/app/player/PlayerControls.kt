package com.cloudnest.app.player

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import com.cloudnest.app.ui.CloudMenu
import com.cloudnest.app.ui.CloudDialog
import com.cloudnest.app.ui.CompactChoiceMenu
import com.cloudnest.app.ui.CompactMenuItem
import java.util.Locale

private val controlFill = Color(0xB828323C)
private val playFill = Color(0xD0384653)
private val timelineFill = Color(0xFFADCFFF)
private val playbackRates = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 2.5f, 3f)

internal fun videoDecoderLabel(preferHardware: Boolean): String = if (preferHardware) "硬件优先" else "软件优先"

@Composable
internal fun VideoDecoderDialog(preferHardware: Boolean, close: () -> Unit, select: (Boolean) -> Unit) {
    CloudDialog(onDismissRequest = close, title = { Text("视频解码") },
        text = {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (option in listOf(true, false)) {
                    val selected = option == preferHardware
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .selectable(selected, role = Role.RadioButton, onClick = { close(); select(option) }),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = selected, onClick = null)
                        Text(videoDecoderLabel(option))
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = close, modifier = Modifier.heightIn(min = 48.dp)) { Text("关闭") } })
}

@Composable
internal fun PlaybackButton(icon: ImageVector, label: String, enabled: Boolean = true, prominent: Boolean = false,
    size: Dp = 48.dp, onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(size), enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White,
            disabledContentColor = Color.White.copy(alpha = 0.38f)),
    ) {
        Box(Modifier.size(size - 4.dp).background(if (prominent) playFill else controlFill, CircleShape),
            contentAlignment = Alignment.Center) {
            Icon(icon, label, Modifier.size(if (prominent) 34.dp else 22.dp))
        }
    }
}

@Composable
internal fun PlaybackLock(locked: Boolean, onClick: () -> Unit) {
    PlaybackButton(if (locked) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
        if (locked) "解锁播放界面" else "锁定播放界面", onClick = onClick)
}

private fun rateText(rate: Float): String =
    String.format(Locale.ROOT, "%.2f", rate).trimEnd('0').let { if (it.endsWith('.')) "${it}0×" else "$it×" }

@Composable
internal fun PlaybackRate(speed: Float, expanded: Boolean, expand: (Boolean) -> Unit, setRate: (Float) -> Unit) {
    Box {
        TextButton(onClick = { expand(true) }, modifier = Modifier.heightIn(min = 48.dp),
            colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Text(rateText(speed), Modifier.semantics { contentDescription = "播放速度 ${rateText(speed)}" },
                fontWeight = FontWeight.SemiBold)
        }
        CompactChoiceMenu(playbackRates.map(::rateText), playbackRates.indexOf(speed), expanded, { expand(false) }) {
            setRate(playbackRates[it])
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaybackTimeline(position: Long, duration: Long, seek: Float?, modifier: Modifier = Modifier,
    enabled: Boolean = true, showRemaining: Boolean = false, onSeek: (Float) -> Unit, onSeekFinished: () -> Unit,
) {
    val elapsed = seek?.let { (it * duration).toLong() } ?: position.coerceIn(0, duration)
    val fraction = seek ?: (elapsed.toDouble() / duration).toFloat()
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val end = if (showRemaining) "−${clockText(duration - elapsed)}" else clockText(duration)
        Text("${clockText(elapsed)} / $end", color = Color.White,
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
        val colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = timelineFill,
            inactiveTrackColor = Color.White.copy(alpha = 0.26f))
        val sliderState = rememberSliderState(fraction)
        sliderState.value = fraction
        Slider(state = sliderState, onValueChange = onSeek,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "播放进度" },
            enabled = enabled, onValueChangeFinished = onSeekFinished, colors = colors,
            thumb = {
                Box(Modifier.size(width = 8.dp, height = 48.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(width = 3.dp, height = 14.dp).background(
                        if (enabled) Color.White else Color.White.copy(alpha = 0.38f), CircleShape))
                }
            },
            track = { slider ->
                Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                    SliderDefaults.Track(sliderState = slider, Modifier.fillMaxWidth().height(4.dp), colors = colors,
                        enabled = enabled, thumbTrackGapSize = 0.dp, drawStopIndicator = null)
                }
            })
    }
}

private data class PlaybackTrack(val group: Tracks.Group, val index: Int, val label: String, val supported: Boolean)

@OptIn(UnstableApi::class)
@Composable
internal fun PlaybackTracks(player: Player?, tracks: Tracks, menu: Int?, showMenu: (Int?) -> Unit) {
    for (type in listOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_TEXT)) {
        val audio = type == C.TRACK_TYPE_AUDIO
        val choices = androidx.compose.runtime.remember(tracks, type) { buildList {
            tracks.groups.filter { it.type == type }.forEach { group ->
                for (index in 0 until group.length) {
                    val supported = group.isTrackSupported(index)
                    if (!audio && !supported) continue
                    val format = group.getTrackFormat(index)
                    val language = format.language?.takeUnless { it == "und" }?.let {
                        Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault()).takeIf(String::isNotBlank)
                    }
                    val label = format.label?.takeIf(String::isNotBlank) ?: language ?: if (audio) "音轨" else "字幕"
                    val detail = if (supported) "" else {
                        val codec = format.sampleMimeType?.substringAfter('/')?.let { " · $it" }.orEmpty()
                        "$codec · 设备不支持"
                    }
                    add(PlaybackTrack(group, index, "${size + 1}. $label$detail", supported))
                }
            }
        } }
        Box {
            PlaybackButton(if (audio) Icons.Outlined.Audiotrack else Icons.Outlined.Subtitles,
                if (audio) "选择音轨" else "选择字幕") { showMenu(type) }
            CloudMenu(menu == type, { showMenu(null) }) {
                if (player == null || !player.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)) {
                    CompactMenuItem(if (audio) "暂时无法切换音轨" else "暂时无法切换字幕", onClick = {}, enabled = false)
                    return@CloudMenu
                }
                if (choices.isEmpty()) {
                    CompactMenuItem(if (audio) "当前片源未识别到音轨" else "当前片源没有可用字幕",
                        onClick = {}, enabled = false)
                    return@CloudMenu
                }
                val parameters = player.trackSelectionParameters
                val automatic = type !in parameters.disabledTrackTypes && parameters.overrides.values.none { it.type == type }
                if (!audio) CompactMenuItem("关闭字幕", onClick = {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .clearOverridesOfType(type).setTrackTypeDisabled(type, true).build()
                    showMenu(null)
                }, trailing = {
                    if (type in parameters.disabledTrackTypes) Icon(Icons.Outlined.Check, "当前选项", Modifier.size(16.dp))
                })
                if (choices.any { it.supported }) CompactMenuItem("自动选择", onClick = {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .clearOverridesOfType(type).setTrackTypeDisabled(type, false).build()
                    showMenu(null)
                }, trailing = {
                    if (automatic) Icon(Icons.Outlined.Check, "当前选项", Modifier.size(16.dp))
                })
                choices.forEach { track ->
                    CompactMenuItem(track.label, enabled = track.supported, onClick = {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(type, false)
                            .setOverrideForType(TrackSelectionOverride(track.group.mediaTrackGroup, track.index))
                            .build()
                        showMenu(null)
                    }, trailing = {
                        if (!automatic && track.group.isTrackSelected(track.index)) {
                            Icon(Icons.Outlined.Check, "当前选项", Modifier.size(16.dp))
                        }
                    })
                }
            }
        }
    }
}
