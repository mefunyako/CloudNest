package com.cloudnest.app.ui

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal fun Modifier.swipeTabs(index: Int, count: Int, change: (Int) -> Unit): Modifier = composed {
    val current by rememberUpdatedState(index)
    val onChange by rememberUpdatedState(change)
    pointerInput(count) {
        var distance = 0f
        detectHorizontalDragGestures(
            onDragStart = { distance = 0f },
            onHorizontalDrag = { _, delta -> distance += delta },
            onDragEnd = {
                if (abs(distance) >= 48.dp.toPx()) {
                    val next = (current + if (distance < 0) 1 else -1).coerceIn(0, count - 1)
                    if (next != current) onChange(next)
                }
            },
        )
    }
}
