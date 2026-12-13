package com.zihad.fileeditor.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.zihad.fileeditor.R

data class ToolItem(val id: Int, val title: String, val subtitle: String, val iconRes: Int, val isHeader: Boolean = false)

object ToolsMenuHelper {
    fun show(context: Context, isSplitPreview: Boolean, autoSaveEnabled: Boolean, onSelect: (Int) -> Unit) {
        val items = listOf(
            ToolItem(-6, "📘 প্রধান নির্দেশিকা ও গাইড", "", R.drawable.ic_info, true),
            ToolItem(29, "ব্যবহার নির্দেশিকা (বাংলা User Manual)", "অ্যাপের সব ফিচার বিস্তারিত নির্দেশিকা (.md)", R.drawable.ic_tree_doc),
            ToolItem(30, "Boilerplate Template Studio", "HTML5, PHP API, Python, C++, Kotlin", R.drawable.ic_tree_code),
            ToolItem(31, "Live Regex Playground", "Test regex patterns & highlights live", R.drawable.ic_search),
            ToolItem(32, "CSS Gradient & Shadow Builder", "Visual linear-gradient & box-shadow", R.drawable.ic_tree_css),
            ToolItem(33, "Hash / Base64 / Hex Converter", "SHA-256, Base64, URL & Hex encoder", R.drawable.ic_code),

            ToolItem(-1, "APPEARANCE & WORKSPACE", "", R.drawable.ic_tree_css, true),
            ToolItem(20, "Theme, Font & Zen Focus Mode", "Current: ${ThemeEngine.current.name} • ${ThemeEngine.currentFontName}", R.drawable.ic_tree_css),
            ToolItem(16, "Font Size +", "Increase editor text size", R.drawable.ic_edit),
            ToolItem(17, "Font Size -", "Decrease editor text size", R.drawable.ic_edit),
            ToolItem(18, "Instant Auto-Save", if (autoSaveEnabled) "ON (1.4s background)" else "OFF", R.drawable.ic_save),

            ToolItem(-2, "SEARCH & NAVIGATION", "", R.drawable.ic_search, true),
            ToolItem(21, "Project-Wide Grep (C++)", "Search text inside all project files", R.drawable.ic_search),
            ToolItem(24, "Symbol Outline (@Functions / Keys)", "Jump to classes, functions, JSON keys", R.drawable.ic_line),
            ToolItem(10, "Check Brackets {}, [], ()", "Find unclosed syntax errors in file", R.drawable.ic_search),

            ToolItem(-3, "LIVE PREVIEW & RUNNERS", "", R.drawable.ic_play, true),
            ToolItem(1, "Resizable Split Live Preview", if (isSplitPreview) "Currently ON (Drag bar to resize)" else "Currently OFF", R.drawable.ic_play),
            ToolItem(22, "Run Code / Termux Runner", "Execute JS (V8), PHP, Python, C++", R.drawable.ic_play),
            ToolItem(23, "Dual Split File Editor", "Open & edit a 2nd file alongside", R.drawable.ic_code),
            ToolItem(2, "GeoJSON Interactive Map", "Plot coordinates safely (5MB+)", R.drawable.ic_tree_html),

            ToolItem(-4, "CODE TOOLS & SAFETY", "", R.drawable.ic_code, true),
            ToolItem(4, "Multi-Lang Beautifier / Minify", "HTML, JSON, CSS, JS, PHP, SQL", R.drawable.ic_code),
            ToolItem(5, "Text Transformers", "Case / Base64 / URL / Trim", R.drawable.ic_edit),
            ToolItem(25, "Encoding & EOL (UTF / LF)", "Convert UTF-8/16, AXML, LF/CRLF", R.drawable.ic_tree_config),
            ToolItem(6, "C++ Sort Lines (A-Z)", "Sort file lines fast", R.drawable.ic_line),
            ToolItem(7, "C++ Remove Duplicates", "Strip duplicate lines", R.drawable.ic_tree_doc),
            ToolItem(14, "Code Snippets (SQLite)", "Insert or save snippets", R.drawable.ic_tree_code),
            ToolItem(15, "Visual Color Picker", "Pick #RRGGBB hex color", R.drawable.ic_tree_css),
            ToolItem(26, "Local History (Time Machine)", "Restore previous saved versions", R.drawable.ic_history),
            ToolItem(27, "Recycle Bin / Trash", "Restore or purge deleted files", R.drawable.ic_delete),

            ToolItem(-5, "FILES, DIFF & ARCHIVES", "", R.drawable.ic_folder, true),
            ToolItem(28, "APK / ZIP Explorer", "Browse & decode AXML inside archives", R.drawable.ic_tree_zip),
            ToolItem(11, "Visual Colored Diff", "Line-by-line + / - comparison", R.drawable.ic_tree_doc),
            ToolItem(8, "Hex + ASCII Viewer", "Inspect APK / SO / BIN bytes", R.drawable.ic_tree_code),
            ToolItem(9, "File Stats (C++)", "Bytes, lines & word count", R.drawable.ic_history),
            ToolItem(12, "Website Source Inspector", "Fetch HTML from any URL", R.drawable.ic_tree_html),
            ToolItem(13, "ZIP Backup Folder", "Export folder as .zip", R.drawable.ic_tree_zip),
            ToolItem(0, "Extension Manager (65+)", "Configure or add file extensions", R.drawable.ic_tree_config),
            ToolItem(3, "Open in Other App", "Launch external app chooser", R.drawable.ic_tools)
        )

        val lv = ListView(context)
        lv.adapter = object : BaseAdapter() {
            override fun getCount() = items.size
            override fun getItem(pos: Int) = items[pos]
            override fun getItemId(pos: Int) = items[pos].id.toLong()
            override fun isEnabled(pos: Int) = !items[pos].isHeader
            override fun getView(pos: Int, cv: View?, parent: ViewGroup): View {
                val item = items[pos]
                val d = context.resources.displayMetrics.density
                if (item.isHeader) {
                    return LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        setBackgroundColor(Color.parseColor("#11161D"))
                        setPadding((14 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (6 * d).toInt())
                        addView(ImageView(context).apply { setImageResource(item.iconRes); layoutParams = LinearLayout.LayoutParams((14 * d).toInt(), (14 * d).toInt()) })
                        addView(TextView(context).apply {
                            text = "  ${item.title}"; textSize = 11f; setTypeface(null, Typeface.BOLD)
                            setTextColor(Color.parseColor("#58A6FF")); letterSpacing = 0.06f
                        })
                    }
                }
                val v = LayoutInflater.from(context).inflate(R.layout.item_tree_node, parent, false)
                val outVal = TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outVal, true)
                v.foreground = ContextCompat.getDrawable(context, outVal.resourceId)
                val iv = v.findViewById<ImageView>(R.id.ivTreeIcon)
                val tn = v.findViewById<TextView>(R.id.tvNodeName)
                val tm = v.findViewById<TextView>(R.id.tvNodeMeta)
                iv.setImageResource(item.iconRes)
                tn.text = item.title; tn.setTextColor(Color.parseColor("#E6EDF3"))
                tm.text = item.subtitle; tm.setTextColor(Color.parseColor("#8B949E"))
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
                text = "Pro Tools & Features"; textSize = 15f; setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#F0F6FC")); setPadding((16 * d).toInt(), (2 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            lv.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (context.resources.displayMetrics.heightPixels * 0.70f).toInt())
            addView(lv)
        }
        sheet.setContentView(wrap)
        sheet.setOnShowListener { (wrap.parent as? View)?.setBackgroundColor(Color.TRANSPARENT) }
        lv.setOnItemClickListener { _, _, pos, _ -> if (!items[pos].isHeader) { sheet.dismiss(); onSelect(items[pos].id) } }
        sheet.show()
    }
}
