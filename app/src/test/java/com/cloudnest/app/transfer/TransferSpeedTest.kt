package com.cloudnest.app.transfer

import org.junit.Assert.assertEquals
import org.junit.Test

class TransferSpeedTest {
    @Test
    fun averagesBurstsOverRecentSamples() {
        val speed = TransferSpeed()
        assertEquals(0L, speed.sample(0, 0))
        assertEquals(0L, speed.sample(52_500_000, 500))
        assertEquals(54_000_000L, speed.sample(54_000_000, 1_000))
        speed.sample(106_500_000, 1_500)
        speed.sample(108_000_000, 2_000)
        speed.sample(160_500_000, 2_500)
        assertEquals(54_000_000L, speed.sample(162_000_000, 3_000))
        assertEquals(38_500_000L, speed.sample(168_000_000, 3_500))
    }

    @Test
    fun startsFromTheRetainedBytesAfterProgressRollsBack() {
        val speed = TransferSpeed()
        assertEquals(0L, speed.sample(100_000_000, 0))
        assertEquals(20_000_000L, speed.sample(120_000_000, 1_000))
        assertEquals(0L, speed.sample(90_000_000, 1_500))
        assertEquals(0L, speed.sample(95_000_000, 2_000))
        assertEquals(10_000_000L, speed.sample(105_000_000, 3_000))
    }
}
