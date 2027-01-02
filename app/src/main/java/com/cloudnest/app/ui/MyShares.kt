package com.cloudnest.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.cloudnest.app.R
import com.cloudnest.app.CloudModel
import com.cloudnest.app.data.ShareHistory
import com.cloudnest.app.data.ShareLink
import com.cloudnest.app.data.ShareRecord
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import com.cloudnest.app.data.ShareStatus
import com.cloudnest.app.data.mergeShareRecords
import com.cloudnest.app.errorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MySharesScreen(model: CloudModel, selection: ListSelection<String>, share: (String) -> Unit, close: () -> Unit) {
    val resources = LocalResources.current
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val account = model.session ?: return
    var savedSection by rememberSaveable { mutableIntStateOf(0) }
    val statuses = ShareStatus.entries
    val section = savedSection.takeIf { it in 0..statuses.size } ?: 0
    var refresh by remember { mutableIntStateOf(0) }
    var local by remember(account.id) { mutableStateOf(ShareHistory()) }
    val remote = remember(account.id, refresh) { mutableStateListOf<ShareRecord>() }
    var page by remember(account.id, refresh) { mutableIntStateOf(1) }
    var retry by remember(account.id, refresh) { mutableIntStateOf(0) }
    var loading by remember(account.id, refresh) { mutableStateOf(true) }
    var error by remember(account.id, refresh) { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var reshare by remember(account.id, section) { mutableStateOf<ShareRecord?>(null) }
    val active = LocalPageActive.current
    val busy = selection.busy
    val selecting = selection.active
    val listState = rememberLazyListState()
    LaunchedEffect(account.id, refresh, model.profile?.id) {
        try {
            local = model.myLocalShares(account.id)
            now = System.currentTimeMillis()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            model.showError(errorMessage(e))
        }
    }
    LaunchedEffect(account.id, refresh, retry) {
        loading = true
        error = null
        try {
            val session = model.api.active(account.id)
            val seen = remote.mapTo(hashSetOf(), ShareRecord::id)
            do {
                val result = model.api.myShares(session, page)
                val fresh = result.records.filter { seen.add(it.id) }
                remote.addAll(fresh)
                page++
                now = System.currentTimeMillis()
            } while (result.more && fresh.isNotEmpty())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = errorMessage(e)
        } finally {
            loading = false
        }
    }
    LifecycleResumeEffect(account.id) {
        now = System.currentTimeMillis()
        onPauseOrDispose {}
    }
    BackHandler(enabled = active) { if (selecting) selection.clear() else close() }
    val status = statuses.getOrNull(section - 1)
    val synced = remote.toList()
    val records = remember(local, synced) { mergeShareRecords(local, synced) }
    val nextExpiry = remember(records, now) {
        records.asSequence().filter { it.status(now) == ShareStatus.Active && it.expiresAt > now }
            .minOfOrNull(ShareRecord::expiresAt)
    }
    ShareExpiryEffect(nextExpiry) { now = it }
    val visible = remember(records, status, now) {
        if (status == null) records else records.filter { it.status(now) == status }
    }
    val cancellable = remember(visible, now) {
        visible.filter { it.status(now) == ShareStatus.Active && (it.shareId.toLongOrNull() ?: 0) > 0 }
    }
    val cancellableIds = remember(cancellable) { cancellable.map(ShareRecord::id) }
    val cancellableSet = remember(cancellableIds) { cancellableIds.toSet() }
    val checked = remember(cancellable, selection.ids) { cancellable.filter { it.id in selection.ids } }
    val allSelected = checked.isNotEmpty() && checked.size == cancellable.size
    LaunchedEffect(section) { selection.clear() }
    LaunchedEffect(cancellableSet) { selection.retain(cancellableSet) }

    fun changeShares(action: suspend () -> Unit) {
        selection.busy = true
        model.action {
            try {
                action()
            } finally {
                try {
                    local = model.myLocalShares(account.id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    model.showError(errorMessage(e))
                } finally {
                    selection.busy = false
                    selection.clear()
                    refresh++
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth()) {
            Header(stringResource(R.string.my_shares), { if (selecting) selection.clear() else close() }, actions = {
                HeaderActionIcon(Icons.Outlined.Refresh, stringResource(R.string.shares_refresh), { refresh++ },
                    enabled = !loading && !busy && !selecting)
            }, backSymbol = MiuixIcons.Symbol.ChevronBackward)
            SelectionTitle(selecting, checked.size, allSelected, !busy && cancellable.isNotEmpty(), selection::clear) {
                if (allSelected) selection.clear() else selection.select(cancellableSet)
            }
        }
        SegmentedFilters(listOf(stringResource(R.string.transfer_all)) + statuses.map { stringResource(it.label) },
            section, !selecting && !busy) { savedSection = it }
        if (busy || loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { message ->
            Row(Modifier.fillMaxWidth().padding(horizontal = CloudSpacing.gutter), verticalAlignment = Alignment.CenterVertically) {
                Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { retry++ }, enabled = !busy) { Text(stringResource(R.string.retry)) }
            }
        }
        val swipe = if (selecting || busy) Modifier else Modifier.swipeTabs(section, statuses.size + 1) { savedSection = it }
        Box(Modifier.fillMaxWidth().weight(1f).then(swipe)) {
            if (visible.isEmpty() && !loading && error == null) ListEmptyState(stringResource(R.string.shares_empty),
                rememberVectorPainter(Icons.Outlined.Share), Modifier.padding(top = 2.dp, bottom = 8.dp + LocalBottomClearance.current))
            else LazyColumn(Modifier.fillMaxSize().selectionDrag(listState, cancellableIds, active && !selecting && !busy) {
                selection.select(it)
            }, state = listState, contentPadding = PaddingValues(start = CloudSpacing.gutter, end = CloudSpacing.gutter,
                top = 6.dp, bottom = 8.dp + LocalBottomClearance.current), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(visible, key = ShareRecord::id) { entry ->
                    val current = entry.status(now)
                    val canCancel = entry.id in cancellableSet
                    val canCopy = !selecting && current == ShareStatus.Active && entry.text.isNotEmpty()
                    val canReshare = !selecting && current == ShareStatus.Expired
                    val selected = entry.id in selection.ids
                    val selectRow = if (canCancel && selecting) Modifier.toggleable(selected, enabled = !busy,
                        role = Role.Checkbox, onValueChange = { selection.toggle(entry.id) }) else Modifier
                    val colors = MaterialTheme.colorScheme
                    val detail = when {
                        current == ShareStatus.Failed -> entry.error
                        current == ShareStatus.Expired -> stringResource(R.string.share_expired)
                        entry.expiresAt > 0 -> stringResource(R.string.share_expires_at,
                            fileDateTimeFormat.format(Instant.ofEpochMilli(entry.expiresAt).atZone(zone)))
                        else -> stringResource(R.string.share_active)
                    }
                    CompactRecordCard(entry.name, detail, selected, selectRow,
                        detailColor = if (current == ShareStatus.Failed) colors.error else colors.onSurfaceVariant,
                        actionSpacing = when {
                            canCopy && canCancel -> (-2).dp
                            canCopy -> (-3).dp
                            canCancel || canReshare -> 7.dp
                            else -> 0.dp
                        },
                        actionGap = if (canCopy && canCancel) 0.dp else 7.dp,
                        leading = { IconTile(Icons.Outlined.Share, size = 32.dp) }) {
                        if (canReshare) TextButton(
                            onClick = { reshare = entry }, enabled = !busy, contentPadding = PaddingValues(horizontal = 8.dp),
                        ) { Text(stringResource(R.string.share_again)) }
                        if (canCopy) IconButton(onClick = {
                            now = System.currentTimeMillis()
                            if (entry.status(now) == ShareStatus.Active) {
                                val link = ShareLink.parse(entry.text)
                                if (link != null) model.rememberCopiedShare(link)
                                copyLink(context, link?.outputUrl ?: entry.text, R.string.share)
                            }
                        }, modifier = Modifier.size(CloudSpacing.touch), enabled = !busy) {
                            Icon(Icons.Outlined.ContentCopy, stringResource(R.string.copy_download_link))
                        }
                        if (canCancel) ListSelectionControl(selected, selecting,
                            stringResource(R.string.select_item, entry.name), enabled = !busy) {
                            selection.toggle(entry.id)
                        }
                    }
                }
            }
        }
    }
    if (!active) return
    if (selection.action == FileCommand.CancelShare && checked.isNotEmpty()) {
        val label = stringResource(R.string.cancel_share)
        ConfirmationDialog(title = label, message = stringResource(R.string.shares_cancel_message),
            confirmLabel = label, cancelLabel = stringResource(R.string.back), icon = FileCommand.CancelShare.icon,
            emphasis = false, close = { selection.action = null }, confirm = {
                val chosen = checked
                selection.action = null
                changeShares {
                    model.cancelShares(account.id, chosen)
                    model.showError(resources.getQuantityString(R.plurals.shares_canceled, chosen.size, chosen.size))
                }
            })
    }

    reshare?.let { entry ->
        val periods = listOf(1, 7, 0)
        ChoiceDialog(stringResource(R.string.share_again), listOf(stringResource(R.string.share_one_day), stringResource(R.string.share_one_week), stringResource(R.string.share_forever)), selected = -1,
            close = { reshare = null }, description = entry.name) { index ->
            changeShares { share(model.reshare(account.id, entry, periods[index])) }
        }
    }
}

@Composable
internal fun ShareExpiryEffect(deadline: Long?, update: (Long) -> Unit) {
    LaunchedEffect(deadline) {
        if (deadline == null) return@LaunchedEffect
        var now = System.currentTimeMillis()
        while (now < deadline) {
            delay(deadline - now)
            now = System.currentTimeMillis()
        }
        update(now)
    }
}
