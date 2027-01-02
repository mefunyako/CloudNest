package com.cloudnest.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.unit.dp
import com.cloudnest.app.R
import com.cloudnest.app.CloudModel
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.FileKind
import com.cloudnest.app.data.childPath
import com.cloudnest.app.data.parentPath
import com.cloudnest.app.player.PlayerActivity
import com.cloudnest.app.player.AudioPlayback
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FileBrowser(model: CloudModel, browser: FileBrowserState, onShare: (String) -> Unit,
    openLink: () -> Unit, openOffline: () -> Unit, requestNotifications: () -> Unit,
) {
    val session = model.session ?: return
    val accountId = session.id
    val thumbnailClient = remember(model.api, session) { model.api.thumbnailClient(session) }
    val thumbnailRefreshes = remember { Semaphore(4) }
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
    val pages = remember(path, order, desc, search, keyword) { Pages(DriveFile::path) }
    val latestPages by rememberUpdatedState(pages)
    var pulling by remember(pages) { mutableStateOf(false) }
    val activeSearch = search && keyword.isNotBlank()
    suspend fun fetch(page: Int) = if (activeSearch) model.api.search(current(), keyword)
        else model.api.list(current(), path, page, order, desc)
    val showHistory = search && !activeSearch
    suspend fun loadFiles(reset: Boolean) {
        val retryRefresh = pages.error != null
        pages.load(reset, ::fetch)
        if ((reset || retryRefresh) && latestPages === pages && pages.error == null && !pages.loading) {
            browser.retain(pages.files)
        }
    }
    LaunchedEffect(pages, model.refreshing) {
        if (!showHistory) loadFiles(reset = true)
    }
    LaunchedEffect(pages, pages.loading, pages.more, pages.files, pages.error) {
        if (!search && !pages.loading && !pages.more && pages.error == null) infoCache.saveListing(path, pages.files)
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
            FileKind.Video, FileKind.Audio -> context.startActivity(PlayerActivity.intent(context, file, accountId))
            FileKind.Image -> image = file
            else -> browser.action = FileAction(FileCommand.Info, listOf(file))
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
    val allSelected = files.isNotEmpty() && files.size == browser.selectedFiles.size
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
                        if (search) HeaderSymbolActionIcon(MiuixIcons.Symbol.ChevronBackward,
                            stringResource(R.string.back), ::closeSearch)
                        else if (!atRoot) HeaderSymbolActionIcon(MiuixIcons.Symbol.ChevronBackward,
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
                                    loadFiles(reset = true)
                                } finally {
                                    pulling = false
                                }
                            }
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth().then(if (browsing && active) Modifier.nestedScroll(scroll) else Modifier)) {
                    FileListing(files, pages.loading, pages.error, pages.more, model.grid, browser.selectedPaths, thumbnailClient,
                        emptyText = if (search) stringResource(R.string.no_matching_files) else stringResource(R.string.empty_folder),
                        onClick = { if (browser.selecting) browser.toggle(it, files) else open(it) },
                        onLong = { beginSelection(); browser.select(listOf(it)) },
                        load = { scope.launch { loadFiles(reset = false) } },
                        bottomPadding = LocalBottomClearance.current + (if (browsing) HomeAddClearance else 0.dp) +
                            (if (showMiniPlayer) HomeAudioClearance else 0.dp),
                        selectionMode = selecting, onSelectRange = { anchor, end ->
                            beginSelection()
                            browser.selectRange(files, anchor, end)
                        }, resolveThumbnail = { file ->
                            thumbnailRefreshes.withPermit {
                                model.api.fileMetadata(session, listOf(file)).single().thumbnailUrls
                            }
                        })
                }
            }
        }

        if (miniPlayer != null) HomeAudioButton(miniPlayer, showMiniPlayer)
        HomeActions(model, path, visible = browsing && (add || !hideAdd), expanded = add && active,
            toggle = { add = !add }, close = { add = false },
            newFolder = { browser.action = FileAction(FileCommand.NewFolder, emptyList()) },
            requestNotifications = requestNotifications)
    }

    if (!active) return
    val action = browser.action
    fun close() { browser.action = null }
    if (action != null) when (action.command) {
        FileCommand.Download -> LaunchedEffect(action) {
            close()
            requestNotifications()
            model.download(action.files)
            browser.clearSelection()
        }
        FileCommand.DownloadLinks -> DownloadLinksSheet(model.api, accountId, action.files, ::close)
        FileCommand.NewFolder, FileCommand.Rename -> {
            val file = action.files.singleOrNull()
            TextDialog(if (file == null) stringResource(R.string.new_folder) else stringResource(R.string.rename), stringResource(R.string.file_name), file?.name.orEmpty(), stringResource(R.string.save), ::close) { text ->
                val valid = runCatching { childPath(if (file == null) path else parentPath(file.path), text) }
                val target = valid.getOrElse { return@TextDialog it.message ?: "名称无效" }
                close()
                perform(if (file == null) "已新建文件夹" else "已重命名") {
                    if (file == null) model.api.mkdir(current(), target)
                    else model.api.rename(current(), listOf(file to text))
                }
                null
            }
        }
        FileCommand.BatchRename -> BatchRenameSheet(action.files, files, ::close) { changes ->
            close()
            perform(resources.getQuantityString(R.plurals.batch_rename_done, changes.size, changes.size)) {
                try {
                    model.api.rename(current(), changes)
                } catch (e: Exception) {
                    if (model.session?.id == accountId) model.refresh()
                    throw e
                }
            }
        }
        FileCommand.Move, FileCommand.Copy -> {
            val verb = if (action.command == FileCommand.Move) stringResource(R.string.move) else stringResource(R.string.copy)
            FolderDialog("${verb}到", ::close, listFolders = { path, page ->
                model.api.list(current(), path, page, "name", false, folders = true)
            }) { target ->
                if (action.files.any { parentPath(it.path) == target || (it.directory && (it.path == target || target.startsWith(it.path + "/"))) }) {
                    model.showError("请选择不同的目标文件夹")
                } else {
                    close()
                    perform("已${verb}文件") { model.api.manage(current(), action.command.id, action.files, target = target) }
                }
            }
        }
        FileCommand.Delete -> {
            val days = model.profile?.recycleRetentionDays
            val done = stringResource(R.string.files_deleted)
            ConfirmationDialog(title = stringResource(R.string.delete_files_title),
                message = stringResource(R.string.delete_files_message),
                supportingText = if (days == null) stringResource(R.string.recycle_retention_unknown)
                    else pluralStringResource(R.plurals.recycle_retention_days, days, days),
                close = ::close, confirm = {
                    close()
                    perform(done) { model.api.manage(current(), action.command.id, action.files) }
                })
        }
        FileCommand.Share -> CreateShareSheet(action.files, thumbnailClient, { browser.clearSelection(); close() }) { period, code ->
            browser.busy = true
            model.action {
                try {
                    onShare(model.createShare(action.files, period, code))
                    browser.clearSelection()
                } finally {
                    browser.busy = false
                }
            }
        }
        FileCommand.Restore, FileCommand.DeletePermanently, FileCommand.CancelShare -> error("非首页文件操作")
        FileCommand.Info -> FileInfoSheet(model, accountId, action.files, infoCache, ::close, ::navigate)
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
                ListItem(content = { Text(query) },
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
