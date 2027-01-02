package com.cloudnest.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.cloudnest.app.R
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.DrivePage
import com.cloudnest.app.data.parentPath
import kotlinx.coroutines.launch

@Composable
internal fun FolderDialog(title: String, close: () -> Unit, listFolders: suspend (String, Int) -> DrivePage,
    maxHeight: Dp = Dp.Unspecified, showClose: Boolean = true, initialPath: String = "/",
    options: (@Composable () -> Unit)? = null, choose: (String) -> Unit,
) {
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
        options?.invoke()
        FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { dismiss {} }) { Text("取消") }
            CloudButton(if (path == "/") "选择根目录" else "选择此文件夹", { choose(path) })
        }
    }
}

@Composable
internal fun SaveLocationField(folder: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    CloudCard(modifier) {
        CloudRow(stringResource(R.string.save_to), folder, Icons.Outlined.Folder, onClick)
    }
}

@Composable
internal fun SaveLocationDialog(close: () -> Unit, listFolders: suspend (String, Int) -> DrivePage,
    initialPath: String = "/", options: (@Composable () -> Unit)? = null, choose: (String) -> Unit,
) {
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    FolderDialog(stringResource(R.string.save_to), close, listFolders, maxHeight = windowHeight * 0.60f,
        showClose = false, initialPath = initialPath, options = options, choose = choose)
}
