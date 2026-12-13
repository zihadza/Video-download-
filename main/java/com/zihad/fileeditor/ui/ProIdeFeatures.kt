package com.zihad.fileeditor.ui

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.*
import com.zihad.fileeditor.NativeEngine
import com.zihad.fileeditor.R
import com.zihad.fileeditor.db.EditorDatabase
import java.io.File
import java.util.concurrent.Executors

object GitStatusHelper {
    fun findGitRoot(dir: File): File? {
        var cur: File? = dir
        for (i in 0..8) {
            if (cur == null) break
            if (File(cur, ".git").isDirectory) return cur
            cur = cur.parentFile
        }
        return null
    }

    fun getCurrentBranch(gitRoot: File): String {
        return try {
            val head = File(gitRoot, ".git/HEAD").readText().trim()
            if (head.startsWith("ref:")) head.substringAfterLast('/').trim() else head.take(7)
        } catch (_: Exception) { "" }
    }

    fun getBadge(file: File, gitRoot: File?): String {
        if (gitRoot == null || file.isDirectory) return ""
        val idxFile = File(gitRoot, ".git/index")
        if (!idxFile.exists()) return ""
        return if (file.lastModified() > idxFile.lastModified() + 2000L) " [M]" else ""
    }
}

object SafetyManager {
    private fun trashDir(context: Context): File = File(context.filesDir, "zihad_trash").apply { mkdirs() }

    fun moveToTrash(context: Context, target: File): Boolean {
        return try {
            val td = trashDir(context)
            val stamp = System.currentTimeMillis()
            val stored = File(td, "${stamp}__${target.name}")
            val meta = File(td, "${stamp}__${target.name}.meta")
            val moved = target.renameTo(stored) || run {
                target.copyRecursively(stored, overwrite = true) && target.deleteRecursively()
            }
            if (moved) meta.writeText(target.absolutePath)
            moved
        } catch (_: Exception) { false }
    }

    fun showTrashDialog(context: Context, onRestored: () -> Unit) {
        val td = trashDir(context)
        val items = td.listFiles()?.filter { !it.name.endsWith(".meta") }?.sortedByDescending { it.lastModified() } ?: emptyList()
        if (items.isEmpty()) { Toast.makeText(context, "Trash bin is empty", Toast.LENGTH_SHORT).show(); return }

        val lv = ListView(context)
        lv.adapter = object : BaseAdapter() {
            override fun getCount() = items.size
            override fun getItem(p: Int) = items[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
                val v = cv ?: LayoutInflater.from(context).inflate(R.layout.item_tree_node, parent, false)
                val iv = v.findViewById<ImageView>(R.id.ivTreeIcon)
                val tn = v.findViewById<TextView>(R.id.tvNodeName)
                val tm = v.findViewById<TextView>(R.id.tvNodeMeta)
                val f = items[p]
                val origName = f.name.substringAfter("__")
                val origPath = File(td, "${f.name}.meta").let { if (it.exists()) it.readText() else "" }
                iv.setImageResource(if (f.isDirectory) R.drawable.ic_tree_folder_closed else ProjectTreeHelper.iconForFile(File(origName)))
                tn.text = origName
                tn.setTextColor(Color.parseColor("#E6EDF3"))
                tm.text = "From: $origPath"
                return v
            }
        }
        val dlg = AlertDialog.Builder(context).setTitle("Recycle Bin (${items.size})").setView(lv)
            .setNeutralButton("Empty Trash") { _, _ ->
                td.listFiles()?.forEach { it.deleteRecursively() }
                Toast.makeText(context, "Trash emptied", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null).create()

        lv.setOnItemClickListener { _, _, p, _ ->
            val f = items[p]
            val meta = File(td, "${f.name}.meta")
            val origPath = if (meta.exists()) meta.readText().trim() else ""
            AlertDialog.Builder(context).setTitle(f.name.substringAfter("__"))
                .setItems(arrayOf("Restore to Original Location", "Delete Permanently")) { _, w ->
                    if (w == 0 && origPath.isNotEmpty()) {
                        val dest = File(origPath)
                        dest.parentFile?.mkdirs()
                        val ok = f.renameTo(dest) || (f.copyRecursively(dest, overwrite = true) && f.deleteRecursively())
                        if (ok) { meta.delete(); dlg.dismiss(); onRestored(); Toast.makeText(context, "Restored!", Toast.LENGTH_SHORT).show() }
                    } else if (w == 1) {
                        f.deleteRecursively(); meta.delete(); dlg.dismiss(); showTrashDialog(context, onRestored)
                    }
                }.show()
        }
        dlg.show()
    }

    fun showLocalHistoryDialog(context: Context, db: EditorDatabase, filePath: String, onRestoreText: (String) -> Unit) {
        val snaps = db.getHistorySnapshots(filePath)
        if (snaps.isEmpty()) { Toast.makeText(context, "No saved snapshots for this file yet", Toast.LENGTH_SHORT).show(); return }
        val items = snaps.mapIndexed { idx, sn ->
            TreeActionItem(idx, "${ProjectTreeHelper.formatTime(sn.savedAt)} (${ProjectTreeHelper.formatSize(sn.sizeBytes)})", R.drawable.ic_history)
        }
        ProjectTreeHelper.showIconActionDialog(context, "Local History: ${File(filePath).name}", items) { idx ->
            val bytes = db.readHistorySnapshotContent(snaps[idx].id) ?: return@showIconActionDialog
            val text = String(bytes, Charsets.UTF_8)
            val tv = TextView(context).apply {
                this.text = text.take(8000); typeface = Typeface.MONOSPACE; textSize = 11.5f
                setTextColor(Color.parseColor("#E6EDF3")); setBackgroundColor(Color.parseColor("#0D1117")); setPadding(20, 20, 20, 20)
            }
            AlertDialog.Builder(context).setTitle("Snapshot Preview")
                .setView(ScrollView(context).apply { addView(tv) })
                .setPositiveButton("Restore This Version") { _, _ -> onRestoreText(text) }
                .setNegativeButton("Cancel", null).show()
        }
    }
}

object GrepSearchDialog {
    private val bg = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    fun show(context: Context, rootDir: File, onOpenAtLine: (file: File, lineZeroBased: Long) -> Unit) {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#0D1117")); setPadding(16, 16, 16, 16) }
        val top = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val etQuery = EditText(context).apply {
            hint = "Search text inside all files in ${rootDir.name}..."
            setTextColor(Color.parseColor("#E6EDF3")); setHintTextColor(Color.parseColor("#6E7681"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val cbCase = CheckBox(context).apply { text = "Aa"; setTextColor(Color.parseColor("#8B949E")) }
        val btnGo = Button(context).apply { text = "Grep" }
        top.addView(etQuery); top.addView(cbCase); top.addView(btnGo)

        val tvInfo = TextView(context).apply { text = "C++ Multi-file Grep ready"; textSize = 11.5f; setTextColor(Color.parseColor("#58A6FF")); setPadding(8, 8, 8, 8) }
        val lv = ListView(context).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 900) }
        box.addView(top); box.addView(tvInfo); box.addView(lv)

        val dlg = AlertDialog.Builder(context).setTitle("Project-Wide Grep").setView(box).setNegativeButton("Close", null).create()

        btnGo.setOnClickListener {
            val q = etQuery.text.toString().trim()
            if (q.isEmpty()) return@setOnClickListener
            tvInfo.text = "Searching in C++..."
            bg.execute {
                val raw = NativeEngine.grepFolder(rootDir.absolutePath, q, cbCase.isChecked, 200)
                val rows = raw.lines().filter { it.contains('\t') }.map {
                    val p = it.split('\t', limit = 3)
                    Triple(File(p[0]), p[1].toLongOrNull() ?: 1L, p.getOrElse(2) { "" })
                }
                ui.post {
                    tvInfo.text = "Found ${rows.size} matches in ${rootDir.name}"
                    lv.adapter = object : BaseAdapter() {
                        override fun getCount() = rows.size
                        override fun getItem(p: Int) = rows[p]
                        override fun getItemId(p: Int) = p.toLong()
                        override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
                            val v = cv ?: LayoutInflater.from(context).inflate(R.layout.item_tree_node, parent, false)
                            val iv = v.findViewById<ImageView>(R.id.ivTreeIcon)
                            val tn = v.findViewById<TextView>(R.id.tvNodeName)
                            val tm = v.findViewById<TextView>(R.id.tvNodeMeta)
                            val r = rows[p]
                            iv.setImageResource(ProjectTreeHelper.iconForFile(r.first))
                            tn.text = "${r.first.name}:${r.second}"
                            tn.setTextColor(Color.parseColor("#79C0FF"))
                            tm.text = r.third
                            return v
                        }
                    }
                    lv.setOnItemClickListener { _, _, p, _ -> dlg.dismiss(); onOpenAtLine(rows[p].first, (rows[p].second - 1L).coerceAtLeast(0L)) }
                }
            }
        }
        dlg.show()
    }
}

object DualSplitEditorHelper {
    fun showSecondFilePanel(context: Context, startDir: File, initialFile: File? = null) {
        fun openPanel(file: File) {
            if (file.length() > 512 * 1024) {
                Toast.makeText(context, "Secondary panel supports files <= 512KB", Toast.LENGTH_SHORT).show()
                return
            }
            val et = EditText(context).apply {
                setText(file.readText(Charsets.UTF_8))
                typeface = Typeface.MONOSPACE; textSize = 12.5f
                setTextColor(Color.parseColor("#E6EDF3")); setBackgroundColor(Color.parseColor("#0D1117"))
                setPadding(16, 16, 16, 16)
            }
            SyntaxHighlighter.applyToEditable(et.text, file.name)
            val scroll = ScrollView(context).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 780); addView(et) }
            AlertDialog.Builder(context)
                .setTitle("Split Reference: ${file.name}")
                .setView(scroll)
                .setPositiveButton("Save 2nd File") { _, _ ->
                    file.writeText(et.text.toString(), Charsets.UTF_8)
                    Toast.makeText(context, "Saved ${file.name} ✓", Toast.LENGTH_SHORT).show()
                }
                .setNeutralButton("Switch File") { _, _ -> FileBrowserDialog.show(context, file.parentFile ?: startDir) { openPanel(it) } }
                .setNegativeButton("Close", null).show()
        }
        if (initialFile != null) openPanel(initialFile)
        else FileBrowserDialog.show(context, startDir) { openPanel(it) }
    }
}

object RunnerConsoleHelper {
    @SuppressLint("SetJavaScriptEnabled")
    fun runFile(context: Context, file: File, currentCode: String) {
        val ext = file.extension.lowercase()
        val tvOut = TextView(context).apply {
            typeface = Typeface.MONOSPACE; textSize = 12f
            setTextColor(Color.parseColor("#7EE787")); setBackgroundColor(Color.parseColor("#090C10"))
            setPadding(20, 20, 20, 20); text = "Running ${file.name}...\n"
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#0D1117"))
            addView(ScrollView(context).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 650); addView(tvOut) })
        }

        if (ext == "js" || ext == "mjs") {
            val wv = WebView(context).apply {
                settings.javaScriptEnabled = true
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(cm: ConsoleMessage): Boolean {
                        tvOut.append("[${cm.messageLevel()}] ${cm.message()}\n")
                        return true
                    }
                }
            }
            wv.loadDataWithBaseURL(null, "<html><body><script>try{\n$currentCode\n}catch(e){console.error(e.toString());}</script></body></html>", "text/html", "UTF-8", null)
            AlertDialog.Builder(context).setTitle("JS Runner (V8): ${file.name}").setView(box).setNegativeButton("Close", null).show()
            return
        }

        val cmd = when (ext) {
            "py" -> "python3 \"${file.absolutePath}\""
            "php" -> "php \"${file.absolutePath}\""
            "sh" -> "sh \"${file.absolutePath}\""
            "c" -> "gcc \"${file.absolutePath}\" -o /data/local/tmp/z_run && /data/local/tmp/z_run"
            "cpp", "cc" -> "g++ \"${file.absolutePath}\" -o /data/local/tmp/z_run && /data/local/tmp/z_run"
            else -> "cat \"${file.absolutePath}\""
        }
        tvOut.text = "Command:\n$cmd\n\nAttempting local shell / Termux..."

        AlertDialog.Builder(context).setTitle("Runner: ${file.name}").setView(box)
            .setPositiveButton("Run in Termux") { _, _ ->
                try {
                    val i = Intent("com.termux.RUN_COMMAND").apply {
                        setClassName("com.termux", "com.termux.app.RunCommandService")
                        putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                        putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", "$cmd; read -p 'Press Enter...'"))
                        putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
                    }
                    context.startService(i)
                } catch (_: Exception) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("cmd", cmd))
                    Toast.makeText(context, "Command copied! Paste in Termux.", Toast.LENGTH_LONG).show()
                }
            }
            .setNeutralButton("Copy Cmd") { _, _ ->
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("cmd", cmd))
                Toast.makeText(context, "Copied!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null).show()

        Executors.newSingleThreadExecutor().execute {
            val out = try {
                val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
                p.inputStream.bufferedReader().readText()
            } catch (e: Exception) { "Shell blocked by Android sandbox (${e.message}). Tap 'Run in Termux' or 'Copy Cmd'!" }
            Handler(Looper.getMainLooper()).post { tvOut.append("\n$out") }
        }
    }
}
