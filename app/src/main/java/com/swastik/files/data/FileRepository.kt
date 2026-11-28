package com.swastik.files.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.swastik.files.core.CategoryCount
import com.swastik.files.core.FileBrowserLogic
import com.swastik.files.core.FileCategory
import com.swastik.files.core.FileEntry
import com.swastik.files.core.FileFormatter
import com.swastik.files.core.FileSecurityPolicy
import com.swastik.files.core.SortOption
import com.swastik.files.core.StorageSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ZipItemSummary(
    val name: String,
    val sizeBytes: Long,
    val isDirectory: Boolean,
)

class FileRepository(private val context: Context) {
    private val appContext = context.applicationContext

    fun getRootDirectory(): File = Environment.getExternalStorageDirectory()

    fun getDownloadsDirectory(): File =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

    fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun getStorageSummary(): StorageSummary {
        return try {
            val stat = StatFs(getRootDirectory().path)
            val total = stat.totalBytes
            val free = stat.availableBytes
            StorageSummary(totalBytes = total, freeBytes = free, usedBytes = (total - free).coerceAtLeast(0L))
        } catch (_: Exception) {
            StorageSummary(0L, 0L, 0L)
        }
    }

    suspend fun listDirectory(
        dir: File,
        showHidden: Boolean,
        sortOption: SortOption,
        query: String = "",
    ): List<FileEntry> = withContext(Dispatchers.IO) {
        val raw = dir.listFiles() ?: return@withContext emptyList()
        val mapped = raw.map { file -> file.toEntry() }
        FileBrowserLogic.filterAndSort(mapped, query = query, showHidden = showHidden, sortOption = sortOption)
    }

    suspend fun loadCategoryFiles(
        category: FileCategory,
        showHidden: Boolean,
        sortOption: SortOption,
        limit: Int = 500,
    ): List<FileEntry> = withContext(Dispatchers.IO) {
        val fromMediaStore = when (category) {
            FileCategory.IMAGES -> queryMediaStore(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, limit)
            FileCategory.VIDEOS -> queryMediaStore(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, limit)
            FileCategory.AUDIO -> queryMediaStore(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, limit)
            else -> null
        }

        val entries = fromMediaStore ?: scanStorageForCategory(category, showHidden, limit)
        FileBrowserLogic.filterAndSort(entries, showHidden = showHidden, sortOption = sortOption)
    }

    suspend fun loadCategoryCounts(showHidden: Boolean): Map<FileCategory, CategoryCount> =
        withContext(Dispatchers.IO) {
            val buckets = HashMap<FileCategory, Pair<Int, Long>>()
            for (cat in FileCategory.entries) {
                buckets[cat] = 0 to 0L
            }
            walkReadableStorage(showHidden, limit = 6000) { file ->
                val cat = FileFormatter.classifyCategory(file.name, false)
                val (cnt, sum) = buckets[cat] ?: (0 to 0L)
                buckets[cat] = (cnt + 1) to (sum + file.length())
            }
            buckets.mapValues { (cat, pair) -> CategoryCount(cat, pair.first, pair.second) }
        }

    suspend fun searchStorage(
        query: String,
        showHidden: Boolean,
        sortOption: SortOption,
        limit: Int = 100,
    ): List<FileEntry> = withContext(Dispatchers.IO) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return@withContext emptyList()

        val matches = ArrayList<FileEntry>()
        val root = getRootDirectory()
        val queue = ArrayDeque<File>()
        queue.addLast(root)

        while (queue.isNotEmpty() && matches.size < limit) {
            ensureActive()
            val dir = queue.removeFirst()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                ensureActive()
                if (!showHidden && child.name.startsWith(".")) continue
                if (child.isDirectory && isRestrictedAndroidSubtree(child)) continue

                if (child.name.lowercase().contains(q)) {
                    matches.add(child.toEntry())
                    if (matches.size >= limit) break
                }
                if (child.isDirectory) {
                    queue.addLast(child)
                }
            }
        }
        FileBrowserLogic.filterAndSort(matches, showHidden = showHidden, sortOption = sortOption)
    }

    suspend fun createFolder(parentDir: File, folderName: String): File = withContext(Dispatchers.IO) {
        val trimmed = folderName.trim()
        require(FileSecurityPolicy.isValidSingleFileName(trimmed)) { "Invalid folder name" }
        val target = File(parentDir, trimmed)
        require(!target.exists()) { "A file or folder named '$trimmed' already exists" }
        check(target.mkdirs()) { "Unable to create folder" }
        target
    }

    suspend fun renameFile(source: File, newName: String): File = withContext(Dispatchers.IO) {
        val trimmed = newName.trim()
        require(FileSecurityPolicy.isValidSingleFileName(trimmed)) { "Invalid file name" }
        val parent = source.parentFile ?: throw IllegalStateException("Missing parent folder")
        val target = File(parent, trimmed)
        require(!target.exists()) { "'$trimmed' already exists" }
        check(source.renameTo(target)) { "Rename failed" }
        MediaScannerConnection.scanFile(appContext, arrayOf(source.absolutePath, target.absolutePath), null, null)
        target
    }

    suspend fun copyOrMove(
        sources: List<File>,
        destDir: File,
        move: Boolean,
    ): Int = withContext(Dispatchers.IO) {
        require(destDir.exists() && destDir.isDirectory) { "Destination folder does not exist" }
        val destCanonical = destDir.canonicalPath
        var processed = 0
        val pathsToScan = ArrayList<String>()

        for (src in sources) {
            ensureActive()
            if (!src.exists()) continue
            val srcCanonical = src.canonicalPath
            if (src.isDirectory && (destCanonical == srcCanonical || destCanonical.startsWith("$srcCanonical${File.separator}"))) {
                throw IllegalArgumentException("Cannot copy or move '${src.name}' into itself")
            }
            val target = FileBrowserLogic.uniqueDestinationFile(destDir, src.name)
            if (move) {
                if (!src.renameTo(target)) {
                    src.copyRecursively(target, overwrite = false)
                    src.deleteRecursively()
                }
                pathsToScan.add(src.absolutePath)
            } else {
                src.copyRecursively(target, overwrite = false)
            }
            pathsToScan.add(target.absolutePath)
            processed++
        }

        if (pathsToScan.isNotEmpty()) {
            MediaScannerConnection.scanFile(appContext, pathsToScan.toTypedArray(), null, null)
        }
        processed
    }

    suspend fun compressToZip(sources: List<File>, destDir: File, zipFileName: String): File =
        withContext(Dispatchers.IO) {
            val cleanName = zipFileName.trim().let { if (it.endsWith(".zip", ignoreCase = true)) it else "$it.zip" }
            require(FileSecurityPolicy.isValidSingleFileName(cleanName)) { "Invalid archive name" }
            val destZip = FileBrowserLogic.uniqueDestinationFile(destDir, cleanName)
            val tmpZip = File(destDir, ".zip_${System.currentTimeMillis()}.tmp")

            try {
                ZipOutputStream(BufferedOutputStream(FileOutputStream(tmpZip))).use { zos ->
                    val buffer = ByteArray(32 * 1024)
                    for (src in sources) {
                        ensureActive()
                        if (!src.exists()) continue
                        addEntryToZip(zos, src, src.name, buffer)
                    }
                }
                if (!tmpZip.renameTo(destZip)) {
                    tmpZip.copyTo(destZip, overwrite = true)
                    tmpZip.delete()
                }
            } catch (ex: Exception) {
                tmpZip.delete()
                throw ex
            }

            MediaScannerConnection.scanFile(appContext, arrayOf(destZip.absolutePath), null, null)
            destZip
        }

    suspend fun extractZipSafely(zipFile: File, destParentDir: File): File = withContext(Dispatchers.IO) {
        val folderBase = zipFile.nameWithoutExtension.ifBlank { "extracted" }
        val extractRoot = FileBrowserLogic.uniqueDestinationFile(destParentDir, folderBase)
        check(extractRoot.mkdirs()) { "Unable to create extraction folder" }

        val buffer = ByteArray(32 * 1024)
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                ensureActive()
                val safeTarget = FileSecurityPolicy.resolveSafeChildPath(extractRoot, entry.name)
                if (entry.isDirectory) {
                    safeTarget.mkdirs()
                } else {
                    safeTarget.parentFile?.mkdirs()
                    BufferedOutputStream(FileOutputStream(safeTarget)).use { out ->
                        var len = zis.read(buffer)
                        while (len > 0) {
                            out.write(buffer, 0, len)
                            len = zis.read(buffer)
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        MediaScannerConnection.scanFile(appContext, arrayOf(extractRoot.absolutePath), null, null)
        extractRoot
    }

    suspend fun listZipEntries(zipFile: File, limit: Int = 300): List<ZipItemSummary> =
        withContext(Dispatchers.IO) {
            val items = ArrayList<ZipItemSummary>()
            ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
                var entry: ZipEntry? = zis.nextEntry
                while (entry != null && items.size < limit) {
                    items.add(ZipItemSummary(entry.name, maxOf(0L, entry.size), entry.isDirectory))
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            items
        }

    private fun addEntryToZip(zos: ZipOutputStream, file: File, entryName: String, buffer: ByteArray) {
        if (file.isDirectory) {
            val dirEntry = if (entryName.endsWith("/")) entryName else "$entryName/"
            zos.putNextEntry(ZipEntry(dirEntry))
            zos.closeEntry()
            file.listFiles()?.forEach { child ->
                addEntryToZip(zos, child, "$dirEntry${child.name}", buffer)
            }
            return
        }
        zos.putNextEntry(ZipEntry(entryName))
        BufferedInputStream(FileInputStream(file)).use { input ->
            var len = input.read(buffer)
            while (len > 0) {
                zos.write(buffer, 0, len)
                len = input.read(buffer)
            }
        }
        zos.closeEntry()
    }

    private fun scanStorageForCategory(
        category: FileCategory,
        showHidden: Boolean,
        limit: Int,
    ): List<FileEntry> {
        val matches = ArrayList<FileEntry>()
        walkReadableStorage(showHidden, limit = 6000) { file ->
            if (matches.size < limit && FileFormatter.classifyCategory(file.name, false) == category) {
                matches.add(file.toEntry())
            }
        }
        return matches
    }

    private fun walkReadableStorage(
        showHidden: Boolean,
        limit: Int,
        onFile: (File) -> Unit,
    ) {
        val root = getRootDirectory()
        val queue = ArrayDeque<File>()
        queue.addLast(root)
        var visited = 0

        while (queue.isNotEmpty() && visited < limit) {
            val dir = queue.removeFirst()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (!showHidden && child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    if (!isRestrictedAndroidSubtree(child)) {
                        queue.addLast(child)
                    }
                } else if (child.isFile) {
                    onFile(child)
                    visited++
                    if (visited >= limit) break
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun queryMediaStore(uri: android.net.Uri, limit: Int): List<FileEntry>? {
        val projection = arrayOf(
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
        )
        return try {
            val list = ArrayList<FileEntry>()
            appContext.contentResolver.query(
                uri,
                projection,
                null,
                null,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
            )?.use { cursor ->
                val dataIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val dateIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                while (cursor.moveToNext() && list.size < limit) {
                    val path = if (dataIdx >= 0) cursor.getString(dataIdx) else null
                    if (path.isNullOrBlank()) continue
                    val file = File(path)
                    if (!file.exists()) continue
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty().ifBlank { file.name } else file.name
                    val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else file.length()
                    val modMs = if (dateIdx >= 0) cursor.getLong(dateIdx) * 1000L else file.lastModified()
                    list.add(
                        FileEntry(
                            path = file.absolutePath,
                            name = name,
                            isDirectory = false,
                            sizeBytes = size,
                            lastModifiedMs = modMs,
                            category = FileFormatter.classifyCategory(name),
                        ),
                    )
                }
            }
            list
        } catch (_: Exception) {
            null
        }
    }

    private fun isRestrictedAndroidSubtree(dir: File): Boolean {
        val parentName = dir.parentFile?.name
        return parentName == "Android" && (dir.name == "data" || dir.name == "obb")
    }

    private fun File.toEntry(): FileEntry {
        val dir = isDirectory
        val children = if (dir) (list()?.size ?: 0) else 0
        return FileEntry(
            path = absolutePath,
            name = name,
            isDirectory = dir,
            sizeBytes = if (dir) 0L else length(),
            lastModifiedMs = lastModified(),
            childCount = children,
            category = FileFormatter.classifyCategory(name, dir),
        )
    }
}
