package com.cloudnest.app.ui

import android.media.MediaMetadataRetriever
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.work.WorkInfo
import coil3.compose.AsyncImage
import com.cloudnest.app.data.BaiduApi
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.DriveSession
import com.cloudnest.app.data.FileKind
import com.cloudnest.app.data.fileKind
import com.cloudnest.app.transfer.TransferItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

private val transferThumbnailDispatcher = Dispatchers.IO.limitedParallelism(3)

@Composable
internal fun TransferThumbnail(item: TransferItem, api: BaiduApi, session: DriveSession?, modifier: Modifier) {
    val spec = item.spec
    val kind = fileKind(spec.name, spec.folder)
    if (kind != FileKind.Image && kind != FileKind.Video) {
        FileArtwork(spec.name, kind, modifier)
        return
    }
    val local = if (spec.upload) spec.source else item.local
    var localFailed by remember(spec.id, local) { mutableStateOf(false) }
    when {
        local != null && !localFailed -> LocalTransferThumbnail(spec.name, local, kind, modifier) { localFailed = true }
        session?.id == spec.session && (!spec.upload || item.state == WorkInfo.State.SUCCEEDED) -> {
            val file = remember(spec) {
                DriveFile(spec.fileId, spec.path, spec.name, false, spec.size, 0, spec.thumbnail)
            }
            val client = remember(api, session) { api.thumbnailClient(session) }
            var refresh by remember(file, session) { mutableStateOf(file.thumbnail == null) }
            val preview by produceState(file, file, session, refresh) {
                value = if (refresh) api.fileMetadata(session, listOf(file)).firstOrNull() ?: file else file
            }
            FileThumbnail(preview, client, modifier, onUnavailable = { refresh = true })
        }
        else -> FileArtwork(spec.name, kind, modifier)
    }
}

@Composable
private fun LocalTransferThumbnail(name: String, source: String, kind: FileKind, modifier: Modifier, onUnavailable: () -> Unit) {
    val context = LocalContext.current
    val uri = remember(source) { source.toUri() }
    if (kind == FileKind.Image) {
        FileArtwork(name, kind, modifier) {
            AsyncImage(uri, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { onUnavailable() })
        }
        return
    }
    val thumbnail by produceState<ImageBitmap?>(null, context, uri) {
        value = withContext(transferThumbnailDispatcher) {
            val bitmap = try {
                context.contentResolver.loadThumbnail(uri, Size(144, 144), null)
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            (bitmap ?: runCatching {
                // Some document providers expose the video but do not implement loadThumbnail.
                MediaMetadataRetriever().use { retriever ->
                    retriever.setDataSource(context, uri)
                    retriever.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 144, 144)
                }
            }.getOrNull())?.asImageBitmap()
        }
        if (value == null) onUnavailable()
    }
    FileArtwork(name, kind, modifier) {
        val image = thumbnail
        if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}
