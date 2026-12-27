package com.cloudnest.app.ui

import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.DrivePage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class PagesTest {
    private val first = DriveFile(1, "/a", "a", false, 1, 0, null)
    private val second = first.copy(id = 2, path = "/b", name = "b")
    private val pages = Pages(DriveFile::path)

    @Test
    fun failedRefreshAtEndKeepsRowsAndRetriesPageOne() = runBlocking {
        pages.load { DrivePage(listOf(first), false) }
        pages.load(reset = true) { throw IOException("offline") }
        assertEquals(listOf(first), pages.files)
        assertEquals("offline", pages.error)

        pages.load {
            assertEquals(1, it)
            DrivePage(listOf(second), false)
        }
        assertEquals(listOf(second), pages.files)
        assertNull(pages.error)
        pages.load { throw AssertionError("end reached") }
    }

    @Test
    fun retryAppendsOnlyNewPathsAndKeepsOldSnapshot() = runBlocking {
        pages.load { DrivePage(listOf(first, first), true) }
        val original = pages.files
        pages.load { throw IOException("retry") }
        pages.load {
            assertEquals(2, it)
            DrivePage(listOf(first, second, second), false)
        }
        assertEquals(listOf(first), original)
        assertEquals(listOf(first, second), pages.files)
        assertFalse(pages.more)
    }

    @Test
    fun refreshSupersedesPendingPageAndIgnoresItsLateResult() = runBlocking {
        pages.load { DrivePage(listOf(first), true) }
        val gate = CompletableDeferred<Unit>()
        val pending = launch(start = CoroutineStart.UNDISPATCHED) {
            pages.load {
                gate.await()
                DrivePage(listOf(second), true)
            }
        }
        pages.load { throw AssertionError("duplicate request") }
        pages.load(reset = true) { DrivePage(emptyList(), false) }
        gate.complete(Unit)
        pending.join()
        assertTrue(pages.files.isEmpty())
        assertFalse(pages.more)
        assertFalse(pages.loading)
    }

    @Test
    fun cancellationIsNotDisplayedAsAnError() = runBlocking {
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            pages.load { kotlinx.coroutines.awaitCancellation() }
        }
        job.cancelAndJoin()
        assertFalse(pages.loading)
        assertNull(pages.error)
    }

    @Test
    fun recycleKeepsDistinctIdsOnSamePathAndStopsOnRepeatedPage() = runBlocking {
        val bin = Pages(DriveFile::id, stopOnRepeatedPage = true)
        val samePath = first.copy(id = 3)
        bin.load { DrivePage(listOf(first, samePath), true) }
        bin.load { DrivePage(listOf(first), true) }
        assertEquals(listOf(first, samePath), bin.files)
        assertFalse(bin.more)
    }

    @Test
    fun folderPickerCanSkipPagesWithoutDirectories() = runBlocking {
        pages.load { DrivePage(emptyList(), true) }
        pages.load { DrivePage(emptyList(), true) }
        pages.load {
            assertEquals(3, it)
            DrivePage(listOf(first.copy(directory = true)), false)
        }
        assertTrue(pages.files.single().directory)
    }
}
