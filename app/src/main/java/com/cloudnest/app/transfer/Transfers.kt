package com.cloudnest.app.transfer

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import androidx.concurrent.futures.await
import com.cloudnest.app.data.childPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val SPEC = "spec:"
private const val ACCOUNT = "account:"
private const val WIFI_JOB = "transfer:wifi"
private const val AUTOMATIC_RETRIES = 3

internal data class TransferSpec(
    val id: String = UUID.randomUUID().toString(),
    val session: String,
    val name: String,
    val path: String,
    val fileId: Long = 0,
    val size: Long = -1,
    val source: String = "",
    val wifi: Boolean = false,
    val folder: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val downloadSubfolder: String = "",
    val thumbnail: String? = null,
) {
    val upload get() = source.isNotEmpty()
    val folderDirectory get() = "$DOWNLOAD_DIRECTORY/${safeDownloadSubfolder(downloadSubfolder.ifBlank { name })
        .also { require(it.isNotBlank()) { "文件夹名称无效" } }}"
    val downloadDirectory get() = safeDownloadSubfolder(downloadSubfolder).let {
        if (it.isEmpty()) DOWNLOAD_DIRECTORY else "$DOWNLOAD_DIRECTORY/$it"
    }

    fun json(): String = JSONObject().put("id", id).put("session", session).put("name", name)
        .put("path", path).put("fileId", fileId).put("size", size).put("source", source).put("wifi", wifi)
        .put("folder", folder).put("createdAt", createdAt).put("downloadSubfolder", downloadSubfolder)
        .put("thumbnail", thumbnail).toString()

    companion object {
        fun from(value: String) = JSONObject(value).let {
            TransferSpec(it.getString("id"), it.getString("session"), it.getString("name"), it.getString("path"),
                it.optLong("fileId"), it.optLong("size", -1), it.optString("source"), it.optBoolean("wifi"),
                it.optBoolean("folder"), it.optLong("createdAt"), it.optString("downloadSubfolder"),
                it.optString("thumbnail").takeIf(String::isNotBlank))
        }
    }
}

internal data class TransferItem(val spec: TransferSpec, val work: WorkInfo?, val paused: Boolean = false,
    val running: Boolean = false, val savedBytes: Long = 0, val waitingForWifi: Boolean = false) {
    val state get() = work?.state
    val done get() = work?.progress?.getLong("done", savedBytes) ?: savedBytes
    val total get() = work?.let { it.progress.getLong("total", it.outputData.getLong("total", spec.size)) } ?: spec.size
    val bytesPerSecond get() = work?.progress?.getLong("bytesPerSecond", 0) ?: 0L
    val speedSampleTime get() = work?.progress?.getLong("speedSampleTime", -1) ?: -1L
    val error get() = work?.outputData?.getString("error") ?: "任务已取消"
    val local get() = work?.outputData?.getString("local")
    val localFolder get() = work?.outputData?.getString("localFolder")
    val finishedAt get() = work?.outputData?.getLong("finished", 0) ?: 0
    val dateTime get() = finishedAt.takeIf { it > 0 } ?: spec.createdAt
}

internal data class LocalDownload(val exists: Boolean, val directory: String = "", val volume: String = "")

private fun item(work: WorkInfo): TransferItem? = decodeItem(work) { TransferSpec.from(it.removePrefix(SPEC)) }

private fun decodeItem(work: WorkInfo, parse: (String) -> TransferSpec): TransferItem? {
    if (work.outputData.getBoolean("paused", false)) return null
    val tag = work.tags.firstOrNull { it.startsWith(SPEC) } ?: return null
    return runCatching { TransferItem(parse(tag), work) }.getOrNull()
}

// WorkManager re-emits the entire history for every progress tick. Keep only the
// previous snapshot's specs, keyed by the full tag so retries can change Wi-Fi policy.
internal class TransferSpecCache {
    private var previous = emptyMap<String, TransferSpec>()

    fun decode(work: List<WorkInfo>): List<TransferItem> {
        val next = HashMap<String, TransferSpec>(work.size)
        val items = work.mapNotNull { info ->
            decodeItem(info) { tag ->
                val spec = previous[tag] ?: TransferSpec.from(tag.removePrefix(SPEC))
                next[tag] = spec
                spec
            }
        }
        previous = next
        return items
    }
}

internal class Transfers(context: Context) {
    private val app = context.applicationContext
    private val manager = WorkManager.getInstance(context)
    private val parts = File(app.filesDir, "download-parts")
    val downloadMedia = DownloadMedia(app.contentResolver)
    val connectivity: ConnectivityManager = app.getSystemService(ConnectivityManager::class.java)
    val wifi = WifiNetworks(connectivity)
    private val preferences = context.getSharedPreferences("cloudnest_transfers", Context.MODE_PRIVATE)
    private val failures = context.getSharedPreferences("cloudnest_transfer_failures", Context.MODE_PRIVATE)
    private val changes = Mutex()
    private data class Paused(val spec: TransferSpec, val workId: UUID)
    private val paused = MutableStateFlow(loadPaused())
    private val legacyCleared = preferences.getStringSet("cleared", emptySet()).orEmpty().toSet()
    private val cleared = MutableStateFlow(preferences.getStringSet("cleared_work", emptySet()).orEmpty().toSet())
    val limitRange = 1..3
    private val slots = TransferSlots(preferences.getInt("downloads", 1).coerceIn(limitRange),
        preferences.getInt("uploads", 1).coerceIn(limitRange))
    val limits get() = slots.state

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            wifi.networks.map { it.isNotEmpty() }.distinctUntilChanged().collect { online ->
                if (online) {
                    try {
                        changes.withLock { wakeWifiRetries() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // WorkManager retains its own retry schedule if the queue cannot be woken early.
                    }
                }
            }
        }
    }

    private fun recordedItems(session: String): Flow<List<TransferItem>> = flow {
        val cache = TransferSpecCache()
        manager.getWorkInfosByTagFlow(ACCOUNT + session).collect { work ->
            emit(cache.decode(work))
        }
    }

    fun observe(session: String): Flow<List<TransferItem>> = combine(
        recordedItems(session), paused, cleared, slots.state, wifi.networks,
    ) { list, waiting, hidden, active, wifiNetworks ->
        currentItems(session, list, waiting, hidden).map {
            if (it.state?.isFinished == true) return@map it
            val activeTransfer = it.state == WorkInfo.State.RUNNING && it.work?.id in active.running
            val saved = if (!it.spec.upload && !activeTransfer) {
                if (it.spec.folder) folderDownload(it.spec).bytes else downloadPart(it.spec).bytes
            } else 0
            it.copy(running = activeTransfer, savedBytes = saved,
                waitingForWifi = it.spec.wifi && wifiNetworks.isEmpty())
        }.sortedByDescending(TransferItem::dateTime)
    }.flowOn(Dispatchers.IO)

    private fun currentItems(session: String, list: List<TransferItem>, waiting: Map<String, Paused>, hidden: Set<String>): List<TransferItem> {
        val byId = list.filter { it.spec.session == session && it.state != WorkInfo.State.CANCELLED }.groupBy { it.spec.id }
        val pausedForAccount = waiting.filterValues { it.spec.session == session }
        return (byId.keys + pausedForAccount.keys).mapNotNull { id ->
            val group = byId[id].orEmpty()
            val held = pausedForAccount[id]
            val attempts = if (held == null) group else group.filter { it.work?.id != held.workId }
            val current = attempts.firstOrNull { it.state?.isFinished == false }
                ?: attempts.maxByOrNull(TransferItem::finishedAt)
                ?: held?.let { entry ->
                    group.firstOrNull { it.work?.id == entry.workId && it.state == WorkInfo.State.SUCCEEDED }
                        ?: TransferItem(entry.spec, null, paused = true)
                }
            current?.takeUnless {
                it.state?.isFinished == true && (it.work?.id?.toString() in hidden ||
                    (it.state == WorkInfo.State.SUCCEEDED && id in legacyCleared))
            }
        }
    }

    fun setLimit(upload: Boolean, count: Int) {
        require(count in limitRange)
        preferences.edit { putInt(if (upload) "uploads" else "downloads", count) }
        slots.setLimit(upload, count)
    }

    suspend fun enqueue(spec: TransferSpec): Unit = changes.withLock {
        if (activeWork(spec.id) == null) {
            clearFailures(spec.id)
            schedule(spec, ExistingWorkPolicy.KEEP).await()
        }
    }

    internal suspend fun registerFailure(id: String): Boolean {
        val attempt = currentCoroutineContext()
        return synchronized(this) {
            attempt.ensureActive()
            val count = failures.getInt(id, 0) + 1
            failures.edit().putInt(id, count).commit() && count <= AUTOMATIC_RETRIES
        }
    }

    @Synchronized
    internal fun clearFailures(id: String) {
        if (failures.contains(id)) failures.edit { remove(id) }
    }

    private fun schedule(spec: TransferSpec, policy: ExistingWorkPolicy): androidx.work.Operation =
        manager.enqueueUniqueWork(workName(spec.id), policy, request(spec))

    private fun workName(id: String) = "transfer:$id"

    private suspend fun activeWork(id: String): WorkInfo? =
        manager.getWorkInfosForUniqueWork(workName(id)).await().firstOrNull { !it.state.isFinished }

    private fun request(spec: TransferSpec, workId: UUID? = null): OneTimeWorkRequest {
        val value = spec.json()
        return OneTimeWorkRequestBuilder<TransferWorker>()
            .setInputData(workDataOf("spec" to value))
            .addTag(SPEC + value)
            .addTag(ACCOUNT + spec.session)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(
                if (spec.wifi) NetworkType.NOT_REQUIRED else NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
            .keepResultsForAtLeast(30, TimeUnit.DAYS)
            .apply {
                if (spec.wifi) addTag(WIFI_JOB)
                if (workId != null) setId(workId)
            }
            .build()
    }

    suspend fun repairQueue(session: String) = changes.withLock {
        val recorded = manager.getWorkInfosByTag(ACCOUNT + session).await().mapNotNull(::item)
        val active = recorded.filter { it.state?.isFinished == false }
        for (item in active) {
            val work = requireNotNull(item.work)
            if (item.spec.wifi && !isPaused(item.spec, work.id) && WIFI_JOB !in work.tags) {
                manager.updateWork(request(item.spec, work.id)).await()
            }
        }
        val kept = recorded.filterNot { it.state == WorkInfo.State.CANCELLED }.mapTo(paused.value.keys.toMutableSet()) { it.spec.id }
        recorded.filter { it.state == WorkInfo.State.CANCELLED && it.spec.id !in kept }
            .distinctBy { it.spec.id }.forEach { discardTransfer(it.spec) }
        if (wifi.networks.value.isNotEmpty()) wakeWifiRetries()
    }

    private suspend fun wakeWifiRetries() {
        val pending = manager.getWorkInfosByTag(WIFI_JOB).await().filter { work ->
            work.state == WorkInfo.State.ENQUEUED && work.runAttemptCount > 0 &&
                work.nextScheduleTimeMillis > System.currentTimeMillis() + 5_000L
        }
        for (work in pending) {
            val spec = item(work)?.spec ?: continue
            if (!isPaused(spec, work.id)) schedule(spec, ExistingWorkPolicy.REPLACE).await()
        }
    }

    suspend fun pause(items: List<TransferItem>) = changes.withLock {
        pauseWorks(items.mapNotNull { item -> activeWork(item.spec.id)?.let { item.copy(work = it) } })
    }

    suspend fun pauseAll(session: String, upload: Boolean) = changes.withLock {
        pauseWorks(manager.getWorkInfosByTag(ACCOUNT + session).await().filterNot { it.state.isFinished }
            .mapNotNull(::item).filter { it.spec.upload == upload && !isPaused(it.spec, requireNotNull(it.work).id) })
    }

    private suspend fun pauseWorks(items: List<TransferItem>) {
        if (items.isEmpty()) return
        val entries = items.associate { it.spec.id to Paused(it.spec, requireNotNull(it.work).id) }
        withContext(NonCancellable) {
            savePaused(paused.value + entries)
            val cancellations = entries.values.map { manager.cancelWorkById(it.workId) }
            cancellations.forEach { it.await() }
        }
    }

    suspend fun resume(id: String, wifi: Boolean) = changes.withLock { resumePaused(id, wifi) }

    suspend fun resumeAll(session: String, upload: Boolean, wifi: Boolean) = changes.withLock {
        paused.value.values.filter { it.spec.session == session && it.spec.upload == upload }.forEach {
            resumePaused(it.spec.id, wifi)
        }
    }

    private suspend fun resumePaused(id: String, wifi: Boolean) {
        val held = paused.value[id] ?: return
        val previous = manager.getWorkInfoById(held.workId).await()
        if (previous?.state != WorkInfo.State.SUCCEEDED) schedule(held.spec.copy(wifi = wifi), ExistingWorkPolicy.REPLACE).await()
        savePaused(paused.value - id)
    }

    suspend fun cancel(item: TransferItem) = changes.withLock { cancelTask(item) }

    private suspend fun cancelTask(item: TransferItem) {
        val workId = activeWork(item.spec.id)?.id ?: paused.value[item.spec.id]?.workId
        if (workId != null) manager.cancelWorkById(workId).await()
        if (item.spec.id in paused.value) savePaused(paused.value - item.spec.id)
        discardTransfer(item.spec)
    }

    suspend fun cancelAccount(session: String) = changes.withLock {
        val specs = (manager.getWorkInfosByTag(ACCOUNT + session).await().mapNotNull(::item).map(TransferItem::spec) +
            paused.value.values.map(Paused::spec)).filter { it.session == session }.distinctBy(TransferSpec::id)
        manager.cancelAllWorkByTag(ACCOUNT + session).await()
        savePaused(paused.value.filterValues { it.spec.session != session })
        specs.forEach { discardTransfer(it) }
    }

    suspend fun deleteTasks(session: String, ids: Set<String>, deleteLocal: Boolean): Int = changes.withLock {
        suspend fun selected() = currentItems(session, manager.getWorkInfosByTag(ACCOUNT + session).await().mapNotNull(::item),
            paused.value, cleared.value).filter { it.spec.id in ids }
        withContext(NonCancellable + Dispatchers.IO) {
            var failed = 0
            val cancelled = mutableListOf<TransferItem>()
            selected().filter { it.state?.isFinished != true }.forEach { task ->
                if (runCatching { cancelTask(task) }.isSuccess) cancelled.add(task) else failed++
            }
            val records = selected().filter { it.state == WorkInfo.State.SUCCEEDED || it.state == WorkInfo.State.FAILED }
            val remaining = records.mapTo(hashSetOf()) { it.spec.id }
            cancelled.filter { it.spec.id !in remaining }.forEach { item ->
                if (item.spec.upload && deleteLocal && !deleteLocalUpload(item.spec.source)) failed++
                if (!item.spec.upload && item.spec.folder) {
                    val publication = folderPublication(item.spec)
                    if (!deleteLocal || runCatching { publication.removeFiles(::deleteLocalDownload) }.getOrDefault(false)) {
                        publication.forget()
                    } else failed++
                }
            }
            val removed = records.filter { item ->
                when {
                    item.spec.upload -> !deleteLocal || deleteLocalUpload(item.spec.source)
                    item.state == WorkInfo.State.FAILED -> runCatching { discardDownload(item.spec) }.isSuccess
                    deleteLocal && item.localFolder != null -> runCatching {
                        val publication = folderPublication(item.spec)
                        publication.total != null && publication.removeFiles(::deleteLocalDownload)
                    }.getOrDefault(false)
                    deleteLocal -> item.local?.let(::deleteLocalDownload) == true
                    else -> true
                }
            }
            if (removed.isNotEmpty()) {
                val hidden = cleared.value + removed.map { requireNotNull(it.work).id.toString() }
                check(preferences.edit().putStringSet("cleared_work", hidden).commit()) { "无法清除传输记录" }
                cleared.value = hidden
                removed.forEach { clearFailures(it.spec.id) }
                removed.filter { it.localFolder != null }.forEach { folderPublication(it.spec).forget() }
                removed.filter { !it.spec.upload && !it.spec.folder }.forEach { downloadPart(it.spec).forgetRecord() }
                removed.filter { it.spec.upload && it.spec.folder }.forEach { folderUploadJournal(it.spec).deleteRecursively() }
            }
            failed + records.size - removed.size
        }
    }

    suspend fun localDownloads(uris: Set<String>): Map<String, LocalDownload> = withContext(Dispatchers.IO) {
        buildMap {
            for (value in uris) {
                currentCoroutineContext().ensureActive()
                val local = runCatching {
                    app.contentResolver.query(value.toUri(),
                        arrayOf(MediaStore.Downloads.RELATIVE_PATH, MediaStore.Downloads.VOLUME_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) LocalDownload(true, it.getString(0).orEmpty().trimEnd('/'), it.getString(1).orEmpty())
                        else LocalDownload(false)
                    }
                }.getOrNull()
                if (local != null) put(value, local)
            }
        }
    }

    private fun deleteLocalDownload(value: String): Boolean = downloadMedia.delete(value)

    private fun deleteLocalUpload(value: String): Boolean {
        val source = value.toUri()
        if (source.scheme != "content") return false
        val uri = source.uploadDocumentUri()
        val resolver = app.contentResolver
        val deleted = runCatching {
            if (DocumentsContract.isDocumentUri(app, uri)) DocumentsContract.deleteDocument(resolver, uri)
            else resolver.delete(uri, null, null) > 0
        }.getOrDefault(false)
        return deleted || runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { !it.moveToFirst() } == true
        }.getOrDefault(false)
    }

    fun isPaused(spec: TransferSpec, workId: UUID): Boolean = paused.value[spec.id]?.workId == workId

    fun downloadPart(spec: TransferSpec) = StoredDownload(parts, spec.id, spec.size, File(parts, "${spec.id}.uri"),
        downloadMedia, spec.name, spec.downloadDirectory)

    fun folderDownload(spec: TransferSpec) = FolderDownload(File(parts, spec.id), downloadMedia, folderPublication(spec))

    fun folderUploadJournal(spec: TransferSpec) = File(app.filesDir, "folder-uploads/${spec.id}")

    private suspend fun discardTransfer(spec: TransferSpec) {
        clearFailures(spec.id)
        if (!spec.upload) discardDownload(spec)
        else if (spec.folder) withContext(Dispatchers.IO) { folderUploadJournal(spec).deleteRecursively() }
    }

    fun folderPublication(spec: TransferSpec) = FolderPublication(File(app.filesDir, "folder-outputs/${spec.id}"))

    fun removeIncompleteFolder(publication: FolderPublication) {
        if (publication.total == null) {
            check(publication.removeFiles(::deleteLocalDownload)) { "无法清除未完成的文件夹下载" }
            publication.forget()
        }
    }

    private suspend fun discardDownload(spec: TransferSpec) {
        slots.state.first { state -> state.running.values.none { it.id == spec.id } }
        withContext(Dispatchers.IO) {
            if (spec.folder) {
                removeIncompleteFolder(folderPublication(spec))
                folderDownload(spec).clear()
            } else downloadPart(spec).discard()
        }
    }

    suspend fun <T> withSlot(workId: UUID, spec: TransferSpec, block: suspend () -> T): T =
        slots.run(workId, TransferSlots.Task(spec.id, spec.upload, if (spec.upload) spec.session to spec.path else null), block)

    private fun loadPaused(): Map<String, Paused> {
        val stored = runCatching { JSONObject(preferences.getString("paused", "{}").orEmpty()) }.getOrElse { JSONObject() }
        return stored.keys().asSequence().mapNotNull { id ->
            runCatching {
                val entry = stored.getJSONObject(id)
                id to Paused(TransferSpec.from(entry.getString("spec")), UUID.fromString(entry.getString("work")))
            }.getOrNull()
        }.toMap()
    }

    private suspend fun savePaused(entries: Map<String, Paused>) = withContext(NonCancellable + Dispatchers.IO) {
        val stored = JSONObject()
        entries.forEach { (id, entry) -> stored.put(id, JSONObject().put("spec", entry.spec.json()).put("work", entry.workId.toString())) }
        check(preferences.edit().putString("paused", stored.toString()).commit()) { "无法保存暂停状态" }
        paused.value = entries
    }
}

internal data class UploadSource(val uri: Uri, val directory: Boolean = false, val videoLibrary: Boolean = false)

internal fun Uri.uploadDocumentUri(): Uri = if (DocumentsContract.isTreeUri(this) && pathSegments.size == 2) {
    DocumentsContract.buildDocumentUriUsingTree(this, DocumentsContract.getTreeDocumentId(this))
} else this

internal fun localUpload(context: Context, session: String, folder: String, source: UploadSource, wifi: Boolean): TransferSpec {
    val resolver = context.contentResolver
    val uri = source.uri
    val document = uri.uploadDocumentUri()
    var name: String? = null
    var size = -1L
    val readable = resolver.query(document, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
        if (it.moveToFirst()) {
            name = it.getString(0)
            if (!it.isNull(1)) size = it.getLong(1)
            true
        } else false
    } == true
    if (source.videoLibrary && !readable) throw SecurityException("无法访问所选视频")
    val display = name ?: when {
        source.directory -> throw IOException("无法读取所选文件夹")
        source.videoLibrary -> "上传视频"
        else -> "上传文件"
    }
    val path = childPath(folder, display)
    // MediaStore videos use the app's media access, while document and picker Uris use per-item grants.
    if (!source.videoLibrary) {
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        val grant = if (DocumentsContract.isTreeUri(uri)) {
            DocumentsContract.buildTreeDocumentUri(requireNotNull(uri.authority), DocumentsContract.getTreeDocumentId(uri))
        } else uri
        if (resolver.persistedUriPermissions.none { it.uri == grant && it.isReadPermission }) {
            try {
                resolver.takePersistableUriPermission(grant, read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            } catch (_: SecurityException) {
                resolver.takePersistableUriPermission(grant, read)
            }
        }
    }
    return TransferSpec(session = session, name = display, path = path, size = if (source.directory) -1 else size,
        source = uri.toString(), wifi = wifi, folder = source.directory)
}
