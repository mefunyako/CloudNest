package com.cloudnest.app.data

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.time.LocalDate

class DriveModelsTest {
    @Test
    fun recycleRetentionUsesMembershipAndRequiresAKnownSvipLevel() {
        val profile = DriveProfile(1, "用户", avatar = null, vip = 0)
        assertEquals(10, profile.recycleRetentionDays)
        assertEquals(15, profile.copy(vip = 1, vipLevel = 10).recycleRetentionDays)
        assertEquals(listOf(30, 35, 40, 45, 60, 75, 90, 100, 120, 180),
            (1..10).map { profile.copy(vip = 2, vipLevel = it).recycleRetentionDays })
        assertNull(profile.copy(vip = null).recycleRetentionDays)
        assertNull(profile.copy(vip = 2).recycleRetentionDays)
        assertNull(profile.copy(vip = 2, vipLevel = 0).recycleRetentionDays)
        assertNull(profile.copy(vip = 2, vipLevel = 11).recycleRetentionDays)
    }

    @Test
    fun quotaReadsWebAndPcsResponsesAndRejectsIncompleteData() {
        val web = JSONObject("""{"data":{"used":0,"total":2199023255552}}""")
        val pcs = JSONObject("""{"used":42,"quota":2199023255552}""")
        assertEquals(DriveQuota(0, 2199023255552), DriveQuota.from(web))
        assertEquals(DriveQuota(42, 2199023255552), DriveQuota.from(pcs))
        assertThrows(IOException::class.java) { DriveQuota.from(JSONObject("""{"total":2199023255552}""")) }
    }

    @Test
    fun restoresRecordedLoginMethodAndUsesCookieForLegacyAccounts() {
        assertEquals(AccountLoginMethod.Password, AccountLoginMethod.fromStored("Password"))
        assertEquals(AccountLoginMethod.Cookie, AccountLoginMethod.fromStored("Cookie"))
        assertEquals(AccountLoginMethod.Cookie, AccountLoginMethod.fromStored("RemovedMethod"))
        assertEquals(AccountLoginMethod.Cookie, AccountLoginMethod.fromStored(null))
    }

    @Test
    fun parsesPastedShareWithLinkAndExtractionCode() {
        val raw = "打开 https://pan.baidu.com/union/doc/ 查看帮助。链接：https://pan.baidu.com/s/1AbC-9_/ 提取码：aB09"
        val link = requireNotNull(ShareLink.parse(raw))
        assertEquals("AbC-9_", link.shortCode)
        assertEquals("aB09", link.code)
    }

    @Test
    fun preservesShortCodeFromQueryAndPrefersEmbeddedPassword() {
        val link = requireNotNull(ShareLink.parse("https://pan.baidu.com/netdisk/share?surl=1Ab&pwd=xy87 提取码：9999"))
        assertEquals("1Ab", link.shortCode)
        assertEquals("xy87", link.code)
    }

    @Test
    fun acceptsOnlyRecognizedBaiduShareUrls() {
        assertNull(ShareLink.parse("http://pan.baidu.com/s/1Ab"))
        assertNull(ShareLink.parse("https://pan.baidu.com.example/s/1Ab"))
        assertNull(ShareLink.parse("https://pan.baidu.com/s/1Ab%2Fwrong"))
        assertNull(ShareLink.parse("https://pan.baidu.com/s/1"))
        assertNull(ShareLink.parse("https://pan.baidu.com/disk/main"))
    }

    @Test
    fun batchShareTextKeepsEachCodeWithItsOwnLinkAndMergesDuplicates() {
        val raw = """
            https://pan.baidu.com/s/1first
            https://pan.baidu.com/s/1second?pwd=xyz9 提取码：0000
            https://pan.baidu.com/s/1third
            提取码：a123
            https://pan.baidu.com/share/init?surl=second
            https://pan.baidu.com/union/doc/
        """.trimIndent()
        assertEquals(listOf("first" to "", "second" to "xyz9", "third" to "a123"),
            ShareLink.parseAll(raw).map { it.shortCode to it.code })
    }

    @Test
    fun shareTransferSupportsBothTaskIdFieldsAndKeepsLargeIdsExact() {
        assertEquals("9007199254740993", shareTransferTaskId(JSONObject("""{"task_id":9007199254740993}""")))
        assertEquals("42", shareTransferTaskId(JSONObject("""{"task_id":0,"taskid":"42"}""")))
        assertNull(shareTransferTaskId(JSONObject("""{"task_id":null,"taskid":"0"}""")))
    }

    @Test
    fun usesAbsoluteShareExpiryAndPreservesDatePrecision() {
        val date = readShareMetadata(JSONObject("""{"expire_time":"2027-01-15","share_uname":"阿澍"}"""))
        assertEquals(ShareMetadata("阿澍", ShareExpiry.Date(LocalDate.of(2027, 1, 15))), date)

        val seconds = readShareMetadata(JSONObject("""{"lastExpireTime":1800000000,"expiredTime":86400,"expiredType":1}"""))
        val milliseconds = readShareMetadata(JSONObject("""{"expire_time":"1800000000000"}"""))
        assertEquals(ShareExpiry.Time(Instant.ofEpochSecond(1_800_000_000)), seconds.expiry)
        assertEquals(seconds.expiry, milliseconds.expiry)
        assertEquals(seconds.expiry, readShareMetadata(JSONObject("""{"expire_time":-1,"expireAt":1800000000}""")).expiry)
        assertEquals(ShareExpiry.Permanent, readShareMetadata(JSONObject("""{"expire_time":-1}""")).expiry)
        assertNull(readShareMetadata(JSONObject("""{"expire_time":0,"expiredTime":0}""")).expiry)
    }

    @Test
    fun usesValidRemainingSecondsWhenShareTypeIsMissing() {
        val now = Instant.ofEpochSecond(1_800_000_000)
        val expires = ShareExpiry.Time(now.plusSeconds(86_400), estimated = true)
        assertEquals(expires, readShareMetadata(JSONObject("""{"expiredTime":86400,"expire_time":0}"""), now).expiry)
        assertEquals(expires, readShareMetadata(JSONObject("""{"expiredType":1,"expiredTime":86400}"""), now).expiry)
        assertEquals(expires, readShareMetadata(JSONObject("""{"expiredType":0,"expiredTime":86400}"""), now).expiry)
        assertEquals(expires, readShareMetadata(JSONObject("""{"share_info":{"expired_type":0,"expired_time":86400}}"""), now).expiry)
        assertEquals(ShareExpiry.Time(now), readShareMetadata(JSONObject("""{"expiredType":0,"expiredTime":86400,"lastExpireTime":1800000000}"""), now).expiry)
        assertNull(readShareMetadata(JSONObject("""{"expiredType":-1,"expiredTime":86400}"""), now).expiry)
        assertNull(readShareMetadata(JSONObject("""{"expiredType":1,"expiredTime":1800000000}"""), now).expiry)
    }

    @Test
    fun readsBaiduRecipientExpiryFieldsWithoutUsingOwnedShareFlags() {
        val now = Instant.ofEpochSecond(1_800_000_000)
        val directory = JSONObject("""{"errno":0,"expired_type":0,"share_id":61292154235,"total":1}""")
        assertEquals(ShareExpiry.Permanent, readShareMetadata(directory, now).expiry)
        assertNull(readShareRecordExpiry(directory, now))
        val pending = JSONObject("""{"shareid":42,"expired_type":1}""")
        assertNull(readShareMetadata(pending, now).expiry)
        assertEquals(ShareExpiry.Permanent, readShareRecordExpiry(pending, now))
        val detail = pending.put("expiredtype", 86_400)
        val estimated = readShareMetadata(detail, now)
        assertEquals(ShareExpiry.Time(now.plusSeconds(86_400), estimated = true), estimated.expiry)
        val dated = readShareMetadata(detail.put("expiretimestamp", 1_800_070_000), now)
        assertEquals(ShareExpiry.Time(Instant.ofEpochSecond(1_800_070_000)), dated.expiry)
        assertEquals(dated, readShareMetadata(directory, now).fillingMissing(dated))
    }

    @Test
    fun mergesPageExpiryAheadOfDirectoryPlaceholdersAndCountdowns() {
        val now = Instant.ofEpochSecond(1_800_000_000)
        val permanent = readShareMetadata(JSONObject("""{"expired_type":0,"share_uname":"阿澍"}"""), now)
        val countdown = readShareMetadata(JSONObject("""{"expiredTime":86400}"""), now)
        val page = readSharePageMetadata("""<script>locals.mset({"shareid":42,"expire_time":"2027-01-15"})</script>""", "42")
        assertTrue(permanent.needsExpiryLookup)
        assertTrue(countdown.needsExpiryLookup)
        assertEquals(ShareMetadata("阿澍", ShareExpiry.Date(LocalDate.of(2027, 1, 15))), permanent.fillingMissing(page))
        assertEquals(page, countdown.fillingMissing(page))
        assertEquals(page, page.fillingMissing(countdown))
        assertFalse(page.needsExpiryLookup)
    }

    @Test
    fun sharePageMetadataOnlyUsesTheRequestedShare() {
        val html = """
            <script>locals.mset({"shareid":"99","share_uname":"另一个分享者","expire_time":-1})</script>
            <script>try{{"shareid":42,"loginstate":1,"share_uname":"阿澍","expire_time":"2027-01-15"}}catch(e){}</script>
        """.trimIndent()
        assertEquals(ShareMetadata("阿澍", ShareExpiry.Date(java.time.LocalDate.of(2027, 1, 15))),
            readSharePageMetadata(html, "42"))
        assertEquals(ShareMetadata(), readSharePageMetadata(html, "777"))
    }

    @Test
    fun sharePageMetadataReadsNestedFieldsAndIgnoresErrorPages() {
        val html = """
            <script>locals.mset({"shareid":42,"share_page_type":"error","expire_time":"2027-02-15"})</script>
            <script>locals.mset({"shareid":42,"share_uname":"阿澍","share_avatar":"//himg.bdimg.com/owner.png","expire_time":-1})</script>
            <script>window.shareData={"shareId":"42","expiredType":1,"shareInfo":{"expireAt":"2027-01-15"}}</script>
        """.trimIndent()
        assertEquals(ShareMetadata(ownerName = "阿澍", expiry = ShareExpiry.Date(LocalDate.of(2027, 1, 15)),
            ownerAvatar = "https://himg.bdimg.com/owner.png"), readSharePageMetadata(html, "42"))
    }

    @Test
    fun sharePageUsesExactShortCodeWhenDirectoryHasNoShareId() {
        val html = """
            <script>locals.mset({"surl":"1abc","expire_time":"2027-02-15"})</script>
            <script>window.shareData={"shareId":"42","shortlink":"https://pan.baidu.com/s/1abc","expire_time":"2027-01-15"}</script>
        """.trimIndent()
        assertEquals(ShareExpiry.Date(LocalDate.of(2027, 1, 15)), readSharePageMetadata(html, "", "abc").expiry)
        assertEquals(ShareMetadata(), readSharePageMetadata(html, "99", "abc"))
        assertEquals(ShareMetadata(), readSharePageMetadata(html, "", "ab"))
    }

    @Test
    fun shareOwnerLookupKeepsProfilesScopedByUk() {
        val response = JSONObject("""
            {"records":[{"uk":"1","uname":"当前账号","photo":"https://himg.bdimg.com/me.png"},
            {"uk":"2","netdisk_name":"阿澍","photo":"//himg.bdimg.com/owner.png"}]}
        """)
        assertEquals(ShareMetadata(ownerName = "阿澍", ownerAvatar = "https://himg.bdimg.com/owner.png"), readShareOwner(response, "2"))
        assertEquals(ShareMetadata(), readShareOwner(response, "3"))
        val hidden = readShareOwner(JSONObject("""{"user_info":{"uk":42,"avatar_url":"https://bdimg.com.example.test/user.png"}}"""), "42")
        assertNull(hidden.ownerAvatar)
    }

    @Test
    fun keepsFileIdsExactWhenBaiduReturnsStrings() {
        val file = DriveFile.from(JSONObject("""{"fs_id":"9007199254740993","path":"/视频.mp4"}"""))
        assertEquals(9007199254740993L, file.id)
        assertEquals(FileKind.Video, file.kind)
        assertEquals("视频.mp4", file.name)
    }

    @Test
    fun keepsChildPathsInsideTheirParent() {
        assertEquals("/影片", childPath("/", "影片"))
        assertEquals("/影片/新建", childPath("/影片/", "新建"))
        assertEquals("/影片", parentPath("/影片/新建"))
        assertThrows(IllegalArgumentException::class.java) { childPath("/影片", "..") }
        assertThrows(IllegalArgumentException::class.java) { childPath("/影片", "剧集/01") }
    }

    @Test
    fun formatShareAsDirectLinkWithExtractionCode() {
        val share = requireNotNull(ShareLink.parse("https://pan.baidu.com/netdisk/share?surl=abc&from=share"))
        assertEquals("https://pan.baidu.com/s/1abc?pwd=aB09", share.outputUrlWithCode("aB09"))
    }

    @Test
    fun changingTheCodeRebuildsOnlyTheExportedLink() {
        val link = requireNotNull(ShareLink.parse("https://pan.baidu.com/share/init?surl=1Ab&pwd=z987&from=other"))
        assertEquals("https://pan.baidu.com/s/11Ab", link.displayUrl)
        assertEquals("${link.displayUrl}?pwd=z987", link.outputUrl)
        assertEquals("${link.displayUrl}?pwd=ab12", link.copy(code = "ab12").outputUrl)
        assertEquals(link.displayUrl, link.copy(code = "").outputUrl)
        assertEquals(link.displayUrl, link.outputUrlWithCode("x&y="))
    }

    @Test
    fun batchDoesNotBorrowACodeFromLaterLinks() {
        val raw = (1..500).joinToString("\n") { "https://pan.baidu.com/s/1item$it" } + " 提取码：Ab12"
        val links = ShareLink.parseAll(raw)
        assertEquals(500, links.size)
        assertTrue(links.dropLast(1).all { it.code.isEmpty() })
        assertEquals("Ab12", links.last().code)
    }

    @Test
    fun totalsDistinguishZeroFromMissingOrOverflowingSizes() {
        fun sum(vararg bytes: Long?) = bytes.asIterable().knownTotalBytes { it }
        assertNull(sum())
        assertNull(sum(1, null))
        assertNull(sum(10, -1))
        assertNull(sum(Long.MAX_VALUE, 1))
        assertEquals(0L, sum(0, 0))
        assertEquals(Long.MAX_VALUE, sum(Long.MAX_VALUE - 1, 1))
    }

    @Test
    fun folderWalkStopsWhenPaginationRepeatsTheSameItems() {
        val file = DriveFile(1, "/folder/file", "file", false, 50, 0, null)
        val visited = mutableListOf<DriveFile>()
        assertThrows(IOException::class.java) {
            runBlocking {
                walkDriveFolders(listOf("/folder"), list = { _, page ->
                    check(page <= 2)
                    DrivePage(listOf(file, file), more = true)
                }) { visited.add(it) }
            }
        }
        assertEquals(listOf(file), visited)
    }

    @Test
    fun summarizesEveryPageAndCountsOverlappingSelectionsOnce() = runBlocking {
        fun file(path: String, bytes: Long = 0, folder: Boolean = false) =
            DriveFile(0, path, path.substringAfterLast('/'), folder, bytes, 0, null)

        val root = file("/影片", folder = true)
        val season = file("/影片/剧集", folder = true)
        val episode = file("/影片/剧集/01.mp4", bytes = 60)
        val sibling = file("/影片备份/readme.txt", bytes = 10)
        val requests = mutableListOf<Pair<String, Int>>()
        val totals = summarizeDriveFiles(listOf(root, season, episode, sibling)) { path, page ->
            val request = path to page
            requests += request
            when (request) {
                root.path to 1 -> DrivePage(listOf(season), more = true)
                root.path to 2 -> DrivePage(listOf(file("/影片/预告.mp4", bytes = 30)), more = false)
                season.path to 1 -> DrivePage(listOf(episode), more = false)
                else -> error("意外的列表请求 $request")
            }
        }

        assertEquals(DriveTotals(bytes = 100, files = 3, folders = 1), totals)
        assertEquals(listOf(root.path to 1, root.path to 2, season.path to 1), requests)
    }

    @Test
    fun reportsFolderTotalsProgressBeforeAllSubfoldersFinish() = runBlocking {
        val root = DriveFile(1, "/资料", "资料", true, 0, 0, null)
        val nested = root.copy(id = 2, path = "/资料/子目录")
        val file = root.copy(id = 3, path = "/资料/说明.txt", directory = false, bytes = 10)
        val progress = mutableListOf<DriveTotals>()
        val total = summarizeDriveFiles(listOf(root), parallelism = 3, onProgress = { progress.add(it) }) { path, _ ->
            DrivePage(if (path == root.path) listOf(nested, file) else emptyList(), more = false)
        }
        assertEquals(DriveTotals(10, 1, 1), total)
        assertEquals(listOf(total, total), progress)
    }

    @Test
    fun walksLargeStatisticsPagesAndHonorsTheServerFlagOnShortPages() = runBlocking {
        val root = DriveFile(1, "/资料", "资料", true, 0, 0, null)
        fun page(ids: IntRange) = JSONObject().put("list", JSONArray(ids.map { id ->
            JSONObject().put("fs_id", id).put("path", "/资料/文件$id").put("size", 2)
        }))
        val pages = listOf(
            page(1..1000).directoryStatisticsPage(),
            page(1001..1050).put("has_more", 1).directoryStatisticsPage(),
            page(1051..1070).put("has_more", 0).directoryStatisticsPage(),
        )
        assertTrue(pages[0].more)
        assertTrue(pages[1].more)
        assertFalse(pages[2].more)

        val total = summarizeDriveFiles(listOf(root)) { _, page -> pages[page - 1] }
        assertEquals(DriveTotals(2_140, 1_070, 0), total)
    }
}
