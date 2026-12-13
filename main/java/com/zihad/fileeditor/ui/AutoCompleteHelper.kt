package com.zihad.fileeditor.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.widget.ListPopupWindow
import java.util.concurrent.Executors

object AutoCompleteHelper {

    private val bg = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private val wordRegex = Regex("\\b[a-zA-Z_\$][a-zA-Z0-9_]{2,28}\\b")

    private val webTags = listOf("div", "span", "section", "header", "footer", "main", "nav", "article", "button", "input", "form", "label", "select", "option", "table", "thead", "tbody", "tr", "td", "th", "ul", "ol", "li", "img", "video", "audio", "canvas", "script", "style", "link", "meta", "iframe")
    private val cssProps = listOf("display", "flex-direction", "justify-content", "align-items", "background", "background-color", "color", "font-size", "font-weight", "padding", "margin", "border", "border-radius", "width", "height", "max-width", "position", "overflow", "transition", "transform", "box-shadow", "z-index")
    private val codeKws = listOf("function", "return", "const", "let", "var", "class", "interface", "import", "export", "async", "await", "try", "catch", "finally", "if", "else", "switch", "case", "for", "while", "foreach", "echo", "require_once", "include", "public", "private", "protected", "static", "override", "val", "fun", "object", "companion", "println", "def", "lambda", "document", "window", "console.log", "addEventListener", "querySelector", "\$_POST", "\$_GET", "\$_SESSION")

    fun attach(context: Context, editText: EditText, getFileName: () -> String) {
        val popup = ListPopupWindow(context).apply {
            anchorView = editText
            width = (230 * context.resources.displayMetrics.density).toInt()
            isModal = false
            inputMethodMode = ListPopupWindow.INPUT_METHOD_NEEDED
            setBackgroundDrawable(GradientDrawable().apply {
                setColor(Color.parseColor("#161B22"))
                setStroke(2, Color.parseColor("#30363D"))
                cornerRadius = 12f
            })
        }

        var currentItems: List<String> = emptyList()
        var wordStart = 0; var wordEnd = 0
        val cachedDocWords = java.util.concurrent.atomic.AtomicReference<List<String>>(emptyList())
        var lastScanMs = 0L
        var typingForward = false

        popup.setOnItemClickListener { _, _, pos, _ ->
            if (pos in currentItems.indices) {
                val chosen = currentItems[pos]
                val ed = editText.text
                if (ed != null && wordStart in 0..wordEnd && wordEnd <= ed.length) {
                    (editText as? ProCodeEditText)?.markUserTypingNow()
                    ed.replace(wordStart, wordEnd, chosen)
                }
            }
            popup.dismiss()
        }

        val showTask = Runnable {
            val s = editText.text ?: return@Runnable
            if (!typingForward || (editText as? ProCodeEditText)?.isProgrammaticChange == true) { popup.dismiss(); return@Runnable }
            val cur = editText.selectionStart
            if (cur <= 0 || cur > s.length) { popup.dismiss(); return@Runnable }
            var st = cur
            while (st > 0 && (s[st - 1].isLetterOrDigit() || s[st - 1] in charArrayOf('_', '-', '$', '.'))) st--
            val prefix = s.subSequence(st, cur).toString()
            if (prefix.length < 2) { popup.dismiss(); return@Runnable }

            val now = System.currentTimeMillis()
            if (now - lastScanMs > 2500L && s.length <= 20000) {
                lastScanMs = now
                val snap = s.toString()
                bg.execute {
                    val found = LinkedHashSet<String>(128)
                    for (m in wordRegex.findAll(snap)) {
                        found.add(m.value)
                        if (found.size >= 140) break
                    }
                    cachedDocWords.set(found.toList())
                }
            }

            val lowerPrefix = prefix.lowercase()
            val fname = getFileName().lowercase()
            val pool = LinkedHashSet<String>(64)
            if (fname.endsWith(".html") || fname.endsWith(".htm") || fname.endsWith(".php") || fname.endsWith(".xml")) pool.addAll(webTags)
            if (fname.endsWith(".css") || fname.endsWith(".scss") || fname.endsWith(".html")) pool.addAll(cssProps)
            pool.addAll(codeKws)
            pool.addAll(cachedDocWords.get())

            val filtered = pool.filter { it.lowercase().startsWith(lowerPrefix) && it != prefix }.take(6)
            if (filtered.isEmpty()) { popup.dismiss(); return@Runnable }

            wordStart = st; wordEnd = cur; currentItems = filtered
            val lay = editText.layout
            if (lay != null) {
                val line = lay.getLineForOffset(cur)
                val x = lay.getPrimaryHorizontal(cur).toInt().coerceIn(0, (editText.width - popup.width).coerceAtLeast(0))
                popup.horizontalOffset = x
                popup.verticalOffset = (lay.getLineBottom(line) - editText.height).coerceAtMost(0)
            }
            popup.setAdapter(object : ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, filtered) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val tv = super.getView(position, convertView, parent) as TextView
                    tv.textSize = 12.5f; tv.typeface = Typeface.MONOSPACE; tv.setTextColor(Color.parseColor("#E6EDF3"))
                    tv.setPadding(22, 12, 22, 12); return tv
                }
            })
            if (!popup.isShowing) try { popup.show() } catch (_: Exception) {}
        }

        editText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) { typingForward = (c == 1 && b == 0) }
            override fun afterTextChanged(s: Editable?) {
                ui.removeCallbacks(showTask)
                if (!typingForward || (editText as? ProCodeEditText)?.isProgrammaticChange == true) { popup.dismiss(); return }
                ui.postDelayed(showTask, 240L)
            }
        })
    }
}
