package com.cloudnest.app.transfer

import com.cloudnest.app.data.BaiduApi
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.DriveSession
import com.cloudnest.app.data.walkDriveFolders
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.security.MessageDigest
import java.util.UUID

internal data class FolderEntry(val path: List<String>, val uri: String? = null, val size: Long = 0)

internal fun folderEntryPath(root: String, path: String): List<String> {
    val prefix = root.trimEnd('/') + "/"
    val clean = path.trimEnd('/')
    require(clean.startsWith(prefix)) { "文件夹列表返回了目录之外的项目" }
    return clean.removePrefix(prefix).split('/').map { part ->
        safeDownloadSubfolder(part).also { require(it.isNotBlank()) { "文件夹包含无效的名称" } }
    }
}

internal fun emptyFolderPaths(entries: List<FolderEntry>): List<List<String>> {
    val parents = entries.asSequence().filter { it.path.isNotEmpty() }.map { it.path.dropLast(1) }.toSet()
    return entries.filter { it.uri == null && it.path !in parents }.map(FolderEntry::path)
}

internal class FolderDownload(private val directory: File, private val media: DownloadMedia, private val publication: FolderPublication) {
    val bytes: Long get() = directory.listFiles().orEmpty().asSequence()
        .filter { it.extension == "part" || it.extension == "json" }.map { it.nameWithoutExtension }.distinct().sumOf { key ->
            val part = DownloadPart(directory, key, -1)
            if (part.cache.isFile) part.bytes else part.retainedBytes(media.length(downloadRecordUri(publication.file(key))))
        }

    fun clear() { directory.deleteRecursively() }

    suspend fun fetch(api: BaiduApi, session: DriveSession, spec: TransferSpec,
        progress: suspend (Long, Long) -> Unit,
    ): List<FolderEntry> {
        val entries = mutableListOf<Pair<DriveFile, List<String>>>()
        walkDriveFolders(listOf(spec.path), { path, page -> api.list(session, path, page, "name", false) }, parallelism = 3) {
            entries.add(it to folderEntryPath(spec.path, it.path))
        }
        val total = if (entries.any { (file, _) -> !file.directory && file.bytes < 0 }) -1L
            else entries.sumOf { (file, _) -> if (file.directory) 0 else file.bytes }
        val downloaded = mutableListOf(FolderEntry(emptyList()))
        var done = 0L
        for ((entry, path) in entries) {
            currentCoroutineContext().ensureActive()
            if (entry.directory) {
                downloaded.add(FolderEntry(path))
            } else {
                val key = MessageDigest.getInstance("SHA-256").digest("${entry.id}:${entry.path}".toByteArray())
                    .joinToString("") { "%02x".format(it) }
                val target = (listOf(spec.folderDirectory) + path.dropLast(1)).joinToString("/")
                val local = StoredDownload(directory, key, entry.bytes, publication.file(key), media, path.last(), target)
                val size = local.fetch(api, session, entry) { bytes, _ -> progress(done + bytes, total) }
                done += size
                progress(done, total)
                downloaded.add(FolderEntry(path, checkNotNull(local.uri).toString(), size))
            }
        }
        return downloaded
    }
}

// Record each MediaStore row before publishing it so a stopped worker can remove partial output.
internal class FolderPublication(private val directory: File) {
    private val completed = File(directory, "completed")
    val total: Long? get() = if (completed.exists()) completed.readText().toLong() else null

    fun file(key: String): File = File(directory, "file-$key.uri")

    fun record(uri: String) = writeDownloadRecord(File(directory, "${UUID.randomUUID()}.uri"), uri)

    fun complete(total: Long) = writeDownloadRecord(completed, total.toString())

    fun removeFiles(delete: (String) -> Boolean): Boolean = removeMatchingFiles(delete) { _, _ -> true }

    fun removeLegacyFiles(delete: (String) -> Boolean): Boolean =
        removeMatchingFiles(delete) { file, _ -> !file.name.startsWith("file-") }

    fun removeUnlistedFiles(uris: Set<String>, delete: (String) -> Boolean): Boolean =
        removeMatchingFiles(delete) { _, uri -> uri !in uris }

    private fun removeMatchingFiles(delete: (String) -> Boolean, include: (File, String) -> Boolean): Boolean {
        var removed = true
        for (entry in directory.listFiles().orEmpty().filter { it.extension == "uri" }) {
            val uri = entry.readText()
            if (include(entry, uri) && (!delete(uri) || !entry.delete())) removed = false
        }
        return removed
    }

    fun forget() { directory.deleteRecursively() }
}
