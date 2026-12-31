package com.cloudnest.app.transfer

import com.cloudnest.app.data.BaiduApi
import com.cloudnest.app.data.DownloadSource
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.DriveSession
import com.cloudnest.app.data.transferWithProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Response
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlin.time.TimeSource

internal typealias DownloadRequest = suspend (offset: Long, ifRange: String?, read: suspend (Response) -> Unit) -> Unit
internal typealias RangeRequest = suspend (range: LongRange, ifRange: String?, read: suspend (Response) -> Unit) -> Unit

internal class DownloadOutput(val channel: FileChannel, private val fd: FileDescriptor, private val handle: Closeable) : Closeable {
    fun sync() = fd.sync()
    override fun close() = handle.close()
}

internal class DownloadStorage(val length: () -> Long, val open: () -> DownloadOutput)

internal class DownloadPart(private val directory: File, id: String, private val expectedSize: Long, target: DownloadStorage? = null) {
    val cache = File(directory, "$id.part")
    private val index = File(directory, "$id.json")
    private val temporaryIndex = File(directory, "$id.tmp")
    private val storage = target ?: DownloadStorage({ if (cache.isFile) cache.length() else -1L }) {
        val file = RandomAccessFile(cache, "rw")
        DownloadOutput(file.channel, file.fd, file)
    }
    val bytes: Long get() = retainedBytes(if (cache.isFile) cache.length() else storage.length())

    fun retainedBytes(length: Long): Long = retained(length, load())

    suspend fun migrateCache() {
        if (!cache.isFile) return
        load()?.let { checkpoint ->
            val length = retained(cache.length(), checkpoint)
            storage.open().use { output ->
                output.channel.truncate(0)
                cache.inputStream().use { input ->
                    val buffer = ByteBuffer.allocate(DOWNLOAD_BUFFER_SIZE)
                    var offset = 0L
                    while (offset < length) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer.array(), 0, minOf(buffer.capacity().toLong(), length - offset).toInt())
                        if (count < 0) throw IOException("原有下载缓存不完整")
                        buffer.clear().limit(count)
                        offset = output.channel.writeAt(buffer, offset)
                    }
                }
                output.sync()
            }
        }
        if (!cache.delete()) throw IOException("无法清理原有下载缓存")
    }

    private data class Checkpoint(
        val total: Long,
        val version: String?,
        val etag: String?,
        val modified: String?,
        val contentMd5: String?,
        val complete: Boolean = false,
        val committed: Long? = null,
    ) {
        val ifRange get() = etag ?: modified
        fun resumable(remoteVersion: String?): Boolean = ifRange != null || contentMd5 != null || sameVersion(remoteVersion)
        private fun sameVersion(remoteVersion: String?): Boolean = version != null && version == remoteVersion

        fun matches(response: Response, remoteVersion: String?): Boolean = when {
            etag != null -> response.header("ETag")?.let { it == etag } ?: true
            modified != null -> response.header("Last-Modified")?.let { it == modified } ?: true
            sameVersion(remoteVersion) -> true
            else -> contentMd5 != null && contentMd5 == response.header("Content-MD5")
        }
    }

    private data class Range(val start: Long, val end: Long, val total: Long)
    private class RangeRejected(cause: IOException? = null) : IOException(cause)
    private class RangeInterrupted(cause: IOException? = null) : IOException(cause)
    suspend fun fetch(api: BaiduApi, session: DriveSession, file: DriveFile, progress: suspend (Long, Long) -> Unit): Long {
        val direct = api.downloadSource(file)
        val located = api.locateDownloadSources(session, file).distinctBy { it.url.host }.take(2)
        val sources = located + direct
        fun ranges(source: DownloadSource): RangeRequest = { range, ifRange, read ->
            api.download(session, source, range.first, ifRange, range.last, read)
        }
        fun sequential(source: DownloadSource): DownloadRequest = { offset, ifRange, read ->
            api.download(session, source, offset, ifRange, read = read)
        }
        val version = file.modified.takeIf { it > 0 }?.toString()
        try {
            return fetchParallel(version, pcsDownloadConnections(file.bytes),
                sequential(sources.first()), ranges(sources.first()),
                alternatives = sources.drop(1).map(::ranges),
                lookupVersion = {
                    // Single-file jobs don't carry a fresh modification time. Only
                    // query PCS when the range response lacks its own validators.
                    withTimeoutOrNull(4_000) {
                        api.fileMetadata(session, listOf(file)).singleOrNull()?.takeIf {
                            !it.directory && it.path == file.path && it.bytes == expectedSize &&
                                (file.id <= 0 || file.id == it.id) && it.modified > 0
                        }?.let { "${it.id}:${it.modified}" }
                    }
                }, progress = progress)
        } catch (failure: IOException) {
            if (located.isEmpty()) throw failure
            currentCoroutineContext().ensureActive()
            return fetch(version, sequential(direct), progress)
        }
    }

    suspend fun fetch(version: String?, request: DownloadRequest, progress: suspend (Long, Long) -> Unit): Long =
        fetchSequential(version, request, progress)

    private suspend fun fetchSequential(version: String?, request: DownloadRequest,
        progress: suspend (Long, Long) -> Unit,
    ): Long {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException("无法创建下载缓存目录")
        var checkpoint = load()
        if (checkpoint?.version != null && version != null && checkpoint.version != version) {
            reset()
            checkpoint = null
        }
        val actual = storage.length()
        if (checkpoint?.complete == true && actual == checkpoint.total && actual >= 0 && validSize(actual)) return actual

        val length = retained(actual, checkpoint)
        var offset = if (checkpoint?.resumable(version) == true && (checkpoint.total < 0 || length < checkpoint.total)) length else 0
        while (true) {
            val saved = checkpoint
            var restart = false
            val validator = saved?.ifRange
            request(offset, validator) { response ->
                if (response.code == 416 && offset > 0) {
                    restart = true
                    return@request
                }
                if (response.code != 200 && response.code != 206) throw IOException("下载失败（HTTP ${response.code}）")
                if (response.header("Content-Encoding")?.equals("identity", ignoreCase = true) == false) {
                    throw IOException("百度网盘返回了不支持的下载编码")
                }
                val body = response.body
                val length = body.contentLength()

                val from: Long
                val until: Long
                val next: Checkpoint
                if (response.code == 206) {
                    val range = parseRange(response.header("Content-Range"))
                    val resumeMatches = offset == 0L || (saved != null && (saved.total < 0 || saved.total == range?.total) &&
                        saved.matches(response, version))
                    if (range == null || range.start != offset || !validSize(range.total) || !resumeMatches ||
                        (length >= 0 && length != range.end - range.start + 1)) {
                        restart = true
                        return@request
                    }
                    from = offset
                    until = range.end + 1
                    next = if (offset == 0L) response.checkpoint(range.total, version)
                    else requireNotNull(saved).copy(total = range.total, committed = null)
                } else {
                    val total = length.takeIf { it >= 0 } ?: expectedSize
                    if (total >= 0 && !validSize(total)) throw IOException("百度网盘返回的文件大小有误，或账号没有下载权限")
                    from = 0
                    until = total
                    next = response.checkpoint(total, version)
                }

                storage.open().use { output ->
                    output.channel.truncate(from)
                    save(next)
                    progress(from, next.total)
                    var done = from
                    val buffer = ByteBuffer.allocateDirect(DOWNLOAD_BUFFER_SIZE)
                    body.source().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0 && buffer.position() == 0) break
                            if (until >= 0 && buffer.position().toLong() > until - done) {
                                throw IOException("百度网盘返回了超出下载范围的数据")
                            }
                            buffer.flip()
                            done = output.channel.writeAt(buffer, done)
                            progress(done, next.total)
                            if (count < 0) break
                            buffer.clear()
                        }
                    }
                    if (until >= 0 && done != until) {
                        throw IOException("文件未完整下载，请重试")
                    }
                    checkpoint = if (next.total < 0 || done == next.total) {
                        output.sync()
                        next.copy(total = done, complete = true)
                    } else next
                }
                save(requireNotNull(checkpoint))
            }
            if (restart) {
                reset()
                checkpoint = null
                offset = 0
            } else {
                if (checkpoint?.complete == true) return requireNotNull(checkpoint).total
                offset = bytes
            }
        }
    }

    internal suspend fun fetchParallel(version: String?, parallelism: Int, request: DownloadRequest, rangeRequest: RangeRequest,
        alternatives: List<RangeRequest> = emptyList(), lookupVersion: suspend () -> String? = { null },
        progress: suspend (Long, Long) -> Unit): Long {
        if (expectedSize < MIN_PARALLEL_SIZE || load()?.let { it.complete && it.total == storage.length() } == true) {
            return fetch(version, request, progress)
        }
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException("无法创建下载缓存目录")
        for (source in listOf(rangeRequest) + alternatives) {
            try {
                var identity: Checkpoint? = null
                requestRange(source, 0L..0L, null) { response, _ ->
                    identity = response.checkpoint(expectedSize, version)
                }
                val probe = requireNotNull(identity)
                val current = if (probe.resumable(version)) probe else probe.copy(version = lookupVersion() ?: continue)
                // A failed source may have advanced the checkpoint. Never join
                // different versions, even when their sizes are identical.
                val previous = load()
                val savedLength = retained(storage.length(), previous)
                val resume = previous != null && previous.total == expectedSize && savedLength in 1L..expectedSize &&
                    previous.resumable(current.version) && previous.sameFile(current)
                return fetchRanges(current, if (resume) savedLength else 0L, parallelism, source, progress)
            } catch (_: RangeRejected) {
                currentCoroutineContext().ensureActive()
            }
        }
        return fetch(version, request, progress)
    }

    private suspend fun fetchRanges(identity: Checkpoint, start: Long, parallelism: Int, request: RangeRequest,
        progress: suspend (Long, Long) -> Unit): Long {
        val initialSize = ((expectedSize - start) / parallelism).coerceIn(MIN_CHUNK_SIZE, MAX_CHUNK_SIZE)
        // Keep fast connections busy behind a slow range, but bound data lost on pause.
        val window = initialSize * parallelism * 4
        val committed = MutableStateFlow(start)
        val completed = HashMap<Long, Long>()
        val lock = Mutex()
        var nextOffset = start

        suspend fun nextRange(preferredSize: Long): LongRange? {
            while (true) {
                val prefix = lock.withLock {
                    if (nextOffset == expectedSize) return null
                    val prefix = committed.value
                    val available = window - (nextOffset - prefix)
                    val remaining = expectedSize - nextOffset
                    if (available >= minOf(initialSize, remaining)) {
                        val first = nextOffset
                        // Don't leave one large request to finish the file on its own.
                        val size = if (remaining <= initialSize * parallelism) minOf(preferredSize, initialSize)
                            else preferredSize
                        nextOffset += minOf(size, remaining, available)
                        return first until nextOffset
                    }
                    prefix
                }
                committed.first { it > prefix }
            }
        }

        storage.open().use { output ->
            save(identity.copy(committed = start))
            output.channel.truncate(start)
            try {
                transferWithProgress(start, expectedSize, progress) { received ->
                    List(parallelism) {
                        async(Dispatchers.IO) {
                            val buffer = ByteBuffer.allocateDirect(DOWNLOAD_BUFFER_SIZE)
                            var preferredSize = initialSize
                            while (true) {
                                val range = nextRange(preferredSize) ?: break
                                val started = TimeSource.Monotonic.markNow()
                                var offset = range.first
                                requestRange(request, range, identity.ifRange, { offset }) { response, remaining ->
                                    if (!identity.matches(response, identity.version)) throw RangeRejected()
                                    response.writeRange(output.channel, remaining, buffer) { count ->
                                        offset += count
                                        received.addAndGet(count.toLong())
                                    }
                                }
                                if (range.last - range.first + 1 == preferredSize) {
                                    preferredSize = nextDownloadChunkSize(preferredSize, started.elapsedNow().inWholeMilliseconds)
                                }
                                lock.withLock {
                                    completed[range.first] = range.last + 1
                                    var prefix = committed.value
                                    while (true) prefix = completed.remove(prefix) ?: break
                                    if (prefix != committed.value) {
                                        save(identity.copy(committed = prefix))
                                        committed.value = prefix
                                    }
                                }
                            }
                        }
                    }.awaitAll()
                }
                if (committed.value != expectedSize) throw IOException("文件未完整下载，请重试")
                output.sync()
                save(identity.copy(complete = true, committed = committed.value))
            } finally {
                output.channel.truncate(committed.value)
            }
        }
        progress(expectedSize, expectedSize)
        return expectedSize
    }

    private suspend fun requestRange(request: RangeRequest, range: LongRange, ifRange: String?,
        resumeAt: () -> Long = { range.first }, read: suspend (Response, LongRange) -> Unit) {
        for (attempt in 0..1) {
            val remaining = resumeAt()..range.last
            var hasResponse = false
            try {
                request(remaining, ifRange) { response ->
                    hasResponse = true
                    when (response.code) {
                        408, 500, 502, 503, 504 -> throw RangeInterrupted()
                    }
                    response.requireRange(remaining)
                    read(response, remaining)
                }
                return
            } catch (failure: IOException) {
                if (hasResponse && failure !is RangeInterrupted) throw failure
                currentCoroutineContext().ensureActive()
                if (attempt == 1) throw RangeRejected(failure)
                delay(250)
            }
        }
    }

    private fun Checkpoint.sameFile(other: Checkpoint): Boolean = when {
        version != null && other.version != null && version != other.version -> false
        etag != null -> etag == other.etag
        modified != null -> modified == other.modified
        contentMd5 != null -> contentMd5 == other.contentMd5
        else -> version != null && version == other.version
    }

    private fun Response.checkpoint(total: Long, version: String?) = Checkpoint(total, version,
        header("ETag")?.takeIf { it.startsWith('"') && it.endsWith('"') },
        header("Last-Modified")?.takeIf { headers.getDate("Last-Modified") != null },
        header("Content-MD5")?.takeIf(String::isNotBlank))

    private fun Response.requireRange(expected: LongRange) {
        if (code != 206 || parseRange(header("Content-Range")) != Range(expected.first, expected.last, expectedSize) ||
            header("Content-Encoding")?.equals("identity", ignoreCase = true) == false) throw RangeRejected()
        val length = body.contentLength()
        if (length >= 0 && length != expected.last - expected.first + 1) throw RangeRejected()
    }

    private suspend fun Response.writeRange(channel: FileChannel, range: LongRange, buffer: ByteBuffer,
        progress: (Int) -> Unit) {
        var offset = range.first
        body.source().use { input ->
            while (offset <= range.last) {
                val length = minOf(buffer.capacity().toLong(), range.last - offset + 1).toInt()
                buffer.clear().limit(length)
                while (buffer.hasRemaining()) {
                    currentCoroutineContext().ensureActive()
                    if (readRangeBody { input.read(buffer) } < 0) throw RangeInterrupted()
                }
                // Commit the last buffer only after validating the end of the response.
                if (offset + length > range.last && !readRangeBody { input.exhausted() }) throw RangeRejected()
                buffer.flip()
                offset = channel.writeAt(buffer, offset)
                progress(length)
            }
        }
    }

    private inline fun <T> readRangeBody(read: () -> T): T = try {
        read()
    } catch (failure: IOException) {
        throw RangeInterrupted(failure)
    }

    fun clear() {
        cache.delete()
        clearCheckpoint()
    }

    private fun clearCheckpoint() {
        index.delete()
        temporaryIndex.delete()
    }

    private fun reset() {
        if (storage.length() > 0) storage.open().use { it.channel.truncate(0) }
        clearCheckpoint()
    }

    private fun retained(length: Long, checkpoint: Checkpoint?): Long =
        minOf(length.coerceAtLeast(0), checkpoint?.committed ?: Long.MAX_VALUE)

    private fun validSize(total: Long) = expectedSize < 0 || expectedSize == total

    private fun load(): Checkpoint? = runCatching {
        val json = JSONObject(index.readText())
        fun value(key: String) = json.optString(key).takeIf(String::isNotBlank)
        Checkpoint(json.getLong("size"), value("version"), value("etag"), value("modified"), value("md5"),
            json.optBoolean("complete"), json.optLong("committed", -1L).takeIf { it >= 0 })
    }.getOrNull()

    private fun save(checkpoint: Checkpoint) {
        val json = JSONObject().put("size", checkpoint.total).put("version", checkpoint.version)
            .put("etag", checkpoint.etag).put("modified", checkpoint.modified).put("md5", checkpoint.contentMd5)
            .put("complete", checkpoint.complete).put("committed", checkpoint.committed)
        temporaryIndex.writeText(json.toString())
        Files.move(temporaryIndex.toPath(), index.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    private fun parseRange(value: String?): Range? {
        val match = value?.let(contentRange::matchEntire) ?: return null
        val (startText, endText, totalText) = match.destructured
        val start = startText.toLongOrNull() ?: return null
        val end = endText.toLongOrNull() ?: return null
        val total = totalText.toLongOrNull() ?: return null
        return if (start <= end && end < total) Range(start, end, total) else null
    }

    companion object {
        private const val DOWNLOAD_BUFFER_SIZE = 64 * 1024
        private const val MIN_PARALLEL_SIZE = 4L * 1024 * 1024
        private const val MIN_CHUNK_SIZE = 256L * 1024
        private val contentRange = Regex("bytes (\\d+)-(\\d+)/(\\d+)", RegexOption.IGNORE_CASE)
    }
}

// PCS nodes can reject oversized ranges (HTTP 403) and force a single-stream fallback.
private const val MAX_CHUNK_SIZE = 4L * 1024 * 1024

// Size the next request per connection. Short requests pay for more round trips,
// while long requests hold up the contiguous checkpoint and the tail of the file.
internal fun nextDownloadChunkSize(size: Long, elapsedMs: Long): Long = when {
    elapsedMs < 1_000 -> minOf(size * 2, MAX_CHUNK_SIZE)
    elapsedMs > 4_000 -> minOf(size, maxOf(size / 2, MAX_CHUNK_SIZE / 4))
    else -> size
}

internal fun pcsDownloadConnections(size: Long): Int = when {
    size <= 10L * 1024 * 1024 -> 2
    size < 32L * 1024 * 1024 -> 4
    else -> 8
}

private fun FileChannel.writeAt(buffer: ByteBuffer, start: Long): Long {
    var offset = start
    while (buffer.hasRemaining()) offset += write(buffer, offset)
    return offset
}
