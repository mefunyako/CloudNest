package com.cloudnest.app.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

internal const val TRANSFER_PROGRESS_INTERVAL_MS = 1_000L

// Sample outside the I/O workers so a slow notification cannot block the next
// request. Only the caller can report completion, after sync or server validation.
internal suspend fun transferWithProgress(
    start: Long,
    total: Long,
    progress: suspend (Long, Long) -> Unit,
    transfer: suspend CoroutineScope.(AtomicLong) -> Unit,
) = coroutineScope {
    val bytes = AtomicLong(start)
    progress(start, total)
    val work = async { transfer(bytes) }
    var last = start
    while (withTimeoutOrNull(TRANSFER_PROGRESS_INTERVAL_MS) { work.await() } == null) {
        val done = bytes.get()
        if (done > last && done < total) {
            progress(done, total)
            last = done
        }
    }
}
