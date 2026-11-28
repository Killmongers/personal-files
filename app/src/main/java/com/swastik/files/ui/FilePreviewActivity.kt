package com.swastik.files.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.swastik.files.core.FileFormatter
import com.swastik.files.data.FileRepository
import com.swastik.files.databinding.ActivityPreviewBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Offline previewer for images, source/text files, and ZIP archives.
 * Enforces FLAG_SECURE for vault previews and deletes temporary decrypted copies on exit.
 */
class FilePreviewActivity : AppCompatActivity() {
    private lateinit var binding: ActivityPreviewBinding
    private var deleteOnExitPath: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val enforceSecure = intent.getBooleanExtra(EXTRA_SECURE_FLAG, true)
        if (enforceSecure) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        binding = ActivityPreviewBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val filePath = intent.getStringExtra(EXTRA_PATH).orEmpty()
        val displayName = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        if (intent.getBooleanExtra(EXTRA_DELETE_TEMP, false)) {
            deleteOnExitPath = filePath
        }

        binding.toolbarPreview.title = displayName.ifBlank { "Preview" }
        binding.toolbarPreview.setNavigationOnClickListener { finish() }

        val target = File(filePath)
        if (!target.exists() || !target.isFile) {
            showNotice("File cannot be read.")
            return
        }

        when {
            FileFormatter.isImageFile(displayName) -> loadImage(target)
            FileFormatter.isZipFile(displayName) -> loadZipSummary(target)
            FileFormatter.isTextPreviewable(displayName) -> loadText(target)
            else -> showNotice("Preview unavailable for this format.")
        }
    }

    override fun onDestroy() {
        deleteOnExitPath?.let { path ->
            runCatching { File(path).delete() }
        }
        super.onDestroy()
    }

    private fun loadImage(file: File) {
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { decodeSampledBitmap(file, 2048, 2048) }
            if (bmp == null) {
                showNotice("Unable to decode image.")
            } else {
                binding.ivPreviewImage.setImageBitmap(bmp)
                binding.ivPreviewImage.visibility = View.VISIBLE
            }
        }
    }

    private fun loadText(file: File) {
        lifecycleScope.launch {
            val content = withContext(Dispatchers.IO) {
                val maxBytes = 512 * 1024
                file.inputStream().buffered().use { input ->
                    val buf = ByteArray(minOf(file.length().toInt().coerceAtLeast(0), maxBytes))
                    val n = input.read(buf)
                    val text = if (n > 0) String(buf, 0, n, Charsets.UTF_8) else ""
                    if (file.length() > maxBytes) "$text\n\n… (truncated at 512 KB preview limit)" else text
                }
            }
            binding.tvPreviewText.text = content
            binding.scrollPreviewText.visibility = View.VISIBLE
        }
    }

    private fun loadZipSummary(file: File) {
        lifecycleScope.launch {
            val repo = FileRepository(this@FilePreviewActivity)
            val entries = runCatching { repo.listZipEntries(file) }.getOrNull()
            if (entries.isNullOrEmpty()) {
                showNotice("Archive is empty or unreadable.")
            } else {
                val summary = buildString {
                    appendLine("Archive contents (${entries.size} entries):")
                    appendLine()
                    for (entry in entries) {
                        val sizePart = if (entry.isDirectory) "<DIR>" else FileFormatter.formatBytes(entry.sizeBytes)
                        appendLine("• ${entry.name}  [$sizePart]")
                    }
                }
                binding.tvPreviewText.text = summary
                binding.scrollPreviewText.visibility = View.VISIBLE
            }
        }
    }

    private fun showNotice(msg: String) {
        binding.tvPreviewNotice.text = msg
        binding.tvPreviewNotice.visibility = View.VISIBLE
    }

    private fun decodeSampledBitmap(file: File, maxW: Int, maxH: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > maxW || bounds.outHeight / sample > maxH) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    companion object {
        private const val EXTRA_PATH = "extra_path"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_DELETE_TEMP = "extra_delete_temp"
        private const val EXTRA_SECURE_FLAG = "extra_secure_flag"

        fun intentForStorage(
            context: Context,
            filePath: String,
            displayName: String,
            enforceScreenSecure: Boolean,
        ): Intent = Intent(context, FilePreviewActivity::class.java).apply {
            putExtra(EXTRA_PATH, filePath)
            putExtra(EXTRA_TITLE, displayName)
            putExtra(EXTRA_DELETE_TEMP, false)
            putExtra(EXTRA_SECURE_FLAG, enforceScreenSecure)
        }

        fun intentForVaultTemp(
            context: Context,
            tempPath: String,
            displayName: String,
        ): Intent = Intent(context, FilePreviewActivity::class.java).apply {
            putExtra(EXTRA_PATH, tempPath)
            putExtra(EXTRA_TITLE, displayName)
            putExtra(EXTRA_DELETE_TEMP, true)
            putExtra(EXTRA_SECURE_FLAG, true)
        }
    }
}
