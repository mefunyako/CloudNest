package com.cloudnest.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cloudnest.app.CloudModel
import com.cloudnest.app.R
import com.cloudnest.app.ShareScanActivity
import com.cloudnest.app.data.DriveError
import com.cloudnest.app.data.FileKind
import com.cloudnest.app.data.OpenedShareStatus
import com.cloudnest.app.data.ShareConflict
import com.cloudnest.app.data.ShareLink
import com.cloudnest.app.data.SharedFolder
import com.cloudnest.app.data.ShareTransferRequest
import com.cloudnest.app.data.isExpiredShare
import com.cloudnest.app.data.isShareCodeError
import com.cloudnest.app.data.knownTotalBytes
import com.cloudnest.app.data.readShareDirectory
import com.cloudnest.app.errorMessage
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private data class BatchResult(val folder: SharedFolder?, val error: Exception? = null) {
    val available = folder?.files?.isNotEmpty() == true
    val bytes = folder?.files?.shareKnownBytes()
}

@Composable
internal fun ColumnScope.BatchShareScreen(model: CloudModel, signIn: () -> Unit) {
    val id = model.session?.id
    val context = LocalContext.current
    val resources = LocalResources.current
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    val locale = LocalConfiguration.current.locales[0]
    val input = rememberTextFieldState()
    val raw = input.text.toString()
    var overrides by rememberSaveable { mutableStateOf(emptyMap<String, String>()) }
    val parsed = remember(raw) { ShareLink.parseAll(raw) }
    val links = remember(parsed, overrides) {
        parsed.map { link -> overrides[link.shortCode]?.let { link.copy(code = it) } ?: link }
    }
    var selected by rememberSaveable(id) { mutableStateOf(emptySet<String>()) }
    var transferred by rememberSaveable(id) { mutableStateOf(emptySet<String>()) }
    val entries = remember(id) { mutableStateMapOf<String, BatchResult>() }
    var retry by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<ShareLink?>(null) }
    var choose by rememberSaveable { mutableStateOf(false) }
    var target by remember(model, id) { mutableStateOf(id?.let(model::shareSaveFolder) ?: "/") }
    var conflict by rememberSaveable { mutableStateOf(ShareConflict.Smart) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var clipboardError by rememberSaveable { mutableStateOf<Int?>(null) }
    val busy = model.savingIncomingShares
    val available = remember(links, entries.toMap(), transferred) {
        links.filter { entries[it.outputUrl]?.available == true && it.outputUrl !in transferred }
    }
    val picked = remember(available, selected) { available.filter { it.outputUrl in selected } }
    val allSelected = available.isNotEmpty() && picked.size == available.size
    val pickedBytes = picked.knownTotalBytes { entries[it.outputUrl]?.bytes }
    val scanPrompt = stringResource(R.string.share_scan)
    fun pasteLinks(text: String) {
        val lines = pastedShareLines(text)
        if (lines.isEmpty()) clipboardError = R.string.share_link_invalid
        else {
            val appended = input.text.toString().trimEnd() + (if (input.text.isBlank()) "" else "\n") + lines + "\n"
            if (appended.length <= 32_000) input.setTextAndPlaceCursorAtEnd(appended)
            clipboardError = null
        }
    }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let(::pasteLinks)
    }
    val formatPaste = remember {
        InputTransformation {
            if (length > 32_000) {
                revertAllChanges()
            } else if (changes.changeCount == 1) {
                val inserted = changes.getRange(0)
                if (inserted.length > 1) {
                    val text = asCharSequence()
                    val lines = pastedShareLines(text.subSequence(inserted.min, inserted.max).toString())
                    if (lines.isNotEmpty()) {
                        val separator = if (inserted.min > 0 && text[inserted.min - 1] != '\n') "\n" else ""
                        val suffix = if (text.getOrNull(inserted.max) == '\n') "" else "\n"
                        val content = separator + lines + suffix
                        if (length - inserted.length + content.length <= 32_000) {
                            replace(inserted.min, inserted.max, content)
                            placeCursorBeforeCharAt(inserted.min + content.length)
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(raw) { clipboardError = null }
    LaunchedEffect(links, id, retry) {
        delay(350)
        if (id == null) return@LaunchedEffect
        val keys = links.mapTo(hashSetOf()) { it.outputUrl }
        entries.keys.retainAll(keys)
        selected = selected.intersect(keys)
        for (link in links) {
            val key = link.outputUrl
            if (key in entries) continue
            entries[key] = try {
                val folder = model.api.readShareDirectory(model.api.active(id), link, "/")
                model.rememberOpenedShare(id, link, folder.shareTitle(link), OpenedShareStatus.Available, folder.metadata.expiry)
                BatchResult(folder)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is DriveError && e.isExpiredShare()) {
                    model.rememberOpenedShare(id, link, link.displayUrl, OpenedShareStatus.Expired)
                }
                BatchResult(null, e)
            }
        }
    }

    ShareContentWithDock(Modifier.weight(1f), dock = {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Box(Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp)) {
            BatchShareDestination(target, conflict, { conflict = it }, !busy) {
                if (id != null) choose = true else signIn()
            }
        }
        val label = if (id == null) R.string.sign_in_baidu else R.string.share_batch_transfer
        ShareDock(stringResource(R.string.share_selected_links, picked.size),
            pickedBytes?.let { stringResource(R.string.share_estimated_space, formatByteSize(it, locale)) },
            stringResource(label), !busy && (picked.isNotEmpty() || (id == null && links.isNotEmpty()))) {
            focus.clearFocus()
            if (id == null) signIn()
            else {
                val requests = picked.mapNotNull { link ->
                    val folder = entries[link.outputUrl]?.folder ?: return@mapNotNull null
                    ShareTransferRequest(link, folder.shareTitle(link), folder, folder.files)
                }
                error = null
                model.saveIncomingShares(id, requests, target, conflict) { results ->
                    val done = results.mapNotNullTo(hashSetOf()) { if (it.error == null) it.link.outputUrl else null }
                    transferred = transferred + done
                    selected = selected - done
                    error = results.filter { it.error != null }.joinToString("\n") { "${it.name}：${it.error}" }.ifBlank { null }
                    if (done.isNotEmpty()) model.showError(resources.getString(R.string.share_batch_finished, done.size))
                }
            }
        }
    }) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                SharePanel {
                    Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.share_batch_paste), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            TextButton(enabled = !busy && raw.isNotEmpty(), onClick = {
                                input.clearText()
                                selected = emptySet()
                                overrides = emptyMap()
                                clipboardError = null
                                error = null
                            }) { Text(stringResource(R.string.share_clear)) }
                        }
                        OutlinedTextField(input, Modifier.fillMaxWidth(), inputTransformation = formatPaste,
                            enabled = !busy, lineLimits = TextFieldLineLimits.MultiLine(3, 4), shape = shareFieldShape,
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            placeholder = { Text(stringResource(R.string.share_batch_hint)) },
                            colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = colors.shareBackground,
                                unfocusedBorderColor = colors.outlineVariant))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = {
                                pasteLinks(readShareClipboard(context))
                            }, modifier = Modifier.weight(1f).heightIn(min = 48.dp), enabled = !busy,
                                contentPadding = PaddingValues(7.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(containerColor = colors.primaryContainer,
                                    contentColor = colors.onPrimaryContainer)) {
                                Icon(Icons.Outlined.ContentPaste, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.share_batch_clipboard), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            FilledTonalButton(onClick = {
                                focus.clearFocus()
                                scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                    .setCaptureActivity(ShareScanActivity::class.java)
                                    .addExtra(ShareScanActivity.EXTRA_DARK_APPEARANCE, colors.usesDarkSurfaces)
                                    .setBeepEnabled(false).setOrientationLocked(false))
                            }, modifier = Modifier.weight(1f).heightIn(min = 48.dp), enabled = !busy,
                                contentPadding = PaddingValues(7.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(containerColor = if (colors.usesDarkSurfaces)
                                    Color(0xFF193730) else Color(0xFFE2F3EB),
                                    contentColor = if (colors.usesDarkSurfaces) Color(0xFF94D5BB)
                                        else Color(0xFF246D54))) {
                                Icon(Icons.Outlined.QrCodeScanner, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(scanPrompt, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        clipboardError?.let { Text(stringResource(it), color = colors.error, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.share_recognized_count, links.size), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium)
                    if (available.isNotEmpty()) {
                        Text(stringResource(R.string.share_available_count, available.size),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        TextButton(enabled = !busy, onClick = {
                            selected = if (allSelected) emptySet() else available.mapTo(linkedSetOf()) { it.outputUrl }
                        }) { Text(stringResource(if (allSelected) R.string.deselect_all else R.string.select_all)) }
                    }
                }
            }
            if (links.isEmpty()) item {
                SharePanel {
                    Text(stringResource(R.string.share_batch_empty), Modifier.padding(16.dp),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
            items(links, key = ShareLink::shortCode) { link ->
                val key = link.outputUrl
                val result = entries[key]
                val selectable = result?.available == true && key !in transferred
                val failure = result?.error
                val status = when {
                    key in transferred -> R.string.share_saved to ShareStatusTone.Blue
                    id == null -> R.string.sign_in_baidu to ShareStatusTone.Neutral
                    result == null -> R.string.share_checking to ShareStatusTone.Neutral
                    failure is DriveError && failure.isExpiredShare() -> R.string.share_expired to ShareStatusTone.Neutral
                    failure is DriveError && failure.isShareCodeError(link.code) -> R.string.share_code_required to ShareStatusTone.Amber
                    failure != null -> R.string.share_transfer_attention to ShareStatusTone.Amber
                    result.available -> R.string.share_can_save to ShareStatusTone.Mint
                    else -> R.string.share_no_files to ShareStatusTone.Neutral
                }
                fun tap() {
                    if (id == null) signIn()
                    else if (selectable) {
                        selected = if (key in selected) selected - key else selected + key
                    } else if (failure != null && !(failure is DriveError && failure.isExpiredShare())) editing = link
                }
                val files = result?.folder?.files.orEmpty()
                val name = result?.folder?.shareTitle(link) ?: link.displayUrl
                val detail = when {
                    files.isNotEmpty() -> listOfNotNull(stringResource(R.string.share_items_count, files.size),
                        result?.bytes?.let { formatByteSize(it, locale) },
                        link.code.takeIf(String::isNotEmpty)?.let { stringResource(R.string.share_code_value, it) }).joinToString(" · ")
                    failure != null -> errorMessage(failure)
                    else -> link.displayUrl
                }
                BatchShareRow(name, detail, files.singleOrNull()?.kind ?: FileKind.Folder,
                    selectable && key in selected, selectable && !busy,
                    status.first, status.second, !busy && (id == null || result != null), ::tap)
            }
            error?.let { message -> item { Text(message, color = colors.error, style = MaterialTheme.typography.bodySmall) } }
        }
    }
    if (choose && id != null) {
        val access = entries.values.firstNotNullOfOrNull { it.folder?.webAccess }
        SaveLocationDialog({ choose = false },
            { path, page -> model.api.shareTargets(model.api.active(id), path, page, access) },
            initialPath = target) { path ->
            model.setShareSaveFolder(id, path)
            target = path
            choose = false
        }
    }

    editing?.let { link ->
        val result = entries[link.outputUrl]
        val codeInput = key(link.outputUrl) { rememberTextFieldState(link.code) }
        val code = codeInput.text.toString()
        val retryLink = {
            overrides = overrides + (link.shortCode to code)
            entries.remove(link.outputUrl)
            retry++
            editing = null
        }
        CompactDialog(stringResource(R.string.share_code), { editing = null }, actions = {
            TextButton(onClick = { editing = null }) { Text(stringResource(R.string.cancel)) }
            TextButton(onClick = retryLink, enabled = code.isEmpty() || code.length == 4) { Text(stringResource(R.string.retry)) }
        }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                result?.error?.let { Text(errorMessage(it), style = MaterialTheme.typography.bodySmall) }
                ShareCodeField(codeInput, { if (code.isEmpty() || code.length == 4) retryLink() })
            }
        }
    }
}

@Composable
internal fun BatchShareRow(name: String, detail: String, kind: FileKind, selected: Boolean, selectable: Boolean,
    label: Int, tone: ShareStatusTone, enabled: Boolean, tap: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    SharePanel {
        Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = tap)
            .padding(start = 3.dp, end = 12.dp, top = 6.dp, bottom = 6.dp).heightIn(min = 49.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val selectLabel = stringResource(if (selected) R.string.deselect_named_file else R.string.select_named_file, name)
            FileArtwork(name, kind, Modifier.size(36.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ShareStatusLabel(stringResource(label), tone)
            ListSelectionControl(selected, selecting = false, label = selectLabel, enabled = selectable, onSelect = tap)
        }
    }
}

@Composable
private fun BatchShareDestination(target: String, conflict: ShareConflict,
    change: (ShareConflict) -> Unit, enabled: Boolean, choose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    SharePanel {
        Row(Modifier.padding(start = 8.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 54.dp).clickable(enabled, role = Role.Button, onClick = choose),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FileArtwork(target, FileKind.Folder, Modifier.size(36.dp))
                Column(Modifier.padding(end = 4.dp)) {
                    Text(stringResource(R.string.save_to), style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant)
                    Text(target, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            ShareConflictPicker(conflict, change, enabled)
            IconButton(onClick = choose, enabled = enabled) {
                Icon(Icons.Outlined.ChevronRight, stringResource(R.string.save_to), Modifier.size(18.dp),
                    tint = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun ShareConflictPicker(conflict: ShareConflict, change: (ShareConflict) -> Unit, enabled: Boolean = true) {
    var expanded by remember(enabled) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val options = ShareConflict.entries
    Box {
        Surface(onClick = { expanded = true }, enabled = enabled, shape = CircleShape, color = colors.surfaceVariant) {
            Row(Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val ink = if (enabled) colors.onSurfaceVariant else colors.onSurfaceVariant.copy(alpha = 0.38f)
                Text(stringResource(conflict.label), color = ink, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                ChoiceMenuIndicator(ink)
            }
        }
        CompactChoiceMenu(options.map { stringResource(it.label) }, conflict.ordinal, expanded && enabled,
            { expanded = false }, selectedContentColor = colors.primary) { index ->
            change(options[index])
        }
    }
}

internal fun pastedShareLines(text: String): String = ShareLink.parseAll(text).joinToString("\n") { it.outputUrl }

private val ShareConflict.label: Int get() = when (this) {
    ShareConflict.Smart -> R.string.share_conflict_smart
    ShareConflict.Skip -> R.string.share_conflict_skip
    ShareConflict.KeepBoth -> R.string.share_conflict_keep
    ShareConflict.Overwrite -> R.string.share_conflict_overwrite
}
