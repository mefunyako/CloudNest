package com.cloudnest.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageRequest
import com.cloudnest.app.R
import com.cloudnest.app.CloudModel
import com.cloudnest.app.ThumbnailHttpClient
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.FileKind
import com.cloudnest.app.errorMessage
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

@Composable
internal fun Breadcrumbs(path: String, navigate: (String) -> Unit, modifier: Modifier = Modifier,
    ancestorColor: Color = MaterialTheme.colorScheme.primary,
) {
    val root = stringResource(R.string.my_drive)
    val folders = remember(path, root) {
        buildList {
            add("/" to root)
            var current = ""
            for (segment in path.split('/').filter(String::isNotEmpty)) {
                current += "/$segment"
                add(current to segment)
            }
        }
    }
    Breadcrumbs(folders, navigate, modifier, ancestorColor)
}

@Composable
internal fun Breadcrumbs(folders: List<Pair<String, String>>, navigate: (String) -> Unit, modifier: Modifier = Modifier,
    ancestorColor: Color = MaterialTheme.colorScheme.primary, compact: Boolean = false,
) {
    if (folders.isEmpty()) return
    val state = rememberLazyListState()
    LaunchedEffect(folders.last().first) { state.scrollToItem(folders.lastIndex) }
    LazyRow(modifier, state = state, verticalAlignment = Alignment.CenterVertically) {
        items(folders, key = { it.first }) { (path, name) ->
            val last = path == folders.last().first
            if (last) {
                Text(name, Modifier.widthIn(max = 140.dp).padding(horizontal = 6.dp), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface)
            } else {
                TextButton(onClick = { navigate(path) }, modifier = if (compact) Modifier.height(28.dp) else Modifier,
                    contentPadding = PaddingValues(horizontal = 6.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = ancestorColor)) {
                    Text(name, Modifier.widthIn(max = 132.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.Outlined.ChevronRight, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

@Composable
internal fun FileListing(files: List<DriveFile>, loading: Boolean, error: String?, more: Boolean, grid: Boolean,
    selected: Set<String>, thumbnailClient: OkHttpClient?, emptyText: String,
    onClick: (DriveFile) -> Unit, onLong: (DriveFile) -> Unit, load: () -> Unit,
    bottomPadding: Dp = 0.dp, selectionMode: Boolean = false, onSelectRange: ((Int, Int) -> Unit)? = null,
    compact: Boolean = false, searchMatch: String = "", dateOnly: Boolean = false, searchPath: ((DriveFile) -> String)? = null,
    resolveThumbnail: (suspend (DriveFile) -> List<String>)? = null,
) {
    val listWidth = if (compact) Modifier.fillMaxWidth() else Modifier.fillMaxSize()
    if (files.isEmpty()) {
        LazyColumn(listWidth) {
            item {
                val bounds = if (compact) Modifier.fillMaxWidth().heightIn(min = 72.dp, max = 152.dp)
                    else Modifier.fillParentMaxSize().padding(bottom = bottomPadding)
                Box(bounds, contentAlignment = Alignment.Center) {
                    when {
                        loading -> LoadingSpinner()
                        error != null -> EmptyState(stringResource(R.string.load_failed), error, Icons.Outlined.CloudOff) {
                            OutlinedButton(onClick = load) { Text(stringResource(R.string.retry)) }
                        }
                        !more -> EmptyState(emptyText, null, Icons.Outlined.FolderOpen)
                        else -> TextButton(onClick = load) { Text(stringResource(R.string.load_files)) }
                    }
                }
            }
        }
        return
    }
    val rangeSelection = onSelectRange != null
    if (grid) {
        val state = rememberLazyGridState()
        val inset = CloudSpacing.gutter
        val insetPx = with(LocalDensity.current) { inset.roundToPx() }
        val width = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
        val gridCells = if (width < 600.dp) GridCells.Fixed(3) else GridCells.Adaptive(138.dp)
        val modifier = Modifier.fillMaxSize().selectionDrag(state, files, !selectionMode, onSelectRange) { point ->
            val layout = state.layoutInfo
            val x = point.x - insetPx
            val y = point.y + layout.viewportStartOffset
            layout.visibleItemsInfo.firstOrNull { item ->
                x >= item.offset.x && x < item.offset.x + item.size.width &&
                    y >= item.offset.y && y < item.offset.y + item.size.height
            }?.index
        }
        LazyVerticalGrid(gridCells, modifier, state,
            contentPadding = PaddingValues(start = inset, top = 6.dp, end = inset, bottom = 8.dp + bottomPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(CloudSpacing.gap)) {
            items(files, key = { it.path }) { file ->
                FileTile(file, file.path in selected, thumbnailClient, onClick, onLong,
                    true, selectionMode, rangeSelection, searchMatch = searchMatch, dateOnly = dateOnly,
                    searchPath = searchPath?.invoke(file), resolveThumbnail = resolveThumbnail)
            }
            if (more || error != null) item(span = { GridItemSpan(maxLineSpan) }) { PageFooter(loading, error, load) }
        }
    } else {
        val state = rememberLazyListState()
        val inset = if (compact) 8.dp else CloudSpacing.gutter
        val insetPx = with(LocalDensity.current) { inset.roundToPx() }
        val modifier = listWidth.selectionDrag(state, files, !selectionMode, onSelectRange) { point ->
            val layout = state.layoutInfo
            val y = point.y + layout.viewportStartOffset
            if (point.x < insetPx || point.x >= layout.viewportSize.width - insetPx) null
            else layout.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size }?.index
        }
        LazyColumn(modifier, state, contentPadding = PaddingValues(start = inset, top = 4.dp,
            end = inset, bottom = 4.dp + bottomPadding)) {
            items(files, key = { it.path }) { file ->
                FileTile(file, file.path in selected, thumbnailClient, onClick, onLong,
                    false, selectionMode, rangeSelection, compact = compact, searchMatch = searchMatch, dateOnly = dateOnly,
                    searchPath = searchPath?.invoke(file))
                if (compact) HorizontalDivider(Modifier.padding(start = 48.dp), color = MaterialTheme.colorScheme.outlineVariant)
            }
            if (more || error != null) item { PageFooter(loading, error, load) }
        }
    }
}

@Composable
internal fun PageFooter(loading: Boolean, error: String?, load: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically) {
        if (loading) LoadingSpinner(Modifier.size(20.dp))
        else {
            if (error != null) Text(error, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = load) { Text(if (error == null) stringResource(R.string.load_more) else stringResource(R.string.retry)) }
        }
    }
}

internal val fileDateTimeFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.ROOT)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileTile(file: DriveFile, selected: Boolean, thumbnailClient: OkHttpClient?,
    onClick: (DriveFile) -> Unit, onLong: (DriveFile) -> Unit, grid: Boolean, selectionMode: Boolean, rangeSelection: Boolean,
    compact: Boolean = false, searchMatch: String = "", dateOnly: Boolean = false, searchPath: String? = null,
    resolveThumbnail: (suspend (DriveFile) -> List<String>)? = null,
) {
    val locale = LocalConfiguration.current.locales[0]
    val selectLabel = stringResource(if (selected) R.string.deselect_named_file else R.string.select_named_file, file.name)
    val gesture = if (rangeSelection) {
        Modifier.clickable(onClickLabel = if (selectionMode) selectLabel else null, onClick = { onClick(file) }).semantics {
            if (selectionMode) this.selected = selected
            else onLongClick(label = selectLabel) { onLong(file); true }
        }
    } else Modifier.combinedClickable(onClick = { onClick(file) }, onLongClick = { onLong(file) }, onLongClickLabel = selectLabel)
    val colors = MaterialTheme.colorScheme
    val tileBackground = when {
        selected -> if (colors.usesDarkSurfaces) Color(0xFF2B2B30) else Color(0xFFEEF2FA)
        else -> Color.Transparent
    }
    val shape = if (grid) MaterialTheme.shapes.small else MaterialTheme.shapes.medium
    val modifier = Modifier.fillMaxWidth().clip(shape)
        .background(tileBackground).then(gesture)
    val zone = remember(LocalConfiguration.current) { ZoneId.systemDefault() }
    val date = remember(file.modified, compact, locale, zone, dateOnly) {
        file.modified.takeIf { it > 0 }?.let { seconds ->
            when {
                dateOnly -> Instant.ofEpochSecond(seconds).atZone(zone).toLocalDate().toString()
                compact -> DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(seconds * 1000))
                else -> fileDateTimeFormat.format(Instant.ofEpochSecond(seconds).atZone(zone))
            }
        }
    }
    val title = remember(file.name, searchMatch, colors.primary) {
        buildAnnotatedString {
            append(file.name)
            if (searchMatch.isNotEmpty()) {
                var start = file.name.indexOf(searchMatch, ignoreCase = true)
                while (start >= 0) {
                    val end = start + searchMatch.length
                    addStyle(SpanStyle(color = colors.primary, fontWeight = FontWeight.Bold), start, end)
                    start = file.name.indexOf(searchMatch, startIndex = end, ignoreCase = true)
                }
            }
        }
    }
    val typography = MaterialTheme.typography
    val metadataStyle = typography.bodySmall
    if (grid) {
        Column(modifier.padding(bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            GridFilePreview(file, thumbnailClient, selected, selectLabel, resolveThumbnail) {
                if (selectionMode) onClick(file) else onLong(file)
            }
            Text(title, Modifier.fillMaxWidth().padding(start = 2.dp, top = 8.dp, end = 2.dp),
                textAlign = TextAlign.Center, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 18.sp), fontWeight = FontWeight.Medium)
            if (date != null) Text(date, Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                textAlign = TextAlign.Center, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = metadataStyle.copy(fontSize = 11.sp, lineHeight = 16.sp))
        }
    } else Row(modifier.padding(vertical = if (compact) 0.dp else 4.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val detail = remember(file, date, locale, searchMatch, searchPath) {
            val location = if (searchMatch.isNotBlank()) searchPath
                ?: file.path.substringBeforeLast('/').trim('/').takeIf(String::isNotBlank)?.replace("/", " / ") else null
            listOfNotNull(location, if (file.directory) null else formatByteSize(file.bytes, locale), date)
                .joinToString(" · ")
        }
        FileThumbnail(file, thumbnailClient, Modifier.size(if (compact) 32.dp else 44.dp))
        Column(Modifier.weight(1f).padding(horizontal = if (compact) 8.dp else 10.dp, vertical = if (compact) 3.dp else 0.dp)) {
            val titleStyle = if (compact) typography.bodyMedium.copy(lineHeight = 18.sp)
                else typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 20.sp)
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = titleStyle, fontWeight = FontWeight.Medium)
            if (detail.isNotEmpty()) Text(detail, style = if (compact) metadataStyle else metadataStyle.copy(lineHeight = 16.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (compact) 1 else 2,
                overflow = TextOverflow.Ellipsis)
        }
        if (selectionMode) FileSelectionMark(selected, Modifier.size(CloudSpacing.touch))
        else IconButton(onClick = { onLong(file) },
            modifier = Modifier.size(CloudSpacing.touch).semantics { contentDescription = selectLabel }) {
            FileSelectionMark(selected, Modifier)
        }
    }
}

@Composable
private fun GridFilePreview(file: DriveFile, thumbnailClient: OkHttpClient?, selected: Boolean, selectLabel: String,
    resolveThumbnail: (suspend (DriveFile) -> List<String>)?, onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var previewLoaded by remember(file, thumbnailClient) { mutableStateOf(false) }
    val preview = Modifier.fillMaxWidth().aspectRatio(4f / 3f)
    Box {
        if (file.directory) {
            Box(preview.background(colors.surfaceContainerHigh, MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_cloud_folder), null,
                    Modifier.fillMaxWidth(0.56f).aspectRatio(28f / 24f), tint = Color.Unspecified)
            }
        } else {
            FileThumbnail(file, thumbnailClient, preview, includeOtherTypes = true, resolveThumbnail = resolveThumbnail,
                onPreviewLoaded = { previewLoaded = true })
        }
        // Compose expands the touch target around the compact corner control.
        Box(Modifier.align(Alignment.TopEnd).size(32.dp).clip(CircleShape)
            .toggleable(value = selected, role = Role.Checkbox, onValueChange = { onSelect() })
            .semantics { contentDescription = selectLabel }, contentAlignment = Alignment.Center) {
            val mark = if (previewLoaded) Modifier.size(20.dp).background(colors.surface.copy(alpha = 0.92f), CircleShape)
                else Modifier
            FileSelectionMark(selected, mark, outlineColor = colors.outline)
        }
    }
}

@Composable
internal fun FileThumbnail(file: DriveFile, thumbnailClient: OkHttpClient?, modifier: Modifier,
    includeOtherTypes: Boolean = false, resolveThumbnail: (suspend (DriveFile) -> List<String>)? = null,
    onPreviewLoaded: () -> Unit = {},
    onUnavailable: () -> Unit = {},
) {
    val kind = file.kind
    val media = kind == FileKind.Image || kind == FileKind.Video
    val listed = remember(file) { file.thumbnailUrls }
    if (!media && (!includeOtherTypes || listed.isEmpty())) {
        FileArtwork(file.name, kind, modifier)
        return
    }
    val context = LocalContext.current
    var failedUrls by remember(file, thumbnailClient) { mutableStateOf(emptySet<String>()) }
    var refreshed by remember(file, thumbnailClient) { mutableStateOf(emptyList<String>()) }
    var loaded by remember(file, thumbnailClient) { mutableStateOf<String?>(null) }
    val listedUnavailable = listed.all(failedUrls::contains)
    if (media && resolveThumbnail != null) {
        LaunchedEffect(file, thumbnailClient, listedUnavailable) {
            if (listedUnavailable) refreshed = resolveThumbnail(file)
        }
    }
    val thumbnail = listed.firstOrNull { it !in failedUrls } ?: refreshed.firstOrNull { it !in failedUrls }
    FileArtwork(file.name, kind, modifier, showIcon = thumbnail == null || loaded != thumbnail) {
        if (thumbnail != null) {
            val request = remember(context, thumbnail, thumbnailClient) {
                ImageRequest.Builder(context).data(thumbnail).apply {
                    if (thumbnailClient != null) {
                        extras[ThumbnailHttpClient] = thumbnailClient
                        memoryCacheKey("thumbnail:$thumbnail")
                    }
                }.build()
            }
            AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                onSuccess = { loaded = thumbnail; onPreviewLoaded() },
                onError = {
                    failedUrls = failedUrls + thumbnail
                    if (listed.all(failedUrls::contains) && refreshed.all(failedUrls::contains)) onUnavailable()
                })
        }
    }
}

@Composable
internal fun ImageDialog(model: CloudModel, file: DriveFile, close: () -> Unit) {
    val context = LocalContext.current
    var source by remember { mutableStateOf<String?>(null) }
    var loader by remember { mutableStateOf<ImageLoader?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val currentLoader = loader
    DisposableEffect(currentLoader) { onDispose { currentLoader?.shutdown() } }
    LaunchedEffect(file) {
        try {
            val session = model.current()
            source = model.api.downloadUrl(file).toString()
            val client = model.api.mediaClient(session)
            loader = ImageLoader.Builder(context)
                .components { add(OkHttpNetworkFetcherFactory(client)) }
                .diskCache(null).memoryCache(null).build()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = errorMessage(e)
        }
    }
    CloudDialog(onDismissRequest = close, title = { Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Box(Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 480.dp), contentAlignment = Alignment.Center) {
                when {
                    failure != null -> Text(failure.orEmpty())
                    source == null || currentLoader == null -> LoadingSpinner()
                    else -> AsyncImage(source, file.name, currentLoader,
                        Modifier.fillMaxWidth().height(360.dp), contentScale = ContentScale.Fit,
                        onError = { failure = "这张图片无法预览" })
                }
            }
        }, confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.close)) } })
}
