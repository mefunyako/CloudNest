package com.cloudnest.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cloudnest.app.CloudModel
import com.cloudnest.app.R
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.DrivePage
import com.cloudnest.app.data.ShareLink
import com.cloudnest.app.data.SharedFolder
import com.cloudnest.app.data.parentPath
import com.cloudnest.app.errorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun FolderDialog(title: String, close: () -> Unit, listFolders: suspend (String, Int) -> DrivePage,
    maxHeight: Dp = Dp.Unspecified, showClose: Boolean = true, initialPath: String = "/", choose: (String) -> Unit) {
    var path by rememberSaveable(initialPath) { mutableStateOf(initialPath) }
    val scope = rememberCoroutineScope()
    val pages = remember(path) { Pages(DriveFile::path) }
    suspend fun loadFolders() {
        val directory = path
        val shown = pages.files.size
        do {
            pages.load { page -> listFolders(directory, page) }
        } while (path == directory && pages.more && !pages.loading && pages.error == null && pages.files.size == shown)
    }
    LaunchedEffect(pages) { loadFolders() }
    val heightLimited = maxHeight.isSpecified
    val sheetModifier = if (heightLimited) Modifier else Modifier.fillMaxHeight(0.82f)
    CloudSheet(close, modifier = sheetModifier, scroll = false, maxHeight = maxHeight, header = { dismiss ->
        SheetHeading(title, close = dismiss.takeIf { showClose }, leading = {
            if (path != "/") ActionIcon(Icons.AutoMirrored.Filled.ArrowBack, "返回上级目录", { path = parentPath(path) })
        })
    }) { dismiss ->
        val breadcrumbs: @Composable () -> Unit = {
            Breadcrumbs(path, { path = it }, Modifier.fillMaxWidth().heightIn(min = 42.dp))
        }
        if (!heightLimited) breadcrumbs()
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(8.dp)) {
            if (heightLimited) item { breadcrumbs() }
            if (pages.files.isEmpty() && !pages.loading && !pages.more && pages.error == null) {
                item { EmptyState("没有子文件夹", null, Icons.Outlined.Folder, Modifier.fillParentMaxSize()) }
            }
            items(pages.files, key = { it.path }) { folder ->
                CloudRow(folder.name, null, Icons.Outlined.Folder, { path = folder.path })
            }
            if (pages.more || pages.error != null) item {
                PageFooter(pages.loading, pages.error) { scope.launch { loadFolders() } }
            }
        }
        HorizontalDivider()
        FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { dismiss {} }) { Text("取消") }
            CloudButton(if (path == "/") "选择根目录" else "选择此文件夹", { choose(path) })
        }
    }
}

@Composable
internal fun SaveLocationDialog(close: () -> Unit, listFolders: suspend (String, Int) -> DrivePage,
    initialPath: String = "/", choose: (String) -> Unit,
) {
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    FolderDialog(stringResource(R.string.save_to), close, listFolders, maxHeight = windowHeight * 0.60f,
        showClose = false, initialPath = initialPath, choose = choose)
}

@Composable
internal fun ShareDialog(model: CloudModel, link: ShareLink, close: () -> Unit) {
    val accountId = model.session?.id ?: return
    suspend fun current() = model.api.active(accountId)
    var code by rememberSaveable { mutableStateOf(link.code) }
    var directories by rememberSaveable { mutableStateOf(emptyList<Pair<String, String>>()) }
    val dir = directories.lastOrNull()?.first ?: "/"
    var folder by remember(code) { mutableStateOf<SharedFolder?>(null) }
    var picked by remember(dir, code) { mutableStateOf(emptySet<String>()) }
    var choose by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    val pages = remember(dir, code) { Pages(DriveFile::path) }
    val readyToLoad = code.isEmpty() || code.length == 4
    val scope = rememberCoroutineScope()
    suspend fun load(page: Int): DrivePage {
        val data = model.api.shared(current(), link, code, dir, page, folder)
        folder = data
        return DrivePage(data.files, data.more)
    }
    LaunchedEffect(pages) { if (readyToLoad) pages.load(fetch = ::load) }
    DriveDialog({ if (!saving) close() }) {
        Box(Modifier.fillMaxWidth().padding(start = if (directories.isEmpty()) 16.dp else 6.dp, end = 6.dp, top = 4.dp)) {
            SheetHeading("网盘分享", leading = {
                if (directories.isNotEmpty()) ActionIcon(Icons.AutoMirrored.Filled.ArrowBack, "返回上级目录",
                    { directories = directories.dropLast(1) }, enabled = !saving)
            }, trailing = {
                ActionIcon(Icons.Outlined.Close, "关闭分享", close, enabled = !saving)
            })
        }
        if (folder == null) OutlinedTextField(code, { value ->
            val next = value.filter { it in '0'..'9' || it in 'a'..'z' || it in 'A'..'Z' }.take(4)
            if (next != code) {
                directories = emptyList()
                code = next
                saveError = null
            }
        }, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp), label = { Text("提取码") },
            placeholder = { Text("输入四位后自动加载") }, shape = MaterialTheme.shapes.small, singleLine = true, enabled = !saving,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done))
        if (directories.isNotEmpty()) Breadcrumbs(directories, { path ->
            val index = directories.indexOfFirst { it.first == path }
            directories = directories.take(index + 1)
        }, Modifier.fillMaxWidth())
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        saveError?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }
        Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
            fun toggle(path: String) {
                picked = if (path in picked) picked - path else picked + path
            }
            if (readyToLoad) {
                FileListing(pages.files, pages.loading, pages.error, pages.more, false, picked, null,
                    emptyText = "分享中没有文件",
                    onClick = { file ->
                        if (file.directory && picked.isEmpty()) directories = directories + (file.path to file.name)
                        else toggle(file.path)
                    },
                    onLong = { toggle(it.path) },
                    load = { scope.launch { pages.load(fetch = ::load) } }, compact = true)
            } else Text("请输入完整提取码", Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider()
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text(if (picked.isEmpty()) "选择要保存的资源" else "已选 ${picked.size} 项",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(enabled = pages.files.isNotEmpty() && !saving, onClick = {
                picked = if (picked.size == pages.files.size) emptySet() else pages.files.map { it.path }.toSet()
            }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                Text(if (picked.isNotEmpty() && picked.size == pages.files.size) "取消全选" else "全选")
            }
            Button(onClick = { choose = true }, enabled = picked.isNotEmpty() && !saving && folder != null,
                shape = MaterialTheme.shapes.small, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                Text("保存到网盘")
            }
        }
    }
    if (choose) {
        SaveLocationDialog({ choose = false },
            listFolders = { path, page -> model.api.shareTargets(current(), path, page, folder?.webAccess) }) { target ->
            val source = folder ?: return@SaveLocationDialog
            val files = pages.files.filter { it.path in picked }
            choose = false
            saving = true
            saveError = null
            scope.launch {
                try {
                    model.api.saveShare(current(), link, source, files, target)
                    model.refresh()
                    model.loadAccount()
                    model.showError("已保存到网盘")
                    close()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    saveError = errorMessage(e)
                } finally {
                    saving = false
                }
            }
        }
    }
}

@Composable
private fun DriveDialog(close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center) {
            Surface(Modifier.widthIn(max = 480.dp).fillMaxWidth().heightIn(max = minOf(maxHeight * 0.80f, 560.dp)),
                shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surface) {
                Column(content = content)
            }
        }
    }
}
