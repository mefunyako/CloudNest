package com.cloudnest.app.transfer

internal const val TRANSFER_SPEED_WINDOW_MS = 3_000L

internal class TransferSpeed {
    private data class Sample(val bytes: Long, val time: Long)

    private val samples = ArrayDeque<Sample>()

    fun sample(bytes: Long, now: Long): Long {
        if (bytes < (samples.lastOrNull()?.bytes ?: bytes)) samples.clear()

        val cutoff = now - TRANSFER_SPEED_WINDOW_MS
        while (samples.size > 1 && samples[1].time <= cutoff) samples.removeFirst()

        samples.addLast(Sample(bytes, now))
        val baseline = samples.first()
        val elapsed = now - baseline.time
        return if (elapsed >= 1_000) ((bytes - baseline.bytes) * 1000.0 / elapsed).toLong() else 0L
    }
}
