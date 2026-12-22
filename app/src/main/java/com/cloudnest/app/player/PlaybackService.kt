package com.cloudnest.app.player

import android.app.PendingIntent
import android.content.Context
import android.icu.text.Collator
import android.icu.text.RuleBasedCollator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.cloudnest.app.CloudServices
import com.cloudnest.app.data.DownloadSource
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.FileKind
import com.cloudnest.app.data.parentPath
import com.cloudnest.app.errorMessage
import com.cloudnest.app.transfer.pcsDownloadConnections
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

internal const val LOAD_MEDIA = "com.cloudnest.app.LOAD_MEDIA"
internal const val STOP_VIDEO = "com.cloudnest.app.STOP_VIDEO"

@OptIn(UnstableApi::class)
private val softwareAudioMimeTypes = setOf(MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC,
    MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_TRUEHD)

internal fun DriveFile.playbackMediaId(account: String): String = "$account:$id:$path"

internal fun DriveFile.toPlaybackArgs(account: String): Bundle = Bundle().apply {
    putLong("id", id)
    putString("path", path)
    putString("name", name)
    putLong("size", bytes)
    putLong("modified", modified)
    putString("account", account)
}

internal fun Bundle.playbackFile() = DriveFile(getLong("id"), getString("path").orEmpty(), getString("name").orEmpty(),
    false, getLong("size"), getLong("modified"), null)

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private data class Source(val account: String, val file: DriveFile, val mediaId: String)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pending: Job? = null
    private var locatePlaybackSource: Job? = null
    private var videoController: MediaSession.ControllerInfo? = null
    private var queueLoad: Job? = null
    private var session: MediaSession? = null
    private var liveUpdate: PlaybackLiveUpdate? = null
    private lateinit var player: ExoPlayer
    private var currentSource: Source? = null
    private val services by lazy { CloudServices.get(this) }
    @Volatile private var preferHardwareVideoDecoding = true

    override fun onCreate() {
        super.onCreate()
        AudioPlayback.service = this
        preferHardwareVideoDecoding = services.playback[PlaybackSwitch.PreferHardwareVideoDecoding]
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioRenderers(context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean, audioSink: AudioSink, eventHandler: Handler,
                eventListener: AudioRendererEventListener, out: ArrayList<Renderer>,
            ) {
                super.buildAudioRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
                    audioSink, eventHandler, eventListener, out)
                val softwareAudio = FfmpegAudioRenderer(eventHandler, eventListener, audioSink)
                val capabilities = softwareAudio.capabilities
                out.add(object : ForwardingRenderer(softwareAudio) {
                    private val audioCapabilities = object : RendererCapabilities by capabilities {
                        override fun supportsFormat(format: Format): Int =
                            if (format.sampleMimeType in softwareAudioMimeTypes) capabilities.supportsFormat(format)
                            else RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)
                    }

                    override fun getCapabilities(): RendererCapabilities = audioCapabilities
                })
            }
        }
            .setEnableDecoderFallback(true)
            .setMediaCodecSelector { mime, secure, tunneled ->
                val preferSoftware = MimeTypes.isVideo(mime) && !preferHardwareVideoDecoding
                MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneled).sortedByDescending {
                    if (preferSoftware) it.softwareOnly else it.hardwareAccelerated
                }
            }
        player = ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) savePosition()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState != Player.STATE_ENDED) return
                savePosition()
                val queue = AudioPlayback.queue ?: return
                if (queue.loading || !player.playWhenReady || currentSource?.file?.path != queue.file.path) return
                queue.adjacent(next = true)?.let { playQueued(it) }
            }
        })
        session = MediaSession.Builder(this, player).setCallback(object : MediaSession.Callback {
            override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                if (controller.packageName == packageName) {
                    result.setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                        .add(SessionCommand(LOAD_MEDIA, Bundle.EMPTY))
                        .add(SessionCommand(STOP_VIDEO, Bundle.EMPTY)).build())
                }
                return result.build()
            }

            override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, command: SessionCommand,
                args: Bundle): ListenableFuture<SessionResult> {
                if (controller.packageName != packageName) {
                    return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
                }
                if (command.customAction == STOP_VIDEO) {
                    if (videoController == controller) stopPlayback()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                if (command.customAction != LOAD_MEDIA) {
                    return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
                }
                val account = args.getString("account").orEmpty()
                val file = args.playbackFile()
                videoController = controller.takeIf { file.kind == FileKind.Video }
                if (file.kind == FileKind.Audio) openAudio(account, file) else clearAudio()
                return loadMedia(account, file, args.getBoolean("force"), args.getLong("position"),
                    autoPlay = file.kind == FileKind.Audio)
            }
        }).build()
        if (Build.VERSION.SDK_INT >= 36) {
            liveUpdate = PlaybackLiveUpdate(this, player, scope) { session?.sessionActivity }
        }
    }

    private fun loadMedia(account: String, file: DriveFile, force: Boolean, position: Long,
        autoPlay: Boolean = false,
    ): ListenableFuture<SessionResult> {
        val future = SettableFuture.create<SessionResult>()
        val mediaId = file.playbackMediaId(account)
        pending?.cancel()
        pending = scope.launch {
            try {
                player.setSeekParameters(if (services.playback[PlaybackSwitch.ExactSeek]) SeekParameters.EXACT
                    else SeekParameters.CLOSEST_SYNC)
                val preferHardware = services.playback[PlaybackSwitch.PreferHardwareVideoDecoding]
                val resetVideoDecoder = file.kind == FileKind.Video && preferHardware != preferHardwareVideoDecoding
                if (player.currentMediaItem?.mediaId == mediaId && !force && !resetVideoDecoder && player.playerError == null) {
                    finishAudioLoad(file)
                    if (autoPlay) {
                        if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
                        player.play()
                    }
                    future.set(SessionResult(SessionResult.RESULT_SUCCESS, Bundle().apply {
                        putBoolean("existing", true)
                        putBoolean("audioOnly", C.TRACK_TYPE_VIDEO in player.trackSelectionParameters.disabledTrackTypes)
                    }))
                    return@launch
                }
                savePosition()
                player.pause()
                val api = services.api
                val active = api.active(account)
                val original = api.downloadUrl(file)
                val originalUri = original.toString().toUri()
                val playlist = file.name.endsWith(".m3u8", ignoreCase = true)
                val placeholder = "https://pan.baidu.com/cloudnest-playback".toUri()
                val direct = api.mediaClient(active)
                locatePlaybackSource?.cancel()
                locatePlaybackSource = null
                val client = if (playlist || file.bytes <= 0) direct else {
                    val located = AtomicReference<DownloadSource?>().also { source ->
                        locatePlaybackSource = scope.launch { source.set(api.locateDownloadSource(active, file)) }
                    }
                    playbackHttpClient(direct, original, file.bytes, located, pcsDownloadConnections(file.bytes))
                }
                val upstream = OkHttpDataSource.Factory(client)
                val source = ResolvingDataSource.Factory(upstream) { request ->
                    if (request.uri == placeholder) request.withUri(originalUri) else request
                }
                val mediaType = if (file.kind == FileKind.Audio) MediaMetadata.MEDIA_TYPE_MUSIC else MediaMetadata.MEDIA_TYPE_VIDEO
                val item = MediaItem.Builder().setMediaId(mediaId).setUri(placeholder)
                    .setMimeType(MimeTypes.APPLICATION_M3U8.takeIf { playlist })
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(file.name).setMediaType(mediaType).build()).build()
                if (resetVideoDecoder) {
                    player.stop()
                    preferHardwareVideoDecoding = preferHardware
                }
                player.setMediaSource(DefaultMediaSourceFactory(source).createMediaSource(item), position)
                currentSource = Source(account, file, mediaId)
                session?.setSessionActivity(PendingIntent.getActivity(this@PlaybackService, mediaId.hashCode(),
                    PlayerActivity.intent(this@PlaybackService, file, account).putExtra("fromPlayback", true),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                player.prepare()
                finishAudioLoad(file)
                if (autoPlay) player.play()
                future.set(SessionResult(SessionResult.RESULT_SUCCESS))
            } catch (e: CancellationException) {
                future.cancel(false)
                throw e
            } catch (e: Exception) {
                val message = errorMessage(e)
                finishAudioLoad(file, message)
                future.set(SessionResult(SessionError.ERROR_UNKNOWN, Bundle().apply {
                    putString("message", message)
                }))
            }
        }
        return future
    }

    private fun openAudio(account: String, file: DriveFile) {
        val old = AudioPlayback.queue
        if (old != null && old.account == account && parentPath(old.file.path) == parentPath(file.path)) {
            val next = old.copy(file = file, loading = true, error = null, minimized = false, removed = old.removed - file.path)
            val present = next.files.any { it.path == file.path }
            AudioPlayback.publish(if (present) next else next.copy(
                files = sortTracks(next.files + file), shuffledOrder = next.shuffledOrder?.let { it + file }))
            return
        }
        clearAudio()
        AudioPlayback.publish(AudioQueue(account, file))
        val directory = parentPath(file.path)
        queueLoad = scope.launch {
            try {
                val api = services.api
                val active = api.active(account)
                val tracks = linkedMapOf(file.path to file)
                var page = 1
                do {
                    val listing = api.list(active, directory, page++, order = "name", desc = false)
                    for (entry in listing.files) if (entry.kind == FileKind.Audio) tracks[entry.path] = entry
                } while (listing.more)
                val queue = AudioPlayback.queue ?: return@launch
                tracks.putIfAbsent(queue.file.path, queue.file)
                val files = sortTracks(tracks.values)
                AudioPlayback.publish(queue.copy(files = files, shuffledOrder = queue.shuffledOrder?.let { queue.shuffle(files) }))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The current track can still play if the folder listing is unavailable.
            }
        }
    }

    private fun sortTracks(files: Collection<DriveFile>): List<DriveFile> {
        val names = Collator.getInstance() as RuleBasedCollator
        names.setNumericCollation(true)
        return files.sortedWith { left, right -> names.compare(left.name, right.name) }
    }

    private fun finishAudioLoad(file: DriveFile, error: String? = null) {
        if (file.kind != FileKind.Audio) return
        val queue = AudioPlayback.queue ?: return
        if (queue.file.path == file.path) AudioPlayback.publish(queue.copy(loading = false, error = error))
    }

    internal fun playQueued(file: DriveFile) {
        val queue = AudioPlayback.queue ?: return
        if (queue.loading || file.path in queue.removed || queue.files.none { it.path == file.path }) return
        AudioPlayback.publish(queue.copy(file = file, loading = true, error = null))
        loadMedia(queue.account, file, force = false, position = 0, autoPlay = true)
    }

    internal fun retryAudio(position: Long) {
        val queue = AudioPlayback.queue ?: return
        val start = if (currentSource?.file?.path == queue.file.path) position else 0L
        AudioPlayback.publish(queue.copy(loading = true, error = null))
        loadMedia(queue.account, queue.file, force = true, position = start, autoPlay = true)
    }

    internal fun stopAudio() {
        if (AudioPlayback.queue == null) return
        stopPlayback()
    }

    private fun stopPlayback() {
        pending?.cancel()
        pending = null
        locatePlaybackSource?.cancel()
        locatePlaybackSource = null
        videoController = null
        savePosition()
        currentSource = null
        clearAudio()
        player.pause()
        player.stop()
        player.clearMediaItems()
        session?.setSessionActivity(null)
        stopSelf()
    }

    private fun clearAudio() {
        queueLoad?.cancel()
        queueLoad = null
        AudioPlayback.publish(null)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    internal fun refreshLiveUpdate() {
        if (Build.VERSION.SDK_INT >= 36) liveUpdate?.refresh()
    }

    private fun savePosition() {
        val source = currentSource ?: return
        if (player.currentMediaItem?.mediaId != source.mediaId || player.duration <= 0L) return
        services.playback.savePosition(source.account, source.file, player.currentPosition,
            player.playbackState == Player.STATE_ENDED)
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 36) liveUpdate?.close()
        scope.cancel()
        if (AudioPlayback.service === this) {
            AudioPlayback.service = null
            clearAudio()
        }
        if (::player.isInitialized) savePosition()
        session?.release()
        session = null
        player.release()
        super.onDestroy()
    }
}
