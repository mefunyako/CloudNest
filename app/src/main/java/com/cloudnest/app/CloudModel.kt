package com.cloudnest.app

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cloudnest.app.data.AccountLoginMethod
import com.cloudnest.app.data.CreatedShare
import com.cloudnest.app.data.DriveError
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.DriveProfile
import com.cloudnest.app.data.DriveQuota
import com.cloudnest.app.data.DriveSession
import com.cloudnest.app.data.IncomingShareHistory
import com.cloudnest.app.data.OpenedShare
import com.cloudnest.app.data.OpenedShareStatus
import com.cloudnest.app.data.ShareConflict
import com.cloudnest.app.data.ShareExpiry
import com.cloudnest.app.data.ShareTransferRecord
import com.cloudnest.app.data.ShareTransferRequest
import com.cloudnest.app.data.TransferHistoryItem
import com.cloudnest.app.data.historyDeadline
import com.cloudnest.app.data.isExpiredShare
import com.cloudnest.app.data.saveIncomingShare
import com.cloudnest.app.data.OfflineSubmissionResult
import com.cloudnest.app.data.SavedAccount
import com.cloudnest.app.data.ShareLink
import com.cloudnest.app.data.ShareHistory
import com.cloudnest.app.data.ShareRecord
import com.cloudnest.app.data.ShareSource
import com.cloudnest.app.data.ShareStatus
import com.cloudnest.app.data.submitOfflineSources
import com.cloudnest.app.player.PlaybackService
import com.cloudnest.app.transfer.UploadSource
import com.cloudnest.app.transfer.downloadSpecs
import com.cloudnest.app.transfer.localUpload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.IOException
import java.util.UUID

internal enum class Appearance(val label: Int) {
    Automatic(R.string.follow_system), Light(R.string.theme_light), Dark(R.string.theme_dark),
}

internal class CloudModel(private val app: Application) : AndroidViewModel(app) {
    private val services = CloudServices.get(app)
    val api = services.api
    val transfers get() = services.transfers
    val playback = services.playback
    private val preferences = app.getSharedPreferences("cloudnest_settings", Context.MODE_PRIVATE)
    private val messages = Channel<String>(Channel.BUFFERED)
    val notices = messages.receiveAsFlow()
    var ready by mutableStateOf(false)
        private set
    var session by mutableStateOf<DriveSession?>(null)
        private set
    var accounts by mutableStateOf(emptyList<SavedAccount>())
        private set
    var loginGeneration by mutableIntStateOf(0)
        private set
    var profile by mutableStateOf<DriveProfile?>(null)
        private set
    var quota by mutableStateOf<DriveQuota?>(null)
        private set
    var quotaUnavailable by mutableStateOf(false)
        private set
    var tab by mutableIntStateOf(0)
    var incoming by mutableStateOf<ShareLink?>(null)
    var clipboardLink by mutableStateOf<ShareLink?>(null)
        private set
    private var lastClipboardLink: String? = null
    var wifi by mutableStateOf(preferences.getBoolean("wifi", false))
        private set
    var appearance by mutableStateOf(Appearance.entries.firstOrNull { it.name == preferences.getString("appearance", null) }
        ?: Appearance.Automatic)
        private set
    var liquidNavigation by mutableStateOf(preferences.getBoolean("liquid_navigation", false))
        private set
    var showNavigationLabels by mutableStateOf(preferences.getBoolean("show_navigation_labels", true))
        private set
    var grid by mutableStateOf(preferences.getBoolean("grid", false))
        private set
    var searchHistory by mutableStateOf(loadHistory())
        private set
    var refreshing by mutableIntStateOf(0)
        private set
    var authenticating by mutableStateOf(false)
        private set
    var authError by mutableStateOf<String?>(null)
        private set
    private var authJob: Job? = null
    private var accountJob: Job? = null
    private var uploadRefreshThrough = 0L
    private val accountChanges = Mutex()
    private val offlineSubmissions = mutableStateMapOf<String, OfflineSubmissionResult?>()

    init {
        viewModelScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) {
                    // Restore persisted transfer state before the UI starts observing it.
                    transfers
                    services.store.accounts()
                }
                activate(saved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showError(errorMessage(e))
            } finally {
                ready = true
            }
        }
    }

    fun cancelAuth() {
        authJob?.cancel()
        authenticating = false
        authError = null
    }

    fun signInCookie(cookie: String) = signInWithSessionCookie(cookie, AccountLoginMethod.Cookie)

    fun acceptPasswordSession(cookie: String) = signInWithSessionCookie(cookie, AccountLoginMethod.Password)

    private fun signInWithSessionCookie(cookie: String, method: AccountLoginMethod) {
        cancelAuth()
        authJob = viewModelScope.launch {
            authenticating = true
            try {
                saveSession(api.signInCookie(cookie), method)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                authError = errorMessage(e)
            } finally {
                if (isActive) authenticating = false
            }
        }
    }

    private suspend fun saveSession(value: DriveSession, method: AccountLoginMethod) {
        val verified = api.profile(value)
        accountChanges.withLock {
            withContext(NonCancellable) {
                activate(api.saveAccount(value, verified, method), verified)
                loginGeneration++
            }
        }
    }

    private fun activate(saved: List<SavedAccount>, verified: DriveProfile? = null) {
        val next = saved.firstOrNull()
        if (session?.id != next?.session?.id) {
            if (session != null) app.stopService(Intent(app, PlaybackService::class.java))
            quota = null
            quotaUnavailable = false
            uploadRefreshThrough = System.currentTimeMillis()
        }
        accounts = saved
        session = next?.session
        profile = next?.profile
        refreshAccount(verified)
        next?.session?.id?.let { id -> action { withContext(Dispatchers.IO) { transfers.repairQueue(id) } } }
    }

    fun refreshAfterUpload(accountId: String, finishedAt: Long) {
        if (session?.id != accountId || finishedAt <= uploadRefreshThrough) return
        uploadRefreshThrough = finishedAt
        refresh()
        loadAccount()
    }

    fun selectAccount(id: String) = action {
        accountChanges.withLock {
            if (session?.id != id) withContext(NonCancellable) {
                activate(withContext(Dispatchers.IO) { services.store.selectAccount(id) })
            }
        }
    }

    fun loadAccount() = refreshAccount(verified = null)

    private fun refreshAccount(verified: DriveProfile?) {
        accountJob?.cancel()
        val current = session ?: return
        val id = current.id
        accountJob = viewModelScope.launch {
            try {
                val loaded = verified ?: api.profile(current)
                suspend fun display(value: DriveProfile) {
                    val saved = withContext(Dispatchers.IO) { services.store.updateProfile(id, value) }
                    if (session?.id == id) {
                        profile = saved.firstOrNull { it.session.id == id }?.profile
                        accounts = saved
                    }
                }
                if (verified == null) display(loaded)
                val levelRefresh = launch { api.membershipLevel(current, loaded)?.let { display(loaded.copy(vipLevel = it)) } }
                val space = try {
                    api.quota(current)
                } catch (_: IOException) {
                    null
                }
                if (session?.id == id) {
                    if (space != null) quota = space
                    quotaUnavailable = space == null
                }
                levelRefresh.join()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showError(errorMessage(e))
            }
        }
    }

    fun signOut() {
        session?.id?.let(::removeAccount)
    }

    fun removeAccount(id: String) {
        action {
            accountChanges.withLock {
                if (accounts.any { it.session.id == id }) withContext(NonCancellable) {
                    transfers.cancelAccount(id)
                    val remaining = api.signOut(id)
                    preferences.edit {
                        remove(offlineSaveFolderKey(id))
                        remove(shareSaveFolderKey(id))
                    }
                    activate(remaining)
                    if (session == null) tab = 0
                }
            }
        }
    }

    suspend fun current() = api.active(session?.id ?: throw IOException("请先登录百度网盘"))

    fun openShare(link: ShareLink) {
        lastClipboardLink = link.outputUrl
        clipboardLink = null
        incoming = link
    }

    internal fun rememberCopiedShare(link: ShareLink) {
        lastClipboardLink = link.outputUrl
    }

    fun offerClipboardShare(link: ShareLink) {
        val key = link.outputUrl
        if (key == lastClipboardLink || incoming?.outputUrl == key) return
        lastClipboardLink = key
        clipboardLink = link
    }

    var incomingShareRevision by mutableIntStateOf(0)
        private set
    var savingIncomingShares by mutableStateOf(false)
        private set

    suspend fun incomingShareHistory(id: String): IncomingShareHistory =
        withContext(Dispatchers.IO) { services.store.incomingShareHistory(id) }

    fun rememberOpenedShare(id: String, link: ShareLink, name: String, status: OpenedShareStatus, expiry: ShareExpiry? = null): Job {
        val share = OpenedShare(link, name, System.currentTimeMillis(), status, expiry.historyDeadline())
        return launchAction {
            withContext(Dispatchers.IO) { services.store.addOpenedShare(id, share) }
            incomingShareRevision++
        }
    }

    fun clearOpenedShares(id: String) = action {
        withContext(Dispatchers.IO) { services.store.clearOpenedShares(id) }
        incomingShareRevision++
    }

    fun rememberShareExpiry(id: String, link: ShareLink, expiry: ShareExpiry) = action {
        val changed = withContext(Dispatchers.IO) { services.store.updateOpenedShareExpiry(id, link, expiry.historyDeadline()) }
        if (changed) incomingShareRevision++
    }

    suspend fun deleteTransferHistory(id: String, items: List<TransferHistoryItem>) {
        withContext(Dispatchers.IO) { services.store.deleteTransferHistory(id, items) }
        incomingShareRevision++
    }

    fun saveIncomingShares(id: String, requests: List<ShareTransferRequest>, target: String,
        conflict: ShareConflict, complete: (List<ShareTransferRecord>) -> Unit,
    ) {
        if (savingIncomingShares || requests.isEmpty()) return
        savingIncomingShares = true
        action {
            try {
                val account = api.active(id)
                val records = requests.map { request ->
                    val record = transferShare(account, request, target, conflict)
                    try {
                        withContext(Dispatchers.IO) { services.store.addShareTransfer(id, record) }
                        incomingShareRevision++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        showError("无法写入转存记录")
                    }
                    record
                }
                if (session?.id == id) {
                    refresh()
                    loadAccount()
                }
                complete(records)
            } finally {
                savingIncomingShares = false
            }
        }
    }

    private suspend fun transferShare(account: DriveSession, request: ShareTransferRequest, target: String,
        conflict: ShareConflict,
    ): ShareTransferRecord {
        var saved = 0
        var skipped = 0
        val failure = try {
            api.saveIncomingShare(account, request, target, conflict) { savedCount, skippedCount ->
                saved = savedCount
                skipped = skippedCount
            }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e
        }
        return ShareTransferRecord(request.link, request.name, target, System.currentTimeMillis(), saved, skipped,
            error = failure?.let(::errorMessage), expired = failure is DriveError && failure.isExpiredShare())
    }

    fun dismissClipboardShare() { clipboardLink = null }

    fun action(block: suspend () -> Unit) {
        launchAction(block)
    }

    private fun launchAction(block: suspend () -> Unit): Job = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            showError(errorMessage(e))
        }
    }

    fun showError(message: String) { messages.trySend(message) }

    fun refresh() { refreshing++ }

    private fun offlineSaveFolderKey(accountId: String) = "offline_save_folder:$accountId"

    fun offlineSaveFolder(accountId: String): String = preferences.getString(offlineSaveFolderKey(accountId), null) ?: "/"

    fun setOfflineSaveFolder(accountId: String, folder: String) {
        preferences.edit { putString(offlineSaveFolderKey(accountId), folder) }
    }

    private fun shareSaveFolderKey(accountId: String) = "share_save_folder:$accountId"

    fun shareSaveFolder(accountId: String): String = preferences.getString(shareSaveFolderKey(accountId), null) ?: "/"

    fun setShareSaveFolder(accountId: String, folder: String) {
        preferences.edit { putString(shareSaveFolderKey(accountId), folder) }
    }

    fun submitOffline(accountId: String, sources: List<String>, folder: String) {
        if (sources.isEmpty() || accountId in offlineSubmissions) return
        offlineSubmissions[accountId] = null
        viewModelScope.launch {
            offlineSubmissions[accountId] = try {
                val current = api.active(accountId)
                submitOfflineSources(sources) { api.addOfflineTask(current, it, folder) }
            } catch (e: CancellationException) {
                offlineSubmissions.remove(accountId)
                throw e
            } catch (e: Exception) {
                OfflineSubmissionResult(emptyList(), sources, e)
            }
        }
    }

    fun hasOfflineSubmission(accountId: String): Boolean = accountId in offlineSubmissions

    fun offlineResult(accountId: String): OfflineSubmissionResult? = offlineSubmissions[accountId]

    fun clearOfflineResult(accountId: String) {
        offlineSubmissions.remove(accountId)
    }

    fun download(files: List<DriveFile>) {
        val id = session?.id ?: return
        val wifiOnly = wifi
        action {
            var added = 0
            var failed = 0
            var firstError: String? = null
            for (spec in downloadSpecs(id, files, wifiOnly)) {
                try {
                    accountChanges.withLock {
                        if (accounts.none { it.session.id == id }) return@action
                        transfers.enqueue(spec)
                        added++
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                    if (firstError == null) firstError = errorMessage(e)
                }
            }
            if (failed > 0) {
                showError(app.getString(R.string.download_enqueue_result, added, failed, firstError.orEmpty()))
            } else if (added > 0) showError(app.getString(R.string.download_enqueued))
        }
    }

    fun upload(folder: String, sources: List<UploadSource>) {
        val id = session?.id ?: return
        val wifiOnly = wifi
        action {
            var added = 0
            for (source in sources) {
                try {
                    val spec = withContext(Dispatchers.IO) { localUpload(app, id, folder, source, wifiOnly) }
                    accountChanges.withLock {
                        if (accounts.any { it.session.id == id }) {
                            transfers.enqueue(spec)
                            added++
                        }
                    }
                } catch (e: SecurityException) {
                    showError(if (source.videoLibrary) "无法读取所选视频，请检查视频访问权限" else "系统文件选择器未授予持久读取权限")
                }
            }
            if (added > 0) showError("已加入上传队列")
        }
    }

    fun setWifiOnly(value: Boolean) {
        wifi = value
        preferences.edit { putBoolean("wifi", value) }
    }

    fun changeAppearance(value: Appearance) {
        appearance = value
        preferences.edit { putString("appearance", value.name) }
    }

    fun changeLiquidNavigation(value: Boolean) {
        liquidNavigation = value
        preferences.edit { putBoolean("liquid_navigation", value) }
    }

    fun changeNavigationLabels(value: Boolean) {
        showNavigationLabels = value
        preferences.edit { putBoolean("show_navigation_labels", value) }
    }

    private fun shareAccounts(id: String): List<String> = listOfNotNull(
        accounts.firstOrNull { it.session.id == id }?.profile?.id?.takeIf { it > 0 }?.toString(), id).distinct()

    suspend fun myLocalShares(id: String): ShareHistory {
        val accounts = shareAccounts(id)
        return withContext(Dispatchers.IO) { services.store.shares(accounts) }
    }

    suspend fun cancelShares(id: String, records: List<ShareRecord>) {
        val accounts = shareAccounts(id)
        val current = api.active(id)
        for (chunk in records.distinctBy(ShareRecord::shareId).chunked(100)) {
            val ids = chunk.map { it.shareId.toLongOrNull()?.takeIf { number -> number > 0 } ?: throw IOException("分享记录缺少编号") }
            withContext(NonCancellable) {
                api.cancelShares(current, ids)
                withContext(Dispatchers.IO) { services.store.cancelShares(accounts, chunk) }
            }
        }
    }

    suspend fun createShare(files: List<DriveFile>, period: Int, code: String): String {
        val id = session?.id ?: throw IOException("请先登录百度网盘")
        val name = if (files.size == 1) files.first().name else "${files.first().name}等 ${files.size} 项"
        val current = api.active(id)
        val sources = files.map { ShareSource(it.id, it.path) }
        return recordShare(id, sources, name, period) { api.createShare(current, sources, period, code) }
    }

    suspend fun reshare(id: String, record: ShareRecord, period: Int): String {
        require(record.status(System.currentTimeMillis()) == ShareStatus.Expired) { "这条分享尚未过期" }
        val current = api.active(id)
        val sources = api.reshareSources(current, record)
        return recordShare(id, sources, record.name, period) { api.createShare(current, sources, period) }
    }

    private suspend fun recordShare(id: String, files: List<ShareSource>, name: String, period: Int,
        create: suspend () -> CreatedShare,
    ): String {
        val account = shareAccounts(id).first()
        val now = System.currentTimeMillis()
        val record = ShareRecord(UUID.randomUUID().toString(), name, now,
            expiresAt = if (period > 0) now + period * 86_400_000L else 0, sources = files)
        suspend fun save(entry: ShareRecord) {
            val result = withContext(NonCancellable + Dispatchers.IO) { runCatching { services.store.addShare(account, entry) } }
            if (result.isFailure) showError("无法保存本次分享记录")
        }
        val share = try {
            create()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            save(record.copy(error = errorMessage(e)))
            throw e
        }
        save(record.copy(text = share.text, shareId = share.id))
        return share.text
    }

    fun setGridView(value: Boolean) {
        grid = value
        preferences.edit { putBoolean("grid", value) }
    }

    fun recordQuery(query: String) {
        searchHistory = (listOf(query) + searchHistory.filterNot { it == query }).take(50)
        saveHistory()
    }

    fun removeQueries(queries: Set<String>) {
        searchHistory = searchHistory.filterNot { it in queries }
        saveHistory()
    }

    private fun saveHistory() {
        preferences.edit { putString("search", JSONArray(searchHistory).toString()) }
    }

    private fun loadHistory(): List<String> = runCatching {
        val array = JSONArray(preferences.getString("search", "[]"))
        (0 until array.length()).map(array::getString)
    }.getOrDefault(emptyList())
}

internal fun errorMessage(error: Exception): String = when (error) {
    is IOException, is IllegalArgumentException -> error.message?.takeIf { it.isNotBlank() } ?: "操作失败，请重试"
    else -> "操作失败，请重试"
}
