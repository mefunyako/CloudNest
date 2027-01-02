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

class OfflineDownloadTest {
    @Test
    fun splitsPastedLinksAndKeepsLineNumbersForValidation() {
        val lines = offlineSourceLines("  https://example.com/one\r\n\r\ninvalid\r\n http://example.com/two  \n")
        assertEquals(listOf(1, 3, 4), lines.map { it.index })
        assertEquals(listOf("https://example.com/one", "invalid", "http://example.com/two"), lines.map { it.value })
        assertEquals(3, lines.first { normalizeOfflineSource(it.value) == null }.index)
    }

    @Test
    fun onlyKeepsUnsubmittedLinksAfterPartialSuccess() = runBlocking {
        val links = listOf("https://example.com/first", "https://example.com/second", "https://example.com/third")
        val attempted = mutableListOf<String>()
        val error = IOException("request failed")
        val first = OfflineTask.from(JSONObject("""{"task_id":1,"status":1}"""))!!
        val third = first.copy(id = 3)
        val result = submitOfflineSources(links) { link ->
            attempted.add(link)
            if (link == links[1]) throw error
            if (link == links[0]) first else third
        }
        assertEquals(links, attempted)
        assertEquals(OfflineSubmissionResult(listOf(first, third), listOf(links[1]), error), result)
    }

    @Test
    fun preservesCreatedTasksAndStopsTheBatchAfterAnUnconfirmedSubmission() = runBlocking {
        val links = listOf("https://example.com/one", "https://example.com/two", "https://example.com/three")
        val created = OfflineTask.from(JSONObject("""{"task_id":"9007199254740993","status":1}"""))!!
        val error = OfflineSubmissionUnconfirmed()
        val attempted = mutableListOf<String>()
        val result = submitOfflineSources(links) { link ->
            attempted.add(link)
            if (link == links[1]) throw error
            created
        }
        assertEquals(links.take(2), attempted)
        assertEquals(OfflineSubmissionResult(listOf(created), links.drop(1), error), result)
    }

    @Test
    fun keepsHttpQueryAndNormalizesBothMagnetHashFormats() {
        val http = "https://example.com/file?token=a%2Bb%3D"
        assertEquals(http, normalizeOfflineSource("  $http  "))
        val hex = "000102030405060708090A0B0C0D0E0F10111213"
        val expected = "magnet:?xt=urn:btih:$hex"
        assertEquals(expected, normalizeOfflineSource("magnet:?dn=test&xt=urn%3Abtih%3A${hex.lowercase()}"))
        assertEquals(expected, normalizeOfflineSource("magnet:?xt=urn:btih:AAAQEAYEAUDAOCAJBIFQYDIOB4IBCEQT"))
        val ed2k = "ed2k://|file|test.txt|19|0123456789abcdef0123456789abcdef|/"
        assertEquals(ed2k, normalizeOfflineSource(ed2k))
        assertNull(normalizeOfflineSource("magnet:?xt=urn:btih:invalid"))
        assertNull(normalizeOfflineSource("https://"))
    }

    @Test
    fun acceptsFtpAndPreservesEscapesAndQuery() {
        val ftp = "FTP://example.com:2121/folder/file%20name?token=a%2Bb"
        assertEquals(ftp, normalizeOfflineSource(" $ftp "))
        assertNull(normalizeOfflineSource("ftp:///file"))
        assertNull(normalizeOfflineSource("ftp://example.com:65536/file"))
        assertNull(normalizeOfflineSource("ftp://example.com/bad%xx"))
    }

    @Test
    fun cancelsAnActiveTaskBeforeDeletingItsRecord() = runBlocking {
        val operations = mutableListOf<String>()
        removeOfflineTask(running = true) { operations.add(it) }
        assertEquals(listOf("cancel_task", "delete_task"), operations)
    }

    @Test
    fun retriesDeletionAfterCancellingWhenTheServerIsStillProcessingTheTask() = runBlocking {
        val operations = mutableListOf<String>()
        removeOfflineTask(running = false) { operation ->
            operations.add(operation)
            if (operations.size == 1) throw DriveError("36019", "任务正在处理中")
        }
        assertEquals(listOf("delete_task", "cancel_task", "delete_task"), operations)
    }

    @Test
    fun deletesTheRecordIfTheTaskFinishesBeforeItCanBeCancelled() = runBlocking {
        val operations = mutableListOf<String>()
        removeOfflineTask(running = true, beforeDelete = { operations.add("recycle") }) { operation ->
            operations.add(operation)
            if (operation == "cancel_task") throw DriveError("36017", "任务已完成")
        }
        assertEquals(listOf("cancel_task", "recycle", "delete_task"), operations)
    }

    @Test
    fun keepsTheRecordIfTheRequestedFilesCannotBeVerified() = runBlocking {
        val operations = mutableListOf<String>()
        val result = runCatching {
            removeOfflineTask(running = false, beforeDelete = { throw OfflineFilesUnavailable() }) { operations.add(it) }
        }
        assertTrue(result.exceptionOrNull() is OfflineFilesUnavailable)
        assertEquals(emptyList<String>(), operations)
    }

    @Test
    fun doesNotRetryPermissionErrors() = runBlocking {
        val operations = mutableListOf<String>()
        val failure = DriveError("-6", "登录已过期")
        val result = runCatching {
            removeOfflineTask(running = false) { operations.add(it); throw failure }
        }
        assertEquals(failure, result.exceptionOrNull())
        assertEquals(listOf("delete_task"), operations)
    }

    @Test
    fun parsesListAndKeyedQueryWithoutLosingLargeTaskIds() {
        val page = OfflinePage.from(JSONObject("""{"total":3,"task_info":[
            {"task_id":"9007199254740993","task_name":"file","save_path":"/folder","status":"1","file_size":"20","finished_size":5,
             "create_time":"1796697600","source_url":"https://example.com/file?token=a%2Bb"},
            {"task_id":123,"status":0}]}"""), 0)
        assertEquals(2, page.next)
        val task = page.tasks.first()
        assertEquals(9007199254740993L, task.id)
        assertTrue(task.running)
        assertEquals(0.25f, task.progress)
        assertEquals(1796697600000L, task.createdAt)
        assertEquals("https://example.com/file?token=a%2Bb", task.sourceUrl)
        val query = OfflinePage.from(JSONObject("""{"task_info":{"9007199254740993":{"status":"7"}}}"""), 0)
        assertEquals(task.id, query.tasks.single().id)
        assertEquals(7, query.tasks.single().status)
        val updated = task.withUpdate(query.tasks.single())
        assertEquals(7, updated.status)
        assertEquals(task.createdAt, updated.createdAt)
        assertEquals(task.sourceUrl, updated.sourceUrl)
        assertEquals("/folder", updated.folder)
        assertEquals(20L, updated.size)
        assertNull(OfflinePage.from(JSONObject("""{"task_info":{}}"""), 0).next)
    }

    @Test
    fun fillsMissingSizeFromTaskDetailsAndKeepsItAcrossPlaceholderUpdates() {
        val listed = OfflineTask.from(JSONObject("""{"task_id":1,"status":"1","file_size":"0"}"""))!!
        assertEquals(-1L, listed.size)
        val detail = OfflineTask.from(JSONObject("""{"status":"0","finished_size":"40","file_list":[
            {"file_name":"album/first.txt","file_size":"10"},{"file_name":"album/second.txt","file_size":30}]}
        """), "1")!!
        assertEquals(40L, listed.withUpdate(detail).size)
        val placeholder = OfflineTask.from(JSONObject("""{"status":"0","file_size":0}"""), "1")!!
        assertEquals(0L, placeholder.size)
        assertEquals(40L, detail.withUpdate(placeholder).size)
        assertNull(OfflineTask.from(JSONObject("""{"result":1}"""), "1"))
    }

    @Test
    fun usesCompletedBytesWhenTheTotalAndFileListAreUnavailable() {
        val record = JSONObject("""{"task_id":1,"status":0,"finished_size":"16","file_list":[
            {"file_size":"12"},{"file_name":"unknown.txt"}]}""")
        assertEquals(16L, OfflineTask.from(record)?.size)
        record.put("status", 1)
        assertEquals(-1L, OfflineTask.from(record)?.size)
    }

    @Test
    fun usesMagnetFileSizesOnlyWhenTheEntireListHasSizes() {
        assertEquals(30L, JSONArray("""[{"file_size":"20"},{"size":10}]""").offlineMagnetSize())
        assertNull(JSONArray("""[{"file_size":"20"},{}]""").offlineMagnetSize())
        assertNull(JSONArray("""[{"file_size":"9223372036854775807"},{"file_size":1}]""").offlineMagnetSize())
    }

    @Test
    fun usesEd2kLinkSizeUntilBaiduReportsTheTotal() {
        val record = JSONObject("""{"task_id":1,"status":1,"file_size":0,"finished_size":5,
            "source_url":"ed2k://|file|test.txt|20|0123456789abcdef0123456789abcdef|/"}""")
        val initial = OfflineTask.from(record)!!
        assertEquals(20L, initial.size)
        assertEquals(0.25f, initial.progress)
        record.put("file_size", 25)
        assertEquals(25L, OfflineTask.from(record)?.size)
    }

    @Test
    fun keepsFinishedTasksOutOfTheRunningTabWhenHistoryLagsBehindDetails() {
        val listed = OfflineTask.from(JSONObject("""{"task_id":1,"status":1,"file_size":"0"}"""))!!
        val finished = OfflineTask.from(JSONObject("""{"status":0,"finished_size":20}"""), "1")!!
        val merged = listed.withUpdate(finished).withUpdate(listed)
        assertFalse(merged.running)
        assertEquals(0, merged.status)
        assertEquals(20L, merged.size)
    }

    @Test
    fun targetsOnlyTheFilesNamedInTheTaskWithoutDeletingTheirParentDirectory() {
        val task = OfflineTask.from(JSONObject("""{"task_id":1,"status":0,"save_path":"/incoming/",
            "create_time":100,"finish_time":200,"file_list":[{"file_name":"album/a.txt","file_size":"7"},
            {"file_name":"b.txt","file_size":11,"fs_id":"42"}]}"""))!!
        val outputs = task.outputPaths()
        assertEquals(setOf("/incoming/album/a.txt", "/incoming/b.txt"), outputs.keys)
        val file = DriveFile(1, "/incoming/album/a.txt", "a.txt", false, 7, 160, null, storedAt = 150)
        val output = outputs.getValue(file.path)
        assertTrue(task.matchesOutput(output, file))
        assertFalse(task.matchesOutput(output, file.copy(directory = true)))
        assertFalse(task.matchesOutput(output, file.copy(storedAt = 90)))
        assertFalse(task.matchesOutput(output, file.copy(storedAt = 210)))
        assertFalse(task.matchesOutput(output, file.copy(bytes = 9)))
        assertFalse(task.matchesOutput(outputs.getValue("/incoming/b.txt"), file.copy(id = 43)))
        assertThrows(OfflineFilesUnavailable::class.java) {
            task.copy(outputs = listOf(output.copy(name = "../outside.txt"))).outputPaths()
        }
        assertThrows(OfflineFilesUnavailable::class.java) { task.copy(outputs = emptyList()).outputPaths() }
    }

    @Test
    fun onlyReusesMembershipLevelForTheSameAccountAndMembershipType() {
        val svip = DriveProfile(1, "name", null, 2, 8)
        assertEquals("SVIP8", svip.membershipLabel)
        assertEquals("VIP3", svip.copy(vip = 1, vipLevel = 3).membershipLabel)
        val refreshed = svip.copy(vipLevel = null)
        assertEquals("SVIP", refreshed.membershipLabel)
        assertEquals("SVIP8", refreshed.retainingVipLevel(svip).membershipLabel)
        assertEquals("SVIP", refreshed.copy(id = 2).retainingVipLevel(svip).membershipLabel)
        assertNull(refreshed.copy(vip = 0).retainingVipLevel(svip).membershipLabel)
    }
}
