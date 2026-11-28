package com.swastik.files.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.swastik.files.R
import com.swastik.files.core.FileEntry
import com.swastik.files.core.FileFormatter
import com.swastik.files.core.TrashEntry
import com.swastik.files.core.VaultEntry
import com.swastik.files.databinding.ItemFileGridBinding
import com.swastik.files.databinding.ItemFileRowBinding

class FilesAdapter(
    private val onClick: (FileEntry) -> Unit,
    private val onLongClick: (FileEntry) -> Unit,
    private val onMoreClick: (FileEntry, View) -> Unit,
) : ListAdapter<FileEntry, RecyclerView.ViewHolder>(FileDiff) {

    var isGridMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                notifyDataSetChanged()
            }
        }

    var selectedPaths: Set<String> = emptySet()
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    override fun getItemViewType(position: Int): Int =
        if (isGridMode) TYPE_GRID else TYPE_LIST

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_GRID) {
            GridHolder(ItemFileGridBinding.inflate(inflater, parent, false))
        } else {
            ListHolder(ItemFileRowBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = getItem(position)
        val selected = selectedPaths.contains(item.path)
        when (holder) {
            is ListHolder -> holder.bind(item, selected)
            is GridHolder -> holder.bind(item, selected)
        }
    }

    inner class ListHolder(private val binding: ItemFileRowBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(item: FileEntry, selected: Boolean) {
            val ctx = binding.root.context
            binding.tvFileName.text = item.name
            binding.tvFileMeta.text = formatEntryMeta(item)
            FileIconBinder.bind(ctx, binding.ivFileIcon, binding.iconContainer, item.isDirectory, item.category)

            binding.ivSelectedCheck.visibility = if (selected) View.VISIBLE else View.GONE
            binding.iconContainer.visibility = if (selected) View.INVISIBLE else View.VISIBLE
            binding.rowRoot.setBackgroundColor(
                if (selected) ContextCompat.getColor(ctx, R.color.files_primary_container)
                else 0x00000000,
            )

            binding.root.setOnClickListener { onClick(item) }
            binding.root.setOnLongClickListener {
                onLongClick(item)
                true
            }
            binding.btnFileMore.setOnClickListener { onMoreClick(item, it) }
        }
    }

    inner class GridHolder(private val binding: ItemFileGridBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(item: FileEntry, selected: Boolean) {
            val ctx = binding.root.context
            binding.tvGridName.text = item.name
            binding.tvGridMeta.text = if (item.isDirectory) {
                "${item.childCount} items"
            } else {
                FileFormatter.formatBytes(item.sizeBytes)
            }
            FileIconBinder.bind(ctx, binding.ivGridIcon, null, item.isDirectory, item.category)
            binding.ivGridCheck.visibility = if (selected) View.VISIBLE else View.GONE
            binding.cardGrid.strokeColor = if (selected) {
                ContextCompat.getColor(ctx, R.color.files_primary)
            } else {
                ContextCompat.getColor(ctx, R.color.files_outline)
            }
            binding.cardGrid.setCardBackgroundColor(
                if (selected) ContextCompat.getColor(ctx, R.color.files_primary_container)
                else ContextCompat.getColor(ctx, R.color.files_surface_container),
            )

            binding.root.setOnClickListener { onClick(item) }
            binding.root.setOnLongClickListener {
                onLongClick(item)
                true
            }
        }
    }

    companion object {
        private const val TYPE_LIST = 0
        private const val TYPE_GRID = 1

        fun formatEntryMeta(item: FileEntry): String {
            val time = FileFormatter.formatTimestamp(item.lastModifiedMs)
            return if (item.isDirectory) {
                val countLabel = if (item.childCount == 1) "1 item" else "${item.childCount} items"
                if (time.isNotEmpty()) "$countLabel • $time" else countLabel
            } else {
                val sizeLabel = FileFormatter.formatBytes(item.sizeBytes)
                if (time.isNotEmpty()) "$sizeLabel • $time" else sizeLabel
            }
        }
    }

    private object FileDiff : DiffUtil.ItemCallback<FileEntry>() {
        override fun areItemsTheSame(oldItem: FileEntry, newItem: FileEntry) = oldItem.path == newItem.path
        override fun areContentsTheSame(oldItem: FileEntry, newItem: FileEntry) = oldItem == newItem
    }
}

sealed interface SafeDisplayItem {
    val itemId: String

    data class Vault(val entry: VaultEntry) : SafeDisplayItem {
        override val itemId: String = "v:${entry.id}"
    }

    data class Trash(val entry: TrashEntry) : SafeDisplayItem {
        override val itemId: String = "t:${entry.id}"
    }
}

class SafeItemsAdapter(
    private val onClick: (SafeDisplayItem) -> Unit,
    private val onMoreClick: (SafeDisplayItem, View) -> Unit,
) : ListAdapter<SafeDisplayItem, SafeItemsAdapter.Holder>(SafeDiff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        return Holder(ItemFileRowBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class Holder(private val binding: ItemFileRowBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(item: SafeDisplayItem) {
            val ctx = binding.root.context
            when (item) {
                is SafeDisplayItem.Vault -> {
                    val e = item.entry
                    binding.tvFileName.text = e.originalName
                    binding.tvFileMeta.text =
                        "${FileFormatter.formatBytes(e.originalSizeBytes)} • Locked ${FileFormatter.formatTimestamp(e.addedAtMs)}"
                    FileIconBinder.bind(ctx, binding.ivFileIcon, binding.iconContainer, false, e.category)
                }
                is SafeDisplayItem.Trash -> {
                    val t = item.entry
                    binding.tvFileName.text = t.originalName
                    binding.tvFileMeta.text =
                        "${FileFormatter.formatBytes(t.sizeBytes)} • Deleted ${FileFormatter.formatTimestamp(t.trashedAtMs)}"
                    val cat = FileFormatter.classifyCategory(t.originalName, t.isDirectory)
                    FileIconBinder.bind(ctx, binding.ivFileIcon, binding.iconContainer, t.isDirectory, cat)
                }
            }
            binding.root.setOnClickListener { onClick(item) }
            binding.btnFileMore.setOnClickListener { onMoreClick(item, it) }
        }
    }

    private object SafeDiff : DiffUtil.ItemCallback<SafeDisplayItem>() {
        override fun areItemsTheSame(oldItem: SafeDisplayItem, newItem: SafeDisplayItem) =
            oldItem.itemId == newItem.itemId

        override fun areContentsTheSame(oldItem: SafeDisplayItem, newItem: SafeDisplayItem) =
            oldItem == newItem
    }
}
