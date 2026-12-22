package com.cloudnest.app.player

import androidx.annotation.OptIn
import androidx.media3.common.Metadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.ChapterFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame

internal data class PlaybackChapter(val positionMs: Long, val title: String?)

@OptIn(UnstableApi::class)
internal fun Metadata.playbackChapters(): List<PlaybackChapter> = buildList {
    for (index in 0 until length()) {
        val frame = this@playbackChapters[index] as? ChapterFrame ?: continue
        if (frame.startTimeMs < 0) continue
        val title = (0 until frame.subFrameCount).asSequence()
            .mapNotNull { frame.getSubFrame(it) as? TextInformationFrame }
            .firstOrNull { it.id == "TIT2" }?.values?.firstOrNull()?.takeIf(String::isNotBlank)
        add(PlaybackChapter(frame.startTimeMs.toLong(), title))
    }
}
