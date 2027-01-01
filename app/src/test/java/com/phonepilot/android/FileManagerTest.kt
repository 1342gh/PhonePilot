package com.phonepilot.android

import com.phonepilot.android.files.FileDirEntry
import com.phonepilot.android.ui.FmPaneState
import com.phonepilot.android.ui.FmSortMode
import com.phonepilot.android.ui.visibleFmEntries
import org.junit.Assert.assertEquals
import org.junit.Test

class FileManagerTest {
    private val entries = listOf(
        FileDirEntry("b.txt", false, 100),
        FileDirEntry("A.txt", false, 50),
        FileDirEntry("dir", true, null)
    )

    @Test
    fun sortsDirectoriesFirstByNameAndReversesFiles() {
        val pane = FmPaneState(entries = entries)
        assertEquals(listOf("dir", "A.txt", "b.txt"), visibleFmEntries(pane).map { it.name })
        assertEquals(listOf("dir", "b.txt", "A.txt"), visibleFmEntries(pane.copy(sortAsc = false)).map { it.name })
    }

    @Test
    fun sortsFilesBySize() {
        val pane = FmPaneState(entries = entries, sortMode = FmSortMode.SIZE)
        assertEquals(listOf("dir", "A.txt", "b.txt"), visibleFmEntries(pane).map { it.name })
        assertEquals(listOf("dir", "b.txt", "A.txt"), visibleFmEntries(pane.copy(sortAsc = false)).map { it.name })
    }

    @Test
    fun filtersNamesLiterallyOrByRegex() {
        val pane = FmPaneState(entries = entries, query = "a")
        assertEquals(listOf("A.txt"), visibleFmEntries(pane).map { it.name })
        val regex = pane.copy(query = "^[ab]\\.txt$", useRegex = true)
        assertEquals(listOf("A.txt", "b.txt"), visibleFmEntries(regex).map { it.name })
    }
}
