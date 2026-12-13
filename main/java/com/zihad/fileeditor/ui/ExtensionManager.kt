package com.zihad.fileeditor.ui

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.*
import androidx.core.content.FileProvider
import com.zihad.fileeditor.R
import com.zihad.fileeditor.db.EditorDatabase
import java.io.File

enum class ExtAction(val code: String, val label: String) {
    CODE("CODE", "C++ Code Editor"),
    IMAGE("IMAGE", "Image Viewer"),
    VIDEO("VIDEO", "Video / Audio Player"),
    PDF("PDF", "PDF Viewer"),
    OFFICE("OFFICE", "Office / Docs Viewer"),
    HEX("HEX", "Hex Viewer (Binary)"),
    EXTERNAL("EXTERNAL", "Open in Other App")
}

object ExtensionManager {

    // 65+ Pre-configured Extensions
    private val defaultMap: LinkedHashMap<String, ExtAction> = linkedMapOf(
        // Web & Markup (17)
        "html" to ExtAction.CODE, "htm" to ExtAction.CODE, "xhtml" to ExtAction.CODE,
        "css" to ExtAction.CODE, "scss" to ExtAction.CODE, "sass" to ExtAction.CODE, "less" to ExtAction.CODE,
        "js" to ExtAction.CODE, "mjs" to ExtAction.CODE, "cjs" to ExtAction.CODE,
        "ts" to ExtAction.CODE, "tsx" to ExtAction.CODE, "jsx" to ExtAction.CODE,
        "vue" to ExtAction.CODE, "svelte" to ExtAction.CODE, "php" to ExtAction.CODE, "phtml" to ExtAction.CODE,
        // Data, Geo & Config (18)
        "xml" to ExtAction.CODE, "xsl" to ExtAction.CODE, "svg" to ExtAction.CODE,
        "json" to ExtAction.CODE, "geojson" to ExtAction.CODE, "topojson" to ExtAction.CODE, "json5" to ExtAction.CODE,
        "yaml" to ExtAction.CODE, "yml" to ExtAction.CODE, "toml" to ExtAction.CODE,
        "ini" to ExtAction.CODE, "cfg" to ExtAction.CODE, "conf" to ExtAction.CODE, "env" to ExtAction.CODE,
        "properties" to ExtAction.CODE, "htaccess" to ExtAction.CODE, "gitignore" to ExtAction.CODE, "sql" to ExtAction.CODE,
        // Programming & Text (22)
        "java" to ExtAction.CODE, "kt" to ExtAction.CODE, "kts" to ExtAction.CODE,
        "py" to ExtAction.CODE, "pyw" to ExtAction.CODE, "c" to ExtAction.CODE, "cpp" to ExtAction.CODE,
        "cc" to ExtAction.CODE, "h" to ExtAction.CODE, "hpp" to ExtAction.CODE, "cs" to ExtAction.CODE,
        "go" to ExtAction.CODE, "rs" to ExtAction.CODE, "rb" to ExtAction.CODE, "lua" to ExtAction.CODE,
        "dart" to ExtAction.CODE, "swift" to ExtAction.CODE, "sh" to ExtAction.CODE, "bash" to ExtAction.CODE,
        "gradle" to ExtAction.CODE, "md" to ExtAction.CODE, "txt" to ExtAction.CODE, "log" to ExtAction.CODE, "csv" to ExtAction.CODE,
        // Images (7)
        "png" to ExtAction.IMAGE, "jpg" to ExtAction.IMAGE, "jpeg" to ExtAction.IMAGE,
        "webp" to ExtAction.IMAGE, "gif" to ExtAction.IMAGE, "bmp" to ExtAction.IMAGE, "ico" to ExtAction.IMAGE,
        // Video & Audio (9)
        "mp4" to ExtAction.VIDEO, "mkv" to ExtAction.VIDEO, "avi" to ExtAction.VIDEO,
        "mov" to ExtAction.VIDEO, "webm" to ExtAction.VIDEO, "3gp" to ExtAction.VIDEO,
        "mp3" to ExtAction.VIDEO, "wav" to ExtAction.VIDEO, "m4a" to ExtAction.VIDEO,
        // PDF & Office Docs (9)
        "pdf" to ExtAction.PDF,
        "doc" to ExtAction.OFFICE, "docx" to ExtAction.OFFICE, "odt" to ExtAction.OFFICE, "rtf" to ExtAction.OFFICE,
        "xls" to ExtAction.OFFICE, "xlsx" to ExtAction.OFFICE, "xlsm" to ExtAction.OFFICE,
        "ppt" to ExtAction.OFFICE, "pptx" to ExtAction.OFFICE,
        // Binary / Archives (9)
        "apk" to ExtAction.HEX, "so" to ExtAction.HEX, "dex" to ExtAction.HEX, "bin" to ExtAction.HEX,
        "zip" to ExtAction.EXTERNAL, "rar" to ExtAction.EXTERNAL, "7z" to ExtAction.EXTERNAL,
        "tar" to ExtAction.EXTERNAL, "gz" to ExtAction.EXTERNAL
    )

    fun extractKey(file: File): String {
        val name = file.name.lowercase()
        if (name == ".htaccess") return "htaccess"
        if (name == ".gitignore") return "gitignore"
        if (name.startsWith(".env")) return "env"
        return file.extension.lowercase()
    }

    fun resolveAction(file: File, db: EditorDatabase): ExtAction {
        val key = extractKey(file)
        if (key.isEmpty()) return ExtAction.CODE
        val overrides = db.getAllExtensionOverrides()
        val ov = overrides[key]
        if (ov != null) {
            return ExtAction.values().firstOrNull { it.code == ov } ?: ExtAction.EXTERNAL
        }
        return defaultMap[key] ?: ExtAction.EXTERNAL
    }

    fun openInExternalApp(context: Context, file: File) {
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val ext = file.extension.lowercase()
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: when (ext) {
                "pdf" -> "application/pdf"
                "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                "xlsx", "xlsm" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                "geojson" -> "application/geo+json"
                "apk" -> "application/vnd.android.package-archive"
                else -> "*/*"
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Open ${file.name} with..."))
        } catch (e: Exception) {
            Toast.makeText(context, "No external app found (${e.message})", Toast.LENGTH_SHORT).show()
        }
    }

    fun showManagerDialog(context: Context, db: EditorDatabase) {
        val overrides = db.getAllExtensionOverrides()
        val merged = LinkedHashMap<String, ExtAction>(defaultMap)
        for ((k, v) in overrides) {
            merged[k] = ExtAction.values().firstOrNull { it.code == v } ?: ExtAction.EXTERNAL
        }

        val keys = merged.keys.toMutableList()
        val listView = ListView(context)

        fun refreshAdapter() {
            val curOverrides = db.getAllExtensionOverrides()
            for ((k, v) in curOverrides) {
                merged[k] = ExtAction.values().firstOrNull { it.code == v } ?: ExtAction.EXTERNAL
            }
            keys.clear()
            keys.addAll(merged.keys)

            listView.adapter = object : BaseAdapter() {
                override fun getCount(): Int = keys.size
                override fun getItem(pos: Int): Any = keys[pos]
                override fun getItemId(pos: Int): Long = pos.toLong()
                override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
                    val v = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_tree_node, parent, false)
                    val iv = v.findViewById<ImageView>(R.id.ivTreeIcon)
                    val tvName = v.findViewById<TextView>(R.id.tvNodeName)
                    val tvMeta = v.findViewById<TextView>(R.id.tvNodeMeta)
                    val ext = keys[pos]
                    val act = merged[ext] ?: ExtAction.EXTERNAL
                    iv.setImageResource(ProjectTreeHelper.iconForFile(File("dummy.$ext")))
                    tvName.text = ".$ext"
                    tvName.setTextColor(Color.parseColor("#E6EDF3"))
                    tvMeta.text = act.label
                    tvMeta.setTextColor(Color.parseColor("#58A6FF"))
                    return v
                }
            }
        }

        refreshAdapter()

        listView.setOnItemClickListener { _, _, pos, _ ->
            val ext = keys[pos]
            val actions = ExtAction.values()
            val labels = actions.map { it.label }.toTypedArray()
            AlertDialog.Builder(context)
                .setTitle("Action for .$ext")
                .setItems(labels) { _, which ->
                    db.setExtensionAction(ext, actions[which].code)
                    refreshAdapter()
                }.show()
        }

        AlertDialog.Builder(context)
            .setTitle("Extensions (${keys.size} Active)")
            .setView(listView)
            .setPositiveButton("+ Add Extension") { _, _ ->
                val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 10) }
                val etExt = EditText(context).apply { hint = "e.g. dart, xmls, geojson, psd" }
                box.addView(etExt)
                AlertDialog.Builder(context)
                    .setTitle("Add New Extension")
                    .setView(box)
                    .setPositiveButton("Choose Action") { _, _ ->
                        val ext = etExt.text.toString().trim().removePrefix(".").lowercase()
                        if (ext.isEmpty()) return@setPositiveButton
                        val actions = ExtAction.values()
                        AlertDialog.Builder(context)
                            .setTitle("Action for .$ext")
                            .setItems(actions.map { it.label }.toTypedArray()) { _, w ->
                                db.setExtensionAction(ext, actions[w].code)
                                showManagerDialog(context, db)
                            }.show()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .setNegativeButton("Close", null)
            .show()
    }
}
