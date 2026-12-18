package com.joy.video

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private companion object {
        const val REQ_PERM = 101
        const val REQ_DELETE = 102
        const val REQ_RENAME = 103
        const val TAB_ALL = 0
        const val TAB_FOLDERS = 1
        const val TAB_FAVS = 2
    }

    private lateinit var palette: AppPalette
    private var allVideos: List<VideoItem> = emptyList()
    private var visibleVideos: List<VideoItem> = emptyList()
    private var folderGroups: List<FolderGroup> = emptyList()
    private var currentTab = TAB_ALL
    private var selectedFolderPath: String? = null
    private var searchQuery = ""
    private var sessionUnlocked = false
    private var pendingDeleteItem: VideoItem? = null
    private var pendingRenameItem: VideoItem? = null
    private var pendingRenameNewName: String? = null

    private lateinit var rootLayout: LinearLayout
    private lateinit var subtitleView: TextView
    private lateinit var securityBtn: TextView
    private lateinit var searchBox: EditText
    private lateinit var tabAllBtn: TextView
    private lateinit var tabFoldersBtn: TextView
    private lateinit var tabFavsBtn: TextView
    private lateinit var folderHeaderBar: LinearLayout
    private lateinit var folderHeaderTitle: TextView
    private lateinit var listView: ListView
    private lateinit var emptyView: TextView
    private lateinit var adapter: LibraryAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        val isDark = VideoStore.isDarkTheme(this)
        setTheme(
            if (isDark) android.R.style.Theme_DeviceDefault_NoActionBar
            else android.R.style.Theme_DeviceDefault_Light_NoActionBar
        )
        super.onCreate(savedInstanceState)
        palette = ThemeHelper.palette(isDark)
        sessionUnlocked = savedInstanceState?.getBoolean("unlocked", false) ?: false

        buildUi()
        if (VideoStore.isLockEnabled(this) && !sessionUnlocked) {
            rootLayout.visibility = View.INVISIBLE
            SecurityHelper.showPinDialog(
                activity = this,
                palette = palette,
                titleText = "Video Locked",
                subtitleText = "Enter your 4-digit PIN to unlock",
                isSetup = false,
                allowCancel = false,
                onSuccess = {
                    sessionUnlocked = true
                    rootLayout.visibility = View.VISIBLE
                    checkPermissionAndLoad()
                }
            )
        } else {
            checkPermissionAndLoad()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("unlocked", sessionUnlocked)
    }

    override fun onResume() {
        super.onResume()
        if (hasStoragePerm() && (!VideoStore.isLockEnabled(this) || sessionUnlocked)) {
            reloadVideos()
        }
    }

    private fun d(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        window.statusBarColor = palette.bg
        window.navigationBarColor = palette.bg

        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
            setPadding(d(14), d(12), d(14), 0)
        }

        // Header Row
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(2), d(4), d(2), d(10))
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleView = TextView(this).apply {
            text = "▶ Video"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.textPrimary)
        }
        subtitleView = TextView(this).apply {
            text = "Loading library..."
            textSize = 12f
            setTextColor(palette.textSecondary)
        }
        titleCol.addView(titleView)
        titleCol.addView(subtitleView)
        header.addView(titleCol)

        fun iconPill(label: String, onClick: (View) -> Unit): TextView {
            return TextView(this).apply {
                text = label
                textSize = 16f
                gravity = Gravity.CENTER
                setTextColor(palette.textPrimary)
                background = ThemeHelper.roundRect(palette.surface, d(12).toFloat(), palette.border, d(1))
                val lp = LinearLayout.LayoutParams(d(38), d(38))
                lp.setMargins(d(6), 0, 0, 0)
                layoutParams = lp
                setOnClickListener(onClick)
            }
        }

        header.addView(iconPill(if (palette.isDark) "☀️" else "🌙") {
            VideoStore.setDarkTheme(this, !palette.isDark)
            recreate()
        })

        securityBtn = iconPill(if (VideoStore.isLockEnabled(this)) "🔒" else "🔓") {
            SecurityHelper.showSecuritySettingsDialog(this, palette) {
                securityBtn.text = if (VideoStore.isLockEnabled(this)) "🔒" else "🔓"
            }
        }
        header.addView(securityBtn)

        header.addView(iconPill("↕") { anchor -> showSortMenu(anchor) })
        header.addView(iconPill("⋮") { anchor -> showMoreMenu(anchor) })
        rootLayout.addView(header)

        // Search Box
        searchBox = EditText(this).apply {
            hint = "Search videos or folders..."
            setHintTextColor(palette.textSecondary)
            setTextColor(palette.textPrimary)
            textSize = 14f
            setSingleLine(true)
            setPadding(d(16), d(10), d(16), d(10))
            background = ThemeHelper.roundRect(palette.surface, d(16).toFloat(), palette.border, d(1))
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.setMargins(0, 0, 0, d(10))
            layoutParams = lp
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString()?.trim() ?: ""
                    applyFilters()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        rootLayout.addView(searchBox)

        // Tabs Row
        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, d(10))
        }
        fun makeTab(label: String, tabIdx: Int): TextView {
            return TextView(this).apply {
                text = label
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(d(14), d(8), d(14), d(8))
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                if (tabIdx > 0) lp.setMargins(d(8), 0, 0, 0)
                layoutParams = lp
                setOnClickListener {
                    currentTab = tabIdx
                    selectedFolderPath = null
                    updateTabStyles()
                    applyFilters()
                }
            }
        }
        tabAllBtn = makeTab("All Videos", TAB_ALL)
        tabFoldersBtn = makeTab("Folders", TAB_FOLDERS)
        tabFavsBtn = makeTab("Favourites", TAB_FAVS)
        tabRow.addView(tabAllBtn)
        tabRow.addView(tabFoldersBtn)
        tabRow.addView(tabFavsBtn)
        rootLayout.addView(tabRow)
        updateTabStyles()

        // Selected Folder Breadcrumb
        folderHeaderBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(12), d(8), d(12), d(8))
            background = ThemeHelper.roundRect(palette.accentSoft, d(12).toFloat())
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.setMargins(0, 0, 0, d(8))
            layoutParams = lp
            visibility = View.GONE
        }
        val backBtn = TextView(this).apply {
            text = "← Folders"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.accent)
            setPadding(0, 0, d(12), 0)
            setOnClickListener {
                selectedFolderPath = null
                applyFilters()
            }
        }
        folderHeaderTitle = TextView(this).apply {
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.textPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        folderHeaderBar.addView(backBtn)
        folderHeaderBar.addView(folderHeaderTitle)
        rootLayout.addView(folderHeaderBar)

        // ListView + Empty State
        val contentFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        adapter = LibraryAdapter()
        listView = ListView(this).apply {
            divider = null
            dividerHeight = d(8)
            clipToPadding = false
            setPadding(0, 0, 0, d(16))
            adapter = this@MainActivity.adapter
        }
        emptyView = TextView(this).apply {
            text = "No videos found"
            textSize = 15f
            setTextColor(palette.textSecondary)
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        contentFrame.addView(listView)
        contentFrame.addView(emptyView)
        rootLayout.addView(contentFrame)

        setContentView(rootLayout)
    }

    private fun updateTabStyles() {
        val tabs = listOf(tabAllBtn to TAB_ALL, tabFoldersBtn to TAB_FOLDERS, tabFavsBtn to TAB_FAVS)
        for ((btn, idx) in tabs) {
            val active = currentTab == idx
            btn.background = ThemeHelper.roundRect(
                if (active) palette.chipActiveBg else palette.chipBg,
                d(14).toFloat()
            )
            btn.setTextColor(if (active) Color.WHITE else palette.textSecondary)
        }
    }

    private fun hasStoragePerm(): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
    }

    private fun checkPermissionAndLoad() {
        if (hasStoragePerm()) {
            reloadVideos()
        } else {
            val perm = if (Build.VERSION.SDK_INT >= 33) {
                Manifest.permission.READ_MEDIA_VIDEO
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }
            requestPermissions(arrayOf(perm), REQ_PERM)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == REQ_PERM) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                reloadVideos()
            } else {
                emptyView.text = "Storage permission is needed to list your videos"
                emptyView.visibility = View.VISIBLE
            }
        }
    }

    private fun reloadVideos() {
        Thread {
            val loaded = VideoRepo.loadAllVideos(this)
            runOnUiThread {
                allVideos = loaded
                applyFilters()
            }
        }.start()
    }

    private fun applyFilters() {
        val hidden = VideoStore.getHiddenFolders(this)
        val unhiddenVideos = allVideos.filter { !hidden.contains(it.folderPath) }

        val sortMode = VideoStore.getSortBy(this)
        val sorted = when (sortMode) {
            VideoStore.SORT_NAME_ASC -> unhiddenVideos.sortedBy { it.title.lowercase() }
            VideoStore.SORT_SIZE_DESC -> unhiddenVideos.sortedByDescending { it.sizeBytes }
            VideoStore.SORT_DURATION_DESC -> unhiddenVideos.sortedByDescending { it.durationMs }
            else -> unhiddenVideos.sortedByDescending { it.dateAddedSec }
        }

        val groupsMap = sorted.groupBy { it.folderPath }
        folderGroups = groupsMap.map { (path, vids) ->
            FolderGroup(
                name = vids.first().folderName,
                path = path,
                videos = vids,
                totalSizeBytes = vids.sumOf { it.sizeBytes }
            )
        }.sortedBy { it.name.lowercase() }

        val q = searchQuery.lowercase()

        if (currentTab == TAB_FOLDERS && selectedFolderPath == null) {
            folderHeaderBar.visibility = View.GONE
            val filteredFolders = if (q.isEmpty()) folderGroups else folderGroups.filter {
                it.name.lowercase().contains(q)
            }
            visibleVideos = emptyList()
            subtitleView.text = "${unhiddenVideos.size} videos • ${folderGroups.size} folders"
            adapter.setFolders(filteredFolders)
            emptyView.visibility = if (filteredFolders.isEmpty()) View.VISIBLE else View.GONE
            emptyView.text = "No folders found"
        } else {
            val baseList = when {
                currentTab == TAB_FOLDERS && selectedFolderPath != null -> {
                    val folder = folderGroups.find { it.path == selectedFolderPath }
                    if (folder != null) {
                        folderHeaderBar.visibility = View.VISIBLE
                        folderHeaderTitle.text = "${folder.name} (${folder.videos.size})"
                        folder.videos
                    } else {
                        selectedFolderPath = null
                        folderHeaderBar.visibility = View.GONE
                        emptyList()
                    }
                }
                currentTab == TAB_FAVS -> {
                    folderHeaderBar.visibility = View.GONE
                    sorted.filter { VideoStore.isFav(this, it.id) }
                }
                else -> {
                    folderHeaderBar.visibility = View.GONE
                    sorted
                }
            }
            visibleVideos = if (q.isEmpty()) baseList else baseList.filter {
                it.title.lowercase().contains(q) ||
                    it.displayName.lowercase().contains(q) ||
                    it.folderName.lowercase().contains(q)
            }
            subtitleView.text = "${unhiddenVideos.size} videos • ${folderGroups.size} folders"
            adapter.setVideos(visibleVideos)
            emptyView.visibility = if (visibleVideos.isEmpty()) View.VISIBLE else View.GONE
            emptyView.text = if (currentTab == TAB_FAVS) "No favourite videos yet" else "No videos found"
        }
    }

    private fun showSortMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        val current = VideoStore.getSortBy(this)
        val items = listOf(
            VideoStore.SORT_DATE_DESC to "Newest First",
            VideoStore.SORT_NAME_ASC to "Name (A–Z)",
            VideoStore.SORT_SIZE_DESC to "Largest Size",
            VideoStore.SORT_DURATION_DESC to "Longest Duration"
        )
        items.forEach { (id, title) ->
            val label = if (id == current) "✓ $title" else title
            menu.menu.add(0, id, id, label)
        }
        menu.setOnMenuItemClickListener { item ->
            VideoStore.setSortBy(this, item.itemId)
            applyFilters()
            true
        }
        menu.show()
    }

    private fun showMoreMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 1, "Hidden Folders (${VideoStore.getHiddenFolders(this).size})")
        menu.menu.add(0, 2, 2, "Security Settings")
        menu.menu.add(0, 3, 3, "Refresh Library")
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> openHiddenFoldersProtected()
                2 -> SecurityHelper.showSecuritySettingsDialog(this, palette) {
                    securityBtn.text = if (VideoStore.isLockEnabled(this)) "🔒" else "🔓"
                }
                3 -> reloadVideos()
            }
            true
        }
        menu.show()
    }

    private fun openHiddenFoldersProtected() {
        val hidden = VideoStore.getHiddenFolders(this).toList()
        if (hidden.isEmpty()) {
            Toast.makeText(this, "No hidden folders", Toast.LENGTH_SHORT).show()
            return
        }
        if (VideoStore.isLockEnabled(this)) {
            SecurityHelper.showPinDialog(
                activity = this,
                palette = palette,
                titleText = "Hidden Folders",
                subtitleText = "Verify PIN to manage hidden folders",
                isSetup = false,
                allowCancel = true,
                onSuccess = { showHiddenFoldersDialog(hidden) }
            )
        } else {
            showHiddenFoldersDialog(hidden)
        }
    }

    private fun showHiddenFoldersDialog(hidden: List<String>) {
        val names = hidden.map { it.substringAfterLast("/") }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Hidden Folders (Tap to Unhide)")
            .setItems(names) { _, idx ->
                VideoStore.unhideFolder(this, hidden[idx])
                Toast.makeText(this, "Unhidden: ${names[idx]}", Toast.LENGTH_SHORT).show()
                applyFilters()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun playVideo(index: Int) {
        if (index !in visibleVideos.indices) return
        val ids = visibleVideos.map { it.id }.toLongArray()
        val titles = visibleVideos.map { it.title }.toTypedArray()
        val uris = visibleVideos.map { it.uri.toString() }.toTypedArray()
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra("ids", ids)
            putExtra("titles", titles)
            putExtra("uris", uris)
            putExtra("index", index)
        }
        startActivity(intent)
    }

    private fun showVideoMenu(anchor: View, item: VideoItem, idx: Int) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 1, "Play")
        menu.menu.add(0, 2, 2, if (VideoStore.isFav(this, item.id)) "Remove Favourite" else "Add to Favourites")
        menu.menu.add(0, 3, 3, "Rename Video")
        menu.menu.add(0, 4, 4, "Share Video")
        menu.menu.add(0, 5, 5, "Hide Folder (${item.folderName})")
        menu.menu.add(0, 8, 6, "File Details")
        menu.menu.add(0, 7, 7, "Extract Audio (Music)")
        menu.menu.add(0, 6, 7, "Delete Video")
        menu.setOnMenuItemClickListener { m ->
            when (m.itemId) {
                1 -> playVideo(idx)
                2 -> {
                    VideoStore.toggleFav(this, item.id)
                    applyFilters()
                }
                3 -> showRenameDialog(item)
                4 -> {
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "video/*"
                        putExtra(Intent.EXTRA_STREAM, item.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(share, "Share Video"))
                }
                5 -> {
                    VideoStore.hideFolder(this, item.folderPath)
                    Toast.makeText(this, "Folder hidden: ${item.folderName}", Toast.LENGTH_SHORT).show()
                    applyFilters()
                }
                8 -> showVideoDetails(item)
                7 -> {
                    Toast.makeText(this, "Extracting audio...", Toast.LENGTH_SHORT).show()
                    Thread {
                        val saved = AudioExtractor.extractToMusic(this, item.uri, item.displayName)
                        runOnUiThread {
                            if (saved != null) {
                                Toast.makeText(this, "Saved to Music: $saved", Toast.LENGTH_LONG).show()
                            } else {
                                Toast.makeText(this, "Could not extract audio", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }.start()
                }
                6 -> confirmDelete(item)
            }
            true
        }
        menu.show()
    }

    private fun showVideoDetails(item: VideoItem) {
        Toast.makeText(this, "Reading details...", Toast.LENGTH_SHORT).show()
        Thread {
            var res = "Unknown"
            var mime = "video/*"
            var fps = ""
            try {
                val mmr = android.media.MediaMetadataRetriever()
                mmr.setDataSource(this, item.uri)
                val w = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                val h = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                if (!w.isNullOrEmpty() && !h.isNullOrEmpty()) res = "${w} × ${h}"
                mime = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_MIMETYPE) ?: mime
                val frameRate = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                if (!frameRate.isNullOrEmpty()) fps = "$frameRate fps"
                mmr.release()
            } catch (_: Exception) {}

            val msg = buildString {
                append("নাম: ${item.displayName}\n")
                append("ফোল্ডার: ${item.folderName}\n")
                append("সাইজ: ${VideoRepo.formatSize(item.sizeBytes)}\n")
                append("দৈর্ঘ্য: ${VideoRepo.formatDuration(item.durationMs)}\n")
                append("রেজোলিউশন: $res\n")
                append("ফরম্যাট: $mime")
                if (fps.isNotEmpty()) append("\nFPS: $fps")
                append("\nলোকেশন: ${item.folderPath}")
            }
            runOnUiThread {
                AlertDialog.Builder(this)
                    .setTitle("📄 File Details")
                    .setMessage(msg)
                    .setPositiveButton("বন্ধ", null)
                    .show()
            }
        }.start()
    }

    private fun showRenameDialog(item: VideoItem) {
        val currentName = item.displayName
        val ext = if (currentName.contains(".")) "." + currentName.substringAfterLast(".") else ".mp4"
        val baseName = if (currentName.contains(".")) currentName.substringBeforeLast(".") else currentName

        val input = EditText(this).apply {
            setText(baseName)
            setSelection(baseName.length)
            setSingleLine(true)
            setPadding(d(16), d(12), d(16), d(12))
        }

        AlertDialog.Builder(this)
            .setTitle("Rename Video")
            .setView(input)
            .setPositiveButton("Rename") { _, _ ->
                val raw = input.text.toString().trim().replace("/", "_")
                if (raw.isEmpty()) {
                    Toast.makeText(this, "Name cannot be empty", Toast.LENGTH_SHORT).show()
                } else {
                    val finalDisplayName = if (raw.contains(".")) raw else raw + ext
                    performRename(item, finalDisplayName)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun performRename(item: VideoItem, newDisplayName: String) {
        try {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, newDisplayName)
                put(MediaStore.Video.Media.TITLE, newDisplayName.substringBeforeLast("."))
            }
            val rows = contentResolver.update(item.uri, values, null, null)
            if (rows > 0) {
                Toast.makeText(this, "Renamed to $newDisplayName", Toast.LENGTH_SHORT).show()
                reloadVideos()
            } else {
                Toast.makeText(this, "Rename failed", Toast.LENGTH_SHORT).show()
            }
        } catch (sec: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && sec is RecoverableSecurityException) {
                pendingRenameItem = item
                pendingRenameNewName = newDisplayName
                startIntentSenderForResult(sec.userAction.actionIntent.intentSender, REQ_RENAME, null, 0, 0, 0)
            } else {
                Toast.makeText(this, "Cannot rename file", Toast.LENGTH_SHORT).show()
            }
        } catch (_: Exception) {
            Toast.makeText(this, "Rename failed", Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmDelete(item: VideoItem) {
        AlertDialog.Builder(this)
            .setTitle("Delete Video?")
            .setMessage("Delete '${item.displayName}' permanently?")
            .setPositiveButton("Delete") { _, _ -> performDelete(item) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun performDelete(item: VideoItem) {
        try {
            val rows = contentResolver.delete(item.uri, null, null)
            if (rows > 0) {
                Toast.makeText(this, "Video deleted", Toast.LENGTH_SHORT).show()
                reloadVideos()
            }
        } catch (sec: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && sec is RecoverableSecurityException) {
                pendingDeleteItem = item
                startIntentSenderForResult(sec.userAction.actionIntent.intentSender, REQ_DELETE, null, 0, 0, 0)
            } else {
                Toast.makeText(this, "Cannot delete file", Toast.LENGTH_SHORT).show()
            }
        } catch (_: Exception) {
            Toast.makeText(this, "Delete failed", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_DELETE && resultCode == RESULT_OK) {
            pendingDeleteItem?.let { performDelete(it) }
            pendingDeleteItem = null
        } else if (requestCode == REQ_RENAME && resultCode == RESULT_OK) {
            val item = pendingRenameItem
            val name = pendingRenameNewName
            pendingRenameItem = null
            pendingRenameNewName = null
            if (item != null && name != null) {
                performRename(item, name)
            }
        }
    }

    override fun onBackPressed() {
        if (currentTab == TAB_FOLDERS && selectedFolderPath != null) {
            selectedFolderPath = null
            applyFilters()
        } else {
            super.onBackPressed()
        }
    }

    inner class LibraryAdapter : BaseAdapter() {
        private var videos: List<VideoItem> = emptyList()
        private var folders: List<FolderGroup> = emptyList()
        private var folderMode = false

        fun setVideos(list: List<VideoItem>) {
            folderMode = false
            videos = list
            notifyDataSetChanged()
        }

        fun setFolders(list: List<FolderGroup>) {
            folderMode = true
            folders = list
            notifyDataSetChanged()
        }

        override fun getCount(): Int = if (folderMode) folders.size else videos.size
        override fun getItem(position: Int): Any = if (folderMode) folders[position] else videos[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            return if (folderMode) buildFolderRow(folders[position]) else buildVideoRow(videos[position], position)
        }

        private fun buildFolderRow(group: FolderGroup): View {
            val card = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(d(14), d(14), d(10), d(14))
                background = ThemeHelper.roundRect(palette.surface, d(16).toFloat(), palette.border, d(1))
                setOnClickListener {
                    selectedFolderPath = group.path
                    applyFilters()
                }
            }
            val icon = TextView(this@MainActivity).apply {
                text = "📁"
                textSize = 24f
                gravity = Gravity.CENTER
                background = ThemeHelper.roundRect(palette.accentSoft, d(14).toFloat())
                layoutParams = LinearLayout.LayoutParams(d(48), d(48))
            }
            val info = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                lp.setMargins(d(14), 0, d(8), 0)
                layoutParams = lp
            }
            val name = TextView(this@MainActivity).apply {
                text = group.name
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(palette.textPrimary)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val meta = TextView(this@MainActivity).apply {
                text = "${group.videos.size} videos • ${VideoRepo.formatSize(group.totalSizeBytes)}"
                textSize = 12f
                setTextColor(palette.textSecondary)
                setPadding(0, d(2), 0, 0)
            }
            info.addView(name)
            info.addView(meta)

            val more = TextView(this@MainActivity).apply {
                text = "⋮"
                textSize = 20f
                setTextColor(palette.textSecondary)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(d(34), d(38))
                setOnClickListener { anchor ->
                    val menu = PopupMenu(this@MainActivity, anchor)
                    menu.menu.add(0, 1, 1, "Hide Folder")
                    menu.setOnMenuItemClickListener {
                        VideoStore.hideFolder(this@MainActivity, group.path)
                        Toast.makeText(this@MainActivity, "Folder hidden: ${group.name}", Toast.LENGTH_SHORT).show()
                        applyFilters()
                        true
                    }
                    menu.show()
                }
            }

            card.addView(icon)
            card.addView(info)
            card.addView(more)
            return card
        }

        private fun buildVideoRow(item: VideoItem, pos: Int): View {
            val card = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(d(10), d(10), d(8), d(10))
                background = ThemeHelper.roundRect(palette.surface, d(16).toFloat(), palette.border, d(1))
                setOnClickListener { playVideo(pos) }
            }

            val thumbBox = FrameLayout(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(d(122), d(72))
                background = ThemeHelper.roundRect(palette.surfaceElevated, d(12).toFloat())
                clipToOutline = true
            }
            val thumbImg = ImageView(this@MainActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            ThumbCache.load(this@MainActivity, item, thumbImg)
            thumbBox.addView(thumbImg)

            val durBadge = TextView(this@MainActivity).apply {
                text = VideoRepo.formatDuration(item.durationMs)
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setPadding(d(5), d(2), d(5), d(2))
                background = ThemeHelper.roundRect(Color.parseColor("#B3000000"), d(6).toFloat())
                val lp = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.END
                )
                lp.setMargins(0, 0, d(5), d(6))
                layoutParams = lp
            }
            thumbBox.addView(durBadge)

            val resumePos = VideoStore.getResumePos(this@MainActivity, item.uri.toString())
            val isNew = resumePos <= 0L && !VideoStore.isWatched(this@MainActivity, item.uri.toString())
            if (isNew) {
                val newBadge = TextView(this@MainActivity).apply {
                    text = "NEW"
                    textSize = 9f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    setPadding(d(5), d(2), d(5), d(2))
                    background = ThemeHelper.roundRect(Color.parseColor("#E11D48"), d(5).toFloat())
                    val lp = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.START
                    )
                    lp.setMargins(d(5), d(5), 0, 0)
                    layoutParams = lp
                }
                thumbBox.addView(newBadge)
            }
            if (resumePos > 0 && item.durationMs > 0) {
                val pct = ((resumePos * 100) / item.durationMs).toInt().coerceIn(2, 100)
                val bar = ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = pct
                    val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(3), Gravity.BOTTOM)
                    layoutParams = lp
                }
                thumbBox.addView(bar)
            }

            val info = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                lp.setMargins(d(12), 0, d(4), 0)
                layoutParams = lp
            }
            val title = TextView(this@MainActivity).apply {
                text = item.title
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(palette.textPrimary)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            val meta = TextView(this@MainActivity).apply {
                text = "${item.folderName} • ${VideoRepo.formatSize(item.sizeBytes)}"
                textSize = 11.5f
                setTextColor(palette.textSecondary)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, d(4), 0, 0)
            }
            info.addView(title)
            info.addView(meta)

            val favBtn = TextView(this@MainActivity).apply {
                text = if (VideoStore.isFav(this@MainActivity, item.id)) "❤️" else "🤍"
                textSize = 16f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(d(32), d(38))
                setOnClickListener {
                    val added = VideoStore.toggleFav(this@MainActivity, item.id)
                    text = if (added) "❤️" else "🤍"
                    if (currentTab == TAB_FAVS) applyFilters()
                }
            }

            val moreBtn = TextView(this@MainActivity).apply {
                text = "⋮"
                textSize = 20f
                setTextColor(palette.textSecondary)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(d(30), d(38))
                setOnClickListener { v -> showVideoMenu(v, item, pos) }
            }

            card.addView(thumbBox)
            card.addView(info)
            card.addView(favBtn)
            card.addView(moreBtn)
            return card
        }
    }
}
