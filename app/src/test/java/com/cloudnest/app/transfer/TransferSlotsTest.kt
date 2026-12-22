package com.cloudnest.app.transfer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class TransferSlotsTest {
    @Test
    fun downloadsAndUploadsHaveIndependentAdjustableLimits() = runBlocking {
        val slots = TransferSlots(downloads = 1, uploads = 1)
        val release = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            slots.run(UUID.randomUUID(), TransferSlots.Task("download-1", false)) { release.await() }
        }
        val started = CompletableDeferred<Unit>()
        val second = launch(start = CoroutineStart.UNDISPATCHED) {
            slots.run(UUID.randomUUID(), TransferSlots.Task("download-2", false)) {
                started.complete(Unit)
                release.await()
            }
        }
        assertFalse(started.isCompleted)
        var uploaded = false
        slots.run(UUID.randomUUID(), TransferSlots.Task("upload-1", true)) { uploaded = true }
        assertTrue(uploaded)
        slots.setLimit(upload = false, count = 2)
        withTimeout(2000) { started.await() }
        slots.setLimit(upload = false, count = 1)
        val thirdStarted = CompletableDeferred<Unit>()
        val third = launch(start = CoroutineStart.UNDISPATCHED) {
            slots.run(UUID.randomUUID(), TransferSlots.Task("download-3", false)) { thirdStarted.complete(Unit) }
        }
        first.cancelAndJoin()
        assertFalse(thirdStarted.isCompleted)
        release.complete(Unit)
        withTimeout(2000) { thirdStarted.await() }
        second.join()
        third.join()
        assertTrue(slots.state.value.running.isEmpty())
    }

    @Test
    fun resumedAttemptsAndUploadsToTheSamePathWaitUntilPreviousWorkerStops() = runBlocking {
        val slots = TransferSlots(downloads = 3, uploads = 3)
        val release = CompletableDeferred<Unit>()
        val destination = "account" to "/照片.jpg"
        val original = launch(start = CoroutineStart.UNDISPATCHED) {
            slots.run(UUID.randomUUID(), TransferSlots.Task("original", true, destination)) { release.await() }
        }
        val resumed = CompletableDeferred<Unit>()
        val retry = launch(start = CoroutineStart.UNDISPATCHED) {
            slots.run(UUID.randomUUID(), TransferSlots.Task("original", true, destination)) { resumed.complete(Unit) }
        }
        val duplicate = CompletableDeferred<Unit>()
        val repeatUpload = launch(start = CoroutineStart.UNDISPATCHED) {
            slots.run(UUID.randomUUID(), TransferSlots.Task("another", true, destination)) { duplicate.complete(Unit) }
        }
        assertFalse(resumed.isCompleted)
        assertFalse(duplicate.isCompleted)
        original.cancelAndJoin()
        withTimeout(2000) { resumed.await(); duplicate.await() }
        retry.join()
        repeatUpload.join()
        assertTrue(slots.state.value.running.isEmpty())
    }
}
