package com.zihad.fileeditor.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.zihad.fileeditor.R

object CodeActionHelper {

    fun duplicateCurrentLine(et: EditText) {
        val ed = et.text ?: return
        val cur = et.selectionStart.coerceIn(0, ed.length)
        val ls = ed.lastIndexOf('\n', cur - 1).let { if (it < 0) 0 else it + 1 }
        val le = ed.indexOf('\n', cur).let { if (it < 0) ed.length else it }
        val line = ed.subSequence(ls, le).toString()
        (et as? ProCodeEditText)?.markUserTypingNow()
        ed.insert(le, "\n$line")
        et.setSelection((le + 1 + (cur - ls)).coerceIn(0, ed.length))
    }

    fun moveLine(et: EditText, up: Boolean) {
        val ed = et.text ?: return
        val cur = et.selectionStart.coerceIn(0, ed.length)
        val ls = ed.lastIndexOf('\n', cur - 1).let { if (it < 0) 0 else it + 1 }
        val le = ed.indexOf('\n', cur).let { if (it < 0) ed.length else it }
        val curLine = ed.subSequence(ls, le).toString()
        (et as? ProCodeEditText)?.markUserTypingNow()
        if (up) {
            if (ls == 0) return
            val prevStart = ed.lastIndexOf('\n', ls - 2).let { if (it < 0) 0 else it + 1 }
            val prevLine = ed.subSequence(prevStart, ls - 1).toString()
            ed.replace(prevStart, le, "$curLine\n$prevLine")
            et.setSelection((prevStart + (cur - ls)).coerceIn(0, ed.length))
        } else {
            if (le >= ed.length) return
            val nextEnd = ed.indexOf('\n', le + 1).let { if (it < 0) ed.length else it }
            val nextLine = ed.subSequence(le + 1, nextEnd).toString()
            ed.replace(ls, nextEnd, "$nextLine\n$curLine")
            et.setSelection((ls + nextLine.length + 1 + (cur - ls)).coerceIn(0, ed.length))
        }
    }

    fun toggleComment(et: EditText, fileName: String) {
        val ed = et.text ?: return
        val s = minOf(et.selectionStart, et.selectionEnd).coerceIn(0, ed.length)
        val e = maxOf(et.selectionStart, et.selectionEnd).coerceIn(0, ed.length)
        val ls = ed.lastIndexOf('\n', s - 1).let { if (it < 0) 0 else it + 1 }
        val le = ed.indexOf('\n', e).let { if (it < 0) ed.length else it }

        val lower = fileName.lowercase()
        val prefix = when {
            lower.endsWith(".py") || lower.endsWith(".sh") || lower.endsWith(".yml") || lower.endsWith(".yaml") || lower.endsWith(".conf") || lower.endsWith(".htaccess") -> "# "
            lower.endsWith(".sql") -> "-- "
            lower.endsWith(".html") || lower.endsWith(".htm") || lower.endsWith(".xml") || lower.endsWith(".svg") -> "<!-- "
            else -> "// "
        }
        val suffix = if (prefix == "<!-- ") " -->" else ""
        val block = ed.subSequence(ls, le).toString()
        val lines = block.split('\n')
        val allCommented = lines.all { it.trimStart().startsWith(prefix.trim()) || it.isBlank() }

        val transformed = lines.joinToString("\n") { ln ->
            if (ln.isBlank()) ln
            else if (allCommented) {
                var r = ln.replaceFirst(prefix, "").replaceFirst(prefix.trim(), "")
                if (suffix.isNotEmpty()) r = r.removeSuffix(suffix).removeSuffix(suffix.trim())
                r
            } else {
                "$prefix$ln$suffix"
            }
        }
        (et as? ProCodeEditText)?.markUserTypingNow()
        ed.replace(ls, le, transformed)
    }

    fun indentLines(et: EditText, outdent: Boolean) {
        val ed = et.text ?: return
        val s = minOf(et.selectionStart, et.selectionEnd).coerceIn(0, ed.length)
        val e = maxOf(et.selectionStart, et.selectionEnd).coerceIn(0, ed.length)
        val ls = ed.lastIndexOf('\n', s - 1).let { if (it < 0) 0 else it + 1 }
        val le = ed.indexOf('\n', e).let { if (it < 0) ed.length else it }
        val lines = ed.subSequence(ls, le).toString().split('\n')
        val out = lines.joinToString("\n") { ln ->
            if (outdent) {
                when { ln.startsWith("  ") -> ln.drop(2); ln.startsWith("\t") -> ln.drop(1); ln.startsWith(" ") -> ln.drop(1); else -> ln }
            } else "  $ln"
        }
        (et as? ProCodeEditText)?.markUserTypingNow()
        ed.replace(ls, le, out)
    }

    fun wrapSelectionWithTag(context: Context, et: EditText) {
        val ed = et.text ?: return
        val s = minOf(et.selectionStart, et.selectionEnd).coerceIn(0, ed.length)
        val e = maxOf(et.selectionStart, et.selectionEnd).coerceIn(0, ed.length)
        if (s == e) return
        val inp = EditText(context).apply { setText("div") }
        AlertDialog.Builder(context).setTitle("Wrap Selection With Tag").setView(inp)
            .setPositiveButton("Wrap") { _, _ ->
                val tag = inp.text.toString().trim().ifEmpty { "div" }
                val sel = ed.subSequence(s, e).toString()
                (et as? ProCodeEditText)?.markUserTypingNow()
                ed.replace(s, e, "<$tag>$sel</$tag>")
            }.setNegativeButton("Cancel", null).show()
    }

    fun buildSelectionBar(
        context: Context,
        et: ProCodeEditText,
        getFileName: () -> String,
        onCopy: () -> Unit,
        onCut: () -> Unit,
        onFindSelected: (String) -> Unit
    ): LinearLayout {
        val d = context.resources.displayMetrics.density
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding((8 * d).toInt(), (5 * d).toInt(), (8 * d).toInt(), (5 * d).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F0161B22"))
                setStroke((1 * d).toInt(), Color.parseColor("#58A6FF"))
                cornerRadius = 20f * d
            }
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = (10 * d).toInt()
            }
        }
        fun btn(lbl: String, act: () -> Unit) = TextView(context).apply {
            text = lbl; textSize = 11.5f; typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#E6EDF3"))
            setPadding((10 * d).toInt(), (4 * d).toInt(), (10 * d).toInt(), (4 * d).toInt())
            setOnClickListener { act() }
        }
        bar.addView(btn("Copy") { onCopy(); bar.visibility = View.GONE })
        bar.addView(btn("Cut") { onCut(); bar.visibility = View.GONE })
        bar.addView(btn("//") { toggleComment(et, getFileName()) })
        bar.addView(btn("Tab+") { indentLines(et, false) })
        bar.addView(btn("Tab-") { indentLines(et, true) })
        bar.addView(btn("<Tag>") { wrapSelectionWithTag(context, et) })
        bar.addView(btn("Find") {
            val s = minOf(et.selectionStart, et.selectionEnd).coerceAtLeast(0)
            val e = maxOf(et.selectionStart, et.selectionEnd).coerceAtLeast(0)
            val txt = et.text?.subSequence(s, e)?.toString()?.take(40) ?: ""
            if (txt.isNotEmpty()) onFindSelected(txt)
        })
        return bar
    }

    // Live Bracket & Quote Linter -> returns 0-based relative error line indices
    fun lintBuffer(text: CharSequence): Set<Int> {
        val err = HashSet<Int>()
        val stk = ArrayDeque<Pair<Char, Int>>()
        var line = 0
        var inStr: Char = '\u0000'
        var esc = false
        val len = minOf(text.length, 24000)
        for (i in 0 until len) {
            val c = text[i]
            if (c == '\n') {
                if (inStr == '"' || inStr == '\'') { err.add(line); inStr = '\u0000' }
                line++; esc = false; continue
            }
            if (esc) { esc = false; continue }
            if (c == '\\') { esc = true; continue }
            if (inStr != '\u0000') { if (c == inStr) inStr = '\u0000'; continue }
            if (c == '"' || c == '\'') { inStr = c; continue }
            if (c == '{' || c == '(' || c == '[') stk.addLast(c to line)
            else if (c == '}' || c == ')' || c == ']') {
                if (stk.isEmpty()) err.add(line)
                else {
                    val top = stk.last()
                    if ((c == '}' && top.first != '{') || (c == ')' && top.first != '(') || (c == ']' && top.first != '[')) {
                        err.add(top.second); err.add(line)
                    } else stk.removeLast()
                }
            }
        }
        for (unclosed in stk) err.add(unclosed.second)
        return err
    }

    // Code Folding Navigator & Collapse/Expand helper
    fun showCodeFoldingDialog(context: Context, et: EditText, startLineOneBased: Long) {
        val text = et.text?.toString() ?: return
        val lines = text.split('\n')
        data class Block(val startLn: Int, val endLn: Int, val header: String, val startOff: Int, val endOff: Int)
        val blocks = mutableListOf<Block>()
        val stk = ArrayDeque<Triple<Int, String, Int>>() // lineIdx, header, offset
        var off = 0
        for (i in lines.indices) {
            val ln = lines[i]
            val t = ln.trim()
            if (t.endsWith("{") && !t.startsWith("//") && !t.startsWith("#")) {
                stk.addLast(Triple(i, t.take(40), off))
            } else if (t.startsWith("}") && stk.isNotEmpty()) {
                val open = stk.removeLast()
                if (i - open.first >= 2) {
                    blocks.add(Block(open.first, i, open.second, open.third, off + ln.length))
                }
            }
            off += ln.length + 1
        }
        if (blocks.isEmpty()) {
            Toast.makeText(context, "No { ... } code blocks to fold in this view", Toast.LENGTH_SHORT).show()
            return
        }
        val items = blocks.mapIndexed { idx, b ->
            TreeActionItem(idx, "L${startLineOneBased + b.startLn}..${startLineOneBased + b.endLn}: ${b.header}", R.drawable.ic_code)
        }
        ProjectTreeHelper.showIconActionDialog(context, "Code Blocks / Folding (${blocks.size})", items) { idx ->
            val b = blocks[idx]
            AlertDialog.Builder(context)
                .setTitle("Block L${startLineOneBased + b.startLn}")
                .setItems(arrayOf("Jump to Block", "Fold Block to Single Line")) { _, w ->
                    if (w == 0) {
                        et.setSelection(b.startOff.coerceIn(0, et.length()))
                    } else {
                        val hiddenCount = b.endLn - b.startLn - 1
                        val firstLine = lines[b.startLn]
                        (et as? ProCodeEditText)?.markUserTypingNow()
                        et.text?.replace(b.startOff, b.endOff.coerceAtMost(et.length()), "$firstLine /* ... folded $hiddenCount lines ... */ }")
                    }
                }.show()
        }
    }
}
