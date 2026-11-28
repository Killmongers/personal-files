package com.swastik.files.security

import android.content.Context
import android.media.MediaScannerConnection
import com.swastik.files.core.FileBrowserLogic
import com.swastik.files.core.FileSecurityPolicy
import com.swastik.files.core.TrashEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * In-app Trash storage under filesDir/trash/ so accidental deletions can be restored cleanly.
 */
class TrashRepository(
    context: Context,
    private val cipher: KeystoreCipher,
) {
    private val appContext = context.applicationContext
    private val trashDir = File(appContext.filesDir, "trash").apply {
        mkdirs()
        File(this, ".nomedia").apply { if (!exists()) createNewFile() }
    }
    private val itemsDir = File(trashDir, "items").apply { mkdirs() }
    private val indexFile = File(trashDir, "trash_index.sealed")

    suspend fun listTrash(): List<TrashEntry> = withContext(Dispatchers.IO) {
        readManifest().sortedByDescending { it.trashedAtMs }
    }

    suspend fun getTrashCount(): Int = withContext(Dispatchers.IO) {
        readManifest().size
    }

    suspend fun moveToTrash(source: File): TrashEntry = withContext(Dispatchers.IO) {
        require(source.exists()) { "File not found" }
        val id = UUID.randomUUID().toString()
        val storedTarget = File(itemsDir, id)
        val totalSize = measureSize(source)
        val isDir = source.isDirectory

        if (!source.renameTo(storedTarget)) {
            source.copyRecursively(storedTarget, overwrite = true)
            source.deleteRecursively()
        }

        val entry = TrashEntry(
            id = id,
            originalName = source.name,
            originalPath = source.absolutePath,
            isDirectory = isDir,
            sizeBytes = totalSize,
            trashedAtMs = System.currentTimeMillis(),
        )
        val updated = readManifest().toMutableList().apply { add(entry) }
        writeManifest(updated)

        MediaScannerConnection.scanFile(appContext, arrayOf(source.absolutePath), null, null)
        entry
    }

    suspend fun restore(entry: TrashEntry, fallbackDir: File): File = withContext(Dispatchers.IO) {
        val stored = File(itemsDir, entry.id)
        require(stored.exists()) { "Trashed payload missing" }

        val origParent = File(entry.originalPath).parentFile
        val targetDir = origParent?.takeIf { it.exists() && it.isDirectory && it.canWrite() }
            ?: fallbackDir.apply { mkdirs() }
        val safeName = if (FileSecurityPolicy.isValidSingleFileName(entry.originalName)) {
            entry.originalName
        } else {
            "restored_${entry.id}"
        }
        val dest = FileBrowserLogic.uniqueDestinationFile(targetDir, safeName)

        if (!stored.renameTo(dest)) {
            stored.copyRecursively(dest, overwrite = true)
            stored.deleteRecursively()
        }

        val updated = readManifest().filterNot { it.id == entry.id }
        writeManifest(updated)

        MediaScannerConnection.scanFile(appContext, arrayOf(dest.absolutePath), null, null)
        dest
    }

    suspend fun deletePermanently(entry: TrashEntry) = withContext(Dispatchers.IO) {
        File(itemsDir, entry.id).deleteRecursively()
        val updated = readManifest().filterNot { it.id == entry.id }
        writeManifest(updated)
    }

    suspend fun emptyTrash() = withContext(Dispatchers.IO) {
        itemsDir.listFiles()?.forEach { it.deleteRecursively() }
        writeManifest(emptyList())
    }

    private fun measureSize(file: File): Long {
        if (file.isFile) return file.length()
        return file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun readManifest(): List<TrashEntry> {
        if (!indexFile.exists()) return emptyList()
        return try {
            val plain = cipher.unsealMetadata(indexFile.readBytes())
            val array = JSONArray(String(plain, Charsets.UTF_8))
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        TrashEntry(
                            id = obj.getString("id"),
                            originalName = obj.getString("name"),
                            originalPath = obj.getString("origPath"),
                            isDirectory = obj.optBoolean("isDir", false),
                            sizeBytes = obj.optLong("size", 0L),
                            trashedAtMs = obj.optLong("trashedAt", 0L),
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeManifest(entries: List<TrashEntry>) {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("name", entry.originalName)
                    put("origPath", entry.originalPath)
                    put("isDir", entry.isDirectory)
                    put("size", entry.sizeBytes)
                    put("trashedAt", entry.trashedAtMs)
                },
            )
        }
        val sealed = cipher.sealMetadata(array.toString().toByteArray(Charsets.UTF_8))
        val tmp = File(trashDir, "trash_index.sealed.tmp")
        tmp.writeBytes(sealed)
        if (!tmp.renameTo(indexFile)) {
            tmp.copyTo(indexFile, overwrite = true)
            tmp.delete()
        }
    }
}
