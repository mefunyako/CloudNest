package com.cloudnest.app.data

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class IncomingShareTest {
    private val checksum = "0123456789abcdef0123456789abcdef"
    private val file = DriveFile(42, "/分享/讲义.pdf", "讲义.pdf", false, 128, 0, null, md5 = checksum)

    @Test
    fun mergesDirectoriesForEveryPolicyAndProtectsMixedTypes() {
        val folder = file.copy(directory = true)
        for (policy in ShareConflict.entries) {
            assertEquals(ShareConflictAction.Merge, shareConflictAction(folder, folder, policy))
        }
        assertEquals(ShareConflictAction.KeepBoth, shareConflictAction(file, folder, ShareConflict.Overwrite))
        assertEquals(ShareConflictAction.KeepBoth, shareConflictAction(folder, file, ShareConflict.Overwrite))
        assertEquals(ShareConflictAction.Skip, shareConflictAction(file, folder, ShareConflict.Skip))
    }

    @Test
    fun smartRequiresBothVerifiedSizeAndMatchingChecksum() {
        assertEquals(ShareConflictAction.Skip, shareConflictAction(file, file.copy(md5 = checksum.uppercase()), ShareConflict.Smart))
        assertEquals(ShareConflictAction.KeepBoth, shareConflictAction(file, file.copy(bytes = 129), ShareConflict.Smart))
        assertEquals(ShareConflictAction.KeepBoth, shareConflictAction(file, file.copy(md5 = checksum.reversed()), ShareConflict.Smart))
        assertEquals(ShareConflictAction.CompareStaged, shareConflictAction(file, file.copy(md5 = null), ShareConflict.Smart))
        assertEquals(ShareConflictAction.CompareStaged, shareConflictAction(file, file.copy(hasKnownSize = false), ShareConflict.Smart))
        assertEquals(ShareConflictAction.Overwrite, shareConflictAction(file, file, ShareConflict.Overwrite))
        assertEquals(ShareConflictAction.KeepBoth, shareConflictAction(file, file, ShareConflict.KeepBoth))
        assertEquals(ShareConflictAction.Skip, shareConflictAction(file, file.copy(md5 = null), ShareConflict.Skip))
    }

    @Test
    fun smartChecksNameThenSizeBeforeReadingChecksums() {
        assertEquals(ShareConflictAction.KeepBoth, shareConflictAction(file, file.copy(name = "另一份.pdf"), ShareConflict.Smart))
        assertEquals(ShareConflictAction.KeepBoth, shareConflictAction(file, file.copy(name = "讲义.docx"), ShareConflict.Smart))
        assertEquals(ShareConflictAction.KeepBoth, shareConflictAction(file, file.copy(bytes = 129, md5 = null), ShareConflict.Smart))
        assertEquals(ShareConflictAction.CompareStaged,
            shareConflictAction(file, file.copy(hasKnownSize = false, md5 = checksum.reversed()), ShareConflict.Smart))
    }

    @Test
    fun checksumAndSizeCanBeFilledFromAccountMetadata() = runBlocking {
        val fromShare = DriveFile.from(JSONObject("""{"path":"/讲义.pdf","md5":"null"}"""))
        val fromAccount = enrichFileMetadata(listOf(fromShare)) {
            listOf(JSONObject("""{"path":"/讲义.pdf","size":0,"md5":"$checksum"}"""))
        }.single()
        assertEquals(ShareConflictAction.CompareStaged, shareConflictAction(fromAccount, fromShare, ShareConflict.Smart))
        assertEquals(ShareConflictAction.Skip, shareConflictAction(fromAccount, fromAccount, ShareConflict.Smart))
    }

    @Test
    fun copySuffixUsesFirstAvailableNumberBeforeFileExtension() {
        val names = mutableSetOf("讲义.pdf", "讲义(1).pdf", "讲义(3).pdf")
        assertEquals("讲义(2).pdf", nextShareCopyName(file, names))
        assertEquals("讲义(4).pdf", nextShareCopyName(file, names))
        assertEquals("课程.视频(1)", nextShareCopyName(file.copy(name = "课程.视频", directory = true), names))
        assertEquals(".nomedia(1)", nextShareCopyName(file.copy(name = ".nomedia"), names))
    }

    @Test
    fun historyIncludesOpenedLinksAndSeparatesTheThreeStatuses() {
        val saved = shareLink("saved")
        val unopenedTransfer = shareLink("unsaved")
        val expired = shareLink("expired")
        val history = IncomingShareHistory(
            opened = listOf(OpenedShare(saved, "已转存", 10, OpenedShareStatus.Available),
                OpenedShare(unopenedTransfer, "未转存", 20, OpenedShareStatus.Available, recent = false),
                OpenedShare(expired, "分享失效", 30, OpenedShareStatus.Available, expiresAt = 40)),
            transfers = listOf(ShareTransferRecord(saved, "已转存", "/资料", 50, 1, 0)),
        )
        assertEquals(listOf(TransferHistoryStatus.Saved, TransferHistoryStatus.Expired, TransferHistoryStatus.Unsaved),
            history.records(now = 60).map(TransferHistoryItem::status))
        assertEquals(unopenedTransfer, history.records(now = 60).last().link)
    }

    @Test
    fun repeatedTransfersUseOneLinkRecordAndDeletionDoesNotRestoreAnOldOpen() {
        val link = shareLink("duplicate")
        val opened = OpenedShare(link, "资料", 10, OpenedShareStatus.Available)
        val first = ShareTransferRecord(link, "资料", "/目标一", 20, 1, 0)
        val second = ShareTransferRecord(link, "资料", "/目标二", 30, 0, 0, "失败")
        val history = IncomingShareHistory(listOf(opened), listOf(second, first))
        val entry = history.records(now = 40).single()
        assertEquals(first, entry.transfer)
        assertEquals(30L, entry.time)
        val deleted = history.removing(listOf(entry))
        assertEquals(emptyList<TransferHistoryItem>(), deleted.records(now = 40))
        assertEquals(listOf(opened), deleted.opened)
        val reopened = deleted.copy(opened = listOf(opened.copy(time = 50)))
        assertEquals(TransferHistoryStatus.Unsaved, reopened.records(now = 60).single().status)
    }

    @Test
    fun sharePathsStartAtTheExportedFolderAndExcludeTheSendersDirectories() {
        val folder = file.copy(path = "/私有目录/学校/课程", name = "课程", directory = true)
        val roots = listOf(folder, file)
        assertEquals(listOf("/", folder.path, "${folder.path}/第一章"), sharePathFolders("${folder.path}/第一章", roots))
        assertEquals(listOf("/", folder.path), sharePathFolders(folder.path, roots))
        assertEquals(listOf("/"), sharePathFolders(parentPath(file.path), roots))
        assertEquals(listOf("/"), sharePathFolders("${folder.path}资料", roots))
    }

    @Test
    fun oldTransfersGetStableIdsAndKeepExtractionCodes() {
        val legacy = JSONObject("""{"link":"https://pan.baidu.com/s/1legacy?pwd=a3f9","target":"/目标","time":42,"saved":1}""")
        val record = checkNotNull(ShareTransferRecord.read(legacy))
        assertEquals(record, ShareTransferRecord.read(legacy))
        assertEquals(record, ShareTransferRecord.read(record.json()))
        assertEquals("a3f9", record.link.code)
    }

    private fun shareLink(slug: String) = checkNotNull(ShareLink.parse("https://pan.baidu.com/s/1$slug"))
}
