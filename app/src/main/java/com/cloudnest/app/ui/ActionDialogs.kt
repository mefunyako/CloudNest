package com.cloudnest.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.cloudnest.app.R

@Composable
internal fun ConfirmationDialog(
    title: String,
    message: String,
    close: () -> Unit,
    confirm: () -> Unit,
    confirmLabel: String = stringResource(R.string.confirm_delete),
    cancelLabel: String = stringResource(R.string.cancel),
    icon: ImageVector = Icons.Outlined.DeleteOutline,
    supportingText: String? = null,
    optionLabel: String? = null,
    onOptionChange: (Boolean) -> Unit = {},
    optionChecked: Boolean = false,
    enabled: Boolean = true,
    emphasis: Boolean = true,
    neutralDark: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.usesDarkSurfaces
    val referenceDark = dark && !neutralDark
    val bodyColor = when {
        referenceDark -> Color(0xFFC3D0DE)
        dark -> colors.onSurfaceVariant
        else -> Color(0xFF3D4C5E)
    }
    val secondaryColor = when {
        referenceDark -> Color(0xFF9BAEC1)
        dark -> colors.onSurfaceVariant
        else -> Color(0xFF617489)
    }
    val iconBackground = when {
        dark && optionChecked -> Color(0xFF472A30)
        dark -> Color(0xFF3A272C)
        optionChecked -> Color(0xFFFBDCDC)
        else -> Color(0xFFFDEEEE)
    }
    val iconColor = when {
        dark && optionChecked -> Color(0xFFF09399)
        dark -> Color(0xFFE88A90)
        optionChecked -> Color(0xFFC93A42)
        else -> Color(0xFFD94F57)
    }
    val confirmColor = if (optionChecked) Color(0xFFAD323A) else Color(0xFFC44049)
    ActionDialog(close, dark, referenceDark = referenceDark) {
        ActionDialogHeading(title, icon, iconBackground, iconColor,
            if (referenceDark) Color(0xFFE8EEF5) else colors.onSurface)
        Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(message, color = if (emphasis) bodyColor else secondaryColor,
                fontSize = 16.sp, lineHeight = 24.sp,
                fontWeight = if (emphasis) FontWeight.SemiBold else FontWeight.Medium)
            if (supportingText != null) Text(supportingText, color = secondaryColor,
                style = MaterialTheme.typography.bodyMedium)
        }
        if (optionLabel != null) {
            val background = when {
                dark && optionChecked -> Color(0xFF33242A)
                dark -> Color(0xFF1A242F)
                optionChecked -> Color(0xFFFFF3F3)
                else -> Color(0xFFF4F7FA)
            }
            val checkboxBorder = when {
                optionChecked -> confirmColor
                dark -> Color(0xFF71849A)
                else -> Color(0xFF8899AC)
            }
            Row(Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(background).toggleable(optionChecked, role = Role.Checkbox, onValueChange = onOptionChange)
                .heightIn(min = 58.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                val shape = RoundedCornerShape(9.dp)
                Box(Modifier.size(26.dp).background(if (optionChecked) confirmColor else Color.Transparent, shape)
                    .border(2.dp, checkboxBorder, shape), contentAlignment = Alignment.Center) {
                    if (optionChecked) Icon(Icons.Outlined.Check, null, Modifier.size(17.dp), tint = Color.White)
                }
                Text(optionLabel, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold,
                    color = if (referenceDark) Color(0xFFE8EEF5) else colors.onSurface)
            }
        }
        val cancelColor = when {
            referenceDark -> Color(0xFF2A3646)
            dark -> colors.surfaceContainerHighest
            else -> Color(0xFFEEF3F8)
        }
        ActionDialogButtons(cancelLabel, confirmLabel, close, confirm, enabled,
            cancelColor, bodyColor, confirmColor, Color.White, icon)
    }
}

@Composable
internal fun ActionDialog(
    close: () -> Unit,
    dark: Boolean,
    referenceDark: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(if (dark) 0.58f else 0.40f) }
        Surface(Modifier.padding(horizontal = 24.dp, vertical = 12.dp).widthIn(max = 400.dp).fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = if (referenceDark) Color(0xFF212D3B) else colors.surface,
            border = BorderStroke(1.dp, if (referenceDark) Color(0xFF2A3646) else colors.outlineVariant),
            shadowElevation = 16.dp) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 22.dp, top = 24.dp,
                end = 22.dp, bottom = 22.dp), content = content)
        }
    }
}

@Composable
internal fun ActionDialogHeading(title: String, icon: ImageVector, iconBackground: Color, iconColor: Color,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).background(iconBackground, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(23.dp), tint = iconColor)
        }
        Text(title, Modifier.semantics { heading() }, color = titleColor, fontSize = 20.sp,
            lineHeight = 26.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun ActionDialogButtons(cancelLabel: String, confirmLabel: String, close: () -> Unit, confirm: () -> Unit,
    enabled: Boolean, cancelColor: Color, cancelInk: Color, confirmColor: Color, confirmInk: Color,
    confirmIcon: ImageVector? = null,
) {
    Row(Modifier.padding(top = 22.dp).fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ActionDialogButton(cancelLabel, close, Modifier.weight(1f).fillMaxHeight(), cancelColor, cancelInk)
        ActionDialogButton(confirmLabel, confirm, Modifier.weight(1f).fillMaxHeight(), confirmColor, confirmInk,
            enabled, confirmIcon)
    }
}

@Composable
private fun ActionDialogButton(label: String, onClick: () -> Unit, modifier: Modifier, container: Color, ink: Color,
    enabled: Boolean = true, icon: ImageVector? = null,
) {
    Button(onClick, modifier.heightIn(min = 52.dp), enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = ink)) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge, fontSize = 15.sp,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}
