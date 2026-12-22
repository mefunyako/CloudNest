package com.cloudnest.app.ui

import android.Manifest.permission
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.os.Build.VERSION.SDK_INT
import android.provider.MediaStore
import android.provider.MediaStore.Video.Media
import android.provider.Settings
import android.text.format.DateUtils
import android.util.Size
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.cloudnest.app.transfer.UploadSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.Collator

private enum class VideoAccess { None, Selected, All }
private data class VideoAlbum(val id: String, val name: String)
private data class LocalVideo(val uri: Uri, val name: String, val duration: Long, val album: VideoAlbum)

private fun videoReadPermission(): String =
    if (SDK_INT >= 33) permission.READ_MEDIA_VIDEO else permission.READ_EXTERNAL_STORAGE

private fun Context.videoAccess(): VideoAccess = when {
    checkSelfPermission(videoReadPermission()) == PERMISSION_GRANTED -> VideoAccess.All
    SDK_INT >= 34 && checkSelfPermission(permission.READ_MEDIA_VISUAL_USER_SELECTED) == PERMISSION_GRANTED ->
        VideoAccess.Selected
    else -> VideoAccess.None
}

private suspend fun listVideos(resolver: ContentResolver): List<LocalVideo> {
    val collection = Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    val columns = arrayOf(Media._ID, Media.DISPLAY_NAME, Media.DURATION, Media.VOLUME_NAME,
        Media.RELATIVE_PATH, Media.BUCKET_ID, Media.BUCKET_DISPLAY_NAME)
    val coroutine = currentCoroutineContext()
    return resolver.query(collection, columns, null, null, "${Media.DATE_ADDED} DESC, ${Media._ID} DESC")?.use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                coroutine.ensureActive()
                val volume = cursor.getString(3) ?: MediaStore.VOLUME_EXTERNAL
                val uri = ContentUris.withAppendedId(Media.getContentUri(volume), cursor.getLong(0))
                val path = cursor.getString(4).orEmpty().trimEnd('/')
                val bucket = cursor.getString(5).orEmpty()
                val albumName = cursor.getString(6)?.takeIf(String::isNotBlank)
                    ?: path.substringAfterLast('/').ifBlank { "其他视频" }
                val album = VideoAlbum("$volume/${path.ifBlank { bucket }}", albumName)
                add(LocalVideo(uri, cursor.getString(1)?.takeIf(String::isNotBlank) ?: "视频", cursor.getLong(2), album))
            }
        }
    } ?: throw IOException("无法读取手机视频")
}

@Composable
internal fun VideoUploadPicker(close: () -> Unit, upload: (List<UploadSource>) -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val resolver = context.contentResolver
    var access by remember(context) { mutableStateOf(context.videoAccess()) }
    var revision by remember { mutableIntStateOf(0) }
    var permissionBlocked by rememberSaveable { mutableStateOf(false) }
    val requestAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = context.videoAccess()
        permissionBlocked = access == VideoAccess.None && activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, videoReadPermission())
        revision++
    }
    fun requestVideoAccess() {
        val permissions = if (SDK_INT >= 34) arrayOf(permission.READ_MEDIA_VIDEO, permission.READ_MEDIA_VISUAL_USER_SELECTED)
            else arrayOf(videoReadPermission())
        requestAccess.launch(permissions)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        access = context.videoAccess()
        if (access != VideoAccess.None) permissionBlocked = false
        revision++
    }
    var videos by remember(resolver, access, revision) { mutableStateOf<List<LocalVideo>?>(null) }
    var failed by remember(resolver, access, revision) { mutableStateOf(false) }
    LaunchedEffect(resolver, access, revision) {
        if (access == VideoAccess.None) return@LaunchedEffect
        try {
            videos = withContext(Dispatchers.IO) { listVideos(resolver) }
        } catch (_: SecurityException) {
            access = context.videoAccess()
            failed = true
        } catch (_: IOException) {
            failed = true
        }
    }

    var albumId by rememberSaveable { mutableStateOf<String?>(null) }
    var selection by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val albums = remember(videos) {
        val collator = Collator.getInstance()
        videos.orEmpty().map(LocalVideo::album).distinctBy(VideoAlbum::id)
            .sortedWith { first, second -> collator.compare(first.name, second.name) }
    }
    val album = albums.firstOrNull { it.id == albumId }
    val shown = remember(videos, album) { videos.orEmpty().filter { album == null || it.album.id == album.id } }
    val available = remember(videos) { videos.orEmpty().associateBy { it.uri.toString() } }
    val checked = remember(selection, available) { selection.mapNotNull(available::get) }
    val selectedUris = remember(selection) { selection.toHashSet() }
    LaunchedEffect(videos) {
        if (videos != null) {
            selection = selection.filter(available::containsKey)
            if (album == null) albumId = null
        }
    }

    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                    Text("选择视频", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                }
                if (access != VideoAccess.None) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = CloudSpacing.gutter, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(CloudSpacing.gap), verticalAlignment = Alignment.CenterVertically) {
                        VideoAlbumMenu(albums, album, { albumId = it?.id }, Modifier.weight(1f))
                        if (access == VideoAccess.Selected) TextButton(onClick = ::requestVideoAccess) { Text("管理权限") }
                    }
                    HorizontalDivider()
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when {
                        access == VideoAccess.None -> VideoPickerMessage(
                            "允许访问后即可按相册选择视频",
                            if (permissionBlocked) "前往设置" else "允许访问视频",
                        ) {
                            if (permissionBlocked) {
                                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null)))
                            } else requestVideoAccess()
                        }
                        failed -> VideoPickerMessage("无法读取手机视频", "重试") { revision++ }
                        videos == null -> LoadingSpinner()
                        shown.isEmpty() -> VideoPickerMessage(
                            if (access == VideoAccess.Selected) "没有获准访问的视频" else "手机中没有视频")
                        else -> key(album?.id) {
                            LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(CloudSpacing.gutter),
                                horizontalArrangement = Arrangement.spacedBy(CloudSpacing.gap),
                                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(shown, key = { it.uri.toString() }) { video ->
                                    val uri = video.uri.toString()
                                    VideoThumbnail(video, uri in selectedUris) {
                                        selection = if (uri in selectedUris) selection - uri else selection + uri
                                    }
                                }
                            }
                        }
                    }
                }
                if (access != VideoAccess.None) {
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().padding(horizontal = CloudSpacing.gutter, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(CloudSpacing.gap)) {
                        Text("已选 ${checked.size} 项", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(enabled = checked.isNotEmpty(), onClick = { upload(checked.map { UploadSource(it.uri, videoLibrary = true) }) }) {
                            Text("上传")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoAlbumMenu(albums: List<VideoAlbum>, album: VideoAlbum?, select: (VideoAlbum?) -> Unit, modifier: Modifier) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { expanded = true }, enabled = albums.isNotEmpty()) {
            Text(album?.name ?: "全部视频", Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Filled.ArrowDropDown, "切换相册", Modifier.padding(start = 4.dp))
        }
        CloudMenu(expanded && albums.isNotEmpty(), { expanded = false }) {
            (listOf(null) + albums).forEach { item ->
                CompactMenuItem(
                    item?.name ?: "全部视频", maxLines = 1,
                    trailing = if (item == album) ({ Icon(Icons.Filled.Check, "当前相册", Modifier.size(16.dp)) }) else null,
                    onClick = { expanded = false; select(item) },
                )
            }
        }
    }
}

@Composable
private fun VideoPickerMessage(message: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.padding(CloudSpacing.gutter), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CloudSpacing.gap)) {
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        if (action != null) Button(onClick = onAction) { Text(action) }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private val thumbnailDispatcher = Dispatchers.IO.limitedParallelism(4)

@Composable
private fun VideoThumbnail(video: LocalVideo, selected: Boolean, toggle: () -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val thumbnail by produceState<ImageBitmap?>(null, resolver, video.uri) {
        value = withContext(thumbnailDispatcher) {
            try {
                resolver.loadThumbnail(video.uri, Size(384, 384), null).asImageBitmap()
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }
    }
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    Column(Modifier.clip(shape).toggleable(selected, role = Role.Checkbox, onValueChange = { toggle() })) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.25f).clip(shape).background(colors.surfaceVariant),
            contentAlignment = Alignment.Center) {
            val image = thumbnail
            if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Icon(Icons.Outlined.Movie, null, tint = colors.onSurfaceVariant)
            if (video.duration > 0) {
                Text(DateUtils.formatElapsedTime(video.duration / 1000), Modifier.align(Alignment.BottomEnd)
                    .padding(5.dp).background(Color.Black.copy(alpha = 0.76f), MaterialTheme.shapes.extraSmall)
                    .padding(horizontal = 6.dp, vertical = 1.dp),
                    color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
            if (selected) {
                Surface(Modifier.align(Alignment.TopEnd).padding(5.dp).size(24.dp),
                    shape = MaterialTheme.shapes.extraSmall, color = colors.primary, contentColor = colors.onPrimary) {
                    Icon(Icons.Filled.Check, null, Modifier.padding(3.dp))
                }
            }
        }
        Text(video.name, Modifier.padding(horizontal = 3.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
