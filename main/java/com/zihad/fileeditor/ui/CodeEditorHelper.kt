package com.zihad.fileeditor.ui

import android.annotation.SuppressLint
import android.text.Editable
import android.text.TextWatcher
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.widget.EditText
import android.widget.TextView

object CodeEditorHelper {

    private val voidTags = setOf("br", "hr", "img", "input", "meta", "link", "source")

    @SuppressLint("ClickableViewAccessibility")
    fun attachSmartTyping(
        editText: EditText,
        gutterView: TextView,
        getStartLineOneBased: () -> Long,
        getWordWrap: () -> Boolean = { false },
        getBookmarksOneBased: () -> Set<Long> = { emptySet() },
        getErrorLinesOneBased: () -> Set<Long> = { emptySet() },
        onGutterLineTapped: ((oneBasedLine: Long) -> Unit)? = null,
        onModified: () -> Unit
    ) {
        updateGutter(editText.text, gutterView, getStartLineOneBased(), editText, getWordWrap(), getBookmarksOneBased(), getErrorLinesOneBased())

        gutterView.setOnTouchListener { v, ev ->
            if (ev.action == MotionEvent.ACTION_UP && onGutterLineTapped != null) {
                val lay = gutterView.layout ?: return@setOnTouchListener false
                val visLine = lay.getLineForVertical((ev.y - gutterView.totalPaddingTop).toInt().coerceAtLeast(0))
                val lineTxt = gutterView.text.subSequence(lay.getLineStart(visLine), lay.getLineEnd(visLine)).toString()
                val num = lineTxt.filter { it.isDigit() }.toLongOrNull()
                if (num != null && num > 0L) {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onGutterLineTapped(num)
                    return@setOnTouchListener true
                }
            }
            ev.action == MotionEvent.ACTION_DOWN
        }

        editText.addTextChangedListener(object : TextWatcher {
            private var internal = false
            private var pendingInsertPos = -1
            private var pendingText = ""
            private var cursorShiftBack = 0
            private var deletedHadNl = false
            private var insertedHadNl = false

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                deletedHadNl = false
                if (s != null && count > 0) {
                    val end = (start + count).coerceAtMost(s.length)
                    for (i in start until end) if (s[i] == '\n') { deletedHadNl = true; break }
                }
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                pendingInsertPos = -1; pendingText = ""; cursorShiftBack = 0
                insertedHadNl = false
                if (s != null && count > 0) {
                    val end = (start + count).coerceAtMost(s.length)
                    for (i in start until end) if (s[i] == '\n') { insertedHadNl = true; break }
                }
                val prog = (editText as? ProCodeEditText)?.isProgrammaticChange == true
                if (internal || prog || s == null || count != 1 || start < 0 || start >= s.length) return

                val ch = s[start]; val posAfter = start + 1
                val nextCh = if (posAfter < s.length) s[posAfter] else '\u0000'
                when (ch) {
                    '\n' -> {
                        val prevStart = s.lastIndexOf('\n', start - 1).let { if (it < 0) 0 else it + 1 }
                        val indent = StringBuilder()
                        var i = prevStart
                        while (i < start && (s[i] == ' ' || s[i] == '\t') && indent.length < 32) { indent.append(s[i]); i++ }
                        if (prevStart < start && s[start - 1] == '{') indent.append("  ")
                        if (indent.isNotEmpty()) { pendingInsertPos = posAfter; pendingText = indent.toString() }
                    }
                    '{' -> if (nextCh != '}') { pendingInsertPos = posAfter; pendingText = "}"; cursorShiftBack = 1 }
                    '(' -> if (nextCh != ')') { pendingInsertPos = posAfter; pendingText = ")"; cursorShiftBack = 1 }
                    '[' -> if (nextCh != ']') { pendingInsertPos = posAfter; pendingText = "]"; cursorShiftBack = 1 }
                    '"' -> if (nextCh != '"' && !nextCh.isLetterOrDigit()) { pendingInsertPos = posAfter; pendingText = "\""; cursorShiftBack = 1 }
                    '>' -> {
                        val ltIdx = s.lastIndexOf('<', start - 1)
                        if (ltIdx >= 0 && start - ltIdx <= 120) {
                            val inside = s.subSequence(ltIdx + 1, start).toString().trim()
                            if (inside.isNotEmpty() && !inside.startsWith("/") && !inside.startsWith("!") && !inside.endsWith("/")) {
                                val sp = inside.indexOfFirst { it.isWhitespace() }
                                val tag = (if (sp > 0) inside.substring(0, sp) else inside).lowercase()
                                if (tag.isNotEmpty() && tag.all { it.isLetterOrDigit() } && tag !in voidTags) {
                                    val closeTag = "</$tag>"
                                    val after = s.subSequence(posAfter, minOf(s.length, posAfter + closeTag.length + 2)).toString()
                                    if (!after.startsWith(closeTag)) { pendingInsertPos = posAfter; pendingText = closeTag; cursorShiftBack = closeTag.length }
                                }
                            }
                        }
                    }
                }
            }

            override fun afterTextChanged(s: Editable?) {
                if (s == null) return
                val prog = (editText as? ProCodeEditText)?.isProgrammaticChange == true
                if (!internal && !prog && pendingInsertPos in 0..s.length && pendingText.isNotEmpty()) {
                    internal = true
                    val ins = pendingInsertPos; val txt = pendingText; val back = cursorShiftBack
                    pendingInsertPos = -1; pendingText = ""
                    try {
                        s.insert(ins, txt)
                        editText.setSelection((ins + txt.length - back).coerceIn(0, s.length))
                    } catch (_: Exception) {} finally { internal = false }
                }
                val wrap = getWordWrap()
                // O(0) skip: Only update gutter when newline count actually changed or word-wrap is ON!
                if (!prog && (deletedHadNl || insertedHadNl || wrap)) {
                    if (wrap) editText.post { updateGutter(s, gutterView, getStartLineOneBased(), editText, true, getBookmarksOneBased(), getErrorLinesOneBased()) }
                    else updateGutter(s, gutterView, getStartLineOneBased(), editText, false, getBookmarksOneBased(), getErrorLinesOneBased())
                }
                if (!internal && !prog) onModified()
            }
        })
    }

    fun updateGutter(
        text: CharSequence,
        gutterView: TextView,
        startLineOneBased: Long = 1L,
        editText: EditText? = null,
        wordWrap: Boolean = false,
        bookmarks: Set<Long> = emptySet(),
        errors: Set<Long> = emptySet()
    ) {
        val len = text.length
        val lineStarts = ArrayList<Int>(128)
        lineStarts.add(0)
        for (i in 0 until len) if (text[i] == '\n') lineStarts.add(i + 1)

        val lay = if (wordWrap) editText?.layout else null
        val sb = StringBuilder(lineStarts.size * 7)
        for (i in lineStarts.indices) {
            val ln = startLineOneBased + i
            if (ln in errors) sb.append('!') else if (ln in bookmarks) sb.append('★')
            sb.append(ln)
            if (i < lineStarts.size - 1) {
                if (lay != null) {
                    val vStart = lay.getLineForOffset(lineStarts[i].coerceAtMost(len))
                    val vNext = lay.getLineForOffset(lineStarts[i + 1].coerceAtMost(len))
                    val wraps = (vNext - vStart).coerceIn(1, 40)
                    for (w in 0 until wraps) sb.append('\n')
                } else sb.append('\n')
            }
        }
        gutterView.text = sb.toString()
    }

    fun insertAtCursor(editText: EditText, snippet: String) {
        val editable = editText.text ?: return
        (editText as? ProCodeEditText)?.markUserTypingNow()
        val s = editText.selectionStart.coerceIn(0, editable.length)
        val e = editText.selectionEnd.coerceIn(0, editable.length)
        editable.replace(minOf(s, e), maxOf(s, e), snippet)
    }

    fun findMatchingBracket(text: CharSequence, cursorPos: Int): Int {
        if (text.isEmpty()) return -1
        val idx = when {
            cursorPos < text.length && text[cursorPos] in charArrayOf('{', '}', '(', ')', '[', ']') -> cursorPos
            cursorPos > 0 && cursorPos - 1 < text.length && text[cursorPos - 1] in charArrayOf('{', '}', '(', ')', '[', ']') -> cursorPos - 1
            else -> return -1
        }
        val ch = text[idx]
        val (match, forward) = when (ch) {
            '{' -> '}' to true; '(' -> ')' to true; '[' -> ']' to true
            '}' -> '{' to false; ')' -> '(' to false; ']' -> '[' to false
            else -> return -1
        }
        var depth = 0
        if (forward) {
            for (i in idx until text.length) {
                if (text[i] == ch) depth++ else if (text[i] == match) { depth--; if (depth == 0) return i }
            }
        } else {
            for (i in idx downTo 0) {
                if (text[i] == ch) depth++ else if (text[i] == match) { depth--; if (depth == 0) return i }
            }
        }
        return -1
    }
}
