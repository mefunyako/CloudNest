package com.cloudnest.app.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

@OptIn(UnstableApi::class)
internal fun Tracks.selectedVideoAspectRatio(): Float? =
    groups.asSequence().filter { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
        .firstNotNullOfOrNull { group ->
            (0 until group.length).asSequence().filter(group::isTrackSelected)
                .firstNotNullOfOrNull { group.getTrackFormat(it).declaredVideoAspectRatio() }
        }

@OptIn(UnstableApi::class)
internal fun Format.declaredVideoAspectRatio(): Float? {
    if (width <= 0 || height <= 0) return null
    val pixelRatio = pixelWidthHeightRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
    val ratio = width.toFloat() / height * pixelRatio
    val displayRatio = if (rotationDegrees == 90 || rotationDegrees == 270) 1f / ratio else ratio
    return displayRatio.takeIf { it.isFinite() && it > 0f }
}
