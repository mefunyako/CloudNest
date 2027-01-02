package com.cloudnest.app.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import org.json.JSONTokener
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

data class ShareMetadata(val ownerName: String? = null, val expiry: ShareExpiry? = null, val ownerAvatar: String? = null) {
    internal val needsExpiryLookup: Boolean get() = expiry.priority < 3

    internal fun fillingMissing(other: ShareMetadata): ShareMetadata =
        ShareMetadata(ownerName ?: other.ownerName, if (other.expiry.priority > expiry.priority) other.expiry else expiry,
            ownerAvatar ?: other.ownerAvatar)
}

sealed interface ShareExpiry {
    data class Date(val value: LocalDate) : ShareExpiry
    data class Time(val value: Instant, val estimated: Boolean = false) : ShareExpiry
    data object Permanent : ShareExpiry
}

private val ShareExpiry?.priority: Int get() = when (this) {
    null -> 0
    ShareExpiry.Permanent -> 1
    is ShareExpiry.Time -> if (estimated) 2 else 3
    is ShareExpiry.Date -> 3
}

private fun JSONObject.metadataText(vararg names: String): String? = names.asSequence()
    .map { opt(it) as? String }.filterNotNull()
    .map { it.trim() }.firstOrNull { it.isNotEmpty() && it != "null" && it.length <= 140 }

private fun JSONObject.avatarUrl(vararg fields: String): String? = fields.firstNotNullOfOrNull { field ->
    val raw = optString(field).trim()
    baiduThumbnailUrl(raw)?.toString() ?: run {
        val address = when {
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("http://") -> "https://${raw.removePrefix("http://")}"
            else -> raw
        }
        address.toHttpUrlOrNull()?.takeIf { url ->
            url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
                (url.host.endsWith(".bdimg.com") || url.host.endsWith(".bdstatic.com"))
        }?.toString()
    }
}

private fun JSONObject.profileAvatar(): String? = avatarUrl("photo", "avatar_url", "avatar", "portrait")

private fun JSONObject.shareInfo(): JSONObject? = optJSONObject("share_info") ?: optJSONObject("shareInfo")

internal fun readShareMetadata(json: JSONObject, now: Instant = Instant.now()): ShareMetadata {
    val result = readShareMetadataFields(json, now)
    val nested = json.shareInfo() ?: return result
    return result.fillingMissing(readShareMetadataFields(nested, now))
}

private fun readShareMetadataFields(json: JSONObject, now: Instant): ShareMetadata {
    val profile = json.optJSONObject("share_user")
    val owner = json.metadataText("share_username", "share_user_name", "share_uname", "share_nickname")
        ?: profile?.metadataText("netdisk_name", "uname", "username", "nickname")
    val avatar = json.avatarUrl("share_user_avatar", "share_avatar", "share_avatar_url", "share_photo", "share_portrait")
        ?: profile?.profileAvatar()
    return ShareMetadata(owner, readShareExpiry(json, now, permanentType = 0), avatar)
}

// /share/record uses a different permanent marker from the recipient endpoints.
internal fun readShareRecordExpiry(json: JSONObject, now: Instant = Instant.now()): ShareExpiry? =
    readShareExpiry(json, now, permanentType = 1)

private fun readShareExpiry(json: JSONObject, now: Instant, permanentType: Int): ShareExpiry? {
    val expiryType = json.optInt("expiredType", json.optInt("expired_type", Int.MIN_VALUE))
    return sequenceOf("expiretimestamp", "expireTimestamp", "lastExpireTime", "last_expire_time",
        "expire_time", "expireTime", "expire_at", "expireAt")
        .firstNotNullOfOrNull { parseShareExpiry(json.optString(it)) }
        ?: sequenceOf("expiredtype", "expiredTime", "expired_time").map(json::optLong)
            .firstOrNull { expiryType != -1 && it in 1..366 * 86_400L }
            ?.let { ShareExpiry.Time(now.plusSeconds(it), estimated = true) }
        ?: ShareExpiry.Permanent.takeIf {
            expiryType == permanentType || (expiryType == Int.MIN_VALUE && json.optLong("expire_time") == -1L)
        }
}

private fun parseShareExpiry(raw: String): ShareExpiry? {
    val value = raw.trim()
    if (value.isEmpty() || value == "null") return null
    val number = value.toLongOrNull()
    if (number != null) return when {
        number in 946684800L..4102444800L -> ShareExpiry.Time(Instant.ofEpochSecond(number))
        number in 946684800000L..4102444800000L -> ShareExpiry.Time(Instant.ofEpochMilli(number))
        else -> null
    }
    runCatching { LocalDate.parse(value) }.getOrNull()?.let { return ShareExpiry.Date(it) }
    runCatching { Instant.parse(value) }.getOrNull()?.let { return ShareExpiry.Time(it) }
    val time = runCatching { LocalDateTime.parse(value.replace(' ', 'T')) }.getOrNull() ?: return null
    return ShareExpiry.Time(time.atZone(ZoneId.of("Asia/Shanghai")).toInstant())
}

internal fun readShareOwner(reply: JSONObject, ownerId: String): ShareMetadata {
    val body = reply.optJSONObject("data") ?: reply
    val entries = (jsonObjects(body.optJSONArray("user_info")) + jsonObjects(body.optJSONArray("records")) +
        listOfNotNull(body.optJSONObject("user_info"), body.optJSONObject("userinfo"))).ifEmpty { listOf(body) }
    fun owner(info: JSONObject) = sequenceOf("uk", "user_id").map(info::optString)
        .firstOrNull { it.isNotBlank() && it != "null" }
    val info = entries.firstOrNull { owner(it) == ownerId } ?: entries.singleOrNull()?.takeIf { owner(it) == null }
        ?: return ShareMetadata()
    val name = info.metadataText("netdisk_name", "baidu_name", "uname", "username", "display_name", "nickname")
    return ShareMetadata(ownerName = name?.takeUnless { it == ownerId }, ownerAvatar = info.profileAvatar())
}

private val sharePageSetup = Regex("""locals\.mset\(\s*""")
private val shareIdFields = listOf("shareid", "share_id", "shareId")
private val shareShortCodeFields = listOf("surl", "shorturl", "short_url", "shortlink")
private val sharePageIdentity = Regex(""""(?:${(shareIdFields + shareShortCodeFields).joinToString("|")})"\s*:""")

internal fun readSharePageMetadata(html: String, shareId: String, shortCode: String = ""): ShareMetadata {
    val visited = hashSetOf<Int>()
    fun metadataAt(start: Int): ShareMetadata? {
        if (!visited.add(start)) return null
        val json = runCatching { JSONTokener(html.substring(start)).nextValue() as? JSONObject }.getOrNull() ?: return null
        if (json.optString("share_page_type") == "error") return null
        val sections = listOfNotNull(json, json.shareInfo())
        val matches = if (shareId.isNotBlank()) {
            sections.any { section -> shareIdFields.any { section.optString(it) == shareId } }
        } else {
            shortCode.isNotBlank() && sections.any { section -> shareShortCodeFields.any { field ->
                val value = section.optString(field)
                value == shortCode || ShareLink.parse(value)?.shortCode == shortCode
            } }
        }
        if (!matches) return null
        return readShareMetadata(json)
    }
    var result = ShareMetadata()
    for (match in sharePageSetup.findAll(html).take(4)) {
        val found = metadataAt(match.range.last + 1) ?: continue
        result = result.fillingMissing(found)
    }
    fun complete() = !result.needsExpiryLookup && result.ownerName != null && result.ownerAvatar != null
    if (complete()) return result
    for (match in sharePageIdentity.findAll(html).take(8)) {
        var start = html.lastIndexOf('{', match.range.first)
        for (depth in 1..4) {
            if (start < 0 || match.range.first - start > 24_000) break
            metadataAt(start)?.let { result = result.fillingMissing(it) }
            if (complete()) return result
            start = if (start == 0) -1 else html.lastIndexOf('{', start - 1)
        }
    }
    return result
}
