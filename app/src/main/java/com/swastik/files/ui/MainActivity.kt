package com.swastik.files.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.swastik.files.R
import com.swastik.files.core.CategoryCount
import com.swastik.files.core.FileCategory
import com.swastik.files.core.FileEntry
import com.swastik.files.core.FileFormatter
import com.swastik.files.core.FileSecurityPolicy
import com.swastik.files.core.SortOption
import com.swastik.files.core.StorageSummary
import com.swastik.files.core.TrashEntry
import com.swastik.files.core.VaultEntry
import com.swastik.files.data.FileRepository
import com.swastik.files.databinding.ActivityMainBinding
import com.swastik.files.security.KeystoreCipher
import com.swastik.files.security.SecurityPreferences
import com.swastik.files.security.TrashRepository
import com.swastik.files.security.VaultRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var fileRepo: FileRepository
    private lateinit var cipher: KeystoreCipher
    private lateinit var prefs: SecurityPreferences
    private lateinit var vaultRepo: VaultRepository
    private lateinit var trashRepo: TrashRepository

    private lateinit var rootDir: File
    private lateinit var currentDir: File
    private var activeCategory: FileCategory? = null
    private var currentDirEntries: List<FileEntry> = emptyList()
    private var storageSummary = StorageSummary(0L, 0L, 0L)
    private var categoryCounts: Map<FileCategory, CategoryCount> = emptyMap()
    private var downloadsCount: Int = 0
    private var vaultEntries: List<VaultEntry> = emptyList()
    private var trashEntries: List<TrashEntry> = emptyList()

    private var clipboardSources: List<File> = emptyList()
    private var clipboardIsMove: Boolean = false

    private var isSearchActive = false
    private var searchJob: Job? = null
    private var isVaultUnlocked = false
    private var isAppUnlocked = false
    private var internalNavigationActive = false
    private var autoPromptedStorage = false

    private fun browseFragment(): BrowseFragment? =
        supportFragmentManager.findFragmentByTag("f$TAB_BROWSE") as? BrowseFragment

    private fun filesFragment(): FilesFragment? =
        supportFragmentManager.findFragmentByTag("f$TAB_FILES") as? FilesFragment

    private fun safeFragment(): SafeFragment? =
        supportFragmentManager.findFragmentByTag("f$TAB_SAFE") as? SafeFragment

    private val searchAdapter = FilesAdapter(
        onClick = { entry ->
            if (entry.isDirectory) {
                exitSearch()
                openDirectoryFromFragment(File(entry.path))
                binding.viewPager.setCurrentItem(TAB_FILES, true)
            } else {
                openFileFromFragment(entry)
            }
        },
        onLongClick = { entry -> showSingleFileMenu(entry, binding.searchBarContainer) },
        onMoreClick = { entry, anchor -> showSingleFileMenu(entry, anchor) },
    )

    private val allFilesAccessLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            refreshPermissionBanner()
            reloadAll()
        }

    private val legacyPermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshPermissionBanner()
            reloadAll()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        fileRepo = FileRepository(this)
        cipher = KeystoreCipher(this)
        prefs = SecurityPreferences(this, cipher)
        vaultRepo = VaultRepository(this, cipher)
        trashRepo = TrashRepository(this, cipher)

        rootDir = fileRepo.getRootDirectory()
        currentDir = rootDir
        isAppUnlocked = !prefs.isAppLockEnabled()

        setupViewPager()
        setupBottomNavAndActions()
        setupSearch()
        setupAppLockOverlay()

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val frag = filesFragment()
                    when {
                        !isAppUnlocked && prefs.isAppLockEnabled() -> {
                            isEnabled = false
                            onBackPressedDispatcher.onBackPressed()
                        }
                        isSearchActive -> exitSearch()
                        binding.viewPager.currentItem == TAB_FILES && frag != null && frag.getSelectedEntries().isNotEmpty() -> {
                            frag.clearSelection()
                        }
                        binding.viewPager.currentItem == TAB_FILES && activeCategory != null -> {
                            clearCategoryFilter()
                            binding.viewPager.setCurrentItem(TAB_BROWSE, true)
                        }
                        binding.viewPager.currentItem == TAB_FILES && currentDir.absolutePath != rootDir.absolutePath -> {
                            val parent = currentDir.parentFile
                            if (parent != null && parent.absolutePath.startsWith(rootDir.absolutePath)) {
                                openDirectoryFromFragment(parent)
                            } else {
                                openDirectoryFromFragment(rootDir)
                            }
                        }
                        binding.viewPager.currentItem != TAB_BROWSE -> {
                            binding.viewPager.setCurrentItem(TAB_BROWSE, true)
                        }
                        else -> {
                            isEnabled = false
                            onBackPressedDispatcher.onBackPressed()
                        }
                    }
                }
            },
        )
    }

    override fun onResume() {
        super.onResume()
        internalNavigationActive = false
        applyScreenSecurityFlag()
        refreshAppLockOverlay()
        refreshPermissionBanner()
        reloadAll()

        if (!autoPromptedStorage && !hasStoragePermissions()) {
            autoPromptedStorage = true
            requestStoragePermissions()
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !internalNavigationActive) {
            if (prefs.isAutoLockEnabled() && isVaultUnlocked) {
                lockVaultSession(showToast = false)
            }
            if (prefs.isAppLockEnabled()) {
                isAppUnlocked = false
            }
        }
    }

    override fun onDestroy() {
        vaultRepo.clearPreviewCache()
        super.onDestroy()
    }

    private fun applyScreenSecurityFlag() {
        if (prefs.isScreenSecurityEnabled()) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun setupAppLockOverlay() {
        binding.btnAppLockBiometric.setOnClickListener { triggerAppUnlock(preferBiometric = true) }
        binding.btnAppLockPin.setOnClickListener { triggerAppUnlock(preferBiometric = false) }
    }

    private fun refreshAppLockOverlay() {
        if (prefs.isAppLockEnabled() && !isAppUnlocked) {
            binding.appLockOverlay.visibility = View.VISIBLE
            val bioAvail = AuthUiHelper.canUseBiometric(this, prefs)
            binding.btnAppLockBiometric.visibility = if (bioAvail) View.VISIBLE else View.GONE
            binding.btnAppLockPin.text = if (prefs.hasPin()) "Use PIN" else "Set up PIN"
            if (bioAvail && !internalNavigationActive) {
                triggerAppUnlock(preferBiometric = true)
            }
        } else {
            binding.appLockOverlay.visibility = View.GONE
        }
    }

    private fun triggerAppUnlock(preferBiometric: Boolean) {
        if (preferBiometric && AuthUiHelper.canUseBiometric(this, prefs)) {
            AuthUiHelper.showBiometricPrompt(
                activity = this,
                title = "Unlock Files",
                subtitle = "Confirm identity to access your personal files",
                onSuccess = {
                    isAppUnlocked = true
                    binding.appLockOverlay.visibility = View.GONE
                },
                onFallbackToPin = {
                    AuthUiHelper.showPinVerifyDialog(this, prefs, title = "Unlock Files") {
                        isAppUnlocked = true
                        binding.appLockOverlay.visibility = View.GONE
                    }
                },
            )
        } else {
            AuthUiHelper.showPinVerifyDialog(this, prefs, title = "Unlock Files") {
                isAppUnlocked = true
                binding.appLockOverlay.visibility = View.GONE
            }
        }
    }

    private fun setupViewPager() {
        binding.viewPager.adapter = FilesPagerAdapter(this)
        binding.viewPager.offscreenPageLimit = 2
        binding.viewPager.registerOnPageChangeCallback(
            object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    val navId = when (position) {
                        TAB_FILES -> R.id.nav_files
                        TAB_SAFE -> R.id.nav_safe
                        else -> R.id.nav_browse
                    }
                    if (binding.bottomNav.selectedItemId != navId) {
                        binding.bottomNav.selectedItemId = navId
                    }
                    when (position) {
                        TAB_BROWSE -> browseFragment()?.let { syncBrowseFragment(it) }
                        TAB_FILES -> filesFragment()?.let { syncFilesFragment(it) }
                        TAB_SAFE -> safeFragment()?.let { syncSafeFragment(it) }
                    }
                }
            },
        )
    }

    private fun setupBottomNavAndActions() {
        binding.bottomNav.selectedItemId = R.id.nav_browse
        binding.bottomNav.setOnItemSelectedListener { item ->
            val target = when (item.itemId) {
                R.id.nav_files -> TAB_FILES
                R.id.nav_safe -> TAB_SAFE
                else -> TAB_BROWSE
            }
            if (binding.viewPager.currentItem != target) {
                binding.viewPager.setCurrentItem(target, true)
            }
            true
        }

        binding.btnOpenSettings.setOnClickListener {
            internalNavigationActive = true
            startActivity(Intent(this, SecuritySettingsActivity::class.java))
        }

        binding.btnClearSelection.setOnClickListener { filesFragment()?.clearSelection() }
        binding.btnSelCopy.setOnClickListener { startClipboardOperation(move = false) }
        binding.btnSelMove.setOnClickListener { startClipboardOperation(move = true) }
        binding.btnSelZip.setOnClickListener { compressSelection() }
        binding.btnSelVault.setOnClickListener { moveSelectionToVault() }
        binding.btnSelTrash.setOnClickListener { moveSelectionToTrash() }

        binding.btnCancelPaste.setOnClickListener { clearClipboard() }
        binding.btnPasteHere.setOnClickListener { executePasteHere() }
    }

    private fun setupSearch() {
        binding.rvSearchResults.layoutManager = LinearLayoutManager(this)
        binding.rvSearchResults.adapter = searchAdapter

        binding.etSearch.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) enterSearch()
        }
        binding.etSearch.setOnClickListener { enterSearch() }
        binding.etSearch.onImeBackPressed = { if (isSearchActive) exitSearch() }
        binding.etSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                true
            } else {
                false
            }
        }

        binding.btnSearchLeading.setOnClickListener {
            if (isSearchActive) {
                exitSearch()
            } else {
                binding.etSearch.requestFocus()
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(binding.etSearch, InputMethodManager.SHOW_IMPLICIT)
            }
        }
        binding.searchDimOverlay.setOnClickListener { exitSearch() }

        binding.etSearch.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val hasText = !s.isNullOrEmpty()
                    binding.btnClearSearch.visibility = if (hasText) View.VISIBLE else View.GONE
                    if (isSearchActive) runStorageSearch(s?.toString().orEmpty())
                }
            },
        )
        binding.btnClearSearch.setOnClickListener { binding.etSearch.setText("") }
    }

    private fun enterSearch() {
        if (isSearchActive) return
        isSearchActive = true
        binding.viewPager.isUserInputEnabled = false
        binding.btnSearchLeading.setImageResource(R.drawable.ic_arrow_back)
        binding.btnOpenSettings.visibility = View.GONE
        binding.cardPermissionBanner.visibility = View.GONE
        binding.bottomNav.visibility = View.GONE

        binding.searchDimOverlay.animate().cancel()
        binding.viewPager.animate().cancel()
        binding.searchDimOverlay.alpha = 0f
        binding.searchDimOverlay.visibility = View.VISIBLE
        binding.searchDimOverlay.animate().alpha(1f).setDuration(180).start()
        binding.viewPager.animate().alpha(0.25f).setDuration(180).start()

        runStorageSearch(binding.etSearch.text?.toString().orEmpty())
    }

    private fun exitSearch() {
        if (!isSearchActive) return
        isSearchActive = false
        searchJob?.cancel()
        hideKeyboard()

        binding.etSearch.setText("")
        binding.etSearch.clearFocus()
        binding.mainContainer.requestFocus()

        binding.btnSearchLeading.setImageResource(R.drawable.ic_search)
        binding.btnClearSearch.visibility = View.GONE
        binding.btnOpenSettings.visibility = View.VISIBLE
        binding.rvSearchResults.visibility = View.GONE
        binding.tvSearchEmptyState.visibility = View.GONE

        binding.searchDimOverlay.animate().cancel()
        binding.viewPager.animate().cancel()
        binding.searchDimOverlay.animate()
            .alpha(0f)
            .setDuration(150)
            .withEndAction { if (!isSearchActive) binding.searchDimOverlay.visibility = View.GONE }
            .start()
        binding.viewPager.animate().alpha(1f).setDuration(150).start()

        binding.viewPager.isUserInputEnabled = true
        binding.bottomNav.visibility = View.VISIBLE
        refreshPermissionBanner()
    }

    private fun runStorageSearch(query: String) {
        searchJob?.cancel()
        val q = query.trim()
        if (q.isEmpty()) {
            searchAdapter.submitList(emptyList())
            binding.rvSearchResults.visibility = View.GONE
            binding.tvSearchEmptyState.visibility = View.GONE
            return
        }
        searchJob = lifecycleScope.launch {
            val results = fileRepo.searchStorage(q, prefs.isShowHiddenFiles(), prefs.getSortOption())
            if (!isSearchActive) return@launch
            searchAdapter.submitList(results)
            if (results.isEmpty()) {
                binding.rvSearchResults.visibility = View.GONE
                binding.tvSearchEmptyState.text = "No matching files found"
                binding.tvSearchEmptyState.visibility = View.VISIBLE
            } else {
                binding.tvSearchEmptyState.visibility = View.GONE
                binding.rvSearchResults.visibility = View.VISIBLE
            }
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        val token = currentFocus?.windowToken ?: binding.etSearch.windowToken
        imm.hideSoftInputFromWindow(token, 0)
    }

    private fun hasStoragePermissions(): Boolean {
        if (fileRepo.hasAllFilesAccess()) return true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    private fun refreshPermissionBanner() {
        if (isSearchActive || fileRepo.hasAllFilesAccess()) {
            binding.cardPermissionBanner.visibility = View.GONE
            return
        }
        binding.cardPermissionBanner.visibility = View.VISIBLE
        binding.btnGrantFilesAccess.setOnClickListener { requestStoragePermissions() }
    }

    private fun requestStoragePermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            internalNavigationActive = true
            val uri = Uri.parse("package:$packageName")
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, uri)
            try {
                allFilesAccessLauncher.launch(intent)
            } catch (_: Exception) {
                allFilesAccessLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            legacyPermLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                ),
            )
        }
    }

    fun reloadAll() {
        lifecycleScope.launch {
            val showHidden = prefs.isShowHiddenFiles()
            val sort = prefs.getSortOption()
            storageSummary = fileRepo.getStorageSummary()
            currentDirEntries = if (activeCategory != null) {
                fileRepo.loadCategoryFiles(activeCategory!!, showHidden, sort)
            } else {
                fileRepo.listDirectory(currentDir, showHidden, sort)
            }
            categoryCounts = fileRepo.loadCategoryCounts(showHidden)
            downloadsCount = fileRepo.getDownloadsDirectory().listFiles()?.count {
                showHidden || !it.name.startsWith(".")
            } ?: 0
            vaultEntries = vaultRepo.listEntries()
            trashEntries = trashRepo.listTrash()

            browseFragment()?.let { syncBrowseFragment(it) }
            filesFragment()?.let { syncFilesFragment(it) }
            safeFragment()?.let { syncSafeFragment(it) }
        }
    }

    fun syncBrowseFragment(fragment: BrowseFragment) {
        fragment.render(
            summary = storageSummary,
            counts = categoryCounts,
            vaultCount = vaultEntries.size,
            trashCount = trashEntries.size,
            downloadsCount = downloadsCount,
        )
    }

    fun syncFilesFragment(fragment: FilesFragment) {
        fragment.render(
            rootDir = rootDir,
            currentDir = currentDir,
            activeCategory = activeCategory,
            items = currentDirEntries,
            gridMode = prefs.isGridView(),
            sortOption = prefs.getSortOption(),
            hasStorageAccess = hasStoragePermissions(),
        )
    }

    fun syncSafeFragment(fragment: SafeFragment) {
        fragment.render(
            isUnlocked = isVaultUnlocked,
            hasPin = prefs.hasPin(),
            biometricAvailable = AuthUiHelper.canUseBiometric(this, prefs),
            vault = vaultEntries,
            trash = trashEntries,
        )
    }

    fun openStorageRootFromBrowse() {
        activeCategory = null
        currentDir = rootDir
        binding.viewPager.setCurrentItem(TAB_FILES, true)
        reloadAll()
    }

    fun openDownloadsFromBrowse() {
        activeCategory = null
        val downloads = fileRepo.getDownloadsDirectory()
        currentDir = if (downloads.exists()) downloads else rootDir
        binding.viewPager.setCurrentItem(TAB_FILES, true)
        reloadAll()
    }

    fun openCategoryFromBrowse(category: FileCategory) {
        activeCategory = category
        binding.viewPager.setCurrentItem(TAB_FILES, true)
        reloadAll()
    }

    fun clearCategoryFilter() {
        activeCategory = null
        currentDir = rootDir
        reloadAll()
    }

    fun openDirectoryFromFragment(dir: File) {
        activeCategory = null
        currentDir = dir
        filesFragment()?.clearSelection()
        reloadAll()
    }

    fun openSafeFromBrowse(openTrash: Boolean) {
        binding.viewPager.setCurrentItem(TAB_SAFE, true)
        safeFragment()?.showTrashModeIfUnlocked(openTrash)
        if (!isVaultUnlocked) {
            requestVaultUnlock(preferBiometric = true)
        }
    }

    fun setSortOption(option: SortOption) {
        prefs.setSortOption(option)
        reloadAll()
    }

    fun toggleGridMode() {
        prefs.setGridView(!prefs.isGridView())
        filesFragment()?.let { syncFilesFragment(it) }
    }

    fun promptCreateFolder() {
        if (activeCategory != null) return
        val input = EditText(this).apply {
            hint = "Folder name"
            setSingleLine(true)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("New folder")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Create") { _, _ ->
                val name = input.text?.toString().orEmpty()
                lifecycleScope.launch {
                    runCatching { fileRepo.createFolder(currentDir, name) }
                        .onSuccess { reloadAll() }
                        .onFailure { Toast.makeText(this@MainActivity, it.message, Toast.LENGTH_SHORT).show() }
                }
            }
            .show()
    }

    fun openFileFromFragment(entry: FileEntry) {
        val file = File(entry.path)
        if (!file.exists()) {
            Toast.makeText(this, "File not found", Toast.LENGTH_SHORT).show()
            return
        }
        if (FileFormatter.isImageFile(file.name) ||
            FileFormatter.isTextPreviewable(file.name) ||
            FileFormatter.isZipFile(file.name)
        ) {
            internalNavigationActive = true
            startActivity(
                FilePreviewActivity.intentForStorage(
                    this,
                    filePath = file.absolutePath,
                    displayName = file.name,
                    enforceScreenSecure = prefs.isScreenSecurityEnabled(),
                ),
            )
        } else {
            openWithExternalApp(file)
        }
    }

    private fun openWithExternalApp(file: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, FileFormatter.mimeTypeFor(file.name))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            internalNavigationActive = true
            startActivity(Intent.createChooser(intent, "Open with"))
        } catch (_: Exception) {
            Toast.makeText(this, "No app installed to open ${file.name}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareFiles(files: List<File>) {
        if (files.isEmpty()) return
        try {
            val uris = ArrayList(
                files.filter { it.isFile }.map {
                    FileProvider.getUriForFile(this, "$packageName.fileprovider", it)
                },
            )
            if (uris.isEmpty()) {
                Toast.makeText(this, "Select files (not folders) to share", Toast.LENGTH_SHORT).show()
                return
            }
            val intent = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    type = FileFormatter.mimeTypeFor(files.first().name)
                    putExtra(Intent.EXTRA_STREAM, uris.first())
                }
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "*/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                }
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            internalNavigationActive = true
            startActivity(Intent.createChooser(intent, "Share securely"))
        } catch (_: Exception) {
            Toast.makeText(this, "Unable to share selected file", Toast.LENGTH_SHORT).show()
        }
    }

    fun onFileSelectionChanged(selected: List<FileEntry>) {
        if (selected.isEmpty()) {
            binding.multiSelectBar.visibility = View.GONE
            if (!isSearchActive) binding.searchBarContainer.visibility = View.VISIBLE
        } else {
            binding.searchBarContainer.visibility = View.GONE
            binding.multiSelectBar.visibility = View.VISIBLE
            binding.tvSelectionCount.text = "${selected.size} selected"
            val hasOnlyFiles = selected.none { it.isDirectory }
            binding.btnSelVault.visibility = if (hasOnlyFiles) View.VISIBLE else View.GONE
        }
    }

    fun showSingleFileMenu(entry: FileEntry, anchor: View) {
        val file = File(entry.path)
        val menu = PopupMenu(this, anchor)
        var id = 1
        val idOpen = if (!entry.isDirectory) id++ else -1
        val idShare = if (!entry.isDirectory) id++ else -1
        val idRename = id++
        val idCopy = id++
        val idMove = id++
        val idZip = id++
        val idUnzip = if (!entry.isDirectory && FileFormatter.isZipFile(entry.name)) id++ else -1
        val idVault = if (!entry.isDirectory) id++ else -1
        val idTrash = id++

        if (idOpen > 0) menu.menu.add(0, idOpen, 0, "Open / Preview")
        if (idShare > 0) menu.menu.add(0, idShare, 1, "Share")
        menu.menu.add(0, idRename, 2, "Rename")
        menu.menu.add(0, idCopy, 3, "Copy")
        menu.menu.add(0, idMove, 4, "Move")
        menu.menu.add(0, idZip, 5, "Compress to ZIP")
        if (idUnzip > 0) menu.menu.add(0, idUnzip, 6, "Extract ZIP here")
        if (idVault > 0) menu.menu.add(0, idVault, 7, "Move to Safe Folder")
        menu.menu.add(0, idTrash, 8, "Move to Trash")

        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                idOpen -> openWithExternalApp(file)
                idShare -> shareFiles(listOf(file))
                idRename -> promptRename(file)
                idCopy -> startClipboardWith(listOf(file), move = false)
                idMove -> startClipboardWith(listOf(file), move = true)
                idZip -> promptCompress(listOf(file))
                idUnzip -> extractZipFile(file)
                idVault -> lockFilesToVault(listOf(file))
                idTrash -> moveFilesToTrash(listOf(file))
            }
            true
        }
        menu.show()
    }

    private fun promptRename(file: File) {
        val input = EditText(this).apply {
            setText(file.name)
            setSingleLine(true)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Rename")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Rename") { _, _ ->
                lifecycleScope.launch {
                    runCatching { fileRepo.renameFile(file, input.text?.toString().orEmpty()) }
                        .onSuccess { reloadAll() }
                        .onFailure { Toast.makeText(this@MainActivity, it.message, Toast.LENGTH_SHORT).show() }
                }
            }
            .show()
    }

    private fun startClipboardOperation(move: Boolean) {
        val selected = filesFragment()?.getSelectedEntries().orEmpty().map { File(it.path) }
        filesFragment()?.clearSelection()
        startClipboardWith(selected, move)
    }

    private fun startClipboardWith(files: List<File>, move: Boolean) {
        if (files.isEmpty()) return
        clipboardSources = files
        clipboardIsMove = move
        val verb = if (move) "Move" else "Copy"
        binding.tvPasteSummary.text = "$verb ${files.size} item(s) — navigate & tap Paste"
        binding.pasteBanner.visibility = View.VISIBLE
        if (activeCategory != null) {
            activeCategory = null
            currentDir = rootDir
            reloadAll()
        }
    }

    private fun clearClipboard() {
        clipboardSources = emptyList()
        binding.pasteBanner.visibility = View.GONE
    }

    private fun executePasteHere() {
        if (activeCategory != null) {
            Toast.makeText(this, "Open a destination folder first", Toast.LENGTH_SHORT).show()
            return
        }
        val sources = clipboardSources
        val move = clipboardIsMove
        clearClipboard()
        lifecycleScope.launch {
            runCatching { fileRepo.copyOrMove(sources, currentDir, move) }
                .onSuccess { count ->
                    Toast.makeText(this@MainActivity, "$count item(s) pasted", Toast.LENGTH_SHORT).show()
                    reloadAll()
                }
                .onFailure { Toast.makeText(this@MainActivity, it.message, Toast.LENGTH_LONG).show() }
        }
    }

    private fun compressSelection() {
        val selected = filesFragment()?.getSelectedEntries().orEmpty().map { File(it.path) }
        filesFragment()?.clearSelection()
        promptCompress(selected)
    }

    private fun promptCompress(files: List<File>) {
        if (files.isEmpty()) return
        val destDir = files.first().parentFile ?: currentDir
        val defaultName = if (files.size == 1) "${files.first().nameWithoutExtension}.zip" else "archive.zip"
        val input = EditText(this).apply {
            setText(defaultName)
            setSingleLine(true)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Create ZIP archive")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Compress") { _, _ ->
                lifecycleScope.launch {
                    runCatching { fileRepo.compressToZip(files, destDir, input.text?.toString().orEmpty()) }
                        .onSuccess {
                            Toast.makeText(this@MainActivity, "Created ${it.name}", Toast.LENGTH_SHORT).show()
                            reloadAll()
                        }
                        .onFailure { Toast.makeText(this@MainActivity, it.message, Toast.LENGTH_SHORT).show() }
                }
            }
            .show()
    }

    private fun extractZipFile(zipFile: File) {
        val destParent = zipFile.parentFile ?: currentDir
        lifecycleScope.launch {
            runCatching { fileRepo.extractZipSafely(zipFile, destParent) }
                .onSuccess {
                    Toast.makeText(this@MainActivity, "Extracted to ${it.name}", Toast.LENGTH_SHORT).show()
                    reloadAll()
                }
                .onFailure {
                    Toast.makeText(this@MainActivity, "Extract blocked/failed: ${it.message}", Toast.LENGTH_LONG).show()
                }
        }
    }

    private fun moveSelectionToVault() {
        val selected = filesFragment()?.getSelectedEntries().orEmpty().map { File(it.path) }
        filesFragment()?.clearSelection()
        lockFilesToVault(selected)
    }

    private fun lockFilesToVault(files: List<File>) {
        if (files.isEmpty()) return
        val proceed = {
            lifecycleScope.launch {
                runCatching {
                    files.forEach { if (it.isFile) vaultRepo.lockFileToVault(it) }
                }.onSuccess {
                    Toast.makeText(this@MainActivity, "Encrypted & moved to Safe Folder", Toast.LENGTH_SHORT).show()
                    reloadAll()
                }.onFailure {
                    Toast.makeText(this@MainActivity, "Vault error: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
        if (!prefs.hasPin()) {
            AuthUiHelper.showPinSetupDialog(
                this,
                prefs,
                title = "Create Safe Folder PIN",
                message = "Set a PIN first to encrypt and protect files moved into your Safe Folder.",
            ) {
                isVaultUnlocked = true
                proceed()
            }
        } else {
            proceed()
        }
    }

    private fun moveSelectionToTrash() {
        val selected = filesFragment()?.getSelectedEntries().orEmpty().map { File(it.path) }
        filesFragment()?.clearSelection()
        moveFilesToTrash(selected)
    }

    private fun moveFilesToTrash(files: List<File>) {
        if (files.isEmpty()) return
        lifecycleScope.launch {
            runCatching { files.forEach { trashRepo.moveToTrash(it) } }
                .onSuccess {
                    Toast.makeText(this@MainActivity, "Moved to Trash", Toast.LENGTH_SHORT).show()
                    reloadAll()
                }
                .onFailure { Toast.makeText(this@MainActivity, it.message, Toast.LENGTH_SHORT).show() }
        }
    }

    fun requestVaultUnlock(preferBiometric: Boolean) {
        if (!prefs.hasPin()) {
            AuthUiHelper.showPinSetupDialog(this, prefs) {
                isVaultUnlocked = true
                reloadAll()
            }
            return
        }
        if (preferBiometric && AuthUiHelper.canUseBiometric(this, prefs)) {
            AuthUiHelper.showBiometricPrompt(
                activity = this,
                title = "Unlock Safe Folder",
                subtitle = "Authenticate to access AES-256 encrypted files",
                onSuccess = {
                    isVaultUnlocked = true
                    reloadAll()
                },
                onFallbackToPin = {
                    AuthUiHelper.showPinVerifyDialog(this, prefs) {
                        isVaultUnlocked = true
                        reloadAll()
                    }
                },
            )
        } else {
            AuthUiHelper.showPinVerifyDialog(this, prefs) {
                isVaultUnlocked = true
                reloadAll()
            }
        }
    }

    fun lockVaultSession(showToast: Boolean = true) {
        isVaultUnlocked = false
        vaultRepo.clearPreviewCache()
        cipher.clearSessionKey()
        safeFragment()?.let { syncSafeFragment(it) }
        if (showToast) {
            Toast.makeText(this, "Safe Folder locked", Toast.LENGTH_SHORT).show()
        }
    }

    fun previewVaultEntry(entry: VaultEntry) {
        if (FileFormatter.isImageFile(entry.originalName) ||
            FileFormatter.isTextPreviewable(entry.originalName) ||
            FileFormatter.isZipFile(entry.originalName)
        ) {
            lifecycleScope.launch {
                runCatching { vaultRepo.decryptToPreviewFile(entry) }
                    .onSuccess { tempFile ->
                        internalNavigationActive = true
                        startActivity(
                            FilePreviewActivity.intentForVaultTemp(
                                this@MainActivity,
                                tempPath = tempFile.absolutePath,
                                displayName = entry.originalName,
                            ),
                        )
                    }
                    .onFailure { Toast.makeText(this@MainActivity, "Decrypt failed", Toast.LENGTH_SHORT).show() }
            }
        } else {
            Toast.makeText(
                this,
                "Move '${entry.originalName}' out of Safe Folder first to open externally",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    fun showVaultActionsMenu(entry: VaultEntry, anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, "Preview inside app")
        menu.menu.add(0, 2, 1, "Move out of Safe Folder")
        menu.menu.add(0, 3, 2, "Delete permanently")
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> previewVaultEntry(entry)
                2 -> lifecycleScope.launch {
                    runCatching { vaultRepo.unlockFromVault(entry, fileRepo.getDownloadsDirectory()) }
                        .onSuccess {
                            Toast.makeText(this@MainActivity, "Restored to ${it.parent}", Toast.LENGTH_SHORT).show()
                            reloadAll()
                        }
                        .onFailure { Toast.makeText(this@MainActivity, it.message, Toast.LENGTH_SHORT).show() }
                }
                3 -> confirmPermanentVaultDelete(entry)
            }
            true
        }
        menu.show()
    }

    private fun confirmPermanentVaultDelete(entry: VaultEntry) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete permanently?")
            .setMessage("'${entry.originalName}' will be permanently erased and cannot be recovered.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    vaultRepo.deletePermanently(entry)
                    reloadAll()
                }
            }
            .show()
    }

    fun showTrashActionsMenu(entry: TrashEntry, anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, "Restore")
        menu.menu.add(0, 2, 1, "Delete permanently")
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> lifecycleScope.launch {
                    runCatching { trashRepo.restore(entry, fileRepo.getDownloadsDirectory()) }
                        .onSuccess {
                            Toast.makeText(this@MainActivity, "Restored ${it.name}", Toast.LENGTH_SHORT).show()
                            reloadAll()
                        }
                }
                2 -> lifecycleScope.launch {
                    trashRepo.deletePermanently(entry)
                    reloadAll()
                }
            }
            true
        }
        menu.show()
    }

    fun confirmEmptyTrash() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Empty Trash?")
            .setMessage("All ${trashEntries.size} item(s) in Trash will be permanently deleted.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Empty") { _, _ ->
                lifecycleScope.launch {
                    trashRepo.emptyTrash()
                    reloadAll()
                }
            }
            .show()
    }

    companion object {
        private const val TAB_BROWSE = 0
        private const val TAB_FILES = 1
        private const val TAB_SAFE = 2
    }
}
