package com.cloudnest.app.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.Composable
import com.cloudnest.app.R
import com.cloudnest.app.Appearance
import com.cloudnest.app.CloudModel

@Composable
internal fun AppearanceSettings(model: CloudModel, active: Boolean, back: () -> Unit) {
    SettingsPageLayout(stringResource(R.string.appearance), back) {
        SettingsGroup(stringResource(R.string.appearance_app)) {
            // 自动主题使用当前设备的明暗设置。
            SettingsChoice(stringResource(R.string.app_theme), Icons.Outlined.Palette, SettingsIconColor.Purple,
                Appearance.entries.map { stringResource(it.label) }, model.appearance.ordinal, active) {
                model.changeAppearance(Appearance.entries[it])
            }
        }
        SettingsGroup(stringResource(R.string.bottom_navigation)) {
            // 液态玻璃只影响底部导航材质，关闭时使用毛玻璃。
            SettingsSwitch(stringResource(R.string.liquid_glass), Icons.Outlined.BlurOn, SettingsIconColor.Blue,
                model.liquidNavigation, active, model::changeLiquidNavigation)
            SettingsDivider()
            // 隐藏名称时将图标置于导航按钮的垂直中心。
            SettingsSwitch(stringResource(R.string.show_nav_labels), Icons.AutoMirrored.Outlined.Label, SettingsIconColor.Green,
                model.showNavigationLabels, active, model::changeNavigationLabels)
        }
    }
}
