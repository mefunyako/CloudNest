package com.cloudnest.app.transfer

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.net.toUri
import com.cloudnest.app.data.BaiduApi
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.DriveSession
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

internal class DownloadMedia(private val resolver: ContentResolver) {
    fun insert(name: String, directory: String): Uri {
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, directory)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        return resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("无法创建下载文件")
    }

    @Suppress("DEPRECATION")
    fun pending(uri: Uri): Boolean? {
        val columns = arrayOf(MediaStore.Downloads.IS_PENDING)
        val result = if (Build.VERSION.SDK_INT >= 30) {
            val args = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE) }
            resolver.query(uri, columns, args, null)
        } else resolver.query(MediaStore.setIncludePending(uri), columns, null, null, null)
        return (result ?: throw IOException("无法查询下载文件")).use {
            if (it.moveToFirst()) it.getInt(0) != 0 else null
        }
    }

    fun length(uri: Uri?): Long {
        if (uri == null) return -1L
        return try {
            resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
        } catch (_: FileNotFoundException) {
            -1L
        }
    }

    fun open(uri: Uri): DownloadOutput {
        val fd = resolver.openFileDescriptor(uri, "rw") ?: throw IOException("无法写入下载目录")
        val stream = ParcelFileDescriptor.AutoCloseOutputStream(fd)
        return DownloadOutput(stream.channel, stream.fd, stream)
    }

    fun publish(uri: Uri): Uri {
        val pending = pending(uri) ?: throw IOException("下载文件已不存在")
        if (pending && resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null) <= 0) {
            throw IOException("无法保存已下载文件")
        }
        return uri
    }

    fun delete(value: String): Boolean = runCatching {
        val uri = value.toUri()
        require(uri.scheme == "content" && uri.authority == MediaStore.AUTHORITY)
        resolver.delete(uri, null, null) > 0 || pending(uri) == null
    }.getOrDefault(false)
}

internal class StoredDownload(
    directory: File, id: String, size: Long, private val record: File,
    private val media: DownloadMedia, private val name: String, private val destination: String,
) {
    private val part = DownloadPart(directory, id, size, DownloadStorage({ media.length(uri) }, { media.open(prepare()) }))
    val uri: Uri? get() = downloadRecordUri(record)
    val published: Uri? get() = uri?.takeIf { media.pending(it) == false }
    val bytes: Long get() = part.bytes

    suspend fun fetch(api: BaiduApi, session: DriveSession, file: DriveFile, progress: suspend (Long, Long) -> Unit): Long {
        if (published != null) return bytes
        part.migrateCache()
        return part.fetch(api, session, file, progress)
    }

    fun clearCache() = part.clear()

    fun forgetRecord() { record.delete() }

    fun discard() {
        val current = uri
        if (current != null && media.pending(current) == true && !media.delete(current.toString())) {
            throw IOException("无法清除未完成的下载文件")
        }
        forgetRecord()
        clearCache()
    }

    private fun prepare(): Uri {
        uri?.takeIf { media.pending(it) == true }?.let { return it }
        val target = media.insert(name, destination)
        try {
            writeDownloadRecord(record, target.toString())
        } catch (error: Exception) {
            media.delete(target.toString())
            throw error
        }
        return target
    }
}

internal fun downloadRecordUri(record: File): Uri? = if (record.isFile) record.readText().toUri() else null

internal fun writeDownloadRecord(file: File, value: String) {
    val directory = requireNotNull(file.parentFile)
    if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException("无法保存下载记录")
    val draft = File(directory, "${file.name}.tmp")
    try {
        FileOutputStream(draft).use { output ->
            output.write(value.toByteArray())
            output.fd.sync()
        }
        Files.move(draft.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        draft.delete()
    }
}
