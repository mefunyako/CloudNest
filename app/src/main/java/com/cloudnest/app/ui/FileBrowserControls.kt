package com.cloudnest.app.ui

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.cloudnest.app.R
import com.cloudnest.app.player.AudioPlayback
import com.cloudnest.app.player.AudioQueue
import com.cloudnest.app.player.PlayerActivity
import kotlin.math.abs

@Composable
internal fun HomeOverflow(openLink: () -> Unit, openOffline: (() -> Unit)? = null) {
    val active = LocalPageActive.current
    val ink = MaterialTheme.colorScheme.neutralContentColor
    var expanded by remember(active) { mutableStateOf(false) }
    Box {
        HeaderActionIcon(Icons.Outlined.MoreHoriz, stringResource(R.string.home_more), { expanded = true })
        CloudMenu(expanded && active, { expanded = false }) {
            CompactMenuItem(stringResource(R.string.open_share), onClick = { expanded = false; openLink() }, ink = ink) {
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(19.dp), tint = SettingsIconColor.Purple.tint())
            }
            if (openOffline != null) CompactMenuItem(stringResource(R.string.offline_download),
                onClick = { expanded = false; openOffline() }, ink = ink) {
                Icon(Icons.Outlined.CloudDownload, null, Modifier.size(19.dp), tint = SettingsIconColor.Blue.tint())
            }
        }
    }
}

@Composable
internal fun FileSearchField(state: TextFieldState, onFocus: () -> Unit, submit: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    BasicTextField(state,
        modifier.heightIn(min = CloudSpacing.touch).focusRequester(focus)
            .onFocusChanged { if (it.isFocused) onFocus() },
        enabled = enabled, lineLimits = TextFieldLineLimits.SingleLine, interactionSource = interaction,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface.copy(alpha = if (enabled) 1f else 0.38f)),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { submit() },
        decorator = TextFieldDefaults.decorator(state, enabled, TextFieldLineLimits.SingleLine,
            outputTransformation = null, interactionSource = interaction,
            placeholder = { Text(stringResource(R.string.search_files), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = {
                IconButton(enabled = enabled, onClick = {
                    if (state.text.isBlank()) {
                        focus.requestFocus()
                        keyboard?.show()
                    } else submit()
                }) { Icon(Icons.Outlined.Search, stringResource(R.string.search)) }
            },
            trailingIcon = if (state.text.isNotEmpty()) {
                { IconButton(enabled = enabled, onClick = state::clearText) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.clear_search))
                } }
            } else null,
            contentPadding = TextFieldDefaults.contentPaddingWithoutLabel(top = 3.dp, bottom = 3.dp),
            container = {
                Box(Modifier.fillMaxSize().padding(vertical = 1.5.dp).background(colors.surfaceContainerHigh, CircleShape))
            },
        ),
    )
}

private val fileOrders = linkedMapOf("name" to R.string.file_name, "time" to R.string.modified_time, "size" to R.string.file_size)

@Composable
internal fun FileDisplayControls(order: String, descending: Boolean, grid: Boolean,
    onOrder: (String) -> Unit, onView: () -> Unit, enabled: Boolean = true,
) {
    val active = LocalPageActive.current
    var sorting by remember(active) { mutableStateOf(false) }
    val directionIcon = if (descending) Icons.Outlined.ArrowDownward else Icons.Outlined.ArrowUpward
    val directionLabel = if (descending) stringResource(R.string.descending) else stringResource(R.string.ascending)
    val colors = MaterialTheme.colorScheme
    val tone = colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.48f)
    Row(Modifier.fillMaxWidth().padding(horizontal = CloudSpacing.gutter),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Box {
            Row(Modifier.clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClickLabel = stringResource(R.string.change_sort)) { sorting = true }
                .heightIn(min = CloudSpacing.touch).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.sort_by, stringResource(fileOrders.getValue(order))),
                    style = MaterialTheme.typography.labelMedium, color = tone)
                Icon(directionIcon, directionLabel, Modifier.size(16.dp), tint = tone)
            }
            CloudMenu(sorting && active && enabled, { sorting = false }) {
                fileOrders.forEach { (value, label) ->
                    val selected = value == order
                    CompactMenuItem(
                        stringResource(label), ink = if (selected) colors.primary else colors.onSurface,
                        trailing = if (selected) {
                            { Icon(directionIcon, directionLabel, Modifier.size(18.dp), tint = colors.primary) }
                        } else null,
                        onClick = { sorting = false; onOrder(value) },
                    )
                }
            }
        }
        Row(Modifier.clip(CircleShape).clickable(enabled = enabled, role = Role.Button,
            onClickLabel = if (grid) stringResource(R.string.switch_list_view) else stringResource(R.string.switch_grid_view), onClick = onView)
            .heightIn(min = CloudSpacing.touch).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Crossfade(grid, Modifier.size(18.dp), animationSpec = CloudMotion.tween(CloudMotion.control),
                label = "文件视图图标") { showGrid ->
                Icon(if (showGrid) Icons.Outlined.GridView else Icons.AutoMirrored.Outlined.ViewList, null,
                    Modifier.fillMaxSize(), tint = tone)
            }
            Text(if (grid) stringResource(R.string.grid) else stringResource(R.string.list), style = MaterialTheme.typography.labelMedium, color = tone)
        }
    }
}

@Composable
internal fun rememberFileScroll(path: String, onHidden: (Boolean) -> Unit): NestedScrollConnection {
    val threshold = with(LocalDensity.current) { 12.dp.toPx() }
    val update by rememberUpdatedState(onHidden)
    return remember(path, threshold) {
        object : NestedScrollConnection {
            private var distance = 0f

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) {
                    val delta = consumed.y + available.y.coerceAtLeast(0f)
                    if (delta * distance < 0f) distance = 0f
                    distance += delta
                    if (abs(distance) >= threshold) {
                        update(distance < 0f)
                        distance = 0f
                    }
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                distance = 0f
                return Velocity.Zero
            }
        }
    }
}

private val homeAddSize = 50.dp
private val homeAddBottom = 10.dp
private val homeAddRight = 20.dp
internal val HomeAddClearance = homeAddSize + homeAddBottom + 8.dp
internal val HomeAudioClearance = CloudSpacing.touch + 8.dp

@Composable
internal fun BoxScope.HomeAudioButton(queue: AudioQueue, visible: Boolean) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var expanded by remember(queue.account, visible) { mutableStateOf(false) }
    AnimatedVisibility(visible, Modifier.align(Alignment.BottomEnd)
        .padding(end = homeAddRight, bottom = HomeAddClearance + LocalBottomClearance.current),
        enter = fadeIn(CloudMotion.tween(CloudMotion.control)), exit = fadeOut(CloudMotion.tween(CloudMotion.control))) {
        Surface(Modifier.animateContentSize(animationSpec = CloudMotion.tween(CloudMotion.control)),
            shape = CircleShape, color = colors.surface, shadowElevation = 2.dp,
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    if (!expanded) expanded = true
                    else {
                        expanded = false
                        context.startActivity(PlayerActivity.intent(context, queue.file, queue.account).putExtra("fromPlayback", true))
                    }
                }, modifier = Modifier.size(CloudSpacing.touch)) {
                    Icon(Icons.Outlined.AudioFile, if (expanded) "打开播放器" else "显示音频播放操作",
                        tint = SettingsIconColor.Pink.tint())
                }
                if (expanded) IconButton(onClick = { AudioPlayback.service?.stopAudio() }, modifier = Modifier.size(CloudSpacing.touch)) {
                    Icon(Icons.Outlined.Close, "停止播放并关闭", tint = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
internal fun BoxScope.HomeAddMenu(visible: Boolean, expanded: Boolean, toggle: () -> Unit, close: () -> Unit,
    newFolder: () -> Unit, upload: () -> Unit, uploadPhotos: () -> Unit, uploadVideo: () -> Unit,
) {
    HomeAddButton(visible, stringResource(if (expanded) R.string.close_create_menu else R.string.upload_or_create),
        toggle, expanded) {
        CloudMenu(expanded && visible, close) {
            HomeAddMenuItem(R.string.new_folder, Icons.Outlined.CreateNewFolder, SettingsIconColor.Orange, newFolder)
            HomeAddMenuItem(R.string.upload_files, Icons.Outlined.FileUpload, SettingsIconColor.Blue, upload)
            HomeAddMenuItem(R.string.upload_photos, Icons.Outlined.Image, SettingsIconColor.Green, uploadPhotos)
            HomeAddMenuItem(R.string.upload_videos, Icons.Outlined.Movie, SettingsIconColor.Purple, uploadVideo)
        }
    }
}

@Composable
internal fun BoxScope.HomeAddButton(visible: Boolean, label: String, onClick: () -> Unit,
    expanded: Boolean = false, menu: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    AnimatedVisibility(visible, Modifier.align(Alignment.BottomEnd)
        .padding(end = homeAddRight, bottom = homeAddBottom + LocalBottomClearance.current),
        enter = fadeIn(CloudMotion.tween(CloudMotion.control)), exit = fadeOut(CloudMotion.tween(CloudMotion.control)),
    ) {
        val rotation by animateFloatAsState(if (expanded) 45f else 0f,
            CloudMotion.tween(CloudMotion.control), label = "新建按钮")
        Box {
            FloatingActionButton(onClick = { if (visible) onClick() }, modifier = Modifier.size(homeAddSize),
                shape = CircleShape, containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer,
                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 2.dp, pressedElevation = 3.dp)) {
                Icon(Icons.Outlined.Add, label, Modifier.size(24.dp).rotate(rotation))
            }
            menu()
        }
    }
}

@Composable
private fun HomeAddMenuItem(@StringRes label: Int, icon: ImageVector, color: SettingsIconColor, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(21.dp), tint = color.tint())
        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
    }
}
