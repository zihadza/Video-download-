package com.zihad.fileeditor

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.Base64
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.zihad.fileeditor.db.EditorDatabase
import com.zihad.fileeditor.ui.*
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.ArrayDeque
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var db: EditorDatabase
    private lateinit var adapter: VirtualEditorAdapter
    private lateinit var recyclerView: RecyclerView
    private lateinit var svCodeEditor: ScrollView
    private lateinit var hsvCodeHoriz: HorizontalScrollView
    private lateinit var tvCodeGutter: TextView
    private lateinit var canvasView: ZihadCodeCanvasView
    private lateinit var codeOverlay: EditorOverlayPack
    private lateinit var listOverlay: EditorOverlayPack
    private lateinit var canvasFindBar: LinearLayout
    private lateinit var showCanvasFindBar: (String) -> Unit
    private lateinit var selectionBar: LinearLayout
    private lateinit var hsvSymbolBar: HorizontalScrollView
    private lateinit var llSymbolBar: LinearLayout
    private lateinit var llTabs: LinearLayout
    private lateinit var vSidebarScrim: View
    private lateinit var llSidebar: LinearLayout
    private lateinit var etUniversalSearch: EditText
    private lateinit var hsvBreadcrumbs: HorizontalScrollView
    private lateinit var llBreadcrumbs: LinearLayout
    private lateinit var btnToggleHiddenTree: TextView
    private lateinit var btnPasteFileTree: TextView
    private lateinit var lvProjectTree: ListView
    private lateinit var wvSplitPreview: WebView
    private lateinit var btnModeToggle: TextView
    private lateinit var tvWrapLabel: TextView
    private lateinit var ivLockIcon: ImageView
    private lateinit var tvLockLabel: TextView
    private lateinit var tvTitle: TextView
    private lateinit var tvStatus: TextView
    private var zenExitPill: TextView? = null
    private var welcomeView: View? = null
    private var splitResizeBar: TextView? = null

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val saveExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentFilePath: String? = null
    private var lastKnownDiskModMs: Long = 0L
    private var currentTreeDir: File = Environment.getExternalStorageDirectory()
    private val folderBackStack = ArrayDeque<File>()
    private val clipHistory = ArrayDeque<String>()
    private var lastSearchLine: Long = 0L
    private var isDirty: Boolean = false
    private var autoSaveEnabled: Boolean = true
    private var isReadOnlyLocked: Boolean = false
    private var lastClipWasCpp: Boolean = false
    private var isZenMode: Boolean = false

    private var isCanvasMode: Boolean = false
    private var isSplitPreview: Boolean = false
    private var cachedBookmarksSet: Set<Long> = emptySet()
    private var cachedEolLabel: String = "LF"
    private var cachedTotalLines: Long = 1L

    private val autoSaveRunnable = Runnable {
        if (autoSaveEnabled && isDirty && currentFilePath != null) saveCurrentFile(silent = true)
    }

    private val statusDebounceRunnable = Runnable {
        val path = currentFilePath ?: return@Runnable
        if (!isCanvasMode) return@Runnable
        val ln = canvasView.cursorLine + 1L
        val col = canvasView.cursorCol + 1
        tvStatus.text = "Ln $ln/$cachedTotalLines, Col $col | $cachedEolLabel • ${File(path).name}"
    }

    private val splitPreviewRunnable = Runnable { if (isSplitPreview) updateSplitPreview() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        NativeEngine.init(this)
        db = EditorDatabase(this)
        ThemeEngine.loadSaved(this, db)
        ProjectTreeHelper.loadState(db)
        requestAllFilesPermissionIfNeeded()

        bindViews()
        setupEditors()
        setupSymbolBar()
        setupClickListeners()
        setupSmartBackNavigation()
        applyThemeToUI()

        val savedDir = db.getPref("last_tree_dir", "")
        val rootSd = Environment.getExternalStorageDirectory().absolutePath.trimEnd('/')
        if (savedDir.isNotEmpty() && File(savedDir).exists() && savedDir.trimEnd('/').startsWith(rootSd)) {
            currentTreeDir = File(savedDir)
        }
        updateHiddenToggleLabel()
        refreshProjectTree(currentTreeDir)
        refreshTabsUI()
        restoreLastTabOrHandleIntent(intent)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun bindViews() {
        tvTitle = findViewById(R.id.tvTitle)
        tvStatus = findViewById(R.id.tvStatus)
        recyclerView = findViewById(R.id.rvEditor)
        svCodeEditor = findViewById(R.id.svCodeEditor)
        hsvCodeHoriz = findViewById(R.id.hsvCodeHoriz)
        tvCodeGutter = findViewById(R.id.tvCodeGutter)
        llSymbolBar = findViewById(R.id.llSymbolBar)
        hsvSymbolBar = findViewById(R.id.hsvSymbolBar)
        llTabs = findViewById(R.id.llTabs)
        vSidebarScrim = findViewById(R.id.vSidebarScrim)
        llSidebar = findViewById(R.id.llSidebar)
        etUniversalSearch = findViewById(R.id.etUniversalSearch)
        hsvBreadcrumbs = findViewById(R.id.hsvBreadcrumbs)
        llBreadcrumbs = findViewById(R.id.llBreadcrumbs)
        btnToggleHiddenTree = findViewById(R.id.btnToggleHiddenTree)
        btnPasteFileTree = findViewById(R.id.btnPasteFileTree)
        lvProjectTree = findViewById(R.id.lvProjectTree)
        wvSplitPreview = findViewById(R.id.wvSplitPreview)
        btnModeToggle = findViewById(R.id.btnModeToggle)
        tvWrapLabel = findViewById(R.id.tvWrapLabel)
        ivLockIcon = findViewById(R.id.ivLockIcon)
        tvLockLabel = findViewById(R.id.tvLockLabel)

        codeOverlay = FastScrollerOverlay.wrapWithOverlay(svCodeEditor)
        listOverlay = FastScrollerOverlay.wrapWithOverlay(recyclerView)
        svCodeEditor.visibility = View.GONE
        codeOverlay.thumbView.visibility = View.GONE

        canvasView = ZihadCodeCanvasView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        codeOverlay.container.addView(canvasView, 0)

        val findPair = ZihadCanvasTools.buildCanvasFindBar(
            this, canvasView,
            onFindNextInFile = { q -> searchNextInCpp(q) },
            onReplaceAllInFile = { q, rep -> replaceAllInCpp(q, rep) }
        )
        canvasFindBar = findPair.first
        showCanvasFindBar = findPair.second
        codeOverlay.container.addView(canvasFindBar)

        selectionBar = ZihadCanvasTools.buildCanvasSelectionBar(
            this, canvasView,
            onAfterCopyOrCut = { preview -> pushClipHistory(preview); lastClipWasCpp = true },
            onPaste = { pasteQuickNanosecond() },
            onFindSelected = { sel -> showCanvasFindBar(sel) }
        )
        codeOverlay.container.addView(selectionBar)

        FastScrollerOverlay.bindToRecyclerView(listOverlay, recyclerView)

        wvSplitPreview.settings.javaScriptEnabled = true
        wvSplitPreview.settings.domStorageEnabled = true
        wvSplitPreview.settings.allowFileAccess = true
        wvSplitPreview.webViewClient = WebViewClient()

        // Resizable Split Handle right above wvSplitPreview
        val wvParent = wvSplitPreview.parent as? ViewGroup
        if (wvParent != null) {
            val idx = wvParent.indexOfChild(wvSplitPreview)
            val d = resources.displayMetrics.density
            val handle = TextView(this).apply {
                text = "═══  Drag to Resize Split Preview  ═══"; textSize = 10f; gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#8B949E")); setBackgroundColor(Color.parseColor("#161B22"))
                setPadding(0, (4 * d).toInt(), 0, (4 * d).toInt()); visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            var startY = 0f; var startH = 0
            handle.setOnTouchListener { _, ev ->
                when (ev.action) {
                    android.view.MotionEvent.ACTION_DOWN -> { startY = ev.rawY; startH = wvSplitPreview.height; true }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val dy = (startY - ev.rawY).toInt()
                        val minH = (120 * d).toInt(); val maxH = (resources.displayMetrics.heightPixels * 0.70f).toInt()
                        wvSplitPreview.layoutParams = wvSplitPreview.layoutParams.apply { height = (startH + dy).coerceIn(minH, maxH) }
                        wvSplitPreview.requestLayout(); true
                    }
                    else -> false
                }
            }
            wvParent.addView(handle, idx)
            splitResizeBar = handle
        }

        ZihadCanvasTools.attachCanvasAutoComplete(this, canvasView) { currentFilePath?.let { File(it).name } ?: "file.txt" }

        welcomeView = ZihadCanvasTools.buildWelcomeDashboard(
            this, db.getRecentFiles(6),
            onOpenStorage = { showOpenOptions() },
            onNewTemplate = { fname, content ->
                val f = File(currentTreeDir, fname)
                if (!f.exists()) f.writeText(content)
                openCodeFileInCpp(f.absolutePath, 0L)
            },
            onOpenRecent = { rf -> routeFileByExtension(File(rf.path), rf.cursorLine) }
        )
        codeOverlay.container.addView(welcomeView)

        tvStatus.setOnClickListener { showQuickStatusMenu() }
    }

    private fun setupEditors() {
        adapter = VirtualEditorAdapter { lineIndex, currentText ->
            if (isReadOnlyLocked) AlertDialog.Builder(this).setTitle("Line ${lineIndex + 1} (Locked)").setMessage(currentText).setPositiveButton("OK", null).show()
            else showEditLineDialog(lineIndex, currentText)
        }
        val savedSize = db.getPref("font_size", "13.5").toFloatOrNull() ?: 13.5f
        adapter.fontSizeSp = savedSize
        adapter.wordWrap = db.getPref("word_wrap", "0") == "1"
        autoSaveEnabled = db.getPref("auto_save", "1") == "1"

        canvasView.updateFontSize(savedSize)
        canvasView.setWordWrapEnabled(adapter.wordWrap)
        tvWrapLabel.text = if (adapter.wordWrap) "Wrap✓" else "Wrap"

        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = adapter

        canvasView.onModified = {
            cachedTotalLines = NativeEngine.nativeGetLineCount()
            markDirty()
            if (isSplitPreview) { mainHandler.removeCallbacks(splitPreviewRunnable); mainHandler.postDelayed(splitPreviewRunnable, 600L) }
        }
        canvasView.onCursorMoved = { _, _, _ ->
            mainHandler.removeCallbacks(statusDebounceRunnable)
            mainHandler.postDelayed(statusDebounceRunnable, 120L)
        }
        canvasView.onSelectionChanged = { hasSel ->
            selectionBar.visibility = if (hasSel && isCanvasMode) View.VISIBLE else View.GONE
        }
        canvasView.onGutterTapped = { oneBasedLn ->
            val p = currentFilePath
            if (p != null) {
                val added = db.toggleBookmark(p, oneBasedLn, NativeEngine.getLineText(oneBasedLn - 1L).take(40))
                cachedBookmarksSet = db.getBookmarks(p).map { it.lineNumber }.toSet()
                canvasView.setBookmarksAndErrors(cachedBookmarksSet, emptySet())
                Toast.makeText(this, if (added) "★ Bookmarked Line $oneBasedLn" else "Removed Bookmark $oneBasedLn", Toast.LENGTH_SHORT).show()
            }
        }
        canvasView.onHexColorTapped = { _, ln, sCol, eCol ->
            if (!isReadOnlyLocked) {
                ColorPickerDialog.show(this) { newHex ->
                    NativeEngine.nativeDeleteRange(ln, sCol.toLong(), ln, eCol.toLong())
                    NativeEngine.insertAt(ln, sCol.toLong(), newHex)
                    canvasView.refreshFromEngine(true)
                    markDirty()
                }
            }
        }
        canvasView.onFontSizeChanged = { sp ->
            adapter.fontSizeSp = sp
            db.setPref("font_size", sp.toString())
        }
        canvasView.onViewportChanged = { _, scope ->
            if (scope.isNotEmpty()) {
                codeOverlay.stickyScopeTv.text = scope
                codeOverlay.stickyScopeTv.visibility = View.VISIBLE
            } else codeOverlay.stickyScopeTv.visibility = View.GONE
        }
    }

    private fun applyThemeToUI() {
        val th = ThemeEngine.current
        val isLight = th.id == "light"
        window.statusBarColor = th.surface
        window.navigationBarColor = th.surface
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = isLight
            isAppearanceLightNavigationBars = isLight
        }
        canvasView.updateTheme()
        recyclerView.setBackgroundColor(th.bg)
        llSidebar.setBackgroundColor(th.surface)
        tvTitle.setTextColor(th.text)
        tvStatus.setTextColor(th.accent)
        codeOverlay.stickyScopeTv.setBackgroundColor(Color.argb(228, Color.red(th.surface), Color.green(th.surface), Color.blue(th.surface)))
        codeOverlay.stickyScopeTv.elevation = 6f * resources.displayMetrics.density
        codeOverlay.stickyScopeTv.setTextColor(th.accent)
        adapter.notifyDataSetChanged()
        refreshTabsUI()
    }

    private fun toggleZenMode() {
        isZenMode = !isZenMode
        val vis = if (isZenMode) View.GONE else View.VISIBLE
        (tvTitle.parent as? View)?.visibility = vis
        (llTabs.parent as? View)?.visibility = vis
        tvStatus.visibility = vis
        (findViewById<View>(R.id.btnCopyAll).parent as? View)?.visibility = vis
        (findViewById<View>(R.id.btnOpen).parent as? View)?.visibility = vis

        if (isZenMode) {
            if (zenExitPill == null) {
                val d = resources.displayMetrics.density
                zenExitPill = TextView(this).apply {
                    text = "Exit Zen"; textSize = 11f; setTextColor(Color.WHITE)
                    background = GradientDrawable().apply { setColor(Color.parseColor("#CC1F6FEB")); cornerRadius = 14f * d }
                    setPadding((12 * d).toInt(), (6 * d).toInt(), (12 * d).toInt(), (6 * d).toInt())
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                        setMargins(0, (12 * d).toInt(), (16 * d).toInt(), 0)
                    }
                    setOnClickListener { toggleZenMode() }
                }
                codeOverlay.container.addView(zenExitPill)
            }
            zenExitPill?.visibility = View.VISIBLE
        } else {
            zenExitPill?.visibility = View.GONE
        }
    }

    private fun pushClipHistory(txt: String) {
        if (txt.isEmpty()) return
        val capped = txt.take(65536)
        clipHistory.remove(capped)
        clipHistory.addFirst(capped)
        while (clipHistory.size > 20) clipHistory.removeLast()
    }

    private fun setupSmartBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isZenMode) { toggleZenMode(); return }
                if (canvasFindBar.visibility == View.VISIBLE) { canvasView.setFindState("", false, false); canvasFindBar.visibility = View.GONE; return }
                if (llSidebar.visibility == View.VISIBLE) {
                    if (etUniversalSearch.text.isNotEmpty()) { etUniversalSearch.setText(""); refreshProjectTree(currentTreeDir); return }
                    if (folderBackStack.isNotEmpty()) { val prev = folderBackStack.removeLast(); if (prev.exists()) { refreshProjectTree(prev); return } }
                    hideSidebar(); return
                }
                if (isSplitPreview) { isSplitPreview = false; wvSplitPreview.visibility = View.GONE; splitResizeBar?.visibility = View.GONE; return }
                showAnimatedExitDialog()
            }
        })
    }

    private fun showAnimatedExitDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setBackgroundColor(Color.parseColor("#161B22")); setPadding(44, 36, 44, 24) }
        box.addView(ImageView(this).apply { setImageResource(R.drawable.ic_launcher_fg); layoutParams = LinearLayout.LayoutParams(120, 120) })
        box.addView(TextView(this).apply { text = "Exit Zihad File Editor?"; textSize = 18f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#E6EDF3")); gravity = Gravity.CENTER; setPadding(0, 14, 0, 8) })
        box.addView(TextView(this).apply { text = if (isDirty) "Unsaved changes will be auto-saved safely" else "All changes saved ✓"; textSize = 13f; setTextColor(Color.parseColor(if (isDirty) "#FFA657" else "#3FB950")); gravity = Gravity.CENTER })
        val dlg = AlertDialog.Builder(this).setView(box)
            .setPositiveButton("Yes, Exit") { _, _ ->
                currentFilePath?.let { db.updateCursorLine(it, if (isCanvasMode) canvasView.cursorLine else 0L) }
                if (isDirty && currentFilePath != null) {
                    val p = currentFilePath!!
                    saveExecutor.execute { NativeEngine.nativeSaveFile(p); mainHandler.post { finish() } }
                } else finish()
            }.setNegativeButton("Stay", null).create()
        dlg.setOnShowListener { dlg.window?.decorView?.let { d -> d.scaleX = 0.85f; d.scaleY = 0.85f; d.alpha = 0f; d.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220L).setInterpolator(OvershootInterpolator(1.2f)).start() } }
        dlg.show()
    }

    private fun navigateToFolder(targetDir: File, recordHistory: Boolean = true) {
        val rootPath = Environment.getExternalStorageDirectory().absolutePath.trimEnd('/')
        if (targetDir.absolutePath.trimEnd('/').length < rootPath.length && targetDir.absolutePath.startsWith("/storage")) return
        if (recordHistory && targetDir.absolutePath != currentTreeDir.absolutePath) {
            if (folderBackStack.size >= 50) folderBackStack.removeFirst()
            folderBackStack.addLast(currentTreeDir)
        }
        refreshProjectTree(targetDir)
    }

    private fun setupSymbolBar() {
        val symbols = listOf(
            "⬌" to "__GLIDE__", "All" to "__SELECT_ALL__", "Clip" to "__CLIP_HIST__", "@Out" to "__OUTLINE__", "Zen" to "__ZEN__",
            "◀" to "__LEFT__", "▶" to "__RIGHT__", "▲" to "__UP__", "▼" to "__DOWN__",
            "Home" to "__HOME__", "End" to "__END__", "Tab" to "  ", "Dup" to "__DUP__", "//" to "__COMMENT__",
            "Emmet" to "__EMMET__", "Color" to "__COLOR__", "<" to "<", ">" to ">", "/" to "/", "=" to "=", "\"" to "\"",
            "{" to "{", "}" to "}", "(" to "(", ")" to ")", ";" to ";", ":" to ":", "$" to "$",
            "<div>" to "<div></div>", "<p>" to "<p></p>", "<a>" to "<a href=\"\"></a>", "<style>" to "<style>\n\n</style>", "<script>" to "<script>\n\n</script>", "<?php" to "<?php\n\n?>"
        )
        for ((label, payload) in symbols) {
            val btn = TextView(this).apply {
                text = label; textSize = 12f; typeface = Typeface.MONOSPACE
                setTextColor(when (label) {
                    "⬌", "@Out", "Zen" -> Color.parseColor("#D2A8FF")
                    "Emmet", "All" -> Color.parseColor("#3FB950")
                    "Color", "Clip" -> Color.parseColor("#F0883E")
                    "Dup", "//" -> Color.parseColor("#79C0FF")
                    else -> Color.parseColor("#E6EDF3")
                })
                setBackgroundResource(R.drawable.bg_pill_btn); setPadding(18, 10, 18, 10)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = 8 }
                if (payload == "__GLIDE__") {
                    ZihadCanvasTools.setupTrackpadGlide(this) { steps -> if (isCanvasMode) canvasView.trackpadSwipeCols(steps) }
                } else {
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        when (payload) {
                            "__SELECT_ALL__" -> if (isCanvasMode) canvasView.selectAll()
                            "__CLIP_HIST__" -> ZihadCanvasTools.showClipboardHistoryDialog(this@MainActivity, clipHistory.toList()) { txt ->
                                if (isCanvasMode && !isReadOnlyLocked) canvasView.insertTextAtCursor(txt)
                            }
                            "__OUTLINE__" -> currentFilePath?.let { p ->
                                ZihadCanvasTools.showSymbolOutlineDialog(this@MainActivity, File(p).name) { ln ->
                                    if (isCanvasMode) canvasView.scrollToLine(ln) else enterVirtualMode(ln)
                                }
                            }
                            "__ZEN__" -> toggleZenMode()
                            "__LEFT__" -> if (isCanvasMode) canvasView.trackpadSwipeCols(-1)
                            "__RIGHT__" -> if (isCanvasMode) canvasView.trackpadSwipeCols(1)
                            "__UP__" -> if (isCanvasMode) canvasView.moveCursorLine(-1)
                            "__DOWN__" -> if (isCanvasMode) canvasView.moveCursorLine(1)
                            "__HOME__" -> if (isCanvasMode) canvasView.moveCursorEdge(false)
                            "__END__" -> if (isCanvasMode) canvasView.moveCursorEdge(true)
                            else -> {
                                if (isReadOnlyLocked) { Toast.makeText(this@MainActivity, "Locked!", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                                when (payload) {
                                    "__DUP__" -> if (isCanvasMode) canvasView.duplicateCurrentLine()
                                    "__COMMENT__" -> if (isCanvasMode) canvasView.toggleCommentCurrent()
                                    "__EMMET__" -> triggerEmmetExpand()
                                    "__COLOR__" -> ColorPickerDialog.show(this@MainActivity) { hex -> if (isCanvasMode) canvasView.insertTextAtCursor(hex) }
                                    else -> if (isCanvasMode) canvasView.insertTextAtCursor(payload)
                                }
                            }
                        }
                    }
                }
            }
            llSymbolBar.addView(btn)
        }
    }

    private fun showSidebar() {
        updatePasteFileBtn()
        vSidebarScrim.animate().cancel(); llSidebar.animate().cancel()
        vSidebarScrim.alpha = 0f; vSidebarScrim.visibility = View.VISIBLE; vSidebarScrim.animate().alpha(1f).setDuration(200L).start()
        llSidebar.visibility = View.VISIBLE
        llSidebar.post { llSidebar.translationX = -llSidebar.width.toFloat().coerceAtLeast(800f); llSidebar.animate().translationX(0f).setDuration(220L).start() }
    }

    private fun hideSidebar() {
        vSidebarScrim.animate().cancel(); llSidebar.animate().cancel()
        vSidebarScrim.animate().alpha(0f).setDuration(180L).withEndAction { vSidebarScrim.visibility = View.GONE }.start()
        llSidebar.animate().translationX(-llSidebar.width.toFloat().coerceAtLeast(800f)).setDuration(200L).withEndAction { llSidebar.visibility = View.GONE; llSidebar.translationX = 0f }.start()
    }

    private fun updatePasteFileBtn() { btnPasteFileTree.visibility = if (ProjectTreeHelper.fileClipPath != null) View.VISIBLE else View.GONE }

    private fun setupClickListeners() {
        findViewById<View>(R.id.btnSidebar).setOnClickListener { if (llSidebar.visibility == View.VISIBLE) hideSidebar() else showSidebar() }
        vSidebarScrim.setOnClickListener { hideSidebar() }
        findViewById<View>(R.id.btnCloseSidebar).setOnClickListener { hideSidebar() }
        findViewById<View>(R.id.btnNewFileTree).setOnClickListener { showCreateInTreeDialog(false) }
        findViewById<View>(R.id.btnNewDirTree).setOnClickListener { showCreateInTreeDialog(true) }
        findViewById<View>(R.id.btnSortTree).setOnClickListener { ProjectTreeHelper.showSortDialog(this, db) { refreshProjectTree(currentTreeDir) } }
        btnToggleHiddenTree.setOnClickListener { ProjectTreeHelper.showHiddenFiles = !ProjectTreeHelper.showHiddenFiles; ProjectTreeHelper.saveState(db); updateHiddenToggleLabel(); refreshProjectTree(currentTreeDir) }
        btnPasteFileTree.setOnClickListener { ProjectTreeHelper.pasteClipIntoDir(this, currentTreeDir) { updatePasteFileBtn(); refreshProjectTree(currentTreeDir) } }
        findViewById<View>(R.id.btnZipTree).setOnClickListener { exportProjectZip() }

        val liveSearchRun = Runnable { triggerUniversalSearch() }
        etUniversalSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: Editable?) { mainHandler.removeCallbacks(liveSearchRun); mainHandler.postDelayed(liveSearchRun, 140L) }
        })
        findViewById<View>(R.id.btnUniversalSearchGo).setOnClickListener { mainHandler.removeCallbacks(liveSearchRun); triggerUniversalSearch() }
        etUniversalSearch.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEARCH) { mainHandler.removeCallbacks(liveSearchRun); triggerUniversalSearch(); true } else false }

        findViewById<View>(R.id.btnUndo).setOnClickListener { performUndo() }
        findViewById<View>(R.id.btnRedo).setOnClickListener { performRedo() }
        findViewById<View>(R.id.btnPreview).setOnClickListener { openLivePreview() }
        btnModeToggle.setOnClickListener { toggleEditorMode() }
        findViewById<View>(R.id.btnFind).setOnClickListener {
            if (isCanvasMode) {
                if (canvasFindBar.visibility == View.VISIBLE) { canvasView.setFindState("", false, false); canvasFindBar.visibility = View.GONE }
                else showCanvasFindBar("")
            } else showFindAndReplaceDialog()
        }
        findViewById<View>(R.id.btnSave).setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); saveCurrentFile(false) }

        findViewById<View>(R.id.btnCopyAll).setOnClickListener { copyFullFileNanosecond() }
        findViewById<View>(R.id.btnCutAll).setOnClickListener { cutFullFileNanosecond() }
        findViewById<View>(R.id.btnPasteQuick).setOnClickListener { pasteQuickNanosecond() }
        findViewById<View>(R.id.btnWrapToggle).setOnClickListener { toggleWordWrap() }
        findViewById<View>(R.id.btnLockToggle).setOnClickListener { toggleLockMode() }
        findViewById<View>(R.id.btnOpen).setOnClickListener { showOpenOptions() }
        findViewById<View>(R.id.btnRecents).setOnClickListener { showRecentFilesDialog() }
        findViewById<View>(R.id.btnBookmarks).setOnClickListener { showBookmarksDialog() }
        findViewById<View>(R.id.btnGoLine).setOnClickListener { showJumpToLineDialog() }
        findViewById<View>(R.id.btnProTools).setOnClickListener { showProToolsMenu() }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.isCtrlPressed) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_A -> if (isCanvasMode) { canvasView.selectAll(); return true }
                KeyEvent.KEYCODE_C -> if (isCanvasMode && canvasView.hasSelection()) { canvasView.copySelection(); return true }
                KeyEvent.KEYCODE_X -> if (isCanvasMode && canvasView.hasSelection()) { canvasView.cutSelection(); return true }
                KeyEvent.KEYCODE_V -> if (isCanvasMode) { pasteQuickNanosecond(); return true }
                KeyEvent.KEYCODE_S -> { saveCurrentFile(false); return true }
                KeyEvent.KEYCODE_F -> { if (isCanvasMode) showCanvasFindBar("") else showFindAndReplaceDialog(); return true }
                KeyEvent.KEYCODE_Z -> { performUndo(); return true }
                KeyEvent.KEYCODE_Y -> { performRedo(); return true }
                KeyEvent.KEYCODE_D -> { if (isCanvasMode && !isReadOnlyLocked) canvasView.duplicateCurrentLine(); return true }
                KeyEvent.KEYCODE_SLASH -> { if (isCanvasMode && !isReadOnlyLocked) canvasView.toggleCommentCurrent(); return true }
                KeyEvent.KEYCODE_G -> { showJumpToLineDialog(); return true }
                KeyEvent.KEYCODE_W -> { currentFilePath?.let { db.removeOpenTab(it); refreshTabsUI() }; return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun triggerUniversalSearch() {
        val q = etUniversalSearch.text.toString().trim()
        if (q.isEmpty()) { refreshProjectTree(currentTreeDir); return }
        ProjectTreeHelper.runUniversalSearch(
            lvProjectTree, Environment.getExternalStorageDirectory(), q, currentFilePath,
            onFolderJump = { folder -> etUniversalSearch.setText(""); navigateToFolder(folder, true) },
            onFileOpen = { file -> hideSidebar(); routeFileByExtension(file) },
            onStatusUpdate = { msg -> tvStatus.text = msg },
            priorityDir = currentTreeDir
        )
    }

    private fun routeFileByExtension(file: File, scrollToLine: Long = 0L) {
        if (!file.exists()) { Toast.makeText(this, "File not found!", Toast.LENGTH_SHORT).show(); return }
        if (file.extension.lowercase() in setOf("apk", "zip", "jar", "aab")) {
            AlertDialog.Builder(this).setTitle(file.name)
                .setItems(arrayOf("Explore Archive (APK/ZIP)", "Hex Viewer (C++)", "Open in Other App")) { _, w ->
                    when (w) {
                        0 -> ArchiveAndDiffHelper.showArchiveExplorer(this, file) { ex -> routeFileByExtension(ex) }
                        1 -> ProToolsDialogs.showHexViewer(this, file.absolutePath)
                        2 -> ExtensionManager.openInExternalApp(this, file)
                    }
                }.show(); return
        }
        when (ExtensionManager.resolveAction(file, db)) {
            ExtAction.CODE -> openCodeFileInCpp(file.absolutePath, scrollToLine)
            ExtAction.IMAGE -> BuiltInViewers.showImageViewer(this, file)
            ExtAction.VIDEO -> BuiltInViewers.showVideoPlayer(this, file)
            ExtAction.PDF -> BuiltInViewers.showPdfViewer(this, file)
            ExtAction.OFFICE -> BuiltInViewers.showOfficeViewer(this, file) { openCodeFileInCpp(file.absolutePath, 0L) }
            ExtAction.HEX -> AlertDialog.Builder(this).setTitle(file.name).setItems(arrayOf("Hex Viewer (C++)", "Open in Other App", "Open as Text (C++)")) { _, w ->
                when (w) { 0 -> ProToolsDialogs.showHexViewer(this, file.absolutePath); 1 -> ExtensionManager.openInExternalApp(this, file); 2 -> openCodeFileInCpp(file.absolutePath, 0L, true) }
            }.show()
            ExtAction.EXTERNAL -> AlertDialog.Builder(this).setTitle("Open ${file.name}").setItems(arrayOf("Open in Other App", "Open in C++ Editor", "Hex Viewer (C++)")) { _, w ->
                when (w) { 0 -> ExtensionManager.openInExternalApp(this, file); 1 -> openCodeFileInCpp(file.absolutePath, 0L, true); 2 -> ProToolsDialogs.showHexViewer(this, file.absolutePath) }
            }.show()
        }
    }

    private fun resolveIntentFile(uri: Uri?): File? {
        if (uri == null) return null
        if (uri.scheme == "file" || uri.scheme == null) { val p = uri.path; if (p != null && File(p).exists()) return File(p) }
        return try {
            val name = uri.lastPathSegment?.substringAfterLast('/')?.replace(Regex("[^a-zA-Z0-9._-]"), "_") ?: "opened.txt"
            val out = File(cacheDir, name)
            contentResolver.openInputStream(uri)?.use { i -> out.outputStream().use { o -> i.copyTo(o, 16384) } }
            if (out.exists()) out else null
        } catch (_: Exception) { null }
    }

    private fun restoreLastTabOrHandleIntent(intent: Intent?) {
        val gp = getSharedPreferences("zihad_crash_guard", Context.MODE_PRIVATE)
        val crashed = gp.getString("opening_path", null)
        if (crashed != null) {
            gp.edit().remove("opening_path").commit()
            if (db.getPref("last_open_file", "") == crashed) db.setPref("last_open_file", "")
            db.removeOpenTab(crashed); refreshTabsUI()
            tvStatus.text = "Recovered safely! Skipped: ${File(crashed).name}"; return
        }
        resolveIntentFile(intent?.data)?.let { routeFileByExtension(it); return }
        val lastPath = db.getPref("last_open_file", "")
        if (lastPath.isNotEmpty() && File(lastPath).exists()) {
            val tab = db.getOpenTabs().firstOrNull { it.path == lastPath }
            openCodeFileInCpp(lastPath, tab?.scrollLine ?: 0L)
        }
    }

    private fun openCodeFileInCpp(path: String, scrollToLine: Long = 0L, forceText: Boolean = false, forceEncoding: Int = -1) {
        if (!NativeEngine.isLoaded()) { tvStatus.text = "Native .so not loaded!"; return }
        val gp = getSharedPreferences("zihad_crash_guard", Context.MODE_PRIVATE)
        gp.edit().putString("opening_path", path).commit()
        tvStatus.text = "Opening in C++ 120FPS Engine..."

        ioExecutor.execute {
            val encType = NativeEngine.nativeInspectFileType(path)
            if (!forceText && forceEncoding < 0 && encType == 3) {
                mainHandler.post {
                    gp.edit().remove("opening_path").apply()
                    AlertDialog.Builder(this).setTitle("Binary File: ${File(path).name}")
                        .setMessage("Raw binary bytes detected. Open in Hex Viewer or Force Text?")
                        .setPositiveButton("Hex Viewer") { _, _ -> ProToolsDialogs.showHexViewer(this, path) }
                        .setNeutralButton("Force Text") { _, _ -> openCodeFileInCpp(path, scrollToLine, true) }
                        .setNegativeButton("Cancel", null).show()
                }
                return@execute
            }
            val start = System.currentTimeMillis()
            val ok = if (forceEncoding >= 0) NativeEngine.nativeOpenFileWithEncoding(path, forceEncoding) else NativeEngine.nativeOpenFile(path)
            val elapsed = System.currentTimeMillis() - start
            val lines = if (ok) NativeEngine.nativeGetLineCount() else 0L
            val sizeBytes = if (ok) NativeEngine.nativeGetFileSize() else 0L
            val isCr = if (ok) NativeEngine.nativeIsCrlf() else false
            val firstLineLen = if (ok) NativeEngine.nativeGetLineLength(0L) else 0L

            mainHandler.post {
                if (ok) {
                    currentFilePath = path; isDirty = false; lastSearchLine = 0L
                    val f = File(path); lastKnownDiskModMs = f.lastModified()
                    cachedTotalLines = lines; cachedEolLabel = if (isCr) "CRLF" else "LF"
                    cachedBookmarksSet = db.getBookmarks(path).map { it.lineNumber }.toSet()
                    f.parentFile?.let { if (it.exists()) refreshProjectTree(it) }

                    tvTitle.text = f.name; adapter.currentFileName = f.name
                    val sizeMb = sizeBytes / (1024.0 * 1024.0)
                    val encTag = when (encType) { 1 -> "AXML ✓ • "; 2 -> "UTF-16 ✓ • "; else -> "" }

                    if (firstLineLen > 8192L || (lines <= 3L && sizeBytes > 40000L)) {
                        enterVirtualMode(scrollToLine)
                        tvStatus.text = String.format("%s%.2f MB • %d lines • Virtual Safe Mode (%d ms)", encTag, sizeMb, lines, elapsed)
                    } else {
                        enterCanvasMode(f.name, scrollToLine)
                        tvStatus.text = String.format("%s%.2f MB • %d lines • %s (%d ms)", encTag, sizeMb, lines, cachedEolLabel, elapsed)
                    }
                    db.setPref("last_open_file", path); db.upsertRecentFile(path, f.name, sizeBytes, scrollToLine)
                    db.upsertOpenTab(path, scrollToLine, true); refreshTabsUI()
                    mainHandler.postDelayed({ gp.edit().remove("opening_path").apply() }, 600L)
                } else {
                    gp.edit().remove("opening_path").apply()
                    tvStatus.text = "Failed to open: $path"
                }
            }
        }
    }

    private fun enterCanvasMode(fileName: String, scrollLine: Long) {
        welcomeView?.visibility = View.GONE
        isCanvasMode = true; btnModeToggle.text = "LIST"
        listOverlay.container.visibility = View.GONE; recyclerView.visibility = View.GONE
        codeOverlay.container.visibility = View.VISIBLE; hsvSymbolBar.visibility = View.VISIBLE
        canvasView.setBookmarksAndErrors(cachedBookmarksSet, emptySet())
        canvasView.openDocument(fileName, scrollLine)
        if (isSplitPreview) updateSplitPreview()
    }

    private fun enterVirtualMode(scrollLine: Long) {
        welcomeView?.visibility = View.GONE
        isCanvasMode = false; btnModeToggle.text = "CODE"
        codeOverlay.container.visibility = View.GONE; hsvSymbolBar.visibility = View.GONE
        listOverlay.container.visibility = View.VISIBLE; recyclerView.visibility = View.VISIBLE
        adapter.refreshLineCount()
        if (scrollLine > 0 && scrollLine < adapter.itemCount) recyclerView.scrollToPosition(scrollLine.toInt())
    }

    private fun copyFullFileNanosecond() {
        val path = currentFilePath ?: run { needFileToast(); return }
        if (isCanvasMode && canvasView.hasSelection()) {
            pushClipHistory(canvasView.getSelectedTextPreview())
            canvasView.copySelection(); lastClipWasCpp = true
            Toast.makeText(this, "Copied selection ✓", Toast.LENGTH_SHORT).show()
            return
        }
        val sysText = NativeEngine.copyAllText(); lastClipWasCpp = true
        if (sysText.isNotEmpty()) {
            pushClipHistory(sysText)
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(File(path).name, sysText))
        }
        Toast.makeText(this, "Copied FULL file (${NativeEngine.nativeGetLineCount()} lines)!", Toast.LENGTH_SHORT).show()
    }

    private fun cutFullFileNanosecond() {
        val path = currentFilePath ?: run { needFileToast(); return }
        if (isReadOnlyLocked) { Toast.makeText(this, "Locked!", Toast.LENGTH_SHORT).show(); return }
        if (isCanvasMode && canvasView.hasSelection()) {
            pushClipHistory(canvasView.getSelectedTextPreview())
            canvasView.cutSelection(); lastClipWasCpp = true; return
        }
        val sysText = NativeEngine.cutAllText(); lastClipWasCpp = true
        if (sysText.isNotEmpty()) {
            pushClipHistory(sysText)
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(File(path).name, sysText))
        }
        if (isCanvasMode) canvasView.refreshFromEngine(false) else adapter.refreshLineCount()
        markDirty()
    }

    private fun pasteQuickNanosecond() {
        if (currentFilePath == null) { needFileToast(); return }
        if (isReadOnlyLocked) { Toast.makeText(this, "Locked!", Toast.LENGTH_SHORT).show(); return }
        if (isCanvasMode) {
            canvasView.pasteAtCursor(preferCppClip = lastClipWasCpp)
            lastClipWasCpp = false
            return
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        val sysClip = if (clip != null && clip.itemCount > 0) clip.getItemAt(0)?.text?.toString() else null
        if (NativeEngine.nativeHasCppClip() && (lastClipWasCpp || sysClip.isNullOrEmpty())) {
            if (NativeEngine.nativePasteCppClip()) { markDirty(); adapter.refreshLineCount(); return }
        }
        if (!sysClip.isNullOrEmpty() && NativeEngine.insertLineAfterText((NativeEngine.nativeGetLineCount() - 1).coerceAtLeast(0L), sysClip)) {
            markDirty(); adapter.refreshLineCount(); lastClipWasCpp = false
        }
    }

    private fun toggleWordWrap() {
        adapter.wordWrap = !adapter.wordWrap
        db.setPref("word_wrap", if (adapter.wordWrap) "1" else "0")
        tvWrapLabel.text = if (adapter.wordWrap) "Wrap✓" else "Wrap"
        canvasView.setWordWrapEnabled(adapter.wordWrap)
        adapter.notifyDataSetChanged()
    }

    private fun toggleLockMode() {
        isReadOnlyLocked = !isReadOnlyLocked
        canvasView.isReadOnlyLocked = isReadOnlyLocked
        ivLockIcon.setImageResource(if (isReadOnlyLocked) R.drawable.ic_lock else R.drawable.ic_unlock)
        tvLockLabel.text = if (isReadOnlyLocked) "Lock" else "Edit"
        tvLockLabel.setTextColor(Color.parseColor(if (isReadOnlyLocked) "#F85149" else "#E3B341"))
    }

    private fun showQuickStatusMenu() {
        val path = currentFilePath ?: return
        ProjectTreeHelper.showIconActionDialog(this, File(path).name, listOf(
            TreeActionItem(0, "Jump to Line", R.drawable.ic_line),
            TreeActionItem(1, "Encoding & Line Endings (UTF / LF)", R.drawable.ic_tree_config),
            TreeActionItem(2, "File Stats (C++)", R.drawable.ic_history),
            TreeActionItem(3, "Check Brackets {}, [], ()", R.drawable.ic_search),
            TreeActionItem(4, "Local History Snapshots", R.drawable.ic_history)
        )) { id ->
            when (id) {
                0 -> showJumpToLineDialog()
                1 -> showEncodingDialog(path)
                2 -> runAsyncDialog("File Stats") { NativeEngine.nativeGetFileStats(path) }
                3 -> runAsyncDialog("Bracket Checker") { NativeEngine.nativeCheckBrackets(path) }
                4 -> SafetyManager.showLocalHistoryDialog(this, db, path) { txt -> applyFullTextToEngine(txt) }
            }
        }
    }

    private fun showEncodingDialog(path: String) {
        ArchiveAndDiffHelper.showEncodingAndLineEndingDialog(
            this, path,
            onReopenWithEnc = { enc -> openCodeFileInCpp(path, 0L, true, enc) },
            onConvertLineEnding = { toCrlf ->
                if (NativeEngine.nativeConvertLineEndings(toCrlf)) {
                    cachedEolLabel = if (toCrlf) "CRLF" else "LF"
                    markDirty(); if (isCanvasMode) canvasView.refreshFromEngine(true) else adapter.refreshLineCount()
                    Toast.makeText(this, "Converted to $cachedEolLabel ✓", Toast.LENGTH_SHORT).show()
                }
            },
            onSaveWithEnc = { enc ->
                saveExecutor.execute {
                    val ok = NativeEngine.nativeSaveFileWithEncoding(path, enc)
                    mainHandler.post { Toast.makeText(this, if (ok) "Saved with encoding ✓" else "Save failed!", Toast.LENGTH_SHORT).show() }
                }
            }
        )
    }

    private fun applyFullTextToEngine(txt: String) {
        if (isReadOnlyLocked) { Toast.makeText(this, "Unlock first!", Toast.LENGTH_SHORT).show(); return }
        val total = NativeEngine.nativeGetLineCount().coerceAtLeast(1L)
        if (NativeEngine.replaceLinesBlockText(0L, total, txt)) {
            markDirty(); cachedTotalLines = NativeEngine.nativeGetLineCount()
            if (isCanvasMode) canvasView.refreshFromEngine(true) else adapter.refreshLineCount()
        }
    }

    private fun updateHiddenToggleLabel() { btnToggleHiddenTree.text = if (ProjectTreeHelper.showHiddenFiles) ".Show" else ".Hide" }

    private fun refreshProjectTree(dir: File) {
        currentTreeDir = dir; db.setPref("last_tree_dir", dir.absolutePath)
        ProjectTreeHelper.renderBreadcrumbs(hsvBreadcrumbs, llBreadcrumbs, dir, db) { navigateToFolder(it, true) }
        ProjectTreeHelper.bindCurrentFolderOnly(
            lvProjectTree, dir, currentFilePath,
            onFolderOpen = { navigateToFolder(it, true) },
            onFileSelected = { hideSidebar(); routeFileByExtension(it) },
            onLongPressItem = { target ->
                ProjectTreeHelper.showContextMenu(
                    this, target, db,
                    onCopyOrMoveClipChanged = { updatePasteFileBtn() },
                    onRefreshDir = { refreshProjectTree(currentTreeDir) },
                    onFileRenamed = { oldP, newF -> if (currentFilePath == oldP) { currentFilePath = newF.absolutePath; tvTitle.text = newF.name }; db.removeOpenTab(oldP); refreshTabsUI() },
                    onFileDeleted = { delP -> db.removeOpenTab(delP); if (currentFilePath == delP) { currentFilePath = null; tvTitle.text = "Zihad Editor" }; refreshTabsUI() },
                    onOpenArchive = { arc -> hideSidebar(); ArchiveAndDiffHelper.showArchiveExplorer(this, arc) { routeFileByExtension(it) } },
                    onGrepFolder = { folder -> hideSidebar(); GrepSearchDialog.show(this, folder) { f, ln -> openCodeFileInCpp(f.absolutePath, ln) } },
                    onCompareWithCurrent = { other -> val cur = currentFilePath; if (cur != null) { hideSidebar(); ArchiveAndDiffHelper.showVisualDiffDialog(this, cur, other.absolutePath) } },
                    onOpenSplitSecond = { second -> hideSidebar(); DualSplitEditorHelper.showSecondFilePanel(this, currentTreeDir, second) }
                )
            }
        )
    }

    private fun refreshTabsUI() {
        llTabs.removeAllViews()
        val d = resources.displayMetrics.density
        val th = ThemeEngine.current

        // Reopen Closed Tab button ↺
        llTabs.addView(TextView(this).apply {
            text = "↺"; textSize = 14f; setTextColor(Color.parseColor("#8B949E"))
            setPadding((10 * d).toInt(), (5 * d).toInt(), (10 * d).toInt(), (5 * d).toInt())
            background = GradientDrawable().apply { setColor(Color.parseColor("#161B22")); cornerRadius = 8f * d }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = (6 * d).toInt() }
            setOnClickListener {
                val rec = db.popClosedTab()
                if (rec != null && File(rec.path).exists()) openCodeFileInCpp(rec.path, rec.scrollLine)
                else Toast.makeText(this@MainActivity, "No recently closed tab", Toast.LENGTH_SHORT).show()
            }
        })

        val tabs = db.getOpenTabs()
        var activeView: View? = null
        val outVal = android.util.TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, outVal, true)

        for (tab in tabs) {
            val f = File(tab.path)
            val isCur = tab.path == currentFilePath

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = (3 * d).toInt()
                    topMargin = if (isCur) 0 else (3 * d).toInt()
                }
                elevation = if (isCur) 6f * d else 0f
                background = GradientDrawable().apply {
                    setColor(if (isCur) th.bg else th.surface)
                    setStroke((1 * d).toInt(), if (isCur) th.accent else Color.parseColor("#21262D"))
                    val rt = 9f * d; val rb = if (isCur) 0f else 3f * d
                    cornerRadii = floatArrayOf(rt, rt, rt, rt, rb, rb, rb, rb)
                }
            }

            if (isCur) {
                val ind = View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (3f * d).toInt())
                    setBackgroundColor(th.accent)
                    scaleX = 0.25f
                }
                ind.animate().scaleX(1f).setDuration(210L).start()
                card.addView(ind)
                activeView = card
            }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                foreground = androidx.core.content.ContextCompat.getDrawable(this@MainActivity, outVal.resourceId)
                setPadding((11 * d).toInt(), (if (isCur) 7 else 6) * d.toInt(), (7 * d).toInt(), (if (isCur) 8 else 6) * d.toInt())
            }
            row.addView(ImageView(this).apply {
                setImageResource(ProjectTreeHelper.iconForFile(f))
                layoutParams = LinearLayout.LayoutParams((16 * d).toInt(), (16 * d).toInt())
            })
            val dot = if (isCur && isDirty) " ●" else ""
            row.addView(TextView(this).apply {
                text = "${f.name}$dot"
                textSize = 12f
                maxLines = 1
                if (isCur) setTypeface(null, Typeface.BOLD)
                setPadding((7 * d).toInt(), 0, (7 * d).toInt(), 0)
                setTextColor(when {
                    isCur && isDirty -> Color.parseColor("#FFA657")
                    isCur -> th.text
                    !f.exists() -> Color.parseColor("#F85149")
                    else -> Color.parseColor("#8B949E")
                })
            })
            row.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_close)
                layoutParams = LinearLayout.LayoutParams((18 * d).toInt(), (18 * d).toInt())
                setPadding((3 * d).toInt(), (3 * d).toInt(), (3 * d).toInt(), (3 * d).toInt())
                alpha = if (isCur) 0.95f else 0.55f
                setOnClickListener {
                    card.animate().alpha(0f).scaleX(0.75f).scaleY(0.75f).setDuration(140L).withEndAction {
                        db.removeOpenTab(tab.path)
                        refreshTabsUI()
                    }.start()
                }
            })

            row.setOnClickListener {
                if (tab.path != currentFilePath) {
                    currentFilePath?.let { curP ->
                        val curLn = if (isCanvasMode) canvasView.cursorLine else 0L
                        db.upsertOpenTab(curP, curLn, false)
                    }
                    if (f.exists()) openCodeFileInCpp(tab.path, tab.scrollLine)
                    else {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("File Not Found: ${f.name}")
                            .setMessage("Path:\n${tab.path}\n\nFile was moved or deleted externally.")
                            .setPositiveButton("Locate File") { _, _ ->
                                FileBrowserDialog.show(this@MainActivity, currentTreeDir) { nf ->
                                    db.removeOpenTab(tab.path)
                                    routeFileByExtension(nf)
                                }
                            }
                            .setNeutralButton("Remove Tab") { _, _ -> db.removeOpenTab(tab.path); refreshTabsUI() }
                            .setNegativeButton("Cancel", null).show()
                    }
                }
            }
            row.setOnLongClickListener {
                ProjectTreeHelper.showIconActionDialog(this, f.name, listOf(
                    TreeActionItem(0, "Close This Tab", R.drawable.ic_close),
                    TreeActionItem(1, "Close Other Tabs", R.drawable.ic_delete),
                    TreeActionItem(2, "Close All Tabs", R.drawable.ic_delete)
                )) { w ->
                    when (w) {
                        0 -> db.removeOpenTab(tab.path)
                        1 -> tabs.filter { it.path != tab.path }.forEach { db.removeOpenTab(it.path) }
                        2 -> tabs.forEach { db.removeOpenTab(it.path) }
                    }
                    refreshTabsUI()
                }
                true
            }
            card.addView(row)
            llTabs.addView(card)
        }

        (llTabs.parent as? HorizontalScrollView)?.post {
            activeView?.let { v ->
                val sc = llTabs.parent as HorizontalScrollView
                sc.smoothScrollTo((v.left - (sc.width - v.width) / 2).coerceAtLeast(0), 0)
            }
        }
    }

    private fun toggleEditorMode() {
        val p = currentFilePath ?: run { needFileToast(); return }
        if (isCanvasMode) enterVirtualMode(canvasView.cursorLine)
        else {
            val firstVis = (recyclerView.layoutManager as LinearLayoutManager).findFirstVisibleItemPosition().coerceAtLeast(0).toLong()
            enterCanvasMode(File(p).name, firstVis)
        }
    }

    private fun triggerEmmetExpand() {
        if (!isCanvasMode) return
        val ln = canvasView.cursorLine
        val lineStr = NativeEngine.getLineText(ln)
        val res = EmmetHelper.expandAtCursor(lineStr, canvasView.cursorCol) ?: run { Toast.makeText(this, "Type ! or div.card or ul>li*5", Toast.LENGTH_SHORT).show(); return }
        NativeEngine.nativeDeleteRange(ln, res.first.toLong(), ln, res.second.toLong())
        NativeEngine.insertAt(ln, res.first.toLong(), res.third)
        canvasView.refreshFromEngine(true); markDirty()
    }

    private fun performUndo() {
        if (currentFilePath == null || isReadOnlyLocked) return
        if (NativeEngine.nativeUndo()) { markDirty(); cachedTotalLines = NativeEngine.nativeGetLineCount(); if (isCanvasMode) canvasView.refreshFromEngine(true) else adapter.refreshLineCount() }
        else Toast.makeText(this, "Nothing to undo", Toast.LENGTH_SHORT).show()
    }

    private fun performRedo() {
        if (currentFilePath == null || isReadOnlyLocked) return
        if (NativeEngine.nativeRedo()) { markDirty(); cachedTotalLines = NativeEngine.nativeGetLineCount(); if (isCanvasMode) canvasView.refreshFromEngine(true) else adapter.refreshLineCount() }
        else Toast.makeText(this, "Nothing to redo", Toast.LENGTH_SHORT).show()
    }

    private fun openLivePreview() {
        val path = currentFilePath ?: run { needFileToast(); return }
        if (path.endsWith(".geojson", true)) { BuiltInViewers.showGeoJsonPreview(this, File(path)); return }
        WebPreviewDialog.show(this, path, NativeEngine.getLinesRangeText(0L, NativeEngine.nativeGetLineCount().coerceAtMost(3000L)))
    }

    private fun updateSplitPreview() {
        val path = currentFilePath ?: return
        val parentDir = File(path).parent ?: "/sdcard"
        wvSplitPreview.loadDataWithBaseURL("file://$parentDir/", NativeEngine.getLinesRangeText(0L, NativeEngine.nativeGetLineCount().coerceAtMost(1500L)), "text/html", "UTF-8", null)
    }

    private fun showEditLineDialog(lineIndex: Long, currentText: String) {
        if (NativeEngine.nativeGetLineLength(lineIndex) > 8192L) { Toast.makeText(this, "Line >8KB! Use Tools -> Beautify", Toast.LENGTH_SHORT).show(); return }
        val input = EditText(this).apply { setText(currentText); typeface = Typeface.MONOSPACE; textSize = 14f; setTextColor(Color.parseColor("#E6EDF3")); setBackgroundColor(Color.parseColor("#161B22")); setPadding(24, 24, 24, 24); minLines = 3 }
        AlertDialog.Builder(this).setTitle("Line ${lineIndex + 1}").setView(input)
            .setPositiveButton("Apply") { _, _ -> if (NativeEngine.replaceLineText(lineIndex, input.text.toString())) { markDirty(); adapter.refreshLineCount() } }
            .setNeutralButton("Open Canvas Here") { _, _ -> currentFilePath?.let { enterCanvasMode(File(it).name, lineIndex) } }
            .setNegativeButton("Cancel", null).show()
    }

    private fun markDirty() {
        val wasDirty = isDirty
        isDirty = true;
        if (!wasDirty) refreshTabsUI()
        currentFilePath?.let { db.setDirtyState(it, true) }
        if (autoSaveEnabled) {
            val delay = if (NativeEngine.nativeGetFileSize() > 5L * 1024L * 1024L) 2500L else 1400L
            mainHandler.removeCallbacks(autoSaveRunnable); mainHandler.postDelayed(autoSaveRunnable, delay)
        }
    }

    private fun showOpenOptions() {
        ProjectTreeHelper.showIconActionDialog(this, "Open / Create", listOf(
            TreeActionItem(0, "Browse Storage", R.drawable.ic_folder), TreeActionItem(1, "Enter Path / Create New", R.drawable.ic_edit),
            TreeActionItem(2, "Fetch Website Source (URL)", R.drawable.ic_tree_html), TreeActionItem(3, "Recent Files", R.drawable.ic_history)
        )) { w -> when (w) { 0 -> FileBrowserDialog.show(this, currentTreeDir) { routeFileByExtension(it) }; 1 -> showPathInputDialog(); 2 -> showWebsiteInspectorDialog(); 3 -> showRecentFilesDialog() } }
    }

    private fun showPathInputDialog() {
        val input = EditText(this).apply { setText("${currentTreeDir.absolutePath}/index.html") }
        AlertDialog.Builder(this).setTitle("File Path").setView(input)
            .setPositiveButton("Open / Create") { _, _ -> val f = File(input.text.toString().trim()); if (!f.exists()) { f.parentFile?.mkdirs(); f.createNewFile() }; routeFileByExtension(f) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun showCreateInTreeDialog(isFolder: Boolean) {
        val input = EditText(this).apply { hint = if (isFolder) "folder_name" else "index.html or .htaccess" }
        AlertDialog.Builder(this).setTitle(if (isFolder) "New Folder" else "New File").setView(input)
            .setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim(); if (name.isEmpty()) return@setPositiveButton
                val target = File(currentTreeDir, name)
                if (isFolder) { target.mkdirs(); ProjectTreeHelper.invalidateFolderCache(currentTreeDir.absolutePath); refreshProjectTree(currentTreeDir) }
                else { target.parentFile?.mkdirs(); target.createNewFile(); ProjectTreeHelper.invalidateFolderCache(currentTreeDir.absolutePath); refreshProjectTree(currentTreeDir); routeFileByExtension(target) }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showWebsiteInspectorDialog() {
        val input = EditText(this).apply { hint = "https://example.com" }
        AlertDialog.Builder(this).setTitle("Website Source Inspector").setView(input)
            .setPositiveButton("Fetch HTML") { _, _ ->
                val url = input.text.toString().trim(); if (url.isEmpty()) return@setPositiveButton
                tvStatus.text = "Fetching $url..."
                ioExecutor.execute {
                    val res = ProNetworkAndExport.fetchWebsiteSource(url, Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS))
                    mainHandler.post { res.onSuccess { openCodeFileInCpp(it.absolutePath) }; res.onFailure { Toast.makeText(this, "Error: ${it.message}", Toast.LENGTH_SHORT).show() } }
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun exportProjectZip() {
        val src = currentTreeDir; val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val zipFile = File(dl, "${src.name.ifEmpty { "project" }}_backup.zip"); tvStatus.text = "Zipping ${src.name}..."
        ioExecutor.execute {
            val res = ProNetworkAndExport.zipProjectFolder(src, zipFile)
            mainHandler.post { res.onSuccess { tvStatus.text = "ZIP: ${it.name}"; Toast.makeText(this, "Saved: ${it.name}", Toast.LENGTH_LONG).show() }; res.onFailure { Toast.makeText(this, "ZIP failed: ${it.message}", Toast.LENGTH_SHORT).show() } }
        }
    }

    private fun showJumpToLineDialog() {
        val total = NativeEngine.nativeGetLineCount()
        val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; hint = "1 - $total" }
        AlertDialog.Builder(this).setTitle("Jump to Line (1 - $total)").setView(input)
            .setPositiveButton("Go") { _, _ ->
                val target = ((input.text.toString().toLongOrNull() ?: 1L) - 1L).coerceIn(0L, (total - 1L).coerceAtLeast(0L))
                if (isCanvasMode) canvasView.scrollToLine(target) else enterVirtualMode(target)
                currentFilePath?.let { db.updateCursorLine(it, target) }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun searchNextInCpp(q: String) {
        db.saveSearchQuery(q)
        ioExecutor.execute {
            val found = NativeEngine.nativeSearchFirst(q, lastSearchLine)
            mainHandler.post {
                if (found >= 0) {
                    lastSearchLine = found + 1
                    if (isCanvasMode) canvasView.scrollToLine(found) else recyclerView.scrollToPosition(found.toInt())
                    tvStatus.text = "Found '$q' at line ${found + 1}"
                } else { lastSearchLine = 0L; tvStatus.text = "No more matches for '$q'" }
            }
        }
    }

    private fun replaceAllInCpp(q: String, rep: String) {
        if (isReadOnlyLocked) return
        db.saveSearchQuery(q)
        ioExecutor.execute {
            val count = NativeEngine.nativeReplaceAll(q, rep)
            mainHandler.post {
                if (count > 0) {
                    markDirty(); cachedTotalLines = NativeEngine.nativeGetLineCount()
                    if (isCanvasMode) canvasView.refreshFromEngine(true) else adapter.refreshLineCount()
                }
                tvStatus.text = "Replaced $count occurrences"
            }
        }
    }

    private fun showFindAndReplaceDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 10) }
        val etFind = EditText(this).apply { hint = "Find text..."; db.getSearchHistory(1).firstOrNull()?.let { setText(it) } }
        val etRep = EditText(this).apply { hint = "Replace with..." }
        box.addView(etFind); box.addView(etRep)
        AlertDialog.Builder(this).setTitle("C++ Find & Replace").setView(box)
            .setPositiveButton("Find Next") { _, _ -> val q = etFind.text.toString(); if (q.isNotEmpty()) searchNextInCpp(q) }
            .setNeutralButton("Replace All") { _, _ -> val q = etFind.text.toString(); if (q.isNotEmpty()) replaceAllInCpp(q, etRep.text.toString()) }
            .setNegativeButton("History") { _, _ -> showSearchHistoryDialog() }.show()
    }

    private fun showSearchHistoryDialog() {
        val history = db.getSearchHistory(); if (history.isEmpty()) { Toast.makeText(this, "No search history", Toast.LENGTH_SHORT).show(); return }
        ProjectTreeHelper.showIconActionDialog(this, "Recent Searches", history.mapIndexed { i, q -> TreeActionItem(i, q, R.drawable.ic_search) }) { w ->
            lastSearchLine = 0L; searchNextInCpp(history[w])
        }
    }

    private fun showThemeAndFontDialog() {
        ProjectTreeHelper.showIconActionDialog(this, "Appearance & Typography", listOf(
            TreeActionItem(0, "Select Editor Theme (${ThemeEngine.current.name})", R.drawable.ic_tree_css),
            TreeActionItem(1, "Select Coding Font (${ThemeEngine.currentFontName})", R.drawable.ic_edit),
            TreeActionItem(2, "Toggle Indent Guides (${if (canvasView.showIndentGuides) "ON" else "OFF"})", R.drawable.ic_line),
            TreeActionItem(3, "Toggle Zen Focus Mode", R.drawable.ic_play)
        )) { id ->
            when (id) {
                0 -> ProjectTreeHelper.showIconActionDialog(this, "Select Theme", ThemeEngine.themes.mapIndexed { i, t -> TreeActionItem(i, t.name + if (t.id == ThemeEngine.current.id) " ✓" else "", R.drawable.ic_tree_css) }) { w ->
                    ThemeEngine.setTheme(db, ThemeEngine.themes[w].id); applyThemeToUI()
                }
                1 -> {
                    val fonts = ThemeEngine.getAvailableFonts(this)
                    ProjectTreeHelper.showIconActionDialog(this, "Select Font", fonts.mapIndexed { i, p -> TreeActionItem(i, p.second, R.drawable.ic_edit) }) { w ->
                        db.setPref("editor_font", fonts[w].first); ThemeEngine.loadFont(this, fonts[w].first); applyThemeToUI()
                    }
                }
                2 -> { canvasView.showIndentGuides = !canvasView.showIndentGuides; canvasView.invalidate() }
                3 -> toggleZenMode()
            }
        }
    }

    private fun showProToolsMenu() {
        ToolsMenuHelper.show(this, isSplitPreview, autoSaveEnabled) { id ->
            val path = currentFilePath
            when (id) {
                29 -> ProExtraTools.showBanglaUserManual(this)
                30 -> ProExtraTools.showTemplateStudio(this, currentTreeDir) { f -> routeFileByExtension(f) }
                31 -> ProExtraTools.showRegexPlayground(this) { pat -> if (isCanvasMode && !isReadOnlyLocked) canvasView.insertTextAtCursor(pat) }
                32 -> ProExtraTools.showCssGradientBuilder(this) { css -> if (isCanvasMode && !isReadOnlyLocked) canvasView.insertTextAtCursor(css) }
                33 -> ProExtraTools.showQuickConverter(this, if (isCanvasMode && canvasView.hasSelection()) canvasView.getSelectedTextPreview() else "")
                20 -> showThemeAndFontDialog()
                21 -> GrepSearchDialog.show(this, currentTreeDir) { f, ln -> openCodeFileInCpp(f.absolutePath, ln) }
                22 -> if (path != null) RunnerConsoleHelper.runFile(this, File(path), NativeEngine.getLinesRangeText(0L, 1500L)) else needFileToast()
                23 -> DualSplitEditorHelper.showSecondFilePanel(this, currentTreeDir)
                24 -> if (path != null) ZihadCanvasTools.showSymbolOutlineDialog(this, File(path).name) { ln -> if (isCanvasMode) canvasView.scrollToLine(ln) else enterVirtualMode(ln) } else needFileToast()
                25 -> if (path != null) showEncodingDialog(path) else needFileToast()
                26 -> if (path != null) SafetyManager.showLocalHistoryDialog(this, db, path) { txt -> applyFullTextToEngine(txt) } else needFileToast()
                27 -> SafetyManager.showTrashDialog(this) { refreshProjectTree(currentTreeDir) }
                28 -> FileBrowserDialog.show(this, currentTreeDir) { f -> ArchiveAndDiffHelper.showArchiveExplorer(this, f) { routeFileByExtension(it) } }
                0 -> ExtensionManager.showManagerDialog(this, db)
                1 -> if (path != null) { isSplitPreview = !isSplitPreview; val v = if (isSplitPreview) View.VISIBLE else View.GONE; wvSplitPreview.visibility = v; splitResizeBar?.visibility = v; if (isSplitPreview) updateSplitPreview() } else needFileToast()
                2 -> if (path != null) BuiltInViewers.showGeoJsonPreview(this, File(path)) else needFileToast()
                3 -> if (path != null) ExtensionManager.openInExternalApp(this, File(path)) else needFileToast()
                4 -> formatMultiLangCode()
                5 -> showTextTransformMenu()
                6 -> runSortOrDedup(false)
                7 -> runSortOrDedup(true)
                8 -> if (path != null) ProToolsDialogs.showHexViewer(this, path) else needFileToast()
                9 -> if (path != null) runAsyncDialog("File Stats") { NativeEngine.nativeGetFileStats(path) } else needFileToast()
                10 -> if (path != null) runAsyncDialog("Bracket Checker") { NativeEngine.nativeCheckBrackets(path) } else needFileToast()
                11 -> if (path != null) FileBrowserDialog.show(this, currentTreeDir) { other -> ArchiveAndDiffHelper.showVisualDiffDialog(this, path, other.absolutePath) } else needFileToast()
                12 -> showWebsiteInspectorDialog()
                13 -> exportProjectZip()
                14 -> showSnippetsDialog()
                15 -> ColorPickerDialog.show(this) { hex -> if (isCanvasMode && !isReadOnlyLocked) canvasView.insertTextAtCursor(hex) }
                16 -> updateFontSize((adapter.fontSizeSp + 1.5f).coerceAtMost(26f))
                17 -> updateFontSize((adapter.fontSizeSp - 1.5f).coerceAtLeast(9f))
                18 -> { autoSaveEnabled = !autoSaveEnabled; db.setPref("auto_save", if (autoSaveEnabled) "1" else "0"); Toast.makeText(this, "Auto-Save: ${if (autoSaveEnabled) "ON" else "OFF"}", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun formatMultiLangCode() {
        val path = currentFilePath ?: run { needFileToast(); return }
        if (isReadOnlyLocked || NativeEngine.nativeGetFileSize() > 2 * 1024 * 1024) { Toast.makeText(this, "Locked or >2MB", Toast.LENGTH_SHORT).show(); return }
        ArchiveAndDiffHelper.showBeautifierMenu(this) { langMode, minify ->
            tvStatus.text = "Formatting in C++..."
            ioExecutor.execute {
                val raw = NativeEngine.copyAllText()
                val formatted = NativeEngine.formatCodeLangText(raw, langMode, minify)
                mainHandler.post { applyFullTextToEngine(formatted); tvStatus.text = "Formatted ✓" }
            }
        }
    }

    private fun runSortOrDedup(dedup: Boolean) {
        if (currentFilePath == null) { needFileToast(); return }
        if (isReadOnlyLocked) { Toast.makeText(this, "Unlock first!", Toast.LENGTH_SHORT).show(); return }
        ioExecutor.execute {
            val ok = NativeEngine.nativeSortOrDedup(dedup)
            mainHandler.post {
                if (ok) { markDirty(); cachedTotalLines = NativeEngine.nativeGetLineCount(); if (isCanvasMode) canvasView.refreshFromEngine(true) else adapter.refreshLineCount() }
                else Toast.makeText(this, "File >32MB", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showTextTransformMenu() {
        if (currentFilePath == null || !isCanvasMode || isReadOnlyLocked || !canvasView.hasSelection()) {
            Toast.makeText(this, "Select text in unlocked CODE mode first", Toast.LENGTH_SHORT).show(); return
        }
        val opts = listOf(
            TreeActionItem(0, "UPPERCASE", R.drawable.ic_edit), TreeActionItem(1, "lowercase", R.drawable.ic_edit),
            TreeActionItem(2, "Title Case", R.drawable.ic_edit), TreeActionItem(3, "Trim Trailing Spaces", R.drawable.ic_line),
            TreeActionItem(4, "Base64 Encode", R.drawable.ic_code), TreeActionItem(5, "Base64 Decode", R.drawable.ic_code),
            TreeActionItem(6, "URL Encode", R.drawable.ic_tree_html), TreeActionItem(7, "URL Decode", R.drawable.ic_tree_html)
        )
        ProjectTreeHelper.showIconActionDialog(this, "Transform Selection", opts) { which ->
            val target = canvasView.getSelectedTextPreview()
            ioExecutor.execute {
                val out = try {
                    when (which) {
                        0 -> target.uppercase(); 1 -> target.lowercase()
                        2 -> target.split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
                        3 -> target.lines().joinToString("\n") { it.trimEnd() }
                        4 -> Base64.encodeToString(target.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                        5 -> String(Base64.decode(target.trim(), Base64.DEFAULT), Charsets.UTF_8)
                        6 -> URLEncoder.encode(target, "UTF-8"); 7 -> URLDecoder.decode(target, "UTF-8")
                        else -> target
                    }
                } catch (_: Exception) { null }
                mainHandler.post {
                    if (out == null) Toast.makeText(this, "Transform error!", Toast.LENGTH_SHORT).show()
                    else canvasView.insertTextAtCursor(out)
                }
            }
        }
    }

    private fun updateFontSize(newSize: Float) {
        adapter.fontSizeSp = newSize; canvasView.updateFontSize(newSize)
        db.setPref("font_size", newSize.toString()); adapter.notifyDataSetChanged()
    }

    private fun runAsyncDialog(title: String, task: () -> String) {
        tvStatus.text = "Running $title in C++..."
        ioExecutor.execute { val res = task(); mainHandler.post { tvStatus.text = "$title done"; AlertDialog.Builder(this).setTitle(title).setMessage(res).setPositiveButton("OK", null).show() } }
    }

    private fun needFileToast() { Toast.makeText(this, "Open a file first!", Toast.LENGTH_SHORT).show() }

    private fun showRecentFilesDialog() {
        val recents = db.getRecentFiles(); if (recents.isEmpty()) { Toast.makeText(this, "No recent files", Toast.LENGTH_SHORT).show(); return }
        val lv = ListView(this)
        lv.adapter = object : BaseAdapter() {
            override fun getCount() = recents.size; override fun getItem(p: Int) = recents[p]; override fun getItemId(p: Int) = p.toLong()
            override fun getView(pos: Int, cv: View?, parent: ViewGroup): View {
                val v = cv ?: LayoutInflater.from(this@MainActivity).inflate(R.layout.item_tree_node, parent, false)
                val iv = v.findViewById<ImageView>(R.id.ivTreeIcon); val tn = v.findViewById<TextView>(R.id.tvNodeName); val tm = v.findViewById<TextView>(R.id.tvNodeMeta)
                val rf = recents[pos]; val f = File(rf.path)
                iv.setImageResource(ProjectTreeHelper.iconForFile(f)); tn.text = "${rf.name} (Ln ${rf.cursorLine + 1})"; tn.setTextColor(Color.parseColor("#E6EDF3"))
                tm.text = "${ProjectTreeHelper.formatSize(rf.sizeBytes)} • ${ProjectTreeHelper.formatTime(if (f.exists()) f.lastModified() else rf.lastOpened)}"
                return v
            }
        }
        val dlg = AlertDialog.Builder(this).setTitle("Recent Files (${recents.size})").setView(lv).setNegativeButton("Close", null).create()
        lv.setOnItemClickListener { _, _, w, _ -> dlg.dismiss(); routeFileByExtension(File(recents[w].path), recents[w].cursorLine) }
        dlg.show()
    }

    private fun showBookmarksDialog() {
        val path = currentFilePath ?: run { needFileToast(); return }
        val marks = db.getBookmarks(path); if (marks.isEmpty()) { Toast.makeText(this, "Tap line numbers in gutter to ★ bookmark!", Toast.LENGTH_SHORT).show(); return }
        ProjectTreeHelper.showIconActionDialog(this, "Bookmarks", marks.mapIndexed { i, m -> TreeActionItem(i, "Line ${m.lineNumber}: ${m.note}", R.drawable.ic_line) }) { w ->
            val target = (marks[w].lineNumber - 1).coerceAtLeast(0)
            if (isCanvasMode) canvasView.scrollToLine(target) else enterVirtualMode(target)
        }
    }

    private fun showSnippetsDialog() {
        val snippets = db.getSnippets()
        val items = mutableListOf(TreeActionItem(-1, "+ Add New Snippet", R.drawable.ic_edit))
        snippets.forEachIndexed { i, sn -> items.add(TreeActionItem(i, sn.title, R.drawable.ic_tree_code)) }
        ProjectTreeHelper.showIconActionDialog(this, "Code Snippets", items) { w ->
            if (w == -1) { showAddSnippetDialog(); return@showIconActionDialog }
            if (currentFilePath == null || isReadOnlyLocked) return@showIconActionDialog
            val code = snippets[w].code
            if (isCanvasMode) canvasView.insertTextAtCursor(code)
            else if (NativeEngine.insertLineAfterText((NativeEngine.nativeGetLineCount() - 1).coerceAtLeast(0), code)) { markDirty(); adapter.refreshLineCount() }
        }
    }

    private fun showAddSnippetDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 10) }
        val etT = EditText(this).apply { hint = "Snippet Title" }; val etC = EditText(this).apply { hint = "Code..."; minLines = 4 }
        box.addView(etT); box.addView(etC)
        AlertDialog.Builder(this).setTitle("Save Snippet").setView(box)
            .setPositiveButton("Save") { _, _ -> val t = etT.text.toString().trim(); val c = etC.text.toString(); if (t.isNotEmpty() && c.isNotEmpty()) db.addSnippet(t, c) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun saveCurrentFile(silent: Boolean) {
        val path = currentFilePath ?: return
        if (!silent) tvStatus.text = "Saving safely via C++..."
        saveExecutor.execute {
            if (!silent) {
                val f = File(path)
                if (f.exists() && f.length() <= 512 * 1024) try { db.saveHistorySnapshot(path, f.readBytes()) } catch (_: Exception) {}
            }
            val ok = NativeEngine.nativeSaveFile(path)
            mainHandler.post {
                if (ok) {
                    isDirty = false; lastKnownDiskModMs = File(path).lastModified(); db.setDirtyState(path, false); refreshTabsUI()
                    val lines = NativeEngine.nativeGetLineCount(); val sizeMb = NativeEngine.nativeGetFileSize() / (1024.0 * 1024.0)
                    tvStatus.text = String.format("%s • %s (%.2f MB, %d lines)", if (silent) "Auto-saved ✓" else "Saved ✓", File(path).name, sizeMb, lines)
                    if (!silent) Toast.makeText(this, "Saved!", Toast.LENGTH_SHORT).show()
                } else if (!silent) tvStatus.text = "Save failed!"
            }
        }
    }

    private fun requestAllFilesPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            try { startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply { data = Uri.parse("package:$packageName") }) } catch (_: Exception) {}
        }
    }

    override fun onResume() {
        super.onResume()
        val path = currentFilePath ?: return
        val f = File(path)
        if (f.exists() && lastKnownDiskModMs > 0L && f.lastModified() > lastKnownDiskModMs + 1500L && !isDirty) {
            lastKnownDiskModMs = f.lastModified()
            AlertDialog.Builder(this).setTitle("File Modified Externally")
                .setMessage("${f.name} was changed outside this editor. Reload?")
                .setPositiveButton("Reload") { _, _ -> openCodeFileInCpp(path, canvasView.cursorLine) }
                .setNegativeButton("Keep Current", null).show()
        }
    }

    override fun onPause() {
        super.onPause()
        currentFilePath?.let { p ->
            val ln = if (isCanvasMode) canvasView.cursorLine else 0L
            db.upsertOpenTab(p, ln, true)
            db.updateCursorLine(p, ln)
        }
        if (autoSaveEnabled && isDirty && currentFilePath != null) saveCurrentFile(silent = true)
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacks(autoSaveRunnable); mainHandler.removeCallbacks(statusDebounceRunnable); mainHandler.removeCallbacks(splitPreviewRunnable)
        ioExecutor.shutdownNow(); saveExecutor.shutdown()
        if (NativeEngine.isLoaded() && NativeEngine.nativeIsHttpServerRunning()) NativeEngine.nativeStopHttpServer()
    }
}
