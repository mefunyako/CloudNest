package com.cloudnest.app.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

private const val MIB = 1024 * 1024
private const val RAPID_SAMPLE_BYTES = 4096
private const val IO_BUFFER_BYTES = 128 * 1024
private val uploadBinary = "application/octet-stream".toMediaType()

internal fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 255) }

internal fun md5(bytes: ByteArray, length: Int = bytes.size): String = MessageDigest.getInstance("MD5").run {
    update(bytes, 0, length)
    digest().hex()
}

internal fun uploadBlockSize(size: Long): Int = when {
    size >= 32L * 1024 * MIB -> 64 * MIB
    size >= 8L * 1024 * MIB -> 16 * MIB
    else -> 4 * MIB
}

internal data class UploadChecksums(
    val size: Long,
    val blockSize: Int,
    val contentMd5: String,
    val sliceMd5: String,
    val blocks: List<String>,
) {
    val blockList get() = JSONArray(blocks).toString()
    fun offset(index: Int) = index.toLong() * blockSize
    fun length(index: Int) = minOf(blockSize.toLong(), size - offset(index)).toInt()

    companion object {
        suspend fun stage(input: InputStream, file: File, sizeHint: Long): UploadChecksums {
            val checksums = file.outputStream().use { output -> hash(input, sizeHint, output) }
            // Document providers can omit or misreport size. Only rehash if this
            // changes the block boundaries required by PCS.
            return if (checksums.blockSize == uploadBlockSize(checksums.size)) checksums else read(file)
        }

        suspend fun read(file: File): UploadChecksums {
            val size = file.length()
            val result = file.inputStream().use { hash(it, size, null) }
            if (result.size != size) throw IOException("读取本地文件时大小发生变化")
            return result
        }

        private suspend fun hash(input: InputStream, sizeHint: Long, output: OutputStream?): UploadChecksums {
            val blockSize = uploadBlockSize(sizeHint)
            val content = MessageDigest.getInstance("MD5")
            val slice = MessageDigest.getInstance("MD5")
            val block = MessageDigest.getInstance("MD5")
            val blocks = mutableListOf<String>()
            val buffer = ByteArray(IO_BUFFER_BYTES)
            var size = 0L
            var inBlock = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer, 0, minOf(buffer.size, blockSize - inBlock))
                if (count < 0) break
                output?.write(buffer, 0, count)
                if (size < 256 * 1024) slice.update(buffer, 0, minOf(count, 256 * 1024 - size.toInt()))
                content.update(buffer, 0, count)
                block.update(buffer, 0, count)
                size += count
                inBlock += count
                if (inBlock == blockSize) {
                    blocks.add(block.digest().hex())
                    inBlock = 0
                }
            }
            if (inBlock > 0 || size == 0L) blocks.add(block.digest().hex())
            return UploadChecksums(size, blockSize, content.digest().hex(), slice.digest().hex(), blocks)
        }
    }
}

internal data class UploadPlan(val path: String, val id: String, val parts: List<Int>) {
    companion object {
        // Both precreate endpoints use return_type 2 for a completed instant upload.
        fun from(reply: JSONObject, path: String, blockCount: Int): UploadPlan? {
            if (reply.optInt("return_type") == 2) return null
            val id = reply.optString("uploadid").takeUnless { it.isBlank() || it == "null" }
                ?: throw IOException("百度网盘未返回上传任务编号")
            val needed = reply.optJSONArray("block_list")
            val indices = when {
                needed == null -> (0 until blockCount).toList()
                needed.length() == 0 -> listOf(0) // Baidu uses an empty list in place of [0].
                else -> (0 until needed.length()).map { needed.optString(it).toIntOrNull() ?: -1 }.distinct()
            }
            if (indices.any { it !in 0 until blockCount }) throw IOException("百度网盘返回了无效的分片编号")
            val target = reply.optString("path").takeIf { it.startsWith('/') } ?: path
            return UploadPlan(target, id, indices)
        }
    }
}

internal fun pcsRapidSample(file: File, checksums: UploadChecksums, uk: Long, time: Long): Array<Pair<String, String>> {
    // BaiduPCS-Go derives the position of a 4 KiB sample from the netdisk UK, MD5 and timestamp.
    val seed = md5("$uk${checksums.contentMd5}$time".toByteArray()).take(8).toLong(16)
    val offset = seed % (checksums.size - RAPID_SAMPLE_BYTES + 1).coerceAtLeast(1)
    val sample = ByteArray(minOf(checksums.size, RAPID_SAMPLE_BYTES.toLong()).toInt())
    RandomAccessFile(file, "r").use { source ->
        source.seek(offset)
        source.readFully(sample)
    }
    return arrayOf("data_time" to time.toString(), "data_offset" to offset.toString(),
        "data_length" to sample.size.toString(), "data_content" to Base64.getEncoder().withoutPadding().encodeToString(sample))
}

internal fun uploadBlockBody(file: File, offset: Long, length: Int, onBytes: (Int) -> Unit = {}) = object : RequestBody() {
    // OkHttp and retryUploadPart may replay the same body.
    private var reported = 0

    override fun contentType() = uploadBinary
    override fun contentLength() = length.toLong()

    override fun writeTo(sink: BufferedSink) {
        RandomAccessFile(file, "r").use { source ->
            source.seek(offset)
            val buffer = ByteArray(IO_BUFFER_BYTES)
            var remaining = length
            while (remaining > 0) {
                val count = minOf(remaining, buffer.size)
                source.readFully(buffer, 0, count)
                sink.write(buffer, 0, count)
                remaining -= count
                val written = length - remaining
                if (written > reported) {
                    onBytes(written - reported)
                    reported = written
                }
            }
        }
    }
}

internal suspend fun uploadParts(parts: List<Int>, size: Long, send: suspend (Int) -> Unit) = coroutineScope {
    val workers = when {
        size < 8L * MIB -> 1
        size <= 500_000_000L -> 2
        else -> 3
    }
    val next = AtomicInteger()
    List(minOf(workers, parts.size)) {
        async {
            while (true) {
                val index = next.getAndIncrement()
                if (index >= parts.size) break
                send(parts[index])
            }
        }
    }.awaitAll()
    Unit
}

internal suspend fun <T> retryUploadPart(send: suspend () -> T): T {
    try {
        return send()
    } catch (e: IOException) {
        if (e is DriveError && e.code !in setOf("408", "500", "502", "503", "504")) throw e
        delay(750)
    }
    return send()
}
