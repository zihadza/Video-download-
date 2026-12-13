package com.zihad.fileeditor.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.widget.ListPopupWindow
import com.zihad.fileeditor.NativeEngine
import com.zihad.fileeditor.R
import com.zihad.fileeditor.db.RecentFile
import java.io.File
import java.util.concurrent.Executors
import java.util.regex.Pattern

object ZihadCanvasTools {

    private val bg = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    fun buildCanvasFindBar(
        context: Context,
        canvasView: ZihadCodeCanvasView,
        onFindNextInFile: (query: String) -> Unit,
        onReplaceAllInFile: (query: String, rep: String) -> Unit
    ): Pair<LinearLayout, (String) -> Unit> {
        val d = context.resources.displayMetrics.density
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            setPadding((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6161B22")); setStroke((1 * d).toInt(), Color.parseColor("#58A6FF")); cornerRadius = 12f * d
            }
            elevation = 10f * d
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
                setMargins((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), 0)
            }
        }
        val row1 = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val etFind = EditText(context).apply {
            hint = "Find in whole file..."; textSize = 12.5f; isSingleLine = true
            setTextColor(Color.parseColor("#E6EDF3")); setHintTextColor(Color.parseColor("#6E7681"))
            setBackgroundColor(Color.parseColor("#0D1117")); setPadding((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvCount = TextView(context).apply {
            text = "0/0"; textSize = 11f; typeface = Typeface.MONOSPACE; setTextColor(Color.parseColor("#8B949E"))
            setPadding((6 * d).toInt(), 0, (4 * d).toInt(), 0)
        }
        var caseSensitive = false; var useRegex = false
        var matchLines = emptyList<Long>(); var curMatchIdx = -1
        val scanGen = java.util.concurrent.atomic.AtomicLong(0L)

        fun mkBtn(lbl: String, onClick: (TextView) -> Unit) = TextView(context).apply {
            text = lbl; textSize = 11.5f; typeface = Typeface.MONOSPACE; setTextColor(Color.parseColor("#E6EDF3"))
            setBackgroundColor(Color.parseColor("#21262D")); setPadding((8 * d).toInt(), (5 * d).toInt(), (8 * d).toInt(), (5 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = (4 * d).toInt() }
            setOnClickListener { onClick(this) }
        }
        val repRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE; setPadding(0, (4 * d).toInt(), 0, 0) }
        val etRep = EditText(context).apply {
            hint = "Replace with..."; textSize = 12.5f; isSingleLine = true
            setTextColor(Color.parseColor("#E6EDF3")); setHintTextColor(Color.parseColor("#6E7681"))
            setBackgroundColor(Color.parseColor("#0D1117")); setPadding((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        fun countMatchesInFileAsync(q: String) {
            val gen = scanGen.incrementAndGet()
            if (q.isEmpty()) { matchLines = emptyList(); curMatchIdx = -1; tvCount.text = "0/0"; return }
            bg.execute {
                val pat = try { Pattern.compile(if (useRegex) q else Pattern.quote(q), if (caseSensitive) 0 else Pattern.CASE_INSENSITIVE) } catch (_: Exception) { null }
                if (pat == null) { ui.post { if (scanGen.get() == gen) tvCount.text = "Err" }; return@execute }
                val total = NativeEngine.nativeGetLineCount().coerceAtMost(25000L)
                val found = ArrayList<Long>(64)
                var ln = 0L
                while (ln < total && found.size < 2000 && scanGen.get() == gen) {
                    val lines = NativeEngine.getViewportLines(ln, 250L)
                    if (lines.isEmpty()) break
                    for (i in lines.indices) {
                        val m = pat.matcher(lines[i])
                        while (m.find() && found.size < 2000) found.add(ln + i)
                    }
                    ln += lines.size
                }
                ui.post {
                    if (scanGen.get() == gen) {
                        matchLines = found
                        curMatchIdx = if (found.isNotEmpty()) 0 else -1
                        tvCount.text = if (found.isEmpty()) "0/0" else "1/${found.size}"
                    }
                }
            }
        }

        fun stepMatch(delta: Int) {
            if (matchLines.isEmpty()) { val q = etFind.text.toString(); if (q.isNotEmpty() && delta > 0) onFindNextInFile(q); return }
            curMatchIdx = ((curMatchIdx + delta) % matchLines.size + matchLines.size) % matchLines.size
            tvCount.text = "${curMatchIdx + 1}/${matchLines.size}"
            canvasView.scrollToLine(matchLines[curMatchIdx])
        }

        fun syncState() {
            val q = etFind.text.toString()
            canvasView.setFindState(q, caseSensitive, useRegex)
            countMatchesInFileAsync(q)
        }
        fun styleTog(tv: TextView, on: Boolean) { tv.setTextColor(Color.parseColor(if (on) "#58A6FF" else "#8B949E")); tv.setBackgroundColor(Color.parseColor(if (on) "#1F3A5F" else "#21262D")) }

        row1.addView(etFind); row1.addView(tvCount)
        row1.addView(mkBtn("▲") { stepMatch(-1) })
        row1.addView(mkBtn("▼") { stepMatch(1) })
        row1.addView(mkBtn("Aa") { v -> caseSensitive = !caseSensitive; styleTog(v, caseSensitive); syncState() })
        row1.addView(mkBtn(".*") { v -> useRegex = !useRegex; styleTog(v, useRegex); syncState() })
        row1.addView(mkBtn("⇄") { repRow.visibility = if (repRow.visibility == View.VISIBLE) View.GONE else View.VISIBLE })
        row1.addView(mkBtn("✕") { canvasView.setFindState("", false, false); root.visibility = View.GONE })

        repRow.addView(etRep)
        repRow.addView(mkBtn("Replace All") { val q = etFind.text.toString(); if (q.isNotEmpty()) { onReplaceAllInFile(q, etRep.text.toString()); ui.postDelayed({ syncState() }, 250L) } })
        root.addView(row1); root.addView(repRow)

        val deb = Runnable { syncState() }
        etFind.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { ui.removeCallbacks(deb); ui.postDelayed(deb, 180L) }
        })
        val showBar: (String) -> Unit = { initQ ->
            if (initQ.isNotEmpty()) etFind.setText(initQ)
            root.visibility = View.VISIBLE; root.alpha = 0f; root.translationY = -30f
            root.animate().alpha(1f).translationY(0f).setDuration(160L).start()
            etFind.requestFocus(); syncState()
        }
        return root to showBar
    }

    fun attachCanvasAutoComplete(context: Context, canvasView: ZihadCodeCanvasView, getFileName: () -> String) {
        val popup = ListPopupWindow(context).apply {
            anchorView = canvasView; width = (220 * context.resources.displayMetrics.density).toInt()
            isModal = false; inputMethodMode = ListPopupWindow.INPUT_METHOD_NEEDED
            setBackgroundDrawable(GradientDrawable().apply { setColor(Color.parseColor("#161B22")); setStroke(2, Color.parseColor("#30363D")); cornerRadius = 12f })
        }
        val kws = listOf("div","span","section","button","input","form","script","style","function","return","const","let","var","class","interface","import","export","async","await","try","catch","if","else","for","while","foreach","echo","require_once","public","private","val","fun","println","def","document","window","console.log","display","flex-direction","background-color","border-radius","padding","margin")
        var curItems = emptyList<String>(); var curPrefixLen = 0
        popup.setOnItemClickListener { _, _, pos, _ ->
            if (pos in curItems.indices) canvasView.replacePrefixAtCursor(curPrefixLen, curItems[pos])
            popup.dismiss()
        }
        canvasView.onWordPrefixChanged = { prefix, sx, sy ->
            if (prefix.length < 2) popup.dismiss()
            else {
                val low = prefix.lowercase()
                val docWords = Regex("\\b[a-zA-Z_\$][a-zA-Z0-9_]{2,26}\\b").findAll(canvasView.getViewportCachedText()).map { it.value }.toSet()
                val list = (kws + docWords).distinct().filter { it.lowercase().startsWith(low) && it != prefix }.take(6)
                if (list.isEmpty()) popup.dismiss()
                else {
                    curItems = list; curPrefixLen = prefix.length
                    popup.horizontalOffset = sx.toInt().coerceIn(0, (canvasView.width - popup.width).coerceAtLeast(0))
                    popup.verticalOffset = (sy.toInt() - canvasView.height).coerceAtMost(0)
                    popup.setAdapter(object : ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, list) {
                        override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
                            val tv = super.getView(p, cv, parent) as TextView
                            tv.textSize = 12.5f; tv.typeface = Typeface.MONOSPACE; tv.setTextColor(Color.parseColor("#E6EDF3")); tv.setPadding(22, 12, 22, 12); return tv
                        }
                    })
                    if (!popup.isShowing) try { popup.show() } catch (_: Exception) {}
                }
            }
        }
    }

    fun buildWelcomeDashboard(
        context: Context,
        recents: List<RecentFile>,
        onOpenStorage: () -> Unit,
        onNewTemplate: (fileName: String, content: String) -> Unit,
        onOpenRecent: (RecentFile) -> Unit
    ): ScrollView {
        val d = context.resources.displayMetrics.density
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#0D1117")); setPadding((20 * d).toInt(), (28 * d).toInt(), (20 * d).toInt(), (24 * d).toInt())
        }
        box.addView(ImageView(context).apply { setImageResource(R.drawable.ic_launcher_fg); layoutParams = LinearLayout.LayoutParams((72 * d).toInt(), (72 * d).toInt()) })
        box.addView(TextView(context).apply { text = "Zihad File Editor"; textSize = 20f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#F0F6FC")); setPadding(0, (10 * d).toInt(), 0, (4 * d).toInt()) })
        box.addView(TextView(context).apply { text = "120 FPS C++ Piece-Table • AXML • Live DevTools"; textSize = 12f; setTextColor(Color.parseColor("#8B949E")); setPadding(0, 0, 0, (18 * d).toInt()) })

        val rowQuick = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun mkCard(iconRes: Int, label: String, onClick: () -> Unit) = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
            background = GradientDrawable().apply { setColor(Color.parseColor("#161B22")); setStroke((1 * d).toInt(), Color.parseColor("#30363D")); cornerRadius = 10f * d }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins((4 * d).toInt(), 0, (4 * d).toInt(), 0) }
            addView(ImageView(context).apply { setImageResource(iconRes); layoutParams = LinearLayout.LayoutParams((22 * d).toInt(), (22 * d).toInt()) })
            addView(TextView(context).apply { text = label; textSize = 11f; setTextColor(Color.parseColor("#E6EDF3")); setPadding(0, (5 * d).toInt(), 0, 0) })
            setOnClickListener { onClick() }
        }
        rowQuick.addView(mkCard(R.drawable.ic_folder, "Browse") { onOpenStorage() })
        rowQuick.addView(mkCard(R.drawable.ic_tree_html, "+ HTML5") { onNewTemplate("index.html", "<!DOCTYPE html>\n<html>\n<head>\n  <meta charset=\"UTF-8\">\n  <title>Page</title>\n</head>\n<body>\n  <h1>Hello World!</h1>\n</body>\n</html>") })
        rowQuick.addView(mkCard(R.drawable.ic_tree_php, "+ PHP") { onNewTemplate("api.php", "<?php\nheader('Content-Type: application/json');\necho json_encode(['status' => 'ok']);\n?>") })
        rowQuick.addView(mkCard(R.drawable.ic_tree_python, "+ Python") { onNewTemplate("main.py", "def main():\n    print(\"Hello ZihadIDE!\")\n\nif __name__ == \"__main__\":\n    main()\n") })
        box.addView(rowQuick)

        if (recents.isNotEmpty()) {
            box.addView(TextView(context).apply {
                text = "Recent Files"; textSize = 13f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#58A6FF"))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setPadding(0, (20 * d).toInt(), 0, (8 * d).toInt())
            })
            for (rf in recents.take(6)) {
                val f = File(rf.path)
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
                    background = GradientDrawable().apply { setColor(Color.parseColor("#161B22")); cornerRadius = 8f * d }
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (6 * d).toInt() }
                    addView(ImageView(context).apply { setImageResource(ProjectTreeHelper.iconForFile(f)); layoutParams = LinearLayout.LayoutParams((20 * d).toInt(), (20 * d).toInt()) })
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL; setPadding((10 * d).toInt(), 0, 0, 0)
                        addView(TextView(context).apply { text = rf.name; textSize = 13f; setTextColor(Color.parseColor("#E6EDF3")) })
                        addView(TextView(context).apply { text = "${ProjectTreeHelper.formatSize(rf.sizeBytes)} • Ln ${rf.cursorLine + 1}"; textSize = 10.5f; setTextColor(Color.parseColor("#8B949E")) })
                    })
                    setOnClickListener { onOpenRecent(rf) }
                }
                box.addView(row)
            }
        }
        return ScrollView(context).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundColor(Color.parseColor("#0D1117"))
            addView(box)
        }
    }

    fun buildCanvasSelectionBar(
        context: Context, canvasView: ZihadCodeCanvasView,
        onAfterCopyOrCut: (String) -> Unit, onPaste: () -> Unit, onFindSelected: (String) -> Unit
    ): LinearLayout {
        val d = context.resources.displayMetrics.density
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            setPadding((8 * d).toInt(), (5 * d).toInt(), (8 * d).toInt(), (5 * d).toInt())
            elevation = 12f * d
            background = GradientDrawable().apply { setColor(Color.parseColor("#E6161B22")); setStroke((1 * d).toInt(), Color.parseColor("#58A6FF")); cornerRadius = 22f * d }
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = (12 * d).toInt() }
        }
        fun btn(lbl: String, act: () -> Unit) = TextView(context).apply {
            text = lbl; textSize = 11.5f; typeface = Typeface.MONOSPACE; setTextColor(Color.parseColor("#E6EDF3"))
            setPadding((9 * d).toInt(), (4 * d).toInt(), (9 * d).toInt(), (4 * d).toInt()); setOnClickListener { act() }
        }
        bar.addView(btn("Copy") { val p = canvasView.getSelectedTextPreview(); canvasView.copySelection(); if (p.isNotEmpty()) onAfterCopyOrCut(p); bar.visibility = View.GONE })
        bar.addView(btn("Cut") { val p = canvasView.getSelectedTextPreview(); canvasView.cutSelection(); if (p.isNotEmpty()) onAfterCopyOrCut(p); bar.visibility = View.GONE })
        bar.addView(btn("Paste") { onPaste(); bar.visibility = View.GONE })
        bar.addView(btn("All") { canvasView.selectAll() })
        bar.addView(btn("//") { canvasView.toggleCommentCurrent() })
        bar.addView(btn("Dup") { canvasView.duplicateCurrentLine() })
        bar.addView(btn("Find") { val s = canvasView.getSelectedTextPreview().take(40); if (s.isNotEmpty()) onFindSelected(s) })
        return bar
    }

    @SuppressLint("ClickableViewAccessibility")
    fun setupTrackpadGlide(view: View, onStepCols: (Int) -> Unit) {
        var lastX = 0f; val stepPx = 18f * view.resources.displayMetrics.density
        view.setOnTouchListener { v, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { lastX = ev.x; v.parent?.requestDisallowInterceptTouchEvent(true); true }
                MotionEvent.ACTION_MOVE -> { val steps = ((ev.x - lastX) / stepPx).toInt(); if (steps != 0) { lastX += steps * stepPx; onStepCols(steps) }; true }
                else -> true
            }
        }
    }

    fun showSymbolOutlineDialog(context: Context, fileName: String, onJumpLine: (Long) -> Unit) {
        Toast.makeText(context, "Scanning symbols in $fileName...", Toast.LENGTH_SHORT).show()
        bg.execute {
            val total = NativeEngine.nativeGetLineCount().coerceAtMost(8000L)
            val hits = mutableListOf<Pair<Long, String>>()
            val rx = Regex("^\\s*(?:export\\s+|public\\s+|private\\s+|protected\\s+|async\\s+|static\\s+)*(?:class|interface|object|fun|function|def|struct)\\s+[a-zA-Z0-9_]+|^\\s*\"([^\"]{2,32})\"\\s*:\\s*[{\\[]|^\\s*<[a-zA-Z]+[^>]*id=[\"']([^\"']+)[\"']")
            var ln = 0L
            while (ln < total && hits.size < 200) {
                val chunk = NativeEngine.getViewportLines(ln, 200L)
                for (i in chunk.indices) { if (rx.find(chunk[i]) != null) hits.add((ln + i) to chunk[i].trim().take(52)) }
                ln += chunk.size.coerceAtLeast(1)
            }
            ui.post {
                if (hits.isEmpty()) { Toast.makeText(context, "No symbols/functions found", Toast.LENGTH_SHORT).show(); return@post }
                val items = hits.mapIndexed { idx, p -> TreeActionItem(idx, "L${p.first + 1}: ${p.second}", R.drawable.ic_code) }
                ProjectTreeHelper.showIconActionDialog(context, "Outline: $fileName (${hits.size})", items) { w -> onJumpLine(hits[w].first) }
            }
        }
    }

    fun showClipboardHistoryDialog(context: Context, history: List<String>, onPasteItem: (String) -> Unit) {
        if (history.isEmpty()) { Toast.makeText(context, "Clipboard history is empty", Toast.LENGTH_SHORT).show(); return }
        val items = history.mapIndexed { idx, txt -> TreeActionItem(idx, txt.replace('\n', ' ').trim().take(60).ifEmpty { "(whitespace)" }, R.drawable.ic_copy) }
        ProjectTreeHelper.showIconActionDialog(context, "Clipboard History (${history.size})", items) { w -> onPasteItem(history[w]) }
    }
}
