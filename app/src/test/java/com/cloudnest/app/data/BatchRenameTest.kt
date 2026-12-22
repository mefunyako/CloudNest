package com.cloudnest.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchRenameTest {
    @Test
    fun appliesRulesInOrderToFileStemsAndTreatsDottedFoldersAsWholeNames() {
        val video = file("/media/RAW.clip.mkv")
        val folder = file("/media/RAW.clip", directory = true)
        val hidden = file("/media/.raw")
        val rules = listOf(RenameRule.Replace("raw", "cut"), RenameRule.Affix(true, "raw", "-"),
            RenameRule.Numbering(start = "7", digits = "3", before = false, format = "ep{num}", separator = "_"))
        val preview = previewBatchRename(listOf(video, folder, hidden), rules)

        assertTrue(preview.canRename)
        assertEquals(listOf(video to "raw-cut.clip_ep007.mkv", folder to "raw-cut.clip_ep008", hidden to "raw-.cut_ep009"),
            preview.changes)
        assertEquals("cut-cut.clip_ep007.mkv", previewBatchRename(listOf(video),
            listOf(rules[1], rules[0], rules[2])).entries.single().name)
    }

    @Test
    fun distinguishesLiteralFromRegexReplacementAndCanOptInToExtensionChanges() {
        val video = file("/a/a.A.mkv")
        val literal = RenameRule.Replace("a.", "${'$'}1", all = false)
        assertEquals("${'$'}1A.mkv", previewBatchRename(listOf(video), listOf(literal)).entries.single().name)

        val regex = RenameRule.Replace("(.*)\\.mkv$", "${'$'}1.mp4", regex = true, includeExtension = true)
        val affix = RenameRule.Affix(false, "final", "-")
        assertEquals("a.A-final.mp4", previewBatchRename(listOf(video), listOf(regex, affix)).entries.single().name)
        assertFalse(previewBatchRename(listOf(video), listOf(regex.copy(includeExtension = false))).canRename)
        assertFalse(previewBatchRename(listOf(video), listOf(literal.copy(search = "A.", matchCase = true))).canRename)
    }

    @Test
    fun flagsInvalidConfigurationsAndEmptyOrUnsafeTargets() {
        val video = file("/a/clip.mp4")
        val badPattern = RenameRule.Replace("[", regex = true)
        val prefix = RenameRule.Affix(true, "A")
        assertEquals(RenameRuleError(1, RenameIssue.InvalidPattern), previewBatchRename(listOf(video), listOf(prefix, badPattern)).ruleError)
        assertEquals(RenameIssue.InvalidReplacement, previewBatchRename(listOf(video),
            listOf(badPattern.copy(search = "clip", replacement = "${'$'}1"))).entries.single().issue)
        assertEquals(RenameIssue.InvalidDigits, previewBatchRename(listOf(video),
            listOf(RenameRule.Numbering(digits = "999"))).ruleError?.issue)
        for (replacement in listOf("", "../escape", "bad?name")) {
            val preview = previewBatchRename(listOf(video), listOf(RenameRule.Replace("clip", replacement)))
            assertEquals(RenameIssue.InvalidName, preview.entries.single().issue)
            assertFalse(preview.canRename)
        }
    }

    @Test
    fun removesUnicodeCharactersLiterallyAndNormalizesWhitespace() {
        val book = file("/books/  draft   😀-#?: title  .pdf")
        val cleaned = previewBatchRename(listOf(book), listOf(RenameRule.Cleanup(characters = "😀-#")))
        assertEquals("draft __ title.pdf", cleaned.entries.single().name)
    }

    @Test
    fun leavesUnmatchedNamesWithExistingWhitespaceAlone() {
        val video = file("/media/ keep.mkv")
        val preview = previewBatchRename(listOf(video), listOf(RenameRule.Replace("draft", "final")))
        assertEquals(video.name, preview.entries.single().name)
        assertFalse(preview.canRename)
    }

    @Test
    fun extractsEpisodesWithAnchorsAndSkipsFilesWithoutAnEpisode() {
        val first = file("/media/Series.S02E04.1080p.mkv")
        val second = file("/media/Series [08].mkv")
        val trailer = file("/media/Trailer.1080p.mkv")
        val rule = RenameRule.Episode(prefix = "Series ", season = "3", offset = "-1", digits = "2")
        val preview = previewBatchRename(listOf(first, second, trailer), listOf(rule))
        assertTrue(preview.canRename)
        assertEquals(listOf(first to "Series S03E03.mkv", second to "Series S03E07.mkv"), preview.changes)
        assertEquals(RenameIssue.EpisodeMissing, preview.entries.last().issue)

        val anchored = previewBatchRename(listOf(second), listOf(rule.copy(before = "[", after = "]", template = "第{episode}集")))
        assertEquals("第07集.mkv", anchored.entries.single().name)
        assertEquals(RenameIssue.EpisodeOutOfRange, previewBatchRename(listOf(first),
            listOf(rule.copy(offset = "-4"))).entries.single().issue)
    }

    @Test
    fun checksConflictsPerFolderIncludingUnchangedAndUnselectedItems() {
        val first = file("/a/one.mp4")
        val second = file("/a/two.mp4")
        val otherFolder = file("/b/two.mp4")
        val existing = file("/a/new.mp4")
        val rename = RenameRule.Replace("^(one|two)$", "new", regex = true)
        val duplicate = previewBatchRename(listOf(first, second), listOf(rename))
        assertTrue(duplicate.entries.all { it.issue == RenameIssue.DuplicateTarget })
        assertFalse(duplicate.canRename)

        val distinct = previewBatchRename(listOf(first, otherFolder), listOf(rename))
        assertTrue(distinct.canRename)
        assertEquals(listOf(first to "new.mp4", otherFolder to "new.mp4"), distinct.changes)

        val occupied = previewBatchRename(listOf(first, otherFolder), listOf(rename), listOf(existing))
        assertEquals(RenameIssue.OccupiedTarget, occupied.entries.first().issue)
        assertFalse(occupied.canRename)
        val unchanged = previewBatchRename(listOf(first, existing), listOf(rename))
        assertEquals(RenameIssue.OccupiedTarget, unchanged.entries.first().issue)
        assertFalse(unchanged.entries.last().changed)
    }

    @Test
    fun rejectsRenamingSelectedFoldersAndTheirDescendantsTogether() {
        val preview = previewBatchRename(listOf(file("/a", directory = true), file("/a/child")),
            listOf(RenameRule.Affix(false, "-new")))
        assertEquals(RenameIssue.NestedSelection, preview.selectionError)
        assertFalse(preview.canRename)
    }

    private fun file(path: String, directory: Boolean = false): DriveFile =
        DriveFile(0, path, path.substringAfterLast('/'), directory, 0, 0, null)
}
