package com.cloudnest.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.byValue
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.selectAll
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cloudnest.app.R
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.generateShareCode
import com.cloudnest.app.data.shareCodePattern
import okhttp3.OkHttpClient

private val periods = listOf(1, 7, 0, null)

@Composable
internal fun CreateShareSheet(files: List<DriveFile>, thumbnailClient: OkHttpClient?, close: () -> Unit,
    onCreate: (Int, String) -> Unit,
) {
    var periodIndex by rememberSaveable { mutableIntStateOf(periods.indexOf(7)) }
    val days = rememberTextFieldState()
    val preset = periods[periodIndex]
    val period = preset ?: days.text.toString().toIntOrNull()?.takeIf { it in 1..365 }
    val code = rememberTextFieldState(remember { generateShareCode() })
    val focus = LocalFocusManager.current
    val file = files.singleOrNull()
    val locale = LocalConfiguration.current.locales[0]
    val name = file?.name ?: stringResource(R.string.share_multiple_name,
        files.firstOrNull()?.name.orEmpty(), (files.size - 1).coerceAtLeast(1))
    val detail = when {
        file == null || file.directory -> stringResource(R.string.share_items_count, files.size)
        else -> formatByteSize(file.bytes, locale)
    }
    val compact = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() < 580.dp }
    val gap = if (compact) 8.dp else 20.dp
    val colors = MaterialTheme.colorScheme
    val dark = colors.usesDarkSurfaces
    val controlFill = if (dark) Color(0xFF252630) else colors.surfaceContainerHigh
    val controlBorder = if (dark) Color(0xFF393B48) else colors.outlineVariant
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = controlFill,
        unfocusedContainerColor = controlFill,
        errorContainerColor = controlFill,
        unfocusedBorderColor = controlBorder,
        focusedBorderColor = colors.primary,
    )

    CloudSheet(
        close, scroll = false, dismissOnClickOutside = true,
        containerColor = if (dark) Color(0xFF16171D) else colors.surface,
        scrimColor = colors.scrim.copy(alpha = if (dark) 0.48f else 0.36f),
        dragHandle = { ShareDragHandle() },
    ) { dismiss ->
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (file == null) IconTile(Icons.Outlined.FileCopy, size = 48.dp)
                else FileThumbnail(file, thumbnailClient, Modifier.size(48.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(name, style = MaterialTheme.typography.titleSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(detail, style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            ShareSectionTitle(Icons.Outlined.AccessTime, stringResource(R.string.share_expiration), gap)
            ShareOptions(periodIndex, controlFill, controlBorder) {
                focus.clearFocus()
                periodIndex = it
            }
            if (preset == null) {
                val invalid = days.text.isNotEmpty() && period == null
                OutlinedTextField(
                    state = days,
                    inputTransformation = InputTransformation.byValue { current, input ->
                        if (input.all { it in '0'..'9' }) input else current
                    },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    shape = CircleShape, colors = fieldColors,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).then(
                        if (invalid) Modifier else Modifier.height(45.dp)
                    ),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    placeholder = { Text(stringResource(R.string.share_days_hint), style = MaterialTheme.typography.bodyMedium) },
                    trailingIcon = if (days.text.isNotEmpty()) {
                        {
                            Text(stringResource(R.string.share_days_unit), Modifier.padding(end = 16.dp),
                                style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
                        }
                    } else null,
                    isError = invalid,
                    supportingText = if (invalid) {
                        { Text(stringResource(R.string.share_days_error)) }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                )
            }

            val codeLabel = stringResource(R.string.share_code)
            ShareSectionTitle(Icons.Filled.Lock, codeLabel, gap)
            // Wait for the tap to place the cursor before selecting the existing code.
            var codeFocused by remember { mutableStateOf(false) }
            LaunchedEffect(codeFocused) {
                if (codeFocused && shareCodePattern.matches(code.text)) code.edit { selectAll() }
            }
            OutlinedTextField(
                state = code,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = codeLabel }
                    .onFocusChanged { codeFocused = it.isFocused }.height(45.dp),
                inputTransformation = InputTransformation.byValue { _, input ->
                    input.filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' }.take(4)
                },
                lineLimits = TextFieldLineLimits.SingleLine,
                shape = CircleShape, colors = fieldColors,
                contentPadding = PaddingValues(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, fontWeight = FontWeight.Medium,
                    letterSpacing = 1.5.sp),
                placeholder = { Text(stringResource(R.string.share_code_hint), style = MaterialTheme.typography.bodyMedium) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false,
                    imeAction = ImeAction.Done),
                trailingIcon = {
                    TextButton(
                        onClick = {
                            focus.clearFocus()
                            code.setTextAndPlaceCursorAtEnd(generateShareCode(code.text.toString()))
                        },
                        modifier = Modifier.height(38.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = if (dark) Color(0xFF88A8FF) else colors.primary),
                    ) {
                        Icon(Icons.Outlined.Refresh, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.share_code_refresh), style = MaterialTheme.typography.labelLarge)
                    }
                },
            )
        }
        val enabled = period != null && shareCodePattern.matches(code.text)
        val gradient = if (dark) listOf(Color(0xFF5485F5), Color(0xFF9DB8FF))
            else listOf(colors.primary, Color(0xFF3D74DD))
        Button(
            onClick = {
                if (period != null) {
                    val password = code.text.toString()
                    focus.clearFocus()
                    dismiss { onCreate(period, password) }
                }
            },
            modifier = Modifier.fillMaxWidth().padding(top = gap, bottom = 4.dp).heightIn(min = 52.dp)
                .clip(CircleShape).then(if (enabled) Modifier.background(Brush.horizontalGradient(gradient)) else Modifier),
            enabled = enabled,
            colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent,
                contentColor = if (dark) Color(0xFF0D204C) else colors.onPrimary),
        ) {
            Icon(Icons.Outlined.Link, null, Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.create_share), style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ShareDragHandle() {
    val colors = MaterialTheme.colorScheme
    val tint = lerp(colors.primary, Color(0xFF7185FF), 0.5f).copy(alpha = if (colors.usesDarkSurfaces) 0.16f else 0.08f)
    Box(Modifier.fillMaxWidth().height(32.dp).drawWithCache {
        val glow = Brush.radialGradient(listOf(tint, Color.Transparent), center = Offset(size.width, 0f),
            radius = size.width * 0.72f)
        val arc = Size(size.width * 0.9f, 144.dp.toPx())
        onDrawBehind {
            drawOval(glow, Offset(size.width - arc.width * 0.82f, -arc.height / 2), arc)
            drawOval(glow, Offset(size.width - arc.width, -arc.height / 2), arc)
        }
    }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(36.dp, 4.dp).background(colors.onSurfaceVariant.copy(alpha = 0.6f), CircleShape))
    }
}

@Composable
private fun ShareSectionTitle(icon: ImageVector, title: String, gap: Dp) {
    Row(Modifier.padding(top = gap, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp))
    }
}

@Composable
private fun ShareOptions(selected: Int, controlFill: Color, controlBorder: Color, onSelect: (Int) -> Unit) {
    val labels = listOf(stringResource(R.string.share_one_day), stringResource(R.string.share_one_week),
        stringResource(R.string.share_forever), stringResource(R.string.share_custom))
    val colors = MaterialTheme.colorScheme
    val activeColor = if (colors.usesDarkSurfaces) Color(0xFF91ADFA) else colors.primary
    val style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = (maxWidth - CloudSpacing.gap * 3) / 4
        val labelWidths = with(LocalDensity.current) { labels.map { measurer.measure(it, style).size.width.toDp() } }
        val columns = if (labelWidths.max() + 12.dp <= width) 4 else 2
        val showClock = labelWidths[selected] + 32.dp <= width || columns == 2
        FlowRow(Modifier.fillMaxWidth().selectableGroup(), maxItemsInEachRow = columns,
            horizontalArrangement = Arrangement.spacedBy(CloudSpacing.gap),
            verticalArrangement = Arrangement.spacedBy(CloudSpacing.gap)) {
            labels.forEachIndexed { index, label ->
                val active = index == selected
                val fill = if (active) activeColor else controlFill
                val ink = if (active) colors.onPrimary else colors.onSurface
                Row(
                    Modifier.weight(1f).height(38.dp).clip(CircleShape)
                        .background(fill).border(1.dp, if (active) fill else controlBorder, CircleShape)
                        .selectable(active, role = Role.RadioButton, onClick = { onSelect(index) })
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
                ) {
                    if (showClock && active && (periods[index] ?: 0) > 0) {
                        Icon(Icons.Outlined.AccessTime, null, Modifier.size(17.dp), tint = ink)
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(label, style = style, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = ink, textAlign = TextAlign.Center)
                }
            }
        }
    }
}
