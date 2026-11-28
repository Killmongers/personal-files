package com.swastik.files.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FileBrowserLogicTest {
    @Test
    fun filterAndSortPlacesDirectoriesFirstAndRespectsHiddenAndQuery() {
        val entries = listOf(
            FileEntry("/s/zeta.txt", "zeta.txt", false, 500, 100),
            FileEntry("/s/.secret", ".secret", false, 50, 200),
            FileEntry("/s/alpha.txt", "alpha.txt", false, 100, 300),
            FileEntry("/s/Docs", "Docs", true, 0, 50),
        )

        val defaultSorted = FileBrowserLogic.filterAndSort(entries, showHidden = false)
        assertEquals(listOf("Docs", "alpha.txt", "zeta.txt"), defaultSorted.map { it.name })

        val bySizeDesc = FileBrowserLogic.filterAndSort(
            entries,
            showHidden = true,
            sortOption = SortOption(SortField.SIZE, SortDirection.DESC),
        )
        assertEquals(listOf("Docs", "zeta.txt", "alpha.txt", ".secret"), bySizeDesc.map { it.name })

        val queried = FileBrowserLogic.filterAndSort(entries, query = "alp")
        assertEquals(listOf("alpha.txt"), queried.map { it.name })
    }

    @Test
    fun uniqueDestinationFileNeverOverwritesExistingFiles() {
        val tempDir = Files.createTempDirectory("unique_dest").toFile()
        try {
            File(tempDir, "notes.txt").createNewFile()
            val first = FileBrowserLogic.uniqueDestinationFile(tempDir, "notes.txt")
            assertEquals("notes (1).txt", first.name)
            first.createNewFile()

            val second = FileBrowserLogic.uniqueDestinationFile(tempDir, "notes.txt")
            assertEquals("notes (2).txt", second.name)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun buildBreadcrumbsSplitsRelativeSegments() {
        val crumbs = FileBrowserLogic.buildBreadcrumbs("/storage/emulated/0", "/storage/emulated/0/Download/Work")
        assertEquals(
            listOf(
                "Internal Storage" to "/storage/emulated/0",
                "Download" to "/storage/emulated/0/Download",
                "Work" to "/storage/emulated/0/Download/Work",
            ),
            crumbs,
        )
    }
}
