package com.cloudnest.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween as animationTween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.unit.Constraints
import kotlin.math.abs
import kotlin.math.roundToInt

internal object CloudMotion {
    const val navigation = 260
    const val section = 210
    const val control = 160

    fun <T> tween(duration: Int) = animationTween<T>(duration, easing = FastOutSlowInEasing)
}

internal val LocalPageActive = compositionLocalOf { true }

internal fun Modifier.pageInteractions(active: Boolean): Modifier = if (active) this else
    clearAndSetSemantics { hideFromAccessibility() }.pointerInput(Unit) {
        awaitEachGesture {
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }

internal class PageStrip(initialPage: Int) {
    var slots by mutableStateOf(mapOf(initialPage to 0))
        private set
    private var target = initialPage

    fun retarget(page: Int, position: Float): Int {
        // Keep the pages already in view in place when a new tap interrupts the slide.
        val visible = slots.filterValues { abs(it - position) < 1f }
        val slot = visible[page] ?: if (page > target) {
            visible.values.max() + 1
        } else {
            visible.values.min() - 1
        }
        slots = visible + (page to slot)
        target = page
        return slot
    }

    fun settle(slot: Int) {
        slots = mapOf(target to slot)
    }
}

@Composable
internal fun SlidingPages(
    selected: Int, modifier: Modifier = Modifier, duration: Int = CloudMotion.navigation,
    travelFraction: Float = 1f,
    pageContent: @Composable (Int) -> Unit,
) {
    val strip = remember { PageStrip(selected) }
    val position = remember { Animatable(0f) }
    var visited by remember { mutableStateOf(setOf(selected)) }
    val pages = visited + selected
    val parentActive = LocalPageActive.current

    LaunchedEffect(selected) {
        visited = visited + selected
        val slot = strip.retarget(selected, position.value)
        position.animateTo(slot.toFloat(), CloudMotion.tween(duration))
        strip.settle(slot)
    }

    Layout(
        modifier = modifier.clipToBounds(),
        content = {
            pages.forEach { page ->
                key(page) {
                    val active = parentActive && page == selected
                    Box(Modifier.fillMaxSize().pageInteractions(active)) {
                        CompositionLocalProvider(LocalPageActive provides active) { pageContent(page) }
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val pageConstraints = Constraints.fixed(width, height)
        val visible = pages.zip(measurables).mapNotNull { (page, measurable) ->
            strip.slots[page]?.let { slot -> slot to measurable.measure(pageConstraints) }
        }
        layout(width, height) {
            val current = position.value
            visible.forEach { (slot, placeable) ->
                val distance = slot - current
                if (abs(distance) < 1f) {
                    val left = (distance * width * travelFraction).roundToInt()
                    if (travelFraction == 1f) placeable.placeRelative(left, 0)
                    else placeable.placeRelativeWithLayer(left, 0, zIndex = if (strip.slots[selected] == slot) 1f else 0f) {
                        alpha = 1f - abs(distance)
                    }
                }
            }
        }
    }
}

