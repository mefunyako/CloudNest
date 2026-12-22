package com.cloudnest.app.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Equalizer
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import com.cloudnest.app.Appearance
import com.cloudnest.app.ui.CloudSheet
import com.cloudnest.app.ui.CloudSpacing
import com.cloudnest.app.ui.CloudTheme
import com.cloudnest.app.ui.SettingsIconColor
import com.cloudnest.app.ui.SheetHeading
import com.cloudnest.app.ui.tint
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MusicPlayer(activity: PlayerActivity, metadata: MediaMetadata?, position: Long, duration: Long,
    playing: Boolean, state: Int, canSeek: Boolean, playbackError: String?,
) {
    val player = activity.controller
    val audio = activity.audioQueue?.takeUnless { activity.loading && it.file.path != activity.file.path }
    val file = audio?.file ?: activity.file
    val entries = remember(audio?.files, audio?.removed) { audio?.entries.orEmpty() }
    val loading = activity.loading || audio?.loading == true
    val error = audio?.error ?: playbackError.takeUnless { loading }
    val canChangeTrack = player != null && !loading
    val ready = canChangeTrack && error == null
    val canMinimize = audio != null && ready
    val filename = file.name.substringBeforeLast('.').ifBlank { file.name }
    val tags = metadata.takeUnless { loading || audio?.error != null }
    val title = tags?.title?.toString()?.takeIf { it.isNotBlank() && it != file.name } ?: filename
    val artist = tags?.artist?.takeIf { it.isNotBlank() } ?: tags?.albumArtist?.takeIf { it.isNotBlank() }
    val album = tags?.albumTitle?.takeIf { it.isNotBlank() }
    val detail = listOfNotNull(artist, album).distinct().joinToString(" · ")
    var queue by remember { mutableStateOf(false) }
    var seek by remember(file.path) { mutableStateOf<Float?>(null) }
    var pendingSeek by remember(file.path) { mutableStateOf<Long?>(null) }
    val buffering = loading || state == Player.STATE_IDLE || state == Player.STATE_BUFFERING
    val showProgressSpinner = error == null && seek == null && (buffering || pendingSeek != null)
    LaunchedEffect(pendingSeek, state, loading, error) {
        if (pendingSeek != null && !loading && (state != Player.STATE_BUFFERING || error != null)) {
            if (state == Player.STATE_READY && error == null) delay(250)
            pendingSeek = null
        }
    }
    val dark = when (activity.appearance) {
        Appearance.Automatic -> isSystemInDarkTheme()
        Appearance.Light -> false
        Appearance.Dark -> true
    }
    SideEffect { activity.showMusicSystemBars(dark) }
    BackHandler {
        if (queue) queue = false
        else if (canMinimize) activity.minimizeAudio()
        else activity.closeAudio()
    }

    CloudTheme(dark) {
        val colors = MaterialTheme.colorScheme
        val accent = SettingsIconColor.Pink.tint()
        val controlColors = IconButtonDefaults.iconButtonColors(contentColor = colors.onSurface)
        val top = lerp(colors.surface, accent, if (dark) 0.18f else 0.09f)
        BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
            top, colors.surface, colors.surface,
        ))).windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 24.dp)) {
            val viewportHeight = maxHeight
            val sideBySide = maxWidth >= 520.dp && maxWidth > maxHeight
            val side = if (sideBySide) minOf(360.dp, maxWidth * 0.43f, (maxHeight - 72.dp).coerceAtLeast(100.dp))
                else minOf(400.dp, maxWidth, (maxHeight * 0.49f).coerceAtLeast(104.dp))
            val controls: @Composable () -> Unit = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(title, color = colors.onSurface, style = MaterialTheme.typography.headlineSmall,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (detail.isNotEmpty()) Text(detail, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val trackDuration = if (loading) 0L else duration
                    val shownPosition = (seek?.let { (it * trackDuration).toLong() } ?: pendingSeek ?: position)
                        .coerceIn(0, trackDuration)
                    val scrubbing = ready && canSeek
                    val seekColors = SliderDefaults.colors(thumbColor = colors.onSurface, activeTrackColor = colors.onSurface,
                        inactiveTrackColor = colors.outlineVariant)
                    Column {
                        val seekFraction = if (trackDuration > 0L) (shownPosition.toDouble() / trackDuration).toFloat() else 0f
                        val seekSliderState = rememberSliderState(seekFraction)
                        seekSliderState.value = seekFraction
                        Slider(state = seekSliderState,
                            onValueChange = { seek = it },
                            onValueChangeFinished = {
                                seek?.let {
                                    val target = (it * duration).toLong()
                                    pendingSeek = target
                                    player?.seekTo(target)
                                }
                                seek = null
                            },
                            enabled = scrubbing, modifier = Modifier.fillMaxWidth().heightIn(min = CloudSpacing.touch)
                                .semantics { contentDescription = "播放进度" },
                            colors = seekColors,
                            thumb = {
                                Box(Modifier.size(width = 22.dp, height = 24.dp), contentAlignment = Alignment.Center) {
                                    if (showProgressSpinner) {
                                        AudioProgressSpinner(colors.onSurface, colors.surface,
                                            if (pendingSeek != null) "正在跳转" else "正在加载音频")
                                    } else Box(Modifier.size(10.dp).background(
                                        if (scrubbing) colors.onSurface else colors.outline, CircleShape))
                                }
                            },
                            track = { slider ->
                                Box(Modifier.height(24.dp), contentAlignment = Alignment.Center) {
                                    SliderDefaults.Track(sliderState = slider, Modifier.fillMaxWidth().height(4.dp), colors = seekColors,
                                        enabled = scrubbing, thumbTrackGapSize = 0.dp, drawStopIndicator = null)
                                }
                            })
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            val timeStyle = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
                            Text(clockText(shownPosition), style = timeStyle, color = colors.onSurfaceVariant)
                            Text(if (trackDuration <= 0L) "—" else clockText(trackDuration),
                                style = timeStyle, color = colors.onSurfaceVariant)
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            val shuffled = audio?.shuffledOrder != null
                            IconButton(onClick = {
                                AudioPlayback.queue?.let {
                                    AudioPlayback.publish(it.copy(shuffledOrder = if (it.shuffledOrder == null) it.shuffle() else null))
                                }
                            }, enabled = audio != null, colors = controlColors) {
                                Icon(if (shuffled) Icons.Outlined.Shuffle else Icons.AutoMirrored.Outlined.PlaylistPlay,
                                    if (shuffled) "随机播放，切换为顺序播放" else "顺序播放，切换为随机播放", Modifier.size(25.dp))
                            }
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            val previous = audio?.adjacent(next = false)
                            IconButton(onClick = { previous?.let { AudioPlayback.service?.playQueued(it) } },
                                enabled = canChangeTrack && previous != null,
                                colors = controlColors) {
                                Icon(Icons.Filled.SkipPrevious, "上一首", Modifier.size(30.dp))
                            }
                        }
                        IconButton(onClick = {
                            if (playing) player?.pause()
                            else {
                                if (state == Player.STATE_ENDED) player?.seekTo(0)
                                player?.play()
                            }
                        }, enabled = ready, modifier = Modifier.size(68.dp), colors = controlColors) {
                            Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                if (playing) "暂停" else "播放", Modifier.size(52.dp))
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            val next = audio?.adjacent(next = true)
                            IconButton(onClick = { next?.let { AudioPlayback.service?.playQueued(it) } },
                                enabled = canChangeTrack && next != null, colors = controlColors) {
                                Icon(Icons.Filled.SkipNext, "下一首", Modifier.size(30.dp))
                            }
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                            IconButton(onClick = { queue = true }, enabled = entries.isNotEmpty(), colors = controlColors) {
                                Icon(Icons.AutoMirrored.Outlined.QueueMusic, "播放队列", Modifier.size(26.dp))
                            }
                        }
                    }
                    if (error != null) Column {
                        Text(error, color = colors.error, style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = {
                            if (audio == null) activity.load(force = true, position = position)
                            else AudioPlayback.service?.retryAudio(position)
                        }) { Text("重试") }
                    }
                }
            }
            Column(Modifier.align(Alignment.TopCenter).widthIn(max = 900.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .heightIn(min = viewportHeight).padding(top = 4.dp, bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    IconButton(onClick = activity::minimizeAudio, enabled = canMinimize, colors = controlColors) {
                        Icon(Icons.Outlined.KeyboardArrowDown, "收起播放器", Modifier.size(28.dp))
                    }
                    IconButton(onClick = activity::closeAudio, colors = controlColors) {
                        Icon(Icons.Outlined.Close, "停止播放并关闭")
                    }
                }
                if (sideBySide) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    MusicArtwork(side, accent)
                    Box(Modifier.weight(1f)) { controls() }
                } else {
                    MusicArtwork(side, accent)
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(top = 24.dp)) { controls() }
                }
            }
            if (queue) CloudSheet(close = { queue = false }, scroll = false, maxHeight = viewportHeight * 0.60f,
                header = { SheetHeading("播放队列") }) { dismiss ->
                if (entries.isEmpty()) Text("播放队列为空", Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall)
                else LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false),
                    state = rememberLazyListState(initialFirstVisibleItemIndex = entries.indexOfFirst { it.path == file.path }.coerceAtLeast(0))) {
                    itemsIndexed(entries, key = { _, item -> item.path }) { _, entry ->
                        val current = entry.path == file.path
                        Row(Modifier.fillMaxWidth().background(
                            if (current) colors.secondaryContainer else colors.surface, MaterialTheme.shapes.small),
                            verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f).clickable(enabled = canChangeTrack, role = Role.Button) {
                                dismiss { if (!current) AudioPlayback.service?.playQueued(entry) }
                            }.semantics { selected = current }.heightIn(min = 36.dp).padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(if (current) Icons.Outlined.Equalizer else Icons.Outlined.MusicNote, null,
                                    Modifier.size(17.dp), tint = accent)
                                Text(entry.name.substringBeforeLast('.').ifBlank { entry.name },
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            }
                            Box(Modifier.size(width = 44.dp, height = 36.dp)
                                .clickable(role = Role.Button, onClickLabel = "从队列移除 ${entry.name}") {
                                    AudioPlayback.queue?.let {
                                        AudioPlayback.publish(it.copy(removed = it.removed + entry.path))
                                    }
                                }, contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Close, null, Modifier.size(17.dp), tint = colors.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioProgressSpinner(ink: Color, background: Color, label: String) {
    val transition = rememberInfiniteTransition(label = "audio progress spinner")
    val phase by transition.animateFloat(0f, 12f,
        infiniteRepeatable(tween(840, easing = LinearEasing)), label = "audio progress spinner phase")
    Canvas(Modifier.size(18.dp).background(background, CircleShape).semantics { contentDescription = label }) {
        val tick = phase.toInt()
        for (index in 0 until 12) {
            rotate(index * 30f) {
                val alpha = 0.18f + 0.82f * ((index + 12 - tick) % 12) / 11f
                drawLine(ink.copy(alpha = alpha), Offset(center.x, size.height * 0.09f),
                    Offset(center.x, size.height * 0.27f), strokeWidth = 1.4.dp.toPx(), cap = StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun MusicArtwork(side: Dp, accent: Color) {
    Box(Modifier.size(side).background(
        Brush.radialGradient(listOf(accent.copy(alpha = 0.18f), Color.Transparent))
    ), contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.AudioFile, null, Modifier.size(side * 0.46f), tint = accent)
    }
}
