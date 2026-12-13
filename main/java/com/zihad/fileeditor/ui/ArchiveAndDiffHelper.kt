package com.zihad.fileeditor.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.zihad.fileeditor.NativeEngine
import com.zihad.fileeditor.R
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.zip.ZipFile

object ArchiveAndDiffHelper {

    private val bg = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    fun showArchiveExplorer(context: Context, archiveFile: File, onOpenExtracted: (File) -> Unit) {
        val listView = ListView(context)
        val searchEt = EditText(context).apply {
            hint = "Filter inside ${archiveFile.name}..."
            setTextColor(Color.parseColor("#E6EDF3"))
            setHintTextColor(Color.parseColor("#6E7681"))
            setPadding(24, 16, 24, 16)
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D1117"))
            addView(searchEt)
            addView(listView)
        }
        val dlg = AlertDialog.Builder(context)
            .setTitle("Archive: ${archiveFile.name}")
            .setView(box)
            .setNegativeButton("Close", null)
            .create()
        dlg.show()

        bg.execute {
            val allEntries = mutableListOf<Triple<String, Long, Long>>()
            try {
                ZipFile(archiveFile).use { zf ->
                    val en = zf.entries()
                    while (en.hasMoreElements() && allEntries.size < 3000) {
                        val ze = en.nextElement()
                        if (!ze.isDirectory) allEntries.add(Triple(ze.name, ze.size, ze.compressedSize))
                    }
                }
            } catch (e: Exception) {
                ui.post { dlg.dismiss(); Toast.makeText(context, "Archive error: ${e.message}", Toast.LENGTH_SHORT).show() }
                return@execute
            }

            fun bind(filter: String) {
                val fLow = filter.lowercase()
                val shown = if (fLow.isEmpty()) allEntries else allEntries.filter { it.first.lowercase().contains(fLow) }
                listView.adapter = object : BaseAdapter() {
                    override fun getCount() = shown.size
                    override fun getItem(p: Int) = shown[p]
                    override fun getItemId(p: Int) = p.toLong()
                    override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
                        val v = cv ?: LayoutInflater.from(context).inflate(R.layout.item_tree_node, parent, false)
                        val iv = v.findViewById<ImageView>(R.id.ivTreeIcon)
                        val tn = v.findViewById<TextView>(R.id.tvNodeName)
                        val tm = v.findViewById<TextView>(R.id.tvNodeMeta)
                        val item = shown[p]
                        iv.setImageResource(ProjectTreeHelper.iconForFile(File(item.first)))
                        tn.text = item.first
                        tn.setTextColor(Color.parseColor("#E6EDF3"))
                        tm.text = "${ProjectTreeHelper.formatSize(item.second)} (packed ${ProjectTreeHelper.formatSize(item.third)})"
                        return v
                    }
                }
                listView.setOnItemClickListener { _, _, p, _ ->
                    val entryName = shown[p].first
                    Toast.makeText(context, "Extracting $entryName...", Toast.LENGTH_SHORT).show()
                    bg.execute {
                        try {
                            val outDir = File(context.cacheDir, "archive_preview/${archiveFile.nameWithoutExtension}")
                            outDir.mkdirs()
                            ZipFile(archiveFile).use { zf ->
                                // Also extract resources.arsc if opening APK XML so AXML resolver works!
                                val arscEntry = zf.getEntry("resources.arsc")
                                val arscOut = File(outDir, "resources.arsc")
                                if (arscEntry != null && !arscOut.exists() && arscEntry.size < 24 * 1024 * 1024) {
                                    zf.getInputStream(arscEntry).use { ins -> FileOutputStream(arscOut).use { os -> ins.copyTo(os, 16384) } }
                                }
                                val target = File(outDir, entryName.replace('/', '_'))
                                val ze = zf.getEntry(entryName)
                                zf.getInputStream(ze).use { ins -> FileOutputStream(target).use { os -> ins.copyTo(os, 16384) } }
                                ui.post { dlg.dismiss(); onOpenExtracted(target) }
                            }
                        } catch (ex: Exception) {
                            ui.post { Toast.makeText(context, "Extract failed: ${ex.message}", Toast.LENGTH_SHORT).show() }
                        }
                    }
                }
            }

            ui.post {
                dlg.setTitle("${archiveFile.name} (${allEntries.size} files)")
                bind("")
                searchEt.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: android.text.Editable?) { bind(s?.toString()?.trim() ?: "") }
                })
            }
        }
    }

    fun showVisualDiffDialog(context: Context, pathA: String, pathB: String) {
        val tv = TextView(context).apply {
            text = "Computing C++ line diff..."
            typeface = Typeface.MONOSPACE; textSize = 11.5f
            setTextColor(Color.parseColor("#E6EDF3"))
            setBackgroundColor(Color.parseColor("#0D1117"))
            setPadding(20, 20, 20, 20)
        }
        val hs = HorizontalScrollView(context).apply { addView(tv) }
        val vs = ScrollView(context).apply { addView(hs) }
        val dlg = AlertDialog.Builder(context)
            .setTitle("Diff: ${File(pathA).name} vs ${File(pathB).name}")
            .setView(vs)
            .setNegativeButton("Close", null)
            .create()
        dlg.show()

        bg.execute {
            val raw = NativeEngine.computeVisualDiff(pathA, pathB)
            val ssb = SpannableStringBuilder()
            var added = 0; var removed = 0
            for (ln in raw.lines().take(2500)) {
                if (ln.isEmpty()) continue
                val marker = ln[0]; val body = ln.drop(1)
                val start = ssb.length
                when (marker) {
                    '+' -> {
                        added++
                        ssb.append("+ ").append(body).append('\n')
                        ssb.setSpan(BackgroundColorSpan(Color.parseColor("#442EA043")), start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        ssb.setSpan(ForegroundColorSpan(Color.parseColor("#7EE787")), start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    '-' -> {
                        removed++
                        ssb.append("- ").append(body).append('\n')
                        ssb.setSpan(BackgroundColorSpan(Color.parseColor("#44F85149")), start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        ssb.setSpan(ForegroundColorSpan(Color.parseColor("#FF7B72")), start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    else -> {
                        ssb.append("  ").append(body).append('\n')
                        ssb.setSpan(ForegroundColorSpan(Color.parseColor("#8B949E")), start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            }
            ui.post {
                dlg.setTitle("Diff (+$added / -$removed)")
                tv.text = if (ssb.isEmpty()) "Files are identical!" else ssb
            }
        }
    }

    fun showEncodingAndLineEndingDialog(
        context: Context,
        filePath: String,
        onReopenWithEnc: (encMode: Int) -> Unit,
        onConvertLineEnding: (toCrlf: Boolean) -> Unit,
        onSaveWithEnc: (encMode: Int) -> Unit
    ) {
        val isCr = NativeEngine.nativeIsCrlf()
        val items = listOf(
            TreeActionItem(0, "Reopen as UTF-8", R.drawable.ic_code),
            TreeActionItem(1, "Reopen as Binary AXML (Decode)", R.drawable.ic_tree_config),
            TreeActionItem(2, "Reopen as UTF-16LE/BE", R.drawable.ic_code),
            TreeActionItem(3, "Reopen as ISO-8859-1 (Latin1)", R.drawable.ic_code),
            TreeActionItem(4, "Convert Line Endings -> ${if (isCr) "LF (\\n Unix)" else "CRLF (\\r\\n Windows)"}", R.drawable.ic_line),
            TreeActionItem(5, "Save as UTF-8 (Standard)", R.drawable.ic_save),
            TreeActionItem(6, "Save as UTF-8 with BOM", R.drawable.ic_save),
            TreeActionItem(7, "Save as UTF-16LE", R.drawable.ic_save),
            TreeActionItem(8, "Save as UTF-16BE", R.drawable.ic_save)
        )
        ProjectTreeHelper.showIconActionDialog(context, "Encoding & EOL (${if (isCr) "CRLF" else "LF"})", items) { id ->
            when (id) {
                0 -> onReopenWithEnc(0)
                1 -> onReopenWithEnc(1)
                2 -> onReopenWithEnc(2)
                3 -> onReopenWithEnc(3)
                4 -> onConvertLineEnding(!isCr)
                5 -> onSaveWithEnc(0)
                6 -> onSaveWithEnc(1)
                7 -> onSaveWithEnc(2)
                8 -> onSaveWithEnc(3)
            }
        }
    }

    fun showBeautifierMenu(context: Context, onFormat: (langMode: Int, minify: Boolean) -> Unit) {
        val items = listOf(
            TreeActionItem(0, "Beautify HTML / XML", R.drawable.ic_tree_html),
            TreeActionItem(1, "Beautify JSON / GeoJSON", R.drawable.ic_tree_config),
            TreeActionItem(2, "Beautify CSS / SCSS", R.drawable.ic_tree_css),
            TreeActionItem(3, "Beautify JS / PHP / C++ / Java / Kt", R.drawable.ic_tree_code),
            TreeActionItem(4, "Beautify SQL Queries", R.drawable.ic_code),
            TreeActionItem(5, "Minify JSON (Compact)", R.drawable.ic_tree_config),
            TreeActionItem(6, "Minify HTML (Compact)", R.drawable.ic_tree_html),
            TreeActionItem(7, "Minify CSS (Compact)", R.drawable.ic_tree_css)
        )
        ProjectTreeHelper.showIconActionDialog(context, "Multi-Lang Beautifier / Minifier", items) { id ->
            when (id) {
                0 -> onFormat(1, false)
                1 -> onFormat(0, false)
                2 -> onFormat(2, false)
                3 -> onFormat(3, false)
                4 -> onFormat(4, false)
                5 -> onFormat(0, true)
                6 -> onFormat(1, true)
                7 -> onFormat(2, true)
            }
        }
    }
}
