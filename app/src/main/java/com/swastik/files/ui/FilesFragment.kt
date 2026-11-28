package com.swastik.files.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.swastik.files.R
import com.swastik.files.core.FileBrowserLogic
import com.swastik.files.core.FileCategory
import com.swastik.files.core.FileEntry
import com.swastik.files.core.SortDirection
import com.swastik.files.core.SortField
import com.swastik.files.core.SortOption
import com.swastik.files.databinding.FragmentFilesBinding
import java.io.File

class FilesFragment : Fragment() {
    private var _binding: FragmentFilesBinding? = null
    private val binding get() = _binding!!

    private var entries: List<FileEntry> = emptyList()
    private var isGridMode: Boolean = false
    private var selectedPaths: LinkedHashSet<String> = linkedSetOf()

    private val adapter by lazy {
        FilesAdapter(
            onClick = { entry ->
                if (selectedPaths.isNotEmpty()) {
                    toggleSelection(entry.path)
                } else if (entry.isDirectory) {
                    host()?.openDirectoryFromFragment(File(entry.path))
                } else {
                    host()?.openFileFromFragment(entry)
                }
            },
            onLongClick = { entry ->
                toggleSelection(entry.path)
            },
            onMoreClick = { entry, anchor ->
                host()?.showSingleFileMenu(entry, anchor)
            },
        )
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentFilesBinding.inflate(inflater, container, false)
        binding.rvFiles.layoutManager = LinearLayoutManager(requireContext())
        binding.rvFiles.adapter = adapter
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.btnSort.setOnClickListener { showSortPopup(it) }
        binding.btnToggleLayout.setOnClickListener { host()?.toggleGridMode() }
        binding.btnNewFolder.setOnClickListener { host()?.promptCreateFolder() }
        host()?.syncFilesFragment(this)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    fun render(
        rootDir: File,
        currentDir: File,
        activeCategory: FileCategory?,
        items: List<FileEntry>,
        gridMode: Boolean,
        sortOption: SortOption,
        hasStorageAccess: Boolean,
    ) {
        if (_binding == null) return
        entries = items

        if (isGridMode != gridMode) {
            isGridMode = gridMode
            binding.rvFiles.layoutManager = if (gridMode) {
                GridLayoutManager(requireContext(), 3)
            } else {
                LinearLayoutManager(requireContext())
            }
            adapter.isGridMode = gridMode
        }
        binding.btnToggleLayout.setImageResource(
            if (gridMode) R.drawable.ic_list_view else R.drawable.ic_grid_view,
        )
        binding.btnNewFolder.visibility = if (activeCategory == null) View.VISIBLE else View.GONE

        renderBreadcrumbs(rootDir, currentDir, activeCategory)

        val sortLabel = when (sortOption.field) {
            SortField.NAME -> "Name"
            SortField.DATE -> "Date"
            SortField.SIZE -> "Size"
        } + if (sortOption.direction == SortDirection.ASC) " ↑" else " ↓"
        val itemCountLabel = if (items.size == 1) "1 item" else "${items.size} items"
        binding.tvFilesMeta.text = "$itemCountLabel • Sorted by $sortLabel"

        // Drop any selected paths that are no longer visible
        selectedPaths.retainAll(items.map { it.path }.toSet())
        adapter.selectedPaths = selectedPaths.toSet()
        adapter.submitList(items)

        if (items.isEmpty()) {
            binding.tvFilesEmpty.text = if (!hasStorageAccess) {
                "Allow All Files Access above to browse device folders."
            } else {
                getString(R.string.empty_folder)
            }
            binding.tvFilesEmpty.visibility = View.VISIBLE
        } else {
            binding.tvFilesEmpty.visibility = View.GONE
        }
        host()?.onFileSelectionChanged(getSelectedEntries())
    }

    fun getSelectedEntries(): List<FileEntry> =
        entries.filter { selectedPaths.contains(it.path) }

    fun clearSelection() {
        if (selectedPaths.isEmpty()) return
        selectedPaths.clear()
        adapter.selectedPaths = emptySet()
        host()?.onFileSelectionChanged(emptyList())
    }

    private fun toggleSelection(path: String) {
        if (!selectedPaths.add(path)) {
            selectedPaths.remove(path)
        }
        adapter.selectedPaths = selectedPaths.toSet()
        host()?.onFileSelectionChanged(getSelectedEntries())
    }

    private fun renderBreadcrumbs(rootDir: File, currentDir: File, activeCategory: FileCategory?) {
        val container = binding.breadcrumbsContainer
        container.removeAllViews()
        val ctx = requireContext()

        if (activeCategory != null) {
            val backLabel = createCrumbView("Browse", isLast = false).apply {
                setOnClickListener { host()?.clearCategoryFilter() }
            }
            val sep = createSeparatorView()
            val catView = createCrumbView(activeCategory.label, isLast = true)
            container.addView(backLabel)
            container.addView(sep)
            container.addView(catView)
            return
        }

        val crumbs = FileBrowserLogic.buildBreadcrumbs(rootDir.absolutePath, currentDir.absolutePath)
        crumbs.forEachIndexed { idx, (label, path) ->
            val isLast = idx == crumbs.lastIndex
            val tv = createCrumbView(label, isLast)
            if (!isLast) {
                tv.setOnClickListener { host()?.openDirectoryFromFragment(File(path)) }
            }
            container.addView(tv)
            if (!isLast) {
                container.addView(createSeparatorView())
            }
        }
        binding.scrollBreadcrumbs.post {
            _binding?.scrollBreadcrumbs?.fullScroll(View.FOCUS_RIGHT)
        }
    }

    private fun createCrumbView(text: String, isLast: Boolean): TextView {
        val ctx = requireContext()
        return TextView(ctx).apply {
            this.text = text
            textSize = 14f
            setPadding(8, 10, 8, 10)
            setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (isLast) R.color.files_on_surface else R.color.files_primary,
                ),
            )
            if (isLast) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
    }

    private fun createSeparatorView(): TextView {
        val ctx = requireContext()
        return TextView(ctx).apply {
            text = "›"
            textSize = 15f
            setPadding(4, 10, 4, 10)
            setTextColor(ContextCompat.getColor(ctx, R.color.files_on_surface_variant))
        }
    }

    private fun showSortPopup(anchor: View) {
        val menu = PopupMenu(requireContext(), anchor)
        menu.menu.add(0, 1, 0, "Name (A → Z)")
        menu.menu.add(0, 2, 1, "Name (Z → A)")
        menu.menu.add(0, 3, 2, "Newest first")
        menu.menu.add(0, 4, 3, "Oldest first")
        menu.menu.add(0, 5, 4, "Largest first")
        menu.menu.add(0, 6, 5, "Smallest first")
        menu.setOnMenuItemClickListener { item ->
            val opt = when (item.itemId) {
                2 -> SortOption(SortField.NAME, SortDirection.DESC)
                3 -> SortOption(SortField.DATE, SortDirection.DESC)
                4 -> SortOption(SortField.DATE, SortDirection.ASC)
                5 -> SortOption(SortField.SIZE, SortDirection.DESC)
                6 -> SortOption(SortField.SIZE, SortDirection.ASC)
                else -> SortOption(SortField.NAME, SortDirection.ASC)
            }
            host()?.setSortOption(opt)
            true
        }
        menu.show()
    }

    private fun host() = activity as? MainActivity

    companion object {
        fun newInstance() = FilesFragment()
    }
}
