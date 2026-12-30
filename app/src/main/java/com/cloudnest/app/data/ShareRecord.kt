package com.cloudnest.app.data

import com.cloudnest.app.R
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

internal val shareCodePattern = Regex("[A-Za-z0-9]{4}")

internal fun generateShareCode(previous: String = ""): String {
    val alphabet = "23456789abcdefghjkmnpqrstuvwxyz"
    val random = SecureRandom()
    var code: String
    do {
        code = buildString {
            repeat(4) { append(alphabet[random.nextInt(alphabet.length)]) }
        }
    } while (code == previous)
    return code
}

internal enum class ShareStatus(val label: Int) {
    Active(R.string.share_active), Expired(R.string.share_expired), Failed(R.string.share_failed),
}

internal data class ShareSource(val id: Long, val path: String = "")

internal data class ShareRecord(
    val id: String,
    val name: String,
    val createdAt: Long,
    val expiresAt: Long = 0,
    val text: String = "",
    val error: String = "",
    val shareId: String = "",
    val sources: List<ShareSource> = emptyList(),
    val sourceHint: String = "",
) {
    val shortCode: String? get() = ShareLink.parse(text)?.shortCode
    val keys: List<String> get() = listOfNotNull(shareId.takeIf(String::isNotEmpty)?.let { "id:$it" },
        shortCode?.let { "link:$it" })

    fun status(now: Long): ShareStatus = when {
        error.isNotEmpty() -> ShareStatus.Failed
        expiresAt != 0L && expiresAt <= now -> ShareStatus.Expired
        else -> ShareStatus.Active
    }

    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("created", createdAt)
        .put("expires", expiresAt).put("text", text).put("error", error).put("shareId", shareId)
        .put("sources", JSONArray(sources.map { JSONObject().put("id", it.id).put("path", it.path) }))
        .put("sourceHint", sourceHint)

    companion object {
        fun local(json: JSONObject) = ShareRecord(json.getString("id"), json.getString("name"), json.getLong("created"),
            json.optLong("expires"), json.optString("text"), json.optString("error"), json.optString("shareId"),
            jsonObjects(json.optJSONArray("sources")).map { ShareSource(it.optLong("id"), it.optString("path")) },
            json.optString("sourceHint"))

        fun remote(json: JSONObject, now: Long): ShareRecord? {
            val remaining = json.optLong("expiredTime")
            val expires = when {
                json.optInt("expiredType") == -1 || remaining < 0 -> now - 1
                remaining > 0 -> now + remaining * 1000
                else -> 0
            }
            val rawLink = json.optString("shortlink")
            val link = ShareLink.parse(if (rawLink.startsWith("http://")) "https://${rawLink.removePrefix("http://")}" else rawLink)
            val shareId = json.optString("shareId").takeIf { it.toLongOrNull()?.let { id -> id > 0 } == true }.orEmpty()
            val id = shareId.ifBlank { link?.shortCode ?: return null }
            val sourceHint = json.optString("typicalPath").takeIf { it.startsWith('/') }.orEmpty()
            val name = sourceHint.trimEnd('/').substringAfterLast('/')
                .ifBlank { json.optString("name").ifBlank { "百度网盘分享" } }
            val created = json.optLong("ctime", json.optLong("createTime"))
            val code = json.optString("passwd").takeIf { !json.isNull("passwd") && shareCodePattern.matches(it) }
            val text = link?.outputUrl(link.code.ifBlank { code.orEmpty() }).orEmpty()
            val ids = json.optJSONArray("fsIds")?.let { values ->
                (0 until values.length()).map { values.optString(it).toLongOrNull() ?: 0 }.distinct()
            }.orEmpty()
            return ShareRecord("remote:$id", name, if (created in 1..9_999_999_999) created * 1000 else created,
                expires, text, shareId = shareId, sources = ids.map { ShareSource(it) }, sourceHint = sourceHint)
        }
    }
}

internal data class ShareRecordPage(val records: List<ShareRecord>, val more: Boolean)
internal data class CreatedShare(val id: String, val text: String)
internal data class ShareHistory(val records: List<ShareRecord> = emptyList(), val removed: Set<String> = emptySet()) {
    fun includes(entry: ShareRecord) = entry.keys.firstOrNull() !in removed
}

internal fun mergeShareRecords(local: ShareHistory, remote: List<ShareRecord>): List<ShareRecord> {
    val seenIds = mutableSetOf<String>()
    val seenCodes = mutableSetOf<String>()
    val preferred = local.records.filter(local::includes).sortedByDescending(ShareRecord::createdAt)
        .filter { entry ->
            val code = entry.shortCode
            val id = entry.shareId.ifBlank { entry.id }
            if (id in seenIds || code in seenCodes) false else {
                seenIds += id
                if (code != null) seenCodes += code
                true
            }
        }
    val localById = preferred.filter { it.shareId.isNotEmpty() }.associateBy(ShareRecord::shareId)
    val localByCode = preferred.mapNotNull { entry -> entry.shortCode?.let { it to entry } }.toMap()
    val matched = mutableSetOf<String>()
    val synced = remote.filter(local::includes).map { entry ->
        val previous = localById[entry.shareId] ?: localByCode[entry.shortCode]
        if (previous == null) entry else {
            matched += previous.id
            val expires = listOf(previous.expiresAt, entry.expiresAt).filter { it > 0 }.minOrNull() ?: 0
            entry.copy(text = previous.text.ifEmpty { entry.text }, expiresAt = expires,
                sources = if (previous.sources.isNotEmpty() && previous.sources.all { it.id > 0 }) previous.sources
                    else entry.sources.ifEmpty { previous.sources },
                createdAt = entry.createdAt.takeIf { it > 0 } ?: previous.createdAt)
        }
    }
    return (preferred.filterNot { it.id in matched } + synced).sortedByDescending(ShareRecord::createdAt)
}
