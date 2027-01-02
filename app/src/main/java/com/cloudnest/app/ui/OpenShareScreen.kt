package com.cloudnest.app.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cloudnest.app.CloudModel
import com.cloudnest.app.R
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import com.cloudnest.app.data.IncomingShareHistory
import com.cloudnest.app.data.OpenedShare
import com.cloudnest.app.data.OpenedShareStatus
import com.cloudnest.app.data.ShareLink
import com.cloudnest.app.data.ShareTransferRecord
import com.cloudnest.app.data.TransferHistoryItem
import com.cloudnest.app.data.TransferHistoryStatus
import com.cloudnest.app.data.fileKind
import java.time.Instant
import java.time.ZoneId

private val shareCardShape = RoundedCornerShape(20.dp)
internal val shareFieldShape = RoundedCornerShape(14.dp)

internal val ColorScheme.shareBackground: Color
    get() = if (usesDarkSurfaces) background else Color(0xFFF4F6F9)

private val ColorScheme.shareBlue: Color
    get() = if (usesDarkSurfaces) Color(0xFF306BC9) else Color(0xFF2E6BE6)

@Composable
internal fun OpenShareScreen(model: CloudModel, back: () -> Unit, open: (ShareLink) -> Unit, signIn: () -> Unit,
    openLocation: (String) -> Unit,
) {
    val id = model.session?.id
    val drafts = rememberSaveableStateHolder()
    var batch by rememberSaveable { mutableStateOf(false) }
    var records by rememberSaveable { mutableStateOf(false) }
    // Batch validation writes history for each link. Read it only when a visible tab needs it.
    val history = if (batch && !records) IncomingShareHistory() else key(id) {
        produceState(IncomingShareHistory(), model.incomingShareRevision) {
            if (id != null) value = model.incomingShareHistory(id)
        }.value
    }
    val transferSelection = remember(id) { ListSelection<String>() }
    val focus = LocalFocusManager.current
    val saving = model.savingIncomingShares
    val close = {
        if (!saving && !transferSelection.busy) {
            focus.clearFocus()
            when {
                records && transferSelection.active -> transferSelection.clear()
                records -> records = false
                else -> back()
            }
        }
    }
    BackHandler(onBack = close)

    SharePage {
        Header(if (records) stringResource(R.string.share_transfer_history) else stringResource(R.string.open_share_link),
            back = close, backSymbol = MiuixIcons.Symbol.ChevronBackward, actions = {
                if (!records) HeaderActionIcon(Icons.Outlined.History, stringResource(R.string.share_transfer_history),
                    { focus.clearFocus(); records = true }, enabled = !saving)
            })
        if (records) {
            key(id) {
                ShareTransferHistory(model, id, history, transferSelection, open, openLocation)
            }
        } else {
            val section = if (batch) 1 else 0
            val selectSection: (Int) -> Unit = {
                focus.clearFocus()
                batch = it == 1
            }
            val swipe = if (saving) Modifier else Modifier.swipeTabs(section, 2, selectSection)
            Column(Modifier.fillMaxSize().then(swipe)) {
                ShareSegments(listOf(stringResource(R.string.share_single_open), stringResource(R.string.share_batch_transfer)),
                    section, selectSection,
                    Modifier.padding(horizontal = 20.dp, vertical = 8.dp), enabled = !saving,
                    icons = listOf(Icons.Outlined.Link, Icons.Outlined.Layers))
                drafts.SaveableStateProvider(if (batch) "batch" else "single") {
                    if (batch) BatchShareScreen(model, signIn)
                    else SingleShareForm(history.opened.filter(OpenedShare::recent), history.transfers, { id?.let(model::clearOpenedShares) }, open,
                        clipboardDetected = { model.rememberCopiedShare(it); model.dismissClipboardShare() })
                }
            }
        }
    }
}

@Composable
internal fun SharePage(content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().background(colors.shareBackground), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 730.dp).fillMaxSize(), content = content)
    }
}

@Composable
internal fun ShareContentWithDock(modifier: Modifier = Modifier, dock: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    var dockHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    Column(modifier.fillMaxWidth()) {
        // The keyboard covers the fixed dock first. Inset the list only by the remaining height.
        Column(Modifier.weight(1f).fillMaxWidth()
            .consumeWindowInsets(PaddingValues(bottom = with(density) { dockHeight.toDp() })).imePadding(),
            content = content)
        Column(Modifier.fillMaxWidth().onSizeChanged { dockHeight = it.height }, content = dock)
    }
}

@Composable
internal fun ShareSegments(labels: List<String>, selected: Int, select: (Int) -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, icons: List<ImageVector> = emptyList(),
) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().background(
        if (colors.usesDarkSurfaces) colors.surfaceContainerHigh else Color(0xFFE8EEF5), CircleShape)
        .padding(4.dp).selectableGroup()) {
        labels.forEachIndexed { index, label ->
            val active = index == selected
            val ink = if (active) colors.primary else colors.onSurfaceVariant
            Row(Modifier.weight(1f).clip(CircleShape)
                .background(if (active) colors.surface else Color.Transparent)
                .selectable(active, enabled = enabled, role = Role.Tab, onClick = { select(index) })
                .heightIn(min = CloudSpacing.touch).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                icons.getOrNull(index)?.let { Icon(it, null, Modifier.size(17.dp), tint = ink) }
                Text(label, color = ink, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun SharePanel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), color = colors.surface, shape = shareCardShape,
        border = BorderStroke(1.dp, colors.outlineVariant), content = content)
}

@Composable
internal fun ShareBanner(icon: ImageVector, title: String, detail: String?, modifier: Modifier = Modifier,
    action: @Composable (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val stops = if (colors.usesDarkSurfaces) listOf(colors.surfaceContainerHigh, colors.surfaceContainerLow)
        else listOf(Color(0xFFEAF3FC), Color(0xFFE6F3EC))
    Row(modifier.fillMaxWidth().clip(shareCardShape).background(Brush.horizontalGradient(stops))
        .padding(horizontal = 14.dp, vertical = 7.dp).heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), tint = colors.primary)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = colors.onSurface,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        action?.invoke()
    }
}

internal enum class ShareStatusTone { Mint, Blue, Amber, Neutral }

@Composable
internal fun ShareStatusLabel(label: String, tone: ShareStatusTone) {
    val dark = MaterialTheme.colorScheme.usesDarkSurfaces
    val (background, ink) = when (tone) {
        ShareStatusTone.Mint -> if (dark) Color(0xFF193730) to Color(0xFF94D5BB) else Color(0xFFE2F3EB) to Color(0xFF246D54)
        ShareStatusTone.Blue -> if (dark) Color(0xFF1D3554) to Color(0xFFA9C9FF) else Color(0xFFE8F0FD) to Color(0xFF2259C5)
        ShareStatusTone.Amber -> if (dark) Color(0xFF3D2E19) to Color(0xFFF2C58D) else Color(0xFFFCF0DB) to Color(0xFF805012)
        ShareStatusTone.Neutral -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(label, Modifier.background(background, CircleShape).padding(horizontal = 9.dp, vertical = 4.dp),
        color = ink, maxLines = 1, style = MaterialTheme.typography.labelSmall)
}

@Composable
internal fun SharePrimaryButton(label: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, pill: Boolean = true,
) {
    Button(onClick, modifier.heightIn(min = 50.dp), enabled = enabled,
        shape = if (pill) CircleShape else RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.shareBlue, contentColor = Color.White),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        Icon(icon, null, Modifier.size(18.dp))
        Spacer(Modifier.width(7.dp))
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun ShareDock(title: String, detail: String?, label: String, enabled: Boolean, save: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp).fillMaxWidth(),
        shape = CircleShape, color = colors.surface, border = BorderStroke(1.dp, colors.outlineVariant),
        shadowElevation = 3.dp) {
        Row(Modifier.padding(start = 18.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            SharePrimaryButton(label, Icons.Outlined.CloudDownload, save, enabled = enabled)
        }
    }
}

internal fun readShareClipboard(context: Context): String =
    runCatching {
        val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip ?: return ""
        (0 until clip.itemCount).joinToString("\n") {
            val item = clip.getItemAt(it)
            item.text?.toString() ?: item.uri?.toString().orEmpty()
        }.take(32_000)
    }.getOrDefault("")

internal fun String.shareCode() = filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }.take(4)

@Composable
internal fun ShareCodeField(state: TextFieldState, submit: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val title = stringResource(R.string.share_code)
    val code = state.text
    BasicTextField(state, modifier.semantics { contentDescription = title },
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.Transparent),
        lineLimits = TextFieldLineLimits.SingleLine, cursorBrush = SolidColor(Color.Transparent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Go),
        onKeyboardAction = { submit() },
        inputTransformation = InputTransformation {
            val proposed = asCharSequence().toString()
            val cleaned = proposed.shareCode()
            if (cleaned != proposed) replace(0, length, cleaned)
        },
        decorator = { inner ->
            Box {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(4) { index ->
                        Box(Modifier.size(49.dp).border(1.dp,
                            if (index == code.length) colors.primary else colors.outlineVariant, shareFieldShape),
                            contentAlignment = Alignment.Center) {
                            Text(code.getOrNull(index)?.toString().orEmpty(), fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Box(Modifier.matchParentSize()) { inner() }
            }
        })
}

@Composable
private fun SingleShareForm(opened: List<OpenedShare>, transfers: List<ShareTransferRecord>, clearHistory: () -> Unit,
    open: (ShareLink) -> Unit, clipboardDetected: (ShareLink) -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var url by rememberSaveable { mutableStateOf("") }
    val codeInput = rememberTextFieldState()
    val code = codeInput.text.toString()
    var fromClipboard by rememberSaveable { mutableStateOf(false) }
    var detectedCode by rememberSaveable { mutableStateOf("") }
    val autoCode = code.isNotEmpty() && code == detectedCode
    var initialized by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<Int?>(null) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }

    fun paste(report: Boolean) {
        val link = ShareLink.parse(readShareClipboard(context))
        if (link != null) {
            url = link.displayUrl
            codeInput.setTextAndPlaceCursorAtEnd(link.code)
            detectedCode = link.code
            fromClipboard = true
            error = null
            clipboardDetected(link)
        } else if (report) error = R.string.clipboard_no_link
    }
    LaunchedEffect(Unit) {
        if (!initialized) {
            initialized = true
            paste(false)
        }
    }
    val submit = {
        val link = ShareLink.parse(url)
        when {
            link == null -> error = R.string.share_link_invalid
            code.length in 1..3 -> error = R.string.share_code_incomplete
            else -> { focus.clearFocus(); open(link.copy(code = code.ifBlank { link.code })) }
        }
    }
    val savedSlugs = remember(transfers) { transfers.mapNotNullTo(hashSetOf()) { if (it.saved > 0) it.link.shortCode else null } }
    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            ShareBanner(Icons.Outlined.ContentPaste,
                stringResource(if (fromClipboard) R.string.share_clipboard_recognized else R.string.share_clipboard_label),
                detail = null) {
                Button(onClick = { paste(true) }, modifier = Modifier.heightIn(min = CloudSpacing.touch), shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.shareBlue, contentColor = Color.White),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                    Text(stringResource(if (fromClipboard) R.string.share_paste_again else R.string.paste))
                }
            }
        }
        item {
            SharePanel {
                Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.share_link_label), style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(url, { raw ->
                        val link = ShareLink.parse(raw)
                        val containsCode = !link?.code.isNullOrBlank()
                        if (containsCode) {
                            codeInput.setTextAndPlaceCursorAtEnd(link.code)
                            detectedCode = link.code
                        } else if (raw.isBlank() || autoCode && link != null && link.shortCode != ShareLink.parse(url)?.shortCode) {
                            codeInput.clearText()
                            detectedCode = ""
                        }
                        url = if (containsCode) link.displayUrl else raw.take(16_000)
                        fromClipboard = false
                        error = null
                    }, Modifier.fillMaxWidth(), singleLine = true, shape = shareFieldShape,
                        placeholder = { Text(stringResource(R.string.share_input), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Icons.Outlined.Link, null, tint = colors.primary) },
                        trailingIcon = if (url.isBlank()) null else {
                            { IconButton(onClick = { url = ""; codeInput.clearText(); detectedCode = ""; fromClipboard = false; error = null }) {
                                Icon(Icons.Outlined.Close, stringResource(R.string.share_clear))
                            } }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { submit() }),
                        colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = colors.shareBackground,
                            unfocusedBorderColor = colors.outlineVariant))
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = 28.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.share_code), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        if (autoCode) ShareStatusLabel(stringResource(R.string.share_auto_code), ShareStatusTone.Mint)
                    }
                    ShareCodeField(codeInput, submit)
                    error?.takeUnless { it == R.string.share_code_incomplete && code.length !in 1..3 }?.let { Text(stringResource(it), color = colors.error, style = MaterialTheme.typography.bodySmall) }
                    SharePrimaryButton(stringResource(R.string.open_share), Icons.AutoMirrored.Outlined.ArrowForward, submit,
                        Modifier.fillMaxWidth().padding(top = 6.dp), enabled = url.isNotBlank(), pill = false)
                }
            }
        }
        item {
            Column {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.share_recent), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (opened.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text(stringResource(R.string.share_clear)) }
                }
                SharePanel {
                    Column {
                        if (opened.isEmpty()) Text(stringResource(R.string.share_no_recent), Modifier.padding(16.dp),
                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        opened.take(4).forEachIndexed { index, record ->
                            if (index > 0) HorizontalDivider(Modifier.padding(start = 64.dp), color = colors.outlineVariant)
                            val (label, tone) = when {
                                record.status == OpenedShareStatus.Expired -> R.string.share_expired to ShareStatusTone.Neutral
                                record.link.shortCode in savedSlugs -> R.string.share_saved to ShareStatusTone.Blue
                                else -> R.string.share_available to ShareStatusTone.Mint
                            }
                            ShareRecordRow(record.name, shareDate(record.time), label, tone, { focus.clearFocus(); open(record.link) })
                        }
                    }
                }
            }
        }
    }
    if (confirmClear) CloudDialog(onDismissRequest = { confirmClear = false },
        title = { Text(stringResource(R.string.share_clear_recent)) },
        confirmButton = { TextButton(onClick = { confirmClear = false; clearHistory() }) { Text(stringResource(R.string.share_clear)) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } })
}

@Composable
internal fun ShareRecordRow(name: String, detail: String, status: Int, tone: ShareStatusTone, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(horizontal = 12.dp, vertical = 9.dp)
        .heightIn(min = 42.dp), horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
        FileArtwork(name, fileKind(name, directory = '.' !in name), Modifier.size(40.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        ShareStatusLabel(stringResource(status), tone)
        Icon(Icons.Outlined.ChevronRight, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun ColumnScope.ShareTransferHistory(model: CloudModel, account: String?, history: IncomingShareHistory,
    selection: ListSelection<String>, open: (ShareLink) -> Unit, openLocation: (String) -> Unit,
) {
    val context = LocalContext.current
    val statuses = TransferHistoryStatus.entries
    var section by rememberSaveable { mutableIntStateOf(0) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var details by remember { mutableStateOf<TransferHistoryItem?>(null) }
    val nextExpiry = remember(history, now) {
        history.opened.asSequence().filter { it.expiresAt > now }.minOfOrNull(OpenedShare::expiresAt)
    }
    ShareExpiryEffect(nextExpiry) { now = it }
    val wanted = statuses.getOrNull(section - 1)
    val records = remember(history, now) { history.records(now) }
    val visible = remember(records, wanted) { if (wanted == null) records else records.filter { it.status == wanted } }
    val checked = remember(visible, selection.ids) { visible.filter { it.id in selection.ids } }
    LaunchedEffect(visible) { selection.retain(visible.mapTo(hashSetOf()) { it.id }) }
    fun changeSection(index: Int) {
        selection.clear()
        section = index
    }

    SegmentedFilters(listOf(stringResource(R.string.transfer_all)) + statuses.map { stringResource(it.label) },
        section, !selection.busy, ::changeSection)
    val swipe = if (selection.busy || selection.active) Modifier
        else Modifier.swipeTabs(section, statuses.size + 1, ::changeSection)
    Box(Modifier.fillMaxWidth().weight(1f).then(swipe)) {
        if (visible.isEmpty()) {
            ListEmptyState(stringResource(R.string.share_no_transfers), rememberVectorPainter(Icons.Outlined.Share),
                Modifier.padding(top = 2.dp, bottom = 8.dp + LocalBottomClearance.current))
        } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(CloudSpacing.gutter, 6.dp, CloudSpacing.gutter, 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(visible, key = TransferHistoryItem::id) { record ->
                val selected = record.id in selection.ids
                val colors = MaterialTheme.colorScheme
                val subtitle = listOfNotNull(stringResource(record.status.label), shareDate(record.time), record.transfer?.target)
                    .joinToString(" · ")
                CompactRecordCard(record.name, subtitle, selected, Modifier.clickable(enabled = !selection.busy) {
                    if (selection.active) selection.toggle(record.id) else details = record
                }, detailColor = if (record.transfer?.error != null && record.status == TransferHistoryStatus.Unsaved) colors.error
                    else colors.onSurfaceVariant, actionSpacing = (-11).dp, actionGap = (-7).dp,
                    leading = { FileArtwork(record.name, fileKind(record.name, directory = '.' !in record.name), Modifier.size(36.dp)) }) {
                    IconButton(enabled = !selection.busy && record.status != TransferHistoryStatus.Expired,
                        modifier = Modifier.size(40.dp), onClick = {
                        model.rememberCopiedShare(record.link)
                        copyLink(context, record.link.outputUrl, R.string.share)
                    }) { Icon(Icons.Outlined.ContentCopy, stringResource(R.string.copy_download_link)) }
                    ListSelectionControl(selected, selecting = false, label = stringResource(
                        if (selected) R.string.deselect_item else R.string.select_item, record.name), enabled = !selection.busy) {
                        selection.toggle(record.id)
                    }
                }
            }
        }
    }
    if (account != null && checked.isNotEmpty()) {
        SelectionActions(listOf(FileCommand.Delete), enabled = !selection.busy && selection.action == null) {
            selection.action = it
        }
        if (selection.action == FileCommand.Delete) ConfirmationDialog(
            title = stringResource(R.string.delete_share_transfer_records),
            message = stringResource(R.string.delete_share_transfer_records_message),
            close = { selection.action = null }, neutralDark = true, emphasis = false,
            confirm = {
                selection.action = null
                selection.busy = true
                model.action {
                    try {
                        model.deleteTransferHistory(account, checked)
                        selection.clear()
                    } finally {
                        selection.busy = false
                    }
                }
            },
        )
    }
    details?.let { record ->
        val transfer = record.transfer
        CompactDialog(record.name, { details = null }, actions = {
            TextButton(onClick = { details = null; open(record.link) }) { Text(stringResource(R.string.open_share)) }
            if (transfer != null) TextButton(onClick = { details = null; openLocation(transfer.target) }) {
                Text(stringResource(R.string.open_cloud_folder))
            }
        }) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${stringResource(record.status.label)} · ${shareDate(record.time)}")
                if (transfer != null) {
                    Text("${stringResource(R.string.save_to)} ${transfer.target}")
                    Text(stringResource(R.string.share_saved_counts, transfer.saved, transfer.skipped))
                    transfer.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
}

private val TransferHistoryStatus.label: Int get() = when (this) {
    TransferHistoryStatus.Saved -> R.string.share_saved
    TransferHistoryStatus.Unsaved -> R.string.share_not_saved
    TransferHistoryStatus.Expired -> R.string.share_transfer_expired
}

internal fun shareDate(time: Long): String =
    fileDateTimeFormat.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))
