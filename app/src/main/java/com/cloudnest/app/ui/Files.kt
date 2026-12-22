package com.cloudnest.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import com.cloudnest.app.data.childPath
import com.cloudnest.app.data.parentPath
import com.cloudnest.app.errorMessage
import com.cloudnest.app.player.PlayerActivity
import com.cloudnest.app.player.AudioPlayback
import com.cloudnest.app.transfer.UploadSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.IOException
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FileBrowser(model: CloudModel, browser: FileBrowserState, onShare: (String) -> Unit,
    openLink: () -> Unit, openOffline: () -> Unit, requestNotifications: () -> Unit,
) {
    val accountId = model.session?.id ?: return
    val active = LocalPageActive.current
    suspend fun current() = model.api.active(accountId)
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var path by rememberSaveable { mutableStateOf("/") }
    var order by rememberSaveable { mutableStateOf("name") }
    var desc by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf(false) }
    val input = rememberTextFieldState()
    var keyword by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(input) {
        snapshotFlow { input.text.isBlank() }.collect { blank ->
            if (blank) keyword = ""
        }
    }
    var historySelection by remember { mutableStateOf(emptySet<String>()) }
    var add by remember { mutableStateOf(false) }
    var hideAdd by remember(path, order, desc, model.grid) { mutableStateOf(false) }
    val scroll = rememberFileScroll(path) { hideAdd = it }
    var image by remember { mutableStateOf<DriveFile?>(null) }
    val infoCache = remember(model.refreshing) { FileInfoCache() }
    val pages = remember(path, order, desc, search, keyword) { Pages() }
    val latestPages by rememberUpdatedState(pages)
    var pulling by remember(pages) { mutableStateOf(false) }
    val activeSearch = search && keyword.isNotBlank()
    suspend fun fetch(page: Int) = if (activeSearch) model.api.search(current(), keyword)
        else model.api.list(current(), path, page, order, desc)
    val showHistory = search && !activeSearch
    LaunchedEffect(pages, model.refreshing) {
        if (!showHistory) {
            pages.load(reset = true, ::fetch)
            if (!pages.loading && latestPages === pages && pages.error == null) browser.retain(pages.files)
        }
    }
    LaunchedEffect(pages, pages.loading, pages.more, pages.files, pages.error) {
        if (!search && !pages.loading && !pages.more && pages.error == null) infoCache.saveListing(path, pages.files)
    }
    var uploadDestination by rememberSaveable { mutableStateOf<String?>(null) }
    var showUploadPicker by rememberSaveable { mutableStateOf(false) }
    var showVideoPicker by rememberSaveable { mutableStateOf(false) }
    var systemPickerOpen by rememberSaveable { mutableStateOf(false) }
    var addedUploadFiles by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var filePickerError by rememberSaveable { mutableStateOf<String?>(null) }
    val uploadPreferences = remember(context) { context.getSharedPreferences("upload_picker", Context.MODE_PRIVATE) }
    var grantedLocation by remember(context) {
        val saved = uploadPreferences.getString("location", null)?.let(Uri::parse)
        mutableStateOf(saved?.takeIf { uri -> context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission } })
    }
    fun closeFileUpload() {
        showUploadPicker = false
        addedUploadFiles = emptyList()
        filePickerError = null
        uploadDestination = null
    }
    fun queueUpload(sources: List<UploadSource>) {
        val destination = uploadDestination
        closeFileUpload()
        showVideoPicker = false
        if (destination != null && sources.isNotEmpty()) {
            requestNotifications()
            model.upload(destination, sources)
        }
    }
    val upload = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        systemPickerOpen = false
        if (showUploadPicker) addedUploadFiles = (addedUploadFiles + uris.map(Uri::toString)).distinct()
    }
    val authorizeLocation = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        systemPickerOpen = false
        if (showUploadPicker && uri != null) {
            val resolver = context.contentResolver
            val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
            val grant = runCatching { resolver.takePersistableUriPermission(uri, read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                .recoverCatching { resolver.takePersistableUriPermission(uri, read) }
            if (grant.isSuccess) {
                uploadPreferences.edit().putString("location", uri.toString()).apply()
                grantedLocation = uri
            } else filePickerError = "无法访问所选位置，请重新选择。"
        }
    }
    val uploadPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        queueUpload(uris.map { UploadSource(it) })
    }
    fun openPicker(launch: () -> Unit) {
        try {
            launch()
        } catch (_: ActivityNotFoundException) {
            systemPickerOpen = false
            val message = "此设备没有可用的系统文件选择器"
            if (showUploadPicker) filePickerError = message else {
                uploadDestination = null
                model.showError(message)
            }
        } catch (_: SecurityException) {
            systemPickerOpen = false
            val message = "系统暂时无法打开文件选择器"
            if (showUploadPicker) filePickerError = message else {
                uploadDestination = null
                model.showError(message)
            }
        }
    }
    fun openSystemFilePicker(launch: () -> Unit) {
        if (systemPickerOpen) return
        filePickerError = null
        systemPickerOpen = true
        openPicker(launch)
    }
    fun closeSearch() {
        focus.clearFocus()
        keyboard?.hide()
        search = false
        input.clearText()
        keyword = ""
        historySelection = emptySet()
    }
    fun navigate(target: String) {
        closeSearch()
        path = target
        browser.clearSelection()
    }
    LaunchedEffect(active, browser.requestedPath) {
        if (active) browser.requestedPath?.let { target ->
            browser.requestedPath = null
            navigate(target)
        }
    }
    fun back() {
        when {
            add -> add = false
            browser.selecting -> browser.clearSelection()
            historySelection.isNotEmpty() -> historySelection = emptySet()
            search -> closeSearch()
            path != "/" -> navigate(parentPath(path))
        }
    }
    fun submit(value: String) {
        val clean = value.trim()
        if (clean.isBlank()) return
        keyboard?.hide()
        model.recordQuery(clean)
        browser.clearSelection()
        historySelection = emptySet()
        if (input.text.toString() != clean) input.setTextAndPlaceCursorAtEnd(clean)
        if (keyword == clean) model.refresh() else keyword = clean
    }
    fun beginSelection() {
        if (!browser.selecting) {
            focus.clearFocus()
            keyboard?.hide()
        }
    }
    fun open(file: DriveFile) {
        when (file.kind) {
            FileKind.Folder -> navigate(file.path)
            FileKind.Video, FileKind.Audio -> context.startActivity(PlayerActivity.intent(context, file, model.session?.id.orEmpty()))
            FileKind.Image -> image = file
            else -> browser.action = FileAction(FileCommand.Info.id, listOf(file))
        }
    }
    fun perform(message: String, action: suspend () -> Unit) {
        if (browser.busy) return
        browser.busy = true
        model.action {
            try {
                action()
                browser.clearSelection()
                if (model.session?.id == accountId) {
                    model.refresh()
                    model.loadAccount()
                }
                model.showError(message)
            } finally {
                browser.busy = false
            }
        }
    }
    val atRoot = path == "/"
    val selecting = browser.selecting
    val browsing = !search && !selecting
    val miniPlayer = AudioPlayback.queue?.takeIf { it.minimized && it.account == model.session?.id }
    val showMiniPlayer = miniPlayer != null && browsing && active && !add
    val files = pages.files
    val allSelected = files.isNotEmpty() && files.all { it.path in browser.selectedPaths }
    val toggleAll = { browser.toggleAll(files) }
    BackHandler(active && (add || search || selecting || !atRoot), ::back)
    LaunchedEffect(active) {
        if (!active) {
            add = false
            hideAdd = false
            browser.clearSelection()
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            AnimatedVisibility(atRoot && !search,
                enter = expandVertically(CloudMotion.tween(CloudMotion.section), expandFrom = Alignment.Top) + fadeIn(),
                exit = shrinkVertically(CloudMotion.tween(CloudMotion.section), shrinkTowards = Alignment.Top) + fadeOut(),
            ) {
                Box(Modifier.fillMaxWidth()) {
                    Box(if (selecting) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier) {
                        Header(stringResource(R.string.app_name), actions = {
                            if (atRoot && !search && !selecting) {
                                HomeOverflow(openLink, openOffline)
                            }
                        })
                    }
                    SelectionTitle(atRoot && selecting, browser.selectedFiles.size, allSelected, files.isNotEmpty(),
                        browser::clearSelection, toggleAll)
                }
            }
            Box(Modifier.fillMaxWidth()) {
                val selectionInSearchRow = (!atRoot || search) && selecting
                val hidden = if (selectionInSearchRow) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier
                Row(Modifier.fillMaxWidth().then(hidden).padding(horizontal = CloudSpacing.gutter, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!selecting) {
                        if (search) ActionIcon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), ::closeSearch)
                        else if (!atRoot) ActionIcon(Icons.AutoMirrored.Filled.ArrowBack,
                            stringResource(R.string.back_home), { navigate("/") })
                    }
                    FileSearchField(input,
                        onFocus = { search = true; hideAdd = false }, submit = { submit(input.text.toString()) },
                        modifier = Modifier.weight(1f), enabled = !selecting)
                    if (!atRoot && !search && !selecting) HomeOverflow(openLink, openOffline)
                }
                SelectionTitle(selectionInSearchRow, browser.selectedFiles.size, allSelected, files.isNotEmpty(),
                    browser::clearSelection, toggleAll)
            }
            if (!atRoot && !search) Breadcrumbs(path, ::navigate, Modifier.fillMaxWidth().heightIn(min = 44.dp)
                .padding(horizontal = CloudSpacing.gutter), ancestorColor = MaterialTheme.colorScheme.onSurfaceVariant)

            if (!search) {
                FileDisplayControls(order, desc, model.grid, onOrder = {
                    if (it == order) desc = !desc else order = it
                }, onView = { model.setGridView(!model.grid) }, enabled = !selecting)
            }

            if (browser.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (showHistory && !selecting) {
                SearchHistory(model.searchHistory, historySelection, submitQuery = ::submit,
                    toggle = { query -> historySelection = if (query in historySelection) historySelection - query else historySelection + query },
                    remove = { queries -> model.removeQueries(queries); historySelection = emptySet() },
                    selectAll = { historySelection = model.searchHistory.toSet() }, clearSelection = { historySelection = emptySet() })
            } else {
                val refreshState = rememberPullToRefreshState()
                PullToRefreshBox(isRefreshing = pulling,
                    state = refreshState,
                    indicator = {
                        PullToRefreshDefaults.Indicator(state = refreshState, isRefreshing = pulling,
                            modifier = Modifier.align(Alignment.TopCenter), color = loadingIndicatorColor())
                    },
                    onRefresh = {
                        if (!pages.loading && !pulling) {
                            infoCache.invalidate()
                            pulling = true
                            scope.launch {
                                try {
                                    pages.load(reset = true, ::fetch)
                                    if (latestPages === pages && pages.error == null) {
                                        browser.retain(pages.files)
                                    }
                                } finally {
                                    pulling = false
                                }
                            }
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth().then(if (browsing && active) Modifier.nestedScroll(scroll) else Modifier)) {
                    FileListing(files, pages.loading, pages.error, pages.more, model.grid, browser.selectedPaths, model,
                        emptyText = if (search) stringResource(R.string.no_matching_files) else stringResource(R.string.empty_folder),
                        onClick = { if (browser.selecting) browser.toggle(it, files) else open(it) },
                        onLong = { beginSelection(); browser.select(listOf(it)) },
                        load = { scope.launch { pages.load(fetch = ::fetch) } },
                        bottomPadding = LocalBottomClearance.current + (if (browsing) HomeAddClearance else 0.dp) +
                            (if (showMiniPlayer) HomeAudioClearance else 0.dp),
                        selectionMode = selecting, onSelectRange = { anchor, end ->
                            beginSelection()
                            browser.selectRange(files, anchor, end)
                        })
                }
            }
        }

        if (miniPlayer != null) HomeAudioButton(miniPlayer, showMiniPlayer)
        HomeAddMenu(visible = browsing && (add || !hideAdd), expanded = add && active,
            toggle = { add = !add }, close = { add = false },
            newFolder = { add = false; browser.action = FileAction("mkdir", emptyList()) },
            upload = {
                add = false
                uploadDestination = path
                showUploadPicker = true
            },
            uploadPhotos = {
                add = false
                uploadDestination = path
                openPicker { uploadPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            },
            uploadVideo = {
                add = false
                uploadDestination = path
                showVideoPicker = true
            })
    }

    if (!active) return
    if (showUploadPicker) LocalUploadPicker(grantedLocation, visible = !systemPickerOpen, error = filePickerError,
        addedFiles = addedUploadFiles,
        close = ::closeFileUpload,
        changeLocation = { openSystemFilePicker { authorizeLocation.launch(grantedLocation) } },
        addFiles = { openSystemFilePicker { upload.launch(arrayOf("*/*")) } },
        removeAddedFile = { addedUploadFiles = addedUploadFiles - it },
        upload = ::queueUpload)
    if (showVideoPicker) VideoUploadPicker(
        close = { showVideoPicker = false; uploadDestination = null },
        upload = ::queueUpload)
    val action = browser.action
    fun close() { browser.action = null }
    if (action != null) when (action.name) {
        "download" -> LaunchedEffect(action) {
            close()
            requestNotifications()
            model.download(action.files)
            browser.clearSelection()
        }
        "downloadLinks" -> DownloadLinksSheet(model.api, accountId, action.files, ::close)
        "mkdir", "rename" -> {
            val file = action.files.singleOrNull()
            TextDialog(if (file == null) stringResource(R.string.new_folder) else stringResource(R.string.rename), stringResource(R.string.file_name), file?.name.orEmpty(), stringResource(R.string.save), ::close) { text ->
                val valid = runCatching { childPath(if (file == null) path else parentPath(file.path), text) }
                val target = valid.getOrElse { return@TextDialog it.message ?: "名称无效" }
                close()
                perform(if (file == null) "已新建文件夹" else "已重命名") {
                    if (file == null) model.api.mkdir(current(), target)
                    else model.api.manage(current(), "rename", listOf(file), name = text)
                }
                null
            }
        }
        "batchRename" -> BatchRenameSheet(action.files, files, ::close) { changes ->
            close()
            perform(resources.getString(R.string.batch_rename_done, changes.size)) {
                try {
                    model.api.rename(current(), changes)
                } catch (e: Exception) {
                    if (model.session?.id == accountId) model.refresh()
                    throw e
                }
            }
        }
        "move", "copy" -> {
            val verb = if (action.name == "move") stringResource(R.string.move) else stringResource(R.string.copy)
            FolderDialog("${verb}到", ::close, listFolders = { path, page ->
                model.api.list(current(), path, page, "name", false, folders = true)
            }) { target ->
                if (action.files.any { parentPath(it.path) == target || (it.directory && (it.path == target || target.startsWith(it.path + "/"))) }) {
                    model.showError("请选择不同的目标文件夹")
                } else {
                    close()
                    perform("已${verb}文件") { model.api.manage(current(), action.name, action.files, target = target) }
                }
            }
        }
        "delete" -> CloudDialog(onDismissRequest = ::close, title = { Text("删除 ${action.files.size} 项？") },
            text = { Text(action.files.singleOrNull()?.name ?: "选中的文件和文件夹将从当前网盘位置移除。") },
            confirmButton = { CloudButton(stringResource(R.string.delete), {
                close()
                perform("已删除文件") { model.api.manage(current(), "delete", action.files) }
            }, danger = true) },
            dismissButton = { TextButton(onClick = ::close) { Text(stringResource(R.string.cancel)) } })
        "share" -> CloudDialog(onDismissRequest = ::close, title = { Text(stringResource(R.string.share_expiration)) },
            text = {
                Column {
                    listOf(1 to stringResource(R.string.share_one_day), 7 to stringResource(R.string.share_one_week), 0 to stringResource(R.string.share_forever)).forEach { (period, label) ->
                        ListItem(headlineContent = { Text(label) }, modifier = Modifier.clickable {
                            close()
                            browser.busy = true
                            model.action {
                                try { onShare(model.createShare(action.files, period)); browser.clearSelection() }
                                finally { browser.busy = false }
                            }
                        })
                    }
                }
            }, confirmButton = { TextButton(onClick = ::close) { Text(stringResource(R.string.cancel)) } })
        "info" -> FileInfoSheet(model, accountId, action.files, infoCache, ::close, ::navigate)
    }
    image?.let { file -> ImageDialog(model, file) { image = null } }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SearchHistory(history: List<String>, selected: Set<String>, submitQuery: (String) -> Unit,
    toggle: (String) -> Unit, remove: (Set<String>) -> Unit, selectAll: () -> Unit, clearSelection: () -> Unit,
) {
    if (history.isEmpty()) {
        EmptyState(stringResource(R.string.no_search_history), stringResource(R.string.start_search), Icons.Outlined.History)
        return
    }
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (selected.isEmpty()) stringResource(R.string.search_history) else "已选 ${selected.size} 条", Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium)
            if (selected.isEmpty()) TextButton(onClick = selectAll) { Text(stringResource(R.string.select_all)) }
            else {
                TextButton(onClick = clearSelection) { Text(stringResource(R.string.cancel)) }
                TextButton(onClick = { remove(selected) }) { Text(stringResource(R.string.delete_selected)) }
            }
        }
        LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = LocalBottomClearance.current)) {
            items(history, key = { it }) { query ->
                ListItem(headlineContent = { Text(query) },
                    leadingContent = {
                        if (selected.isNotEmpty()) Checkbox(query in selected, { toggle(query) })
                        else Icon(Icons.Outlined.History, null)
                    }, trailingContent = {
                        if (selected.isEmpty()) IconButton(onClick = { remove(setOf(query)) }) {
                            Icon(Icons.Outlined.Close, "删除记录 $query")
                        }
                    }, modifier = Modifier.combinedClickable(onClick = {
                        if (selected.isEmpty()) submitQuery(query) else toggle(query)
                    }, onLongClick = { toggle(query) }))
            }
        }
    }
}

@Composable
internal fun Breadcrumbs(path: String, navigate: (String) -> Unit, modifier: Modifier = Modifier,
    ancestorColor: Color = MaterialTheme.colorScheme.primary,
) {
    val segments = path.split('/').filter(String::isNotEmpty)
    val folders = listOf("/" to stringResource(R.string.my_drive)) + segments.mapIndexed { index, name ->
        "/${segments.take(index + 1).joinToString("/")}" to name
    }
    Breadcrumbs(folders, navigate, modifier, ancestorColor)
}

@Composable
internal fun Breadcrumbs(folders: List<Pair<String, String>>, navigate: (String) -> Unit, modifier: Modifier = Modifier,
    ancestorColor: Color = MaterialTheme.colorScheme.primary,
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
                TextButton(onClick = { navigate(path) }, contentPadding = PaddingValues(horizontal = 6.dp),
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
    selected: Set<String>, model: CloudModel?, emptyText: String,
    onClick: (DriveFile) -> Unit, onLong: (DriveFile) -> Unit, load: () -> Unit,
    bottomPadding: Dp = 0.dp, selectionMode: Boolean = false, onSelectRange: ((Int, Int) -> Unit)? = null,
    compact: Boolean = false,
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
    val session = model?.session
    val thumbnailClient = remember(model, session) { if (session != null) model?.api?.thumbnailClient(session) else null }
    if (grid) {
        val state = rememberLazyGridState()
        val inset = CloudSpacing.gutter
        val insetPx = with(LocalDensity.current) { inset.roundToPx() }
        val modifier = Modifier.fillMaxSize().selectionDrag(state, files, !selectionMode, onSelectRange) { point ->
            val layout = state.layoutInfo
            val x = point.x - insetPx
            val y = point.y + layout.viewportStartOffset
            layout.visibleItemsInfo.firstOrNull { item ->
                x >= item.offset.x && x < item.offset.x + item.size.width &&
                    y >= item.offset.y && y < item.offset.y + item.size.height
            }?.index
        }
        LazyVerticalGrid(GridCells.Adaptive(138.dp), modifier, state,
            contentPadding = PaddingValues(start = inset, top = 6.dp, end = inset, bottom = 8.dp + bottomPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(files, key = { it.path }) { file ->
                FileTile(file, file.path in selected, model, thumbnailClient, onClick, onLong,
                    true, selectionMode, rangeSelection)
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
                FileTile(file, file.path in selected, model, thumbnailClient, onClick, onLong,
                    false, selectionMode, rangeSelection, compact = compact)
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

private val fileDateFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.ROOT)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileTile(file: DriveFile, selected: Boolean, model: CloudModel?, thumbnailClient: OkHttpClient?,
    onClick: (DriveFile) -> Unit, onLong: (DriveFile) -> Unit, grid: Boolean, selectionMode: Boolean, rangeSelection: Boolean,
    compact: Boolean = false,
) {
    val locale = LocalConfiguration.current.locales[0]
    val selectLabel = stringResource(if (selected) R.string.deselect_named_file else R.string.select_named_file, file.name)
    val gesture = if (rangeSelection) {
        Modifier.clickable(onClickLabel = if (selectionMode) selectLabel else null, onClick = { onClick(file) }).semantics {
            if (selectionMode) this.selected = selected
            else onLongClick(label = selectLabel) { onLong(file); true }
        }
    } else Modifier.combinedClickable(onClick = { onClick(file) }, onLongClick = { onLong(file) }, onLongClickLabel = selectLabel)
    val modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
        .background(if (selected) MaterialTheme.colorScheme.primaryContainer else if (grid) MaterialTheme.colorScheme.surface
            else Color.Transparent).then(gesture)
    val date = file.modified.takeIf { it > 0 }?.let { seconds ->
        if (compact) DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(seconds * 1000))
        else fileDateFormat.format(Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()))
    }
    val detail = listOfNotNull(if (file.directory) null else formatByteSize(file.bytes, locale), date).joinToString(" · ")
    val typography = MaterialTheme.typography
    val metadataStyle = typography.bodySmall
    if (grid) {
        Column(modifier.padding(10.dp)) {
            Box {
                val markBackground = MaterialTheme.colorScheme.surface.copy(alpha = 0.91f)
                FileThumbnail(file, thumbnailClient, Modifier.fillMaxWidth().aspectRatio(1.55f))
                if (selectionMode) {
                    FileSelectionMark(selected, Modifier.align(Alignment.TopEnd).size(CloudSpacing.touch)
                        .padding(4.dp).background(markBackground, CircleShape))
                } else IconButton(onClick = { onLong(file) },
                    modifier = Modifier.align(Alignment.TopEnd).size(CloudSpacing.touch)
                        .semantics { contentDescription = selectLabel },
                    colors = IconButtonDefaults.iconButtonColors(containerColor = markBackground)) {
                    FileSelectionMark(selected, Modifier)
                }
            }
            Text(file.name, modifier = Modifier.padding(top = 5.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 18.sp), fontWeight = FontWeight.Medium)
            if (detail.isNotEmpty()) Text(detail, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = metadataStyle.copy(lineHeight = 16.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else Row(modifier.padding(vertical = if (compact) 0.dp else 4.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        FileThumbnail(file, thumbnailClient, Modifier.size(if (compact) 32.dp else 44.dp))
        Column(Modifier.weight(1f).padding(horizontal = if (compact) 8.dp else 10.dp, vertical = if (compact) 3.dp else 0.dp)) {
            val titleStyle = if (compact) typography.bodyMedium.copy(lineHeight = 18.sp)
                else typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 20.sp)
            Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = titleStyle, fontWeight = FontWeight.Medium)
            if (detail.isNotEmpty()) Text(detail, style = if (compact) metadataStyle else metadataStyle.copy(lineHeight = 16.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (compact) 1 else 2,
                overflow = TextOverflow.Ellipsis)
        }
        if (selectionMode) FileSelectionMark(selected, Modifier.size(CloudSpacing.touch))
        else IconButton(onClick = { onLong(file) },
            modifier = Modifier.size(CloudSpacing.touch).semantics { contentDescription = selectLabel }) {
            if (compact) Icon(Icons.Outlined.MoreVert, null)
            else FileSelectionMark(selected, Modifier)
        }
    }
}

@Composable
private fun FileSelectionMark(selected: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.usesDarkSurfaces
    val mark = Modifier.size(14.dp)
    Box(modifier, contentAlignment = Alignment.Center) {
        if (selected) {
            val blue = if (dark) colors.inversePrimary else colors.primary
            Box(mark.background(blue, CircleShape), contentAlignment = Alignment.Center) {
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

@Composable
private fun FileThumbnail(file: DriveFile, thumbnailClient: OkHttpClient?, modifier: Modifier) {
    val kind = file.kind
    if (kind != FileKind.Image && kind != FileKind.Video) {
        FileArtwork(file.name, kind, modifier)
        return
    }
    val context = LocalContext.current
    var failedUrls by remember(file, thumbnailClient) { mutableStateOf(emptySet<String>()) }
    val primary = file.thumbnail?.takeUnless(failedUrls::contains)
        ?: file.alternateThumbnails.firstOrNull { it !in failedUrls }
    FileArtwork(file.name, kind, modifier) {
        if (primary != null) {
            val thumbnail = primary
            val request = remember(context, thumbnail, thumbnailClient) {
                ImageRequest.Builder(context).data(thumbnail).apply {
                    if (thumbnailClient != null) {
                        extras[ThumbnailHttpClient] = thumbnailClient
                        memoryCacheKey("thumbnail:$thumbnail")
                    }
                }.build()
            }
            AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                onError = { error -> (error.result.request.data as? String)?.let { failedUrls = failedUrls + it } })
        }
    }
}

@Composable
private fun ImageDialog(model: CloudModel, file: DriveFile, close: () -> Unit) {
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
            failure = com.cloudnest.app.errorMessage(e)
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
