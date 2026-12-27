package com.cloudnest.app.player

import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.icu.text.Collator
import android.icu.text.RuleBasedCollator
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.FileKind
import com.cloudnest.app.data.parentPath
import com.cloudnest.app.CloudServices
import com.cloudnest.app.Appearance
import com.cloudnest.app.requestAppNotifications
import com.cloudnest.app.ui.formatByteSize
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    internal var controller by mutableStateOf<MediaController?>(null)
        private set
    internal var failure by mutableStateOf<String?>(null)
        private set
    internal var loading by mutableStateOf(true)
        private set
    internal var pip by mutableStateOf(false)
        private set
    internal var background by mutableStateOf(false)
        private set
    internal var audioOnly by mutableStateOf(false)
        private set
    internal var orientation by mutableIntStateOf(0)
        private set
    internal var autoPip by mutableStateOf(false)
        private set
    internal var episodes by mutableStateOf<List<DriveFile>?>(null)
        private set
    internal var episodeLoadFailed by mutableStateOf(false)
        private set
    internal val prefs by lazy { CloudServices.get(this).playback }
    internal val appearance by lazy {
        val name = getSharedPreferences("cloudnest_settings", MODE_PRIVATE).getString("appearance", null)
        Appearance.entries.firstOrNull { it.name == name } ?: Appearance.Automatic
    }
    private var currentFile by mutableStateOf<DriveFile?>(null)
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) AudioPlayback.service?.refreshLiveUpdate()
    }
    internal val file: DriveFile get() = checkNotNull(currentFile)
    private lateinit var args: Bundle
    private lateinit var connection: ListenableFuture<MediaController>
    private var episodeLoad: Job? = null
    private var loadId = 0
    private var autoPipApplied = false
    private var resumeOnReturn = false
    private var musicBarsDark: Boolean? = null
    private var diagnostics: PlaybackDiagnostics? = null
    private val account get() = args.getString("account").orEmpty()
    internal val mediaId get() = file.playbackMediaId(account)
    internal val audioQueue get() = AudioPlayback.queue?.takeIf { it.account == account }
    internal val canSetPlaybackOrientation get() =
        !pip && !isInPictureInPictureMode && !isInMultiWindowMode && !isFinishing && !isDestroyed
    private val main by lazy { ContextCompat.getMainExecutor(this) }
    private val audio by lazy { getSystemService(AudioManager::class.java) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        args = savedInstanceState?.getBundle("file") ?: intent.getBundleExtra("file") ?: run { finish(); return }
        currentFile = args.playbackFile()
        diagnostics = PlaybackDiagnostics.start(this)
        orientation = savedInstanceState?.getInt("orientation") ?: prefs[PlaybackChoice.Orientation]
        background = savedInstanceState?.getBoolean("background") ?: prefs[PlaybackSwitch.VideoBackground]
        audioOnly = savedInstanceState?.getBoolean("audioOnly") ?: (file.kind == FileKind.Audio)
        autoPip = savedInstanceState?.getBoolean("autoPip") ?: prefs[PlaybackSwitch.AutoPip]
        if (file.kind == FileKind.Audio) background = true
        pip = isInPictureInPictureMode
        applyOrientation(orientation)
        enableEdgeToEdge()
        updateScreenTimeout(false)
        volumeControlStream = AudioManager.STREAM_MUSIC
        immersive()
        connection = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
        connection.addListener({
            if (isFinishing || isDestroyed) return@addListener
            try {
                controller = connection.get()
                val queue = audioQueue
                if (file.kind == FileKind.Audio && queue != null &&
                    (intent.getBooleanExtra("fromPlayback", false) || savedInstanceState != null)) {
                    AudioPlayback.publish(queue.copy(minimized = false))
                    loading = false
                    return@addListener
                }
                val restart = savedInstanceState == null && !intent.getBooleanExtra("fromPlayback", false) &&
                    !prefs[PlaybackSwitch.Resume]
                val start = if (savedInstanceState?.containsKey("position") == true) savedInstanceState.getLong("position")
                    else prefs.resume(account, file)
                load(restart, start)
            } catch (_: Exception) {
                failure = "无法连接播放服务"
                loading = false
            }
        }, main)
        setContent { PlayerScreen(this) }
    }

    internal fun load(force: Boolean, position: Long, playVideo: Boolean = true) {
        val player = controller ?: return
        val request = ++loadId
        loading = true
        failure = null
        diagnostics?.mark("请求播放片源")
        val command = file.toPlaybackArgs(account).apply {
            putBoolean("force", force)
            putLong("position", position)
        }
        val result = player.sendCustomCommand(SessionCommand(LOAD_MEDIA, Bundle.EMPTY), command)
        result.addListener({
            if (request != loadId || isDestroyed || isFinishing) return@addListener
            loading = false
            try {
                val response = result.get()
                if (response.resultCode != SessionResult.RESULT_SUCCESS) {
                    failure = response.extras.getString("message") ?: "百度网盘未返回可播放的媒体"
                } else {
                    diagnostics?.mark("片源已返回，准备解码")
                    val existing = response.extras.getBoolean("existing")
                    if (existing) {
                        audioOnly = response.extras.getBoolean("audioOnly") || file.kind == FileKind.Audio
                        if (audioOnly || intent.getBooleanExtra("fromPlayback", false)) background = true
                    }
                    applyAudioTrack(player)
                    val fromNotification = intent.getBooleanExtra("fromPlayback", false)
                    if (existing && !fromNotification && player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
                    if (playVideo && file.kind != FileKind.Audio && (!existing || !fromNotification) &&
                        (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || background || pip)) {
                        player.play()
                    }
                }
            } catch (_: Exception) {
                failure = "无法打开媒体"
            }
        }, main)
    }

    internal fun selectVideoDecoder(preferHardware: Boolean) {
        val player = controller ?: return
        if (loading || prefs[PlaybackSwitch.PreferHardwareVideoDecoding] == preferHardware) return
        prefs[PlaybackSwitch.PreferHardwareVideoDecoding] = preferHardware
        val position = if (player.currentMediaItem?.mediaId == mediaId) player.currentPosition.coerceAtLeast(0)
            else prefs.resume(account, file)
        load(force = true, position = position, playVideo = player.playWhenReady || player.playerError != null || failure != null)
    }

    internal fun firstFrameRendered() {
        diagnostics?.mark("已渲染视频首帧")
    }

    internal fun loadEpisodes() {
        if (episodes != null || episodeLoad?.isActive == true) return
        val opened = file
        val directory = parentPath(opened.path)
        episodeLoadFailed = false
        episodeLoad = lifecycleScope.launch {
            try {
                val api = CloudServices.get(this@PlayerActivity).api
                val session = api.active(account)
                val media = linkedMapOf<String, DriveFile>()
                var page = 1
                do {
                    val listing = api.list(session, directory, page++, order = "name", desc = false)
                    for (entry in listing.files) {
                        if (entry.directory) continue
                        if (entry.kind == opened.kind) media[entry.path] = entry
                    }
                } while (listing.more)
                media.putIfAbsent(opened.path, opened)
                val names = Collator.getInstance() as RuleBasedCollator
                names.setNumericCollation(true)
                episodes = media.values.sortedWith { left, right -> names.compare(left.name, right.name) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                episodeLoadFailed = true
            }
        }
    }

    internal fun playEpisode(episode: DriveFile) {
        if (controller == null || loading || episode.path == file.path) return
        currentFile = episode
        load(force = false, position = 0)
    }

    internal fun minimizeAudio() {
        val queue = audioQueue?.takeUnless { it.loading || it.error != null } ?: return
        AudioPlayback.publish(queue.copy(minimized = true))
        finish()
    }

    internal fun closeAudio() {
        if (audioQueue != null) AudioPlayback.service?.stopAudio()
        finish()
    }

    internal fun closeVideo() {
        if (!pip && !isInPictureInPictureMode) {
            controller?.sendCustomCommand(SessionCommand(STOP_VIDEO, Bundle.EMPTY), Bundle.EMPTY)
            finish()
        }
    }

    internal suspend fun readChapters(file: DriveFile): List<PlaybackChapter> {
        if (file.bytes <= 0 || file.name.substringAfterLast('.').lowercase() !in
            setOf("mp4", "m4v", "mov", "mkv", "webm", "3gp")) return emptyList()
        return try {
            withTimeoutOrNull(8500) {
                withContext(Dispatchers.IO) {
                    val api = CloudServices.get(this@PlayerActivity).api
                    val session = api.active(account)
                    val source = api.downloadSource(file)
                    readContainerChapters(file.bytes) { position, limit ->
                        api.download(session, source, position, null) { response ->
                            val rangeStart = response.header("Content-Range")?.substringAfter("bytes ")?.substringBefore('-')?.toLongOrNull()
                            if (!response.isSuccessful || (response.code == 206 && rangeStart != position) ||
                                (position != 0L && response.code != 206)) return@download ByteArray(0)
                            val body = response.body
                            val input = body.byteStream()
                            val bytes = ByteArray(limit)
                            var total = 0
                            while (total < limit) {
                                val count = input.read(bytes, total, limit - total)
                                if (count <= 0) break
                                total += count
                            }
                            bytes.copyOf(total)
                        }
                    }
                }
            }.orEmpty()
        } catch (_: IOException) {
            emptyList()
        }
    }

    internal fun toggleAudio() {
        if (file.kind == FileKind.Audio) return
        audioOnly = !audioOnly
        if (audioOnly) {
            background = true
            if (Build.VERSION.SDK_INT >= 36) requestAppNotifications(notifications)
        }
        controller?.let(::applyAudioTrack)
    }

    internal fun toggleBackground() {
        if (!audioOnly) background = !background
    }

    private fun applyAudioTrack(player: Player) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, audioOnly).build()
    }

    internal fun rotateScreen() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        applyOrientation(if (landscape) 1 else 2)
    }

    internal fun applyOrientation(mode: Int, ratio: Float? = null) {
        orientation = mode
        if (file.kind != FileKind.Video || !canSetPlaybackOrientation) return
        val request = when (mode) {
            1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            2 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ratio?.let {
                if (it > 1f) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            } ?: return
        }
        if (requestedOrientation != request) {
            try {
                diagnostics?.mark("切换屏幕方向")
                requestedOrientation = request
            } catch (e: IllegalStateException) {
                Log.w("CloudNestPlayer", "Screen orientation is unavailable", e)
            }
        }
    }

    internal val canPip: Boolean get() = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    internal val canAutoPip: Boolean get() = canPip && Build.VERSION.SDK_INT >= 31

    internal fun toggleAutoPip() { autoPip = !autoPip }

    private fun pipParams(size: VideoSize, source: Rect?, enterAutomatically: Boolean): PictureInPictureParams {
        val ratio = size.displayAspectRatio() ?: 16f / 9
        return PictureInPictureParams.Builder().apply {
            setAspectRatio(Rational((ratio * 1000).roundToInt().coerceIn(419, 2390), 1000))
            if (source != null && !source.isEmpty) setSourceRectHint(source)
            if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(enterAutomatically)
        }.build()
    }

    internal fun updatePip(size: VideoSize, source: Rect?, playing: Boolean) {
        if (!canAutoPip || pip || isInPictureInPictureMode || file.kind != FileKind.Video || isFinishing || isDestroyed) return
        val enabled = autoPip && playing && !audioOnly && size.displayAspectRatio() != null
        if (!enabled && !autoPipApplied) return
        try {
            setPictureInPictureParams(pipParams(size, source, enabled))
            autoPipApplied = enabled
        } catch (e: IllegalArgumentException) {
            Log.w("CloudNestPlayer", "Picture-in-picture rejected the video bounds", e)
        } catch (e: IllegalStateException) {
            Log.w("CloudNestPlayer", "Picture-in-picture is unavailable", e)
        }
    }

    internal fun pictureInPicture(size: VideoSize, source: Rect?) {
        if (!canPip || audioOnly || size.width <= 0 || size.height <= 0) return
        try {
            enterPictureInPictureMode(pipParams(size, source, false))
        } catch (e: RuntimeException) {
            Log.w("CloudNestPlayer", "Picture-in-picture is unavailable", e)
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pip = isInPictureInPictureMode
        if (!pip) immersive()
    }

    internal fun brightness(): Float = window.attributes.screenBrightness.takeIf { it >= 0f }
        ?: (android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128) / 255f)

    internal fun setBrightness(value: Float) {
        window.attributes = window.attributes.apply { screenBrightness = value.coerceIn(0.02f, 1f) }
    }

    internal fun volume(): Float = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
        audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

    internal fun setVolume(value: Float) {
        audio.setStreamVolume(AudioManager.STREAM_MUSIC,
            (value.coerceIn(0f, 1f) * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).roundToInt(), 0)
    }

    internal fun displayBytes(): String = formatByteSize(file.bytes, resources.configuration.locales[0])

    internal fun updateScreenTimeout(playing: Boolean) {
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (playing || prefs[PlaybackSwitch.KeepScreenOnWhenPaused]) window.addFlags(flag)
        else window.clearFlags(flag)
    }

    internal fun showMusicSystemBars(dark: Boolean) {
        if (musicBarsDark == dark) return
        musicBarsDark = dark
        immersive()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::args.isInitialized) immersive()
    }

    private fun immersive() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            val musicDark = musicBarsDark
            if (musicDark != null) {
                isAppearanceLightStatusBars = !musicDark
                isAppearanceLightNavigationBars = !musicDark
                show(WindowInsetsCompat.Type.systemBars())
                return
            }
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onStop() {
        super.onStop()
        if (!background && !pip && !isInPictureInPictureMode && !isChangingConfigurations) {
            val player = controller ?: return
            resumeOnReturn = !isFinishing && player.playWhenReady && prefs[PlaybackSwitch.ResumeOnReturn]
            player.pause()
        }
    }

    override fun onStart() {
        super.onStart()
        if (resumeOnReturn) {
            resumeOnReturn = false
            controller?.play()
        }
    }

    override fun onResume() {
        super.onResume()
        if (Build.VERSION.SDK_INT >= 36 && audioOnly) requestAppNotifications(notifications)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        currentFile?.let {
            val displayed = if (it.kind == FileKind.Audio) audioQueue?.file ?: it else it
            outState.putBundle("file", displayed.toPlaybackArgs(account))
        }
        outState.putInt("orientation", orientation)
        outState.putBoolean("background", background)
        outState.putBoolean("audioOnly", audioOnly)
        outState.putBoolean("autoPip", autoPip)
        if (!loading && failure == null) controller?.let { outState.putLong("position", it.currentPosition.coerceAtLeast(0L)) }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        diagnostics?.finish()
        if (::connection.isInitialized) MediaController.releaseFuture(connection)
        super.onDestroy()
    }

    companion object {
        internal fun intent(context: Context, file: DriveFile, account: String): Intent = Intent(context, PlayerActivity::class.java)
            .putExtra("file", file.toPlaybackArgs(account))
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}

internal fun VideoSize.displayAspectRatio(): Float? =
    if (width <= 0 || height <= 0) null
    else (width.toFloat() / height * pixelWidthHeightRatio).takeIf { it.isFinite() && it > 0f }
