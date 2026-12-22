package com.cloudnest.app.data

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class FileMetadataTest {
    private val file = DriveFile(12, "/资料/笔记.txt", "笔记.txt", false, 125, 1_700_000_000, null)
    private val folder = DriveFile(34, "/资料", "资料", true, 0, 1_700_000_000, null)

    @Test
    fun showsBrowserMetadataWhenTheEndpointReturns31030() = runBlocking {
        val selection = listOf(file, folder)
        val details = enrichFileMetadata(selection) { throw DriveError("31030", "百度网盘请求失败") }
        assertEquals(selection, details)
    }

    @Test
    fun enrichesValidPcsEntriesAndKeepsRejectedOrMissingEntries() = runBlocking {
        val selection = listOf(folder, file)
        val details = enrichFileMetadata(selection) {
            listOf(
                JSONObject("""{"fs_id":12,"path":"/资料/笔记.txt","size":256,"mtime":1800000000}"""),
                JSONObject("""{"path":"/资料","error_code":31030}"""),
            )
        }
        assertEquals(listOf(folder, file.copy(bytes = 256, modified = 1_800_000_000)), details)
    }

    @Test
    fun keepsStorageAndModificationTimesSeparate() = runBlocking {
        val listed = DriveFile.from(JSONObject("""{"fs_id":12,"path":"/笔记.txt","server_ctime":10,"local_ctime":5,"server_mtime":20}"""))
        val pcs = enrichFileMetadata(listOf(listed)) {
            listOf(JSONObject("""{"path":"/笔记.txt","ctime":40,"mtime":30}"""))
        }.single()
        assertEquals(40L, pcs.storedAt)
        assertEquals(30L, pcs.modified)
    }
}
