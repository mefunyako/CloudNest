package com.cloudnest.app.ui

import android.content.ClipboardManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import coil3.compose.AsyncImage
import com.cloudnest.app.AppLanguage
import com.cloudnest.app.Appearance
import com.cloudnest.app.CloudModel
import com.cloudnest.app.R
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.DrivePage
import com.cloudnest.app.data.ShareLink
import com.cloudnest.app.errorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private enum class BottomBar { Navigation, Files, Transfers, Shares, Recycle }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CloudNest(
    model: CloudModel,
    darkAppearance: Boolean,
    language: AppLanguage,
    changeLanguage: (AppLanguage) -> Unit,
    launchPasswordLogin: () -> Unit,
    share: (String) -> Unit,
    requestNotifications: () -> Unit,
    protectLogin: (Boolean) -> Unit,
) {
    CloudTheme(darkAppearance) {
        val snack = remember { SnackbarHostState() }
        LaunchedEffect(model) { model.notices.collect { snack.showSnackbar(it) } }
        var login by rememberSaveable { mutableStateOf(false) }
        var loginGeneration by remember { mutableIntStateOf(model.loginGeneration) }
        var inputLink by rememberSaveable { mutableStateOf(false) }
        val account = model.session
        var offlineAccount by rememberSaveable { mutableStateOf<String?>(null) }
        val offline = account != null && offlineAccount == account.id && model.tab == 0
        val browser = remember(account?.id) { FileBrowserState() }
        val transferSelection = remember(account?.id) { TransferSelection() }
        val shareSelection = remember(account?.id) { ListSelection<String>() }
        val recycleSelection = remember(account?.id) { ListSelection<Long>() }
        val stateHolder = rememberSaveableStateHolder()
        val transferFlow = remember(account?.id, model.ready) {
            if (model.ready && account != null) model.transfers.observe(account.id) else null
        }
        val transferState = transferFlow?.collectAsStateWithLifecycle(emptyList())
        LaunchedEffect(account?.id, transferState) {
            val accountId = account?.id ?: return@LaunchedEffect
            val state = transferState ?: return@LaunchedEffect
            snapshotFlow {
                state.value.asSequence()
                    .filter { it.spec.session == accountId && it.spec.upload && it.state == WorkInfo.State.SUCCEEDED }
                    .maxOfOrNull { it.finishedAt } ?: 0L
            }.collect { model.refreshAfterUpload(accountId, it) }
        }
        LaunchedEffect(model.loginGeneration) {
            if (model.loginGeneration != loginGeneration) {
                loginGeneration = model.loginGeneration
                login = false
            }
        }
        val focus = LocalFocusManager.current
        val density = LocalDensity.current
        val keyboardVisible = WindowInsets.ime.getBottom(density) > 0
        val bottomBar = when {
            model.tab == 0 && browser.selecting -> BottomBar.Files
            model.tab == 1 && transferSelection.active -> BottomBar.Transfers
            model.tab == 2 && shareSelection.active -> BottomBar.Shares
            model.tab == 2 && recycleSelection.active -> BottomBar.Recycle
            else -> BottomBar.Navigation
        }
        val backdrop = if (Build.VERSION.SDK_INT >= 31) rememberGraphicsLayer() else null
        var backdropOrigin by remember { mutableStateOf(Offset.Zero) }
        var bottomHeight by remember { mutableIntStateOf(0) }
        val clearance = if (keyboardVisible) 0.dp else with(density) { bottomHeight.toDp() }
        val colors = MaterialTheme.colorScheme
        Scaffold(
            containerColor = if (model.tab == 2 && !darkAppearance) colors.surfaceVariant else colors.background,
            contentColor = colors.onBackground,
            contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
            snackbarHost = { SnackbarHost(snack, Modifier.padding(bottom = clearance)) },
        ) { insets ->
            Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding()) {
                if (account != null && offline) {
                    OfflineLayout(model.showNavigationLabels) {
                        key(account.id) {
                            OfflineDownloadScreen(model, account, close = { offlineAccount = null }, openLocation = { path ->
                                focus.clearFocus()
                                browser.requestedPath = path
                                offlineAccount = null
                            })
                        }
                    }
                    return@Box
                }
                Box(Modifier.matchParentSize().onGloballyPositioned { backdropOrigin = it.positionInRoot() }
                    .drawWithContent {
                        if (backdrop != null && !keyboardVisible && bottomBar == BottomBar.Navigation) {
                            backdrop.record { this@drawWithContent.drawContent() }
                            drawLayer(backdrop)
                        } else drawContent()
                    }, contentAlignment = Alignment.TopCenter) {
                    CompositionLocalProvider(LocalBottomClearance provides clearance) {
                        SlidingPages(model.tab, Modifier.widthIn(max = 960.dp).fillMaxSize(), travelFraction = 0.08f) { page ->
                            stateHolder.SaveableStateProvider("$page:${account?.id}") { when (page) {
                                0 -> if (!model.ready || account == null) {
                                    Column {
                                        Header(stringResource(R.string.app_name), actions = {
                                            HomeOverflow(openLink = { inputLink = true },
                                                openOffline = if (model.ready) ({ login = true }) else null)
                                        })
                                        if (model.ready) EmptyState(stringResource(R.string.sign_in_baidu), stringResource(R.string.browse_sign_in),
                                            Icons.Outlined.CloudQueue, Modifier.padding(bottom = clearance)) {
                                            CloudButton(stringResource(R.string.sign_in_with_baidu), { login = true })
                                        } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingSpinner() }
                                    }
                                } else key(account.id) {
                                    FileBrowser(model, browser, onShare = share, openLink = { inputLink = true },
                                        openOffline = { offlineAccount = account.id }, requestNotifications = requestNotifications)
                                }
                                1 -> {
                                    val transfers = transferState?.value.orEmpty().filter { it.spec.session == account?.id }
                                    TransferScreen(model, transfers, transferSelection) { path ->
                                        focus.clearFocus()
                                        browser.requestedPath = path
                                        model.tab = 0
                                    }
                                }
                                2 -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                                    SettingsScreen(model, shareSelection, recycleSelection, onLogin = { login = true },
                                        onShare = share, protectLogin = protectLogin,
                                        language = language, changeLanguage = changeLanguage)
                                }
                            } }
                        }
                    }
                }
                if (!keyboardVisible) AnimatedContent(bottomBar,
                    Modifier.align(Alignment.BottomCenter).onSizeChanged { bottomHeight = it.height },
                    contentAlignment = Alignment.BottomCenter,
                    transitionSpec = {
                        (fadeIn(CloudMotion.tween(CloudMotion.control)) togetherWith
                            fadeOut(CloudMotion.tween(CloudMotion.control)))
                            .using(SizeTransform(clip = false) { _, _ -> snap() })
                    }, label = "底部操作栏",
                ) { bar ->
                    when (bar) {
                        BottomBar.Files -> FileSelectionActions(browser.selectedFiles,
                            bottomBar == bar && !browser.busy && browser.action == null) { command ->
                            val files = browser.selectedFiles
                            if (files.isNotEmpty() && browser.action == null) browser.action = FileAction(command.id, files)
                        }
                        BottomBar.Transfers -> SelectionActions(listOf(FileCommand.Delete),
                            bottomBar == bar && transferSelection.ids.isNotEmpty() && !transferSelection.deleting &&
                                !transferSelection.confirmDelete) {
                            transferSelection.confirmDelete = true
                        }
                        BottomBar.Shares -> SelectionActions(listOf(FileCommand.CancelShare),
                            bottomBar == bar && !shareSelection.busy && shareSelection.action == null) {
                            shareSelection.action = it
                        }
                        BottomBar.Recycle -> SelectionActions(listOf(FileCommand.Restore, FileCommand.DeletePermanently),
                            bottomBar == bar && !recycleSelection.busy && recycleSelection.action == null) {
                            recycleSelection.action = it
                        }
                        BottomBar.Navigation -> PillNavigation(model.tab, model.showNavigationLabels,
                            model.liquidNavigation, backdrop, { backdropOrigin }, enabled = bottomBar == bar) { next ->
                            if (!browser.selecting && !transferSelection.active && model.tab != next) {
                                focus.clearFocus()
                                model.tab = next
                            }
                        }
                    }
                }
            }
        }
        if (login) {
            DisposableEffect(Unit) {
                protectLogin(true)
                onDispose { protectLogin(false) }
            }
            LoginDialog(model, launchPasswordLogin) {
                model.cancelAuth()
                login = false
            }
        }
        if (inputLink) {
            OpenShareLinkDialog({ inputLink = false }) { link ->
                inputLink = false
                model.openShare(link)
            }
        }
        model.clipboardLink?.takeIf { !offline && !login && !inputLink && model.ready && model.incoming == null }?.let { link ->
            CloudDialog(onDismissRequest = model::dismissClipboardShare,
                title = { Text(stringResource(R.string.clipboard_share_title)) },
                text = { Text(stringResource(R.string.clipboard_share_detected)) },
                confirmButton = { TextButton(onClick = { model.openShare(link) }) { Text(stringResource(R.string.view)) } },
                dismissButton = { TextButton(onClick = model::dismissClipboardShare) { Text(stringResource(R.string.cancel)) } })
        }
        model.incoming?.takeUnless { offline || login || !model.ready }?.let { link ->
            if (account == null) CloudDialog(onDismissRequest = { model.incoming = null },
                title = { Text("打开网盘分享") },
                text = { Text(stringResource(R.string.sign_in_to_save_share)) },
                confirmButton = { TextButton(onClick = { login = true }) { Text(stringResource(R.string.sign_in_baidu)) } },
                dismissButton = { TextButton(onClick = { model.incoming = null }) { Text(stringResource(R.string.cancel)) } })
            else key(account.id, link) { ShareDialog(model, link) { model.incoming = null } }
        }
    }
}

@Composable
private fun OfflineLayout(labelsVisible: Boolean, content: @Composable () -> Unit) {
    SubcomposeLayout(Modifier.fillMaxSize()) { constraints ->
        val navigation = subcompose("navigation") {
            PillNavigation(0, labelsVisible, liquid = false, backdrop = null, backdropOrigin = { Offset.Zero },
                enabled = false, navigate = {})
        }.single().measure(constraints.copy(minHeight = 0))
        val clearance = navigation.height.toDp()
        val page = subcompose("offline") {
            CompositionLocalProvider(LocalBottomClearance provides clearance) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { content() }
            }
        }.single().measure(constraints)
        // The offline page shares the home button's navigation clearance.
        layout(page.width, page.height) { page.placeRelative(0, 0) }
    }
}

@Composable
internal fun Header(title: String, back: (() -> Unit)? = null, subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {}, backSymbol: VariableSymbol? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 62.dp)
            .padding(start = if (back == null) CloudSpacing.gutter else 6.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        back?.let {
            val label = stringResource(R.string.back)
            if (backSymbol == null) HeaderActionIcon(Icons.AutoMirrored.Filled.ArrowBack, label, it)
            else HeaderSymbolActionIcon(backSymbol, label, it)
        }
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(title, Modifier.semantics { heading() }, color = MaterialTheme.colorScheme.neutralContentColor,
                style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        actions()
    }
}

@Composable
internal fun EmptyState(title: String, description: String?, icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier, action: @Composable () -> Unit = {},
) {
    Box(modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(76.dp).clip(MaterialTheme.shapes.large).background(accountBrush()),
                contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Text(title, style = MaterialTheme.typography.titleMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            if (description != null) Text(description, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            action()
        }
    }
}

@Composable
internal fun TextDialog(
    title: String, label: String, initial: String, confirm: String, close: () -> Unit, multiline: Boolean = false,
    submit: (String) -> String?,
) {
    var value by rememberSaveable(initial) { mutableStateOf(initial) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    CloudDialog(
        onDismissRequest = close, title = { Text(title) },
        text = {
            OutlinedTextField(value, { value = it; error = null }, Modifier.fillMaxWidth(),
                label = { Text(label) }, shape = MaterialTheme.shapes.small, singleLine = !multiline, maxLines = if (multiline) 4 else 1,
                isError = error != null, supportingText = error?.let { { Text(it) } })
        },
        confirmButton = { CloudButton(confirm, { error = submit(value) }, enabled = value.isNotBlank()) },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
    )
}

private enum class LoginMode(val label: Int) { Password(R.string.login_password), Cookie(R.string.cookie) }

@Composable
private fun LoginDialog(model: CloudModel, launchPasswordLogin: () -> Unit, close: () -> Unit) {
    var mode by rememberSaveable { mutableStateOf(LoginMode.Password) }
    var cookie by remember { mutableStateOf("") }
    val canSubmit = mode == LoginMode.Password || cookie.isNotBlank()
    CloudDialog(
        onDismissRequest = close, icon = { Icon(Icons.Outlined.CloudQueue, null) },
        title = { Text(stringResource(R.string.sign_in_baidu)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PillTabs(LoginMode.entries.map { stringResource(it.label) }, mode.ordinal, onSelect = { index ->
                    val option = LoginMode.entries[index]
                    if (mode != option) { model.cancelAuth(); mode = option }
                }, enabled = !model.authenticating)
                when (mode) {
                    LoginMode.Password -> Text(stringResource(R.string.login_password_help))
                    LoginMode.Cookie -> {
                        Text(stringResource(R.string.login_cookie_help))
                        OutlinedTextField(cookie, { cookie = it }, Modifier.fillMaxWidth(), label = { Text("Cookie") },
                            shape = MaterialTheme.shapes.small, singleLine = true, visualTransformation = PasswordVisualTransformation(), enabled = !model.authenticating)
                    }
                }
                if (model.authenticating) LinearProgressIndicator(Modifier.fillMaxWidth())
                model.authError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(shape = CircleShape, enabled = model.ready && !model.authenticating && canSubmit,
                onClick = {
                    when (mode) {
                        LoginMode.Password -> { model.cancelAuth(); launchPasswordLogin() }
                        LoginMode.Cookie -> model.signInCookie(cookie)
                    }
                }) { Text(stringResource(R.string.login)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun SettingsScreen(model: CloudModel, shareSelection: ListSelection<String>, recycleSelection: ListSelection<Long>,
    onLogin: () -> Unit, onShare: (String) -> Unit, protectLogin: (Boolean) -> Unit,
    language: AppLanguage, changeLanguage: (AppLanguage) -> Unit,
) {
    var confirmLogout by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf(SettingsPage.Main) }
    var shares by rememberSaveable { mutableStateOf(false) }
    var recycle by rememberSaveable { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }
    var removeAccountId by remember { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()
    val activePage = LocalPageActive.current
    val session = model.session
    if (shares && session != null) {
        MySharesScreen(model, shareSelection, onShare) { shareSelection.clear(); shares = false }
        return
    }
    if (recycle && session != null) {
        RecycleScreen(model, session, recycleSelection) { recycleSelection.clear(); recycle = false }
        return
    }
    BackHandler(activePage && page != SettingsPage.Main) { page = page.parent }
    AnimatedContent(page, Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter,
        transitionSpec = {
            fadeIn(CloudMotion.tween(CloudMotion.section)) togetherWith fadeOut(CloudMotion.tween(CloudMotion.control))
        }, label = "设置页面",
    ) { shown ->
        val enabled = activePage && page == shown
        val back = { page = shown.parent }
        Box(Modifier.fillMaxSize().pageInteractions(enabled), contentAlignment = Alignment.TopCenter) {
            if (shown == SettingsPage.Appearance) {
                AppearanceSettings(model, enabled, back)
            } else if (shown != SettingsPage.Main) {
                PlaybackSettings(shown, model.playback, enabled, back) { page = it }
            } else Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
                Header(stringResource(R.string.nav_settings), actions = {
                    if (session != null) HeaderActionIcon(Icons.Outlined.Refresh, stringResource(R.string.refresh_account), model::loadAccount)
                })
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll)
                    .padding(horizontal = CloudSpacing.gutter, vertical = 8.dp)
                    .padding(bottom = LocalBottomClearance.current), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    val colors = MaterialTheme.colorScheme
                    val accountShape = MaterialTheme.shapes.large
                    val accountBorder = if (colors.surface.luminance() < 0.35f) colors.outlineVariant
                        else lerp(colors.outlineVariant, colors.outline, 0.32f)
                    Column(Modifier.fillMaxWidth().clip(accountShape).background(accountBrush())
                        .border(1.dp, accountBorder, accountShape).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.size(46.dp).clip(CircleShape).background(colors.surface), contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Person, null, Modifier.size(20.dp), tint = colors.primary)
                                model.profile?.avatar?.let {
                                    AsyncImage(it, stringResource(R.string.avatar), Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(model.profile?.name ?: if (session == null) stringResource(R.string.signed_out) else stringResource(R.string.baidu_account),
                                    style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    color = colors.onPrimaryContainer)
                                model.profile?.let { profile ->
                                    Text(profile.membershipLabel ?: when (profile.vip) {
                                        0 -> stringResource(R.string.vip_regular)
                                        else -> stringResource(R.string.vip_unavailable)
                                    }, style = MaterialTheme.typography.bodySmall, color = colors.onPrimaryContainer)
                                }
                            }
                            if (session != null) {
                                Row(Modifier.clip(MaterialTheme.shapes.small)
                                    .clickable(role = Role.Button) { switching = true }
                                    .heightIn(min = CloudSpacing.touch).padding(horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.switch_account), style = MaterialTheme.typography.bodySmall, color = colors.onPrimaryContainer)
                                    Icon(Icons.Outlined.KeyboardArrowDown, null, Modifier.size(18.dp), tint = colors.onPrimaryContainer)
                                }
                            }
                        }
                        model.quota?.takeIf { it.total > 0 }?.let { quota ->
                            val locale = LocalConfiguration.current.locales[0]
                            Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                                .background(colors.surface.copy(alpha = 0.76f)).padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(stringResource(R.string.drive_storage), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                                Text(stringResource(R.string.drive_storage_used, formatByteSize(quota.used, locale),
                                    formatByteSize(quota.total, locale)),
                                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                CloudProgress((quota.used.toDouble() / quota.total).toFloat())
                            }
                        }
                        if (session != null && model.quotaUnavailable) {
                            Text(if (model.quota == null) stringResource(R.string.drive_storage_unavailable) else stringResource(R.string.drive_storage_refresh_failed),
                                style = MaterialTheme.typography.bodySmall, color = colors.onPrimaryContainer)
                        }
                        if (session == null) {
                            CloudButton(stringResource(R.string.sign_in_baidu), onLogin, Modifier.align(Alignment.End))
                        }
                    }
                    SettingsGroup(stringResource(R.string.cloud_management)) {
                        // 查看和管理分享记录。
                        SettingsLink(stringResource(R.string.my_shares), Icons.Outlined.Share, SettingsIconColor.Blue, enabled = enabled) {
                            if (session == null) onLogin() else shares = true
                        }
                        SettingsDivider()
                        // 恢复或清理已删除文件。
                        SettingsLink(stringResource(R.string.recycle_bin), Icons.Outlined.DeleteOutline, SettingsIconColor.Orange, enabled = enabled) {
                            if (session == null) onLogin() else recycle = true
                        }
                    }
                    SettingsGroup(stringResource(R.string.preferences)) {
                        SettingsLink(stringResource(R.string.appearance), Icons.Outlined.Palette, SettingsIconColor.Purple,
                            value = if (model.appearance == Appearance.Automatic) null else stringResource(model.appearance.label),
                            enabled = enabled) {
                            page = SettingsPage.Appearance
                        }
                        SettingsDivider()
                        SettingsChoice(stringResource(R.string.language), Icons.Outlined.Language, SettingsIconColor.Blue,
                            AppLanguage.entries.map { stringResource(it.label) }, language.ordinal, enabled) {
                            changeLanguage(AppLanguage.entries[it])
                        }
                        SettingsDivider()
                        // 此选项用于新建、继续或重试的手动上传和下载任务。
                        val transferNetworks = listOf(stringResource(R.string.network_cellular_full), stringResource(R.string.network_wifi_full))
                        SettingsChoice(stringResource(R.string.transfer_network), Icons.Outlined.Wifi, SettingsIconColor.Green, transferNetworks,
                            if (model.wifi) 1 else 0, enabled, if (model.wifi) stringResource(R.string.network_wifi) else stringResource(R.string.network_cellular)) {
                            model.setWifiOnly(it == 1)
                        }
                    }
                    SettingsGroup(stringResource(R.string.player)) {
                        SettingsLink(stringResource(R.string.playback_settings), Icons.Outlined.PlayCircleOutline, SettingsIconColor.Pink, enabled = enabled) {
                            page = SettingsPage.Playback
                        }
                        SettingsDivider()
                        SettingsLink(stringResource(R.string.playback_gestures), Icons.Outlined.TouchApp, SettingsIconColor.Purple, enabled = enabled) {
                            page = SettingsPage.Gestures
                        }
                        SettingsDivider()
                        SettingsLink(stringResource(R.string.playback_interface), Icons.Outlined.Tune, SettingsIconColor.Blue, enabled = enabled) {
                            page = SettingsPage.PlaybackInterface
                        }
                    }
                    if (session != null) {
                        TextButton(onClick = { confirmLogout = true }, modifier = Modifier.align(Alignment.CenterHorizontally),
                            colors = ButtonDefaults.textButtonColors(contentColor = colors.error)) {
                            Text(stringResource(R.string.sign_out))
                        }
                    }
                }
            }
        }
    }
    if (!activePage || page != SettingsPage.Main) return
    if (switching && session != null) {
        val close = { switching = false }
        CloudSheet(close, header = { SheetHeading(stringResource(R.string.switch_account)) }) { dismiss ->
            Column(Modifier.selectableGroup()) {
                model.accounts.forEachIndexed { index, entry ->
                    if (index > 0) SettingsDivider()
                    val active = entry.session.id == session.id
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ListItem(headlineContent = { Text(entry.profile?.name ?: stringResource(R.string.baidu_account),
                            maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = {
                                Text(stringResource(entry.loginMethod.label), style = MaterialTheme.typography.bodySmall)
                            },
                            leadingContent = { Icon(Icons.Outlined.Person, null, Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary) },
                            trailingContent = { if (active) Icon(Icons.Outlined.Check, stringResource(R.string.current_account), tint = MaterialTheme.colorScheme.primary) },
                            modifier = Modifier.weight(1f).selectable(active, role = Role.RadioButton, onClick = {
                                dismiss { if (!active) model.selectAccount(entry.session.id) }
                            }))
                        TextButton(onClick = { dismiss { removeAccountId = entry.session.id } },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                            Text(stringResource(R.string.remove))
                        }
                    }
                }
            }
            Button(onClick = { dismiss(onLogin) }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                shape = CircleShape) { Text(stringResource(R.string.add_account)) }
        }
    }
    val removing = model.accounts.firstOrNull { it.session.id == removeAccountId }
    if (removing != null) CloudDialog(onDismissRequest = { removeAccountId = null },
        title = { Text(stringResource(R.string.remove_account_title)) },
        text = { Text(stringResource(R.string.remove_account_message, removing.profile?.name ?: stringResource(R.string.baidu_account))) },
        confirmButton = {
            CloudButton(stringResource(R.string.remove), {
                removeAccountId = null
                model.removeAccount(removing.session.id)
            }, danger = true)
        }, dismissButton = { TextButton(onClick = { removeAccountId = null }) { Text(stringResource(R.string.cancel)) } })
    if (confirmLogout) CloudDialog(onDismissRequest = { confirmLogout = false }, title = { Text(stringResource(R.string.sign_out_title)) },
        text = { Text(stringResource(R.string.sign_out_message)) },
        confirmButton = { CloudButton(stringResource(R.string.sign_out), { confirmLogout = false; model.signOut() }, danger = true) },
        dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text(stringResource(R.string.cancel)) } })
}

@Composable
internal fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val background = if (colors.usesDarkSurfaces) colors.surfaceContainerHigh else colors.surface
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(title, Modifier.padding(horizontal = 4.dp).semantics { heading() },
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        CloudCard(color = background, showBorder = false) { Column(content = content) }
    }
}

@Composable
internal fun SettingsDivider(start: Dp = 50.dp) {
    HorizontalDivider(Modifier.padding(start = start, end = 12.dp),
        color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
internal fun ChoiceDialog(title: String, choices: List<String>, selected: Int, close: () -> Unit,
    description: String? = null, vertical: Boolean = false, select: (Int) -> Unit) {
    CloudDialog(onDismissRequest = close, title = { Text(title) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            description?.let { Text(it) }
            PillTabs(choices, selected, onSelect = {
                select(it)
                close()
            }, vertical = vertical)
        }
    }, confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.close)) } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OpenShareLinkDialog(close: () -> Unit, open: (ShareLink) -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val input = rememberTextFieldState()
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme
    val hint = stringResource(R.string.share_input)
    LaunchedEffect(input) {
        snapshotFlow { input.text.toString() }.drop(1).collect { error = null }
    }
    CompactDialog(stringResource(R.string.open_share_link), close, actions = {
        TextButton(onClick = close) { Text(stringResource(R.string.cancel)) }
        Button(onClick = {
            val link = ShareLink.parse(input.text.toString())
            if (link != null) open(link) else error = resources.getString(R.string.share_link_invalid)
        }, enabled = input.text.isNotBlank(), shape = MaterialTheme.shapes.small,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            Text(stringResource(R.string.open_link))
        }
    }) {
        OutlinedTextField(input, Modifier.fillMaxWidth().heightIn(min = CloudSpacing.touch)
            .semantics { contentDescription = hint },
            placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 3),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 16.dp),
            shape = MaterialTheme.shapes.small, isError = error != null,
            supportingText = error?.let { { Text(it) } },
            trailingIcon = {
                IconButton(onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    val clip = clipboard?.primaryClip
                    val item = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                    val pasted = item?.text?.toString() ?: item?.uri?.toString()
                    if (pasted.isNullOrBlank()) error = resources.getString(R.string.clipboard_no_link)
                    else {
                        input.setTextAndPlaceCursorAtEnd(pasted)
                        error = null
                    }
                }) {
                    Icon(Icons.Outlined.ContentPaste, stringResource(R.string.paste_link), tint = colors.primary)
                }
            })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CompactDialog(title: String, close: () -> Unit,
    headerAction: (@Composable () -> Unit)? = null, actions: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    BasicAlertDialog(onDismissRequest = close) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth().padding(start = 18.dp, top = 12.dp, end = 18.dp, bottom = 8.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    headerAction?.invoke()
                }
                Box(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 2.dp)) {
                    content()
                }
                if (actions != null) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)) {
                    actions()
                }
            }
        }
    }
}

internal class Pages {
    var files by mutableStateOf(emptyList<DriveFile>())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var more by mutableStateOf(true)
        private set
    private var page = 1

    suspend fun load(reset: Boolean = false, fetch: suspend (Int) -> DrivePage) {
        if (loading || (!reset && !more)) return
        loading = true
        error = null
        try {
            val result = fetch(if (reset) 1 else page)
            files = if (reset) result.files else (files + result.files).distinctBy(DriveFile::path)
            page = if (reset) 2 else page + 1
            more = result.more
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = errorMessage(e)
        } finally {
            loading = false
        }
    }
}
