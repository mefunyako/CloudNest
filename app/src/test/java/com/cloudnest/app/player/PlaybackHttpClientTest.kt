package com.cloudnest.app.player

import com.cloudnest.app.data.DownloadSource
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class PlaybackHttpClientTest {
    private val block = 1024 * 1024
    private val media = ByteArray(5 * block + 19) { (it / 257 + it).toByte() }

    @Test
    fun startsWithTheOrdinaryRequestAndKeepsItWhenRangesAreRejected() {
        val requests = CopyOnWriteArrayList<String>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val range = request.getHeader("Range").orEmpty()
                    requests.add(range)
                    if (range.isNotEmpty()) return MockResponse().setResponseCode(416)
                    return full().throttleBody(256L * 1024, 15, TimeUnit.MILLISECONDS)
                }
            }
            val url = server.url("/original")
            val playback = playbackHttpClient(OkHttpClient(), url, media.size.toLong(), null, 4)
            playback.newCall(Request.Builder().url(url).build()).execute().use { response ->
                assertEquals(listOf(""), requests)
                assertArrayEquals(media, checkNotNull(response.body).bytes())
            }
            assertEquals(1, requests.count(String::isEmpty))
            assertTrue(requests.any { it.startsWith("bytes=$block-") })
        }
    }

    @Test
    fun resumesAtTheFirstUnreadByteWhenAReadyRangeWasUsedAndTheNextRangeFails() {
        val requests = CopyOnWriteArrayList<String>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val range = request.getHeader("Range").orEmpty()
                    requests.add(range)
                    if (range.isEmpty()) return full().throttleBody(256L * 1024, 150, TimeUnit.MILLISECONDS)
                    if (range == "bytes=${2 * block}-${3 * block - 1}") return MockResponse().setResponseCode(503)
                    assertEquals("\"movie\"", request.getHeader("If-Range"))
                    return partial(range)
                }
            }
            val url = server.url("/original")
            val playback = playbackHttpClient(OkHttpClient(), url, media.size.toLong(), null, 4)
            assertArrayEquals(media, playback.bytes(Request.Builder().url(url).build()))
            assertEquals(listOf("bytes=${2 * block}-"), requests.filter { it.endsWith('-') })
        }
    }

    @Test
    fun prefersALocatedFileButFallsBackWhenItIgnoresTheSeekRange() {
        val requestedPaths = CopyOnWriteArrayList<String>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    requestedPaths.add(path)
                    return if (path == "/located") full() else partial(checkNotNull(request.getHeader("Range")))
                }
            }
            val url = server.url("/original")
            val located = DownloadSource(server.url("/located"), located = true)
            val playback = playbackHttpClient(OkHttpClient(), url, media.size.toLong(), AtomicReference(located), 1)
            assertArrayEquals(media, playback.bytes(Request.Builder().url(url).build()))
            val start = block + 123
            val seek = Request.Builder().url(url).header("Range", "bytes=$start-").build()
            val tail = media.copyOfRange(start, media.size)
            assertArrayEquals(tail, playback.bytes(seek))
            assertArrayEquals(tail, playback.bytes(seek))
            assertEquals(listOf("/located", "/located", "/original", "/original"), requestedPaths)
        }
    }

    @Test
    fun anEarlyEndOfTheLocatedStreamLeavesTheOriginalAvailableForRetry() {
        MockWebServer().use { server ->
            val start = block + 123
            server.enqueue(MockResponse().setResponseCode(206)
                .setHeader("Content-Range", "bytes $start-${media.lastIndex}/${media.size}")
                .setChunkedBody(Buffer().write(media, start, block), 8192))
            server.enqueue(partial("bytes=$start-"))
            val url = server.url("/original")
            val playback = playbackHttpClient(OkHttpClient(), url, media.size.toLong(),
                AtomicReference(DownloadSource(server.url("/located"), located = true)), 1)
            val seek = Request.Builder().url(url).header("Range", "bytes=$start-").build()
            assertThrows(EOFException::class.java) { playback.bytes(seek) }
            assertArrayEquals(media.copyOfRange(start, media.size), playback.bytes(seek))
            assertEquals("/located", server.takeRequest().path)
            assertEquals("/original", server.takeRequest().path)
        }
    }

    @Test
    fun pcsRangesResolveTheirOwnRedirectsAndRetryATransientFailure() {
        val issuedRanges = CopyOnWriteArrayList<String>()
        val failedRange = "bytes=${2 * block}-${3 * block - 1}"
        val attempts = AtomicInteger()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val range = request.getHeader("Range").orEmpty()
                    if (request.path == "/pcs") {
                        issuedRanges.add(range)
                        val destination = server.url("/cdn").newBuilder().addQueryParameter("ticket", range).build()
                        return MockResponse().setResponseCode(302).setHeader("Location", destination)
                    }
                    if (request.requestUrl?.queryParameter("ticket") != range) return MockResponse().setResponseCode(403)
                    if (range == failedRange && attempts.incrementAndGet() == 1) return MockResponse().setResponseCode(503)
                    return if (range.isEmpty()) full().throttleBody(256L * 1024, 150, TimeUnit.MILLISECONDS) else partial(range)
                }
            }
            val url = server.url("/pcs")
            val playback = playbackHttpClient(OkHttpClient(), url, media.size.toLong(), AtomicReference(null), 4)
            assertArrayEquals(media, playback.bytes(Request.Builder().url(url).build()))
            assertEquals(2, attempts.get())
            assertEquals(listOf(""), issuedRanges.filter { it.isEmpty() || it.endsWith('-') })
        }
    }

    @Test
    fun latePcsLocationCanSpeedUpAnAlreadyOpenChunkedResponse() {
        val locatedRanges = CopyOnWriteArrayList<String>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val range = request.getHeader("Range").orEmpty()
                    if (request.path == "/located") {
                        locatedRanges.add(range)
                        return partial(range)
                    }
                    if (range.isNotEmpty()) return MockResponse().setResponseCode(416)
                    return MockResponse().setChunkedBody(Buffer().write(media), 8192)
                        .throttleBody(256L * 1024, 100, TimeUnit.MILLISECONDS)
                }
            }
            val url = server.url("/original")
            val located = AtomicReference<DownloadSource?>()
            val playback = playbackHttpClient(OkHttpClient(), url, media.size.toLong(), located, 4)
            playback.newCall(Request.Builder().url(url).build()).execute().use { response ->
                val body = checkNotNull(response.body)
                assertEquals(-1L, body.contentLength())
                val input = body.source()
                val prefix = block + 256 * 1024
                assertArrayEquals(media.copyOfRange(0, prefix), input.readByteArray(prefix.toLong()))
                located.set(DownloadSource(server.url("/located"), located = true))
                assertArrayEquals(media.copyOfRange(prefix, media.size), input.readByteArray())
            }
            assertTrue(locatedRanges.any { it.isNotEmpty() && !it.endsWith('-') })
        }
    }

    @Test
    fun aPcsTicketCanServeBoundedRangesAfterRefusingTheOpeningRequest() {
        val rangedTickets = AtomicInteger()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val range = request.getHeader("Range")
                    return if (request.path == "/located") {
                        if (range == null) MockResponse().setResponseCode(400) else {
                            rangedTickets.incrementAndGet()
                            partial(range)
                        }
                    } else if (range != null) MockResponse().setResponseCode(416)
                    else full().throttleBody(256L * 1024, 100, TimeUnit.MILLISECONDS)
                }
            }
            val url = server.url("/original")
            val located = AtomicReference<DownloadSource?>(DownloadSource(server.url("/located"), located = true))
            val playback = playbackHttpClient(OkHttpClient(), url, media.size.toLong(), located, 4)
            assertArrayEquals(media, playback.bytes(Request.Builder().url(url).build()))
            assertTrue(rangedTickets.get() > 0)
        }
    }

    @Test
    fun anUnconfirmedListingSizeDoesNotTruncateOrdinaryChunkedPlayback() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setChunkedBody(Buffer().write(media), 8192))
            repeat(4) { server.enqueue(MockResponse().setResponseCode(416)) }
            val url = server.url("/original")
            val playback = playbackHttpClient(OkHttpClient(), url, (media.size - 124).toLong(), AtomicReference(null), 4)
            assertArrayEquals(media, playback.bytes(Request.Builder().url(url).build()))
        }
    }

    private fun Call.Factory.bytes(request: Request): ByteArray = newCall(request).execute().use { response ->
        assertTrue(response.isSuccessful)
        checkNotNull(response.body).bytes()
    }

    private fun full() = MockResponse().setHeader("ETag", "\"movie\"").setBody(Buffer().write(media))

    private fun partial(range: String): MockResponse {
        val start = range.removePrefix("bytes=").substringBefore('-').toInt()
        val last = range.substringAfter('-').toIntOrNull() ?: media.lastIndex
        return MockResponse().setResponseCode(206).setHeader("ETag", "\"movie\"")
            .setHeader("Content-Range", "bytes $start-$last/${media.size}")
            .setBody(Buffer().write(media, start, last - start + 1))
    }
}
