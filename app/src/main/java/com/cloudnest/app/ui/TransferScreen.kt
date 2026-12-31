package com.cloudnest.app.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.format.DateUtils
import android.text.format.DateFormat
import androidx.core.net.toUri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.work.WorkInfo
import com.cloudnest.app.R
import com.cloudnest.app.CloudModel
import com.cloudnest.app.data.parentPath
import com.cloudnest.app.transfer.LocalDownload
import com.cloudnest.app.transfer.TRANSFER_SPEED_STALE_MS
import com.cloudnest.app.transfer.TransferItem
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal class TransferSelection {
    var ids by mutableStateOf(emptySet<String>())
        private set
    val active get() = ids.isNotEmpty()
    var confirmDelete by mutableStateOf(false)
    var deleting by mutableStateOf(false)

    fun select(values: Set<String>) {
        ids = values
        if (values.isEmpty()) confirmDelete = false
    }

    fun toggle(id: String) = select(if (id in ids) ids - id else ids + id)

    fun retain(visible: List<String>) {
        if (active) select(ids.intersect(visible.toSet()))
    }

    fun clear() {
        select(emptySet())
    }
}

private enum class TransferFilter(val label: Int) {
    All(R.string.transfer_all), Completed(R.string.transfer_completed),
    Active(R.string.transfer_active), Failed(R.string.transfer_failed_filter)
}

private class TransferGroup(val items: List<TransferItem>) {
    private val byStatus = items.groupBy { item ->
        when (item.state) {
            WorkInfo.State.SUCCEEDED -> TransferFilter.Completed
            WorkInfo.State.FAILED -> TransferFilter.Failed
            else -> TransferFilter.Active
        }
    }

    operator fun get(filter: TransferFilter) =
        if (filter == TransferFilter.All) items else byStatus[filter].orEmpty()
}

private val transferFilterOrder = listOf(TransferFilter.All, TransferFilter.Active, TransferFilter.Completed, TransferFilter.Failed)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TransferScreen(model: CloudModel, transfers: List<TransferItem>, selection: TransferSelection,
    openDriveLocation: (String) -> Unit,
) {
    var direction by rememberSaveable { mutableIntStateOf(0) }
    var downloadFilter by rememberSaveable { mutableIntStateOf(0) }
    var uploadFilter by rememberSaveable { mutableIntStateOf(0) }
    val filters = TransferFilter.entries
    val active = LocalPageActive.current
    val calendar = transferCalendar(active)
    val resources = LocalResources.current
    val selecting = selection.active
    val account = model.session?.id
    val (uploads, downloads) = remember(transfers) {
        val (up, down) = transfers.partition { it.spec.upload }
        TransferGroup(up) to TransferGroup(down)
    }
    val current = if (direction == 0) downloads[filters[downloadFilter]] else uploads[filters[uploadFilter]]
    val ids = remember(current) { current.map { it.spec.id } }
    val selected = if (selecting) ids.filterTo(linkedSetOf()) { it in selection.ids } else emptySet()
    val allSelected = ids.isNotEmpty() && selected.size == ids.size
    var pendingCancel by remember(account) { mutableStateOf<TransferItem?>(null) }
    var cancelling by remember(account) { mutableStateOf(false) }

    BackHandler(active && selecting, selection::clear)
    LaunchedEffect(active, ids) { if (active) selection.retain(ids) else selection.clear() }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth()) {
            Header(stringResource(R.string.nav_transfers))
            SelectionTitle(selecting, selected.size, allSelected, ids.isNotEmpty(), selection::clear) {
                selection.select(if (allSelected) emptySet() else ids.toSet())
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = CloudSpacing.gutter).padding(bottom = 10.dp),
            contentAlignment = Alignment.Center) {
            TransferDirectionTabs(direction, enabled = !selecting) { direction = it }
        }
        SlidingPages(direction, Modifier.weight(1f).fillMaxWidth(), CloudMotion.section) { page ->
            val upload = page == 1
            val group = if (upload) uploads else downloads
            val index = if (upload) uploadFilter else downloadFilter
            val filter = filters[index]
            val swipe = if (selecting) Modifier else Modifier.swipeTabs(page, 2) { direction = it }
            Column(Modifier.fillMaxSize().then(swipe)) {
                TransferFilterPills(group, filter, enabled = !selecting) { next ->
                    if (upload) uploadFilter = next.ordinal else downloadFilter = next.ordinal
                }
                TransferQueueToolbar(model, upload, group[TransferFilter.Active], enabled = !selecting)
                key(filter) {
                    TransferList(model, filter, upload, group[filter], calendar, selection, !cancelling,
                        { pendingCancel = it }, openDriveLocation, Modifier.weight(1f))
                }
            }
        }
    }

    if (!active) return
    pendingCancel?.let { item ->
        val label = if (item.spec.upload) stringResource(R.string.cancel_upload) else stringResource(R.string.cancel_download)
        val close = { pendingCancel = null }
        CloudDialog(onDismissRequest = close,
            title = { Text(stringResource(if (item.spec.upload) R.string.cancel_upload_title else R.string.cancel_download_title)) },
            text = { Text(item.spec.name) },
            confirmButton = {
                CloudButton(label, {
                    close()
                    cancelling = true
                    model.action {
                        try {
                            model.transfers.cancel(item)
                            model.showError(resources.getString(if (item.spec.upload) R.string.upload_canceled else R.string.download_canceled))
                        } finally {
                            cancelling = false
                        }
                    }
                }, enabled = !cancelling, danger = true)
            }, dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.back)) } })
    }

    if (selection.confirmDelete && account != null) {
        var removeLocal by remember { mutableStateOf(false) }
        val close = { selection.confirmDelete = false }
        fun delete() {
            val targets = selected
            val deleteLocal = removeLocal
            if (targets.isEmpty() || selection.deleting) return
            close()
            selection.deleting = true
            model.action {
                try {
                    val failures = model.transfers.deleteTasks(account, targets, deleteLocal)
                    if (failures == 0) selection.clear()
                    else model.showError(resources.getQuantityString(R.plurals.items_not_deleted, failures, failures))
                } finally {
                    selection.deleting = false
                }
            }
        }
        val title = if (direction == 0) R.string.delete_download_records else R.string.delete_upload_records
        CloudDialog(onDismissRequest = close, title = { Text(stringResource(title)) },
            text = {
                val hasFolderUpload = direction == 1 && uploads.items.any { it.spec.id in selected && it.spec.folder }
                DeleteLocalOption(stringResource(if (hasFolderUpload) R.string.delete_local_folders else R.string.delete_local_files),
                    removeLocal) { removeLocal = it }
            },
            confirmButton = {
                CloudButton(stringResource(R.string.confirm), ::delete, enabled = selected.isNotEmpty(), danger = true)
            },
            dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun TransferDirectionTabs(direction: Int, enabled: Boolean, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val dimmed = colors.onSurfaceVariant.copy(alpha = if (colors.usesDarkSurfaces) 0.66f else 0.85f)
    Row(Modifier.widthIn(max = 340.dp).fillMaxWidth().selectableGroup()) {
        listOf(stringResource(R.string.download), stringResource(R.string.upload)).forEachIndexed { index, label ->
            val selected = index == direction
            val tone by animateColorAsState(if (selected) colors.neutralContentColor else dimmed,
                CloudMotion.tween(CloudMotion.control), label = "传输页签文字")
            Box(Modifier.weight(1f).heightIn(min = CloudSpacing.touch)
                .selectable(selected, interactionSource = null, indication = null, enabled = enabled, role = Role.Tab,
                    onClick = { onSelect(index) }), contentAlignment = Alignment.Center) {
                Column(Modifier.width(IntrinsicSize.Max).padding(top = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(label, style = MaterialTheme.typography.titleSmall, color = tone,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                    Box(Modifier.fillMaxWidth(0.8f).height(3.dp)
                        .background(if (selected) colors.primary else Color.Transparent, CircleShape))
                }
            }
        }
    }
}

@Composable
private fun DeleteLocalOption(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(Modifier.heightIn(min = CloudSpacing.touch)
            .toggleable(checked, interactionSource = interaction, indication = null, role = Role.Checkbox, onValueChange = onChange),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.size(36.dp).clip(CircleShape).indication(interaction, ripple(bounded = false, radius = 18.dp)),
                contentAlignment = Alignment.Center) {
                Icon(if (checked) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked, null,
                    Modifier.size(22.dp), tint = if (checked) colors.primary else colors.outline)
            }
            Text(label)
        }
    }
}

@Composable
private fun TransferFilterPills(group: TransferGroup, selected: TransferFilter, enabled: Boolean,
    onSelect: (TransferFilter) -> Unit,
) {
    val labels = transferFilterOrder.map { filter ->
        val label = stringResource(filter.label)
        if (filter == TransferFilter.All) label else "$label ${group[filter].size}"
    }
    SegmentedFilters(labels, transferFilterOrder.indexOf(selected), enabled) { onSelect(transferFilterOrder[it]) }
}


@Composable
private fun TransferQueueToolbar(model: CloudModel, upload: Boolean, queue: List<TransferItem>, enabled: Boolean) {
    val account = model.session?.id
    val canPause = queue.any { !it.paused }
    var changing by remember(account) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = CloudSpacing.gutter),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        TransferLimitMenu(model, upload, enabled)
        TextButton(onClick = {
            val session = account ?: return@TextButton
            if (changing) return@TextButton
            changing = true
            model.action {
                try {
                    if (canPause) model.transfers.pauseAll(session, upload)
                    else model.transfers.resumeAll(session, upload, model.wifi)
                } finally {
                    changing = false
                }
            }
        }, enabled = enabled && account != null && queue.isNotEmpty() && !changing,
            modifier = Modifier.heightIn(min = CloudSpacing.touch), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            Text(if (queue.isEmpty() || canPause) stringResource(R.string.pause_all) else stringResource(R.string.start_all), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun TransferList(model: CloudModel, filter: TransferFilter, upload: Boolean, items: List<TransferItem>, calendar: ZonedDateTime,
    selection: TransferSelection, actionsEnabled: Boolean, onCancel: (TransferItem) -> Unit,
    openDriveLocation: (String) -> Unit, modifier: Modifier,
) {
    val active = LocalPageActive.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val uris = remember(items) { if (upload) emptySet() else items.mapNotNullTo(hashSetOf(), TransferItem::local) }
    val observeDownloads = !upload && active && uris.isNotEmpty()
    var revision by remember { mutableIntStateOf(0) }
    var localDownloads by remember { mutableStateOf(emptyMap<String, LocalDownload>()) }
    LifecycleResumeEffect(context, observeDownloads) {
        val observer = if (observeDownloads) object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { revision++ }
        } else null
        if (observer != null) {
            context.contentResolver.registerContentObserver(MediaStore.Downloads.EXTERNAL_CONTENT_URI, true, observer)
            revision++
        }
        onPauseOrDispose { if (observer != null) context.contentResolver.unregisterContentObserver(observer) }
    }
    LaunchedEffect(observeDownloads, uris, revision) {
        if (observeDownloads) localDownloads = model.transfers.localDownloads(uris)
    }

    val ids = remember(items) { items.map { it.spec.id } }
    val positions = remember(ids) { ids.withIndex().associate { it.value to it.index } }
    val state = rememberLazyListState()
    val actionEdge = with(LocalDensity.current) { (CloudSpacing.gutter + CloudSpacing.touch + 2.dp).toPx() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val listModifier = modifier.fillMaxSize().selectionDrag(state, ids, active && !selection.active,
        selectRange = { anchor, end -> selection.select(ids.subList(minOf(anchor, end), maxOf(anchor, end) + 1).toSet()) },
        itemAt = { point ->
            val layout = state.layoutInfo
            val y = point.y + layout.viewportStartOffset
            val entry = layout.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size }
            val index = (entry?.key as? String)?.let(positions::get)
            val endDistance = if (rtl) point.x else layout.viewportSize.width - point.x
            // The unfinished task's action button has its own long-press menu.
            index?.takeUnless { items[it].state != WorkInfo.State.SUCCEEDED && endDistance <= actionEdge }
        })
    val session = model.session
    val today = calendar.toLocalDate()
    val groups = remember(items, calendar.zone) {
        items.groupBy { item ->
            item.dateTime.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(calendar.zone).toLocalDate() }
        }
    }
    LazyColumn(listModifier, state,
        contentPadding = PaddingValues(start = CloudSpacing.gutter, end = CloudSpacing.gutter,
            top = 2.dp, bottom = 8.dp + LocalBottomClearance.current),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (items.isEmpty()) item(key = "empty") {
            val title = when (filter) {
                TransferFilter.All -> if (upload) stringResource(R.string.no_upload_tasks) else stringResource(R.string.no_download_tasks)
                TransferFilter.Active -> stringResource(R.string.no_active_tasks)
                TransferFilter.Completed -> if (upload) stringResource(R.string.no_completed_uploads) else stringResource(R.string.no_completed_downloads)
                TransferFilter.Failed -> stringResource(R.string.no_failed_tasks)
            }
            TransferEmptyState(title, Modifier.fillParentMaxHeight())
        }
        groups.forEach { (date, entries) ->
            item(key = "date:$date") { SectionTitle(transferSectionDate(date, today), Modifier.padding(start = 4.dp)) }
            items(entries, key = { it.spec.id }) { item ->
                val local = localDownloads[item.local]
                val directory = local?.directory?.ifBlank { null } ?: item.localFolder ?: item.spec.downloadDirectory
                TransferCard(item, date, directory, local?.exists == false, selection.active, item.spec.id in selection.ids,
                    actionsEnabled, onSelect = { selection.toggle(item.spec.id) },
                    onPause = { model.action { model.transfers.pause(listOf(item)) } },
                    onResume = { model.action { model.transfers.resume(item.spec.id, model.wifi) } },
                    onCancel = { onCancel(item) },
                    onRetry = { model.action { model.transfers.enqueue(item.spec.copy(wifi = model.wifi)) } },
                    onOpen = {
                        if (item.localFolder != null) {
                            if (!openDownloadLocation(context, directory, "")) {
                                model.showError(resources.getString(R.string.cannot_open_download_location))
                            }
                        } else item.local?.let {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, it.toUri())
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                                .onFailure {
                                    revision++
                                    model.showError(resources.getString(R.string.cannot_open_in_directory, directory))
                                }
                        }
                    },
                    onLocation = {
                        if (item.spec.upload) openDriveLocation(parentPath(item.spec.path))
                        else if (!openDownloadLocation(context, directory, local?.volume.orEmpty())) {
                            model.showError(resources.getString(R.string.cannot_open_download_location))
                        }
                    },
                ) { artworkModifier -> TransferThumbnail(item, model.api, session, artworkModifier) }
            }
        }
    }
}

@Composable
private fun TransferEmptyState(title: String, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.52f)
    Column(
        modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(painterResource(R.drawable.ic_transfer_custom), title, Modifier.size(64.dp), tint = color)
        Spacer(Modifier.height(10.dp))
        Text(title, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

@Composable
private fun transferCalendar(active: Boolean): ZonedDateTime {
    val context = LocalContext.current
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    LifecycleResumeEffect(context, active) {
        val receiver = if (active) object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { now = ZonedDateTime.now() }
        } else null
        if (receiver != null) {
            val filter = IntentFilter(Intent.ACTION_DATE_CHANGED).apply {
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            }
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            now = ZonedDateTime.now()
        }
        onPauseOrDispose { if (receiver != null) context.unregisterReceiver(receiver) }
    }
    return now
}

@Composable
private fun transferSectionDate(date: LocalDate?, today: LocalDate): String = when (date) {
    today -> stringResource(R.string.transfer_today)
    today.minusDays(1) -> stringResource(R.string.transfer_yesterday)
    else -> transferDate(date)
}

@Composable
private fun transferDate(date: LocalDate?): String {
    if (date == null) return stringResource(R.string.date_unknown)
    val locale = LocalConfiguration.current.locales[0]
    val formatter = remember(locale) { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMd"), locale) }
    return date.format(formatter)
}

private fun openDownloadLocation(context: Context, directory: String, volume: String): Boolean {
    val storage = if (volume.isBlank() || volume == MediaStore.VOLUME_EXTERNAL_PRIMARY) "primary" else volume.uppercase(Locale.ROOT)
    val folder = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "$storage:${directory.trim('/')}")
    val manager = Intent(Intent.ACTION_VIEW).setDataAndType(folder, DocumentsContract.Document.MIME_TYPE_DIR)
        .putExtra(DocumentsContract.EXTRA_INITIAL_URI, folder)
    if (runCatching { context.startActivity(manager) }.isSuccess) return true
    val documents = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        .putExtra(DocumentsContract.EXTRA_INITIAL_URI, folder)
    return runCatching { context.startActivity(documents) }.isSuccess
}

@Composable
private fun TransferCard(item: TransferItem, date: LocalDate?, directory: String, missingLocal: Boolean,
    selecting: Boolean, selected: Boolean, actionsEnabled: Boolean, onSelect: () -> Unit, onPause: () -> Unit,
    onResume: () -> Unit, onCancel: () -> Unit, onRetry: () -> Unit, onOpen: () -> Unit, onLocation: () -> Unit,
    artwork: @Composable (Modifier) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val completed = item.state == WorkInfo.State.SUCCEEDED
    val selectionLabel = stringResource(if (selected) R.string.deselect_item else R.string.select_item, item.spec.name)
    val selectRow = if (selecting) Modifier.toggleable(selected, role = Role.Checkbox, onValueChange = { onSelect() })
        else Modifier.semantics { onLongClick(label = selectionLabel) { onSelect(); true } }
    Surface(shape = MaterialTheme.shapes.medium, color = if (selected) colors.secondaryContainer else colors.surface,
        border = BorderStroke(1.dp, if (selected) colors.primary.copy(alpha = 0.32f) else colors.outlineVariant)) {
        val row = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).then(selectRow)
            .padding(start = 10.dp, top = 5.dp, bottom = 5.dp, end = 2.dp)
        if (completed) {
            CompletedTransferRow(item, date, directory, missingLocal, selecting, onOpen, onLocation, row, artwork) {
                ListSelectionControl(selected, selecting, selectionLabel, onSelect = onSelect)
            }
        } else {
            UnfinishedTransferRow(item, actionsEnabled && !selecting, onPause, onResume, onCancel, onRetry, onLocation,
                row, artwork)
        }
    }
}

@Composable
private fun CompletedTransferRow(item: TransferItem, date: LocalDate?, directory: String, missingLocal: Boolean,
    selecting: Boolean, onOpen: () -> Unit, onLocation: () -> Unit, modifier: Modifier,
    artwork: @Composable (Modifier) -> Unit, selectionControl: @Composable () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val colors = MaterialTheme.colorScheme
    val upload = item.spec.upload
    val byteLabel = if (item.total >= 0) formatByteSize(item.total, locale) else stringResource(R.string.size_unknown)
    val nameScroll = rememberScrollState()
    val canOpen = !selecting && (item.local != null || item.localFolder != null) && !missingLocal
    val openName = if (canOpen) Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.open_file), onClick = onOpen)
        else Modifier
    val nameStatus = if (missingLocal) {
        val deleted = stringResource(R.string.local_file_deleted)
        Modifier.semantics { stateDescription = deleted }
    } else Modifier
    val folder = (if (upload) parentPath(item.spec.path) else directory).trimEnd('/').substringAfterLast('/')
        .ifBlank { if (upload) stringResource(R.string.root_folder) else stringResource(R.string.download) }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        artwork(Modifier.size(32.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Box(Modifier.fillMaxWidth().then(openName).horizontalScroll(nameScroll, enabled = nameScroll.maxValue > 0)) {
                Text(item.spec.name, nameStatus, style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false,
                    textDecoration = if (missingLocal) TextDecoration.LineThrough else null)
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val iconWidth = if (selecting) 0.dp else 13.dp
                val locationLabelWidth = (maxWidth * 0.57f - iconWidth).coerceAtLeast(0.dp)
                val label = stringResource(if (upload) R.string.upload_destination else R.string.download_destination, folder)
                val openLocationLabel = stringResource(if (upload) R.string.open_cloud_folder else R.string.open_download_folder)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("$byteLabel · ${transferDate(date)}", Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val locationAction = if (selecting) Modifier else Modifier.clip(MaterialTheme.shapes.extraSmall)
                        .clickable(role = Role.Button, onClickLabel = openLocationLabel, onClick = onLocation)
                    Row(locationAction.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        val tint = colors.onSurfaceVariant
                        Text(label, Modifier.widthIn(max = locationLabelWidth), color = tint,
                            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!selecting) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(iconWidth), tint = tint)
                    }
                }
            }
        }
        selectionControl()
    }
}

@Composable
private fun UnfinishedTransferRow(item: TransferItem, enabled: Boolean, onPause: () -> Unit, onResume: () -> Unit,
    onCancel: () -> Unit, onRetry: () -> Unit, onLocation: () -> Unit, modifier: Modifier,
    artwork: @Composable (Modifier) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val locale = LocalConfiguration.current.locales[0]
    val upload = item.spec.upload
    val failed = item.state == WorkInfo.State.FAILED
    val speed = transferSpeed(item)
    val size = when {
        item.total >= 0 -> formatByteSize(item.total, locale)
        item.done > 0 -> stringResource(R.string.bytes_transferred, formatByteSize(item.done, locale))
        else -> stringResource(R.string.size_unknown)
    }
    val detail = when {
        failed -> stringResource(R.string.transfer_failed)
        item.paused && upload && !item.spec.folder -> stringResource(R.string.paused_upload_restarts)
        item.paused -> stringResource(R.string.paused)
        item.running && speed > 0 && item.total > item.done -> {
            val seconds = (item.total - item.done.coerceAtLeast(0) - 1) / speed + 1
            stringResource(R.string.transfer_time_estimate, DateUtils.formatElapsedTime(seconds))
        }
        item.running -> stringResource(if (upload) R.string.uploading else R.string.downloading)
        item.waitingForWifi -> stringResource(R.string.waiting_wifi)
        else -> stringResource(R.string.waiting_transfer)
    }
    Row(modifier.padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        artwork(Modifier.size(40.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.spec.name, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            if (!failed) {
                if (item.total > 0 || !item.running) {
                    val progress = if (item.total > 0) (item.done.toDouble() / item.total).toFloat() else 0f
                    CloudProgress(progress)
                } else LinearProgressIndicator(Modifier.fillMaxWidth().height(5.dp),
                    color = colors.primary, trackColor = colors.surfaceVariant, gapSize = 0.dp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("$size / $detail", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = if (failed) colors.error else colors.onSurfaceVariant, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                if (speed > 0) Text(stringResource(R.string.transfer_speed, formatByteSize(speed, locale)),
                    style = MaterialTheme.typography.labelMedium, color = colors.primary, maxLines = 1)
            }
            if (failed) Text(item.error, style = MaterialTheme.typography.bodySmall, color = colors.error)
        }
        val icon = when {
            failed -> Icons.Outlined.Refresh
            !item.paused -> Icons.Outlined.Pause
            upload -> Icons.Outlined.FileUpload
            else -> Icons.Outlined.FileDownload
        }
        val label = stringResource(when {
            failed -> R.string.retry
            item.paused -> R.string.resume
            else -> R.string.pause
        })
        val action = when {
            failed -> onRetry
            item.paused -> onResume
            else -> onPause
        }
        TransferTaskButton(icon, label, enabled, upload, canCancel = !failed, action, onLocation, onCancel)
    }
}

@Composable
private fun TransferTaskButton(icon: ImageVector, label: String, enabled: Boolean, upload: Boolean,
    canCancel: Boolean, onClick: () -> Unit, onLocation: () -> Unit, onCancel: () -> Unit,
) {
    var expanded by remember(enabled) { mutableStateOf(false) }
    val color = MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 1f else 0.38f)
    val more = stringResource(R.string.transfer_task_actions)
    Box {
        Box(Modifier.size(CloudSpacing.touch).clip(CircleShape)
            .combinedClickable(enabled = enabled, role = Role.Button, onClick = onClick,
                onLongClickLabel = more, onLongClick = { expanded = true }), contentAlignment = Alignment.Center) {
            Icon(icon, label, Modifier.size(21.dp), tint = color)
        }
        CloudMenu(expanded && enabled, { expanded = false }) {
            CompactMenuItem(stringResource(if (upload) R.string.open_cloud_folder else R.string.open_download_folder),
                onClick = { expanded = false; onLocation() })
            if (canCancel) CompactMenuItem(stringResource(if (upload) R.string.cancel_upload else R.string.cancel_download),
                onClick = { expanded = false; onCancel() }, ink = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun transferSpeed(item: TransferItem): Long {
    var speed by remember(item.work?.id, item.running) { mutableLongStateOf(0) }
    LaunchedEffect(item.work?.id, item.running, item.speedSampleTime, item.bytesPerSecond) {
        val age = SystemClock.elapsedRealtime() - item.speedSampleTime
        speed = if (item.running && item.speedSampleTime >= 0 && age in 0L until TRANSFER_SPEED_STALE_MS) {
            item.bytesPerSecond
        } else 0L
        if (speed > 0) {
            delay(TRANSFER_SPEED_STALE_MS - age)
            speed = 0
        }
    }
    return speed
}
