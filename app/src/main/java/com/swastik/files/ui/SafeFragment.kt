package com.swastik.files.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import com.swastik.files.R
import com.swastik.files.core.TrashEntry
import com.swastik.files.core.VaultEntry
import com.swastik.files.databinding.FragmentSafeBinding

class SafeFragment : Fragment() {
    private var _binding: FragmentSafeBinding? = null
    private val binding get() = _binding!!

    private var showingTrash = false
    private var unlocked = false
    private var vaultEntries: List<VaultEntry> = emptyList()
    private var trashEntries: List<TrashEntry> = emptyList()

    private val adapter by lazy {
        SafeItemsAdapter(
            onClick = { item ->
                when (item) {
                    is SafeDisplayItem.Vault -> host()?.previewVaultEntry(item.entry)
                    is SafeDisplayItem.Trash -> host()?.showTrashActionsMenu(item.entry, requireView())
                }
            },
            onMoreClick = { item, anchor ->
                when (item) {
                    is SafeDisplayItem.Vault -> host()?.showVaultActionsMenu(item.entry, anchor)
                    is SafeDisplayItem.Trash -> host()?.showTrashActionsMenu(item.entry, anchor)
                }
            },
        )
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSafeBinding.inflate(inflater, container, false)
        binding.rvSafe.layoutManager = LinearLayoutManager(requireContext())
        binding.rvSafe.adapter = adapter
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.btnUnlockBiometric.setOnClickListener { host()?.requestVaultUnlock(preferBiometric = true) }
        binding.btnUnlockPin.setOnClickListener { host()?.requestVaultUnlock(preferBiometric = false) }
        binding.btnLockNow.setOnClickListener { host()?.lockVaultSession() }
        binding.btnEmptyTrash.setOnClickListener { host()?.confirmEmptyTrash() }

        binding.chipVaultTab.setOnClickListener {
            showingTrash = false
            refreshRenderedList()
        }
        binding.chipTrashTab.setOnClickListener {
            showingTrash = true
            refreshRenderedList()
        }

        host()?.syncSafeFragment(this)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    fun showTrashModeIfUnlocked(openTrash: Boolean) {
        showingTrash = openTrash
        refreshRenderedList()
    }

    fun render(
        isUnlocked: Boolean,
        hasPin: Boolean,
        biometricAvailable: Boolean,
        vault: List<VaultEntry>,
        trash: List<TrashEntry>,
    ) {
        if (_binding == null) return
        unlocked = isUnlocked
        vaultEntries = vault
        trashEntries = trash

        if (!isUnlocked) {
            binding.safeLockContainer.visibility = View.VISIBLE
            binding.safeUnlockedContainer.visibility = View.GONE
            binding.tvSafeLockTitle.text = if (hasPin) "Safe Folder is locked" else "Protect your Safe Folder"
            binding.btnUnlockBiometric.visibility = if (biometricAvailable) View.VISIBLE else View.GONE
            binding.btnUnlockPin.text = if (hasPin) "Unlock with PIN" else "Set up Safe Folder PIN"
            return
        }

        binding.safeLockContainer.visibility = View.GONE
        binding.safeUnlockedContainer.visibility = View.VISIBLE
        binding.chipVaultTab.text = "Safe Folder (${vault.size})"
        binding.chipTrashTab.text = "Trash (${trash.size})"
        refreshRenderedList()
    }

    private fun refreshRenderedList() {
        if (_binding == null || !unlocked) return
        binding.chipVaultTab.isChecked = !showingTrash
        binding.chipTrashTab.isChecked = showingTrash
        binding.btnLockNow.visibility = if (showingTrash) View.GONE else View.VISIBLE
        binding.btnEmptyTrash.visibility =
            if (showingTrash && trashEntries.isNotEmpty()) View.VISIBLE else View.GONE

        if (showingTrash) {
            val mapped = trashEntries.map { SafeDisplayItem.Trash(it) }
            adapter.submitList(mapped)
            binding.tvSafeEmpty.text = getString(R.string.empty_trash)
            binding.tvSafeEmpty.visibility = if (mapped.isEmpty()) View.VISIBLE else View.GONE
        } else {
            val mapped = vaultEntries.map { SafeDisplayItem.Vault(it) }
            adapter.submitList(mapped)
            binding.tvSafeEmpty.text = getString(R.string.empty_vault)
            binding.tvSafeEmpty.visibility = if (mapped.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun host() = activity as? MainActivity

    companion object {
        fun newInstance() = SafeFragment()
    }
}
