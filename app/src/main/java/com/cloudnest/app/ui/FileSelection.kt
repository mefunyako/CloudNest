package com.cloudnest.app.ui

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cloudnest.app.data.DriveFile
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class FileAction(val command: FileCommand, val files: List<DriveFile>)

internal class ListSelection<T> {
    var ids by mutableStateOf(emptySet<T>())
    var action by mutableStateOf<FileCommand?>(null)
    var busy by mutableStateOf(false)
    val active get() = ids.isNotEmpty()

    fun toggle(id: T) { ids = if (id in ids) ids - id else ids + id }
    fun clear() {
        ids = emptySet()
        action = null
    }
}

@Composable
internal fun ListSelectionControl(selected: Boolean, selecting: Boolean, label: String, enabled: Boolean = true,
    onSelect: () -> Unit,
) {
    if (selecting) {
        Box(Modifier.size(CloudSpacing.touch), contentAlignment = Alignment.Center) {
            FileSelectionMark(selected, Modifier)
        }
    } else IconButton(onClick = onSelect, enabled = enabled,
        modifier = Modifier.size(CloudSpacing.touch).semantics { contentDescription = label }) {
        FileSelectionMark(selected, Modifier.alpha(if (enabled) 1f else 0.38f))
    }
}

@Composable
internal fun FileSelectionMark(selected: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val mark = Modifier.size(14.dp)
    Box(modifier, contentAlignment = Alignment.Center) {
        if (selected) {
            val fill = if (colors.usesDarkSurfaces) colors.inversePrimary else colors.primary
            Box(mark.background(fill, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Check, null, Modifier.size(12.dp), tint = Color.White)
            }
        } else {
            val edge = remember(colors.outline) {
                Brush.radialGradient(
                    0.72f to colors.outline.copy(alpha = 0.30f),
                    1f to colors.outline.copy(alpha = 0.13f),
                )
            }
            Box(mark.border(2.dp, edge, CircleShape))
        }
    }
}

internal class FileBrowserState {
    var selectedFiles by mutableStateOf(emptyList<DriveFile>())
        private set
    val selecting get() = selectedFiles.isNotEmpty()
    val selectedPaths by derivedStateOf { selectedFiles.mapTo(hashSetOf(), DriveFile::path) }
    var action by mutableStateOf<FileAction?>(null)
    var requestedPath by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)

    fun select(files: List<DriveFile>) {
        selectedFiles = files
    }

    fun selectRange(files: List<DriveFile>, anchor: Int, end: Int) {
        select(files.subList(minOf(anchor, end), maxOf(anchor, end) + 1))
    }

    fun toggle(file: DriveFile, files: List<DriveFile>) {
        val paths = if (file.path in selectedPaths) selectedPaths - file.path else selectedPaths + file.path
        select(files.filter { it.path in paths })
    }

    fun toggleAll(files: List<DriveFile>) {
        select(if (files.all { it.path in selectedPaths }) emptyList() else files)
    }

    fun retain(files: List<DriveFile>) {
        if (selecting) select(files.filter { it.path in selectedPaths })
    }

    fun clearSelection() {
        selectedFiles = emptyList()
    }
}

@Composable
internal fun <T : Any> Modifier.selectionDrag(state: LazyListState, ids: List<T>, canStart: Boolean,
    select: (Set<T>) -> Unit,
): Modifier {
    val positions: Map<Any, Int> = remember(ids) { ids.withIndex().associate { it.value to it.index } }
    return selectionDrag(state, ids, canStart,
        selectRange = { anchor, end -> select(ids.subList(minOf(anchor, end), maxOf(anchor, end) + 1).toSet()) },
        itemAt = { point ->
            val layout = state.layoutInfo
            val y = point.y + layout.viewportStartOffset
            layout.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size }?.let { positions[it.key] }
        })
}

@Composable
internal fun <T> Modifier.selectionDrag(
    scroll: ScrollableState, items: List<T>, canStart: Boolean,
    selectRange: ((anchor: Int, end: Int) -> Unit)?, itemAt: (Offset) -> Int?,
): Modifier {
    if (selectRange == null) return this
    val mayStart by rememberUpdatedState(canStart)
    val select by rememberUpdatedState(selectRange)
    val hitTest by rememberUpdatedState(itemAt)
    val haptic = LocalHapticFeedback.current
    return pointerInput(scroll, items, haptic) {
        val edgeZone = 48.dp.toPx()
        val maxScrollStep = 18.dp.toPx()
        coroutineScope {
            val scope = this
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (!mayStart) return@awaitEachGesture
                val start = hitTest(down.position) ?: return@awaitEachGesture
                if (start !in items.indices) return@awaitEachGesture
                val press = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                val anchor = hitTest(press.position)?.takeIf { it in items.indices } ?: return@awaitEachGesture
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                select(anchor, anchor)

                var last = anchor
                var position: Offset? = null
                fun update(point: Offset) {
                    val index = hitTest(point) ?: return
                    if (index in items.indices && index != last) {
                        select(anchor, index)
                        last = index
                    }
                }
                val edgeScroll = scope.launch {
                    while (true) {
                        delay(16)
                        val point = position ?: continue
                        val height = size.height.toFloat()
                        val edge = edgeZone.coerceAtMost(height / 3)
                        if (edge <= 0f) continue
                        val speed = when {
                            point.y < edge -> (point.y - edge) / edge
                            point.y > height - edge -> (point.y - height + edge) / edge
                            else -> 0f
                        }
                        if (speed != 0f && scroll.scrollBy(speed.coerceIn(-1f, 1f) * maxScrollStep) != 0f) {
                            update(Offset(point.x, point.y.coerceIn(0f, height - 1f)))
                        }
                    }
                }
                try {
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == press.id } ?: break
                        change.consume()
                        if (!change.pressed) break
                        if (change.position != change.previousPosition) {
                            position = change.position
                            update(change.position)
                        }
                    }
                } finally {
                    edgeScroll.cancel()
                }
            }
        }
    }
}
