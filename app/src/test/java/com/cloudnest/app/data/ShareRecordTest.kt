package com.cloudnest.app.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareRecordTest {
    @Test
    fun cloudExpiryUsesRemainingSecondsAndExpiredFlag() {
        val now = 1_700_000_000_000L
        val json = JSONObject("""{"shareId":"9007199254740993","typicalPath":"/资料/照片","shortlink":"http://pan.baidu.com/s/1abc","expiredType":1,"expiredTime":60}""")
        val entry = requireNotNull(ShareRecord.remote(json, now))
        assertEquals("remote:9007199254740993", entry.id)
        assertEquals("照片", entry.name)
        assertEquals("abc", entry.shortCode)
        assertEquals(ShareStatus.Active, entry.status(now))
        assertEquals(ShareStatus.Expired, entry.status(now + 60_000))
        val expired = requireNotNull(ShareRecord.remote(json.put("expiredType", -1).put("expiredTime", 0), now))
        assertEquals(ShareStatus.Expired, expired.status(now))
    }

    @Test
    fun cloudRecordAbsoluteExpiryTakesPriorityOverRemainingSeconds() {
        val json = JSONObject("""{"shareId":"123","lastExpireTime":1800000000,"expiredTime":60,"expiredType":1}""")
        val entry = requireNotNull(ShareRecord.remote(json, 1_700_000_000_000L))
        assertEquals(1_800_000_000_000L, entry.expiresAt)
    }

    @Test
    fun findsExactOwnedShareByIdOrByShortCodeWhenIdIsUnavailable() {
        val link = requireNotNull(ShareLink.parse("https://pan.baidu.com/s/1abc?pwd=xyz9"))
        val record = JSONObject("""{"shareId":"123","shortlink":"http://pan.baidu.com/s/1abc"}""")
        assertTrue(record.matchesShareRecord(link, "123"))
        assertFalse(record.matchesShareRecord(link, "124"))
        assertTrue(record.matchesShareRecord(link, ""))
        assertFalse(record.put("shortlink", "https://pan.baidu.com/s/1abc2").matchesShareRecord(link, ""))
    }

    @Test
    fun failedCreationRemainsFailedAfterLocalRecordRoundTrip() {
        val entry = ShareRecord("record", "照片", 1000, 2000, error = "百度网盘请求失败")
        val saved = ShareRecord.local(entry.json())
        assertEquals(entry, saved)
        assertEquals(ShareStatus.Failed, saved.status(5000))
    }

    @Test
    fun revokedCloudShareReplacesLocalStatusEvenWhenNoLinkIsReturned() {
        val local = ShareRecord("local", "照片", 1000, text = "https://pan.baidu.com/s/1abc?pwd=abcd", shareId = "123")
        val remote = requireNotNull(ShareRecord.remote(JSONObject("""{"shareId":"123","expiredType":-1}"""), 5000))
        val entry = mergeShareRecords(ShareHistory(listOf(local)), listOf(remote)).single()
        assertEquals(ShareStatus.Expired, entry.status(5000))
        assertEquals(local.text, entry.text)
        assertEquals(local.createdAt, entry.createdAt)
    }

    @Test
    fun staleCloudCountdownCannotExtendKnownExpiry() {
        val local = ShareRecord("local", "照片", 1000, 2000, shareId = "123")
        val remote = local.copy(id = "remote:123", expiresAt = 4000)
        val merged = mergeShareRecords(ShareHistory(listOf(local)), listOf(remote)).single()
        assertEquals(ShareStatus.Active, merged.status(1999))
        assertEquals(ShareStatus.Expired, merged.status(2000))
    }

    @Test
    fun cancelledRecordIsHiddenEvenWithDelayedCloudUpdatesAndOlderLocalCopies() {
        val old = ShareRecord("old", "照片", 1000, text = "https://pan.baidu.com/s/1abc?pwd=abcd")
        val remote = old.copy(id = "remote:123", shareId = "123")
        val replacement = remote.copy(id = "remote:124", shareId = "124")
        val local = ShareHistory(listOf(old), remote.keys.toSet())
        assertEquals(emptyList<ShareRecord>(), mergeShareRecords(local, listOf(remote)))
        assertEquals(listOf(replacement), mergeShareRecords(local, listOf(remote, replacement)))
    }

    @Test
    fun sharesKeepOriginalFileIdsAndVerifiedPathHintsAcrossSync() {
        val json = JSONObject("""{"shareId":"123","fsIds":["9007199254740993",42],"typicalPath":"/照片/示例.jpg","expiredType":-1}""")
        val remote = requireNotNull(ShareRecord.remote(json, 5000))
        val remembered = remote.copy(sources = listOf(ShareSource(9007199254740993L, "/照片/示例.jpg"), ShareSource(42L, "/备份")))
        assertEquals(listOf(9007199254740993L, 42L), remote.sources.map(ShareSource::id))
        assertEquals("/照片/示例.jpg", remote.sourceHint)
        val local = ShareHistory(listOf(ShareRecord.local(remembered.json())))
        assertEquals(remembered.sources, mergeShareRecords(local, listOf(remote)).single().sources)
    }
}
