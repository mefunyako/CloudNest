package com.cloudnest.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.cloudnest.app.R
import com.cloudnest.app.CloudModel
import com.cloudnest.app.data.DriveFile
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import com.cloudnest.app.data.DriveSession
import com.cloudnest.app.errorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class RecycleAction { Restore, Delete }

@Composable
internal fun RecycleScreen(model: CloudModel, account: DriveSession, selection: ListSelection<Long>, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val active = LocalPageActive.current
    val listState = rememberLazyListState()
    var files by remember { mutableStateOf(emptyList<DriveFile>()) }
    var page by remember { mutableIntStateOf(1) }
    var loading by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy = selection.busy
    val selecting = selection.active

    suspend fun load(reset: Boolean = false) {
        if (loading || (!reset && !more && error == null)) return
        loading = true
        error = null
        try {
            val requested = if (reset) 1 else page
            val result = model.api.recycleList(model.api.active(account.id), requested)
            val updated = (if (reset) result.entries else files + result.entries).distinctBy(DriveFile::id)
            more = result.more && (reset || updated.size > files.size)
            files = updated
            page = requested + 1
            val retained = selection.ids.intersect(files.mapTo(hashSetOf(), DriveFile::id))
            if (retained.isEmpty()) selection.clear() else selection.ids = retained
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = errorMessage(e)
        } finally {
            loading = false
        }
    }

    LaunchedEffect(account.id) { load(reset = true) }
    BackHandler(enabled = active) { if (selecting) selection.clear() else close() }
    val ids = files.map(DriveFile::id)
    val allSelected = ids.isNotEmpty() && selection.ids.size == ids.size
    val pending = when {
        selection.action == FileCommand.Restore -> RecycleAction.Restore
        selection.action == FileCommand.DeletePermanently -> RecycleAction.Delete
        else -> null
    }
    fun dismiss() {
        selection.action = null
    }

    fun perform(action: RecycleAction) {
        val targets = ids.filter { it in selection.ids }
        dismiss()
        selection.busy = true
        model.action {
            try {
                val session = model.api.active(account.id)
                when (action) {
                    RecycleAction.Restore -> targets.chunked(100).forEach { model.api.restoreRecycled(session, it) }
                    RecycleAction.Delete -> targets.chunked(100).forEach { model.api.deleteRecycled(session, it) }
                }
                model.showError(resources.getString(when (action) {
                    RecycleAction.Restore -> R.string.recycle_restored
                    RecycleAction.Delete -> R.string.recycle_deleted
                }))
            } finally {
                selection.busy = false
                selection.clear()
                if (model.session?.id == account.id) {
                    model.refresh()
                    model.loadAccount()
                }
                scope.launch { load(reset = true) }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth()) {
            Header(stringResource(R.string.recycle_bin), { if (selecting) selection.clear() else close() }, actions = {
                HeaderActionIcon(Icons.Outlined.Refresh, stringResource(R.string.recycle_refresh), { scope.launch { load(reset = true) } },
                    enabled = !loading && !busy && !selecting)
            }, backSymbol = MiuixIcons.Symbol.ChevronBackward)
            SelectionTitle(selecting, selection.ids.size, allSelected, !loading && !busy, selection::clear) {
                if (allSelected) selection.clear() else selection.ids = ids.toSet()
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (files.isEmpty() && !more && error == null) EmptyState(stringResource(R.string.recycle_empty), null, Icons.Outlined.DeleteOutline)
        else LazyColumn(Modifier.fillMaxSize().selectionDrag(listState, ids, active && !selecting && !busy) {
            selection.ids = it
        }, state = listState, contentPadding = PaddingValues(start = CloudSpacing.gutter, end = CloudSpacing.gutter,
            top = 2.dp, bottom = 8.dp + LocalBottomClearance.current), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(files, key = DriveFile::id) { file ->
                val selected = file.id in selection.ids
                val selectRow = if (selecting) Modifier.toggleable(selected, enabled = !busy, role = Role.Checkbox,
                    onValueChange = { selection.toggle(file.id) }) else Modifier
                val details = if (file.directory) file.path else {
                    val size = if (file.bytes >= 0) formatByteSize(file.bytes, locale) else stringResource(R.string.size_unknown)
                    "$size · ${file.path}"
                }
                CompactRecordCard(file.name, details, selected, selectRow,
                    leading = { FileArtwork(file.name, file.kind, Modifier.size(32.dp)) }) {
                    ListSelectionControl(selected, selecting, stringResource(R.string.select_item, file.name),
                        enabled = !busy) { selection.toggle(file.id) }
                }
            }
            if (more || error != null || loading) item { PageFooter(loading, error) { if (!busy) scope.launch { load() } } }
        }
    }
    if (!active) return
    pending?.let { action ->
        val title = when (action) {
            RecycleAction.Restore -> stringResource(R.string.recycle_restore_title, selection.ids.size)
            RecycleAction.Delete -> stringResource(R.string.recycle_delete_title, selection.ids.size)
        }
        CloudDialog(onDismissRequest = ::dismiss, title = { Text(title) },
            text = { Text(if (action == RecycleAction.Restore) stringResource(R.string.recycle_restore_message) else stringResource(R.string.recycle_delete_message)) },
            confirmButton = {
                val restoring = action == RecycleAction.Restore
                CloudButton(if (restoring) stringResource(R.string.restore) else stringResource(R.string.confirm_delete), { perform(action) },
                    enabled = !loading && !busy, danger = !restoring)
            }, dismissButton = { TextButton(onClick = ::dismiss) { Text(stringResource(R.string.cancel)) } })
    }
}
