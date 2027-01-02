package com.cloudnest.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.cloudnest.app.CloudModel
import com.cloudnest.app.R
import com.cloudnest.app.data.DrivePage
import com.cloudnest.app.data.DriveSession
import com.cloudnest.app.data.OFFLINE_PAGE_SIZE
import com.cloudnest.app.data.OfflineFilesUnavailable
import com.cloudnest.app.data.OfflineSubmissionUnconfirmed
import com.cloudnest.app.data.OfflineTask
import com.cloudnest.app.data.normalizeOfflineSource
import com.cloudnest.app.data.offlineSourceLines
import com.cloudnest.app.errorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import java.io.IOException
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId

private enum class OfflineFilter(@get:StringRes val label: Int, @get:StringRes val empty: Int) {
    Downloading(R.string.offline_filter_running, R.string.no_active_tasks),
    Failed(R.string.offline_failed, R.string.no_failed_tasks),
    Completed(R.string.transfer_completed, R.string.no_completed_downloads);

    fun includes(task: OfflineTask): Boolean = when (this) {
        Downloading -> task.running
        Failed -> task.status != 0 && !task.running
        Completed -> task.status == 0
    }
}

@Composable
internal fun OfflineDownloadScreen(model: CloudModel, account: DriveSession, close: () -> Unit, openLocation: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = LocalResources.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var tasks by remember { mutableStateOf<List<OfflineTask>>(emptyList()) }
    var awaitingHistory by remember { mutableStateOf(emptySet<Long>()) }
    var next by remember { mutableStateOf<Int?>(0) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val submission = model.offlineResult(account.id)
    val submitting = model.hasOfflineSubmission(account.id)
    val busy = deleting || submitting
    var filter by rememberSaveable { mutableStateOf(OfflineFilter.Downloading) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var source by rememberSaveable { mutableStateOf("") }
    var folder by remember(model, account.id) { mutableStateOf(model.offlineSaveFolder(account.id)) }
    var submitError by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<OfflineTask?>(null) }
    var hideAdd by remember(filter, adding) { mutableStateOf(false) }
    val scroll = rememberFileScroll(filter.name) { hideAdd = it }

    suspend fun current() = model.api.active(account.id)

    suspend fun refreshTaskDetails(session: DriveSession, ids: List<Long>) {
        for (batch in ids.chunked(OFFLINE_PAGE_SIZE)) {
            val updates = try {
                model.api.offlineTaskDetails(session, batch)
            } catch (_: IOException) {
                continue
            }
            if (updates.isEmpty()) continue
            if (tasks.any { it.running && updates[it.id]?.status == 0 }) model.refresh()
            tasks = tasks.map { task -> updates[task.id]?.let(task::withUpdate) ?: task }
        }
    }

    suspend fun load(reset: Boolean) {
        if (loading) return
        val start = if (reset) 0 else next ?: return
        loading = true
        error = null
        try {
            val session = current()
            val page = model.api.offlineTasks(session, start)
            val previous = tasks.associateBy(OfflineTask::id)
            if (!reset && page.next != null && page.tasks.none { it.id !in previous }) {
                throw IOException(resources.getString(R.string.load_failed))
            }
            val fetched = page.tasks.map { task -> previous[task.id]?.withUpdate(task) ?: task }
            awaitingHistory = awaitingHistory - fetched.mapTo(hashSetOf(), OfflineTask::id)
            tasks = if (reset) tasks.filter { it.id in awaitingHistory } + fetched
                else (tasks + fetched).associateBy(OfflineTask::id).values.toList()
            next = page.next
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = errorMessage(e)
            if (reset) next = 0
        } finally {
            loading = false
        }
    }

    val shown = remember(tasks, filter) { tasks.filter(filter::includes) }
    LaunchedEffect(account.id) { load(true) }
    LaunchedEffect(submission) {
        val result = submission ?: return@LaunchedEffect
        val knownIds = tasks.mapTo(hashSetOf(), OfflineTask::id)
        val newTasks = result.created.filter { knownIds.add(it.id) }
        awaitingHistory = awaitingHistory + newTasks.map(OfflineTask::id)
        tasks = newTasks.asReversed() + tasks
        val submitted = result.created.size
        source = result.unsubmitted.joinToString("\n")
        if (result.unsubmitted.isEmpty()) {
            adding = false
            submitError = null
            filter = OfflineFilter.Downloading
            val message = if (submitted == 1) resources.getString(R.string.offline_submitted)
                else resources.getString(R.string.offline_batch_submitted, submitted)
            model.showError(message)
        } else {
            val detail = if (result.firstError is OfflineSubmissionUnconfirmed) resources.getString(R.string.offline_submit_unconfirmed)
                else result.firstError?.let(::errorMessage).orEmpty()
            submitError = if (submitted == 0 && result.unsubmitted.size == 1) detail
                else resources.getString(R.string.offline_batch_partial, submitted, result.unsubmitted.size, detail)
        }
        model.clearOfflineResult(account.id)
        if (submitted > 0 || result.firstError is OfflineSubmissionUnconfirmed) scope.launch {
            snapshotFlow { loading }.first { !it }
            load(true)
        }
    }
    LaunchedEffect(filter, shown.isEmpty(), next, busy, adding, loading, error) {
        // Continue through the unfiltered server history if this tab has no matches yet.
        if (shown.isEmpty() && (next ?: 0) > 0 && !busy && !adding && !loading && error == null) {
            scope.launch { load(false) }
        }
    }

    val runningIds = remember(tasks) { tasks.mapNotNull { if (it.running) it.id else null } }
    val missingHistoryIds = remember(shown) { shown.mapNotNull { if (!it.running && it.size < 0) it.id else null } }
    LaunchedEffect(lifecycle, runningIds, missingHistoryIds, busy, adding, loading) {
        if ((runningIds.isEmpty() && (missingHistoryIds.isEmpty() || loading)) || busy || adding) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var ids = runningIds + missingHistoryIds
            while (ids.isNotEmpty()) {
                try {
                    refreshTaskDetails(current(), ids)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The next poll or manual refresh can recover the latest state.
                }
                ids = runningIds
                if (ids.isNotEmpty()) delay(8_000)
            }
        }
    }

    fun useTaskField(task: OfflineTask, value: (OfflineTask) -> String, @StringRes missing: Int, use: (String) -> Unit) {
        scope.launch {
            try {
                val text = value(task).ifBlank {
                    val detail = model.api.offlineTaskDetails(current(), listOf(task.id))[task.id]
                    val refreshed = detail?.let(task::withUpdate) ?: task
                    tasks = tasks.map { if (it.id == task.id && detail != null) it.withUpdate(detail) else it }
                    value(refreshed)
                }
                if (text.isBlank()) model.showError(resources.getString(missing)) else use(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                model.showError(errorMessage(e))
            }
        }
    }

    val back = { if (!busy) { if (adding) adding = false else close() } }
    BackHandler(onBack = back)
    if (adding) {
        val lines = remember(source) { offlineSourceLines(source) }
        val invalid = remember(lines) { lines.firstOrNull { normalizeOfflineSource(it.value) == null } }
        val formError = submitError ?: invalid?.let { stringResource(R.string.offline_invalid_line, it.index) }
        OfflineAddScreen(source, { source = it; submitError = null }, folder, onChooseFolder = {
            folder = it
            model.setOfflineSaveFolder(account.id, it)
        },
            formError, busy, canSubmit = lines.isNotEmpty() && invalid == null, close = back,
            listFolders = { path, page -> model.api.offlineFolders(current(), path, page) }) {
            submitError = null
            model.submitOffline(account.id, lines.map { it.value }, folder)
        }
        return
    }

    val addClearance = HomeAddClearance + LocalBottomClearance.current
    val swipe = if (!busy) Modifier.swipeTabs(filter.ordinal, OfflineFilter.entries.size) {
        filter = OfflineFilter.entries[it]
    } else Modifier
    Box(Modifier.widthIn(max = 960.dp).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize().then(swipe)) {
            Header(stringResource(R.string.offline_download), back = back, actions = {
                HeaderActionIcon(Icons.Outlined.Refresh, stringResource(R.string.offline_refresh),
                    { scope.launch { load(true) } }, enabled = !busy && !loading)
            }, backSymbol = MiuixIcons.Symbol.ChevronBackward)
            val labels = OfflineFilter.entries.map { item ->
                    val label = stringResource(item.label)
                    if (next == null && error == null) "$label ${tasks.count(item::includes)}" else label
                }
                SegmentedFilters(labels, filter.ordinal, enabled = !busy) { filter = OfflineFilter.entries[it] }
                when {
                    shown.isEmpty() && error == null && (loading || next != null) ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingSpinner() }
                    shown.isEmpty() && error == null ->
                        ListEmptyState(stringResource(filter.empty), rememberVectorPainter(Icons.Outlined.CloudDownload),
                            Modifier.padding(top = 2.dp, bottom = 8.dp + LocalBottomClearance.current))
                    else -> {
                        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        key(filter) {
                            LazyColumn(Modifier.fillMaxSize().nestedScroll(scroll),
                                contentPadding = PaddingValues(start = CloudSpacing.gutter, end = CloudSpacing.gutter,
                                    top = 10.dp, bottom = addClearance), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(shown, key = OfflineTask::id) { task ->
                                    OfflineTaskRow(task, enabled = !busy && !loading,
                                        open = {
                                            useTaskField(task, { it.folder.takeIf { path -> path.startsWith('/') }.orEmpty() },
                                                R.string.offline_location_unavailable, openLocation)
                                        },
                                        copy = {
                                            useTaskField(task, OfflineTask::sourceUrl, R.string.offline_link_unavailable) {
                                                copyLink(context, it)
                                            }
                                        },
                                        delete = { pending = task })
                                }
                                if (next != null || error != null) item {
                                    PageFooter(loading, error) { if (!busy) scope.launch { load(reset = next == 0) } }
                                }
                            }
                        }
                    }
                }
        }
        HomeAddButton((shown.isEmpty() || !hideAdd) && !busy, stringResource(R.string.offline_add), { adding = true })
    }

    pending?.let { task ->
        var removeFiles by remember(task.id) { mutableStateOf(false) }
        val label = stringResource(R.string.offline_delete_task)
        val closeConfirm = { if (!busy) pending = null }
        CloudDialog(onDismissRequest = closeConfirm, title = { Text(label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(task.name.ifBlank { stringResource(R.string.offline_task_number, task.id.toString()) })
                    Row(Modifier.fillMaxWidth().heightIn(min = CloudSpacing.touch)
                        .toggleable(removeFiles, enabled = !busy, role = Role.Checkbox, onValueChange = { removeFiles = it }),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(removeFiles, onCheckedChange = null, enabled = !busy)
                        Text(stringResource(R.string.offline_delete_drive_files))
                    }
                }
            },
            dismissButton = { TextButton(closeConfirm, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
            confirmButton = {
                CloudButton(label, enabled = !busy && !loading, danger = true, onClick = {
                    val deleteFiles = removeFiles
                    deleting = true
                    scope.launch {
                        try {
                            val latest = tasks.firstOrNull { it.id == task.id } ?: task
                            model.api.deleteOfflineTask(current(), latest, deleteFiles)
                            tasks = tasks.filterNot { it.id == task.id }
                            awaitingHistory = awaitingHistory - task.id
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: OfflineFilesUnavailable) {
                            model.showError(resources.getString(R.string.offline_delete_files_unavailable))
                        } catch (e: Exception) {
                            model.showError(errorMessage(e))
                        } finally {
                            if (deleteFiles) model.refresh()
                            pending = null
                            deleting = false
                        }
                        load(true)
                    }
                })
            })
    }
}

@Composable
private fun OfflineAddScreen(source: String, editSource: (String) -> Unit, folder: String, onChooseFolder: (String) -> Unit,
    error: String?, busy: Boolean, canSubmit: Boolean, close: () -> Unit,
    listFolders: suspend (String, Int) -> DrivePage, submit: () -> Unit,
) {
    var pickingFolder by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
        Header(stringResource(R.string.offline_add), back = close, backSymbol = MiuixIcons.Symbol.ChevronBackward)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(CloudSpacing.gutter),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val linkLabel = stringResource(R.string.offline_source)
            OutlinedTextField(source, editSource, Modifier.fillMaxWidth().heightIn(min = 168.dp)
                .semantics { contentDescription = linkLabel }, enabled = !busy,
                placeholder = { Text(stringResource(R.string.offline_source_hint)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.None),
                minLines = 6, maxLines = 9, isError = error != null,
                supportingText = error?.let { message -> { Text(message) } })
            SaveLocationField(folder, onClick = {
                if (!busy) {
                    focus.clearFocus()
                    keyboard?.hide()
                    pickingFolder = true
                }
            })
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            CloudButton(stringResource(R.string.offline_submit), {
                focus.clearFocus()
                keyboard?.hide()
                submit()
            }, Modifier.align(Alignment.End),
                enabled = !busy && canSubmit)
        }
    }
    if (pickingFolder) {
        SaveLocationDialog({ pickingFolder = false }, listFolders, initialPath = folder) {
            onChooseFolder(it)
            pickingFolder = false
        }
    }
}

@Composable
private fun OfflineTaskRow(task: OfflineTask, enabled: Boolean, open: () -> Unit, copy: () -> Unit, delete: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val colors = MaterialTheme.colorScheme
    val status = stringResource(when (task.status) {
        0 -> R.string.transfer_completed
        1 -> R.string.offline_filter_running
        3 -> R.string.offline_not_found
        4 -> R.string.offline_timeout
        6 -> R.string.offline_no_space
        7 -> R.string.offline_cancelled
        2, 5 -> R.string.offline_failed
        else -> R.string.offline_unknown
    })
    val progress = task.progress.takeIf { task.running }
    val size = if (task.size >= 0) formatByteSize(task.size, locale) else stringResource(R.string.size_unknown)
    val zone = ZoneId.systemDefault()
    val date = remember(task.createdAt, zone) {
        task.createdAt.takeIf { it > 0 }?.let { fileDateTimeFormat.format(Instant.ofEpochMilli(it).atZone(zone)) }
    } ?: stringResource(R.string.date_unknown)
    CloudCard {
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(task.name.ifBlank { stringResource(R.string.offline_task_number, task.id.toString()) },
                    Modifier.semantics { stateDescription = status }, style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (task.running) {
                    if (progress != null) CloudProgress(progress)
                    else LinearProgressIndicator(Modifier.fillMaxWidth().height(5.dp),
                        color = colors.primary, trackColor = colors.surfaceVariant, gapSize = 0.dp)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("$size · $date", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant)
                    if (progress != null) {
                        val formatter = remember(locale) { NumberFormat.getPercentInstance(locale) }
                        Text(formatter.format(progress.toDouble()), style = MaterialTheme.typography.bodySmall,
                            color = colors.primary, maxLines = 1)
                    }
                }
            }
            if (task.status == 0) IconButton(open, Modifier.size(CloudSpacing.touch), enabled = enabled) {
                Icon(Icons.Outlined.FolderOpen, stringResource(R.string.offline_open_location))
            }
            IconButton(copy, Modifier.size(CloudSpacing.touch), enabled = enabled) {
                Icon(Icons.Outlined.ContentCopy, stringResource(R.string.copy_download_link))
            }
            IconButton(delete, Modifier.size(CloudSpacing.touch), enabled = enabled) {
                Icon(Icons.Outlined.DeleteOutline, stringResource(R.string.delete))
            }
        }
    }
}
