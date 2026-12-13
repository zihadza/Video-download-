package com.zihad.fileeditor.ui

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import androidx.core.content.FileProvider
import com.zihad.fileeditor.NativeEngine
import java.io.BufferedInputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.zihad.fileeditor.R
import com.zihad.fileeditor.db.EditorDatabase
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

enum class SortMode(val code: String, val label: String) {
    NAME_ASC("NAME_ASC", "Name (A → Z)"),
    NAME_DESC("NAME_DESC", "Name (Z → A)"),
    SIZE_DESC("SIZE_DESC", "Size (Largest First)"),
    DATE_DESC("DATE_DESC", "Modified (Newest First)"),
    TYPE_ASC("TYPE_ASC", "File Type / Extension")
}

data class FolderStats(val fileCount: Int, val totalBytes: Long)
data class TreeActionItem(val id: Int, val title: String, val iconRes: Int)

object ProjectTreeHelper {

    var showHiddenFiles: Boolean = true
    var sortMode: SortMode = SortMode.NAME_ASC
    var foldersFirst: Boolean = true

    var fileClipPath: String? = null
    var fileClipIsMove: Boolean = false
    val multiClipPaths = mutableListOf<String>()

    var isMultiSelectMode: Boolean = false
    val selectedPaths = LinkedHashSet<String>()

    private val statsCache = ConcurrentHashMap<String, FolderStats>()
    private val statsExecutor = Executors.newFixedThreadPool(2)
    private val searchExecutor = Executors.newSingleThreadExecutor()
    private val uiHandler = Handler(Looper.getMainLooper())
    private val dateFmt = SimpleDateFormat("dd MMM hh:mm a", Locale.getDefault())

    @Volatile private var searchGen: Long = 0L

    fun loadState(db: EditorDatabase) {
        showHiddenFiles = db.getPref("show_hidden", "1") == "1"
        val sm = db.getPref("sort_mode", SortMode.NAME_ASC.code)
        sortMode = SortMode.values().firstOrNull { it.code == sm } ?: SortMode.NAME_ASC
        foldersFirst = db.getPref("folders_first", "1") == "1"
    }

    fun saveState(db: EditorDatabase) {
        db.setPref("show_hidden", if (showHiddenFiles) "1" else "0")
        db.setPref("sort_mode", sortMode.code)
        db.setPref("folders_first", if (foldersFirst) "1" else "0")
    }

    fun invalidateFolderCache(dirPath: String? = null) {
        if (dirPath == null) statsCache.clear() else statsCache.remove(dirPath)
    }

    fun formatSize(bytes: Long): String {
        val kb = bytes / 1024.0
        return when {
            bytes < 1024 -> "$bytes B"
            kb < 1024 -> String.format("%.1f KB", kb)
            kb < 1024 * 1024 -> String.format("%.2f MB", kb / 1024.0)
            else -> String.format("%.2f GB", kb / (1024.0 * 1024.0))
        }
    }

    fun formatTime(millis: Long): String = dateFmt.format(Date(millis))

    fun renderBreadcrumbs(
        scrollView: HorizontalScrollView,
        container: LinearLayout,
        currentDir: File,
        db: EditorDatabase? = null,
        onJumpToDir: (File) -> Unit
    ) {
        container.removeAllViews()
        if (db != null) {
            val pins = db.getPinnedFolders()
            val defaults = if (pins.isEmpty()) listOf(
                Environment.getExternalStorageDirectory().absolutePath to "SDCard",
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath to "Downloads"
            ) else pins.map { it.path to it.label }

            for ((pPath, lbl) in defaults) {
                val pf = File(pPath)
                if (!pf.exists()) continue
                val d = container.resources.displayMetrics.density
                val chip = LinearLayout(container.context).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.bg_pill_btn)
                    setPadding((10 * d).toInt(), (4 * d).toInt(), (10 * d).toInt(), (4 * d).toInt())
                    addView(ImageView(context).apply { setImageResource(R.drawable.ic_folder); layoutParams = LinearLayout.LayoutParams((13 * d).toInt(), (13 * d).toInt()) })
                    addView(TextView(context).apply { text = " $lbl"; textSize = 11f; setTextColor(Color.parseColor("#E3B341")) })
                    setOnClickListener { onJumpToDir(pf) }
                    setOnLongClickListener {
                        if (pins.any { it.path == pPath }) {
                            db.unpinFolder(pPath)
                            Toast.makeText(context, "Unpinned $lbl", Toast.LENGTH_SHORT).show()
                            renderBreadcrumbs(scrollView, container, currentDir, db, onJumpToDir)
                        }
                        true
                    }
                }
                container.addView(chip)
                container.addView(TextView(container.context).apply { text = " "; textSize = 11f })
            }
            val gitRoot = GitStatusHelper.findGitRoot(currentDir)
            if (gitRoot != null) {
                val br = GitStatusHelper.getCurrentBranch(gitRoot)
                if (br.isNotEmpty()) {
                    container.addView(TextView(container.context).apply {
                        text = "git:$br"
                        textSize = 11f
                        setTextColor(Color.parseColor("#3FB950"))
                        setBackgroundResource(R.drawable.bg_pill_btn)
                        setPadding(12, 5, 12, 5)
                    })
                    container.addView(TextView(container.context).apply { text = " | "; setTextColor(Color.parseColor("#6E7681")) })
                }
            }
        }

        val rootPath = Environment.getExternalStorageDirectory().absolutePath.trimEnd('/')
        val curPath = currentDir.absolutePath.trimEnd('/')
        val chain = mutableListOf<File>()
        if (curPath == rootPath || curPath.startsWith("$rootPath/")) {
            val rel = curPath.removePrefix(rootPath).trim('/')
            chain.add(File(rootPath))
            if (rel.isNotEmpty()) {
                var acc = File(rootPath)
                for (seg in rel.split('/')) { acc = File(acc, seg); chain.add(acc) }
            }
        } else {
            var cur: File? = currentDir
            while (cur != null) { chain.add(cur); cur = cur.parentFile }
            chain.reverse()
        }

        for (i in chain.indices) {
            val dir = chain[i]; val isLast = (i == chain.size - 1)
            val isIntRoot = dir.absolutePath.trimEnd('/') == rootPath
            val label = when { isIntRoot -> "Internal"; dir.name.isEmpty() -> "/"; else -> dir.name }
            val d = container.resources.displayMetrics.density
            val chip = LinearLayout(container.context).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_pill_btn)
                setPadding((10 * d).toInt(), (5 * d).toInt(), (10 * d).toInt(), (5 * d).toInt())
                if (isIntRoot) addView(ImageView(context).apply { setImageResource(R.drawable.ic_tree_folder_open); layoutParams = LinearLayout.LayoutParams((14 * d).toInt(), (14 * d).toInt()); setPadding(0, 0, (4 * d).toInt(), 0) })
                addView(TextView(context).apply { text = label; textSize = 11.5f; setTextColor(if (isLast) Color.parseColor("#58A6FF") else Color.parseColor("#E6EDF3")) })
                setOnClickListener { if (!isLast) onJumpToDir(dir) }
            }
            container.addView(chip)
            if (!isLast) container.addView(TextView(container.context).apply { text = " › "; textSize = 13f; setTextColor(Color.parseColor("#6E7681")) })
        }
        scrollView.post { scrollView.fullScroll(View.FOCUS_RIGHT) }
    }

    fun bindCurrentFolderOnly(
        listView: ListView,
        dir: File,
        activeFilePath: String?,
        onFolderOpen: (File) -> Unit,
        onFileSelected: (File) -> Unit,
        onLongPressItem: (File) -> Unit
    ) {
        val entries = mutableListOf<File>()
        val isBack = mutableListOf<Boolean>()
        val loadGen = System.nanoTime()
        listView.tag = loadGen
        val gitRoot = GitStatusHelper.findGitRoot(dir)

        val rootPath = Environment.getExternalStorageDirectory().absolutePath.trimEnd('/')
        val isAtRoot = dir.absolutePath.trimEnd('/') == rootPath || !dir.absolutePath.trimEnd('/').startsWith(rootPath)
        if (!isAtRoot) { dir.parentFile?.let { entries.add(it); isBack.add(true) } }
        var lastAnimPos = -1

        val treeAdapter = object : BaseAdapter() {
            override fun getCount(): Int = entries.size
            override fun getItem(pos: Int): Any = entries[pos]
            override fun getItemId(pos: Int): Long = pos.toLong()

            override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: LayoutInflater.from(parent.context).inflate(R.layout.item_tree_node, parent, false)
                val rowLayout = view.findViewById<LinearLayout>(R.id.llTreeRow)
                val ivIcon = view.findViewById<ImageView>(R.id.ivTreeIcon)
                val tvName = view.findViewById<TextView>(R.id.tvNodeName)
                val tvMeta = view.findViewById<TextView>(R.id.tvNodeMeta)

                val f = entries[pos]; val path = f.absolutePath
                rowLayout.tag = path; rowLayout.setPadding(16, 14, 14, 14)

                val isMultiSel = !isBack[pos] && isMultiSelectMode && path in selectedPaths
                val isSelected = !isBack[pos] && !f.isDirectory && path == activeFilePath
                rowLayout.setBackgroundColor(when {
                    isMultiSel -> Color.parseColor("#1F3A5F")
                    isSelected -> Color.parseColor("#1F2937")
                    else -> Color.TRANSPARENT
                })

                val prefix = if (isMultiSel) "☑ " else if (isMultiSelectMode && !isBack[pos]) "☐ " else ""
                if (isBack[pos]) {
                    ivIcon.setImageResource(R.drawable.ic_tree_folder_open)
                    tvName.text = ".. (Parent Folder)"; tvName.setTextColor(Color.parseColor("#8B949E"))
                    tvMeta.text = "Tap to go up"
                } else if (f.isDirectory) {
                    ivIcon.setImageResource(R.drawable.ic_tree_folder_closed)
                    tvName.text = "$prefix${f.name}"; tvName.setTextColor(Color.parseColor("#E6EDF3"))
                    val timeStr = formatTime(f.lastModified())
                    val cached = statsCache[path]
                    if (cached != null) tvMeta.text = "${cached.fileCount} items • ${formatSize(cached.totalBytes)} • $timeStr"
                    else {
                        tvMeta.text = "Calculating... • $timeStr"
                        statsExecutor.execute {
                            val st = computeFolderStats(f); statsCache[path] = st
                            uiHandler.post { if (rowLayout.tag == path) tvMeta.text = "${st.fileCount} items • ${formatSize(st.totalBytes)} • $timeStr" }
                        }
                    }
                } else {
                    ivIcon.setImageResource(iconForFile(f))
                    val badge = GitStatusHelper.getBadge(f, gitRoot)
                    tvName.text = "$prefix${f.name}$badge"
                    tvName.setTextColor(when {
                        badge.isNotEmpty() -> Color.parseColor("#FFA657")
                        isSelected -> Color.parseColor("#58A6FF")
                        else -> Color.parseColor("#E6EDF3")
                    })
                    tvMeta.text = "${formatSize(f.length())} • ${formatTime(f.lastModified())}"
                }
                view.animate().cancel()
                if (pos > lastAnimPos && pos < 16) {
                    lastAnimPos = pos
                    view.alpha = 0f
                    view.translationX = -26f
                    view.animate().alpha(1f).translationX(0f).setDuration(160L)
                        .setStartDelay((pos * 16L).coerceAtMost(140L)).start()
                } else {
                    view.alpha = 1f; view.translationX = 0f
                }
                return view
            }
        }

        listView.adapter = treeAdapter
        statsExecutor.execute {
            val rawList = dir.listFiles()?.filter { showHiddenFiles || !it.name.startsWith(".") } ?: emptyList()
            val sorted = rawList.sortedWith(buildComparator())
            uiHandler.post {
                if (listView.tag == loadGen) {
                    for (c in sorted) { entries.add(c); isBack.add(false) }
                    treeAdapter.notifyDataSetChanged()
                }
            }
        }

        listView.setOnItemClickListener { _, _, pos, _ ->
            val target = entries[pos]
            if (isMultiSelectMode && !isBack[pos]) {
                val p = target.absolutePath
                if (p in selectedPaths) selectedPaths.remove(p) else selectedPaths.add(p)
                treeAdapter.notifyDataSetChanged()
                return@setOnItemClickListener
            }
            if (target.isDirectory) onFolderOpen(target) else onFileSelected(target)
        }

        listView.setOnItemLongClickListener { _, _, pos, _ ->
            if (isBack[pos]) return@setOnItemLongClickListener false
            onLongPressItem(entries[pos])
            true
        }
    }

    private fun buildComparator(): Comparator<File> {
        val base = when (sortMode) {
            SortMode.NAME_ASC -> compareBy<File> { it.name.lowercase() }
            SortMode.NAME_DESC -> compareByDescending<File> { it.name.lowercase() }
            SortMode.SIZE_DESC -> compareByDescending<File> { it.length() }.thenBy { it.name.lowercase() }
            SortMode.DATE_DESC -> compareByDescending<File> { it.lastModified() }.thenBy { it.name.lowercase() }
            SortMode.TYPE_ASC -> compareBy<File> { it.extension.lowercase() }.thenBy { it.name.lowercase() }
        }
        return if (foldersFirst) compareBy<File> { !it.isDirectory }.then(base) else base
    }

    private fun computeFolderStats(dir: File): FolderStats {
        var count = 0; var total = 0L; var scannedDirs = 0
        fun walk(d: File) {
            if (scannedDirs > 300) return; scannedDirs++
            val list = d.listFiles() ?: return
            for (f in list) {
                if (f.isDirectory) { count++; walk(f) }
                else { count++; total += f.length() }
            }
        }
        walk(dir); return FolderStats(count, total)
    }

    fun showSortDialog(context: Context, db: EditorDatabase, onUpdated: () -> Unit) {
        val modes = SortMode.values()
        val items = mutableListOf<TreeActionItem>()
        for (i in modes.indices) {
            val mark = if (modes[i] == sortMode) " ✓" else ""
            items.add(TreeActionItem(i, "${modes[i].label}$mark", R.drawable.ic_sort))
        }
        items.add(TreeActionItem(99, "Folders First: ${if (foldersFirst) "ON ✓" else "OFF"}", R.drawable.ic_tree_folder_closed))
        showIconActionDialog(context, "Sort Files & Folders", items) { id ->
            if (id == 99) foldersFirst = !foldersFirst else if (id in modes.indices) sortMode = modes[id]
            saveState(db); onUpdated()
        }
    }

    fun showContextMenu(
        context: Context,
        target: File,
        db: EditorDatabase? = null,
        onCopyOrMoveClipChanged: () -> Unit,
        onRefreshDir: () -> Unit,
        onFileRenamed: (oldPath: String, newFile: File) -> Unit,
        onFileDeleted: (deletedPath: String) -> Unit,
        onOpenArchive: ((File) -> Unit)? = null,
        onGrepFolder: ((File) -> Unit)? = null,
        onCompareWithCurrent: ((File) -> Unit)? = null,
        onOpenSplitSecond: ((File) -> Unit)? = null
    ) {
        val actions = mutableListOf(
            TreeActionItem(0, "Copy", R.drawable.ic_copy),
            TreeActionItem(1, "Move (Cut)", R.drawable.ic_move),
            TreeActionItem(10, "Duplicate Here", R.drawable.ic_copy),
            TreeActionItem(2, "Rename", R.drawable.ic_rename),
            TreeActionItem(11, "Copy Full Path", R.drawable.ic_code),
            TreeActionItem(12, "Compress to .zip Here", R.drawable.ic_tree_zip),
            TreeActionItem(3, "Move to Trash (Safe)", R.drawable.ic_delete),
            TreeActionItem(8, "Delete Permanently", R.drawable.ic_delete),
            TreeActionItem(4, "Properties & Info", R.drawable.ic_info),
            TreeActionItem(6, if (isMultiSelectMode) "Batch Actions / Exit Multi-Select" else "Multi-Select Files", R.drawable.ic_edit)
        )
        if (target.isDirectory) {
            if (db != null) actions.add(TreeActionItem(7, "Pin Folder to Quick Bar", R.drawable.ic_folder))
            actions.add(TreeActionItem(13, "Search Text Inside Folder (Grep)", R.drawable.ic_search))
            actions.add(TreeActionItem(14, "Analyze Folder Size & Types", R.drawable.ic_history))
            actions.add(TreeActionItem(15, "Start Local HTTP Server Here", R.drawable.ic_play))
        } else {
            actions.add(TreeActionItem(16, "Share File...", R.drawable.ic_tools))
            actions.add(TreeActionItem(5, "Open in Other App", R.drawable.ic_tools))
            actions.add(TreeActionItem(17, "Compare Visual Diff w/ Current", R.drawable.ic_tree_doc))
            actions.add(TreeActionItem(18, "Open in Split Reference Editor", R.drawable.ic_code))
            actions.add(TreeActionItem(19, "Hex Viewer (C++)", R.drawable.ic_tree_code))
            actions.add(TreeActionItem(20, "Checksum (MD5 / SHA-1 / SHA-256)", R.drawable.ic_info))
            if (target.extension.lowercase() in setOf("apk", "zip", "jar", "aab") && onOpenArchive != null) {
                actions.add(TreeActionItem(9, "Explore Archive (APK/ZIP)", R.drawable.ic_tree_zip))
            }
        }

        showIconActionDialog(context, target.name, actions) { id ->
            when (id) {
                10 -> duplicateTarget(context, target, onRefreshDir)
                11 -> {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("path", target.absolutePath))
                    Toast.makeText(context, "Copied: ${target.absolutePath}", Toast.LENGTH_SHORT).show()
                }
                12 -> zipTargetHere(context, target, onRefreshDir)
                13 -> onGrepFolder?.invoke(target)
                14 -> showFolderAnalyzer(context, target)
                15 -> {
                    val ok = NativeEngine.nativeStartHttpServerEx(target.absolutePath, 8080, true)
                    val ip = NativeEngine.nativeGetLocalIp()
                    AlertDialog.Builder(context).setTitle("HTTP Server: ${target.name}")
                        .setMessage(if (ok) "Serving at:\nhttp://$ip:8080/\nhttp://127.0.0.1:8080/" else "Port 8080 busy!")
                        .setPositiveButton("Copy URL") { _, _ ->
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("url", "http://$ip:8080/"))
                        }
                        .setNeutralButton("Stop Server") { _, _ -> NativeEngine.nativeStopHttpServer() }
                        .setNegativeButton("Close", null).show()
                }
                16 -> shareFile(context, target)
                17 -> onCompareWithCurrent?.invoke(target)
                18 -> onOpenSplitSecond?.invoke(target)
                19 -> ProToolsDialogs.showHexViewer(context, target.absolutePath)
                20 -> showChecksumsDialog(context, target)
                0 -> { multiClipPaths.clear(); fileClipPath = target.absolutePath; fileClipIsMove = false; onCopyOrMoveClipChanged(); Toast.makeText(context, "Copied: ${target.name}", Toast.LENGTH_SHORT).show() }
                1 -> { multiClipPaths.clear(); fileClipPath = target.absolutePath; fileClipIsMove = true; onCopyOrMoveClipChanged(); Toast.makeText(context, "Ready to Move: ${target.name}", Toast.LENGTH_SHORT).show() }
                2 -> showRenameDialog(context, target) { newFile -> invalidateFolderCache(target.parent); onFileRenamed(target.absolutePath, newFile); onRefreshDir() }
                3 -> statsExecutor.execute {
                    val ok = SafetyManager.moveToTrash(context, target)
                    uiHandler.post {
                        if (ok) { invalidateFolderCache(target.parent); onFileDeleted(target.absolutePath); onRefreshDir(); Toast.makeText(context, "Moved to Trash", Toast.LENGTH_SHORT).show() }
                        else Toast.makeText(context, "Trash failed!", Toast.LENGTH_SHORT).show()
                    }
                }
                8 -> AlertDialog.Builder(context).setTitle("Permanently Delete ${target.name}?").setMessage("Cannot be undone.")
                    .setPositiveButton("Delete") { _, _ ->
                        statsExecutor.execute {
                            val ok = target.deleteRecursively()
                            uiHandler.post { if (ok) { invalidateFolderCache(target.parent); onFileDeleted(target.absolutePath); onRefreshDir() } }
                        }
                    }.setNegativeButton("Cancel", null).show()
                4 -> showPropertiesDialog(context, target)
                5 -> ExtensionManager.openInExternalApp(context, target)
                6 -> {
                    if (!isMultiSelectMode) {
                        isMultiSelectMode = true; selectedPaths.clear(); selectedPaths.add(target.absolutePath); onRefreshDir()
                        Toast.makeText(context, "Tap items to select, long-press any for Batch Actions", Toast.LENGTH_SHORT).show()
                    } else showMultiSelectBatchDialog(context, onCopyOrMoveClipChanged, onRefreshDir, onFileDeleted)
                }
                7 -> { db?.pinFolder(target.absolutePath, target.name); onRefreshDir(); Toast.makeText(context, "Pinned ★${target.name}", Toast.LENGTH_SHORT).show() }
                9 -> onOpenArchive?.invoke(target)
            }
        }
    }

    private fun showMultiSelectBatchDialog(
        context: Context,
        onCopyOrMoveClipChanged: () -> Unit,
        onRefreshDir: () -> Unit,
        onFileDeleted: (String) -> Unit
    ) {
        val count = selectedPaths.size
        val opts = listOf(
            TreeActionItem(0, "Copy $count Selected", R.drawable.ic_copy),
            TreeActionItem(1, "Move $count Selected", R.drawable.ic_move),
            TreeActionItem(2, "Move $count to Trash", R.drawable.ic_delete),
            TreeActionItem(3, "Exit Multi-Select", R.drawable.ic_close)
        )
        showIconActionDialog(context, "Selected: $count items", opts) { id ->
            when (id) {
                0 -> { multiClipPaths.clear(); multiClipPaths.addAll(selectedPaths); fileClipPath = multiClipPaths.firstOrNull(); fileClipIsMove = false; isMultiSelectMode = false; selectedPaths.clear(); onCopyOrMoveClipChanged(); onRefreshDir() }
                1 -> { multiClipPaths.clear(); multiClipPaths.addAll(selectedPaths); fileClipPath = multiClipPaths.firstOrNull(); fileClipIsMove = true; isMultiSelectMode = false; selectedPaths.clear(); onCopyOrMoveClipChanged(); onRefreshDir() }
                2 -> {
                    val copy = selectedPaths.toList(); isMultiSelectMode = false; selectedPaths.clear()
                    statsExecutor.execute {
                        copy.forEach { p -> if (SafetyManager.moveToTrash(context, File(p))) uiHandler.post { onFileDeleted(p) } }
                        uiHandler.post { invalidateFolderCache(); onRefreshDir(); Toast.makeText(context, "Moved ${copy.size} to Trash", Toast.LENGTH_SHORT).show() }
                    }
                }
                3 -> { isMultiSelectMode = false; selectedPaths.clear(); onRefreshDir() }
            }
        }
    }

    fun pasteClipIntoDir(context: Context, destDir: File, onDone: () -> Unit) {
        val list = if (multiClipPaths.isNotEmpty()) multiClipPaths.toList() else listOfNotNull(fileClipPath)
        if (list.isEmpty()) return
        Toast.makeText(context, if (fileClipIsMove) "Moving ${list.size}..." else "Copying ${list.size}...", Toast.LENGTH_SHORT).show()
        statsExecutor.execute {
            for (srcPath in list) {
                val src = File(srcPath); if (!src.exists()) continue
                var dest = File(destDir, src.name)
                if (dest.absolutePath == src.absolutePath) dest = File(destDir, "copy_${src.name}")
                try {
                    if (fileClipIsMove) { if (!src.renameTo(dest)) { src.copyRecursively(dest, true); src.deleteRecursively() } }
                    else src.copyRecursively(dest, true)
                } catch (_: Exception) {}
                invalidateFolderCache(src.parent)
            }
            invalidateFolderCache(destDir.absolutePath)
            uiHandler.post {
                if (fileClipIsMove) { fileClipPath = null; multiClipPaths.clear() }
                Toast.makeText(context, "Paste complete!", Toast.LENGTH_SHORT).show()
                onDone()
            }
        }
    }

    private fun duplicateTarget(context: Context, target: File, onRefreshDir: () -> Unit) {
        val base = if (target.isDirectory || target.extension.isEmpty()) "${target.name}_copy" else "${target.nameWithoutExtension}_copy.${target.extension}"
        val dest = File(target.parentFile, base)
        Toast.makeText(context, "Duplicating...", Toast.LENGTH_SHORT).show()
        statsExecutor.execute {
            val ok = try { target.copyRecursively(dest, overwrite = false) } catch (_: Exception) { false }
            uiHandler.post {
                invalidateFolderCache(target.parent)
                Toast.makeText(context, if (ok) "Created: ${dest.name}" else "Duplicate failed!", Toast.LENGTH_SHORT).show()
                onRefreshDir()
            }
        }
    }

    private fun zipTargetHere(context: Context, target: File, onRefreshDir: () -> Unit) {
        val destZip = File(target.parentFile, "${target.name}.zip")
        Toast.makeText(context, "Compressing ${target.name}...", Toast.LENGTH_SHORT).show()
        statsExecutor.execute {
            val ok = if (target.isDirectory) ProNetworkAndExport.zipProjectFolder(target, destZip).isSuccess
            else try {
                ZipOutputStream(FileOutputStream(destZip)).use { zos ->
                    zos.putNextEntry(ZipEntry(target.name))
                    BufferedInputStream(FileInputStream(target), 32768).use { it.copyTo(zos, 32768) }
                    zos.closeEntry()
                }; true
            } catch (_: Exception) { false }
            uiHandler.post {
                invalidateFolderCache(target.parent)
                Toast.makeText(context, if (ok) "Saved: ${destZip.name}" else "ZIP failed!", Toast.LENGTH_SHORT).show()
                onRefreshDir()
            }
        }
    }

    private fun shareFile(context: Context, file: File) {
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "*/*"; putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Share ${file.name}"))
        } catch (e: Exception) { Toast.makeText(context, "Share error: ${e.message}", Toast.LENGTH_SHORT).show() }
    }

    private fun showChecksumsDialog(context: Context, file: File) {
        val tv = TextView(context).apply { setPadding(36, 24, 36, 24); setTextColor(Color.parseColor("#E6EDF3")); text = "Computing MD5, SHA-1, SHA-256..." }
        AlertDialog.Builder(context).setTitle("Checksums: ${file.name}").setView(tv)
            .setPositiveButton("Copy") { _, _ ->
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("hash", tv.text.toString()))
            }.setNegativeButton("Close", null).show()
        statsExecutor.execute {
            val res = try {
                val md5 = MessageDigest.getInstance("MD5")
                val sha1 = MessageDigest.getInstance("SHA-1")
                val sha256 = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(32768)
                FileInputStream(file).use { fis ->
                    var r = fis.read(buf)
                    while (r > 0) { md5.update(buf, 0, r); sha1.update(buf, 0, r); sha256.update(buf, 0, r); r = fis.read(buf) }
                }
                fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
                "Size: ${formatSize(file.length())}\n\nMD5:\n${hex(md5.digest())}\n\nSHA-1:\n${hex(sha1.digest())}\n\nSHA-256:\n${hex(sha256.digest())}"
            } catch (e: Exception) { "Error: ${e.message}" }
            uiHandler.post { tv.text = res }
        }
    }

    private fun showFolderAnalyzer(context: Context, dir: File) {
        val tv = TextView(context).apply { setPadding(36, 24, 36, 24); setTextColor(Color.parseColor("#E6EDF3")); text = "Analyzing ${dir.name}..." }
        AlertDialog.Builder(context).setTitle("Analyzer: ${dir.name}").setView(ScrollView(context).apply { addView(tv) }).setPositiveButton("OK", null).show()
        statsExecutor.execute {
            val extMap = HashMap<String, Pair<Int, Long>>()
            val bigFiles = mutableListOf<Pair<String, Long>>()
            var totalBytes = 0L; var fileCount = 0; var dirs = 0
            fun walk(d: File) {
                if (dirs > 600) return; dirs++
                d.listFiles()?.forEach { f ->
                    if (f.isDirectory) walk(f)
                    else {
                        fileCount++; val len = f.length(); totalBytes += len
                        val ext = f.extension.lowercase().ifEmpty { "(none)" }
                        val cur = extMap[ext] ?: (0 to 0L)
                        extMap[ext] = (cur.first + 1) to (cur.second + len)
                        bigFiles.add(f.name to len)
                    }
                }
            }
            walk(dir)
            val topExt = extMap.entries.sortedByDescending { it.value.second }.take(10)
                .joinToString("\n") { ".${it.key}: ${it.value.first} files (${formatSize(it.value.second)})" }
            val topFiles = bigFiles.sortedByDescending { it.second }.take(8)
                .joinToString("\n") { "• ${it.first} (${formatSize(it.second)})" }
            uiHandler.post {
                tv.text = "Total Files: $fileCount • Total Size: ${formatSize(totalBytes)}\n\n=== By Extension ===\n$topExt\n\n=== Largest Files ===\n$topFiles"
            }
        }
    }

    private fun showRenameDialog(context: Context, target: File, onRenamed: (File) -> Unit) {
        val input = EditText(context).apply { setText(target.name) }
        AlertDialog.Builder(context).setTitle("Rename").setView(input)
            .setPositiveButton("Rename") { _, _ ->
                val newName = input.text.toString().trim(); if (newName.isEmpty()) return@setPositiveButton
                val dest = File(target.parentFile, newName)
                if (target.renameTo(dest)) onRenamed(dest) else Toast.makeText(context, "Rename failed!", Toast.LENGTH_SHORT).show()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showPropertiesDialog(context: Context, target: File) {
        val perms = "${if (target.canRead()) "R" else "-"}${if (target.canWrite()) "W" else "-"}${if (target.canExecute()) "X" else "-"}"
        val tv = TextView(context).apply { setPadding(36, 24, 36, 24); setTextColor(Color.parseColor("#E6EDF3")); text = "Loading..." }
        AlertDialog.Builder(context).setTitle("Properties: ${target.name}").setView(tv).setPositiveButton("OK", null).show()
        statsExecutor.execute {
            val info = if (target.isDirectory) {
                val st = computeFolderStats(target)
                "Type: Folder\nPath: ${target.absolutePath}\nItems: ${st.fileCount}\nTotal Size: ${formatSize(st.totalBytes)}\nModified: ${formatTime(target.lastModified())}\nPermissions: $perms"
            } else {
                "Type: ${target.extension.uppercase().ifEmpty { "FILE" }}\nPath: ${target.absolutePath}\nSize: ${formatSize(target.length())} (${target.length()} bytes)\nModified: ${formatTime(target.lastModified())}\nPermissions: $perms"
            }
            uiHandler.post { tv.text = info }
        }
    }

    fun runUniversalSearch(
        listView: ListView, searchRoot: File, query: String, activeFilePath: String?,
        onFolderJump: (File) -> Unit, onFileOpen: (File) -> Unit, onStatusUpdate: (String) -> Unit, priorityDir: File? = null
    ) {
        val gen = ++searchGen; val q = query.trim().lowercase(); val matches = mutableListOf<File>()
        val adapter = object : BaseAdapter() {
            override fun getCount() = matches.size
            override fun getItem(pos: Int) = matches[pos]
            override fun getItemId(pos: Int) = pos.toLong()
            override fun getView(pos: Int, cv: View?, parent: ViewGroup): View {
                val v = cv ?: LayoutInflater.from(parent.context).inflate(R.layout.item_tree_node, parent, false)
                val iv = v.findViewById<ImageView>(R.id.ivTreeIcon); val tvName = v.findViewById<TextView>(R.id.tvNodeName); val tvMeta = v.findViewById<TextView>(R.id.tvNodeMeta)
                val f = matches[pos]
                iv.setImageResource(if (f.isDirectory) R.drawable.ic_tree_folder_closed else iconForFile(f))
                tvName.text = f.name; tvName.setTextColor(if (f.absolutePath == activeFilePath) Color.parseColor("#58A6FF") else Color.parseColor("#E6EDF3"))
                tvMeta.text = if (f.isDirectory) "DIR • ${f.parent ?: ""}" else "${formatSize(f.length())} • ${f.parent ?: ""}"
                return v
            }
        }
        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, pos, _ -> val t = matches[pos]; if (t.isDirectory) onFolderJump(t) else onFileOpen(t) }
        onStatusUpdate("Searching '$query'...")

        searchExecutor.execute {
            val queue = ArrayDeque<File>(); val seen = HashSet<String>()
            if (priorityDir != null && priorityDir.exists() && priorityDir.absolutePath != searchRoot.absolutePath) queue.add(priorityDir)
            queue.add(searchRoot)
            var visited = 0; var foundTotal = 0; val batch = ArrayList<File>(20); var lastPost = System.currentTimeMillis()
            fun flush(force: Boolean) {
                if (batch.isEmpty()) return
                val now = System.currentTimeMillis()
                if (!force && batch.size < 12 && now - lastPost < 90L) return
                val copy = ArrayList(batch); batch.clear(); lastPost = now
                uiHandler.post { if (searchGen == gen) { matches.addAll(copy); adapter.notifyDataSetChanged() } }
            }
            while (queue.isNotEmpty() && foundTotal < 150 && searchGen == gen && visited < 6000) {
                val dir = queue.removeFirst(); if (!seen.add(dir.absolutePath)) continue; visited++
                val children = dir.listFiles() ?: continue
                for (c in children) {
                    if (searchGen != gen) return@execute
                    if (!showHiddenFiles && c.name.startsWith(".")) continue
                    if (c.name.lowercase().contains(q)) { batch.add(c); foundTotal++; flush(false); if (foundTotal >= 150) break }
                    if (c.isDirectory && c.name != "Android" && !c.name.startsWith(".git")) queue.addLast(c)
                }
            }
            flush(true)
            uiHandler.post { if (searchGen == gen) onStatusUpdate("Found $foundTotal matches for '$query'") }
        }
    }

    fun showIconActionDialog(context: Context, title: String, items: List<TreeActionItem>, onSelect: (Int) -> Unit) {
        val lv = ListView(context)
        lv.adapter = object : BaseAdapter() {
            override fun getCount() = items.size; override fun getItem(p: Int) = items[p]; override fun getItemId(p: Int) = items[p].id.toLong()
            override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
                val v = cv ?: LayoutInflater.from(context).inflate(R.layout.item_tree_node, parent, false)
                val iv = v.findViewById<ImageView>(R.id.ivTreeIcon); val tn = v.findViewById<TextView>(R.id.tvNodeName); val tm = v.findViewById<TextView>(R.id.tvNodeMeta)
                iv.setImageResource(items[p].iconRes); tn.text = items[p].title; tn.setTextColor(Color.parseColor("#E6EDF3")); tm.visibility = View.GONE
                return v
            }
        }
        val d = context.resources.displayMetrics.density
        val sheet = BottomSheetDialog(context)
        val wrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#161B22"))
                val r = 18f * d; cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            addView(View(context).apply {
                background = GradientDrawable().apply { setColor(Color.parseColor("#484F58")); cornerRadius = 4f * d }
                layoutParams = LinearLayout.LayoutParams((42 * d).toInt(), (4 * d).toInt()).apply { topMargin = (10 * d).toInt(); bottomMargin = (8 * d).toInt() }
            })
            addView(TextView(context).apply {
                text = title; textSize = 14.5f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#F0F6FC"))
                setPadding((16 * d).toInt(), (2 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            val maxH = (context.resources.displayMetrics.heightPixels * 0.62f).toInt()
            lv.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (items.size > 7) maxH else ViewGroup.LayoutParams.WRAP_CONTENT)
            addView(lv)
        }
        sheet.setContentView(wrap)
        sheet.setOnShowListener { (wrap.parent as? View)?.setBackgroundColor(Color.TRANSPARENT) }
        lv.setOnItemClickListener { _, _, pos, _ -> sheet.dismiss(); onSelect(items[pos].id) }
        sheet.show()
    }

    fun iconForFile(file: File): Int {
        val name = file.name.lowercase(); val ext = file.extension.lowercase()
        return when {
            name == ".htaccess" || name.startsWith(".env") || name == ".gitignore" ||
            ext in setOf("conf","cfg","ini","properties","json","json5","geojson","topojson","xml","xsl","yml","yaml","toml","gradle") -> R.drawable.ic_tree_config
            ext in setOf("html","htm","xhtml","vue","svelte") -> R.drawable.ic_tree_html
            ext in setOf("css","scss","sass","less") -> R.drawable.ic_tree_css
            ext in setOf("js","mjs","cjs","ts","jsx","tsx") -> R.drawable.ic_tree_js
            ext in setOf("php","phtml") -> R.drawable.ic_tree_php
            ext in setOf("py","pyw") -> R.drawable.ic_tree_python
            ext in setOf("java","kt","kts") -> R.drawable.ic_tree_java
            ext in setOf("c","cpp","cc","h","hpp","cs","sh","bash","sql","rs","go","dart","lua","rb","swift","so","dex","bin") -> R.drawable.ic_tree_code
            ext in setOf("png","jpg","jpeg","gif","webp","bmp","svg","ico") -> R.drawable.ic_tree_image
            ext in setOf("mp4","mkv","avi","mov","webm","flv","3gp","mp3","wav","m4a","ass","srt") -> R.drawable.ic_tree_video
            ext == "pdf" -> R.drawable.ic_tree_pdf
            ext in setOf("txt","md","markdown","doc","docx","xls","xlsx","xlsm","ppt","pptx","rtf","csv","log","odt") -> R.drawable.ic_tree_doc
            ext in setOf("zip","rar","7z","tar","gz","apk","jar","aab") -> R.drawable.ic_tree_zip
            else -> R.drawable.ic_tree_file
        }
    }
}
