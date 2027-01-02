package com.cloudnest.app.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

enum class FileKind { Folder, Video, Audio, Image, Document, Other }

internal fun fileKind(name: String, directory: Boolean = false): FileKind =
    if (directory) FileKind.Folder else when (name.substringAfterLast('.', "").lowercase()) {
        "mp4", "mkv", "webm", "mov", "m4v", "avi", "flv", "ts", "m3u8", "3gp", "wmv", "rmvb" -> FileKind.Video
        "mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "wma", "ape" -> FileKind.Audio
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "avif" -> FileKind.Image
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "epub", "csv" -> FileKind.Document
        else -> FileKind.Other
    }

data class DriveFile(
    val id: Long,
    val path: String,
    val name: String,
    val directory: Boolean,
    val bytes: Long,
    val modified: Long,
    val thumbnail: String?,
    val storedAt: Long = 0,
    val alternateThumbnails: List<String> = emptyList(),
    val md5: String? = null,
    val hasKnownSize: Boolean = true,
) {
    val kind: FileKind = fileKind(name, directory)
    internal val thumbnailUrls: List<String> get() = listOfNotNull(thumbnail) + alternateThumbnails

    companion object {
        fun from(json: JSONObject): DriveFile {
            val path = json.optString("path")
            val thumbnails = baiduThumbnailUrls(json)
            val size = json.optString("size").toLongOrNull()?.takeIf { it >= 0 }
            return DriveFile(
                json.optString("fs_id").toLongOrNull() ?: json.optString("fsid").toLongOrNull() ?: 0L, path,
                json.optString("server_filename").ifBlank {
                    json.optString("filename").ifBlank { path.substringAfterLast('/') }
                },
                json.optInt("isdir") == 1 || json.optBoolean("isdir"),
                size ?: 0L, json.optLong("server_mtime", json.optLong("mtime")),
                thumbnails.firstOrNull(),
                json.optLong("server_ctime").takeIf { it > 0 } ?: json.optLong("ctime"),
                thumbnails.drop(1),
                json.optString("md5").takeIf { fileMd5Pattern.matches(it) && it.any { digit -> digit != '0' } },
                size != null,
            )
        }
    }
}

private val fileMd5Pattern = Regex("[0-9a-fA-F]{32}")

internal fun baiduThumbnailUrls(json: JSONObject): List<String> {
    if (!json.has("thumbs") && !json.has("thumb") && !json.has("thumbnail")) return emptyList()
    return buildList {
        val thumbs = json.opt("thumbs")
        when (thumbs) {
            is JSONObject -> {
                add(thumbs.optString("url2"))
                add(thumbs.optString("url1"))
                add(thumbs.optString("url3"))
            }
            is JSONArray -> repeat(thumbs.length()) { add(thumbs.optString(it)) }
        }
        add(json.optString("thumb"))
        add(json.optString("thumbnail"))
        if (thumbs is String) add(thumbs)
    }.mapNotNull { if (it.isBlank()) null else baiduThumbnailUrl(it)?.toString() }.distinct()
}

data class DrivePage(val files: List<DriveFile>, val more: Boolean)

internal data class DriveTotals(val bytes: Long, val files: Long, val folders: Long, val hasKnownSize: Boolean = true)

/** An incomplete or overflowing sum cannot be used as a storage estimate. */
internal inline fun <T> Iterable<T>.knownTotalBytes(sizeOf: (T) -> Long?): Long? {
    var total = 0L
    var any = false
    for (item in this) {
        val size = sizeOf(item) ?: return null
        if (size < 0 || size > Long.MAX_VALUE - total) return null
        total += size
        any = true
    }
    return if (any) total else null
}

internal fun driveSelectionRoots(selection: List<DriveFile>): List<DriveFile> {
    val folders = selection.mapNotNullTo(hashSetOf()) { if (it.directory) it.path else null }
    val distinct = selection.distinctBy(DriveFile::path)
    if (folders.isEmpty()) return distinct
    return distinct.filterNot { file ->
        var path = file.path
        while (path != "/") {
            path = parentPath(path)
            if (path in folders) return@filterNot true
        }
        false
    }
}

internal suspend fun walkDriveFolders(folders: List<String>, list: suspend (String, Int) -> DrivePage,
    parallelism: Int = 1, onPage: () -> Unit = {},
    visit: (DriveFile) -> Unit,
) = coroutineScope {
    require(parallelism > 0)
    val pending = ArrayDeque(folders.distinct().map { it to 1 })
    val seen = folders.toHashSet()
    while (pending.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        val requests = List(minOf(parallelism, pending.size)) { pending.removeLast() }
        val results = if (requests.size == 1) {
            val (folder, page) = requests.single()
            listOf(list(folder, page))
        } else requests.map { (folder, page) -> async { list(folder, page) } }.awaitAll()
        for ((index, result) in results.withIndex()) {
            val before = seen.size
            for (entry in result.files) {
                if (!seen.add(entry.path)) continue
                if (entry.directory) pending.addLast(entry.path to 1)
                visit(entry)
            }
            if (result.more) {
                if (seen.size == before) throw IOException("文件夹列表未能完整加载，请重试")
                val (folder, page) = requests[index]
                pending.addLast(folder to page + 1)
            }
            onPage()
        }
    }
}

internal suspend fun summarizeDriveFiles(selection: List<DriveFile>, parallelism: Int = 1,
    onProgress: (DriveTotals) -> Unit = {}, list: suspend (String, Int) -> DrivePage,
): DriveTotals {
    val roots = driveSelectionRoots(selection)
    val rootFiles = roots.filterNot(DriveFile::directory)
    var bytes = rootFiles.sumOf { it.bytes }
    var files = rootFiles.size.toLong()
    var folders = 0L
    var hasKnownSize = rootFiles.all(DriveFile::hasKnownSize)
    walkDriveFolders(roots.filter(DriveFile::directory).map(DriveFile::path), list, parallelism,
        onPage = { onProgress(DriveTotals(bytes, files, folders, hasKnownSize)) }) { entry ->
        if (entry.directory) folders++
        else {
            files++
            bytes += entry.bytes
            hasKnownSize = hasKnownSize && entry.hasKnownSize
        }
    }
    return DriveTotals(bytes, files, folders, hasKnownSize)
}

private val svipRecycleRetentionDays = listOf(30, 35, 40, 45, 60, 75, 90, 100, 120, 180)

data class DriveProfile(val id: Long, val name: String, val avatar: String?, val vip: Int?, val vipLevel: Int? = null) {
    internal val membershipLabel: String? get() = when (vip) {
        1 -> "VIP${vipLevel?.takeIf { it > 0 } ?: ""}"
        2 -> "SVIP${vipLevel?.takeIf { it > 0 } ?: ""}"
        else -> null
    }

    internal val recycleRetentionDays: Int? get() = when (vip) {
        0 -> 10
        1 -> 15
        2 -> vipLevel?.takeIf { it in 1..svipRecycleRetentionDays.size }?.let { svipRecycleRetentionDays[it - 1] }
        else -> null
    }

    internal fun retainingVipLevel(previous: DriveProfile?): DriveProfile =
        if (vipLevel == null && (vip == 1 || vip == 2) && previous?.id == id && id > 0 && previous.vip == vip) {
            copy(vipLevel = previous.vipLevel)
        } else this
}
data class DriveQuota(val used: Long, val total: Long) {
    companion object {
        internal fun from(json: JSONObject): DriveQuota {
            val data = json.optJSONObject("data") ?: json
            val used = data.optLong("used", -1)
            val total = data.optLong("total", -1).takeIf { it > 0 } ?: data.optLong("quota", -1)
            if (used < 0 || total <= 0) throw IOException("百度网盘未返回可用的空间数据")
            return DriveQuota(used, total)
        }
    }
}

data class DriveSession(val id: String, val cookie: String)

data class ShareLink(val url: HttpUrl, val slug: String, val code: String) {
    private val pathSlug = if (url.pathSegments.firstOrNull() == "s") slug else "1$slug"
    val shortCode: String = pathSlug.removePrefix("1")
    internal val displayUrl = "https://pan.baidu.com/s/$pathSlug"
    internal val outputUrl = outputUrlWithCode(code)

    // Parsed slugs and four-character codes contain only URL-safe characters.
    internal fun outputUrlWithCode(password: String): String =
        if (shareCodePattern.matches(password)) "$displayUrl?pwd=$password" else displayUrl

    companion object {
        private val urlPattern = Regex("""https://pan\.baidu\.com/[^\s，。；！？）】》<>"']+""")
        private val codePattern = Regex("""(?:提取码|密码)\s*[:：]?\s*([a-zA-Z0-9]{4})(?![a-zA-Z0-9])""")
        private val slugPattern = Regex("[A-Za-z0-9_-]{1,128}")

        fun parse(raw: String): ShareLink? {
            val pastedCode = codePattern.find(raw)?.groupValues?.get(1).orEmpty()
            return urlPattern.findAll(raw).firstNotNullOfOrNull { parseUrl(it.value, pastedCode) }
        }

        internal fun parseAll(raw: String): List<ShareLink> {
            val urls = urlPattern.findAll(raw).toList()
            val links = linkedMapOf<String, ShareLink>()
            urls.forEachIndexed { index, match ->
                val end = urls.getOrNull(index + 1)?.range?.first ?: raw.length
                // Search only this link's text, even when many links have no code.
                val between = raw.substring(match.range.last + 1, end)
                val code = codePattern.find(between)?.groupValues?.get(1).orEmpty()
                val link = parseUrl(match.value, code) ?: return@forEachIndexed
                val previous = links[link.shortCode]
                if (previous == null || link.code.isNotEmpty()) links[link.shortCode] = link
            }
            return links.values.toList()
        }

        private fun parseUrl(value: String, pastedCode: String): ShareLink? {
            val url = value.trimEnd(')', '.', ',', ';').toHttpUrlOrNull() ?: return null
            if (url.host != "pan.baidu.com" || !url.isHttps || url.port != 443 ||
                url.username.isNotEmpty() || url.password.isNotEmpty()) return null
            val slug = when {
                url.pathSegments.firstOrNull() == "s" && url.pathSegments.dropLastWhile(String::isEmpty).size == 2 ->
                    url.pathSegments[1].takeUnless { it == "1" }
                url.encodedPath in setOf("/share/init", "/netdisk/share") -> url.queryParameter("surl")
                else -> null
            }?.takeIf(slugPattern::matches) ?: return null
            val code = url.queryParameter("pwd")?.takeIf(shareCodePattern::matches)
            return ShareLink(url, slug, code ?: pastedCode)
        }
    }
}

data class SharedFolder(
    val files: List<DriveFile>,
    val more: Boolean,
    val webAccess: WebShareAccess,
    val title: String? = null,
    val metadata: ShareMetadata = ShareMetadata(),
)

data class WebShareAccess(val owner: String, val shareId: String, val bdstoken: String, val verifiedCookie: String = "")

fun jsonObjects(array: JSONArray?): List<JSONObject> =
    if (array == null) emptyList() else (0 until array.length()).mapNotNull(array::optJSONObject)

fun parentPath(path: String): String = path.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }

fun childPath(parent: String, name: String): String {
    val clean = name.trim()
    require(clean.isNotEmpty() && clean !in setOf(".", "..") && clean.none { it == '/' || it == '\\' || it.isISOControl() }) {
        "请输入有效的文件名"
    }
    return parent.trimEnd('/') + "/" + clean
}

