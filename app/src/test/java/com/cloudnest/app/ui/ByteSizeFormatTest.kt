package com.cloudnest.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class ByteSizeFormatTest {
    @Test
    fun formatsAccountTotalsWithBinaryUnits() {
        assertEquals("2 TB", formatByteSize(2_199_023_255_552L, Locale.SIMPLIFIED_CHINESE))
        assertEquals("16 TB", formatByteSize(17_592_186_044_416L, Locale.SIMPLIFIED_CHINESE))
        assertEquals("2 TB", formatByteSize(2_220_000_000_000L, Locale.SIMPLIFIED_CHINESE))
    }

    @Test
    fun formatsUsedSpaceAndKeepsFractionalCapacity() {
        assertEquals("0 B", formatByteSize(0, Locale.US))
        assertEquals("1.5 GB", formatByteSize(1_610_612_736L, Locale.US))
        assertEquals("2,5 TB", formatByteSize(2_748_779_069_440L, Locale.GERMANY))
    }

    @Test
    fun appliesBinaryConversionAcrossCapacityRanges() {
        val mebibyte = 1L shl 20
        val gibibyte = 1L shl 30
        val tebibyte = 1L shl 40
        val cases = listOf(
            1000L to "1000 B",
            1023L to "1023 B",
            1024L to "1 KB",
            mebibyte to "1 MB",
            gibibyte to "1 GB",
            (15 * mebibyte + mebibyte / 2) to "15.5 MB",
            (500 * gibibyte) to "500 GB",
            (1000 * gibibyte) to "1000 GB",
            tebibyte to "1 TB",
            (5 * tebibyte + 512 * gibibyte) to "5.5 TB",
            (8 * tebibyte) to "8 TB",
            (20 * tebibyte) to "20 TB",
            (1L shl 50) to "1 PB",
            (1L shl 60) to "1 EB",
            -mebibyte to "-1 MB",
        )
        for ((bytes, expected) in cases) {
            assertEquals("$bytes bytes", expected, formatByteSize(bytes, Locale.US))
        }
    }
}
