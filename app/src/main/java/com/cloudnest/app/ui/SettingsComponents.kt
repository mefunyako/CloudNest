package com.cloudnest.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.CallOutMenu
import top.yukonga.miuix.kmp.basic.Switch as MiuixSwitch

internal enum class SettingsIconColor(val light: Color, val dark: Color) {
    Blue(Color(0xFF245EBA), Color(0xFFABCBFF)),
    Green(Color(0xFF246B50), Color(0xFF91D8B8)),
    Purple(Color(0xFF6D50AA), Color(0xFFD3B9FF)),
    Orange(Color(0xFF99521A), Color(0xFFF6BE8C)),
    Pink(Color(0xFFAB4770), Color(0xFFFFAFD1)),
}

@Composable
internal fun SettingsIconColor.tint(): Color =
    if (MaterialTheme.colorScheme.usesDarkSurfaces) dark else light

@Composable
internal fun SettingsPageLayout(title: String, back: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
        Header(title, back = back, backSymbol = MiuixIcons.Symbol.ChevronBackward)
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
            .padding(horizontal = CloudSpacing.gutter, vertical = 8.dp).padding(bottom = LocalBottomClearance.current),
            verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
    }
}

@Composable
internal fun SettingsLink(title: String, icon: ImageVector, color: SettingsIconColor,
    value: String? = null, enabled: Boolean = true, onClick: () -> Unit,
) {
    SettingsRow(title, icon, color, Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)) {
        SettingsValue(value, dropdown = false)
    }
}

@Composable
internal fun SettingsChoice(title: String, icon: ImageVector, color: SettingsIconColor, choices: List<String>,
    selected: Int, enabled: Boolean, value: String? = choices.getOrNull(selected), onSelect: (Int) -> Unit,
) {
    var expanded by remember(enabled) { mutableStateOf(false) }
    SettingsRow(title, icon, color, Modifier.clickable(enabled = enabled, role = Role.Button) { expanded = true }) {
        Box(Modifier.heightIn(min = CloudSpacing.touch), contentAlignment = Alignment.CenterEnd) {
            SettingsValue(value, dropdown = true)
            CompactChoiceMenu(choices, selected, expanded && enabled, { expanded = false },
                selectedContentColor = MaterialTheme.colorScheme.primary, onSelect = onSelect)
        }
    }
}

@Composable
internal fun CompactChoiceMenu(choices: List<String>, selected: Int, expanded: Boolean, close: () -> Unit,
    selectedContentColor: Color = MaterialTheme.colorScheme.neutralContentColor, onSelect: (Int) -> Unit,
) {
    val contentColor = MaterialTheme.colorScheme.neutralContentColor
    CloudMenu(expanded, close) {
        choices.forEachIndexed { index, choice ->
            val current = index == selected
            val ink = if (current) selectedContentColor else contentColor
            CompactMenuItem(choice, onClick = { close(); onSelect(index) },
                modifier = Modifier.semantics { this.selected = current }, ink = ink) {
                if (current) Icon(Icons.Outlined.Check, null, Modifier.size(16.dp), tint = ink)
            }
        }
    }
}

@Composable
internal fun SettingsSwitch(title: String, icon: ImageVector, color: SettingsIconColor, checked: Boolean,
    enabled: Boolean, onChange: (Boolean) -> Unit,
) {
    SettingsRow(title, icon, color, Modifier.toggleable(checked, enabled, role = Role.Switch, onValueChange = onChange)) {
        Box(Modifier.size(width = 40.dp, height = 28.dp), contentAlignment = Alignment.Center) {
            MiuixSwitch(checked, onCheckedChange = null, enabled = enabled,
                modifier = Modifier.wrapContentSize(unbounded = true).scale(0.74f))
        }
    }
}

@Composable
private fun SettingsRow(title: String, icon: ImageVector, color: SettingsIconColor, modifier: Modifier,
    trailing: @Composable () -> Unit,
) {
    val tint = color.tint()
    Row(Modifier.fillMaxWidth().then(modifier).heightIn(min = CloudSpacing.touch).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp).clip(MaterialTheme.shapes.extraSmall).background(tint.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(17.dp), tint = tint)
        }
        Text(title, Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.neutralContentColor, fontWeight = FontWeight.Normal)
        trailing()
    }
}

@Composable
private fun SettingsValue(value: String?, dropdown: Boolean) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (dropdown) 0.dp else 3.dp)) {
        if (value != null) Text(value, Modifier.widthIn(max = 112.dp), color = tint,
            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        if (dropdown) ChoiceMenuIndicator(tint)
        else CloudSymbolIcon(MiuixIcons.Symbol.ChevronForward, null, Modifier.size(16.dp),
            tint.copy(alpha = 0.68f), weight = 330f, iconSize = 16.dp)
    }
}

@Composable
internal fun ChoiceMenuIndicator(tint: Color) {
    CloudSymbolIcon(MiuixIcons.Symbol.CallOutMenu, null, Modifier.size(16.dp),
        tint.copy(alpha = tint.alpha * 0.68f), weight = 250f, iconSize = 24.dp)
}
