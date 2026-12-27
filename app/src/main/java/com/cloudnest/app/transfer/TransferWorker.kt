package com.cloudnest.app.transfer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Network
import android.net.Uri
import android.os.SystemClock
import androidx.core.net.toUri
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.cloudnest.app.CloudServices
import com.cloudnest.app.MainActivity
import com.cloudnest.app.R
import com.cloudnest.app.data.BaiduApi
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.DriveSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Dns
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.util.UUID

private const val CHANNEL = "cloudnest_transfers"

class TransferWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    private val services = CloudServices.get(context)
    private val resolver = context.contentResolver
    private val downloadMedia = services.transfers.downloadMedia
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val notification by lazy {
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "网盘传输", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(applicationContext, 1,
            Intent(applicationContext, MainActivity::class.java).putExtra("transfers", true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        Notification.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_cloudnest_notification)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "取消",
                WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)).build())
    }
    private val speed = TransferSpeed()
    private var lastProgress = -1000L

    @Synchronized
    private fun foreground(spec: TransferSpec, done: Long = 0, total: Long = spec.size): ForegroundInfo {
        val note = notification
            .setContentTitle(if (spec.upload) "正在上传" else "正在下载")
            .setContentText(spec.name)
            .setProgress(100, if (total > 0) (done.toDouble() / total * 100).toInt().coerceIn(0, 100) else 0, total <= 0)
            .build()
        return ForegroundInfo(id.hashCode(), note, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground(TransferSpec.from(inputData.getString("spec").orEmpty()))

    private suspend fun progress(spec: TransferSpec, done: Long, total: Long) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastProgress < TRANSFER_PROGRESS_INTERVAL_MS && done != total) return
        lastProgress = now
        val bytesPerSecond = if (done < 0 || done == total) 0L else speed.sample(done, now)
        setProgress(workDataOf("done" to done, "total" to total,
            "bytesPerSecond" to bytesPerSecond, "speedSampleTime" to now))
        setForeground(foreground(spec, done, total))
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val spec = TransferSpec.from(inputData.getString("spec") ?: return@withContext Result.failure())
        val transfers = services.transfers
        if (transfers.isPaused(spec, id)) return@withContext Result.failure(workDataOf("paused" to true))
        val wifi = if (spec.wifi) {
            transfers.wifi.awaitNetwork(network ?: transfers.connectivity.activeNetwork) ?: return@withContext Result.retry()
        } else null
        transfers.withSlot(id, spec) {
            if (transfers.isPaused(spec, id)) Result.failure(workDataOf("paused" to true)) else transfer(spec, wifi)
        }
    }

    private suspend fun uploadFile(api: BaiduApi, session: DriveSession, uri: Uri, path: String, staging: File,
        update: suspend (Long, Long) -> Unit,
    ): Long {
        val input = resolver.openInputStream(uri) ?: throw IOException("无法读取本地文件")
        input.use { source ->
            staging.outputStream().use { output ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = source.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
        }
        val bytes = staging.length()
        api.upload(session, staging, path, update)
        return bytes
    }

    private suspend fun transfer(spec: TransferSpec, wifi: Network?): Result {
        val networks = services.transfers.wifi
        val api = wifi?.let { connection -> services.api.withNetwork(connection.socketFactory, object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = connection.getAllByName(hostname).toList()
        }) }
            ?: services.api
        val staging = File(applicationContext.cacheDir, "transfer-$id")
        val part = if (spec.upload || spec.folder) null else services.transfers.downloadPart(spec)
        suspend fun <T> online(action: suspend () -> T): T? = if (wifi == null) action() else networks.whileConnected(wifi, action)
        try {
            if (wifi != null && wifi !in networks.networks.value) return Result.retry()
            setForeground(foreground(spec, part?.bytes ?: 0))
            val result: Data = if (spec.upload) {
                val uploaded = online {
                    val session = api.active(spec.session)
                    if (spec.folder) {
                        FolderUpload(services.transfers.folderUploadJournal(spec)).upload(resolver, api, session, spec,
                            send = { uri, path, update -> uploadFile(api, session, uri, path, staging, update) },
                            progress = { done, total -> progress(spec, done, total) })
                    } else {
                        uploadFile(api, session, spec.source.toUri(), spec.path, staging) { done, total -> progress(spec, done, total) }
                    }
                } ?: return Result.retry()
                workDataOf("finished" to System.currentTimeMillis(), "total" to uploaded)
            } else if (spec.folder) {
                val folder = services.transfers.folderDownload(spec)
                val publication = services.transfers.folderPublication(spec)
                val target = spec.folderDirectory
                val total = publication.total ?: run {
                    check(publication.removeLegacyFiles(downloadMedia::delete)) { "无法清除未完成的文件夹下载" }
                    val entries = online { folder.fetch(api, api.active(spec.session), spec) { done, bytes ->
                        progress(spec, done, bytes)
                    } } ?: return Result.retry()
                    publishFolder(target, entries, publication)
                }
                folder.clear()
                workDataOf("localFolder" to target, "finished" to System.currentTimeMillis(),
                    "total" to total)
            } else {
                requireNotNull(part)
                val published = part.published
                val total = if (published != null) part.bytes else online {
                    val session = api.active(spec.session)
                    val file = DriveFile(spec.fileId, spec.path, spec.name, false, spec.size, 0, null)
                    part.fetch(api, session, file) { done, total -> progress(spec, done, total) }
                } ?: return Result.retry()
                currentCoroutineContext().ensureActive()
                val local = published ?: downloadMedia.publish(checkNotNull(part.uri))
                part.clearCache()
                workDataOf("local" to local.toString(), "finished" to System.currentTimeMillis(), "total" to total)
            }
            services.transfers.clearFailures(spec.id)
            return Result.success(result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (wifi != null && wifi !in networks.networks.value) {
                return Result.retry()
            }
            if (services.transfers.registerFailure(spec.id)) return Result.retry()
            val message = when (e) {
                is SecurityException -> "云栖无法访问这个本地文件"
                is IOException, is IllegalArgumentException -> e.message
                else -> null
            }
            return Result.failure(workDataOf("error" to (message ?: "传输失败，请重试"), "finished" to System.currentTimeMillis()))
        } finally {
            staging.delete()
        }
    }

    private suspend fun publishFolder(root: String, entries: List<FolderEntry>, publication: FolderPublication): Long {
        fun target(parts: List<String>) = if (parts.isEmpty()) root else "$root/${parts.joinToString("/")}"
        check(publication.removeUnlistedFiles(entries.mapNotNull(FolderEntry::uri).toSet(), downloadMedia::delete)) {
            "无法清除未完成的文件夹下载"
        }
        for (path in emptyFolderPaths(entries)) {
            currentCoroutineContext().ensureActive()
            val marker = downloadMedia.insert("cloudnest-${UUID.randomUUID()}.tmp", target(path))
            try {
                publication.record(marker.toString())
                downloadMedia.open(marker).close()
            } finally {
                check(downloadMedia.delete(marker.toString())) { "无法清理目录临时文件" }
            }
        }
        var total = 0L
        for ((_, uri, size) in entries) {
            if (uri == null) continue
            currentCoroutineContext().ensureActive()
            downloadMedia.publish(uri.toUri())
            total += size
        }
        currentCoroutineContext().ensureActive()
        publication.complete(total)
        return total
    }
}
