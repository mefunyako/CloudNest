package com.cloudnest.app.transfer

internal const val TRANSFER_SPEED_STALE_MS = 3_000L
private const val AVERAGE_WINDOW_MS = 2_000L

internal class TransferSpeed {
    private data class Sample(val bytes: Long, val time: Long)

    private val samples = ArrayDeque<Sample>()

    fun sample(bytes: Long, now: Long): Long {
        val last = samples.lastOrNull()
        if (last != null && (bytes < last.bytes || now <= last.time)) samples.clear()

        val cutoff = now - AVERAGE_WINDOW_MS
        while (samples.size > 1 && samples[1].time <= cutoff) samples.removeFirst()

        samples.addLast(Sample(bytes, now))
        val baseline = samples.first()
        val elapsed = now - baseline.time
        if (elapsed < 1_000) return 0
        if (elapsed <= AVERAGE_WINDOW_MS) return ((bytes - baseline.bytes) * 1000.0 / elapsed).toLong()

        // Callbacks are irregular. Only count the fraction of the oldest interval
        // inside the window so a delayed update doesn't drop a whole burst at once.
        val next = samples[1]
        val fraction = (next.time - cutoff).toDouble() / (next.time - baseline.time)
        val recent = bytes - next.bytes + (next.bytes - baseline.bytes) * fraction
        return (recent * 1000 / AVERAGE_WINDOW_MS).toLong()
    }
}
