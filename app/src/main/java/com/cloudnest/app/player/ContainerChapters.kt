package com.cloudnest.app.player

import java.nio.ByteBuffer

private const val MAX_CHAPTER_BYTES = 128 * 1024
private const val MATROSKA_SEGMENT = 0x18538067L
private const val MATROSKA_CHAPTERS = 0x1043A770L

/** Reads the container indices and chapter table without downloading the video payload. */
internal suspend fun readContainerChapters(size: Long, fetch: suspend (Long, Int) -> ByteArray): List<PlaybackChapter> {
    val reader = ChapterReader(size, fetch)
    val signature = reader.bytes(0, 4) ?: return emptyList()
    return if (ByteBuffer.wrap(signature).int == 0x1A45DFA3) reader.matroskaChapters() else reader.mp4Chapters()
}

private class ChapterReader(val size: Long, val fetch: suspend (Long, Int) -> ByteArray) {
    private var start = -1L
    private var cache = ByteArray(0)
    private var requests = 0
    private var elements = 0

    suspend fun bytes(position: Long, length: Int): ByteArray? {
        if (position < 0 || length < 0 || length > MAX_CHAPTER_BYTES || position > size - length) return null
        if (position < start || position - start > cache.size - length) {
            if (requests++ >= 20) return null
            start = position
            cache = fetch(position, minOf(maxOf(8192, length).toLong(), size - position).toInt())
        }
        if (position - start > cache.size - length) return null
        val index = (position - start).toInt()
        return cache.copyOfRange(index, index + length)
    }

    private data class Box(val body: Long, val end: Long)

    private suspend fun box(start: Long, end: Long, name: String): Box? {
        var cursor = start
        while (cursor <= end - 8 && elements++ < 12000) {
            val header = ByteBuffer.wrap(bytes(cursor, 8) ?: return null)
            val length = header.int.toLong() and 0xFFFFFFFFL
            val type = header.array().copyOfRange(4, 8).toString(Charsets.US_ASCII)
            val headerSize = if (length == 1L) 16 else 8
            val size = when (length) {
                0L -> end - cursor
                1L -> ByteBuffer.wrap(bytes(cursor + 8, 8) ?: return null).long
                else -> length
            }
            if (size < headerSize || size > end - cursor) return null
            if (type == name) return Box(cursor + headerSize, cursor + size)
            cursor += size
        }
        return null
    }

    suspend fun mp4Chapters(): List<PlaybackChapter> {
        val movie = box(0, size, "moov") ?: return emptyList()
        val user = box(movie.body, movie.end, "udta")
        val chapters = user?.let { box(it.body, it.end, "chpl") } ?: box(movie.body, movie.end, "chpl") ?: return emptyList()
        val length = chapters.end - chapters.body
        if (length !in 5L..MAX_CHAPTER_BYTES.toLong()) return emptyList()
        val data = ByteBuffer.wrap(bytes(chapters.body, length.toInt()) ?: return emptyList())
        val version = data.int ushr 24
        when (version) {
            0 -> Unit
            1 -> if (data.remaining() >= 5) data.int else return emptyList()
            else -> return emptyList()
        }
        val count = data.get().toInt() and 255
        return buildList {
            repeat(count) {
                if (data.remaining() < 9) return@buildList
                val start = data.long
                val titleLength = data.get().toInt() and 255
                if (titleLength > data.remaining()) return@buildList
                val title = ByteArray(titleLength).also(data::get).decodeToString().takeIf(String::isNotBlank)
                if (start >= 0) add(PlaybackChapter(start / 10_000, title))
            }
        }
    }

    private data class Element(val id: Long, val body: Long, val end: Long, val unknownSize: Boolean)
    private data class VInt(val value: Long, val size: Int)

    private fun variable(data: ByteArray, offset: Int, keepMarker: Boolean): VInt? {
        val first = data.getOrNull(offset)?.toInt()?.and(255) ?: return null
        if (first == 0) return null
        val length = Integer.numberOfLeadingZeros(first) - 23
        if (offset + length > data.size || (keepMarker && length > 4)) return null
        var value = (if (keepMarker) first else first and (0xFF shr length)).toLong()
        for (index in 1 until length) value = (value shl 8) or (data[offset + index].toLong() and 255)
        return VInt(value, length)
    }

    private suspend fun element(position: Long, end: Long): Element? {
        if (position >= end || elements++ >= 12000) return null
        val header = bytes(position, minOf(12L, end - position).toInt()) ?: return null
        val id = variable(header, 0, true) ?: return null
        val length = variable(header, id.size, false) ?: return null
        val data = position + id.size + length.size
        val unknown = length.value == (1L shl (length.size * 7)) - 1
        if (!unknown && length.value > end - data) return null
        return Element(id.value, data, if (unknown) end else data + length.value, unknown)
    }

    private suspend fun child(start: Long, end: Long, id: Long): Element? {
        var cursor = start
        while (cursor < end) {
            val field = element(cursor, end) ?: return null
            if (field.id == id) return field
            if (field.unknownSize) return null
            cursor = field.end
        }
        return null
    }

    private suspend fun fields(parent: Element, id: Long): List<Element> {
        val values = mutableListOf<Element>()
        var cursor = parent.body
        while (cursor < parent.end) {
            val field = element(cursor, parent.end) ?: break
            if (field.unknownSize) break
            if (field.id == id) values.add(field)
            cursor = field.end
        }
        return values
    }

    private suspend fun number(field: Element?): Long? {
        if (field == null || field.end - field.body !in 1L..8L) return null
        val data = bytes(field.body, (field.end - field.body).toInt()) ?: return null
        return data.fold(0L) { value, byte -> (value shl 8) or (byte.toLong() and 255) }
    }

    suspend fun matroskaChapters(): List<PlaybackChapter> {
        val segment = child(0, size, MATROSKA_SEGMENT) ?: return emptyList()
        var table: Element? = null
        val index = child(segment.body, segment.end, 0x114D9B74)
        if (index != null) for (seek in fields(index, 0x4DBB)) {
            if (number(child(seek.body, seek.end, 0x53AB)) != MATROSKA_CHAPTERS) continue
            val position = number(child(seek.body, seek.end, 0x53AC)) ?: continue
            if (position in 0 until segment.end - segment.body) {
                table = element(segment.body + position, segment.end)?.takeIf { it.id == MATROSKA_CHAPTERS }
            }
            if (table != null) break
        }
        val chapters = table ?: child(segment.body, segment.end, MATROSKA_CHAPTERS) ?: return emptyList()
        if (chapters.unknownSize || chapters.end - chapters.body > MAX_CHAPTER_BYTES) return emptyList()
        val editions = fields(chapters, 0x45B9)
        val edition = editions.firstOrNull { number(child(it.body, it.end, 0x45DB)) == 1L }
            ?: editions.firstOrNull() ?: return emptyList()
        return buildList {
            for (atom in fields(edition, 0xB6)) {
                if (number(child(atom.body, atom.end, 0x98)) == 1L || number(child(atom.body, atom.end, 0x4598)) == 0L) continue
                val start = number(child(atom.body, atom.end, 0x91))?.takeIf { it >= 0 } ?: continue
                val display = child(atom.body, atom.end, 0x80)
                val titleField = display?.let { child(it.body, it.end, 0x85) }
                val title = titleField?.let {
                    bytes(it.body, (it.end - it.body).toInt())?.decodeToString()?.takeIf(String::isNotBlank)
                }
                add(PlaybackChapter(start / 1_000_000, title))
            }
        }
    }
}
