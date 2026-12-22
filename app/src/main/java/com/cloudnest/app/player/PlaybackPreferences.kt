package com.cloudnest.app.player

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.content.edit
import com.cloudnest.app.data.DriveFile

internal enum class PlaybackSwitch(val default: Boolean) {
    Resume(true), VideoBackground(false), ResumeOnReturn(false), KeepScreenOnWhenPaused(true), AutoPip(false), ExactSeek(true),
    PreferHardwareVideoDecoding(true),
    BrightnessGesture(true), VolumeGesture(true), HoldSpeedGesture(true),
    ShowSkip(true), ShowEpisodes(true), ShowZoom(true), ShowRotation(true), ShowPip(true), ShowChapters(true), ShowSpeed(true),
    OsdClock(false), OsdSpeed(false), OsdElapsed(false), OsdBattery(false), OsdBackground(true), OsdLandscapeOnly(false),
}

internal enum class PlaybackChoice(val default: Int) {
    RewindSeconds(10), ForwardSeconds(10), AutoHideSeconds(4), Orientation(0), TimeDisplay(0), HoldSpeed(200), OsdSize(12),
}

internal class PlaybackPreferences(context: Context) {
    private val settings = context.getSharedPreferences("playback_settings", Context.MODE_PRIVATE)
    private val positions = context.getSharedPreferences("playback_positions", Context.MODE_PRIVATE)
    private val switches = mutableStateMapOf<PlaybackSwitch, Boolean>()
    private val choices = mutableStateMapOf<PlaybackChoice, Int>()

    operator fun get(option: PlaybackSwitch): Boolean = switches[option] ?: settings.getBoolean(option.name, option.default)
    operator fun get(option: PlaybackChoice): Int = choices[option] ?: settings.getInt(option.name, option.default)

    operator fun set(option: PlaybackSwitch, value: Boolean) {
        settings.edit { putBoolean(option.name, value) }
        switches[option] = value
    }

    operator fun set(option: PlaybackChoice, value: Int) {
        settings.edit { putInt(option.name, value) }
        choices[option] = value
    }

    fun resume(account: String, file: DriveFile): Long = if (this[PlaybackSwitch.Resume]) {
        positions.getLong(positionKey(account, file), 0L)
    } else 0L

    fun savePosition(account: String, file: DriveFile, position: Long, finished: Boolean) {
        if (!this[PlaybackSwitch.Resume]) return
        val key = positionKey(account, file)
        val recent = positions.getString("recent", "").orEmpty().lines().filter { it.isNotEmpty() && it != key }
        val retained = if (finished || position <= 0L) recent else listOf(key) + recent
        positions.edit {
            if (finished || position <= 0L) remove(key) else putLong(key, position)
            retained.drop(100).forEach { remove(it) }
            putString("recent", retained.take(100).joinToString("\n"))
        }
    }

    private fun positionKey(account: String, file: DriveFile): String {
        val identity = if (file.id == 0L) "path-${file.path.hashCode()}" else file.id.toString()
        return "$account:$identity:${file.modified}"
    }
}
