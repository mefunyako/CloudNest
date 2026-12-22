package com.cloudnest.app.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import com.cloudnest.app.data.fileKind
import com.cloudnest.app.transfer.UploadSource
import com.cloudnest.app.transfer.uploadDocumentUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.Serializable
import java.text.Collator

private data class LocalDocument(val id: String, val name: String, val directory: Boolean, val size: Long) : Serializable
private data class CheckedDocument(val uri: String, val directory: Boolean, val parents: List<String>) : Serializable

private fun documentKey(authority: String?, id: String) = "$authority/$id"

private fun listDocuments(resolver: ContentResolver, root: Uri, parent: String): List<LocalDocument> {
    val uri = DocumentsContract.buildChildDocumentsUriUsingTree(root, parent)
    val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE, Document.COLUMN_FLAGS)
    val documents = resolver.query(uri, columns, null, null, null)?.use { cursor ->
        buildList<LocalDocument> {
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                if (cursor.getInt(4) and Document.FLAG_VIRTUAL_DOCUMENT != 0) continue
                add(LocalDocument(id, cursor.getString(1) ?: id, cursor.getString(2) == Document.MIME_TYPE_DIR,
                    if (cursor.isNull(3)) -1L else cursor.getLong(3)))
            }
        }
    } ?: throw IOException("无法读取该文件夹")
    val names = Collator.getInstance()
    return documents.distinctBy(LocalDocument::id)
        .sortedWith(compareByDescending<LocalDocument> { it.directory }.thenComparator { a, b -> names.compare(a.name, b.name) })
}

@Composable
internal fun LocalUploadPicker(root: Uri?, visible: Boolean, error: String?, addedFiles: List<String>, close: () -> Unit,
    changeLocation: () -> Unit, addFiles: () -> Unit, removeAddedFile: (String) -> Unit, upload: (List<UploadSource>) -> Unit,
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val resolver = context.contentResolver
    val rootId = remember(root) { root?.let(DocumentsContract::getTreeDocumentId) }
    var folders by rememberSaveable(root) { mutableStateOf(emptyList<LocalDocument>()) }
    var checked by rememberSaveable { mutableStateOf(emptyMap<String, CheckedDocument>()) }
    var retry by remember { mutableIntStateOf(0) }
    var locationsOpen by remember { mutableStateOf(false) }
    val parent = folders.lastOrNull()?.id ?: rootId
    val directoryIds = listOfNotNull(rootId) + folders.map(LocalDocument::id)
    val directoryKeys = directoryIds.map { documentKey(root?.authority, it) }
    val addedKeys = remember(addedFiles) {
        addedFiles.associateBy { value ->
            val uri = value.toUri()
            documentKey(uri.authority, runCatching { DocumentsContract.getDocumentId(uri) }.getOrDefault(value))
        }
    }
    val addedNames by produceState(emptyMap<String, String>(), addedFiles) {
        value = withContext(Dispatchers.IO) {
            addedFiles.associateWith { value ->
                runCatching {
                    resolver.query(value.toUri(), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                }.getOrNull() ?: "本机文件"
            }
        }
    }
    val rootName by produceState("本机文件", root) {
        value = withContext(Dispatchers.IO) {
            root?.let { uri ->
                runCatching {
                    resolver.query(uri.uploadDocumentUri(), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null }
                }.getOrNull()
            } ?: "本机文件"
        }
    }
    var entries by remember(root, parent, retry) { mutableStateOf<List<LocalDocument>?>(null) }
    var failure by remember(root, parent, retry) { mutableStateOf(false) }
    LaunchedEffect(root, parent, retry) {
        if (root == null || parent == null) return@LaunchedEffect
        try {
            entries = withContext(Dispatchers.IO) { listDocuments(resolver, root, parent) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failure = true
        }
    }
    fun goBack() {
        if (folders.isEmpty()) close() else folders = folders.dropLast(1)
    }
    fun toggle(entry: LocalDocument, parents: List<String> = directoryKeys) {
        if (root == null) return
        val key = documentKey(root.authority, entry.id)
        val added = addedKeys[key]
        if (key in checked || added != null) {
            checked = checked - key
            if (added != null) removeAddedFile(added)
        } else {
            val uri = DocumentsContract.buildDocumentUriUsingTree(root, entry.id)
            checked = checked + (key to CheckedDocument(uri.toString(), entry.directory, parents))
        }
    }
    val selected = checked.filterValues { entry -> entry.parents.none { checked[it]?.directory == true } }
    val extra = addedKeys.filterKeys { it !in selected }.values
    val selectedCount = selected.size + extra.size

    if (!visible) return
    Dialog(onDismissRequest = ::goBack, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = ::goBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                    Text("本机文件", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    if (root != null) Box {
                        IconButton(onClick = { locationsOpen = true }) { Icon(Icons.Outlined.MoreHoriz, "其他位置") }
                        CloudMenu(locationsOpen, { locationsOpen = false }) {
                            CompactMenuItem("更换位置", onClick = {
                                locationsOpen = false
                                changeLocation()
                            })
                            CompactMenuItem("从其他位置添加文件", onClick = {
                                locationsOpen = false
                                addFiles()
                            })
                        }
                    }
                }
                if (parent != null) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text((listOf(rootName) + folders.map(LocalDocument::name)).joinToString(" / "),
                        Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    val parents = directoryKeys.dropLast(1)
                    val covered = parents.any { checked[it]?.directory == true }
                    Checkbox(checked = covered || directoryKeys.last() in checked, enabled = !covered,
                        modifier = Modifier.semantics { contentDescription = "选择当前文件夹" },
                        onCheckedChange = {
                            toggle(LocalDocument(parent, folders.lastOrNull()?.name ?: rootName, true, -1L), parents)
                        })
                }
                HorizontalDivider()
                if (error != null) Text(error, Modifier.padding(horizontal = CloudSpacing.gutter, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when {
                        root == null && extra.isEmpty() -> Column(Modifier.padding(horizontal = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("选择一个本机文件夹，即可同时勾选文件和子文件夹。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Button(onClick = changeLocation) { Text("选择访问位置") }
                            TextButton(onClick = addFiles) { Text("从其他位置添加文件") }
                        }
                        failure && extra.isEmpty() -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("无法读取该文件夹")
                            TextButton(onClick = { retry++ }) { Text("重试") }
                        }
                        entries == null && extra.isEmpty() -> LoadingSpinner()
                        entries.orEmpty().isEmpty() && extra.isEmpty() -> Text("文件夹为空", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else -> key(parent) {
                            val covered = directoryKeys.any { checked[it]?.directory == true }
                            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 4.dp)) {
                                if (root == null) item {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = CloudSpacing.gutter),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TextButton(onClick = changeLocation) { Text("选择访问位置") }
                                        TextButton(onClick = addFiles) { Text("继续添加文件") }
                                    }
                                }
                                if (extra.isNotEmpty()) {
                                    item {
                                        Text("已添加的文件", Modifier.padding(start = CloudSpacing.gutter, top = 8.dp),
                                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    items(extra.toList(), key = { "external:$it" }) { uri ->
                                        val name = addedNames[uri] ?: "本机文件"
                                        Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(start = CloudSpacing.gutter),
                                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            FileArtwork(name, fileKind(name), Modifier.size(36.dp))
                                            Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.titleSmall)
                                            Checkbox(checked = true, onCheckedChange = { removeAddedFile(uri) },
                                                modifier = Modifier.semantics { contentDescription = "选择 $name" })
                                        }
                                        HorizontalDivider(Modifier.padding(start = 62.dp))
                                    }
                                }
                                if (failure) item {
                                    Row(Modifier.padding(horizontal = CloudSpacing.gutter), verticalAlignment = Alignment.CenterVertically) {
                                        Text("无法读取该文件夹", Modifier.weight(1f))
                                        TextButton(onClick = { retry++ }) { Text("重试") }
                                    }
                                }
                                items(entries.orEmpty(), key = LocalDocument::id) { entry ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Row(Modifier.weight(1f).heightIn(min = 58.dp).clickable(
                                            enabled = entry.directory || !covered,
                                            onClickLabel = if (entry.directory) "打开文件夹" else "选择文件",
                                            onClick = { if (entry.directory) folders = folders + entry else toggle(entry) },
                                        ).padding(start = 16.dp, end = 4.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically) {
                                            FileArtwork(entry.name, fileKind(entry.name, entry.directory), Modifier.size(36.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                    style = MaterialTheme.typography.titleSmall)
                                                if (entry.size >= 0 && !entry.directory) Text(formatByteSize(entry.size, locale),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    style = MaterialTheme.typography.bodySmall)
                                            }
                                            if (entry.directory) Icon(Icons.Outlined.FolderOpen, null,
                                                Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        val key = documentKey(root?.authority, entry.id)
                                        Checkbox(checked = covered || key in checked || key in addedKeys, enabled = !covered,
                                            modifier = Modifier.semantics { contentDescription = "选择 ${entry.name}" },
                                            onCheckedChange = { toggle(entry) })
                                    }
                                    HorizontalDivider(Modifier.padding(start = 62.dp))
                                }
                            }
                        }
                    }
                }
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("已选 $selectedCount 项", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(enabled = selectedCount > 0, onClick = {
                        val local = selected.values.map { UploadSource(it.uri.toUri(), it.directory) }
                        upload(local + extra.map { UploadSource(it.toUri()) })
                    }) { Text("上传") }
                }
            }
        }
    }
}
