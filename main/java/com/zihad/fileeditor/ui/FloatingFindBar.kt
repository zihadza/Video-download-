package com.zihad.fileeditor.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.zihad.fileeditor.NativeEngine
import java.util.regex.Pattern

class FloatingFindBar(
    private val context: Context,
    private val editText: ProCodeEditText,
    private val scrollView: ScrollView,
    private val onGlobalNext: (query: String, caseSensitive: Boolean) -> Unit,
    private val onGlobalReplaceAll: (query: String, rep: String) -> Unit
) {
    val root: LinearLayout
    private val etFind: EditText
    private val etReplace: EditText
    private val replaceRow: LinearLayout
    private val tvCount: TextView
    private var caseSensitive = false
    private var useRegex = false
    private var wholeWord = false

    private val matches = ArrayList<IntRange>()
    private var curMatchIdx = -1

    init {
        val d = context.resources.displayMetrics.density
        root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F0161B22"))
                setStroke((1 * d).toInt(), Color.parseColor("#388BFD"))
                cornerRadius = 10f * d
            }
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
                setMargins((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), 0)
            }
        }

        val row1 = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        etFind = EditText(context).apply {
            hint = "Find in code..."
            textSize = 12.5f
            setTextColor(Color.parseColor("#E6EDF3"))
            setHintTextColor(Color.parseColor("#6E7681"))
            setBackgroundColor(Color.parseColor("#0D1117"))
            setPadding((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt())
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvCount = TextView(context).apply {
            text = "0/0"; textSize = 11f; typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#8B949E"))
            setPadding((6 * d).toInt(), 0, (6 * d).toInt(), 0)
        }

        fun mkBtn(lbl: String, onClick: (TextView) -> Unit): TextView = TextView(context).apply {
            text = lbl; textSize = 11.5f; typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#E6EDF3"))
            setBackgroundColor(Color.parseColor("#21262D"))
            setPadding((8 * d).toInt(), (5 * d).toInt(), (8 * d).toInt(), (5 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = (4 * d).toInt() }
            setOnClickListener { onClick(this) }
        }

        val btnPrev = mkBtn("▲") { stepMatch(-1) }
        val btnNext = mkBtn("▼") { stepMatch(1) }
        val btnRepToggle = mkBtn("⇄") { replaceRow.visibility = if (replaceRow.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        val btnClose = mkBtn("✕") { hide() }

        row1.addView(etFind); row1.addView(tvCount); row1.addView(btnPrev); row1.addView(btnNext); row1.addView(btnRepToggle); row1.addView(btnClose)

        val rowOpts = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, (4 * d).toInt(), 0, 0) }
        fun styleToggle(tv: TextView, on: Boolean) {
            tv.setTextColor(Color.parseColor(if (on) "#58A6FF" else "#8B949E"))
            tv.setBackgroundColor(Color.parseColor(if (on) "#1F3A5F" else "#21262D"))
        }
        val btnCase = mkBtn("Aa") { v -> caseSensitive = !caseSensitive; styleToggle(v, caseSensitive); refreshMatches() }
        val btnRegex = mkBtn(".*") { v -> useRegex = !useRegex; styleToggle(v, useRegex); refreshMatches() }
        val btnWord = mkBtn("\\b") { v -> wholeWord = !wholeWord; styleToggle(v, wholeWord); refreshMatches() }
        val btnFileNext = mkBtn("File Next ▸") {
            val q = etFind.text.toString(); if (q.isNotEmpty()) onGlobalNext(q, caseSensitive)
        }
        rowOpts.addView(btnCase); rowOpts.addView(btnRegex); rowOpts.addView(btnWord); rowOpts.addView(btnFileNext)

        replaceRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE; setPadding(0, (4 * d).toInt(), 0, 0)
        }
        etReplace = EditText(context).apply {
            hint = "Replace with..."
            textSize = 12.5f
            setTextColor(Color.parseColor("#E6EDF3"))
            setHintTextColor(Color.parseColor("#6E7681"))
            setBackgroundColor(Color.parseColor("#0D1117"))
            setPadding((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt())
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnRepOne = mkBtn("Rep") { replaceCurrent() }
        val btnRepAll = mkBtn("All") {
            val q = etFind.text.toString()
            if (q.isNotEmpty()) onGlobalReplaceAll(q, etReplace.text.toString())
        }
        replaceRow.addView(etReplace); replaceRow.addView(btnRepOne); replaceRow.addView(btnRepAll)

        root.addView(row1); root.addView(rowOpts); root.addView(replaceRow)

        etFind.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { refreshMatches() }
        })
    }

    fun show(initialQuery: String = "") {
        if (initialQuery.isNotEmpty()) etFind.setText(initialQuery)
        root.visibility = View.VISIBLE
        root.alpha = 0f; root.translationY = -40f
        root.animate().alpha(1f).translationY(0f).setDuration(180L).start()
        etFind.requestFocus()
        refreshMatches()
    }

    fun hide() {
        clearHighlights()
        root.animate().alpha(0f).translationY(-30f).setDuration(150L).withEndAction { root.visibility = View.GONE }.start()
    }

    private fun clearHighlights() {
        val ed = editText.text ?: return
        val spans = ed.getSpans(0, ed.length, BackgroundColorSpan::class.java)
        for (sp in spans) ed.removeSpan(sp)
    }

    fun refreshMatches() {
        clearHighlights()
        matches.clear()
        curMatchIdx = -1
        val q = etFind.text.toString()
        val ed = editText.text
        if (q.isEmpty() || ed == null || ed.isEmpty()) { tvCount.text = "0/0"; return }

        try {
            val patternStr = when {
                useRegex && wholeWord -> "\\b(?:$q)\\b"
                useRegex -> q
                wholeWord -> "\\b${Pattern.quote(q)}\\b"
                else -> Pattern.quote(q)
            }
            val flags = if (caseSensitive) 0 else Pattern.CASE_INSENSITIVE
            val m = Pattern.compile(patternStr, flags).matcher(ed)
            while (m.find() && matches.size < 400) {
                if (m.start() < m.end()) {
                    matches.add(m.start() until m.end())
                    ed.setSpan(BackgroundColorSpan(Color.parseColor("#66E3B341")), m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        } catch (_: Exception) {
            tvCount.text = "Err"
            return
        }
        if (matches.isNotEmpty()) {
            curMatchIdx = 0
            highlightAndScrollCurrent()
        } else {
            tvCount.text = "0/0"
        }
    }

    private fun stepMatch(delta: Int) {
        if (matches.isEmpty()) {
            val q = etFind.text.toString()
            if (q.isNotEmpty() && delta > 0) onGlobalNext(q, caseSensitive)
            return
        }
        curMatchIdx = ((curMatchIdx + delta) % matches.size + matches.size) % matches.size
        highlightAndScrollCurrent()
    }

    private fun highlightAndScrollCurrent() {
        val ed = editText.text ?: return
        if (curMatchIdx !in matches.indices) return
        val r = matches[curMatchIdx]
        tvCount.text = "${curMatchIdx + 1}/${matches.size}"
        if (r.last + 1 <= ed.length) {
            ed.setSpan(BackgroundColorSpan(Color.parseColor("#CCFF7B72")), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val lay = editText.layout ?: return
            val line = lay.getLineForOffset(r.first)
            val y = (lay.getLineTop(line) - scrollView.height / 3).coerceAtLeast(0)
            scrollView.smoothScrollTo(0, y)
        }
    }

    private fun replaceCurrent() {
        val ed = editText.text ?: return
        if (curMatchIdx !in matches.indices) return
        val r = matches[curMatchIdx]
        val rep = etReplace.text.toString()
        if (r.last + 1 <= ed.length) {
            editText.markUserTypingNow()
            ed.replace(r.first, r.last + 1, rep)
            refreshMatches()
        }
    }
}
