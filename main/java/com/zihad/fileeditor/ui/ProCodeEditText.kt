package com.zihad.fileeditor.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.text.Layout
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import androidx.appcompat.widget.AppCompatEditText

class ProCodeEditText(context: Context) : AppCompatEditText(context) {

    var isProgrammaticChange: Boolean = false
    var allowBringIntoView: Boolean = false
    private var lastUserEditMs: Long = 0L

    var errorLinesRelative: Set<Int> = emptySet()
    var errorLineOffsets: IntArray = IntArray(0)
    var showIndentGuides: Boolean = true
    var onSelectionActionNeeded: ((hasSel: Boolean) -> Unit)? = null
    var onHexColorTapped: ((hex: String, startOffset: Int, endOffset: Int) -> Unit)? = null

    private val visRect = Rect()
    private val linePaint = Paint()
    private val guidePaint = Paint().apply { strokeWidth = 1.5f }
    private val bracketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL_AND_STROKE; strokeWidth = 2f }
    private val swatchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val errorPaint = Paint().apply { color = Color.parseColor("#F85149"); style = Paint.Style.STROKE; strokeWidth = 3f }
    private val wavePath = Path()
    private val tmpRect = RectF()
    private val errVisSet = HashSet<Int>(16)
    private var lastDownTime = 0L

    companion object {
        private val scopeRegex = Regex("^\\s*(?:public|private|protected|internal|export|async|static|\\s)*\\b(?:class|interface|object|fun|function|def|struct)\\b\\s+[a-zA-Z0-9_]+")
        private fun isHex(c: Char): Boolean = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
        private fun parseHex(txt: CharSequence, hashIdx: Int, hexLen: Int): Int {
            var v = 0L
            for (k in 1..hexLen) {
                val c = txt[hashIdx + k]
                val d = when (c) {
                    in '0'..'9' -> c - '0'
                    in 'a'..'f' -> c - 'a' + 10
                    else -> c - 'A' + 10
                }
                v = (v shl 4) or d.toLong()
            }
            if (hexLen == 6) v = v or 0xFF000000L
            return v.toInt()
        }
    }

    fun markUserTypingNow() { lastUserEditMs = SystemClock.uptimeMillis() }

    override fun onTextChanged(text: CharSequence?, start: Int, lengthBefore: Int, lengthAfter: Int) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter)
        if (!isProgrammaticChange) lastUserEditMs = SystemClock.uptimeMillis()
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        invalidate()
        onSelectionActionNeeded?.invoke(selStart != selEnd && selStart >= 0 && selEnd >= 0)
    }

    override fun bringPointIntoView(offset: Int): Boolean {
        if (!allowBringIntoView && SystemClock.uptimeMillis() - lastUserEditMs > 300L) return false
        return super.bringPointIntoView(offset)
    }

    override fun requestRectangleOnScreen(rectangle: Rect?, immediate: Boolean): Boolean {
        if (!allowBringIntoView && SystemClock.uptimeMillis() - lastUserEditMs > 300L) return false
        return super.requestRectangleOnScreen(rectangle, immediate)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) lastDownTime = SystemClock.uptimeMillis()
        else if (event.action == MotionEvent.ACTION_UP && SystemClock.uptimeMillis() - lastDownTime < 220L) {
            val lay = layout; val txt = text
            if (lay != null && txt != null && onHexColorTapped != null) {
                val line = lay.getLineForVertical((event.y - totalPaddingTop).toInt().coerceAtLeast(0))
                val off = lay.getOffsetForHorizontal(line, (event.x - totalPaddingLeft).coerceAtLeast(0f))
                val hexMatch = findHexAtOffset(txt, off)
                if (hexMatch != null) {
                    performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    onHexColorTapped?.invoke(hexMatch.first, hexMatch.second, hexMatch.third)
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun findHexAtOffset(txt: CharSequence, off: Int): Triple<String, Int, Int>? {
        var i = (off - 9).coerceAtLeast(0)
        val endLim = (off + 2).coerceAtMost(txt.length)
        while (i < endLim) {
            if (txt[i] == '#') {
                var k = i + 1
                while (k < txt.length && k - i <= 9 && isHex(txt[k])) k++
                val hLen = k - i - 1
                if ((hLen == 6 || hLen == 8) && (k == txt.length || !txt[k].isLetterOrDigit()) && off in i..k) {
                    return Triple(txt.subSequence(i, k).toString(), i, k)
                }
            }
            i++
        }
        return null
    }

    override fun onDraw(canvas: Canvas) {
        val lay = layout
        val txt = text
        val th = ThemeEngine.current
        if (lay != null && txt != null && getLocalVisibleRect(visRect)) {
            val padL = totalPaddingLeft.toFloat()
            val padT = totalPaddingTop.toFloat()
            val firstVis = lay.getLineForVertical((visRect.top - totalPaddingTop).coerceAtLeast(0))
            val lastVis = lay.getLineForVertical((visRect.bottom - totalPaddingTop).coerceAtLeast(0))

            // 1. Active Line Highlight (O(1))
            val sel = selectionStart.coerceIn(0, txt.length)
            val curVisLine = lay.getLineForOffset(sel)
            linePaint.color = th.activeLineBg
            canvas.drawRect(visRect.left.toFloat(), padT + lay.getLineTop(curVisLine), visRect.right.toFloat(), padT + lay.getLineBottom(curVisLine), linePaint)

            // Pre-map error char offsets -> visual lines in O(errors) instead of O(N * visLines)!
            errVisSet.clear()
            if (errorLineOffsets.isNotEmpty()) {
                for (eOff in errorLineOffsets) {
                    if (eOff in 0..txt.length) errVisSet.add(lay.getLineForOffset(eOff))
                }
            }

            guidePaint.color = th.indentGuide
            val spaceW = paint.measureText("  ")

            for (vl in firstVis..lastVis) {
                val ls = lay.getLineStart(vl)
                val le = lay.getLineEnd(vl)
                val top = padT + lay.getLineTop(vl)
                val bot = padT + lay.getLineBottom(vl)

                if (showIndentGuides && spaceW > 2f) {
                    var spaces = 0; var idx = ls
                    while (idx < le && spaces < 24) {
                        val ch = txt[idx]
                        if (ch == ' ') spaces++ else if (ch == '\t') spaces += 2 else break
                        idx++
                    }
                    val levels = spaces / 2
                    for (lv in 1..levels) {
                        val gx = padL + lv * spaceW - spaceW * 0.5f
                        canvas.drawLine(gx, top, gx, bot, guidePaint)
                    }
                }

                // Zero-allocation inline #RRGGBB swatch scan
                if (le - ls <= 240) {
                    var idx = ls
                    while (idx < le) {
                        if (txt[idx] == '#') {
                            var k = idx + 1
                            while (k < le && k - idx <= 9 && isHex(txt[k])) k++
                            val hLen = k - idx - 1
                            if ((hLen == 6 || hLen == 8) && (k == le || !txt[k].isLetterOrDigit())) {
                                swatchPaint.color = parseHex(txt, idx, hLen)
                                val sx = padL + lay.getPrimaryHorizontal(idx)
                                val ex = padL + lay.getPrimaryHorizontal(k)
                                canvas.drawRect(sx, bot - 5f, ex, bot - 1f, swatchPaint)
                                canvas.drawCircle(sx - 5f, (top + bot) * 0.5f, 4.5f, swatchPaint)
                                idx = k; continue
                            }
                        }
                        idx++
                    }
                }

                // O(1) Error Squiggle
                if (vl in errVisSet) {
                    val ex = padL + lay.getLineRight(vl).coerceAtLeast(40f)
                    wavePath.reset(); var x = padL; var up = true
                    wavePath.moveTo(x, bot - 2f)
                    while (x < ex) { x += 8f; wavePath.lineTo(x.coerceAtMost(ex), if (up) bot - 6f else bot - 2f); up = !up }
                    canvas.drawPath(wavePath, errorPaint)
                }
            }

            // Matching Bracket Glow
            if (selectionStart == selectionEnd) {
                val match = CodeEditorHelper.findMatchingBracket(txt, sel)
                if (match >= 0) {
                    val anchor = if (sel < txt.length && txt[sel] in charArrayOf('{','}','(',')','[',']')) sel else (sel - 1).coerceAtLeast(0)
                    bracketPaint.color = th.bracketBg
                    drawCharBox(canvas, lay, padL, padT, anchor)
                    drawCharBox(canvas, lay, padL, padT, match)
                }
            }
        }
        super.onDraw(canvas)
    }

    private fun drawCharBox(canvas: Canvas, lay: Layout, padL: Float, padT: Float, pos: Int) {
        if (pos < 0 || pos >= (text?.length ?: 0)) return
        val line = lay.getLineForOffset(pos)
        val x1 = padL + lay.getPrimaryHorizontal(pos)
        val cw = paint.measureText(text, pos, pos + 1).coerceAtLeast(10f)
        tmpRect.set(x1 - 1f, padT + lay.getLineTop(line) + 1f, x1 + cw + 1f, padT + lay.getLineBottom(line) - 1f)
        canvas.drawRoundRect(tmpRect, 5f, 5f, bracketPaint)
    }

    // Zero-split fast backward scan (max 45 lines)
    fun findStickyScopeAtScroll(scrollY: Int): String {
        val lay = layout ?: return ""
        val txt = text ?: return ""
        val topLine = lay.getLineForVertical((scrollY - totalPaddingTop).coerceAtLeast(0))
        var pos = lay.getLineStart(topLine).coerceIn(0, txt.length)
        var checked = 0
        while (pos > 0 && checked < 45) {
            val prevNl = txt.lastIndexOf('\n', pos - 1)
            val ls = if (prevNl < 0) 0 else prevNl + 1
            val le = pos
            if (le - ls in 4..120) {
                val lineStr = txt.subSequence(ls, le).toString()
                val m = scopeRegex.find(lineStr)
                if (m != null) return m.value.trim().take(48)
            }
            pos = ls - 1
            checked++
        }
        return ""
    }
}
