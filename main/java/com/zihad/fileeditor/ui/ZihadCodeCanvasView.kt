package com.zihad.fileeditor.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.OverScroller
import com.zihad.fileeditor.NativeEngine
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class ZihadCodeCanvasView(context: Context) : View(context) {

    var fontSizeSp: Float = 13.5f
    var wordWrap: Boolean = false
    var showIndentGuides: Boolean = true
    var isReadOnlyLocked: Boolean = false
    var smartTypingEnabled: Boolean = true

    var totalLines: Long = 1L
        private set
    var cursorLine: Long = 0L
        private set
    var cursorCol: Int = 0
        private set

    private var selAnchorLine: Long = 0L
    private var selAnchorCol: Int = 0
    private var hasSel: Boolean = false

    private var currentFileName: String = "file.txt"
    private var langMode: Int = 5
    private var bookmarks: Set<Long> = emptySet()
    private var errorLines: Set<Long> = emptySet()

    // Find highlights
    private var findQuery: String = ""
    private var findCaseSensitive: Boolean = false
    private var findUseRegex: Boolean = false
    private var findPattern: Pattern? = null

    // Callbacks
    var onModified: (() -> Unit)? = null
    var onCursorMoved: ((lineOneBased: Long, colOneBased: Int, selChars: Int) -> Unit)? = null
    var onSelectionChanged: ((hasSelection: Boolean) -> Unit)? = null
    var onGutterTapped: ((oneBasedLine: Long) -> Unit)? = null
    var onHexColorTapped: ((hex: String, line: Long, startCol: Int, endCol: Int) -> Unit)? = null
    var onFontSizeChanged: ((newSp: Float) -> Unit)? = null
    var onViewportChanged: ((firstLineZeroBased: Long, stickyScope: String) -> Unit)? = null
    var onWordPrefixChanged: ((prefix: String, screenX: Float, screenY: Float) -> Unit)? = null
    private var magnifier: android.widget.Magnifier? = null

    // Viewport Cache
    private var cacheStartLine: Long = -1L
    private var cachedLines: Array<String> = emptyArray()
    private var cachedTokens: IntArray = IntArray(0)
    private var lineTokenBuckets: Array<ArrayList<Int>> = emptyArray()

    // Word Wrap Row Model
    private data class WrapRow(val logicalLine: Long, val text: String, val startCol: Int, val endCol: Int, val isFirst: Boolean)
    private var wrapRows: List<WrapRow> = emptyList()
    private var maxLinePx: Float = 1200f

    // Scroll & Gestures
    private val scroller = OverScroller(context)
    private var scrollXPos: Int = 0
    private var scrollYPos: Int = 0
    private var draggingFastThumb = false
    private var draggingHandle = 0 // 0=none, 1=start, 2=end
    private var cursorVisible = true
    private val uiHandler = Handler(Looper.getMainLooper())
    private val blinkRunnable = object : Runnable {
        override fun run() {
            cursorVisible = !cursorVisible
            postInvalidateOnAnimation()
            uiHandler.postDelayed(this, 530L)
        }
    }

    // Paints
    private val density = resources.displayMetrics.density
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val gutterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE; textAlign = Paint.Align.RIGHT }
    private val bgPaint = Paint()
    private val linePaint = Paint()
    private val selPaint = Paint().apply { color = Color.parseColor("#55388BFD") }
    private val findPaint = Paint().apply { color = Color.parseColor("#66E3B341") }
    private val guidePaint = Paint().apply { strokeWidth = 1.5f }
    private val cursorPaint = Paint().apply { strokeWidth = 2.2f * density; color = Color.parseColor("#58A6FF") }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#58A6FF") }
    private val bracketPaint = Paint().apply { style = Paint.Style.FILL }
    private val swatchPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val errPaint = Paint().apply { color = Color.parseColor("#F85149"); style = Paint.Style.STROKE; strokeWidth = 2.5f }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#AA58A6FF") }
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E61F6FEB") }
    private val bubbleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.MONOSPACE; textSize = 11.5f * density }
    private val wavePath = Path()
    private val tmpRect = RectF()

    private var lineHeightPx: Float = 44f
    private var textBaselineOffset: Float = 32f
    private var gutterWidthPx: Float = 110f

    // IME composing state
    private var composingLine: Long = -1L
    private var composingStartCol: Int = 0
    private var composingEndCol: Int = 0

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            if (!scroller.isFinished) scroller.abortAnimation()
            return true
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (draggingFastThumb || draggingHandle != 0) return false
            scrollByClamped(dx.toInt(), dy.toInt())
            return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (draggingFastThumb || draggingHandle != 0) return false
            val maxY = maxScrollY()
            val maxX = maxScrollX()
            scroller.fling(scrollXPos, scrollYPos, (-vx).toInt(), (-vy).toInt(), 0, maxX, 0, maxY)
            postInvalidateOnAnimation()
            return true
        }
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            handleSingleTap(e.x, e.y)
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            handleDoubleTap(e.x, e.y)
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            handleDoubleTap(e.x, e.y)
        }
    })

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val next = (fontSizeSp * detector.scaleFactor).coerceIn(9f, 26f)
            if (abs(next - fontSizeSp) > 0.15f) {
                updateFontSize(next)
                onFontSizeChanged?.invoke(next)
            }
            return true
        }
    })

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        updateMetrics()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        uiHandler.removeCallbacks(blinkRunnable)
        uiHandler.postDelayed(blinkRunnable, 530L)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        uiHandler.removeCallbacks(blinkRunnable)
    }

    fun updateTheme() {
        textPaint.typeface = ThemeEngine.currentTypeface
        gutterPaint.typeface = ThemeEngine.currentTypeface
        updateMetrics()
        invalidate()
    }

    fun updateFontSize(sp: Float) {
        fontSizeSp = sp.coerceIn(9f, 26f)
        updateMetrics()
        invalidateCache()
        invalidate()
    }

    fun setWordWrapEnabled(wrap: Boolean) {
        wordWrap = wrap
        if (wrap) scrollXPos = 0
        invalidateCache()
        invalidate()
    }

    fun setBookmarksAndErrors(marks: Set<Long>, errs: Set<Long>) {
        bookmarks = marks; errorLines = errs; invalidate()
    }

    private fun updateMetrics() {
        val px = fontSizeSp * resources.displayMetrics.scaledDensity
        textPaint.textSize = px
        gutterPaint.textSize = (px * 0.86f).coerceAtLeast(9.5f * density)
        val fm = textPaint.fontMetrics
        lineHeightPx = (fm.descent - fm.ascent) * 1.28f
        textBaselineOffset = -fm.ascent + lineHeightPx * 0.12f
        val digits = max(3, totalLines.toString().length + 1)
        gutterWidthPx = gutterPaint.measureText("8".repeat(digits)) + 20f * density
    }

    fun openDocument(fileName: String, initialLine: Long = 0L) {
        currentFileName = fileName
        langMode = detectLangMode(fileName)
        totalLines = NativeEngine.nativeGetLineCount().coerceAtLeast(1L)
        cursorLine = initialLine.coerceIn(0L, totalLines - 1L)
        cursorCol = 0; hasSel = false; composingLine = -1L
        scrollXPos = 0
        updateMetrics()
        invalidateCache()
        scrollToLine(cursorLine)
        notifyCursor()
    }

    fun refreshFromEngine(keepScroll: Boolean = true) {
        totalLines = NativeEngine.nativeGetLineCount().coerceAtLeast(1L)
        cursorLine = cursorLine.coerceIn(0L, totalLines - 1L)
        composingLine = -1L
        updateMetrics()
        invalidateCache()
        if (!keepScroll) scrollToLine(cursorLine)
        invalidate()
        notifyCursor()
    }

    fun scrollToLine(lineZeroBased: Long) {
        val ln = lineZeroBased.coerceIn(0L, max(0L, totalLines - 1L))
        cursorLine = ln; cursorCol = 0; hasSel = false
        val targetY = (ln * lineHeightPx - height * 0.25f).toInt().coerceIn(0, maxScrollY())
        scrollYPos = targetY
        invalidateCache()
        invalidate()
        notifyCursor()
    }

    fun setFindState(query: String, caseSensitive: Boolean, useRegex: Boolean) {
        findQuery = query; findCaseSensitive = caseSensitive; findUseRegex = useRegex
        findPattern = if (query.isEmpty()) null else try {
            val pat = if (useRegex) query else Pattern.quote(query)
            Pattern.compile(pat, if (caseSensitive) 0 else Pattern.CASE_INSENSITIVE)
        } catch (_: Exception) { null }
        invalidate()
    }

    private fun detectLangMode(fn: String): Int {
        val l = fn.lowercase()
        return when {
            l.endsWith(".html") || l.endsWith(".htm") || l.endsWith(".xml") || l.endsWith(".svg") || l.endsWith(".php") || l.endsWith(".phtml") -> 1
            l.endsWith(".css") || l.endsWith(".scss") || l.endsWith(".sass") || l.endsWith(".less") -> 2
            l.endsWith(".json") || l.endsWith(".geojson") || l.endsWith(".topojson") || l.endsWith(".json5") -> 3
            l.endsWith(".md") || l.endsWith(".markdown") -> 4
            l.endsWith(".txt") || l.endsWith(".log") -> 0
            else -> 5
        }
    }

    fun invalidateCache() {
        cacheStartLine = -1L
        cachedLines = emptyArray()
        wrapRows = emptyList()
    }

    private fun ensureViewportCache(firstVisLine: Long, visLineCount: Int) {
        val needEnd = min(totalLines, firstVisLine + visLineCount + 12L)
        if (cacheStartLine >= 0 && firstVisLine >= cacheStartLine && needEnd <= cacheStartLine + cachedLines.size) {
            if (!wordWrap || wrapRows.isNotEmpty()) return
        }
        val fetchStart = max(0L, firstVisLine - 24L)
        val fetchCount = min(140L, totalLines - fetchStart)
        cachedLines = NativeEngine.getViewportLines(fetchStart, fetchCount)
        cachedTokens = NativeEngine.nativeTokenizeViewport(fetchStart, cachedLines.size.toLong(), langMode)
        cacheStartLine = fetchStart

        val buckets = Array(cachedLines.size) { ArrayList<Int>(16) }
        var k = 0
        while (k + 3 < cachedTokens.size) {
            val r = cachedTokens[k]
            if (r in buckets.indices) {
                buckets[r].add(cachedTokens[k + 1])
                buckets[r].add(cachedTokens[k + 2])
                buckets[r].add(cachedTokens[k + 3])
            }
            k += 4
        }
        lineTokenBuckets = buckets

        var widest = 800f
        for (ln in cachedLines) {
            val w = textPaint.measureText(ln)
            if (w > widest) widest = w
        }
        maxLinePx = widest + 120f * density

        if (wordWrap && width > gutterWidthPx + 40) {
            val avail = (width - gutterWidthPx - 24f * density).coerceAtLeast(120f)
            val rows = ArrayList<WrapRow>(cachedLines.size * 2)
            for (i in cachedLines.indices) {
                val ln = cachedLines[i]
                val logical = fetchStart + i
                if (ln.isEmpty()) {
                    rows.add(WrapRow(logical, "", 0, 0, true))
                } else {
                    var start = 0; var first = true
                    while (start < ln.length) {
                        val cnt = textPaint.breakText(ln, start, ln.length, true, avail, null).coerceAtLeast(1)
                        rows.add(WrapRow(logical, ln.substring(start, start + cnt), start, start + cnt, first))
                        start += cnt; first = false
                    }
                }
            }
            wrapRows = rows
        } else {
            wrapRows = emptyList()
        }
    }

    private fun getCachedLine(line: Long): String {
        if (cacheStartLine >= 0 && line >= cacheStartLine && line < cacheStartLine + cachedLines.size) {
            return cachedLines[(line - cacheStartLine).toInt()]
        }
        return NativeEngine.getLineText(line)
    }

    private fun maxScrollY(): Int {
        val totalVisual = if (wordWrap && wrapRows.isNotEmpty()) max(totalLines, wrapRows.size.toLong()) else totalLines
        return ((totalVisual * lineHeightPx) - height * 0.6f).toInt().coerceAtLeast(0)
    }

    private fun maxScrollX(): Int = if (wordWrap) 0 else (maxLinePx - (width - gutterWidthPx)).toInt().coerceAtLeast(0)

    private fun scrollByClamped(dx: Int, dy: Int) {
        scrollXPos = if (wordWrap) 0 else (scrollXPos + dx).coerceIn(0, maxScrollX())
        scrollYPos = (scrollYPos + dy).coerceIn(0, maxScrollY())
        invalidate()
        val firstLn = (scrollYPos / lineHeightPx).toLong().coerceIn(0L, max(0L, totalLines - 1L))
        onViewportChanged?.invoke(firstLn, findStickyScope(firstLn))
    }

    private fun findStickyScope(topLine: Long): String {
        if (cacheStartLine < 0) return ""
        val maxLook = min(40L, topLine - cacheStartLine)
        for (d in 0..maxLook) {
            val idx = ((topLine - d) - cacheStartLine).toInt()
            if (idx in cachedLines.indices) {
                val t = cachedLines[idx].trim()
                if (t.startsWith("class ") || t.startsWith("fun ") || t.startsWith("function ") || t.startsWith("def ") || t.startsWith("interface ")) {
                    return t.take(48)
                }
            }
        }
        return ""
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollXPos = if (wordWrap) 0 else scroller.currX.coerceIn(0, maxScrollX())
            scrollYPos = scroller.currY.coerceIn(0, maxScrollY())
            postInvalidateOnAnimation()
        }
    }

    private fun tokenColor(type: Int): Int {
        val th = ThemeEngine.current
        return when (type) {
            1 -> th.kw; 2 -> th.str; 3 -> th.num; 4 -> th.comment
            5 -> th.tag; 6 -> th.attr; 7 -> th.css; 8 -> th.variable
            9 -> th.key; 10 -> th.heading
            11 -> Color.parseColor("#FFD700")
            12 -> Color.parseColor("#DA70D6")
            13 -> Color.parseColor("#179FFF")
            else -> th.text
        }
    }

    override fun onDraw(canvas: Canvas) {
        val th = ThemeEngine.current
        bgPaint.color = th.bg
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val visCount = (height / lineHeightPx).toInt() + 3
        val approxFirst = (scrollYPos / lineHeightPx).toLong().coerceIn(0L, max(0L, totalLines - 1L))
        ensureViewportCache(approxFirst, visCount)

        val codeLeft = gutterWidthPx
        val padLeft = 10f * density
        val (sL, sC, eL, eC) = orderedSelection()

        canvas.save()
        canvas.clipRect(codeLeft, 0f, width.toFloat(), height.toFloat())

        if (wordWrap && wrapRows.isNotEmpty()) {
            // Word-Wrap draw
            val firstWrapIdx = max(0, (approxFirst - cacheStartLine).toInt())
            for (rIdx in firstWrapIdx until wrapRows.size) {
                val wr = wrapRows[rIdx]
                val yTop = (rIdx + cacheStartLine) * lineHeightPx - scrollYPos
                if (yTop > height) break
                if (yTop + lineHeightPx < 0) continue

                if (wr.logicalLine == cursorLine && !hasSel) {
                    linePaint.color = th.activeLineBg
                    canvas.drawRect(codeLeft, yTop, width.toFloat(), yTop + lineHeightPx, linePaint)
                }
                drawLineTextWithTokens(canvas, wr.logicalLine, wr.text, wr.startCol, codeLeft + padLeft, yTop, sL, sC, eL, eC)
                if (wr.logicalLine == cursorLine && cursorCol in wr.startCol..wr.endCol && cursorVisible) {
                    val cx = codeLeft + padLeft + textPaint.measureText(wr.text, 0, (cursorCol - wr.startCol).coerceIn(0, wr.text.length))
                    canvas.drawLine(cx, yTop + 3f, cx, yTop + lineHeightPx - 3f, cursorPaint)
                }
            }
        } else {
            // Standard fast horizontal-scroll draw
            val lastVis = min(totalLines - 1L, approxFirst + visCount)
            for (ln in approxFirst..lastVis) {
                val yTop = ln * lineHeightPx - scrollYPos
                val lineStr = getCachedLine(ln)
                if (ln == cursorLine && !hasSel) {
                    linePaint.color = th.activeLineBg
                    canvas.drawRect(codeLeft, yTop, width.toFloat(), yTop + lineHeightPx, linePaint)
                }
                val xStart = codeLeft + padLeft - scrollXPos
                drawLineTextWithTokens(canvas, ln, lineStr, 0, xStart, yTop, sL, sC, eL, eC)

                if (ln == cursorLine && cursorVisible) {
                    val cIdx = cursorCol.coerceIn(0, lineStr.length)
                    val cx = xStart + textPaint.measureText(lineStr, 0, cIdx)
                    canvas.drawLine(cx, yTop + 3f, cx, yTop + lineHeightPx - 3f, cursorPaint)
                }
            }
        }
        canvas.restore()

        // Matching Bracket Box Glow
        if (!hasSel && !wordWrap) {
            drawMatchingBrackets(canvas, codeLeft + padLeft - scrollXPos)
        }

        // Selection teardrop handles
        if (hasSel && !wordWrap) {
            drawHandle(canvas, sL, sC, codeLeft + padLeft - scrollXPos)
            drawHandle(canvas, eL, eC, codeLeft + padLeft - scrollXPos)
        }

        // Sticky Gutter (always pinned on left!)
        bgPaint.color = th.gutterBg
        canvas.drawRect(0f, 0f, gutterWidthPx, height.toFloat(), bgPaint)
        guidePaint.color = th.indentGuide
        canvas.drawLine(gutterWidthPx, 0f, gutterWidthPx, height.toFloat(), guidePaint)

        if (wordWrap && wrapRows.isNotEmpty()) {
            val firstWrapIdx = max(0, (approxFirst - cacheStartLine).toInt())
            for (rIdx in firstWrapIdx until wrapRows.size) {
                val wr = wrapRows[rIdx]
                val yTop = (rIdx + cacheStartLine) * lineHeightPx - scrollYPos
                if (yTop > height) break
                if (yTop + lineHeightPx < 0 || !wr.isFirst) continue
                drawGutterNumber(canvas, wr.logicalLine, yTop, th)
            }
        } else {
            val lastVis = min(totalLines - 1L, approxFirst + visCount)
            for (ln in approxFirst..lastVis) {
                drawGutterNumber(canvas, ln, ln * lineHeightPx - scrollYPos, th)
            }
        }

        // Fast Scroller Thumb
        val maxY = maxScrollY()
        if (maxY > 0) {
            val ratio = (scrollYPos.toFloat() / maxY).coerceIn(0f, 1f)
            val thH = 44f * density
            val thY = ratio * (height - thH)
            tmpRect.set(width - 12f * density, thY, width - 3f * density, thY + thH)
            canvas.drawRoundRect(tmpRect, 5f * density, 5f * density, thumbPaint)
            if (draggingFastThumb) {
                val lbl = "Ln ${approxFirst + 1} / $totalLines"
                val tw = bubbleTextPaint.measureText(lbl) + 20f * density
                tmpRect.set(width - 20f * density - tw, thY, width - 20f * density, thY + 30f * density)
                canvas.drawRoundRect(tmpRect, 8f * density, 8f * density, bubblePaint)
                canvas.drawText(lbl, tmpRect.left + 10f * density, tmpRect.top + 20f * density, bubbleTextPaint)
            }
        }
    }

    private fun drawGutterNumber(canvas: Canvas, ln: Long, yTop: Float, th: EditorTheme) {
        val oneBased = ln + 1L
        gutterPaint.color = when {
            oneBased in errorLines -> Color.parseColor("#F85149")
            oneBased in bookmarks -> Color.parseColor("#E3B341")
            ln == cursorLine -> th.accent
            else -> th.gutterText
        }
        val prefix = if (oneBased in errorLines) "!" else if (oneBased in bookmarks) "★" else ""
        canvas.drawText("$prefix$oneBased", gutterWidthPx - 8f * density, yTop + textBaselineOffset, gutterPaint)
    }

    private fun drawHandle(canvas: Canvas, ln: Long, col: Int, xBase: Float) {
        val yBot = (ln + 1L) * lineHeightPx - scrollYPos
        if (yBot < -40 || yBot > height + 40) return
        val s = getCachedLine(ln)
        val cx = xBase + textPaint.measureText(s, 0, col.coerceIn(0, s.length))
        canvas.drawCircle(cx, yBot + 8f * density, 8f * density, handlePaint)
    }

    private fun drawLineTextWithTokens(
        canvas: Canvas, ln: Long, seg: String, segStartCol: Int,
        xStart: Float, yTop: Float, sL: Long, sC: Int, eL: Long, eC: Int
    ) {
        val th = ThemeEngine.current
        // Selection highlight
        if (hasSel && ln in sL..eL) {
            val fromCol = if (ln == sL) max(0, sC - segStartCol) else 0
            val toCol = if (ln == eL) min(seg.length, eC - segStartCol) else seg.length
            if (toCol > fromCol || (ln < eL && seg.isEmpty())) {
                val x1 = xStart + textPaint.measureText(seg, 0, fromCol.coerceIn(0, seg.length))
                val x2 = if (toCol > fromCol) xStart + textPaint.measureText(seg, 0, toCol.coerceIn(0, seg.length)) else x1 + 14f * density
                canvas.drawRect(x1, yTop, x2, yTop + lineHeightPx, selPaint)
            }
        }

        // Find highlights
        val fp = findPattern
        if (fp != null && seg.length <= 2048) {
            val m = fp.matcher(seg)
            while (m.find()) {
                val x1 = xStart + textPaint.measureText(seg, 0, m.start())
                val x2 = xStart + textPaint.measureText(seg, 0, m.end())
                canvas.drawRect(x1, yTop, x2, yTop + lineHeightPx, findPaint)
            }
        }

        // Indent guides
        if (showIndentGuides && segStartCol == 0) {
            guidePaint.color = th.indentGuide
            val spW = textPaint.measureText("  ")
            var sp = 0; var i = 0
            while (i < seg.length && sp < 24) {
                if (seg[i] == ' ') sp++ else if (seg[i] == '\t') sp += 2 else break
                i++
            }
            for (lv in 1..(sp / 2)) {
                val gx = xStart + lv * spW - spW * 0.5f
                canvas.drawLine(gx, yTop, gx, yTop + lineHeightPx, guidePaint)
            }
        }

        // Draw colored segments from C++ token bucket
        val rel = (ln - cacheStartLine).toInt()
        val bucket = if (rel in lineTokenBuckets.indices) lineTokenBuckets[rel] else null
        var curCol = 0
        var curX = xStart
        val baseY = yTop + textBaselineOffset

        if (bucket != null && bucket.isNotEmpty()) {
            var bi = 0
            while (bi + 2 < bucket.size && curCol < seg.length) {
                val ts = (bucket[bi] - segStartCol).coerceIn(0, seg.length)
                val te = (bucket[bi + 1] - segStartCol).coerceIn(0, seg.length)
                val tp = bucket[bi + 2]
                bi += 3
                if (te <= curCol) continue
                if (ts > curCol) {
                    textPaint.color = th.text
                    canvas.drawText(seg, curCol, ts, curX, baseY, textPaint)
                    curX += textPaint.measureText(seg, curCol, ts)
                    curCol = ts
                }
                val drawStart = max(curCol, ts)
                if (te > drawStart) {
                    val colInt = tokenColor(tp)
                    if (tp == 7 && seg[drawStart] == '#' && (te - drawStart == 7 || te - drawStart == 9)) {
                        try {
                            swatchPaint.color = Color.parseColor(seg.substring(drawStart, te))
                            val w = textPaint.measureText(seg, drawStart, te)
                            canvas.drawRect(curX, yTop + lineHeightPx - 5f, curX + w, yTop + lineHeightPx - 1f, swatchPaint)
                        } catch (_: Exception) {}
                    }
                    textPaint.color = colInt
                    canvas.drawText(seg, drawStart, te, curX, baseY, textPaint)
                    curX += textPaint.measureText(seg, drawStart, te)
                    curCol = te
                }
            }
        }
        if (curCol < seg.length) {
            textPaint.color = th.text
            canvas.drawText(seg, curCol, seg.length, curX, baseY, textPaint)
        }

        // Error squiggle
        if ((ln + 1L) in errorLines) {
            val endX = xStart + textPaint.measureText(seg).coerceAtLeast(40f)
            val bot = yTop + lineHeightPx - 2f
            wavePath.reset(); var x = xStart; var up = true; wavePath.moveTo(x, bot)
            while (x < endX) { x += 8f; wavePath.lineTo(min(x, endX), if (up) bot - 5f else bot); up = !up }
            canvas.drawPath(wavePath, errPaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        val thumbZone = width - 26f * density
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                if (event.x >= thumbZone && maxScrollY() > 0) {
                    draggingFastThumb = true; updateFastThumb(event.y); return true
                }
                if (hasSel && !wordWrap) {
                    val (sL, sC, eL, eC) = orderedSelection()
                    if (hitHandle(event.x, event.y, sL, sC)) { draggingHandle = 1; return true }
                    if (hitHandle(event.x, event.y, eL, eC)) { draggingHandle = 2; return true }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingFastThumb) { updateFastThumb(event.y); return true }
                if (draggingHandle != 0) {
                    val (ln, col) = hitTestLineCol(event.x, event.y - 16f * density)
                    if (draggingHandle == 1) { selAnchorLine = ln; selAnchorCol = col }
                    else { cursorLine = ln; cursorCol = col }
                    hasSel = (selAnchorLine != cursorLine || selAnchorCol != cursorCol)
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        if (magnifier == null) magnifier = android.widget.Magnifier.Builder(this).build()
                        magnifier?.show(event.x, (event.y - 18f * density).coerceAtLeast(0f))
                    }
                    onSelectionChanged?.invoke(hasSel); notifyCursor(); invalidate(); return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (draggingFastThumb || draggingHandle != 0) {
                    draggingFastThumb = false; draggingHandle = 0
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) magnifier?.dismiss()
                    invalidate(); return true
                }
            }
        }
        return gestureDetector.onTouchEvent(event) || super.onTouchEvent(event)
    }

    private fun updateFastThumb(y: Float) {
        val maxY = maxScrollY().coerceAtLeast(1)
        val ratio = (y / height.coerceAtLeast(1)).coerceIn(0f, 1f)
        scrollYPos = (ratio * maxY).toInt()
        invalidate()
    }

    private fun hitHandle(x: Float, y: Float, ln: Long, col: Int): Boolean {
        val hx = gutterWidthPx + 10f * density - scrollXPos + textPaint.measureText(getCachedLine(ln).let { it.substring(0, col.coerceIn(0, it.length)) })
        val hy = (ln + 1L) * lineHeightPx - scrollYPos + 8f * density
        return abs(x - hx) < 28f * density && abs(y - hy) < 28f * density
    }

    private fun hitTestLineCol(x: Float, y: Float): Pair<Long, Int> {
        val ln = ((y + scrollYPos) / lineHeightPx).toLong().coerceIn(0L, max(0L, totalLines - 1L))
        val str = getCachedLine(ln)
        val relX = (x - (gutterWidthPx + 10f * density - scrollXPos)).coerceAtLeast(0f)
        val col = textPaint.breakText(str, true, relX, null).coerceIn(0, str.length)
        return ln to col
    }

    private fun handleSingleTap(x: Float, y: Float) {
        if (x <= gutterWidthPx) {
            val ln = ((y + scrollYPos) / lineHeightPx).toLong().coerceIn(0L, max(0L, totalLines - 1L))
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onGutterTapped?.invoke(ln + 1L)
            return
        }
        val (ln, col) = hitTestLineCol(x, y)
        cursorLine = ln; cursorCol = col; hasSel = false; composingLine = -1L
        onSelectionChanged?.invoke(false)
        notifyCursor()
        requestFocus()
        if (!isReadOnlyLocked) {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        }
        // Check inline hex color tap
        val lineStr = getCachedLine(ln)
        val m = Regex("#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})\\b").findAll(lineStr).firstOrNull { col in it.range }
        if (m != null) onHexColorTapped?.invoke(m.value, ln, m.range.first, m.range.last + 1)
        invalidate()
    }

    private fun handleDoubleTap(x: Float, y: Float) {
        if (x <= gutterWidthPx) return
        val (ln, col) = hitTestLineCol(x, y)
        val s = getCachedLine(ln)
        if (s.isEmpty()) return
        var st = col.coerceIn(0, s.length); var en = st
        while (st > 0 && (s[st - 1].isLetterOrDigit() || s[st - 1] == '_')) st--
        while (en < s.length && (s[en].isLetterOrDigit() || s[en] == '_')) en++
        if (en > st) {
            selAnchorLine = ln; selAnchorCol = st; cursorLine = ln; cursorCol = en; hasSel = true
            onSelectionChanged?.invoke(true); notifyCursor(); invalidate()
        }
    }

    fun hasSelection(): Boolean = hasSel

    private fun orderedSelection(): Quad {
        if (!hasSel) return Quad(cursorLine, cursorCol, cursorLine, cursorCol)
        val forward = (selAnchorLine < cursorLine) || (selAnchorLine == cursorLine && selAnchorCol <= cursorCol)
        return if (forward) Quad(selAnchorLine, selAnchorCol, cursorLine, cursorCol)
        else Quad(cursorLine, cursorCol, selAnchorLine, selAnchorCol)
    }
    private data class Quad(val sL: Long, val sC: Int, val eL: Long, val eC: Int)

    fun selectAll() {
        val lastLn = max(0L, totalLines - 1L)
        val lastLen = NativeEngine.getLineText(lastLn).length
        selAnchorLine = 0L; selAnchorCol = 0; cursorLine = lastLn; cursorCol = lastLen; hasSel = true
        onSelectionChanged?.invoke(true); notifyCursor(); invalidate()
    }

    fun copySelection(): Boolean {
        if (!hasSel) return false
        val (sL, sC, eL, eC) = orderedSelection()
        val sys = NativeEngine.copyRangeText(sL, sC.toLong(), eL, eC.toLong())
        if (sys.isNotEmpty()) {
            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("code", sys))
        }
        return true
    }

    fun cutSelection(): Boolean {
        if (!hasSel || isReadOnlyLocked) return false
        copySelection()
        val (sL, sC, eL, eC) = orderedSelection()
        val res = NativeEngine.nativeDeleteRange(sL, sC.toLong(), eL, eC.toLong())
        cursorLine = res[0]; cursorCol = res[1].toInt(); hasSel = false
        onSelectionChanged?.invoke(false); refreshFromEngine(true); onModified?.invoke()
        return true
    }

    fun pasteAtCursor(preferCppClip: Boolean) {
        if (isReadOnlyLocked) return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        val sysTxt = if (clip != null && clip.itemCount > 0) clip.getItemAt(0)?.text?.toString() else null
        val (sL, sC, eL, eC) = orderedSelection()
        val res = NativeEngine.pasteAt(sL, sC.toLong(), eL, eC.toLong(), preferCppClip && NativeEngine.nativeHasCppClip(), sysTxt)
        cursorLine = res[0]; cursorCol = res[1].toInt(); hasSel = false
        onSelectionChanged?.invoke(false); refreshFromEngine(true); ensureCursorVisible(); onModified?.invoke()
    }

    fun insertTextAtCursor(text: String) {
        if (isReadOnlyLocked) return
        if (hasSel) {
            val (sL, sC, eL, eC) = orderedSelection()
            val d = NativeEngine.nativeDeleteRange(sL, sC.toLong(), eL, eC.toLong())
            cursorLine = d[0]; cursorCol = d[1].toInt(); hasSel = false
        }
        val res = NativeEngine.insertAt(cursorLine, cursorCol.toLong(), text)
        cursorLine = res[0]; cursorCol = res[1].toInt()
        refreshFromEngine(true); ensureCursorVisible(); onModified?.invoke()
    }

    fun trackpadSwipeCols(delta: Int) {
        val len = getCachedLine(cursorLine).length
        cursorCol = (cursorCol + delta).coerceIn(0, len)
        hasSel = false; ensureCursorVisible(); notifyCursor(); invalidate()
    }

    fun moveCursorLine(delta: Int) {
        cursorLine = (cursorLine + delta).coerceIn(0L, max(0L, totalLines - 1L))
        cursorCol = cursorCol.coerceIn(0, getCachedLine(cursorLine).length)
        hasSel = false; ensureCursorVisible(); notifyCursor(); invalidate()
    }

    fun moveCursorEdge(toEnd: Boolean) {
        cursorCol = if (toEnd) getCachedLine(cursorLine).length else 0
        hasSel = false; ensureCursorVisible(); notifyCursor(); invalidate()
    }

    fun duplicateCurrentLine() {
        if (isReadOnlyLocked) return
        val lnStr = getCachedLine(cursorLine)
        val res = NativeEngine.insertAt(cursorLine, lnStr.length.toLong(), "\n$lnStr")
        cursorLine = res[0]; cursorCol = min(cursorCol, lnStr.length)
        refreshFromEngine(true); onModified?.invoke()
    }

    fun toggleCommentCurrent() {
        if (isReadOnlyLocked) return
        val (sL, _, eL, _) = orderedSelection()
        val lower = currentFileName.lowercase()
        val pfx = when {
            lower.endsWith(".py") || lower.endsWith(".sh") || lower.endsWith(".yml") || lower.endsWith(".conf") -> "# "
            lower.endsWith(".sql") -> "-- "
            else -> "// "
        }
        val block = NativeEngine.getLinesRangeText(sL, (eL - sL + 1L))
        val lines = block.split('\n')
        val allC = lines.all { it.trimStart().startsWith(pfx.trim()) || it.isBlank() }
        val out = lines.joinToString("\n") { if (it.isBlank()) it else if (allC) it.replaceFirst(pfx, "").replaceFirst(pfx.trim(), "") else "$pfx$it" }
        NativeEngine.replaceLinesBlockText(sL, (eL - sL + 1L), out)
        refreshFromEngine(true); onModified?.invoke()
    }

    fun getSelectedTextPreview(): String {
        if (!hasSel) return ""
        val (sL, sC, eL, eC) = orderedSelection()
        return NativeEngine.copyRangeText(sL, sC.toLong(), eL, eC.toLong()).take(200)
    }

    private fun ensureCursorVisible() {
        val cy = cursorLine * lineHeightPx
        if (cy < scrollYPos) scrollYPos = cy.toInt()
        else if (cy + lineHeightPx > scrollYPos + height) scrollYPos = (cy + lineHeightPx - height).toInt().coerceAtLeast(0)
        if (!wordWrap) {
            val s = getCachedLine(cursorLine)
            val cx = textPaint.measureText(s, 0, cursorCol.coerceIn(0, s.length))
            val vpW = (width - gutterWidthPx - 30f * density).coerceAtLeast(100f)
            if (cx < scrollXPos) scrollXPos = (cx - 40f).toInt().coerceAtLeast(0)
            else if (cx > scrollXPos + vpW) scrollXPos = (cx - vpW + 40f).toInt()
        }
    }

    private fun drawMatchingBrackets(canvas: Canvas, xBase: Float) {
        val lineStr = getCachedLine(cursorLine)
        val idx = when {
            cursorCol < lineStr.length && lineStr[cursorCol] in charArrayOf('{','}','(',')','[',']') -> cursorCol
            cursorCol > 0 && cursorCol - 1 < lineStr.length && lineStr[cursorCol - 1] in charArrayOf('{','}','(',')','[',']') -> cursorCol - 1
            else -> return
        }
        val ch = lineStr[idx]
        val (matchCh, forward) = when (ch) {
            '{' -> '}' to true; '(' -> ')' to true; '[' -> ']' to true
            '}' -> '{' to false; ')' -> '(' to false; ']' -> '[' to false
            else -> return
        }
        var depth = 0
        var mLine = -1L; var mCol = -1
        if (forward) {
            val endLn = min(totalLines - 1L, cursorLine + 40L)
            var ln = cursorLine
            outer@ while (ln <= endLn) {
                val ls = getCachedLine(ln)
                val startC = if (ln == cursorLine) idx else 0
                for (c in startC until ls.length) {
                    if (ls[c] == ch) depth++ else if (ls[c] == matchCh) { depth--; if (depth == 0) { mLine = ln; mCol = c; break@outer } }
                }
                ln++
            }
        } else {
            val startLn = max(0L, cursorLine - 40L)
            var ln = cursorLine
            outerB@ while (ln >= startLn) {
                val ls = getCachedLine(ln)
                val endC = if (ln == cursorLine) idx else (ls.length - 1)
                for (c in endC downTo 0) {
                    if (ls[c] == ch) depth++ else if (ls[c] == matchCh) { depth--; if (depth == 0) { mLine = ln; mCol = c; break@outerB } }
                }
                ln--
            }
        }
        if (mLine >= 0) {
            bracketPaint.color = ThemeEngine.current.bracketBg
            drawCharGlowBox(canvas, cursorLine, idx, lineStr, xBase)
            drawCharGlowBox(canvas, mLine, mCol, getCachedLine(mLine), xBase)
        }
    }

    private fun drawCharGlowBox(canvas: Canvas, ln: Long, col: Int, str: String, xBase: Float) {
        if (col !in str.indices) return
        val yTop = ln * lineHeightPx - scrollYPos
        if (yTop + lineHeightPx < 0 || yTop > height) return
        val x1 = xBase + textPaint.measureText(str, 0, col)
        val cw = textPaint.measureText(str, col, col + 1).coerceAtLeast(10f)
        tmpRect.set(x1 - 1f, yTop + 2f, x1 + cw + 1f, yTop + lineHeightPx - 2f)
        canvas.drawRoundRect(tmpRect, 5f, 5f, bracketPaint)
    }

    fun getViewportCachedText(): String = cachedLines.joinToString("\n")

    fun replacePrefixAtCursor(prefixLen: Int, replacement: String) {
        if (isReadOnlyLocked) return
        val startCol = (cursorCol - prefixLen).coerceAtLeast(0)
        NativeEngine.nativeDeleteRange(cursorLine, startCol.toLong(), cursorLine, cursorCol.toLong())
        val res = NativeEngine.insertAt(cursorLine, startCol.toLong(), replacement)
        cursorLine = res[0]; cursorCol = res[1].toInt()
        refreshFromEngine(true); ensureCursorVisible(); onModified?.invoke()
    }

    private fun notifyWordPrefix(triggerAutoComplete: Boolean) {
        if (!triggerAutoComplete) { onWordPrefixChanged?.invoke("", 0f, 0f); return }
        val s = getCachedLine(cursorLine)
        val cur = cursorCol.coerceIn(0, s.length)
        var st = cur
        while (st > 0 && (s[st - 1].isLetterOrDigit() || s[st - 1] in charArrayOf('_', '-', '$', '.'))) st--
        val prefix = s.substring(st, cur)
        val sx = gutterWidthPx + 10f * density - scrollXPos + textPaint.measureText(s, 0, cur)
        val sy = (cursorLine + 1L) * lineHeightPx - scrollYPos
        onWordPrefixChanged?.invoke(prefix, sx, sy)
    }

    private fun notifyCursor() {
        val (sL, sC, eL, eC) = orderedSelection()
        val selApprox = if (!hasSel) 0 else if (sL == eL) abs(eC - sC) else ((eL - sL) * 20L).toInt()
        onCursorMoved?.invoke(cursorLine + 1L, cursorCol + 1, selApprox)
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        return ZihadInputConnection(this)
    }

    private inner class ZihadInputConnection(target: View) : BaseInputConnection(target, true) {
        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
            if (isReadOnlyLocked) return false
            val s = text?.toString() ?: ""
            if (composingLine >= 0) {
                NativeEngine.nativeDeleteRange(composingLine, composingStartCol.toLong(), composingLine, composingEndCol.toLong())
                val res = NativeEngine.insertAt(composingLine, composingStartCol.toLong(), s)
                composingEndCol = composingStartCol + s.length
                cursorLine = res[0]; cursorCol = res[1].toInt()
            } else {
                if (hasSel) {
                    val (sL, sC, eL, eC) = orderedSelection()
                    val d = NativeEngine.nativeDeleteRange(sL, sC.toLong(), eL, eC.toLong())
                    cursorLine = d[0]; cursorCol = d[1].toInt(); hasSel = false
                }
                val startC = cursorCol
                val res = NativeEngine.insertAt(cursorLine, startC.toLong(), s)
                composingLine = cursorLine; composingStartCol = startC; composingEndCol = startC + s.length
                cursorLine = res[0]; cursorCol = res[1].toInt()
            }
            refreshFromEngine(true); ensureCursorVisible(); onModified?.invoke()
            return true
        }

        override fun finishComposingText(): Boolean {
            composingLine = -1L; invalidate(); return true
        }

        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            if (isReadOnlyLocked) return false
            var s = text?.toString() ?: ""
            if (composingLine >= 0) {
                NativeEngine.nativeDeleteRange(composingLine, composingStartCol.toLong(), composingLine, composingEndCol.toLong())
                cursorLine = composingLine; cursorCol = composingStartCol
                composingLine = -1L
            } else if (hasSel) {
                val (sL, sC, eL, eC) = orderedSelection()
                val d = NativeEngine.nativeDeleteRange(sL, sC.toLong(), eL, eC.toLong())
                cursorLine = d[0]; cursorCol = d[1].toInt(); hasSel = false
            }

            // Smart auto-indent & auto-close pairs
            var shiftBack = 0
            if (smartTypingEnabled && s == "\n") {
                val curStr = getCachedLine(cursorLine)
                val ind = curStr.takeWhile { it == ' ' || it == '\t' }.take(24)
                val extra = if (cursorCol > 0 && cursorCol <= curStr.length && curStr[cursorCol - 1] == '{') "  " else ""
                s = "\n$ind$extra"
            } else if (smartTypingEnabled && s.length == 1) {
                when (s[0]) {
                    '{' -> { s = "{}"; shiftBack = 1 }
                    '(' -> { s = "()"; shiftBack = 1 }
                    '[' -> { s = "[]"; shiftBack = 1 }
                    '"' -> { s = "\"\""; shiftBack = 1 }
                }
            }

            val res = NativeEngine.insertAt(cursorLine, cursorCol.toLong(), s)
            cursorLine = res[0]; cursorCol = (res[1].toInt() - shiftBack).coerceAtLeast(0)
            refreshFromEngine(true); ensureCursorVisible(); notifyWordPrefix(s.length == 1 && (s[0].isLetterOrDigit() || s[0] == '_')); onModified?.invoke()
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            if (isReadOnlyLocked) return false
            composingLine = -1L
            if (hasSel) { cutSelection(); return true }
            var delStartLine = cursorLine; var delStartCol = cursorCol
            var rem = beforeLength
            while (rem > 0) {
                if (delStartCol >= rem) { delStartCol -= rem; rem = 0 }
                else if (delStartLine > 0L) {
                    rem -= (delStartCol + 1)
                    delStartLine--
                    delStartCol = getCachedLine(delStartLine).length
                } else { delStartCol = 0; rem = 0 }
            }
            var delEndLine = cursorLine; var delEndCol = cursorCol
            var remA = afterLength
            while (remA > 0) {
                val len = getCachedLine(delEndLine).length
                if (delEndCol + remA <= len) { delEndCol += remA; remA = 0 }
                else if (delEndLine + 1L < totalLines) {
                    remA -= (len - delEndCol + 1)
                    delEndLine++; delEndCol = 0
                } else { delEndCol = len; remA = 0 }
            }
            val res = NativeEngine.nativeDeleteRange(delStartLine, delStartCol.toLong(), delEndLine, delEndCol.toLong())
            cursorLine = res[0]; cursorCol = res[1].toInt()
            refreshFromEngine(true); ensureCursorVisible(); onModified?.invoke()
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DEL -> return deleteSurroundingText(1, 0)
                    KeyEvent.KEYCODE_ENTER -> return commitText("\n", 1)
                    KeyEvent.KEYCODE_DPAD_LEFT -> { trackpadSwipeCols(-1); return true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { trackpadSwipeCols(1); return true }
                    KeyEvent.KEYCODE_DPAD_UP -> { moveCursorLine(-1); return true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> { moveCursorLine(1); return true }
                }
            }
            return super.sendKeyEvent(event)
        }

        override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence {
            val s = getCachedLine(cursorLine)
            val end = cursorCol.coerceIn(0, s.length)
            return s.substring((end - n).coerceAtLeast(0), end)
        }
        override fun getTextAfterCursor(n: Int, flags: Int): CharSequence {
            val s = getCachedLine(cursorLine)
            val st = cursorCol.coerceIn(0, s.length)
            return s.substring(st, (st + n).coerceAtMost(s.length))
        }
        override fun getSelectedText(flags: Int): CharSequence? = if (hasSel) getSelectedTextPreview() else null
    }
}
