package com.cloudnest.app.player

import com.cloudnest.app.data.DownloadSource
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private const val CHUNK_BYTES = 1024L * 1024
private val requestRange = Regex("bytes=(\\d+)-(\\d*)")
private val responseRange = Regex("bytes (\\d+)-(\\d+)/(\\d+)", RegexOption.IGNORE_CASE)

internal fun playbackHttpClient(upstream: OkHttpClient, original: HttpUrl, size: Long,
    located: AtomicReference<DownloadSource?>?, connections: Int,
): Call.Factory {
    val prefetchEnabled = AtomicBoolean(size >= 4 * CHUNK_BYTES && connections > 1)
    val rejectedForOpen = AtomicReference<DownloadSource?>()
    val prefetch = upstream.newBuilder().connectTimeout(3, TimeUnit.SECONDS).apply {
        if (located != null) readTimeout(15, TimeUnit.SECONDS).callTimeout(18, TimeUnit.SECONDS)
        else readTimeout(4, TimeUnit.SECONDS).callTimeout(6, TimeUnit.SECONDS)
    }.build()
    return upstream.newBuilder().apply {
        interceptors().add(0) { chain ->
            val request = chain.request()
            if (request.method != "GET" || request.url != original) return@add chain.proceed(request)
            val alternative = located?.get()?.takeUnless { it == rejectedForOpen.get() }
            val preferredRequest = alternative?.let(request::withDownloadSource)
            val faster = preferredRequest?.let { preferred ->
                try {
                    chain.withConnectTimeout(2500, TimeUnit.MILLISECONDS).withReadTimeout(4000, TimeUnit.MILLISECONDS)
                        .proceed(preferred)
                        .let { response ->
                            if (response.mediaExtent(request, size, allowChunked = true) != null) response else {
                                response.close()
                                null
                            }
                        }
                } catch (failure: IOException) {
                    if (chain.call().isCanceled()) throw failure
                    null
                }
            }
            if (alternative != null && faster == null) rejectedForOpen.set(alternative)
            val response = faster ?: chain.proceed(request)
            val body = response.body
            val extent = response.mediaExtent(request, size, allowChunked = located != null) ?: return@add response
            if (faster == null && !prefetchEnabled.get()) return@add response
            val validator = RangeValidator.from(response)
            val allowPrefetch = prefetchEnabled.get() && (located != null || validator != null || response.request.url != original)
            if (!allowPrefetch && faster == null) return@add response
            // PCS downloads resolve each Range from the original ticket. The redirected URL may be tied to a range.
            val rangeOrigin = when {
                faster != null -> checkNotNull(preferredRequest)
                located != null -> request
                else -> response.request
            }
            val lengthKnown = response.code == 206 || body.contentLength() >= 0L
            val input = PlaybackResponseSource(upstream, prefetch, rangeOrigin, extent, validator, body.source(),
                if (allowPrefetch) connections else 0, prefetchEnabled, located, lengthKnown) {
                if (faster != null) rejectedForOpen.set(alternative)
            }.buffer()
            response.newBuilder().body(object : ResponseBody() {
                override fun contentType() = body.contentType()
                override fun contentLength() = if (lengthKnown) extent.end - extent.start else -1L
                override fun source() = input
            }).build()
        }
    }.build()
}

private fun Request.withDownloadSource(source: DownloadSource): Request =
    newBuilder().url(source.url).tag(DownloadSource::class.java, source).build()

private data class MediaExtent(val start: Long, val end: Long, val total: Long)

private fun Response.mediaExtent(request: Request, size: Long, allowChunked: Boolean): MediaExtent? {
    if (header("Content-Encoding")?.equals("identity", ignoreCase = true) == false) return null
    val type = body.contentType()?.subtype
    if (type == "json" || type == "html" || type?.endsWith("+json") == true) return null
    val requested = request.header("Range")
    val match = requested?.let(requestRange::matchEntire)
    if (requested != null && match == null) return null
    val start = match?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    val last = match?.groupValues?.get(2)?.toLongOrNull()?.coerceAtMost(size - 1) ?: (size - 1)
    if (start > last) return null
    val extent = MediaExtent(start, last + 1, size)
    val length = body.contentLength()
    return when {
        code == 200 && start == 0L && extent.end == size && (length == size || allowChunked && length == -1L) -> extent
        code == 206 && confirmsRange(extent) -> extent
        else -> null
    }
}

private fun Response.confirmsRange(extent: MediaExtent): Boolean {
    val range = header("Content-Range")?.let(responseRange::matchEntire)?.groupValues ?: return false
    val length = body.contentLength()
    return code == 206 && range[1].toLongOrNull() == extent.start && range[2].toLongOrNull() == extent.end - 1 &&
        range[3].toLongOrNull() == extent.total && (length == -1L || length == extent.end - extent.start) &&
        header("Content-Encoding")?.equals("identity", ignoreCase = true) != false
}

private data class RangeValidator(val header: String, val value: String) {
    fun matches(response: Response): Boolean = response.header(header)?.let { it == value } ?: true

    companion object {
        fun from(response: Response): RangeValidator? {
            val etag = response.header("ETag")?.takeIf { it.startsWith('"') && it.endsWith('"') }
            if (etag != null) return RangeValidator("ETag", etag)
            return response.header("Last-Modified")?.takeIf { response.headers.getDate("Last-Modified") != null }
                ?.let { RangeValidator("Last-Modified", it) }
        }
    }
}

private class PlaybackRangeRejected : IOException("播放分段与原文件不一致")

private class PlaybackResponseSource(
    private val upstream: Call.Factory,
    private val prefetch: Call.Factory,
    private val request: Request,
    private val extent: MediaExtent,
    private val validator: RangeValidator?,
    private var sequential: Source?,
    private val connections: Int,
    private val prefetchEnabled: AtomicBoolean,
    private val located: AtomicReference<DownloadSource?>?,
    private var lengthKnown: Boolean,
    private val onReadFailure: () -> Unit,
) : Source {
    private data class Chunk(val extent: MediaExtent, val origin: Request, val call: Call,
        val data: CompletableFuture<ByteArray>, val retried: Boolean)

    private val chunks = ArrayDeque<Chunk>()
    private var position = extent.start
    private var next = extent.start
    private var lastPrefetchOrigin: HttpUrl? = null
    private var rejectedLocatedOrigin: HttpUrl? = null

    override fun read(sink: Buffer, byteCount: Long): Long {
        if (byteCount == 0L) return 0L
        if (position == extent.end) return if (lengthKnown) -1L else sequential?.read(sink, byteCount) ?: -1L
        while (chunks.firstOrNull()?.let { position >= it.extent.end } == true) {
            chunks.removeFirst().call.cancel()
            fill()
        }
        val chunk = chunks.firstOrNull()
        if (chunk != null && position >= chunk.extent.start && (sequential == null || chunk.data.isDone)) {
            val bytes = readChunk(chunk)
            if (bytes != null) {
                // The ordinary response supplies the first bytes and remains active until a range is ready.
                sequential?.close()
                sequential = null
                lengthKnown = true
                val count = minOf(byteCount, chunk.extent.end - position).toInt()
                sink.write(bytes, (position - chunk.extent.start).toInt(), count)
                position += count
                return count.toLong()
            }
        }
        val boundary = chunks.firstOrNull()?.extent?.let { if (position < it.start) it.start else it.end } ?: extent.end
        return try {
            val input = sequential ?: resumeSequential().also { sequential = it }
            val count = input.read(sink, minOf(byteCount, boundary - position))
            if (count < 0 && lengthKnown) throw EOFException("原文件读取提前结束")
            if (count > 0) {
                position += count
                if (chunks.isEmpty()) startPrefetch()
            }
            count
        } catch (failure: IOException) {
            if (!Thread.currentThread().isInterrupted) onReadFailure()
            throw failure
        }
    }

    private fun startPrefetch() {
        if (!prefetchEnabled.get() || connections == 0) return
        val origin = rangeOrigin()
        if (origin.url == lastPrefetchOrigin) return
        lastPrefetchOrigin = origin.url
        next = maxOf(position, extent.start + minOf(CHUNK_BYTES, extent.end - extent.start))
        repeat(connections) { fill() }
    }

    private fun rangeOrigin(): Request = located?.get()?.takeUnless { it.url == rejectedLocatedOrigin }
        ?.let(request::withDownloadSource) ?: request

    private fun readChunk(first: Chunk): ByteArray? {
        var chunk = first
        while (true) {
            try {
                return chunk.data.await(if (located != null) 5 else null)
            } catch (failure: IOException) {
                if (Thread.currentThread().isInterrupted) {
                    cancelPrefetch()
                    throw failure
                }
                val alternative = located != null && chunk.origin.url != request.url
                val rejected = failure is PlaybackRangeRejected
                if (alternative && (rejected || chunk.retried)) rejectedLocatedOrigin = chunk.origin.url
                val retry = located != null && !chunk.retried && (alternative || !rejected)
                if (!retry) {
                    cancelPrefetch()
                    lastPrefetchOrigin = chunk.origin.url
                    if (located == null) prefetchEnabled.set(false)
                    return null
                }
                chunks.removeFirst().call.cancel()
                val origin = if (alternative && rejected) request else chunk.origin
                chunk = requestChunk(chunk.extent, origin, retried = true)
                chunks.addFirst(chunk)
                if (sequential != null) return null
            }
        }
    }

    private fun fill() {
        if (next >= extent.end || !prefetchEnabled.get()) return
        val part = MediaExtent(next, next + minOf(CHUNK_BYTES, extent.end - next), extent.total)
        next = part.end
        chunks.addLast(requestChunk(part, rangeOrigin(), retried = false))
    }

    private fun requestChunk(part: MediaExtent, origin: Request, retried: Boolean): Chunk {
        val call = prefetch.newCall(rangeRequest(part, bounded = true, origin = origin))
        val data = call.enqueueValue { response ->
            response.use {
                when (it.code) {
                    408, 500, 502, 503, 504 -> throw IOException("播放分段请求失败（HTTP ${it.code}）")
                }
                if (!it.confirmsRange(part) || validator?.matches(it) == false) throw PlaybackRangeRejected()
                val source = checkNotNull(it.body).source()
                val count = part.end - part.start
                val bytes = source.readByteArray(count)
                if (!source.exhausted()) throw IOException("播放分段长度有误")
                bytes
            }
        }
        return Chunk(part, origin, call, data, retried)
    }

    private fun resumeSequential(): Source {
        val remaining = extent.copy(start = position)
        val call = upstream.newCall(rangeRequest(remaining, bounded = extent.end < extent.total))
        val pending = call.enqueueValue(discard = Source::close) { response ->
            if (!response.confirmsRange(remaining) || validator?.matches(response) == false) {
                response.close()
                throw IOException("无法继续读取原文件")
            }
            response.body.source()
        }
        return try {
            pending.await()
        } catch (failure: IOException) {
            if (!pending.cancel(false)) {
                try {
                    pending.getNow(null)?.close()
                } catch (cleanup: Exception) {
                    failure.addSuppressed(cleanup)
                }
            }
            call.cancel()
            throw failure
        }
    }

    private fun rangeRequest(part: MediaExtent, bounded: Boolean, origin: Request = request): Request =
        origin.newBuilder().header("Accept-Encoding", "identity")
        .header("Range", "bytes=${part.start}-${if (bounded) (part.end - 1).toString() else ""}")
        .apply { validator?.let { header("If-Range", it.value) } }.build()

    private fun cancelPrefetch() {
        chunks.forEach { it.call.cancel() }
        chunks.clear()
    }

    override fun timeout(): Timeout = sequential?.timeout() ?: Timeout.NONE

    override fun close() {
        cancelPrefetch()
        sequential?.close()
        sequential = null
    }
}

private fun <T> Call.enqueueValue(discard: (T) -> Unit = {}, read: (Response) -> T): CompletableFuture<T> {
    val result = CompletableFuture<T>()
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { result.completeExceptionally(e) }
        override fun onResponse(call: Call, response: Response) {
            try {
                val value = read(response)
                if (!result.complete(value)) discard(value)
            } catch (e: Exception) {
                response.close()
                result.completeExceptionally(e)
            }
        }
    })
    return result
}

private fun <T> CompletableFuture<T>.await(timeoutSeconds: Long? = null): T = try {
    if (timeoutSeconds == null) get() else get(timeoutSeconds, TimeUnit.SECONDS)
} catch (e: TimeoutException) {
    throw IOException("等待播放分段超时", e)
} catch (e: InterruptedException) {
    Thread.currentThread().interrupt()
    throw InterruptedIOException().apply { initCause(e) }
} catch (e: ExecutionException) {
    throw (e.cause as? IOException ?: IOException(e.cause))
}
