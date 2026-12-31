package com.cloudnest.app.transfer

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.AtomicFile
import androidx.core.net.toUri
import com.cloudnest.app.data.BaiduApi
import com.cloudnest.app.data.DriveError
import com.cloudnest.app.data.DriveSession
import com.cloudnest.app.data.childPath
import com.cloudnest.app.data.parentPath
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID

internal class FolderUpload(private val journal: File) {
    private data class Entry(val id: String, val path: String, val directory: Boolean, val size: Long, val modified: Long) {
        val revision get() = "$size:$modified:$id"
    }

    private suspend fun entries(resolver: ContentResolver, tree: Uri, path: String): List<Entry> {
        val root = Entry(DocumentsContract.getDocumentId(tree.uploadDocumentUri()), path, true, 0, 0)
        val result = mutableListOf(root)
        val folders = ArrayDeque(listOf(root))
        val seenFolders = hashSetOf(root.id)
        val seenPaths = hashSetOf(root.path)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
        while (folders.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val parent = folders.removeFirst()
            val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent.id)
            val cursor = resolver.query(uri, columns, null, null, null) ?: throw IOException("无法读取文件夹内容")
            cursor.use {
                while (it.moveToNext()) {
                    currentCoroutineContext().ensureActive()
                    val id = it.getString(0)
                    val name = it.getString(1) ?: throw IOException("无法读取文件名")
                    val directory = it.getString(2) == Document.MIME_TYPE_DIR
                    val target = childPath(parent.path, name)
                    if (!seenPaths.add(target)) throw IOException("文件夹中存在同名项目：$name")
                    val entry = Entry(id, target, directory, if (it.isNull(3)) -1 else it.getLong(3), it.getLong(4))
                    if (directory) {
                        if (!seenFolders.add(id)) throw IOException("无法读取重复链接的文件夹：$name")
                        folders.addLast(entry)
                    }
                    result += entry
                }
            }
        }
        return result
    }

    private suspend fun createFolder(api: BaiduApi, session: DriveSession, path: String): Boolean {
        try {
            api.mkdir(session, path)
            return true
        } catch (e: DriveError) {
            if (e.code !in setOf("31061", "-8", "-30")) throw e
            var page = 1
            do {
                val result = api.list(session, parentPath(path), page++, "name", false)
                val match = result.files.firstOrNull { it.path == path }
                if (match?.directory == true) return false
                if (match != null) throw e
            } while (result.more)
            throw e
        }
    }

    suspend fun upload(resolver: ContentResolver, api: BaiduApi, session: DriveSession, spec: TransferSpec,
        send: suspend (Uri, String, Long, suspend (Long, Long) -> Unit) -> Long,
        progress: suspend (Long, Long) -> Unit,
    ): Long {
        val tree = spec.source.toUri()
        val plan = entries(resolver, tree, spec.path)
        val total = if (plan.any { !it.directory && it.size < 0 }) -1L else plan.filterNot(Entry::directory).sumOf(Entry::size)
        val newFolders = hashSetOf<String>()
        var done = 0L
        for (entry in plan) {
            currentCoroutineContext().ensureActive()
            if (entry.directory) {
                if (createFolder(api, session, entry.path)) newFolders.add(entry.path)
            } else {
                val checkpoint = AtomicFile(File(journal, UUID.nameUUIDFromBytes(entry.path.encodeToByteArray()).toString()))
                val previous = try {
                    JSONObject(checkpoint.readFully().decodeToString())
                } catch (_: FileNotFoundException) {
                    null
                }
                done += if (parentPath(entry.path) !in newFolders && previous?.optString("path") == entry.path &&
                    previous.optString("revision") == entry.revision) {
                    previous.getLong("bytes")
                } else {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, entry.id)
                    val bytes = send(uri, entry.path, entry.size) { partial, _ -> progress(done + partial, total) }
                    currentCoroutineContext().ensureActive()
                    val record = JSONObject().put("path", entry.path).put("revision", entry.revision).put("bytes", bytes)
                    val stream = checkpoint.startWrite()
                    try {
                        stream.write(record.toString().encodeToByteArray())
                        checkpoint.finishWrite(stream)
                    } catch (e: Exception) {
                        checkpoint.failWrite(stream)
                        throw e
                    }
                    bytes
                }
                progress(done, total)
            }
        }
        return done
    }
}
