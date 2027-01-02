package com.cloudnest.app.data

import java.io.IOException
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.delay
import org.json.JSONObject

internal enum class OpenedShareStatus { Available, Expired }
internal enum class ShareConflict { Smart, Skip, KeepBoth, Overwrite }

internal data class OpenedShare(val link: ShareLink, val name: String, val time: Long, val status: OpenedShareStatus,
    val expiresAt: Long = 0, val recent: Boolean = true,
) {
    fun json() = JSONObject().put("link", link.outputUrl).put("name", name).put("time", time)
        .put("status", status.name).put("expiresAt", expiresAt).put("recent", recent)

    fun isExpired(now: Long) = status == OpenedShareStatus.Expired || expiresAt in 1..now

    companion object {
        fun read(json: JSONObject): OpenedShare? {
            val link = ShareLink.parse(json.optString("link")) ?: return null
            val status = OpenedShareStatus.entries.find { it.name == json.optString("status") } ?: return null
            return OpenedShare(link, json.optString("name"), json.optLong("time"), status, json.optLong("expiresAt"),
                json.optBoolean("recent", true))
        }
    }
}

internal data class ShareTransferRecord(
    val link: ShareLink,
    val name: String,
    val target: String,
    val time: Long,
    val saved: Int,
    val skipped: Int,
    val error: String? = null,
    val expired: Boolean = false,
    val id: String = UUID.randomUUID().toString(),
) {
    fun json() = JSONObject().put("link", link.outputUrl).put("name", name).put("target", target)
        .put("time", time).put("saved", saved).put("skipped", skipped).put("error", error)
        .put("expired", expired).put("id", id)

    companion object {
        fun read(json: JSONObject): ShareTransferRecord? {
            val link = ShareLink.parse(json.optString("link")) ?: return null
            val time = json.optLong("time")
            val target = json.optString("target")
            val id = json.optString("id").ifBlank { "transfer:${link.shortCode}:$time:$target" }
            return ShareTransferRecord(link, json.optString("name"), target, time,
                json.optInt("saved"), json.optInt("skipped"), json.optString("error").ifBlank { null },
                json.optBoolean("expired"), id)
        }
    }
}

internal data class IncomingShareHistory(
    val opened: List<OpenedShare> = emptyList(),
    val transfers: List<ShareTransferRecord> = emptyList(),
    val hiddenOpened: Map<String, Long> = emptyMap(),
) {
    fun records(now: Long): List<TransferHistoryItem> {
        val openedByCode = opened.associateBy { it.link.shortCode }
        val attemptsByCode = transfers.groupBy { it.link.shortCode }
        val transferItems = attemptsByCode.map { (code, attempts) ->
            val latest = attempts.maxBy(ShareTransferRecord::time)
            val saved = attempts.filter { it.saved > 0 }.maxByOrNull(ShareTransferRecord::time)
            val share = openedByCode[code]
            val status = when {
                share?.isExpired(now) == true || latest.expired && latest.time >= (share?.time ?: 0) -> TransferHistoryStatus.Expired
                saved != null -> TransferHistoryStatus.Saved
                else -> TransferHistoryStatus.Unsaved
            }
            val transfer = if (status == TransferHistoryStatus.Saved) saved ?: latest else latest
            val link = share?.link?.takeIf { it.code.isNotEmpty() } ?: transfer.link
            TransferHistoryItem(code, link, transfer.name, latest.time, status, transfer)
        }
        val openedItems = opened.filter { it.link.shortCode !in attemptsByCode && it.time > (hiddenOpened[it.link.shortCode] ?: -1) }
            .map { share ->
                val status = if (share.isExpired(now)) TransferHistoryStatus.Expired else TransferHistoryStatus.Unsaved
                TransferHistoryItem(share.link.shortCode, share.link, share.name, share.time, status)
            }
        return (transferItems + openedItems).sortedByDescending(TransferHistoryItem::time)
    }

    fun removing(items: List<TransferHistoryItem>): IncomingShareHistory {
        val removeCodes = items.filter { it.transfer != null }.mapTo(hashSetOf()) { it.link.shortCode }
        val remaining = transfers.filterNot { it.link.shortCode in removeCodes }
        val openedByCode = opened.associateBy { it.link.shortCode }
        val hidden = hiddenOpened.toMutableMap()
        for (item in items) {
            val code = item.link.shortCode
            val share = openedByCode[code] ?: continue
            val hideOpened = item.transfer != null || share.time == item.time
            if (hideOpened) {
                hidden[code] = share.time
            }
        }
        return copy(transfers = remaining, hiddenOpened = hidden)
    }
}

// Baidu returns the sender's full path. The first exported folder defines the visible root.
internal fun sharePathFolders(path: String, roots: List<DriveFile>): List<String> {
    if (path == "/") return listOf("/")
    val root = roots.asSequence().filter(DriveFile::directory).map { it.path.trimEnd('/') }
        .firstOrNull { it.isNotEmpty() && (path.trimEnd('/') == it || path.startsWith("$it/")) } ?: return listOf("/")
    val folders = generateSequence(path.trimEnd('/')) { current -> if (current == root) null else parentPath(current) }.toList()
    return listOf("/") + folders.asReversed()
}

internal enum class TransferHistoryStatus { Saved, Unsaved, Expired }

internal data class TransferHistoryItem(val id: String, val link: ShareLink, val name: String, val time: Long,
    val status: TransferHistoryStatus, val transfer: ShareTransferRecord? = null,
)

internal fun ShareExpiry?.historyDeadline(): Long = when (this) {
    is ShareExpiry.Date -> value.plusDays(1).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
    is ShareExpiry.Time -> value.toEpochMilli()
    ShareExpiry.Permanent, null -> 0
}

internal data class ShareTransferRequest(val link: ShareLink, val name: String, val source: SharedFolder, val files: List<DriveFile>)

internal fun DriveError.isExpiredShare() = code in setOf("31066", "-7", "13001")
internal fun DriveError.isShareCodeError(shareCode: String) = code in setOf("-9", "13003") || (shareCode.isBlank() && code == "9019")

internal suspend fun BaiduApi.readShareDirectory(session: DriveSession, link: ShareLink, path: String,
    access: SharedFolder? = null,
): SharedFolder {
    var result = access
    val files = linkedMapOf<String, DriveFile>()
    var page = 1
    do {
        result = shared(session, link, path, page++, result)
        val count = files.size
        result.files.forEach { files.putIfAbsent(it.path, it) }
        if (result.more && count == files.size) throw IOException("分享文件列表未能完整加载，请重试")
    } while (result.more)
    return result.copy(files = files.values.toList())
}

internal suspend fun BaiduApi.saveIncomingShare(session: DriveSession, request: ShareTransferRequest, target: String,
    conflict: ShareConflict, progress: (saved: Int, skipped: Int) -> Unit,
) {
    val (link, _, source, selection) = request
    val token = source.webAccess.bdstoken
    var saved = 0
    var skipped = 0

    suspend fun destinationItems(directory: String): MutableMap<String, DriveFile> {
        val entries = linkedMapOf<String, DriveFile>()
        var page = 1
        do {
            val count = entries.size
            val result = list(session, directory, page++, "name", false, bdstoken = token)
            result.files.forEach { entries.putIfAbsent(it.name, it) }
            if (result.more && count == entries.size) throw IOException("目标文件夹列表未能完整加载，请重试")
        } while (result.more)
        return entries
    }

    fun report(written: Int, omitted: Int) {
        saved += written
        skipped += omitted
        progress(saved, skipped)
    }

    suspend fun saveConflict(file: DriveFile, existing: DriveFile, directory: String, names: MutableSet<String>,
        action: ShareConflictAction,
    ): String? {
        val destination = if (action == ShareConflictAction.CompareStaged && (existing.md5 == null || !existing.hasKnownSize)) {
            fileMetadata(session, listOf(existing)).single()
        } else existing
        if (action == ShareConflictAction.CompareStaged && compareShareFiles(file, destination) == true) {
            report(0, 1)
            return null
        }
        val staging = childPath(directory, "云栖转存-${UUID.randomUUID()}")
        mkdir(session, staging)

        suspend fun removeEmptyStage(): Boolean = try {
            val remaining = list(session, staging, 1, "name", false, bdstoken = token)
            if (remaining.files.isEmpty() && !remaining.more) {
                manage(session, "delete", listOf(file.copy(path = staging, directory = true)))
                true
            } else false
        } catch (_: IOException) {
            false
        }

        var transferFinished = false
        var stagedObserved = false
        try {
            // The account's PCS and share gateways can see a freshly created directory at different times.
            destinationItems(staging)
            try {
                saveShare(session, link, source, listOf(file), staging)
            } catch (e: DriveError) {
                if (e.code != "2" || destinationItems(staging).isNotEmpty()) throw e
                delay(350)
                saveShare(session, link, source, listOf(file), staging)
            }
            transferFinished = true
            var staged = destinationItems(staging).values.singleOrNull()
            if (staged == null) {
                delay(350)
                staged = destinationItems(staging).values.singleOrNull()
            }
            val received = staged ?: throw IOException("百度未返回已暂存的文件，请稍后重试")
            stagedObserved = true
            val same = if (action == ShareConflictAction.CompareStaged) {
                compareShareFiles(received, destination) ?: run {
                    val (incoming, current) = fileMetadata(session, listOf(received, destination))
                    compareShareFiles(incoming, current) == true
                }
            } else false
            if (same) {
                manage(session, "delete", listOf(received))
                report(0, 1)
                removeEmptyStage()
                return null
            }

            val current = destinationItems(directory)
            names.addAll(current.keys)
            val atOriginalName = current[file.name]
            val originalName = action == ShareConflictAction.Overwrite && atOriginalName?.directory != true
            val name = if (originalName) file.name else nextShareCopyName(file, names)
            if (originalName && atOriginalName != null) {
                moveStagedShareItem(session, token, received.path, directory, name, overwrite = true)
            } else {
                // Rename in the temporary directory before moving so the move never sees the original duplicate name.
                rename(session, listOf(received to name))
                manage(session, "move", listOf(received.copy(name = name, path = childPath(staging, name))), directory)
            }
            report(1, 0)
            removeEmptyStage()
            return name
        } catch (e: IOException) {
            if ((stagedObserved || !transferFinished && e is DriveError) && removeEmptyStage()) throw e
            throw IOException("${e.message.orEmpty()}\n请检查暂存目录 ${staging.substringAfterLast('/')}", e)
        }
    }

    suspend fun saveDirectory(files: List<DriveFile>, directory: String) {
        if (files.isEmpty()) return
        val destination = destinationItems(directory)
        val names = destination.keys.toMutableSet()
        val (direct, collisions) = files.partition { names.add(it.name) }
        for (chunk in direct.chunked(100)) {
            saveShare(session, link, source, chunk, directory)
            chunk.forEach { file -> destination[file.name] = file.copy(path = "${directory.trimEnd('/')}/${file.name}") }
            report(chunk.size, 0)
        }
        for (file in collisions) {
            val existing = destination.getValue(file.name)
            when (val action = shareConflictAction(file, existing, conflict)) {
                ShareConflictAction.Merge -> {
                    val children = readShareDirectory(session, link, file.path, source).files
                    if (children.isEmpty()) report(0, 1) else saveDirectory(children, existing.path)
                }
                ShareConflictAction.Skip -> report(0, 1)
                else -> saveConflict(file, existing, directory, names, action)?.let { name ->
                    destination[name] = file.copy(name = name, path = "${directory.trimEnd('/')}/$name")
                }
            }
        }
    }

    saveDirectory(driveSelectionRoots(selection), target)
}

internal enum class ShareConflictAction { Merge, Skip, KeepBoth, Overwrite, CompareStaged }

internal fun shareConflictAction(file: DriveFile, existing: DriveFile, conflict: ShareConflict): ShareConflictAction = when {
    file.name != existing.name -> ShareConflictAction.KeepBoth
    file.directory && existing.directory -> ShareConflictAction.Merge
    conflict == ShareConflict.Skip -> ShareConflictAction.Skip
    file.directory != existing.directory -> ShareConflictAction.KeepBoth
    conflict == ShareConflict.Overwrite -> ShareConflictAction.Overwrite
    conflict == ShareConflict.Smart -> when (compareShareFiles(file, existing)) {
        true -> ShareConflictAction.Skip
        false -> ShareConflictAction.KeepBoth
        null -> ShareConflictAction.CompareStaged
    }
    else -> ShareConflictAction.KeepBoth
}

private fun compareShareFiles(file: DriveFile, existing: DriveFile): Boolean? {
    if (file.name != existing.name || file.directory || existing.directory) return false
    if (!file.hasKnownSize || !existing.hasKnownSize) return null
    if (file.bytes != existing.bytes) return false
    val checksum = file.md5 ?: return null
    val existingChecksum = existing.md5 ?: return null
    return checksum.equals(existingChecksum, ignoreCase = true)
}

internal fun nextShareCopyName(file: DriveFile, names: MutableSet<String>): String {
    val lastDot = file.name.lastIndexOf('.')
    val extensionIndex = if (file.directory || lastDot <= 0) file.name.length else lastDot
    val base = file.name.take(extensionIndex)
    val extension = file.name.substring(extensionIndex)
    var number = 1
    while (true) {
        val candidate = "$base($number)$extension"
        if (names.add(candidate)) return candidate
        number++
    }
}
