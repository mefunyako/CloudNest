package com.cloudnest.app.transfer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class DownloadPartTest {
    @get:Rule val temp = TemporaryFolder()
    private val original = ByteArray(32_768) { (it % 253).toByte() }

    @Test
    fun resumesAfterPauseAndProcessRestartWithValidatedRange() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val request = request(server)
            val dir = temp.newFolder()
            val offset = pause(server, dir, request)
            server.enqueue(response(206, original.copyOfRange(offset, original.size))
                .setHeader("ETag", "\"version-one\"")
                .setHeader("Content-Range", "bytes $offset-${original.lastIndex}/${original.size}"))

            var firstProgress = -1L
            val target = temp.newFile()
            val part = DownloadPart(dir, "task", original.size.toLong(), storageFor(target))
            part.migrateCache()
            assertEquals(offset.toLong(), target.length())
            val size = part.fetch(null, request) { done, _ -> if (firstProgress < 0) firstProgress = done }
            val resume = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("bytes=$offset-", resume.getHeader("Range"))
            assertEquals("\"version-one\"", resume.getHeader("If-Range"))
            assertEquals(offset.toLong(), firstProgress)
            assertArrayEquals(original, target.readBytes())
            assertTrue(!part.cache.exists())
            assertEquals(original.size.toLong(), size)
            assertEquals(size, part.fetch(null, { _, _, _ -> error("完整缓存在发布前可以直接复用") }) { _, _ -> })
        }
    }

    @Test
    fun safelyRestartsWhenServerSendsADifferentRangeOrWholeFile() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val request = request(server)
            val dir = temp.newFolder()
            val offset = pause(server, dir, request)
            val replacement = original.map { (255 - it).toByte() }.toByteArray()
            server.enqueue(response(206, replacement.copyOfRange(offset, replacement.size))
                .setHeader("ETag", "\"version-two\"")
                .setHeader("Content-Range", "bytes $offset-${replacement.lastIndex}/${replacement.size}"))
            server.enqueue(response(200, replacement).setHeader("ETag", "\"version-two\""))

            val part = DownloadPart(dir, "task", replacement.size.toLong())
            part.fetch(null, request) { _, _ -> }
            assertEquals("bytes=$offset-", requireNotNull(server.takeRequest(2, TimeUnit.SECONDS)).getHeader("Range"))
            assertNull(requireNotNull(server.takeRequest(2, TimeUnit.SECONDS)).getHeader("Range"))
            assertArrayEquals(replacement, part.cache.readBytes())

            val another = temp.newFolder()
            val secondOffset = pause(server, another, request)
            server.enqueue(response(200, replacement).setHeader("ETag", "\"version-two\""))
            val complete = DownloadPart(another, "task", replacement.size.toLong())
            complete.fetch(null, request) { _, _ -> }
            assertEquals("bytes=$secondOffset-", requireNotNull(server.takeRequest(2, TimeUnit.SECONDS)).getHeader("Range"))
            assertArrayEquals(replacement, complete.cache.readBytes())
        }
    }

    @Test
    fun sameBaiduVersionAllowsResumeWhenDownloadServerOmitsAnEtag() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val request = request(server)
            val dir = temp.newFolder()
            val version = "baidu-md5"
            val offset = pause(server, dir, request, version, etag = null)
            server.enqueue(response(206, original.copyOfRange(offset, original.size))
                .setHeader("Content-Range", "bytes $offset-${original.lastIndex}/${original.size}"))
            val part = DownloadPart(dir, "task", original.size.toLong())
            part.fetch(version, request) { _, _ -> }
            val resume = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("bytes=$offset-", resume.getHeader("Range"))
            assertNull(resume.getHeader("If-Range"))
            assertArrayEquals(original, part.cache.readBytes())
        }
    }

    @Test
    fun downloadsAndReassemblesWithEightOrSixteenSimultaneousRanges() = runBlocking {
        val content = largeFile()
        for (parallelism in listOf(8, 16)) {
            MockWebServer().use { server ->
                val started = CountDownLatch(parallelism)
                server.serveRanges(content) { range ->
                    if (range.first != range.last) {
                        started.countDown()
                        if (!started.await(5, TimeUnit.SECONDS)) return@serveRanges MockResponse().setResponseCode(503)
                    }
                    null
                }
                val target = temp.newFile()
                val part = DownloadPart(temp.newFolder(), "task", content.size.toLong(), storageFor(target))
                val size = part.fetchParallel(null, parallelism, request(server), rangeRequest(server)) { _, _ -> }
                assertEquals(0L, started.count)
                assertEquals(parallelism + 1, server.requestCount)
                assertEquals(content.size.toLong(), size)
                assertArrayEquals(content, target.readBytes())
                assertTrue(!part.cache.exists())
            }
        }
    }

    @Test
    fun slowProgressReportingDoesNotBlockNewRanges() = runBlocking {
        val content = largeFile(mebibytes = 9)
        val reporting = CompletableDeferred<Unit>()
        val lastRangeStarted = CompletableDeferred<Unit>()
        MockWebServer().use { server ->
            server.serveRanges(content)
            val part = DownloadPart(temp.newFolder(), "task", content.size.toLong())
            val requestRange = rangeRequest(server)
            withTimeout(5_000) {
                part.fetchParallel(null, 2, request(server), { range, validator, read ->
                    if (range.first > 0) reporting.await()
                    if (range.last == content.lastIndex.toLong()) lastRangeStarted.complete(Unit)
                    requestRange(range, validator, read)
                    if (range.first == 0L && range.last > 0) reporting.await()
                }) { done, total ->
                    if (done in 1L until total && reporting.complete(Unit)) lastRangeStarted.await()
                }
            }
            assertTrue(lastRangeStarted.isCompleted)
            assertArrayEquals(content, part.cache.readBytes())
        }
    }

    @Test
    fun startsNextRangeWhileFirstRangeIsStillWaiting() = runBlocking {
        val content = largeFile(mebibytes = 17)
        val nextRange = CountDownLatch(1)
        MockWebServer().use { server ->
            server.serveRanges(content) { range ->
                when {
                    range.first >= 16 * 1024 * 1024 -> nextRange.countDown()
                    range.first == 0 && range.last > 0 ->
                        if (!nextRange.await(5, TimeUnit.SECONDS)) return@serveRanges MockResponse().setResponseCode(509)
                }
                null
            }
            val part = DownloadPart(temp.newFolder(), "task", content.size.toLong())
            part.fetchParallel(null, 4, request(server), rangeRequest(server)) { _, _ -> }
            assertEquals(0L, nextRange.count)
            assertEquals(6, server.requestCount)
            assertArrayEquals(content, part.cache.readBytes())
        }
    }

    @Test
    fun largeDownloadStaysParallelWhenServerCapsRangesAtFourMiB() = runBlocking {
        val chunk = 4 * 1024 * 1024
        val start = 1024L * 1024 * 1024
        val total = start + 24L * chunk
        val dir = temp.newFolder()
        val part = DownloadPart(dir, "large", total)
        RandomAccessFile(part.cache, "rw").use { it.setLength(start) }
        File(dir, "large.json").writeText("""{"size":$total,"version":"one","committed":$start}""")
        val workers = CountDownLatch(8)
        val http = Request.Builder().url("https://example.org/download").build()
        val served = AtomicLong()
        withTimeout(15_000) {
            part.fetchParallel("one", pcsDownloadConnections(total),
                request = { _, _, _ -> error("unexpected sequential fallback") },
                rangeRequest = { range, _, read ->
                    val length = (range.last - range.first + 1).toInt()
                    if (length > 1) {
                        workers.countDown()
                        check(workers.await(5, TimeUnit.SECONDS))
                        check(range.first >= start)
                        served.addAndGet(length.toLong())
                    }
                    val end = minOf(range.last, range.first + chunk - 1)
                    val bytes = ByteArray((end - range.first + 1).toInt())
                    bytes[0] = ((range.first - start) / chunk).toByte()
                    Response.Builder().request(http).protocol(Protocol.HTTP_1_1).code(206).message("Partial Content")
                        .header("Content-Range", "bytes ${range.first}-$end/$total")
                        .body(bytes.toResponseBody()).build().use { read(it) }
                }) { _, _ -> }
        }
        assertEquals(total - start, served.get())
        assertEquals(total, part.cache.length())
        RandomAccessFile(part.cache, "r").use { file ->
            repeat(24) {
                file.seek(start + it.toLong() * chunk)
                assertEquals(it, file.read())
            }
        }
    }

    @Test
    fun rejectedRangeTriesAnotherServerBeforeSequentialFallback() = runBlocking {
        val content = largeFile()
        val chunk = content.size / 4
        val part = DownloadPart(temp.newFolder(), "task", content.size.toLong())
        MockWebServer().use { first ->
            MockWebServer().use { second ->
                first.serveRanges(content) { range ->
                    if (range.first == chunk) MockResponse().setResponseCode(403) else null
                }
                second.serveRanges(content)
                val primary = rangeRequest(first)
                val backup = rangeRequest(second)
                val firstBackupOffset = AtomicLong(Long.MAX_VALUE)
                val alternative: RangeRequest = { range, validator, read ->
                    if (range.last > 0) firstBackupOffset.accumulateAndGet(range.first, ::minOf)
                    backup(range, validator, read)
                }
                part.fetchParallel(null, 4, { _, _, _ -> error("unexpected sequential fallback") },
                    { range, validator, read ->
                        if (range.first == chunk.toLong()) withTimeout(5_000) {
                            while (part.bytes < chunk) delay(5)
                        }
                        primary(range, validator, read)
                    }, alternatives = listOf(alternative)) { _, _ -> }
                assertEquals(chunk.toLong(), firstBackupOffset.get())
                assertArrayEquals(content, part.cache.readBytes())
            }
        }
    }

    @Test
    fun missingHeadersUseFreshMetadataAndDiscardDifferentVersion() = runBlocking {
        val content = largeFile()
        val dir = temp.newFolder()
        val part = DownloadPart(dir, "task", content.size.toLong())
        File(dir, "task.json").writeText("""{"size":${content.size},"version":"old","committed":4096}""")
        part.cache.writeBytes(ByteArray(4096))
        MockWebServer().use { server ->
            server.serveRanges(content) { range -> rangeResponse(content, range).removeHeader("ETag") }
            part.fetchParallel(null, 4, { _, _, _ -> error("unexpected sequential fallback") },
                rangeRequest(server), lookupVersion = { "new" }) { _, _ -> }
            assertEquals(5, server.requestCount)
            assertArrayEquals(content, part.cache.readBytes())
        }
    }

    @Test
    fun adaptsChunkSizeWithinBounds() {
        val mib = 1024L * 1024
        assertEquals(4 * mib, nextDownloadChunkSize(4 * mib, 500))
        assertEquals(4 * mib, nextDownloadChunkSize(2 * mib, 500))
        assertEquals(4 * mib, nextDownloadChunkSize(4 * mib, 2_000))
        assertEquals(2 * mib, nextDownloadChunkSize(4 * mib, 5_000))
        assertEquals(mib, nextDownloadChunkSize(mib, 5_000))
    }

    @Test
    fun fastWorkerCanPassTwoBatchesWhileFirstRangeIsWaiting() = runBlocking {
        val content = largeFile(mebibytes = 25)
        val advanced = CompletableDeferred<Unit>()
        MockWebServer().use { server ->
            server.serveRanges(content)
            val part = DownloadPart(temp.newFolder(), "task", content.size.toLong())
            val request = rangeRequest(server)
            withTimeout(10_000) {
                part.fetchParallel(null, 2, request(server), { range, validator, read ->
                    if (range.first == 0L && range.last > 0) advanced.await()
                    if (range.first >= 16L * 1024 * 1024) advanced.complete(Unit)
                    request(range, validator, read)
                }) { _, _ -> }
            }
            assertTrue(advanced.isCompleted)
            assertArrayEquals(content, part.cache.readBytes())
        }
    }

    @Test
    fun retriesAConnectionDroppedMidRangeWithoutDoubleCountingProgress() = runBlocking {
        val content = largeFile()
        val disconnectedRange = AtomicInteger()
        val retryOffset = AtomicLong()
        val chunk = content.size / 4
        MockWebServer().use { server ->
            server.serveRanges(content) { range ->
                if (range.last == 2 * chunk - 1 && disconnectedRange.incrementAndGet() == 1) {
                    rangeResponse(content, range).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
                } else {
                    if (range.last == 2 * chunk - 1) retryOffset.set(range.first.toLong())
                    null
                }
            }
            val part = DownloadPart(temp.newFolder(), "task", content.size.toLong())
            var last = 0L
            part.fetchParallel(null, 4, request(server), rangeRequest(server)) { done, total ->
                assertTrue(done in last..total)
                last = done
            }
            assertEquals(content.size.toLong(), last)
            assertEquals(2, disconnectedRange.get())
            assertTrue(retryOffset.get() in (chunk + 1L) until 2L * chunk)
            assertEquals(6, server.requestCount)
            assertArrayEquals(content, part.cache.readBytes())
        }
    }

    @Test
    fun resumesSequentiallyFromTheConfirmedPrefixWhenRepeatedRangesFail() = runBlocking {
        val content = largeFile()
        val firstChunk = content.size / 4
        val failedRanges = AtomicInteger()
        val part = DownloadPart(temp.newFolder(), "task", content.size.toLong())
        MockWebServer().use { server ->
            server.serveRanges(content) { range ->
                if (range.first == firstChunk && range.last < content.lastIndex) {
                    failedRanges.incrementAndGet()
                    MockResponse().setResponseCode(503)
                } else null
            }
            val requests = rangeRequest(server)
            part.fetchParallel(null, 4, request(server), { range, validator, read ->
                if (range.first == firstChunk.toLong()) withTimeout(5_000) {
                    while (part.bytes < firstChunk) delay(10)
                }
                requests(range, validator, read)
            }) { _, _ -> }
            assertEquals(2, failedRanges.get())
            assertTrue(generateSequence { server.takeRequest(100, TimeUnit.MILLISECONDS) }
                .any { it.getHeader("Range") == "bytes=$firstChunk-" })
            assertArrayEquals(content, part.cache.readBytes())
        }
    }

    @Test
    fun rejectsAnIncorrectRangeAndFinishesThroughSequentialDownload() = runBlocking {
        val content = largeFile()
        MockWebServer().use { server ->
            server.serveRanges(content) { range ->
                if (range.first == 0 && range.last > 0) response(206, byteArrayOf(0))
                    .setHeader("Content-Range", "bytes 1-1/${content.size}") else null
            }
            val part = DownloadPart(temp.newFolder(), "task", content.size.toLong())
            part.fetchParallel(null, 8, request(server), rangeRequest(server)) { _, _ -> }
            assertArrayEquals(content, part.cache.readBytes())
            assertTrue(generateSequence { server.takeRequest(100, TimeUnit.MILLISECONDS) }.any { it.getHeader("Range") == null })
        }
    }

    @Test
    fun reopensAtTheConfirmedPrefixWhenParallelismChangesAfterPause() = runBlocking {
        val content = largeFile()
        val firstChunk = content.size.toLong() / 16
        MockWebServer().use { server ->
            server.serveRanges(content)
            val dir = temp.newFolder()
            val part = DownloadPart(dir, "task", content.size.toLong())
            val request = rangeRequest(server)
            try {
                part.fetchParallel(null, 16, request(server), { range, ifRange, read ->
                    if (range.first > 0) {
                        withTimeout(5_000) { while (part.bytes < firstChunk) delay(10) }
                        throw CancellationException("暂停")
                    }
                    request(range, ifRange, read)
                }) { _, _ -> }
                fail("并发下载应当暂停")
            } catch (_: CancellationException) {
                assertEquals(firstChunk, part.bytes)
            }
            var firstProgress = -1L
            val reopened = DownloadPart(dir, "task", content.size.toLong())
            reopened.fetchParallel(null, 8, request(server), request) { done, _ ->
                if (firstProgress < 0) firstProgress = done
            }
            assertEquals(firstChunk, firstProgress)
            assertArrayEquals(content, reopened.cache.readBytes())
        }
    }

    private fun largeFile(mebibytes: Int = 4) = ByteArray(mebibytes * 1024 * 1024) { (it % 253).toByte() }

    private fun storageFor(target: File) = DownloadStorage(target::length) {
        val output = RandomAccessFile(target, "rw")
        DownloadOutput(output.channel, output.fd, output)
    }

    private fun MockWebServer.serveRanges(content: ByteArray,
        whole: () -> MockResponse = { response(200, content).setHeader("ETag", "\"file\"") },
        override: (IntRange) -> MockResponse? = { null },
    ) {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val header = request.getHeader("Range")?.removePrefix("bytes=")
                    ?: return whole()
                val start = header.substringBefore('-').toInt()
                val end = header.substringAfter('-').ifEmpty { content.lastIndex.toString() }.toInt()
                return override(start..end) ?: rangeResponse(content, start..end)
            }
        }
        start()
    }

    private fun rangeResponse(content: ByteArray, range: IntRange) =
        response(206, content.copyOfRange(range.first, range.last + 1))
            .setHeader("Content-Range", "bytes ${range.first}-${range.last}/${content.size}")
            .setHeader("ETag", "\"file\"")

    private fun rangeRequest(server: MockWebServer): RangeRequest {
        val client = OkHttpClient()
        return { range, ifRange, read ->
            val request = Request.Builder().url(server.url("/download"))
                .header("Range", "bytes=${range.first}-${range.last}").apply {
                    ifRange?.let { header("If-Range", it) }
                }.build()
            client.newCall(request).execute().use { read(it) }
        }
    }

    private suspend fun pause(server: MockWebServer, dir: File, request: DownloadRequest,
        version: String? = null, etag: String? = "\"version-one\""): Int {
        val initial = response(200, original).throttleBody(1024, 40, TimeUnit.MILLISECONDS)
        etag?.let { initial.setHeader("ETag", it) }
        server.enqueue(initial)
        val part = DownloadPart(dir, "task", original.size.toLong())
        try {
            part.fetch(version, request) { done, _ -> if (done > 0) throw CancellationException("暂停") }
            fail("下载应当在收到部分数据后暂停")
        } catch (_: CancellationException) {
            assertNull(requireNotNull(server.takeRequest(2, TimeUnit.SECONDS)).getHeader("Range"))
            assertTrue(part.bytes in 1L until original.size.toLong())
        }
        return part.bytes.toInt()
    }

    private fun response(code: Int, content: ByteArray) = MockResponse().setResponseCode(code).setBody(Buffer().write(content))

    private fun request(server: MockWebServer): DownloadRequest {
        val client = OkHttpClient()
        return { offset, ifRange, read ->
            val request = Request.Builder().url(server.url("/download")).apply {
                if (offset > 0) {
                    header("Range", "bytes=$offset-")
                    ifRange?.let { header("If-Range", it) }
                }
            }.build()
            client.newCall(request).execute().use { read(it) }
        }
    }
}
