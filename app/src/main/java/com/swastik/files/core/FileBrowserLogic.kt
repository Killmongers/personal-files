package com.swastik.files.core

import java.io.File

/**
 * Pure JVM browsing, filtering, sorting, and non-overwriting destination naming helpers.
 */
object FileBrowserLogic {
    fun filterAndSort(
        entries: List<FileEntry>,
        query: String = "",
        showHidden: Boolean = false,
        sortOption: SortOption = SortOption(),
    ): List<FileEntry> {
        val q = query.trim().lowercase()
        val filtered = entries.filter { entry ->
            val hiddenOk = showHidden || !entry.isHidden
            val queryOk = q.isEmpty() || entry.name.lowercase().contains(q)
            hiddenOk && queryOk
        }

        val comparator = Comparator<FileEntry> { a, b ->
            // Folders always appear before files
            if (a.isDirectory != b.isDirectory) {
                return@Comparator if (a.isDirectory) -1 else 1
            }
            val raw = when (sortOption.field) {
                SortField.NAME -> a.name.compareTo(b.name, ignoreCase = true)
                SortField.DATE -> a.lastModifiedMs.compareTo(b.lastModifiedMs)
                SortField.SIZE -> a.sizeBytes.compareTo(b.sizeBytes)
            }
            val ordered = if (sortOption.direction == SortDirection.ASC) raw else -raw
            if (ordered != 0) ordered else a.name.compareTo(b.name, ignoreCase = true)
        }

        return filtered.sortedWith(comparator)
    }

    fun uniqueDestinationFile(targetDir: File, desiredName: String): File {
        val candidate = File(targetDir, desiredName)
        if (!candidate.exists()) return candidate

        val dot = desiredName.lastIndexOf('.')
        val stem = if (dot > 0) desiredName.substring(0, dot) else desiredName
        val suffix = if (dot > 0) desiredName.substring(dot) else ""

        var counter = 1
        while (true) {
            val alt = File(targetDir, "$stem ($counter)$suffix")
            if (!alt.exists()) return alt
            counter++
        }
    }

    fun buildBreadcrumbs(rootPath: String, currentPath: String): List<Pair<String, String>> {
        val rootNorm = rootPath.trimEnd('/')
        val currentNorm = currentPath.trimEnd('/')
        if (currentNorm == rootNorm || !currentNorm.startsWith(rootNorm)) {
            return listOf("Internal Storage" to rootNorm)
        }
        val crumbs = ArrayList<Pair<String, String>>()
        crumbs.add("Internal Storage" to rootNorm)
        val rel = currentNorm.removePrefix(rootNorm).trimStart('/')
        if (rel.isEmpty()) return crumbs

        var acc = rootNorm
        for (segment in rel.split('/')) {
            if (segment.isBlank()) continue
            acc = "$acc/$segment"
            crumbs.add(segment to acc)
        }
        return crumbs
    }
}
