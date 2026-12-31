package com.cloudnest.app.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.Base64

class BaiduUploadTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun stagingHashesActualBytesEvenWhenProviderSizeIsUnknownOrIncorrect() = runBlocking {
        val file = temp.newFile()
        val block = ByteArray(4 * 1024 * 1024) { (it % 251).toByte() }
        for ((bytes, hint) in listOf(ByteArray(0) to -1L, block to -1L,
            (block + byteArrayOf(1, 2, 3)) to 9L * 1024 * 1024 * 1024)) {
            val staged = UploadChecksums.stage(bytes.inputStream(), file, hint)
            assertArrayEquals(bytes, file.readBytes())
            assertEquals(bytes.size.toLong(), staged.size)
            assertEquals(md5(bytes), staged.contentMd5)
            assertEquals(md5(bytes, minOf(bytes.size, 256 * 1024)), staged.sliceMd5)
            assertEquals(block.size, staged.blockSize)
            assertEquals(if (bytes.size <= block.size) listOf(md5(bytes))
                else listOf(md5(block), md5(byteArrayOf(1, 2, 3))), staged.blocks)
        }
    }

    @Test
    fun replayedBodyReportsEachByteOnlyOnce() {
        val file = temp.newFile()
        val bytes = ByteArray(512 * 1024 + 1)
        file.writeBytes(bytes)
        val counts = mutableListOf<Int>()
        val body = uploadBlockBody(file, 0, bytes.size) { counts += it }
        repeat(2) { body.writeTo(Buffer()) }
        assertTrue(counts.size > 1)
        assertEquals(bytes.size, counts.sum())
    }

    @Test
    fun reportsPartialUploadButWaitsForServerBeforeCompletion() = runBlocking {
        val updates = mutableListOf<Long>()
        val reported = CompletableDeferred<Unit>()
        withTimeout(5_000) {
            transferWithProgress(10, 100, { done, _ ->
                updates += done
                if (done == 60L) reported.complete(Unit)
            }) { sent ->
                sent.addAndGet(50)
                reported.await()
                sent.addAndGet(40)
            }
        }
        assertEquals(listOf(10L, 60L), updates)
    }

    @Test
    fun twoBlocksCanUploadConcurrently() = runBlocking {
        val started = Channel<Int>(Channel.UNLIMITED)
        val release = CompletableDeferred<Unit>()
        withTimeout(5_000) {
            val job = launch {
                uploadParts(listOf(0, 1), 8L * 1024 * 1024) {
                    started.send(it)
                    release.await()
                }
            }
            assertEquals(setOf(0, 1), setOf(started.receive(), started.receive()))
            release.complete(Unit)
            job.join()
        }
    }

    @Test
    fun largeUploadProcessesOnlyRequestedPartsWithBoundedConcurrency() = runBlocking {
        withTimeout(5_000) {
            val started = Channel<Int>(Channel.UNLIMITED)
            val release = Channel<Unit>()
            val job = launch {
                uploadParts(listOf(4, 9, 2, 7), 600_000_000L) { index ->
                    started.send(index)
                    release.receive()
                }
            }
            assertEquals(setOf(4, 9, 2), List(3) { started.receive() }.toSet())
            assertEquals(null, started.tryReceive().getOrNull())
            release.send(Unit)
            assertEquals(7, started.receive())
            repeat(3) { release.send(Unit) }
            job.join()
        }
    }

    @Test
    fun plansOnlyMissingPartsAndRecognizesInstantUploadWithAnUploadId() {
        assertNull(UploadPlan.from(JSONObject("""{"return_type":2,"uploadid":"unused"}"""), "/a", 3))
        assertEquals(UploadPlan("/a (1)", "job", listOf(2, 0)), UploadPlan.from(
            JSONObject("""{"return_type":1,"uploadid":"job","path":"/a (1)","block_list":[2,0,2]}"""), "/a", 3))
        val emptyList = JSONObject("""{"uploadid":"job","block_list":[]}""")
        assertEquals(listOf(0), UploadPlan.from(emptyList, "/a", 1)?.parts)
        assertEquals(listOf(0, 1, 2), UploadPlan.from(JSONObject("""{"uploadid":"job"}"""), "/a", 3)?.parts)
        assertThrows(IOException::class.java) {
            UploadPlan.from(JSONObject("""{"uploadid":"job","block_list":[3]}"""), "/a", 3)
        }
    }

    @Test
    fun hashesTheWholeFileAndStreamsOnlyTheRequestedPart() = runBlocking {
        val file = temp.newFile()
        val first = ByteArray(4 * 1024 * 1024) { 5 }
        val tail = byteArrayOf(1, 2, 3)
        file.outputStream().use {
            it.write(first)
            it.write(tail)
        }
        val checksums = UploadChecksums.read(file)
        assertEquals(md5(first + tail), checksums.contentMd5)
        assertEquals(md5(first, 256 * 1024), checksums.sliceMd5)
        assertEquals(listOf(md5(first), md5(tail)), checksums.blocks)
        val request = uploadBlockBody(file, checksums.offset(1), checksums.length(1))
        val sink = Buffer()
        request.writeTo(sink)
        assertEquals(3L, request.contentLength())
        assertEquals(tail.toList(), sink.readByteArray().toList())
    }

    @Test
    fun pcsPrecreateUsesTheExpectedSampleAndBlockSize() = runBlocking {
        val file = temp.newFile()
        val bytes = ByteArray(5103) { (it % 251).toByte() }
        file.writeBytes(bytes)
        val checksums = UploadChecksums.read(file)
        val sample = pcsRapidSample(file, checksums, uk = 456, time = 1795694472).toMap()
        val offset = requireNotNull(sample["data_offset"]).toInt()
        assertEquals(396, offset)
        assertEquals("4096", sample["data_length"])
        assertEquals(bytes.copyOfRange(offset, offset + 4096).toList(), Base64.getDecoder().decode(sample["data_content"]).toList())
        assertEquals(16 * 1024 * 1024, uploadBlockSize(8L * 1024 * 1024 * 1024))
        assertEquals(64 * 1024 * 1024, uploadBlockSize(32L * 1024 * 1024 * 1024))
    }

    @Test
    fun emptyFilesStillHaveOneBlockAndAnEmptyPcsSample() = runBlocking {
        val file = temp.newFile()
        val checksums = UploadChecksums.read(file)
        assertEquals(listOf("d41d8cd98f00b204e9800998ecf8427e"), checksums.blocks)
        assertEquals(0, checksums.length(0))
        val sample = pcsRapidSample(file, checksums, uk = 456, time = 1795694472).toMap()
        assertEquals("0", sample["data_offset"])
        assertEquals("0", sample["data_length"])
        assertEquals("", sample["data_content"])
    }
}
