package com.cloudnest.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.cloudnest.app.CloudModel
import com.cloudnest.app.R
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import com.cloudnest.app.data.DriveError
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.DriveSession
import com.cloudnest.app.data.DrivePage
import com.cloudnest.app.data.DriveTotals
import com.cloudnest.app.data.FileKind
import com.cloudnest.app.data.OpenedShareStatus
import com.cloudnest.app.data.ShareConflict
import com.cloudnest.app.data.ShareExpiry
import com.cloudnest.app.data.ShareLink
import com.cloudnest.app.data.ShareMetadata
import com.cloudnest.app.data.ShareTransferRequest
import com.cloudnest.app.data.SharedFolder
import com.cloudnest.app.data.driveSelectionRoots
import com.cloudnest.app.data.isExpiredShare
import com.cloudnest.app.data.isShareCodeError
import com.cloudnest.app.data.knownTotalBytes
import com.cloudnest.app.data.parentPath
import com.cloudnest.app.data.readShareDirectory
import com.cloudnest.app.data.sharePathFolders
import com.cloudnest.app.data.summarizeDriveFiles
import com.cloudnest.app.data.walkDriveFolders
import com.cloudnest.app.errorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.time.ZoneId

internal fun SharedFolder.shareTitle(link: ShareLink): String =
    title ?: files.firstOrNull()?.name ?: link.displayUrl

internal fun List<DriveFile>.shareKnownBytes(): Long? =
    knownTotalBytes { if (it.directory || !it.hasKnownSize) null else it.bytes }

private val shareFilters = listOf(null, FileKind.Video, FileKind.Image, FileKind.Document, FileKind.Folder)
private val shareFilterLabels = listOf(R.string.transfer_all, R.string.video, R.string.share_images, R.string.share_documents, R.string.share_folders)

@Composable
internal fun ShareFilesScreen(model: CloudModel, initialLink: ShareLink, close: () -> Unit) {
    val session = model.session ?: return
    val id = session.id
    val savedMessage = stringResource(R.string.share_saved)
    val locale = LocalConfiguration.current.locales[0]
    val focus = LocalFocusManager.current
    var code by rememberSaveable { mutableStateOf(initialLink.code) }
    val link = remember(initialLink, code) { initialLink.copy(code = code) }
    val codeInput = key(code) { rememberTextFieldState(code) }
    val codeDraft = codeInput.text.toString()
    var path by rememberSaveable(code) { mutableStateOf("/") }
    var filter by rememberSaveable { mutableStateOf<FileKind?>(null) }
    var grid by rememberSaveable { mutableStateOf(false) }
    var order by rememberSaveable { mutableStateOf("name") }
    var descending by rememberSaveable { mutableStateOf(false) }
    var picked by remember(link) { mutableStateOf(emptyMap<String, DriveFile>()) }
    val cache = remember(link) { mutableStateMapOf<String, SharedFolder>() }
    val source = cache["/"]
    var loading by remember(link, path) { mutableStateOf(true) }
    var loadError by remember(link, path) { mutableStateOf<Exception?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var searchMode by rememberSaveable { mutableStateOf(false) }
    val search = rememberTextFieldState()
    val query = search.text.toString().trim()
    var wholeShare by rememberSaveable { mutableStateOf(true) }
    var searchLoading by remember(link, path, query, wholeShare) { mutableStateOf(false) }
    var searchError by remember(link, path, query, wholeShare) { mutableStateOf<Exception?>(null) }
    var results by remember(link, path, query, wholeShare) { mutableStateOf(emptyList<DriveFile>()) }
    var searchRetry by remember { mutableIntStateOf(0) }
    var choose by rememberSaveable { mutableStateOf(false) }
    var destination by remember(model, id) { mutableStateOf(model.shareSaveFolder(id)) }
    var conflict by rememberSaveable { mutableStateOf(ShareConflict.Smart) }
    var saveError by rememberSaveable { mutableStateOf<String?>(null) }
    val saving = model.savingIncomingShares

    fun clearSearch() {
        focus.clearFocus()
        search.clearText()
        searchMode = false
        filter = null
    }
    fun back() {
        if (saving) return
        when {
            searchMode -> clearSearch()
            picked.isNotEmpty() -> picked = emptyMap()
            path != "/" -> { path = sharePathFolders(path, source?.files.orEmpty()).dropLast(1).lastOrNull() ?: "/"; filter = null }
            else -> close()
        }
    }
    fun navigate(directory: String) {
        clearSearch()
        path = directory
    }
    fun toggle(file: DriveFile) {
        if (!saving) picked = if (file.path in picked) picked - file.path else picked + (file.path to file)
    }

    BackHandler(onBack = ::back)
    LaunchedEffect(link, path, reload) {
        val cached = cache[path]
        if (cached != null) { loading = false; return@LaunchedEffect }
        loading = true
        loadError = null
        try {
            val current = model.api.active(id)
            val root = cache["/"] ?: model.api.readShareDirectory(current, link, "/").also {
                cache["/"] = it
            }
            if (path != "/") cache[path] = model.api.readShareDirectory(current, link, path, root)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = e
            if (cache["/"] == null && e is DriveError && e.isExpiredShare()) {
                model.rememberOpenedShare(id, link, link.displayUrl, OpenedShareStatus.Expired)
            }
        } finally {
            loading = false
        }
    }
    val thumbnailClient = remember(model.api, session, link, source?.webAccess) {
        source?.webAccess?.let { model.api.shareThumbnailClient(session, link, it) }
    }
    var metadata by remember(link, source) { mutableStateOf(source?.metadata ?: ShareMetadata()) }
    var totals by remember(link, source) { mutableStateOf<DriveTotals?>(null) }
    val containsFolders = remember(source) { source?.files?.any(DriveFile::directory) == true }
    var calculatingSize by remember(link, source) { mutableStateOf(containsFolders) }
    LaunchedEffect(id, link, source) {
        if (source == null) return@LaunchedEffect
        val access = source.webAccess
        val opened = model.rememberOpenedShare(id, link, source.shareTitle(link), OpenedShareStatus.Available, source.metadata.expiry)
        suspend fun mergeDetails(details: ShareMetadata) {
            val previousExpiry = metadata.expiry
            metadata = metadata.fillingMissing(details)
            val expiry = metadata.expiry ?: return
            if (expiry != previousExpiry) {
                opened.join()
                model.rememberShareExpiry(id, link, expiry)
            }
        }
        val ownerId = model.profile?.id?.takeIf { it > 0 }?.toString()
        if (metadata.needsExpiryLookup && ownerId == access.owner) {
            val expiry = shareDetailOrNull { model.api.ownedShareExpiry(model.api.active(id), link, access.shareId) }
            if (expiry != null) mergeDetails(ShareMetadata(expiry = expiry))
        }
        if (metadata.needsExpiryLookup) {
            val details = shareDetailOrNull { model.api.shareLinkMetadata(model.api.active(id), link, access) }
            if (details != null) mergeDetails(details)
        }
        if (metadata.needsExpiryLookup || metadata.ownerAvatar == null) {
            val page = shareDetailOrNull(12_000) { model.api.sharePageMetadata(model.api.active(id), link, access) }
            if (page != null) mergeDetails(page)
        }
    }
    LaunchedEffect(id, link, source) {
        val access = source?.webAccess ?: return@LaunchedEffect
        if (access.owner.isNotBlank() && (metadata.ownerName == null || metadata.ownerAvatar == null)) {
            val profile = shareDetailOrNull { model.api.shareOwner(model.api.active(id), link, access) }
            if (profile != null) metadata = metadata.fillingMissing(profile)
        }
    }
    suspend fun directoryPage(current: DriveSession, root: SharedFolder, folder: String, page: Int): DrivePage {
        // Cache entries contain the entire directory. Never substitute one mid-pagination.
        if (page == 1) cache[folder]?.let { return DrivePage(it.files, false) }
        val result = model.api.shared(current, link, folder, page, root)
        return DrivePage(result.files, result.more)
    }
    LaunchedEffect(id, link, source, reload) {
        if (source == null || !containsFolders || totals != null) return@LaunchedEffect
        calculatingSize = true
        try {
            val current = model.api.active(id)
            totals = summarizeDriveFiles(source.files, parallelism = 2) { folder, page ->
                directoryPage(current, source, folder, page)
            }
        } catch (_: IOException) {
            totals = null
        } finally {
            calculatingSize = false
        }
    }
    val directory = cache[path]
    LaunchedEffect(link, path, query, wholeShare, source, directory, searchRetry) {
        if (query.isEmpty() || source == null) return@LaunchedEffect
        if (!wholeShare) {
            results = directory?.files.orEmpty().filter { it.name.contains(query, ignoreCase = true) }
            return@LaunchedEffect
        }
        searchLoading = true
        searchError = null
        try {
            delay(300)
            val matches = mutableListOf<DriveFile>()
            val current = model.api.active(id)
            walkDriveFolders(listOf("/"), list = { folder, page ->
                directoryPage(current, source, folder, page)
            }, parallelism = 2, onPage = {
                if (results.size != matches.size) results = matches.toList()
            }) { file -> if (file.name.contains(query, ignoreCase = true)) matches.add(file) }
            results = matches.toList()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            searchError = e
        } finally {
            searchLoading = false
        }
    }
    val searching = searchMode && query.isNotEmpty()
    val candidates = if (searching) results else directory?.files.orEmpty()
    val visible = remember(candidates, filter, order, descending) {
        val files = if (filter == null) candidates else candidates.filter { it.kind == filter }
        val sorted = when (order) {
            "time" -> files.sortedBy { it.modified }
            "size" -> files.sortedBy { it.bytes }
            else -> files.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        }
        if (descending) sorted.asReversed() else sorted
    }
    val allSelected = remember(visible, picked) { visible.isNotEmpty() && visible.all { it.path in picked } }
    val roots = remember(picked) { driveSelectionRoots(picked.values.toList()) }
    val needsCode = source == null && (loadError as? DriveError)?.isShareCodeError(code) == true
    val listError = if (searching) searchError else loadError
    val listLoading = if (searching) searchLoading else loading
    val saveLabel = stringResource(R.string.share_save_to_drive)

    SharePage {
        ShareContentWithDock(Modifier.weight(1f), dock = {
            if (source != null) {
                val size = remember(roots) { roots.shareKnownBytes() }?.let { stringResource(R.string.share_selected_size, formatByteSize(it, locale)) }
                val location = "${stringResource(R.string.save_to)} $destination"
                val detail = listOfNotNull(size, location).joinToString(" · ")
                ShareDock(stringResource(R.string.items_selected, picked.size), detail, saveLabel, roots.isNotEmpty() && !saving) {
                    focus.clearFocus()
                    choose = true
                }
            }
        }) {
            if (!searchMode) {
                val owner = metadata.ownerName
                val shareSize = (totals?.takeIf(DriveTotals::hasKnownSize)?.bytes ?: remember(source) { source?.files?.shareKnownBytes() })
                    ?.let { formatByteSize(it, locale) } ?: if (calculatingSize) stringResource(R.string.share_size_calculating) else null
                val expiry = source?.let { shareExpiryLabel(metadata.expiry) }
                val subtitle = listOfNotNull(shareSize, expiry).joinToString(" · ").ifEmpty { null }
                val titleStyle = MaterialTheme.typography.headlineSmall
                Header(owner?.let { stringResource(R.string.share_owner_title, it) } ?: stringResource(R.string.share_received_title),
                    back = ::back, subtitle = subtitle, backSymbol = MiuixIcons.Symbol.ChevronBackward,
                    titleStyle = if (owner == null) titleStyle else titleStyle.copy(fontSize = (titleStyle.fontSize.value - 2.5f).sp),
                    subtitleMaxLines = 2,
                    leading = {
                        if (owner != null || metadata.ownerAvatar != null) {
                            ShareOwnerAvatar(owner, metadata.ownerAvatar)
                            Spacer(Modifier.width(9.dp))
                        }
                    })
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FileSearchField(search, onFocus = { searchMode = true },
                    submit = { searchMode = true; focus.clearFocus() }, Modifier.weight(1f),
                    enabled = source != null && !saving, placeholder = R.string.share_search_placeholder)
                if (searchMode) TextButton(onClick = ::clearSearch, enabled = !saving) { Text(stringResource(R.string.cancel)) }
            }
            if (source != null) {
                if (searchMode) ShareSegments(
                    listOf(stringResource(R.string.share_search_all), stringResource(R.string.share_search_folder)),
                    if (wholeShare) 0 else 1, { wholeShare = it == 0; filter = null },
                    Modifier.padding(horizontal = 20.dp, vertical = 5.dp), enabled = !saving)
                ShareFileFilters(candidates, filter, !saving) { filter = it }
                if (!searchMode) {
                    val ancestors = sharePathFolders(path, source.files)
                    val label = stringResource(R.string.share_all_files)
                    Breadcrumbs(ancestors.map { it to if (it == "/") label else it.substringAfterLast('/') },
                        { if (!saving) navigate(it) }, Modifier.fillMaxWidth().heightIn(min = 25.dp).padding(horizontal = 20.dp),
                        compact = true)
                }
                FileDisplayControls(order, descending, grid, onOrder = { sort ->
                    if (sort == order) descending = !descending else { order = sort; descending = sort != "name" }
                }, onView = { grid = !grid }, enabled = !saving, compact = true)
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    val selectLabel = stringResource(if (allSelected) R.string.deselect_all else R.string.select_all)
                    ListSelectionControl(allSelected, selecting = false, label = selectLabel,
                        enabled = visible.isNotEmpty() && !saving, height = 28.dp) {
                        picked = if (allSelected) picked - visible.map(DriveFile::path).toSet()
                            else picked + visible.associateBy(DriveFile::path)
                    }
                    Text(if (searching) stringResource(R.string.share_search_matches, visible.size) else selectLabel,
                        Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    if (picked.isNotEmpty()) TextButton(onClick = { picked = emptyMap() }, enabled = !saving,
                        modifier = Modifier.height(28.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text(stringResource(R.string.share_cancel_selection))
                    }
                }
            }
            if (needsCode) {
                val submit = {
                    if (codeDraft.length == 4) {
                        focus.clearFocus()
                        if (code == codeDraft) reload++ else code = codeDraft
                    }
                }
                SharePanel(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.share_code_required), style = MaterialTheme.typography.titleMedium)
                        Text(errorMessage(checkNotNull(loadError)), style = MaterialTheme.typography.bodySmall)
                        ShareCodeField(codeInput, submit)
                        SharePrimaryButton(stringResource(R.string.open_share), Icons.Outlined.Link, submit,
                            Modifier.fillMaxWidth(), enabled = codeDraft.length == 4, pill = false)
                    }
                }
            } else Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = if (grid) 0.dp else 20.dp)) {
                val list: @Composable () -> Unit = {
                    Box(Modifier.fillMaxSize()) {
                        FileListing(visible, listLoading, listError?.let(::errorMessage), false, grid, picked.keys,
                            thumbnailClient = thumbnailClient,
                            emptyText = stringResource(if (searching) R.string.no_matching_files else R.string.share_no_files),
                            onClick = { file -> if (!saving) {
                                if (file.directory && !searchMode) navigate(file.path) else toggle(file)
                            } },
                            onLong = ::toggle, load = { if (searching) searchRetry++ else reload++ },
                            compact = !grid, searchMatch = query.takeIf { searching }.orEmpty(), dateOnly = true,
                            searchPath = if (searching && source != null) { file ->
                                sharePathFolders(parentPath(file.path), source.files).drop(1)
                                    .joinToString("/", prefix = "/") { it.substringAfterLast('/') }
                            } else null)
                    }
                }
                if (grid) list() else SharePanel(content = list)
            }
            if (listLoading && visible.isNotEmpty() || saving) LinearProgressIndicator(Modifier.fillMaxWidth())
            saveError?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        }
    }

    if (choose && source != null) SaveLocationDialog({ choose = false },
        { folder, page -> model.api.shareTargets(model.api.active(id), folder, page, source.webAccess) },
        initialPath = destination, options = {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.share_conflict_label), style = MaterialTheme.typography.bodyMedium)
                ShareConflictPicker(conflict, { conflict = it })
            }
        }) { target ->
        model.setShareSaveFolder(id, target)
        destination = target
        choose = false
        saveError = null
        model.saveIncomingShares(id, listOf(ShareTransferRequest(link, source.shareTitle(link), source, roots)), target, conflict) { records ->
            saveError = records.firstOrNull()?.error
            if (saveError == null) {
                model.showError(savedMessage)
                close()
            }
        }
    }
}

private suspend fun <T> shareDetailOrNull(timeout: Long = 5_000, fetch: suspend () -> T): T? =
    try {
        withTimeoutOrNull(timeout) { fetch() }
    } catch (_: IOException) {
        null
    }

@Composable
internal fun shareExpiryLabel(expiry: ShareExpiry?): String = when (expiry) {
    is ShareExpiry.Date -> stringResource(R.string.share_expires_at, expiry.value.toString())
    is ShareExpiry.Time -> stringResource(R.string.share_expires_at, expiry.value.atZone(ZoneId.systemDefault()).toLocalDate().toString())
    ShareExpiry.Permanent -> stringResource(R.string.share_forever)
    null -> stringResource(R.string.share_expiry_unknown)
}

@Composable
private fun ShareOwnerAvatar(name: String?, avatar: String?) {
    val colors = MaterialTheme.colorScheme
    var loaded by remember(avatar) { mutableStateOf(false) }
    Box(Modifier.size(38.dp).clip(CircleShape).background(colors.primaryContainer), contentAlignment = Alignment.Center) {
        if (!loaded) {
            if (name.isNullOrEmpty()) Icon(Icons.Outlined.Person, null, Modifier.size(20.dp), tint = colors.onPrimaryContainer)
            else Text(String(Character.toChars(name.codePointAt(0))), color = colors.onPrimaryContainer,
                style = MaterialTheme.typography.titleMedium, maxLines = 1)
        }
        if (avatar != null) AsyncImage(avatar, stringResource(R.string.avatar), Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop, onSuccess = { loaded = true }, onError = { loaded = false })
    }
}

@Composable
internal fun ShareFileFilters(files: List<DriveFile>, selected: FileKind?, enabled: Boolean, select: (FileKind?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val counts = remember(files) { files.groupingBy(DriveFile::kind).eachCount() }
    LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(shareFilters.indices.toList()) { index ->
            val kind = shareFilters[index]
            val label = stringResource(shareFilterLabels[index])
            val count = if (kind == null) files.size else counts[kind] ?: 0
            val active = selected == kind
            Box(Modifier.heightIn(min = CloudSpacing.touch).selectable(active, enabled = enabled, role = Role.RadioButton,
                onClick = { select(kind) }), contentAlignment = Alignment.Center) {
                Surface(shape = CircleShape, color = if (active) colors.primaryContainer else colors.surface,
                    border = BorderStroke(1.dp, if (active) colors.primaryContainer else colors.outlineVariant)) {
                    Text("$label $count", Modifier.padding(horizontal = 9.dp, vertical = 8.dp), maxLines = 1,
                        color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
