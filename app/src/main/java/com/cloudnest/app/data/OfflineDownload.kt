package com.cloudnest.app.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

internal const val OFFLINE_PAGE_SIZE = 50

internal class OfflineSubmissionUnconfirmed(cause: IOException? = null) : IOException(cause)

internal data class OfflineSubmissionResult(
    val created: List<OfflineTask>, val unsubmitted: List<String>, val firstError: Exception?,
)

internal fun offlineSourceLines(input: String): List<IndexedValue<String>> = input.lineSequence()
    .mapIndexed { index, line -> IndexedValue(index + 1, line.trim()) }
    .filter { it.value.isNotEmpty() }
    .toList()

internal suspend fun submitOfflineSources(sources: List<String>, submit: suspend (String) -> OfflineTask): OfflineSubmissionResult {
    val created = mutableListOf<OfflineTask>()
    val unsubmitted = mutableListOf<String>()
    var firstError: Exception? = null
    for ((index, source) in sources.withIndex()) {
        try {
            created += submit(source)
        } catch (e: CancellationException) {
            throw e
        } catch (e: OfflineSubmissionUnconfirmed) {
            unsubmitted.addAll(sources.subList(index, sources.size))
            return OfflineSubmissionResult(created, unsubmitted, e)
        } catch (e: Exception) {
            unsubmitted.add(source)
            if (firstError == null) firstError = e
        }
    }
    return OfflineSubmissionResult(created, unsubmitted, firstError)
}

internal suspend fun removeOfflineTask(
    running: Boolean,
    beforeDelete: suspend () -> Unit = {},
    request: suspend (String) -> Unit,
) {
    suspend fun cancel() {
        try {
            request("cancel_task")
        } catch (e: DriveError) {
            if (e.code != "36017") throw e // The task finished before it could be cancelled.
        }
    }

    try {
        if (running) cancel()
        beforeDelete()
        try {
            request("delete_task")
        } catch (e: DriveError) {
            if (e.code != "36019") throw e
            if (!running) cancel()
            delay(600) // Allow the cancellation to take effect before retrying deletion.
            request("delete_task")
        }
    } catch (e: DriveError) {
        if (e.code != "36016") throw e // Another client has already removed the task.
    }
}

internal class OfflineFilesUnavailable : IOException()

internal data class OfflineOutput(val name: String, val size: Long?, val id: Long?)

internal data class OfflineTask(
    val id: Long, val name: String, val folder: String, val status: Int, val size: Long, val finished: Long,
    val sourceUrl: String, val createdAt: Long, val finishedAt: Long = 0, val outputs: List<OfflineOutput> = emptyList(),
) {
    val running: Boolean get() = status == 1
    val progress: Float? get() = if (size > 0) (finished.toDouble() / size).coerceIn(0.0, 1.0).toFloat() else null

    fun withUpdate(update: OfflineTask): OfflineTask = update.copy(
        name = update.name.ifBlank { name },
        folder = update.folder.ifBlank { folder },
        status = if (update.status < 0 || (status >= 0 && !running && update.running)) status else update.status,
        size = update.size.takeIf { it > 0 || (it == 0L && size < 0) } ?: size,
        finished = maxOf(update.finished, finished),
        sourceUrl = update.sourceUrl.ifBlank { sourceUrl },
        createdAt = update.createdAt.takeIf { it > 0 } ?: createdAt,
        finishedAt = update.finishedAt.takeIf { it > 0 } ?: finishedAt,
        outputs = update.outputs.ifEmpty { outputs },
    )

    fun outputPaths(): Map<String, OfflineOutput> {
        val parent = folder.trimEnd('/')
        if (!folder.startsWith('/') || (parent.isEmpty() && folder != "/") ||
            (parent.isNotEmpty() && !parent.drop(1).isOfflineRelativePath()) || outputs.isEmpty()) {
            throw OfflineFilesUnavailable()
        }
        return outputs.associateBy { output ->
            if (!output.name.isOfflineRelativePath()) throw OfflineFilesUnavailable()
            "$parent/${output.name}"
        }
    }

    fun matchesOutput(output: OfflineOutput, file: DriveFile): Boolean {
        if (file.directory) return false
        output.id?.let { return it == file.id }
        return output.size == file.bytes && createdAt > 0 && file.storedAt >= createdAt / 1000 &&
            (finishedAt == 0L || file.storedAt <= finishedAt / 1000)
    }

    companion object {
        fun from(record: JSONObject, key: String? = null): OfflineTask? {
            if (record.optInt("result", 0) != 0) return null
            val id = record.offlineTaskId() ?: key?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            fun text(key: String) = if (record.isNull(key)) "" else record.optString(key)
            fun time(key: String) = (text(key).toLongOrNull()?.takeIf { it in 1..Long.MAX_VALUE / 1000 } ?: 0L) * 1000
            val status = record.optInt("status", -1)
            val finished = text("finished_size").toLongOrNull()?.coerceAtLeast(0) ?: 0L
            val reportedSize = text("file_size").toLongOrNull()
            val source = text("source_url")
            val outputs = record.optJSONArray("file_list")?.let { list ->
                List(list.length()) { index ->
                    val file = list.optJSONObject(index)
                    OfflineOutput(file?.takeUnless { it.isNull("file_name") }?.optString("file_name").orEmpty(),
                        file?.optString("file_size")?.toLongOrNull()?.takeIf { it >= 0 },
                        file?.optString("fs_id")?.toLongOrNull()?.takeIf { it > 0 })
                }
            }.orEmpty()
            val listedSize = outputs.knownTotalBytes(OfflineOutput::size)
            val size = reportedSize?.takeIf { it > 0 }
                ?: listedSize?.takeIf { it > 0 }
                ?: finished.takeIf { status == 0 && it > 0 }
                ?: source.offlineEd2kSize()?.takeIf { it > 0 }
                ?: 0L.takeIf { status == 0 && (reportedSize == 0L || listedSize == 0L) }
                ?: -1L
            return OfflineTask(id, text("task_name"), text("save_path"), status, size, finished,
                source, time("create_time"), time("finish_time"), outputs)
        }
    }
}

private fun String.isOfflineRelativePath(): Boolean = none { it == '\\' || it.isISOControl() } &&
    split('/').all { it.isNotBlank() && it !in setOf(".", "..") }

internal fun JSONArray.offlineMagnetSize(): Long? = (0 until length()).knownTotalBytes { index ->
    val file = optJSONObject(index)
    file?.optString("file_size")?.toLongOrNull()?.takeIf { it >= 0 }
        ?: file?.optString("size")?.toLongOrNull()
}?.takeIf { it > 0 }

internal fun String.offlineEd2kSize(): Long? = takeIf { it.startsWith("ed2k://|file|", true) }
    ?.split('|', limit = 6)?.getOrNull(3)?.toLongOrNull()?.takeIf { it >= 0 }

internal fun JSONObject.offlineTaskId(): Long? = optString("task_id").toLongOrNull()?.takeIf { it > 0 }

internal data class OfflinePage(val tasks: List<OfflineTask>, val next: Int?) {
    companion object {
        fun from(result: JSONObject, start: Int): OfflinePage {
            val array = result.optJSONArray("task_info")
            val map = result.optJSONObject("task_info")
            val count = array?.length() ?: map?.length() ?: 0
            val tasks = when {
                array != null -> (0 until count).mapNotNull { array.optJSONObject(it)?.let { record -> OfflineTask.from(record) } }
                map != null -> map.keys().asSequence().mapNotNull { key -> map.optJSONObject(key)?.let { OfflineTask.from(it, key) } }.toList()
                else -> emptyList()
            }
            val end = start + count
            val more = count > 0 && result.optInt("total", if (count == OFFLINE_PAGE_SIZE) end + 1 else end) > end
            return OfflinePage(tasks.distinctBy(OfflineTask::id), end.takeIf { more })
        }
    }
}

private val ed2kHash = Regex("[a-fA-F0-9]{32}")
private val magnetHexHash = Regex("[A-F0-9]{40}")
private val magnetBase32Hash = Regex("[A-Z2-7]{32}")

internal fun normalizeOfflineSource(value: String): String? {
    val source = value.trim()
    if (source.any(Char::isWhitespace)) return null
    if (source.startsWith("http://", true) || source.startsWith("https://", true)) {
        return source.takeIf { it.toHttpUrlOrNull() != null }
    }
    if (source.startsWith("ftp://", true)) {
        val uri = try { URI(source) } catch (_: URISyntaxException) { return null }
        return source.takeIf { uri.host != null && (uri.port == -1 || uri.port in 1..65535) }
    }
    if (source.startsWith("ed2k://|file|", true)) {
        val fields = source.split('|')
        return source.takeIf { fields.size >= 6 && fields[2].isNotBlank() &&
            (fields[3].toLongOrNull() ?: -1) >= 0 && ed2kHash.matches(fields[4]) }
    }
    if (!source.startsWith("magnet:?", true)) return null
    val query = try { URI(source).schemeSpecificPart.substringAfter('?') } catch (_: URISyntaxException) { return null }
    return query.splitToSequence('&').mapNotNull { field ->
        val key = field.substringBefore('=')
        val urn = field.substringAfter('=', "")
        if (!key.equals("xt", true) || !urn.startsWith("urn:btih:", true)) return@mapNotNull null
        val hash = urn.substring(9).uppercase(Locale.ROOT)
        val hex = when {
            magnetHexHash.matches(hash) -> hash
            magnetBase32Hash.matches(hash) -> base32HashToHex(hash)
            else -> return@mapNotNull null
        }
        "magnet:?xt=urn:btih:$hex"
    }.firstOrNull()
}

private fun base32HashToHex(hash: String): String = buildString(40) {
    val base32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    val hex = "0123456789ABCDEF"
    var bits = 0
    var remaining = 0
    for (character in hash) {
        bits = (bits shl 5) or base32.indexOf(character)
        remaining += 5
        while (remaining >= 4) {
            remaining -= 4
            append(hex[(bits shr remaining) and 15])
        }
    }
}
