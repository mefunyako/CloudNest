package com.cloudnest.app.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import com.cloudnest.app.R
import com.cloudnest.app.player.PlaybackChoice
import com.cloudnest.app.player.PlaybackPreferences
import com.cloudnest.app.player.PlaybackSwitch

internal enum class SettingsPage(val title: Int) {
    Main(R.string.nav_settings), Appearance(R.string.appearance), Playback(R.string.playback_settings),
    Gestures(R.string.playback_gestures), PlaybackInterface(R.string.playback_interface),
    Osd(R.string.playback_osd), Controls(R.string.playback_custom_buttons);

    val parent: SettingsPage get() = when (this) {
        Osd, Controls -> PlaybackInterface
        else -> Main
    }
}

@Composable
internal fun PlaybackSettings(page: SettingsPage, prefs: PlaybackPreferences, enabled: Boolean,
    back: () -> Unit, open: (SettingsPage) -> Unit,
) {
    val context = LocalContext.current
    val supportsAutoPip = Build.VERSION.SDK_INT >= 31 &&
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    SettingsPageLayout(stringResource(page.title), back) {
        when (page) {
            SettingsPage.Playback -> {
                SettingsGroup(stringResource(R.string.playback_behavior)) {
                    // 按账号和文件版本记录上次位置，播完后下次从开头播放。
                    PlaybackToggle(stringResource(R.string.resume_playback), Icons.Outlined.History, SettingsIconColor.Blue, prefs, PlaybackSwitch.Resume, enabled)
                    SettingsDivider()
                    // 离开视频界面后继续播放，画中画仍由单独的设置控制。
                    PlaybackToggle(stringResource(R.string.video_background), Icons.Outlined.Headphones, SettingsIconColor.Purple,
                        prefs, PlaybackSwitch.VideoBackground, enabled)
                    SettingsDivider()
                    // 只恢复因切换到后台而暂停的播放，手动暂停保持原状。
                    PlaybackToggle(stringResource(R.string.resume_on_return), Icons.Outlined.PlayCircleOutline, SettingsIconColor.Green,
                        prefs, PlaybackSwitch.ResumeOnReturn, enabled)
                    SettingsDivider()
                    PlaybackToggle(stringResource(R.string.keep_screen_on_paused), Icons.Outlined.ScreenLockPortrait, SettingsIconColor.Orange,
                        prefs, PlaybackSwitch.KeepScreenOnWhenPaused, enabled)
                }
                SettingsGroup(stringResource(R.string.video)) {
                    // 系统允许画中画且视频已开始播放时，离开应用可自动进入画中画。
                    PlaybackToggle(stringResource(R.string.auto_picture_in_picture), Icons.Outlined.PictureInPictureAlt, SettingsIconColor.Blue,
                        prefs, PlaybackSwitch.AutoPip, enabled && supportsAutoPip)
                    SettingsDivider()
                    // 精准定位会从前一个同步帧解码至目标位置，可能增加等待时间。
                    PlaybackToggle(stringResource(R.string.exact_seek), Icons.Outlined.MyLocation, SettingsIconColor.Green,
                        prefs, PlaybackSwitch.ExactSeek, enabled)
                }
                SettingsGroup(stringResource(R.string.skip_controls)) {
                    PlaybackOptions(stringResource(R.string.rewind_time), Icons.Outlined.FastRewind, SettingsIconColor.Orange, prefs,
                        PlaybackChoice.RewindSeconds, listOf(5, 10, 15, 30), enabled) { stringResource(R.string.seconds, it) }
                    SettingsDivider()
                    PlaybackOptions(stringResource(R.string.forward_time), Icons.Outlined.FastForward, SettingsIconColor.Orange, prefs,
                        PlaybackChoice.ForwardSeconds, listOf(5, 10, 15, 30), enabled) { stringResource(R.string.seconds, it) }
                }
            }
            SettingsPage.Gestures -> {
                SettingsGroup(stringResource(R.string.vertical_swipe)) {
                    PlaybackToggle(stringResource(R.string.left_swipe_brightness), Icons.Outlined.BrightnessMedium, SettingsIconColor.Orange,
                        prefs, PlaybackSwitch.BrightnessGesture, enabled)
                    SettingsDivider()
                    PlaybackToggle(stringResource(R.string.right_swipe_volume), Icons.AutoMirrored.Outlined.VolumeUp, SettingsIconColor.Blue,
                        prefs, PlaybackSwitch.VolumeGesture, enabled)
                }
                SettingsGroup(stringResource(R.string.variable_speed)) {
                    // 长按期间临时变速，继续横向拖动可调节倍率，松手恢复。
                    PlaybackToggle(stringResource(R.string.hold_speed), Icons.Outlined.Speed, SettingsIconColor.Purple,
                        prefs, PlaybackSwitch.HoldSpeedGesture, enabled)
                    SettingsDivider()
                    PlaybackOptions(stringResource(R.string.hold_start_speed), Icons.Outlined.FastForward, SettingsIconColor.Purple, prefs,
                        PlaybackChoice.HoldSpeed, listOf(100, 150, 200, 250, 300), enabled && prefs[PlaybackSwitch.HoldSpeedGesture]) {
                        "${it / 100f}×"
                    }
                }
            }
            SettingsPage.PlaybackInterface -> {
                SettingsGroup(stringResource(R.string.display)) {
                    SettingsLink(stringResource(R.string.playback_osd), Icons.Outlined.Info, SettingsIconColor.Blue, enabled = enabled) {
                        open(SettingsPage.Osd)
                    }
                    SettingsDivider()
                    SettingsLink(stringResource(R.string.playback_custom_buttons), Icons.Outlined.Gamepad, SettingsIconColor.Purple, enabled = enabled) {
                        open(SettingsPage.Controls)
                    }
                }
                SettingsGroup(stringResource(R.string.controls)) {
                    PlaybackOptions(stringResource(R.string.time_display), Icons.Outlined.Timer, SettingsIconColor.Blue, prefs,
                        PlaybackChoice.TimeDisplay, listOf(0, 1), enabled) { if (it == 0) stringResource(R.string.total_duration) else stringResource(R.string.remaining_time) }
                    SettingsDivider()
                    PlaybackOptions(stringResource(R.string.auto_hide), Icons.Outlined.Visibility, SettingsIconColor.Purple, prefs,
                        PlaybackChoice.AutoHideSeconds, listOf(3, 4, 5, 8, 0), enabled) {
                        if (it == 0) stringResource(R.string.keep_visible) else stringResource(R.string.seconds, it)
                    }
                }
                SettingsGroup(stringResource(R.string.orientation)) {
                    // 固定方向启动时应用。按视频取向优先用轨道尺寸，在定向后展示播放界面。
                    PlaybackOptions(stringResource(R.string.start_orientation), Icons.Outlined.ScreenRotation, SettingsIconColor.Green, prefs,
                        PlaybackChoice.Orientation, listOf(0, 1, 2), enabled) { listOf(stringResource(R.string.match_video), stringResource(R.string.portrait), stringResource(R.string.landscape))[it] }
                }
            }
            SettingsPage.Osd -> {
                SettingsGroup(stringResource(R.string.playback_osd)) {
                    PlaybackToggle(stringResource(R.string.system_clock), Icons.Outlined.AccessTime, SettingsIconColor.Blue, prefs, PlaybackSwitch.OsdClock, enabled)
                    SettingsDivider()
                    PlaybackToggle(stringResource(R.string.playback_speed), Icons.Outlined.Speed, SettingsIconColor.Purple, prefs, PlaybackSwitch.OsdSpeed, enabled)
                    SettingsDivider()
                    PlaybackToggle(stringResource(R.string.playback_time), Icons.Outlined.Timer, SettingsIconColor.Orange, prefs, PlaybackSwitch.OsdElapsed, enabled)
                    SettingsDivider()
                    PlaybackToggle(stringResource(R.string.battery_level), Icons.Outlined.BatteryStd, SettingsIconColor.Green, prefs, PlaybackSwitch.OsdBattery, enabled)
                }
                SettingsGroup(stringResource(R.string.osd_display_style)) {
                    PlaybackToggle(stringResource(R.string.text_background), Icons.Outlined.FormatColorText, SettingsIconColor.Blue,
                        prefs, PlaybackSwitch.OsdBackground, enabled)
                    SettingsDivider()
                    PlaybackOptions(stringResource(R.string.text_size), Icons.Outlined.FormatSize, SettingsIconColor.Purple, prefs,
                        PlaybackChoice.OsdSize, listOf(11, 12, 14), enabled) { if (it == 11) stringResource(R.string.size_small) else if (it == 12) stringResource(R.string.size_medium) else stringResource(R.string.size_large) }
                    SettingsDivider()
                    PlaybackToggle(stringResource(R.string.landscape_only), Icons.Outlined.ScreenRotation, SettingsIconColor.Green,
                        prefs, PlaybackSwitch.OsdLandscapeOnly, enabled)
                }
            }
            SettingsPage.Controls -> SettingsGroup(stringResource(R.string.video_buttons)) {
                PlaybackToggle(stringResource(R.string.skip_controls), Icons.Outlined.FastForward, SettingsIconColor.Orange, prefs, PlaybackSwitch.ShowSkip, enabled)
                SettingsDivider()
                PlaybackToggle(stringResource(R.string.previous_next), Icons.Outlined.SkipNext, SettingsIconColor.Blue, prefs, PlaybackSwitch.ShowEpisodes, enabled)
                SettingsDivider()
                PlaybackToggle(stringResource(R.string.video_zoom), Icons.Outlined.Fullscreen, SettingsIconColor.Purple, prefs, PlaybackSwitch.ShowZoom, enabled)
                SettingsDivider()
                PlaybackToggle(stringResource(R.string.switch_orientation), Icons.Outlined.ScreenRotation, SettingsIconColor.Green, prefs, PlaybackSwitch.ShowRotation, enabled)
                SettingsDivider()
                PlaybackToggle(stringResource(R.string.picture_in_picture), Icons.Outlined.PictureInPictureAlt, SettingsIconColor.Blue, prefs, PlaybackSwitch.ShowPip, enabled)
                SettingsDivider()
                PlaybackToggle(stringResource(R.string.choose_chapter), Icons.Outlined.Bookmarks, SettingsIconColor.Orange, prefs, PlaybackSwitch.ShowChapters, enabled)
                SettingsDivider()
                PlaybackToggle(stringResource(R.string.change_speed), Icons.Outlined.Speed, SettingsIconColor.Purple, prefs, PlaybackSwitch.ShowSpeed, enabled)
            }
            SettingsPage.Main, SettingsPage.Appearance -> Unit
        }
    }
}

@Composable
private fun PlaybackToggle(title: String, icon: ImageVector, color: SettingsIconColor, prefs: PlaybackPreferences,
    option: PlaybackSwitch, enabled: Boolean,
) {
    SettingsSwitch(title, icon, color, prefs[option], enabled) { prefs[option] = it }
}

@Composable
private fun PlaybackOptions(title: String, icon: ImageVector, color: SettingsIconColor, prefs: PlaybackPreferences,
    option: PlaybackChoice, values: List<Int>, enabled: Boolean, label: @Composable (Int) -> String,
) {
    SettingsChoice(title, icon, color, values.map { label(it) }, values.indexOf(prefs[option]), enabled) {
        prefs[option] = values[it]
    }
}
