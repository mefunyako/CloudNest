package com.cloudnest.app.player

import com.cloudnest.app.data.DriveFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioQueueTest {
    private val first = track(1)
    private val second = track(2)
    private val third = track(3)
    private val files = listOf(first, second, third)

    @Test
    fun removingCurrentTrackKeepsItsPositionInThePlaybackOrder() {
        val queue = AudioQueue("account", second, files, removed = setOf(second.path))

        assertEquals(listOf(first, third), queue.entries)
        assertEquals(first, queue.adjacent(next = false))
        assertEquals(third, queue.adjacent(next = true))
    }

    @Test
    fun shuffleUsesOneOrderForBothDirectionsAndSkipsRemovedTracks() {
        val queue = AudioQueue("account", first, files, removed = setOf(second.path),
            shuffledOrder = listOf(third, second, first))

        assertEquals(third, queue.adjacent(next = false))
        assertNull(queue.adjacent(next = true))
        assertEquals(first, queue.shuffle().first())
        assertEquals(files.toSet(), queue.shuffle().toSet())
    }

    private fun track(id: Long) = DriveFile(id, "/music/$id.mp3", "$id.mp3", false, 0, 0, null)
}
