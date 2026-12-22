package com.cloudnest.app.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FolderDownloadTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun folderKeepsOriginalFileNamesAndFindsEmptyDirectories() {
        val root = FolderEntry(emptyList())
        val paths = listOf("空目录/", "笔记/", "笔记/说明.txt").map { folderEntryPath("/上级/资料", "/上级/资料/$it") }
        assertEquals(listOf(listOf("空目录"), listOf("笔记"), listOf("笔记", "说明.txt")), paths)
        val entries = listOf(root, FolderEntry(paths[0]), FolderEntry(paths[1]), FolderEntry(paths[2], "content://media/file/1"))
        assertEquals(listOf(listOf("空目录")), emptyFolderPaths(entries))
        assertEquals(listOf(emptyList<String>()), emptyFolderPaths(listOf(root)))
        assertThrows(IllegalArgumentException::class.java) { folderEntryPath("/上级/资料", "/上级/资料2/说明.txt") }
        assertThrows(IllegalArgumentException::class.java) { folderEntryPath("/上级/资料", "/上级/资料/../说明.txt") }
    }

    @Test
    fun savedTasksPreserveFolderAndCreationTimeAcrossQueueRestarts() {
        val folder = TransferSpec(session = "account", name = "资料", path = "/资料", folder = true, createdAt = 1234)
        assertEquals(folder, TransferSpec.from(folder.json()))
        assertEquals("$DOWNLOAD_DIRECTORY/资料", TransferSpec.from(folder.json()).folderDirectory)

        val old = TransferSpec.from("""{"id":"old","session":"account","name":"file","path":"/file"}""")
        assertEquals(TransferSpec(id = "old", session = "account", name = "file", path = "/file", createdAt = 0), old)
    }

    @Test
    fun publicationRecordsSurviveRestartsAndOnlyRetryFailedDeletes() {
        val directory = temp.newFolder()
        FolderPublication(directory).apply { record("first"); record("second") }
        val reopened = FolderPublication(directory)
        assertNull(reopened.total)
        assertFalse(reopened.removeFiles { it == "first" })

        reopened.complete(12)
        val deleted = mutableListOf<String>()
        val completed = FolderPublication(directory)
        assertEquals(12L, completed.total)
        assertTrue(completed.removeFiles { deleted.add(it) })
        assertEquals(listOf("second"), deleted)
    }

    @Test
    fun pendingDestinationsSurviveLegacyCleanupAndRetries() {
        val directory = temp.newFolder()
        FolderPublication(directory).apply {
            record("legacy")
            writeDownloadRecord(file("kept"), "current")
            writeDownloadRecord(file("stale"), "old")
        }
        val reopened = FolderPublication(directory)
        assertTrue(reopened.removeLegacyFiles { it == "legacy" })
        assertEquals("current", reopened.file("kept").readText())
        assertTrue(reopened.removeUnlistedFiles(setOf("current")) { it == "old" })
        assertFalse(reopened.file("stale").exists())
        assertTrue(reopened.removeFiles { it == "current" })
    }
}
