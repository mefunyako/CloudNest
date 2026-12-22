package com.cloudnest.app.ui

import android.os.SystemClock
import android.util.LruCache
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cloudnest.app.CloudModel
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.DrivePage
import com.cloudnest.app.data.DriveSession
import com.cloudnest.app.data.DriveTotals
import com.cloudnest.app.data.FileKind
import com.cloudnest.app.data.driveSelectionRoots
import com.cloudnest.app.data.parentPath
import com.cloudnest.app.data.summarizeDriveFiles
import com.cloudnest.app.errorMessage
import kotlinx.coroutines.CancellationException
import java.text.DateFormat
import java.util.Date

internal class FileInfoCache {
    private class Timed<T>(private val value: T) {
        private val at = SystemClock.elapsedRealtime()
        fun fresh() = value.takeIf { SystemClock.elapsedRealtime() - at < 30_000 }
    }

    private val listings = LruCache<String, Timed<DrivePage>>(16)
    private val summaries = LruCache<List<DriveFile>, Timed<DriveTotals>>(32)

    fun listing(path: String) = listings[path]?.fresh()

    fun saveListing(path: String, entries: List<DriveFile>) {
        if (entries.size <= 1_500) listings.put(path, Timed(DrivePage(entries, more = false)))
    }

    fun summary(files: List<DriveFile>) = summaries[files]?.fresh()

    fun saveSummary(files: List<DriveFile>, total: DriveTotals) { summaries.put(files, Timed(total)) }

    fun invalidate() {
        listings.evictAll()
        summaries.evictAll()
    }
}

@Composable
internal fun FileInfoSheet(model: CloudModel, accountId: String, files: List<DriveFile>, cache: FileInfoCache, close: () -> Unit,
    navigate: (String) -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val colors = MaterialTheme.colorScheme
    var retry by remember(files) { mutableIntStateOf(0) }
    var details by remember(files) { mutableStateOf(files) }
    val roots = remember(files) { driveSelectionRoots(files).sortedBy(DriveFile::path) }
    val hasFolders = roots.any(DriveFile::directory)
    val cached = remember(roots, cache, retry) { if (hasFolders) cache.summary(roots) else null }
    var totals by remember(roots, cache, retry) { mutableStateOf(cached) }
    var counting by remember(roots, cache, retry) { mutableStateOf(hasFolders && cached == null) }
    var error by remember(roots, cache, retry) { mutableStateOf<String?>(null) }
    LaunchedEffect(accountId, files) {
        val file = files.singleOrNull() ?: return@LaunchedEffect
        if (file.storedAt > 0 && file.modified > 0 && file.bytes >= 0) return@LaunchedEffect
        try {
            details = model.api.fileMetadata(model.api.active(accountId), files)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Any unavailable dates can be shown with the metadata already in the file listing.
        }
    }
    LaunchedEffect(accountId, roots, cache, retry) {
        if (!counting) return@LaunchedEffect
        var session: DriveSession? = null
        try {
            val result = summarizeDriveFiles(roots, parallelism = 3, onProgress = { totals = it }) { path, page ->
                val listing = if (page == 1) cache.listing(path) else null
                if (listing != null) listing else {
                    val current = session ?: model.api.active(accountId).also { session = it }
                    model.api.list(current, path, page, "name", false).also {
                        if (page == 1 && !it.more) cache.saveListing(path, it.files)
                    }
                }
            }
            cache.saveSummary(roots, result)
            totals = result
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            totals = null
            error = errorMessage(e)
        } finally {
            counting = false
        }
    }
    val summary = totals ?: remember(details) {
        if (details.any(DriveFile::directory)) null else {
            val distinct = details.distinctBy(DriveFile::path)
            DriveTotals(distinct.sumOf(DriveFile::bytes), distinct.size.toLong(), 0)
        }
    }
    val file = details.singleOrNull()
    val title = file?.name ?: "已选 ${details.size} 项"
    val type = details.map { infoFileType(it.kind) }.distinct().singleOrNull() ?: "多种类型"
    val locations = details.map { parentPath(it.path) }.distinct()
    val gutter = Arrangement.spacedBy(20.dp)
    CloudSheet(close, header = { dismiss ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FileArtwork(title, FileKind.Folder, Modifier.size(36.dp))
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            ActionIcon(Icons.Outlined.Close, "关闭文件信息", dismiss)
        }
    }) { dismiss ->
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = gutter) {
                FileInfoCell("文件类型", type, Modifier.weight(1f))
                FileInfoCell("网盘存储时间", infoDate(file?.storedAt), Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = gutter) {
                repeat(2) { HorizontalDivider(Modifier.weight(1f), color = colors.outlineVariant) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = gutter) {
                FileInfoCell("文件大小", summary?.let { formatByteSize(it.bytes, locale) } ?: "—", Modifier.weight(1f))
                FileInfoCell("最后修改时间", infoDate(file?.modified), Modifier.weight(1f))
            }
            Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("文件数", style = MaterialTheme.typography.labelSmall, color = colors.outline)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${summary?.files ?: "—"} 个文件", style = MaterialTheme.typography.bodyMedium)
                    VerticalDivider(Modifier.height(15.dp), color = colors.outlineVariant)
                    Text("${summary?.folders ?: "—"} 个文件夹", style = MaterialTheme.typography.bodyMedium)
                }
                val problem = error
                if (problem != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(problem, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.error)
                        TextButton(onClick = { retry++ }) { Text("重试") }
                    }
                } else if (counting) {
                    Text("正在统计文件大小和数量…", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text("文件位置", style = MaterialTheme.typography.labelSmall, color = colors.outline)
                locations.forEach { path ->
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "前往文件位置") {
                        dismiss { navigate(path) }
                    }.heightIn(min = 42.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (path == "/") "我的网盘" else path, Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium, color = colors.primary)
                        Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp), tint = colors.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun FileInfoCell(label: String, value: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun infoDate(seconds: Long?): String = seconds?.takeIf { it > 0 }?.let {
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it * 1_000))
} ?: "—"

private fun infoFileType(kind: FileKind) = when (kind) {
    FileKind.Folder -> "文件夹"
    FileKind.Video -> "视频"
    FileKind.Audio -> "音频"
    FileKind.Image -> "图片"
    FileKind.Document -> "文档"
    FileKind.Other -> "其他文件"
}
