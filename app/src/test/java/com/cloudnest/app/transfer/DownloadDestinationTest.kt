package com.cloudnest.app.transfer

import com.cloudnest.app.data.DriveFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadDestinationTest {
    @Test
    fun batchUsesOnlyTheImmediateParentOfEachFile() {
        val files = listOf(file("/上级/资料/笔记.txt"), file("/项目/图片/照片.png"), file("/根目录文件.txt"))
        val paths = downloadSpecs("account", files, wifi = false).map(TransferSpec::downloadDirectory)

        assertEquals(listOf("$DOWNLOAD_DIRECTORY/资料", "$DOWNLOAD_DIRECTORY/图片", DOWNLOAD_DIRECTORY), paths)
        assertEquals(DOWNLOAD_DIRECTORY, downloadSpecs("account", files.take(1), wifi = false).single().downloadDirectory)
    }

    @Test
    fun folderUsesItsOwnNameAndRetainsDestinationWhenResuming() {
        val folder = file("/上级/资料", directory = true)
        val child = file("/上级/资料/子目录/笔记.txt")
        val spec = downloadSpecs("account", listOf(folder, child), wifi = true).single()

        assertEquals("$DOWNLOAD_DIRECTORY/资料", spec.downloadDirectory)
        assertEquals(spec, TransferSpec.from(spec.json()))
    }

    @Test
    fun destinationCannotAddPathLevelsFromInvalidFolderNames() {
        val spec = downloadSpecs("account", listOf(file("/资料", directory = true).copy(name = "资料/旧\\版")), wifi = false).single()

        assertEquals("$DOWNLOAD_DIRECTORY/资料_旧_版", spec.downloadDirectory)
        assertEquals(DOWNLOAD_DIRECTORY, spec.copy(downloadSubfolder = "..").downloadDirectory)
    }

    @Test
    fun queuedDownloadKeepsItsThumbnailAcrossRestarts() {
        val thumbnail = "https://pcsdata.baidu.com/thumb/preview"
        val photo = file("/图片/照片.png").copy(thumbnail = thumbnail)
        val spec = downloadSpecs("account", listOf(photo), wifi = true).single()

        assertEquals(thumbnail, TransferSpec.from(spec.json()).thumbnail)
        assertNull(downloadSpecs("account", listOf(photo.copy(thumbnail = thumbnail + "x".repeat(2048))),
            wifi = true).single().thumbnail)
    }

    private fun file(path: String, directory: Boolean = false) = DriveFile(
        id = 1, path = path, name = path.substringAfterLast('/'), directory = directory, bytes = 10, modified = 0, thumbnail = null,
    )
}
