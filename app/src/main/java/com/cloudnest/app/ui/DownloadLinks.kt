package com.cloudnest.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cloudnest.app.R
import com.cloudnest.app.data.BaiduApi
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.ExportedDownloadLinks
import com.cloudnest.app.errorMessage
import kotlinx.coroutines.CancellationException

@Composable
internal fun DownloadLinksSheet(api: BaiduApi, accountId: String, files: List<DriveFile>, close: () -> Unit) {
    val context = LocalContext.current
    var attempt by remember(files, accountId) { mutableIntStateOf(0) }
    var links by remember(files, accountId, attempt) { mutableStateOf<ExportedDownloadLinks?>(null) }
    var failure by remember(files, accountId, attempt) { mutableStateOf<String?>(null) }
    LaunchedEffect(files, accountId, attempt) {
        try {
            links = api.downloadLinks(api.active(accountId), files)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = errorMessage(e)
        }
    }
    fun copy(text: String) = copyLink(context, text)
    val results = links
    val available = results?.urls.orEmpty().filterNotNull()
    val canRetry = failure != null || results?.urls?.any { it == null } == true
    CloudSheet(close, scroll = false, header = { dismiss -> SheetHeading(stringResource(R.string.download_links), dismiss) },
        footer = if (available.isNotEmpty() || canRetry) { _ ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (canRetry) TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.retry)) }
                if (available.isNotEmpty()) {
                    TextButton(onClick = { copy(available.joinToString("\n")) }) {
                        Text(stringResource(if (available.size == 1) R.string.copy_download_link else R.string.copy_download_links))
                    }
                }
            }
        } else null,
    ) { _ ->
        when {
            failure != null -> Text(failure.orEmpty(), color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(vertical = 12.dp))
            results == null -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.fetching_download_links), Modifier.padding(vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium)
            }
            else -> LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                if (available.isNotEmpty()) item {
                    Text(stringResource(R.string.download_links_user_agent), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { copy(results.userAgent) }) { Text(stringResource(R.string.copy_download_user_agent)) }
                }
                items(files.size, key = { files[it].path }) { index ->
                    val file = files[index]
                    val url = results.urls[index]
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(file.name, style = MaterialTheme.typography.bodyLarge)
                            Text(url?.toString() ?: stringResource(R.string.download_link_unavailable),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (url == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        if (url != null && available.size > 1) {
                            IconButton(onClick = { copy(url.toString()) }) {
                                Icon(Icons.Outlined.ContentCopy, stringResource(R.string.copy_named_download_link, file.name))
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun copyLink(context: Context, text: String, @StringRes label: Int = R.string.download_links) {
    val clip = ClipData.newPlainText(context.getString(label), text)
    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    if (android.os.Build.VERSION.SDK_INT < 33) {
        Toast.makeText(context, R.string.download_links_copied, Toast.LENGTH_SHORT).show()
    }
}
