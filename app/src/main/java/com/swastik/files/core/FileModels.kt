package com.swastik.files.core

enum class FileCategory(val label: String) {
    IMAGES("Images"),
    VIDEOS("Videos"),
    AUDIO("Audio"),
    DOCUMENTS("Documents"),
    ARCHIVES("Archives"),
    APKS("Apps (APKs)"),
    OTHER("Other"),
}

enum class SortField {
    NAME,
    DATE,
    SIZE,
}

enum class SortDirection {
    ASC,
    DESC,
}

data class SortOption(
    val field: SortField = SortField.NAME,
    val direction: SortDirection = SortDirection.ASC,
)

data class FileEntry(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val childCount: Int = 0,
    val category: FileCategory = FileCategory.OTHER,
    val isHidden: Boolean = name.startsWith("."),
)

data class VaultEntry(
    val id: String,
    val originalName: String,
    val originalParentPath: String,
    val originalSizeBytes: Long,
    val addedAtMs: Long,
    val category: FileCategory,
)

data class TrashEntry(
    val id: String,
    val originalName: String,
    val originalPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val trashedAtMs: Long,
)

data class StorageSummary(
    val totalBytes: Long,
    val freeBytes: Long,
    val usedBytes: Long,
)

data class CategoryCount(
    val category: FileCategory,
    val count: Int,
    val totalBytes: Long,
)
