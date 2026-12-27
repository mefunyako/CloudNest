package com.cloudnest.app.transfer

import androidx.work.WorkInfo
import androidx.work.workDataOf
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class TransferSpecCacheTest {
    private val cache = TransferSpecCache()
    private val spec = TransferSpec(session = "one", name = "a", path = "/a")
    private val id = UUID.randomUUID()

    private fun work(value: TransferSpec, done: Long = 0) = WorkInfo(
        id, WorkInfo.State.RUNNING, setOf("account:" + value.session, "spec:" + value.json()),
        progress = workDataOf("done" to done),
    )

    @Test
    fun progressUpdatesReuseSpecAndUseLatestWorkInfo() {
        val original = cache.decode(listOf(work(spec))).single()
        val updated = cache.decode(listOf(work(spec, 42))).single()
        assertSame(original.spec, updated.spec)
        assertEquals(42L, updated.done)
    }

    @Test
    fun changedTagsAndRemovedWorkInvalidateCachedSpec() {
        val original = cache.decode(listOf(work(spec))).single()
        val changed = cache.decode(listOf(work(spec.copy(wifi = true)))).single()
        assertTrue(changed.spec.wifi)
        assertFalse(original.spec.wifi)
        cache.decode(emptyList())
        assertNotSame(changed.spec, cache.decode(listOf(work(changed.spec))).single().spec)
    }

    @Test
    fun malformedOrPausedEntryCannotHideOtherRecords() {
        val invalid = WorkInfo(id, WorkInfo.State.FAILED, setOf("spec:{"))
        val paused = WorkInfo(id, WorkInfo.State.FAILED, setOf("spec:" + spec.json()),
            outputData = workDataOf("paused" to true))
        assertEquals(spec, cache.decode(listOf(invalid, paused, work(spec))).single().spec)
    }
}
