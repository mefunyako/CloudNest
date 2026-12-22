package com.cloudnest.app.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cloudnest.app.ui.CloudMenu
import com.cloudnest.app.ui.CloudMotion
import com.cloudnest.app.ui.CompactMenuItem

internal data class PlaybackListItem(val key: String, val name: String)

@Composable
internal fun PlaybackChapterMenu(expanded: Boolean, chapters: List<PlaybackChapter>, position: Long, loading: Boolean,
    canSeek: Boolean, maxHeight: Dp, open: () -> Unit, close: () -> Unit, select: (PlaybackChapter) -> Unit,
) {
    Box {
        PlaybackButton(Icons.AutoMirrored.Outlined.MenuBook, "章节", onClick = open)
        CloudMenu(expanded, close, Modifier.width(208.dp).heightIn(max = maxHeight)) {
            if (chapters.isEmpty()) {
                Text(if (loading) "正在读取章节…" else "当前片源没有可用章节",
                    Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            } else {
                val currentChapter = chapters.indexOfLast { it.positionMs <= position }
                chapters.forEachIndexed { index, chapter ->
                    val current = index == currentChapter
                    CompactMenuItem(
                        chapter.title ?: "章节 ${index + 1}", maxLines = 1,
                        ink = if (current && canSeek) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        trailing = { Text(clockText(chapter.positionMs), style = MaterialTheme.typography.labelMedium) },
                        onClick = { select(chapter) }, enabled = canSeek,
                        modifier = Modifier.semantics { selected = current },
                    )
                }
            }
        }
    }
}

@Composable
internal fun PlaybackSidePanel(visible: Boolean, title: String, entries: List<PlaybackListItem>, selected: Int,
    modifier: Modifier = Modifier, empty: String? = null, retry: (() -> Unit)? = null, enabled: Boolean = true,
    close: () -> Unit, select: (Int) -> Unit,
) {
    val slide = CloudMotion.tween<androidx.compose.ui.unit.IntOffset>(CloudMotion.navigation)
    AnimatedVisibility(visible, modifier,
        enter = slideInHorizontally(slide) { it } + fadeIn(CloudMotion.tween(CloudMotion.section)),
        exit = slideOutHorizontally(slide) { it } + fadeOut(CloudMotion.tween(CloudMotion.section)),
    ) {
        Surface(Modifier.fillMaxSize(), color = Color(0xED151D28),
            shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))) {
            Column(Modifier.fillMaxSize().padding(start = 12.dp, end = 10.dp, top = 4.dp, bottom = 6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f).padding(start = 6.dp), color = Color.White,
                        style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = close) { Icon(Icons.Outlined.Close, "关闭$title", tint = Color.White) }
                }
                if (empty != null) Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(empty, color = Color(0xFFCBD5E2), style = MaterialTheme.typography.bodyMedium)
                    if (retry != null) TextButton(onClick = retry) { Text("重试") }
                } else LazyColumn(
                    state = rememberLazyListState(initialFirstVisibleItemIndex = (selected - 1).coerceAtLeast(0)),
                    contentPadding = PaddingValues(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    itemsIndexed(entries, key = { _, entry -> entry.key }) { index, entry ->
                        val current = selected == index
                        Surface(onClick = { select(index) }, enabled = enabled,
                            shape = RoundedCornerShape(10.dp),
                            color = if (current) Color(0xFF314767) else Color.White.copy(alpha = 0.07f),
                            contentColor = if (current) Color(0xFFE3EFFF) else Color.White,
                        ) {
                            Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(entry.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium)
                                if (current) Icon(Icons.Outlined.Check, "正在播放", Modifier.size(17.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
