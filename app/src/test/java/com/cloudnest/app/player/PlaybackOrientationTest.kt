package com.cloudnest.app.player

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackOrientationTest {
    @Test
    fun displayOrientationIncludesRotationMetadata() {
        val landscape = video(1920, 1080)
        val rotated = landscape.buildUpon().setRotationDegrees(90).build()

        assertEquals(1920f / 1080f, requireNotNull(landscape.declaredVideoAspectRatio()), 0.0001f)
        assertEquals(1080f / 1920f, requireNotNull(rotated.declaredVideoAspectRatio()), 0.0001f)
    }

    @Test
    fun displayRatioIncludesPixelShape() {
        val anamorphic = video(720, 576).buildUpon().setPixelWidthHeightRatio(64f / 45f).build()

        assertEquals(16f / 9f, requireNotNull(anamorphic.declaredVideoAspectRatio()), 0.0001f)
    }

    @Test
    fun missingVideoDimensionsKeepOrientationUndetermined() {
        assertNull(video(Format.NO_VALUE, Format.NO_VALUE).declaredVideoAspectRatio())
        assertNull(Tracks.EMPTY.selectedVideoAspectRatio())
    }

    private fun video(width: Int, height: Int): Format =
        Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).setWidth(width).setHeight(height).build()
}
