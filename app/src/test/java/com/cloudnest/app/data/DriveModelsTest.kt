package com.cloudnest.app.data

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class DriveModelsTest {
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
        assertEquals("https://pan.baidu.com/s/1abc?pwd=aB09", share.outputUrl("aB09"))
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
}
