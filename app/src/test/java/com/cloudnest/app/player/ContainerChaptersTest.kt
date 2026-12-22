package com.cloudnest.app.player

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class ContainerChaptersTest {
    @Test
    fun readsMp4ChaptersAfterMediaDataWithoutFetchingThePayload() = runBlocking {
        val title = "片头".encodeToByteArray()
        val chapter = ByteBuffer.allocate(18 + title.size).putInt(1 shl 24).putInt(0).put(1)
            .putLong(48_000_000).put(title.size.toByte()).put(title).array()
        val mediaData = box("mdat", ByteArray(100_000))
        val data = mediaData + box("moov", box("udta", box("chpl", chapter)))
        val ranges = mutableListOf<Long>()
        val result = readContainerChapters(data.size.toLong()) { start, length ->
            ranges.add(start)
            data.copyOfRange(start.toInt(), start.toInt() + length)
        }
        assertEquals(listOf(PlaybackChapter(4800, "片头")), result)
        assertEquals(listOf(0L, mediaData.size.toLong()), ranges)
    }

    @Test
    fun readsMatroskaChapterTitleAndSkipsHiddenEntries() = runBlocking {
        val start = ebml("91", ByteBuffer.allocate(8).putLong(3_500_000_000L).array())
        val display = ebml("80", ebml("85", "开场".encodeToByteArray()))
        val visible = ebml("B6", start + display)
        val hidden = ebml("B6", start + ebml("98", byteArrayOf(1)))
        val chapters = ebml("1043A770", ebml("45B9", visible + hidden))
        val data = ebml("1A45DFA3", ByteArray(0)) + ebml("18538067", chapters)
        val result = readContainerChapters(data.size.toLong()) { offset, length ->
            data.copyOfRange(offset.toInt(), offset.toInt() + length)
        }
        assertEquals(listOf(PlaybackChapter(3500, "开场")), result)
    }

    @Test
    fun rejectsATruncatedBox() = runBlocking {
        val data = ByteBuffer.allocate(8).putInt(65536).put("moov".toByteArray()).array()
        assertTrue(readContainerChapters(data.size.toLong()) { _, _ -> data }.isEmpty())
    }

    private fun box(type: String, body: ByteArray): ByteArray =
        ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(type.toByteArray()).put(body).array()

    private fun ebml(id: String, body: ByteArray): ByteArray =
        id.chunked(2).map { it.toInt(16).toByte() }.toByteArray() + (0x80 or body.size).toByte() + body
}
