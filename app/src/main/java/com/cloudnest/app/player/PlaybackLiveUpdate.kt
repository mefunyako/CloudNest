package com.cloudnest.app.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Bundle
import androidx.annotation.RequiresApi
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import com.cloudnest.app.AppLanguage
import com.cloudnest.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@RequiresApi(36)
internal class PlaybackLiveUpdate(
    private val context: Context,
    private val player: Player,
    scope: CoroutineScope,
    private val openPlayer: () -> PendingIntent?,
) : DefaultLifecycleObserver, Player.Listener {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val process = ProcessLifecycleOwner.get().lifecycle
    private var posted: Pair<String, String>? = null
    private val minimized = scope.launch {
        snapshotFlow { AudioPlayback.queue?.minimized == true }.collect { refresh() }
    }

    init {
        player.addListener(this)
        process.addObserver(this)
    }

    override fun onEvents(player: Player, events: Player.Events) = refresh()
    override fun onStart(owner: LifecycleOwner) = refresh()
    override fun onStop(owner: LifecycleOwner) = refresh()

    fun refresh() {
        val item = player.currentMediaItem
        val foreground = process.currentState.isAtLeast(Lifecycle.State.STARTED)
        val audio = player.mediaMetadata.mediaType == MediaMetadata.MEDIA_TYPE_MUSIC ||
            C.TRACK_TYPE_VIDEO in player.trackSelectionParameters.disabledTrackTypes
        val minimized = AudioPlayback.queue?.minimized == true
        if (item == null || !player.isPlaying || !audio || (foreground && !minimized) ||
            !manager.areNotificationsEnabled() || !manager.canPostPromotedNotifications()) {
            dismiss()
            return
        }
        val intent = openPlayer() ?: return
        val title = player.mediaMetadata.title?.toString()?.takeUnless(String::isBlank) ?: return
        val entry = item.mediaId to title
        if (posted == entry) return

        val labels = AppLanguage.localize(context)
        val playing = labels.getString(R.string.audio_activity_playing)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,
            labels.getString(R.string.audio_activity_channel), NotificationManager.IMPORTANCE_LOW))
        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_cloudnest_notification)
            .setContentTitle(title)
            .setContentText(playing)
            .setShortCriticalText(playing)
            .setContentIntent(intent)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .addExtras(Bundle().apply { putBoolean(REQUEST_PROMOTED_ONGOING, true) })
        val requested = builder.build()
        // The initial Android 16 release uses colorization to opt in to promotion.
        val notification = if (requested.hasPromotableCharacteristics()) requested else builder.setColorized(true).build()
        if (notification.hasPromotableCharacteristics()) {
            manager.notify(NOTIFICATION_ID, notification)
            posted = entry
        }
    }

    fun close() {
        minimized.cancel()
        process.removeObserver(this)
        player.removeListener(this)
        dismiss()
    }

    private fun dismiss() {
        if (posted == null) return
        manager.cancel(NOTIFICATION_ID)
        posted = null
    }

    companion object {
        private const val CHANNEL = "audio_live_update"
        private const val NOTIFICATION_ID = 105
        // Android 16 QPR1 reads this extra directly from the notification.
        private const val REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    }
}
