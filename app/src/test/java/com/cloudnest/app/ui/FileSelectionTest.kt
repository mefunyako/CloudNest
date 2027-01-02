package com.cloudnest.app.ui

import com.cloudnest.app.data.DriveFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileSelectionTest {
    private val files = List(6) { index ->
        DriveFile(index.toLong(), "/file$index", "file$index", false, 0, 0, null)
    }

    @Test
    fun reversingDragDeselectsFilesOutsideTheNewRange() {
        val browser = FileBrowserState()
        browser.selectRange(files, anchor = 2, end = 5)
        assertEquals(files.subList(2, 6), browser.selectedFiles)

        browser.selectRange(files, anchor = 2, end = 3)
        assertEquals(files.subList(2, 4), browser.selectedFiles)

        browser.selectRange(files, anchor = 2, end = 0)
        assertEquals(files.subList(0, 3), browser.selectedFiles)
    }

    @Test
    fun uncheckingAllOrTheLastFileExitsSelection() {
        val browser = FileBrowserState()
        browser.select(listOf(files[4]))
        browser.toggleAll(files)
        assertEquals(files, browser.selectedFiles)

        browser.toggleAll(files)
        assertFalse(browser.selecting)
        assertTrue(browser.selectedFiles.isEmpty())

        browser.toggle(files[4], files)
        browser.toggle(files[1], files)
        assertEquals(listOf(files[1], files[4]), browser.selectedFiles)

        browser.toggle(files[4], files)
        browser.toggle(files[1], files)
        assertFalse(browser.selecting)
        assertTrue(browser.selectedFiles.isEmpty())
    }

    @Test
    fun refreshingKeepsOnlySelectedFilesStillInTheListing() {
        val browser = FileBrowserState()
        browser.select(listOf(files[1], files[3]))
        val renamed = files[3].copy(name = "updated")
        browser.retain(listOf(files[0], renamed))

        assertTrue(browser.selecting)
        assertEquals(listOf(renamed), browser.selectedFiles)
        browser.retain(emptyList())
        assertFalse(browser.selecting)
    }

    @Test
    fun deselectingTheLastTaskAlsoClosesDeleteConfirmation() {
        val selection = ListSelection<String>()
        selection.toggle("task")
        selection.action = FileCommand.Delete
        selection.toggle("task")
        assertFalse(selection.active)
        assertEquals(null, selection.action)
    }

    @Test
    fun refreshDropsInvisibleRowsAndClosesAnEmptyAction() {
        val selection = ListSelection<Long>()
        selection.select(setOf(1L, 2L))
        selection.action = FileCommand.Restore
        selection.retain(setOf(2L, 3L))
        assertEquals(setOf(2L), selection.ids)
        assertEquals(FileCommand.Restore, selection.action)
        selection.retain(emptySet())
        assertFalse(selection.active)
        assertEquals(null, selection.action)
    }
}
