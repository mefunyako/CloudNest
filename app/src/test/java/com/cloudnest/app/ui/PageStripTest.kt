package com.cloudnest.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PageStripTest {
    @Test
    fun nonAdjacentTabsSlideDirectlyInBothDirections() {
        val strip = PageStrip(initialPage = 0)
        val forward = strip.retarget(page = 2, position = 0f)
        assertEquals(1, forward)
        assertEquals(mapOf(0 to 0, 2 to 1), strip.slots)
        strip.settle(forward)

        val back = strip.retarget(page = 0, position = 1f)
        assertEquals(0, back)
        assertEquals(mapOf(0 to 0, 2 to 1), strip.slots)
        strip.settle(back)
        assertEquals(mapOf(0 to 0), strip.slots)
    }

    @Test
    fun interruptedSlideRetainsBothVisiblePagesAndAddsTheNewTargetNextToThem() {
        val strip = PageStrip(initialPage = 0)
        strip.retarget(page = 1, position = 0f)

        assertEquals(2, strip.retarget(page = 2, position = 0.4f))
        assertEquals(mapOf(0 to 0, 1 to 1, 2 to 2), strip.slots)
        assertEquals(0, strip.retarget(page = 0, position = 1.4f))
        assertEquals(mapOf(0 to 0, 1 to 1, 2 to 2), strip.slots)
    }

    @Test
    fun reversingBeforeTheFirstSlideEndsUsesTheExistingTargetSlot() {
        val strip = PageStrip(initialPage = 2)
        strip.retarget(page = 0, position = 0f)

        assertEquals(0, strip.retarget(page = 2, position = -0.6f))
        assertEquals(mapOf(0 to -1, 2 to 0), strip.slots)
    }
}

