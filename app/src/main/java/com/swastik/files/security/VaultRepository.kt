package com.swastik.files.security

import android.content.Context
import android.media.MediaScannerConnection
import com.swastik.files.core.FileBrowserLogic
import com.swastik.files.core.FileCategory
import com.swastik.files.core.FileFormatter
import com.swastik.files.core.FileSecurityPolicy
import com.swastik.files.core.VaultEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Manages the encrypted Safe Folder inside app-private filesDir/vault/.
 * Files are streamed through AES-256-GCM chunks and indexed in a Keystore-sealed manifest.
 */
class VaultRepository(
    context: Context,
    private val cipher: KeystoreCipher,
) {
    private val appContext = context.applicationContext
    private val vaultDir = File(appContext.filesDir, "vault").apply {
        mkdirs()
        File(this, ".nomedia").apply { if (!exists()) createNewFile() }
    }
    private val blobsDir = File(vaultDir, "blobs").apply { mkdirs() }
    private val previewCacheDir = File(appContext.cacheDir, "secure_preview")
    private val indexFile = File(vaultDir, "index.sealed")

    suspend fun listEntries(): List<VaultEntry> = withContext(Dispatchers.IO) {
        readManifestInternal().sortedByDescending { it.addedAtMs }
    }

    suspend fun getEntryCount(): Int = withContext(Dispatchers.IO) {
        readManifestInternal().size
    }

    suspend fun lockFileToVault(sourceFile: File): VaultEntry = withContext(Dispatchers.IO) {
        require(sourceFile.exists() && sourceFile.isFile) { "Only regular files can be moved to Safe Folder" }

        val id = UUID.randomUUID().toString()
        val blobFile = File(blobsDir, "$id.enc")
        val tmpBlob = File(blobsDir, "$id.tmp")

        cipher.encryptFile(sourceFile, tmpBlob)
        if (!tmpBlob.renameTo(blobFile)) {
            tmpBlob.copyTo(blobFile, overwrite = true)
            tmpBlob.delete()
        }

        val entry = VaultEntry(
            id = id,
            originalName = sourceFile.name,
            originalParentPath = sourceFile.parentFile?.absolutePath.orEmpty(),
            originalSizeBytes = sourceFile.length(),
            addedAtMs = System.currentTimeMillis(),
            category = FileFormatter.classifyCategory(sourceFile.name),
        )

        val updated = readManifestInternal().toMutableList().apply { add(entry) }
        writeManifestInternal(updated)

        val oldPath = sourceFile.absolutePath
        sourceFile.delete()
        MediaScannerConnection.scanFile(appContext, arrayOf(oldPath), null, null)
        entry
    }

    suspend fun unlockFromVault(entry: VaultEntry, fallbackDir: File): File = withContext(Dispatchers.IO) {
        val blobFile = File(blobsDir, "${entry.id}.enc")
        require(blobFile.exists()) { "Encrypted vault blob missing" }

        val preferredDir = entry.originalParentPath
            .takeIf { it.isNotBlank() }
            ?.let(::File)
            ?.takeIf { it.exists() && it.isDirectory && it.canWrite() }
            ?: fallbackDir.apply { mkdirs() }

        val safeName = if (FileSecurityPolicy.isValidSingleFileName(entry.originalName)) {
            entry.originalName
        } else {
            "restored_${entry.id}"
        }
        val destFile = FileBrowserLogic.uniqueDestinationFile(preferredDir, safeName)
        val tmpDest = File(preferredDir, ".unlock_${entry.id}.tmp")

        try {
            cipher.decryptFile(blobFile, tmpDest)
            if (!tmpDest.renameTo(destFile)) {
                tmpDest.copyTo(destFile, overwrite = true)
                tmpDest.delete()
            }
        } catch (ex: Exception) {
            tmpDest.delete()
            throw ex
        }

        val updated = readManifestInternal().filterNot { it.id == entry.id }
        writeManifestInternal(updated)
        blobFile.delete()

        MediaScannerConnection.scanFile(appContext, arrayOf(destFile.absolutePath), null, null)
        destFile
    }

    suspend fun decryptToPreviewFile(entry: VaultEntry): File = withContext(Dispatchers.IO) {
        val blobFile = File(blobsDir, "${entry.id}.enc")
        require(blobFile.exists()) { "Encrypted vault blob missing" }

        val dir = File(previewCacheDir, entry.id).apply { mkdirs() }
        val safeName = if (FileSecurityPolicy.isValidSingleFileName(entry.originalName)) {
            entry.originalName
        } else {
            "preview"
        }
        val target = File(dir, safeName)
        cipher.decryptFile(blobFile, target)
        target
    }

    suspend fun deletePermanently(entry: VaultEntry) = withContext(Dispatchers.IO) {
        File(blobsDir, "${entry.id}.enc").delete()
        val updated = readManifestInternal().filterNot { it.id == entry.id }
        writeManifestInternal(updated)
    }

    fun clearPreviewCache() {
        previewCacheDir.deleteRecursively()
    }

    private fun readManifestInternal(): List<VaultEntry> {
        if (!indexFile.exists()) return emptyList()
        return try {
            val plain = cipher.unsealMetadata(indexFile.readBytes())
            val array = JSONArray(String(plain, Charsets.UTF_8))
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val cat = runCatching { FileCategory.valueOf(obj.optString("category", "OTHER")) }
                        .getOrDefault(FileCategory.OTHER)
                    add(
                        VaultEntry(
                            id = obj.getString("id"),
                            originalName = obj.getString("name"),
                            originalParentPath = obj.optString("parent", ""),
                            originalSizeBytes = obj.optLong("size", 0L),
                            addedAtMs = obj.optLong("addedAt", 0L),
                            category = cat,
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeManifestInternal(entries: List<VaultEntry>) {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("name", entry.originalName)
                    put("parent", entry.originalParentPath)
                    put("size", entry.originalSizeBytes)
                    put("addedAt", entry.addedAtMs)
                    put("category", entry.category.name)
                },
            )
        }
        val sealed = cipher.sealMetadata(array.toString().toByteArray(Charsets.UTF_8))
        val tmp = File(vaultDir, "index.sealed.tmp")
        tmp.writeBytes(sealed)
        if (!tmp.renameTo(indexFile)) {
            tmp.copyTo(indexFile, overwrite = true)
            tmp.delete()
        }
    }
}
