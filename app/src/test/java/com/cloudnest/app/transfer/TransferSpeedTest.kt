package com.cloudnest.app.transfer

import org.junit.Assert.assertEquals
import org.junit.Test

class TransferSpeedTest {
    @Test
    fun updatesEverySecondUsingTheLastTwoSeconds() {
        val speed = TransferSpeed()
        assertEquals(0L, speed.sample(0, 0))
        assertEquals(10_000L, speed.sample(10_000, 1_000))
        assertEquals(15_000L, speed.sample(30_000, 2_000))
        assertEquals(25_000L, speed.sample(60_000, 3_000))
        assertEquals(20_000L, speed.sample(70_000, 4_000))
    }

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
        assertEquals(30_750_000L, speed.sample(168_000_000, 3_500))
        assertEquals(12_000_000L, speed.sample(186_000_000, 5_000))
        assertEquals(12_000_000L, speed.sample(228_000_000, 8_500))
    }

    @Test
    fun countsOnlyThePartOfAnIrregularIntervalInsideTheWindow() {
        val speed = TransferSpeed()
        speed.sample(0, 0)
        speed.sample(20_000, 2_000)
        assertEquals(7_500L, speed.sample(25_000, 3_000))
        assertEquals(1_000L, speed.sample(35_000, 13_000))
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
