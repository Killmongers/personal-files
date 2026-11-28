package com.swastik.files.ui

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.swastik.files.R
import com.swastik.files.core.CategoryCount
import com.swastik.files.core.FileCategory
import com.swastik.files.core.FileFormatter
import com.swastik.files.core.StorageSummary
import com.swastik.files.databinding.FragmentBrowseBinding
import com.swastik.files.databinding.ItemBrowseCategoryBinding

class BrowseFragment : Fragment() {
    private var _binding: FragmentBrowseBinding? = null
    private val binding get() = _binding!!

    private data class BrowseRowSpec(
        val key: String,
        val title: String,
        val iconRes: Int,
        val colorRes: Int,
        val category: FileCategory?,
        val isDownloads: Boolean = false,
    )

    private val specs = listOf(
        BrowseRowSpec("downloads", "Downloads", R.drawable.ic_download, R.color.cat_folder, null, isDownloads = true),
        BrowseRowSpec("images", "Images", R.drawable.ic_image, R.color.cat_image, FileCategory.IMAGES),
        BrowseRowSpec("videos", "Videos", R.drawable.ic_video, R.color.cat_video, FileCategory.VIDEOS),
        BrowseRowSpec("audio", "Audio", R.drawable.ic_audio, R.color.cat_audio, FileCategory.AUDIO),
        BrowseRowSpec("documents", "Documents", R.drawable.ic_document, R.color.cat_doc, FileCategory.DOCUMENTS),
        BrowseRowSpec("archives", "Archives", R.drawable.ic_archive, R.color.cat_archive, FileCategory.ARCHIVES),
        BrowseRowSpec("apks", "Apps (APKs)", R.drawable.ic_apk, R.color.cat_apk, FileCategory.APKS),
    )

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentBrowseBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.cardInternalStorage.setOnClickListener { host()?.openStorageRootFromBrowse() }
        binding.cardQuickSafe.setOnClickListener { host()?.openSafeFromBrowse(openTrash = false) }
        binding.cardQuickTrash.setOnClickListener { host()?.openSafeFromBrowse(openTrash = true) }
        host()?.syncBrowseFragment(this)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    fun render(
        summary: StorageSummary,
        counts: Map<FileCategory, CategoryCount>,
        vaultCount: Int,
        trashCount: Int,
        downloadsCount: Int,
    ) {
        if (_binding == null) return

        val usedStr = FileFormatter.formatBytes(summary.usedBytes)
        val totalStr = FileFormatter.formatBytes(summary.totalBytes)
        val freeStr = FileFormatter.formatBytes(summary.freeBytes)
        binding.tvStorageUsed.text = "$usedStr used of $totalStr"
        binding.tvStorageFree.text = "$freeStr free • 100% offline"
        val pct = if (summary.totalBytes > 0L) {
            ((summary.usedBytes * 100.0) / summary.totalBytes).toInt().coerceIn(0, 100)
        } else {
            0
        }
        binding.progressStorage.setProgressCompat(pct, false)

        binding.tvQuickSafeCount.text = if (vaultCount == 1) "1 encrypted file" else "$vaultCount encrypted files"
        binding.tvQuickTrashCount.text = if (trashCount == 1) "1 item" else "$trashCount items"

        binding.categoriesContainer.removeAllViews()
        val inflater = LayoutInflater.from(requireContext())
        val ctx = requireContext()
        for (spec in specs) {
            val rowBinding = ItemBrowseCategoryBinding.inflate(inflater, binding.categoriesContainer, false)
            val tint = ContextCompat.getColor(ctx, spec.colorRes)
            rowBinding.tvCatName.text = spec.title
            rowBinding.ivCatIcon.setImageResource(spec.iconRes)
            rowBinding.ivCatIcon.imageTintList = ColorStateList.valueOf(tint)
            rowBinding.iconBg.backgroundTintList = ColorStateList.valueOf((tint and 0x00FFFFFF) or 0x1E000000)

            if (spec.isDownloads) {
                rowBinding.tvCatMeta.text = if (downloadsCount == 1) "1 item" else "$downloadsCount items"
                rowBinding.root.setOnClickListener { host()?.openDownloadsFromBrowse() }
            } else {
                val cat = spec.category!!
                val stat = counts[cat]
                val c = stat?.count ?: 0
                val size = FileFormatter.formatBytes(stat?.totalBytes ?: 0L)
                rowBinding.tvCatMeta.text = "$c files • $size"
                rowBinding.root.setOnClickListener { host()?.openCategoryFromBrowse(cat) }
            }
            binding.categoriesContainer.addView(rowBinding.root)
        }
    }

    private fun host() = activity as? MainActivity

    companion object {
        fun newInstance() = BrowseFragment()
    }
}
