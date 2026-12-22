package com.cloudnest.app.player

import androidx.annotation.OptIn
import androidx.media3.common.Metadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.ChapterFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(UnstableApi::class)
class PlaybackChaptersTest {
    @Test
    fun readsChapterFramesAlongsideOtherMetadata() {
        val title = TextInformationFrame("TIT2", null, listOf("片头"))
        val metadata = Metadata(
            TextInformationFrame("TALB", null, listOf("节目")),
            ChapterFrame("intro", 0, 4500, -1, -1, arrayOf(title)),
            ChapterFrame("invalid", -1, 0, -1, -1, emptyArray()),
            ChapterFrame("main", 4500, 10000, -1, -1, emptyArray()),
        )

        assertEquals(listOf(PlaybackChapter(0, "片头"), PlaybackChapter(4500, null)), metadata.playbackChapters())
    }
}
