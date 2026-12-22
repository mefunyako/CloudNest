package com.cloudnest.app.player

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.graphics.Rect
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.cloudnest.app.R
import com.cloudnest.app.data.FileKind
import com.cloudnest.app.ui.CloudDialog
import com.cloudnest.app.ui.CloudMenu
import com.cloudnest.app.ui.CloudMotion
import com.cloudnest.app.ui.CloudTheme
import com.cloudnest.app.ui.CompactMenuItem
import com.cloudnest.app.ui.LoadingSpinner
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private fun Modifier.edgeMotion(progress: State<Float>, horizontal: Boolean, direction: Int): Modifier = graphicsLayer {
    val distance = (1f - progress.value) * direction
    alpha = progress.value
    if (horizontal) translationX = size.width * distance else translationY = size.height * distance
}

@OptIn(UnstableApi::class)
@Composable
internal fun PlayerScreen(activity: PlayerActivity) {
    val player = activity.controller
    val isVideo = activity.file.kind == FileKind.Video
    val isAudio = activity.file.kind == FileKind.Audio
    val prefs = activity.prefs
    val rewindSeconds = prefs[PlaybackChoice.RewindSeconds]
    val forwardSeconds = prefs[PlaybackChoice.ForwardSeconds]
    val hideSeconds = prefs[PlaybackChoice.AutoHideSeconds]
    val holdSpeed = prefs[PlaybackChoice.HoldSpeed] / 100f
    val brightnessGesture = prefs[PlaybackSwitch.BrightnessGesture]
    val volumeGesture = prefs[PlaybackSwitch.VolumeGesture]
    val holdGesture = prefs[PlaybackSwitch.HoldSpeedGesture]
    var locked by rememberSaveable { mutableStateOf(false) }
    var visible by rememberSaveable { mutableStateOf(true) }
    var info by rememberSaveable { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    var decoderOptions by rememberSaveable { mutableStateOf(false) }
    var episodesOpen by remember { mutableStateOf(false) }
    var chaptersOpen by remember(activity.file.path, activity.pip) { mutableStateOf(false) }
    val showChrome = visible && !episodesOpen
    val chromeTransition = updateTransition(showChrome, label = "Playback controls")
    val chromeProgress = chromeTransition.animateFloat(
        transitionSpec = { CloudMotion.tween(CloudMotion.section) }, label = "Control visibility",
    ) { shown -> if (shown) 1f else 0f }
    var rateMenu by remember { mutableStateOf(false) }
    var trackMenu by remember { mutableStateOf<Int?>(null) }
    var zoomed by rememberSaveable { mutableStateOf(false) }
    var state by remember(player) { mutableIntStateOf(player?.playbackState ?: Player.STATE_IDLE) }
    var playing by remember(player) { mutableStateOf(player?.isPlaying == true) }
    var duration by remember(player) { mutableLongStateOf(player?.duration?.coerceAtLeast(0) ?: 0L) }
    var position by remember(player) { mutableLongStateOf(player?.currentPosition?.coerceAtLeast(0) ?: 0L) }
    var speed by remember(player) { mutableFloatStateOf(player?.playbackParameters?.speed ?: 1f) }
    var tracks by remember(player) { mutableStateOf(player?.currentTracks ?: Tracks.EMPTY) }
    var metadata by remember(player) { mutableStateOf(player?.mediaMetadata) }
    var firstFrame by remember(player) { mutableStateOf(false) }
    var streamedChapters by remember(player) { mutableStateOf(emptyList<PlaybackChapter>()) }
    var containerChapters by remember(activity.file.path) { mutableStateOf<List<PlaybackChapter>?>(null) }
    val embeddedChapters = remember(tracks, chaptersOpen) {
        if (!chaptersOpen) emptyList() else tracks.groups.flatMap { group ->
            (0 until group.length).flatMap { group.getTrackFormat(it).metadata?.playbackChapters().orEmpty() }
        }
    }
    val chapters = remember(embeddedChapters, streamedChapters, containerChapters, duration) {
        (embeddedChapters + streamedChapters + containerChapters.orEmpty()).filter { duration <= 0L || it.positionMs < duration }
            .distinctBy(PlaybackChapter::positionMs).sortedBy(PlaybackChapter::positionMs)
    }
    val checkingChapters = chaptersOpen && !activity.loading && chapters.isEmpty() && containerChapters == null
    LaunchedEffect(checkingChapters, activity.file.path) {
        if (checkingChapters) containerChapters = activity.readChapters(activity.file)
    }
    var seek by remember(activity.file.path) { mutableStateOf<Float?>(null) }
    var size by remember(player) { mutableStateOf(player?.videoSize ?: VideoSize.UNKNOWN) }
    var activeMediaId by remember(player) { mutableStateOf(player?.currentMediaItem?.mediaId) }
    var playerError by remember(player) { mutableStateOf(player?.playerError) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var gestureActive by remember { mutableStateOf(false) }
    var activityTick by remember { mutableIntStateOf(0) }
    var surfaceBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val canSeek = duration > 0 && player?.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) == true
    val hasCurrentMedia = activeMediaId == activity.mediaId
    val videoAspect = if (isVideo && hasCurrentMedia && !activity.loading && activity.failure == null) {
        remember(size, tracks) { size.displayAspectRatio() ?: tracks.selectedVideoAspectRatio() }
    } else null
    val videoBounds = surfaceBounds?.let { bounds ->
        val ratio = size.displayAspectRatio() ?: (bounds.width / bounds.height.coerceAtLeast(1f)).coerceAtLeast(0.01f)
        val width = if (zoomed) bounds.width else minOf(bounds.width, bounds.height * ratio)
        val height = if (zoomed) bounds.height else minOf(bounds.height, bounds.width / ratio.coerceAtLeast(0.01f))
        Rect((bounds.center.x - width / 2).roundToInt(), (bounds.center.y - height / 2).roundToInt(),
            (bounds.center.x + width / 2).roundToInt(), (bounds.center.y + height / 2).roundToInt())
    }
    fun reveal() { visible = true; activityTick++ }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) {
                state = p.playbackState
                playing = p.isPlaying
                duration = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0
                speed = p.playbackParameters.speed
                tracks = p.currentTracks
                activeMediaId = p.currentMediaItem?.mediaId
                size = p.videoSize
                playerError = p.playerError
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                firstFrame = false
                streamedChapters = emptyList()
            }
            override fun onRenderedFirstFrame() {
                firstFrame = true
                activity.firstFrameRendered()
            }
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                metadata = mediaMetadata
            }
            override fun onMetadata(metadata: Metadata) {
                val entries = metadata.playbackChapters()
                if (entries.isNotEmpty()) streamedChapters = (streamedChapters + entries).distinctBy(PlaybackChapter::positionMs)
            }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    LaunchedEffect(player) {
        while (player != null) {
            position = player.currentPosition.coerceAtLeast(0)
            delay(250)
        }
    }
    LaunchedEffect(videoAspect, activity.orientation, activity.pip) {
        activity.applyOrientation(activity.orientation, videoAspect)
    }
    LaunchedEffect(isVideo, firstFrame, activity.audioOnly, state, activity.loading) {
        if (isVideo && !activity.loading && (firstFrame || activity.audioOnly && state == Player.STATE_READY)) {
            activity.loadEpisodes()
        }
    }
    LaunchedEffect(playing) { activity.updateScreenTimeout(playing) }
    LaunchedEffect(state) { if (state == Player.STATE_ENDED) reveal() }
    LaunchedEffect(size, videoBounds, playing, activity.pip, activity.audioOnly, activity.autoPip) {
        activity.updatePip(size, videoBounds, playing)
    }
    LaunchedEffect(visible, playing, info, options, episodesOpen, chaptersOpen, locked, gestureActive, activityTick,
        seek != null, rateMenu, trackMenu, hideSeconds, isAudio) {
        if (hideSeconds > 0 && !isAudio && visible && (playing || locked) && !info && !options && !gestureActive &&
            !episodesOpen && !chaptersOpen && seek == null && !rateMenu && trackMenu == null) {
            delay(hideSeconds * 1000L)
            visible = false
        }
    }
    LaunchedEffect(feedback, gestureActive) {
        if (feedback != null && !gestureActive) {
            delay(850)
            feedback = null
        }
    }
    val error = if (activity.loading) null else activity.failure ?: playerError?.let(::playbackError)
    if (isAudio) {
        val tags = remember(tracks) {
            tracks.groups.asSequence().filter { it.type == C.TRACK_TYPE_AUDIO }.firstNotNullOfOrNull { group ->
                (0 until group.length).firstNotNullOfOrNull { index ->
                    group.getTrackFormat(index).metadata?.takeIf { group.isTrackSelected(index) }
                }
            }?.let { MediaMetadata.Builder().populateFromMetadata(it).build() }
        }
        // The media session supplies the filename as a fallback. Prefer embedded song tags here.
        val song = remember(metadata, tags) { (metadata ?: MediaMetadata.EMPTY).buildUpon().populate(tags).build() }
        val audioError = if (activity.audioQueue == null) error else playerError?.let(::playbackError)
        MusicPlayer(activity, song, position, duration, playing, state, canSeek, audioError)
        return
    }
    val episodes = activity.episodes.orEmpty()
    val filePath = activity.file.path
    val episodeIndex = remember(episodes, filePath) { episodes.indexOfFirst { it.path == filePath } }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var initialDirectionResolved by rememberSaveable { mutableStateOf(false) }
    val waitingForDirection = isVideo && !initialDirectionResolved && activity.orientation == 0 &&
        !activity.audioOnly && activity.canSetPlaybackOrientation && error == null
    val orientationMatches = videoAspect?.let { (it > 1f) == landscape } == true
    val mediaReady = hasCurrentMedia && (firstFrame || state == Player.STATE_READY)
    LaunchedEffect(waitingForDirection, orientationMatches, videoAspect != null, mediaReady) {
        if (!waitingForDirection || orientationMatches) {
            initialDirectionResolved = true
        } else if (videoAspect != null || mediaReady) {
            // Allow playback on devices that decline rotation or when video dimensions are unavailable.
            delay(800)
            initialDirectionResolved = true
        }
    }
    val swipeSeekEnabled = isVideo && !activity.audioOnly && hasCurrentMedia && canSeek && !activity.loading && error == null
    fun closeEpisodes() { episodesOpen = false; reveal() }
    fun closeChapters() { chaptersOpen = false; reveal() }
    fun playEpisode(index: Int) {
        episodes.getOrNull(index)?.let(activity::playEpisode)
        closeEpisodes()
    }
    BackHandler(!activity.pip) {
        if (episodesOpen) closeEpisodes() else activity.closeVideo()
    }
    val onTap by rememberUpdatedState<() -> Unit> {
        if (episodesOpen) closeEpisodes() else if (locked) reveal() else if (visible) visible = false else reveal()
    }
    CloudTheme(dark = true) {
        val controls = MaterialTheme.colorScheme
        val panel = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
        val safe = Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
        Box(Modifier.fillMaxSize().clipToBounds()
            .background(if (isVideo && !activity.audioOnly || activity.pip) Color.Black else controls.background)) {
            if (isVideo && !activity.audioOnly) AndroidView(
                factory = { context ->
                    // AndroidView attaches the view. Set its layout parameters before returning it.
                    @SuppressLint("InflateParams")
                    val view = LayoutInflater.from(context).inflate(R.layout.playback_video, null) as PlayerView
                    view.apply {
                        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                        setKeepContentOnPlayerReset(false)
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    }
                },
                modifier = Modifier.fillMaxSize().onGloballyPositioned { coordinates ->
                    if (!activity.pip) surfaceBounds = coordinates.boundsInWindow()
                },
                onReset = { it.player = null },
                onRelease = { it.player = null },
                update = {
                    it.alpha = if (waitingForDirection) 0f else 1f
                    it.resizeMode = if (zoomed && !activity.pip) AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        else AspectRatioFrameLayout.RESIZE_MODE_FIT
                    if (it.player != player) it.player = player
                },
            ) else if (!activity.pip) {
                Column(Modifier.align(Alignment.Center).padding(30.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    Box(Modifier.size(96.dp).background(controls.primaryContainer, MaterialTheme.shapes.extraLarge),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Headphones, null, Modifier.size(50.dp), tint = controls.primary)
                    }
                    Text(activity.file.name, color = controls.onBackground, style = MaterialTheme.typography.titleLarge,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (activity.pip) return@Box
            if (waitingForDirection) {
                LoadingSpinner(Modifier.align(Alignment.Center).size(30.dp))
                Box(Modifier.align(Alignment.TopStart).then(safe).padding(start = 12.dp, top = 6.dp)) {
                    PlaybackButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", onClick = activity::closeVideo)
                }
                return@Box
            }
            Box(Modifier.fillMaxSize().pointerInput(player, filePath, locked, brightnessGesture, volumeGesture,
                holdGesture, holdSpeed, swipeSeekEnabled) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val origin = down.position
                    val left = origin.x < this.size.width / 2f
                    val verticalEnabled = if (left) brightnessGesture else volumeGesture
                    val height = this.size.height.coerceAtLeast(1).toFloat()
                    val width = this.size.width.coerceAtLeast(1).toFloat()
                    var vertical = false
                    var horizontal = false
                    var initial = 0f
                    var delta = Offset.Zero
                    var released = false
                    var held = false
                    val normalSpeed = player?.playbackParameters?.speed ?: 1f
                    try {
                        val result = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed || change.isConsumed) {
                                    released = !change.pressed && !change.isConsumed
                                    break
                                }
                                delta = change.position - origin
                                if (abs(delta.y) > viewConfiguration.touchSlop && abs(delta.y) > abs(delta.x)) {
                                    vertical = !locked && verticalEnabled
                                    if (vertical) {
                                        initial = if (left) activity.brightness() else activity.volume()
                                        change.consume()
                                    }
                                    break
                                }
                                if (abs(delta.x) > viewConfiguration.touchSlop) {
                                    horizontal = !locked && swipeSeekEnabled && duration > 0L
                                    if (horizontal) change.consume()
                                    break
                                }
                            }
                            true
                        }
                        if (released) onTap()
                        if (result == null && !locked && holdGesture &&
                            player?.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH) == true) {
                            held = true
                            gestureActive = true
                            player.setPlaybackSpeed(holdSpeed)
                            feedback = String.format(Locale.ROOT, "%.1f×", holdSpeed)
                        }
                        if (held || vertical || horizontal) {
                            gestureActive = true
                            val seekDuration = if (horizontal) duration else 0L
                            val seekStart = if (horizontal) (player?.currentPosition ?: position).coerceIn(0L, seekDuration)
                                else 0L
                            val seekSpan = minOf(seekDuration, 120_000L)
                            var target = seekStart
                            while (true) {
                                when {
                                    held -> {
                                        val speed = ((holdSpeed + delta.x / width * 4f) * 10f)
                                            .roundToInt().div(10f).coerceIn(0.5f, 4f)
                                        player?.setPlaybackSpeed(speed)
                                        feedback = String.format(Locale.ROOT, "%.1f×", speed)
                                    }
                                    vertical -> {
                                        val value = (initial - delta.y / height * 1.5f).coerceIn(0f, 1f)
                                        if (left) activity.setBrightness(value) else activity.setVolume(value)
                                        feedback = "${if (left) "亮度" else "音量"} ${(value * 100).roundToInt()}%"
                                    }
                                    horizontal -> {
                                        target = (seekStart + (delta.x / width * seekSpan).roundToLong()).coerceIn(0L, seekDuration)
                                        seek = (target.toDouble() / seekDuration).toFloat()
                                        feedback = "${clockText(target)} / ${clockText(seekDuration)}"
                                    }
                                }
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (change.isConsumed) break
                                if (!change.pressed) {
                                    released = true
                                    break
                                }
                                delta = change.position - origin
                                change.consume()
                            }
                            if (horizontal && released && target != seekStart) {
                                player?.seekTo(target)
                                position = target
                            }
                        }
                    } finally {
                        if (held) player?.setPlaybackSpeed(normalSpeed)
                        if (horizontal) {
                            seek = null
                            if (!released) feedback = null
                        }
                        if (held || vertical || horizontal) gestureActive = false
                    }
                }
            })

            if (error != null) {
                Surface(Modifier.align(Alignment.Center).padding(24.dp), shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.padding(20.dp).widthIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(error, style = MaterialTheme.typography.titleMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { activity.load(force = true, position = position) },
                                modifier = Modifier.heightIn(min = 48.dp)) { Text("重试") }
                            if (isVideo && player != null) {
                                TextButton(onClick = { decoderOptions = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text("视频解码")
                                }
                            }
                        }
                    }
                }
            } else if (activity.loading || state == Player.STATE_BUFFERING) {
                Surface(Modifier.align(Alignment.Center), shape = RoundedCornerShape(50), color = panel) {
                    LoadingSpinner(Modifier.padding(12.dp).size(32.dp))
                }
            }

            if (showChrome || chromeTransition.currentState || chromeTransition.isRunning) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val wide = maxWidth >= 540.dp && maxHeight >= 270.dp
                    val narrow = maxWidth < 360.dp
                    val useVideo = isVideo && !activity.audioOnly
                    val chapterMenuHeight = minOf(216.dp, maxHeight * 0.55f)
                    val topEdge = Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.64f), Color.Transparent))
                    val bottomEdge = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.77f)))
                    if (!locked) {
                        val gradientMotion = Modifier.graphicsLayer { alpha = chromeProgress.value }
                        Box(gradientMotion.align(Alignment.TopCenter).fillMaxWidth().height(96.dp).background(topEdge))
                        if (error == null) Box(gradientMotion.align(Alignment.BottomCenter).fillMaxWidth()
                            .height(if (wide) 118.dp else 168.dp).background(bottomEdge))
                    }

                    Box(Modifier.fillMaxSize().then(safe).padding(horizontal = if (narrow) 8.dp else 12.dp, vertical = 6.dp)) {
                        if (!locked) Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().edgeMotion(chromeProgress, false, -1),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(if (narrow) 0.dp else 3.dp)) {
                            PlaybackButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", onClick = activity::closeVideo)
                            if (wide || isVideo) Spacer(Modifier.weight(1f))
                            else Text(activity.file.name, Modifier.weight(1f).padding(horizontal = 4.dp),
                                color = Color.White, style = MaterialTheme.typography.titleSmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (useVideo && prefs[PlaybackSwitch.ShowPip] && activity.canPip && size.width > 0) {
                                PlaybackButton(Icons.Outlined.PictureInPictureAlt, "画中画") {
                                    activity.pictureInPicture(size, videoBounds)
                                }
                            }
                            if (useVideo && prefs[PlaybackSwitch.ShowZoom]) {
                                PlaybackButton(if (zoomed) Icons.Outlined.FitScreen else Icons.Outlined.Fullscreen,
                                    if (zoomed) "适应屏幕" else "填满屏幕") {
                                    zoomed = !zoomed
                                    reveal()
                                }
                            }
                            if (isVideo && prefs[PlaybackSwitch.ShowRotation]) PlaybackButton(Icons.Outlined.ScreenRotation, if (landscape) "切换为竖屏" else "切换为横屏") {
                                activity.rotateScreen()
                                reveal()
                            }
                            if (isVideo && prefs[PlaybackSwitch.ShowChapters]) PlaybackChapterMenu(
                                expanded = chaptersOpen, chapters = chapters, position = position,
                                loading = activity.loading || checkingChapters, canSeek = canSeek, maxHeight = chapterMenuHeight,
                                open = { chaptersOpen = true; reveal() }, close = ::closeChapters, select = { chapter ->
                                    player?.seekTo(chapter.positionMs)
                                    closeChapters()
                                })
                            Box {
                                PlaybackButton(Icons.Outlined.MoreHoriz, "播放选项") { options = true; reveal() }
                                CloudMenu(options, { options = false }) {
                                    CompactMenuItem("后台播放", onClick = { activity.toggleBackground(); options = false },
                                        enabled = !activity.audioOnly,
                                        trailing = { if (activity.background) Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) })
                                    if (isVideo) {
                                        val decoderLabel = videoDecoderLabel(prefs[PlaybackSwitch.PreferHardwareVideoDecoding])
                                        CompactMenuItem("视频解码 · $decoderLabel", modifier = Modifier.heightIn(min = 48.dp),
                                            enabled = !activity.loading && player != null,
                                            onClick = { options = false; decoderOptions = true })
                                        CompactMenuItem("仅音频", onClick = { activity.toggleAudio(); options = false },
                                            trailing = { if (activity.audioOnly) Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) })
                                        if (activity.canAutoPip) CompactMenuItem("自动画中画",
                                            enabled = !activity.audioOnly,
                                            onClick = { activity.toggleAutoPip(); options = false },
                                            trailing = { if (activity.autoPip) Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) })
                                    }
                                    CompactMenuItem(if (isVideo) "视频信息" else "音频信息",
                                        onClick = { info = true; options = false })
                                }
                            }
                        }

                        if (wide || locked || error != null) Box(Modifier
                            .align(if (wide || error != null) Alignment.CenterStart else Alignment.BottomStart)
                            .padding(bottom = if (!wide && error == null) 48.dp else 0.dp).edgeMotion(chromeProgress, true, -1)) {
                            PlaybackLock(locked) { locked = !locked; reveal() }
                        }

                        if (showChrome && !locked && error == null && !activity.loading && state != Player.STATE_BUFFERING) {
                            Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(if (wide) 24.dp else 18.dp)) {
                                if (prefs[PlaybackSwitch.ShowSkip]) PlaybackButton(Icons.Filled.FastRewind, "后退 $rewindSeconds 秒", enabled = canSeek,
                                    size = if (wide) 56.dp else 50.dp) {
                                    player?.seekTo((position - rewindSeconds * 1000L).coerceAtLeast(0))
                                    reveal()
                                }
                                PlaybackButton(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    if (playing) "暂停" else "播放", enabled = player != null, prominent = true, size = 68.dp) {
                                    if (playing) player?.pause() else {
                                        if (state == Player.STATE_ENDED) player?.seekTo(0)
                                        player?.play()
                                    }
                                    reveal()
                                }
                                if (prefs[PlaybackSwitch.ShowSkip]) PlaybackButton(Icons.Filled.FastForward, "前进 $forwardSeconds 秒", enabled = canSeek,
                                    size = if (wide) 56.dp else 50.dp) {
                                    player?.seekTo((position + forwardSeconds * 1000L).coerceAtMost(duration))
                                    reveal()
                                }
                            }
                        }

                        val canChangeRate = prefs[PlaybackSwitch.ShowSpeed] &&
                            player?.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH) == true
                        fun setRate(value: Float) {
                            player?.setPlaybackSpeed(value.coerceIn(0.5f, 3f))
                            reveal()
                        }
                        if (wide && !locked && error == null && canChangeRate) Column(
                            Modifier.align(Alignment.CenterEnd).edgeMotion(chromeProgress, true, 1), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            PlaybackButton(Icons.Outlined.Remove, "降低播放速度", enabled = speed > 0.5f) { setRate(speed - 0.25f) }
                            PlaybackRate(speed, rateMenu, { rateMenu = it; reveal() }, ::setRate)
                            PlaybackButton(Icons.Outlined.Add, "提高播放速度", enabled = speed < 3f) { setRate(speed + 0.25f) }
                        }

                        if (!locked && error == null) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().edgeMotion(chromeProgress, false, 1)) {
                            if (!wide) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                PlaybackLock(locked) { locked = true; reveal() }
                                Spacer(Modifier.weight(1f))
                                if (canChangeRate) PlaybackRate(speed, rateMenu, { rateMenu = it; reveal() }, ::setRate)
                            }
                            if (wide || isVideo) Row(verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (isVideo && prefs[PlaybackSwitch.ShowEpisodes]) {
                                    PlaybackButton(Icons.Filled.SkipPrevious, "上一集",
                                        enabled = !activity.loading && episodeIndex > 0) { playEpisode(episodeIndex - 1) }
                                    PlaybackButton(Icons.Filled.SkipNext, "下一集",
                                        enabled = !activity.loading && episodeIndex in 0 until episodes.lastIndex) {
                                        playEpisode(episodeIndex + 1)
                                    }
                                }
                                if (isVideo) TextButton(onClick = { activity.loadEpisodes(); episodesOpen = true; reveal() },
                                    modifier = Modifier.weight(1f, fill = false).heightIn(min = 48.dp),
                                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                                    contentPadding = PaddingValues(horizontal = 6.dp),
                                ) {
                                    Text(activity.file.name, Modifier.weight(1f, fill = false), maxLines = 1,
                                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                                    Icon(Icons.Outlined.ChevronRight, "选集", Modifier.size(18.dp))
                                } else Text(activity.file.name, Modifier.padding(start = 5.dp), color = Color.White,
                                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!activity.loading && duration > 0) PlaybackTimeline(position, duration, seek,
                                    modifier = Modifier.weight(1f), enabled = canSeek,
                                    showRemaining = prefs[PlaybackChoice.TimeDisplay] == 1,
                                    onSeek = { seek = it; reveal() },
                                    onSeekFinished = {
                                        seek?.let { player?.seekTo((it * duration).toLong()) }
                                        seek = null
                                        reveal()
                                    })
                                else Spacer(Modifier.weight(1f))
                                PlaybackTracks(player, tracks, trackMenu) { trackMenu = it; reveal() }
                            }
                        }
                    }
                }
            }
            if (isVideo && !activity.audioOnly && error == null && feedback == null) PlaybackOsd(prefs, position, speed, landscape,
                Modifier.align(Alignment.TopEnd).then(safe).padding(start = 12.dp, end = 12.dp, top = 60.dp))
            feedback?.let { Text(it, Modifier.align(Alignment.TopCenter).then(safe).padding(top = 65.dp)
                .background(panel, RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 9.dp),
                color = controls.onSurface, fontWeight = FontWeight.Medium) }
            BoxWithConstraints(Modifier.fillMaxSize().then(safe)) {
                val panelSize = Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(minOf(320.dp, maxWidth * .86f))
                PlaybackSidePanel(episodesOpen, "选集",
                    remember(episodes) { episodes.map { PlaybackListItem(it.path, it.name) } }, episodeIndex, panelSize,
                    empty = when {
                        activity.episodeLoadFailed -> "暂时无法加载同目录视频"
                        activity.episodes == null -> "正在加载同目录视频…"
                        else -> null
                    }, retry = if (activity.episodeLoadFailed) activity::loadEpisodes else null,
                    enabled = !activity.loading, close = ::closeEpisodes, select = ::playEpisode)
            }
        }
        if (decoderOptions && isVideo && !activity.pip) {
            VideoDecoderDialog(prefs[PlaybackSwitch.PreferHardwareVideoDecoding], close = { decoderOptions = false },
                select = activity::selectVideoDecoder)
        }
        if (info) {
            val formats = player?.currentTracks?.groups.orEmpty().flatMap { group ->
                (0 until group.length).filter(group::isTrackSelected).map(group::getTrackFormat)
            }
            val video = formats.firstOrNull { it.sampleMimeType?.startsWith("video/") == true }
            val audio = formats.firstOrNull { it.sampleMimeType?.startsWith("audio/") == true }
            CloudDialog(onDismissRequest = { info = false }, title = { Text(if (isVideo) "视频信息" else "音频信息") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(activity.file.name, fontWeight = FontWeight.Bold)
                        Text("大小  ${activity.displayBytes()}")
                        if (duration > 0) Text("时长  ${clockText(duration)}")
                        if (size.width > 0) Text("分辨率  ${size.width} × ${size.height}")
                        video?.sampleMimeType?.let { Text("视频编码  $it") }
                        video?.frameRate?.takeIf { it > 0 }?.let { Text("帧率  ${"%.2f".format(it)} fps") }
                        audio?.sampleMimeType?.let { Text("音频编码  $it") }
                        audio?.channelCount?.takeIf { it > 0 }?.let { Text("声道  $it") }
                        Text("片源  原始文件")
                    }
                }, confirmButton = { TextButton(onClick = { info = false }) { Text("关闭") } })
        }
    }
}

internal fun clockText(millis: Long): String {
    val seconds = millis / 1000
    return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
}

private fun playbackError(error: PlaybackException): String = when (error.errorCode) {
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "百度网盘拒绝了原始文件请求，请检查登录状态和文件权限"
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
        "网络连接中断，请重试"
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ->
        "设备暂不支持此媒体格式"
    else -> "暂时无法播放此文件（${error.errorCode}）"
}
