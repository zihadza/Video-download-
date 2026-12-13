package com.zihad.fileeditor.ui

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.text.InputType
import android.util.JsonReader
import android.util.JsonToken
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.appcompat.widget.AppCompatImageView
import com.zihad.fileeditor.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream
import kotlin.math.max
import kotlin.math.min

class ZoomableImageView(context: Context) : AppCompatImageView(context) {
    private val mat = Matrix()
    private var curScale = 1f
    private var rotDeg = 0f
    private var origBmpW = 0f
    private var origBmpH = 0f

    private val scaleDet = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val target = (curScale * d.scaleFactor).coerceIn(0.6f, 6.0f)
            val factor = target / curScale
            curScale = target
            mat.postScale(factor, factor, d.focusX, d.focusY)
            imageMatrix = mat
            return true
        }
    })

    private val gestDet = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            mat.postTranslate(-dx, -dy)
            imageMatrix = mat
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (curScale > 1.3f) fitToScreen()
            else {
                val factor = 2.4f / curScale; curScale = 2.4f
                mat.postScale(factor, factor, e.x, e.y); imageMatrix = mat
            }
            return true
        }
    })

    init { scaleType = ScaleType.MATRIX }

    override fun setImageBitmap(bm: Bitmap?) {
        super.setImageBitmap(bm)
        if (bm != null) {
            origBmpW = bm.width.toFloat(); origBmpH = bm.height.toFloat()
            post { fitToScreen() }
        }
    }

    fun fitToScreen() {
        if (origBmpW <= 0f || origBmpH <= 0f || width <= 0 || height <= 0) return
        mat.reset(); curScale = 1f
        val vw = width.toFloat(); val vh = height.toFloat()
        val rotated = (rotDeg % 180f != 0f)
        val bw = if (rotated) origBmpH else origBmpW
        val bh = if (rotated) origBmpW else origBmpH
        val sc = min(vw / bw, vh / bh)
        mat.postTranslate(-origBmpW / 2f, -origBmpH / 2f)
        mat.postRotate(rotDeg)
        mat.postScale(sc, sc)
        mat.postTranslate(vw / 2f, vh / 2f)
        curScale = 1f
        imageMatrix = mat
    }

    fun rotate90() { rotDeg = (rotDeg + 90f) % 360f; fitToScreen() }
    fun zoomBy(f: Float) {
        val target = (curScale * f).coerceIn(0.6f, 6.0f)
        val factor = target / curScale; curScale = target
        mat.postScale(factor, factor, width / 2f, height / 2f)
        imageMatrix = mat
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        scaleDet.onTouchEvent(event)
        gestDet.onTouchEvent(event)
        return true
    }
}

object BuiltInViewers {

    private val bgExec = Executors.newSingleThreadExecutor()
    private val uiHandler = Handler(Looper.getMainLooper())

    private fun mkPillBtn(context: Context, iconRes: Int, label: String, colorHex: String = "#E6EDF3"): LinearLayout {
        val d = context.resources.displayMetrics.density
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding((10 * d).toInt(), (6 * d).toInt(), (10 * d).toInt(), (6 * d).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#21262D")); setStroke((1 * d).toInt(), Color.parseColor("#30363D")); cornerRadius = 8f * d
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = (6 * d).toInt() }
            addView(ImageView(context).apply { setImageResource(iconRes); layoutParams = LinearLayout.LayoutParams((16 * d).toInt(), (16 * d).toInt()) })
            addView(TextView(context).apply { text = " $label"; textSize = 11f; setTextColor(Color.parseColor(colorHex)) })
        }
    }

    private fun makeDialogLarge(dlg: AlertDialog, context: Context, heightFraction: Float = 0.96f) {
        val dm = context.resources.displayMetrics
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, (dm.heightPixels * heightFraction).toInt())
    }

    fun showImageViewer(context: Context, file: File) {
        val d = context.resources.displayMetrics.density
        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#0D1117")) }

        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#161B22")); setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
        }
        topBar.addView(ImageView(context).apply { setImageResource(ProjectTreeHelper.iconForFile(file)); layoutParams = LinearLayout.LayoutParams((18 * d).toInt(), (18 * d).toInt()) })
        val tvInfo = TextView(context).apply {
            text = " ${file.name} • Loading..."; textSize = 12f; setTextColor(Color.parseColor("#E6EDF3"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        topBar.addView(tvInfo)

        val iv = ZoomableImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setBackgroundColor(Color.parseColor("#090C10"))
        }

        val ctrlBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#161B22")); setPadding((8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt())
        }
        val bZoomIn = mkPillBtn(context, R.drawable.ic_search, "Zoom+", "#79C0FF").apply { setOnClickListener { iv.zoomBy(1.4f) } }
        val bFit = mkPillBtn(context, R.drawable.ic_code, "Fit", "#3FB950").apply { setOnClickListener { iv.fitToScreen() } }
        val bRot = mkPillBtn(context, R.drawable.ic_edit, "Rotate", "#FFA657").apply { setOnClickListener { iv.rotate90() } }
        val bExt = mkPillBtn(context, R.drawable.ic_tools, "Open App").apply { setOnClickListener { ExtensionManager.openInExternalApp(context, file) } }
        ctrlBar.addView(bZoomIn); ctrlBar.addView(bFit); ctrlBar.addView(bRot); ctrlBar.addView(bExt)

        root.addView(topBar); root.addView(iv); root.addView(ctrlBar)
        var decodedBmp: Bitmap? = null
        val dlg = AlertDialog.Builder(context).setView(root).setNegativeButton("Close") { _, _ -> decodedBmp?.recycle() }.create()
        dlg.show()
        makeDialogLarge(dlg, context, 0.96f)

        bgExec.execute {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            val rawW = opts.outWidth; val rawH = opts.outHeight
            var sample = 1
            while (rawW / sample > 2048 || rawH / sample > 2048) sample *= 2
            val bmp = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
            uiHandler.post {
                if (bmp == null) { dlg.dismiss(); ExtensionManager.openInExternalApp(context, file) }
                else { decodedBmp = bmp; tvInfo.text = " ${file.name}  (${rawW}×${rawH} • ${ProjectTreeHelper.formatSize(file.length())})"; iv.setImageBitmap(bmp) }
            }
        }
    }

    fun showVideoPlayer(context: Context, file: File) {
        val d = context.resources.displayMetrics.density
        val isAudio = file.extension.lowercase() in setOf("mp3", "wav", "m4a", "ogg", "flac", "aac")
        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#0D1117")) }

        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#161B22")); setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
        }
        topBar.addView(ImageView(context).apply { setImageResource(R.drawable.ic_tree_video); layoutParams = LinearLayout.LayoutParams((18 * d).toInt(), (18 * d).toInt()) })
        topBar.addView(TextView(context).apply {
            text = " ${file.name}  •  ${ProjectTreeHelper.formatSize(file.length())}"
            textSize = 12f; setTextColor(Color.parseColor("#E6EDF3")); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })

        val stage = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setBackgroundColor(Color.BLACK)
        }
        var mediaPlayer: MediaPlayer? = null
        var isMuted = false
        var isLooping = false
        var speed = 1.0f

        val videoView = VideoView(context).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER)
            setVideoURI(Uri.fromFile(file))
        }
        stage.addView(videoView)

        if (isAudio) {
            stage.addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setBackgroundColor(Color.parseColor("#0D1117"))
                addView(ImageView(context).apply { setImageResource(R.drawable.ic_play); layoutParams = LinearLayout.LayoutParams((72 * d).toInt(), (72 * d).toInt()) })
                addView(TextView(context).apply { text = file.name; textSize = 15f; setTextColor(Color.parseColor("#79C0FF")); setPadding(24, 16, 24, 0); gravity = Gravity.CENTER })
            })
        }

        val seekRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#161B22")); setPadding((10 * d).toInt(), (6 * d).toInt(), (10 * d).toInt(), (2 * d).toInt())
        }
        val tvCur = TextView(context).apply { text = "00:00"; textSize = 11f; typeface = Typeface.MONOSPACE; setTextColor(Color.parseColor("#8B949E")) }
        val seekBar = SeekBar(context).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
        val tvDur = TextView(context).apply { text = "00:00"; textSize = 11f; typeface = Typeface.MONOSPACE; setTextColor(Color.parseColor("#8B949E")) }
        seekRow.addView(tvCur); seekRow.addView(seekBar); seekRow.addView(tvDur)

        val ctrlScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false; setBackgroundColor(Color.parseColor("#161B22")); setPadding((8 * d).toInt(), (4 * d).toInt(), (8 * d).toInt(), (8 * d).toInt())
        }
        val ctrlBar = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        ctrlScroll.addView(ctrlBar)

        val btnBack10 = mkPillBtn(context, R.drawable.ic_history, "-10s")
        val btnPlayPause = mkPillBtn(context, R.drawable.ic_play, "Pause", "#3FB950")
        val tvPP = btnPlayPause.getChildAt(1) as TextView
        val btnFwd10 = mkPillBtn(context, R.drawable.ic_play, "+10s")
        val btnSpeed = mkPillBtn(context, R.drawable.ic_tools, "1.0x", "#79C0FF")
        val tvSpd = btnSpeed.getChildAt(1) as TextView
        val btnMute = mkPillBtn(context, R.drawable.ic_info, "Sound")
        val tvMute = btnMute.getChildAt(1) as TextView
        val btnLoop = mkPillBtn(context, R.drawable.ic_history, "Loop:OFF")
        val tvLoop = btnLoop.getChildAt(1) as TextView
        val btnExt = mkPillBtn(context, R.drawable.ic_tools, "Other App")
        ctrlBar.addView(btnBack10); ctrlBar.addView(btnPlayPause); ctrlBar.addView(btnFwd10)
        ctrlBar.addView(btnSpeed); ctrlBar.addView(btnMute); ctrlBar.addView(btnLoop); ctrlBar.addView(btnExt)

        fun fmtTime(ms: Int): String {
            val sec = max(0, ms / 1000); return String.format("%02d:%02d", sec / 60, sec % 60)
        }

        var closed = false
        val tick = object : Runnable {
            override fun run() {
                if (closed) return
                try {
                    if (videoView.isPlaying) {
                        val pos = videoView.currentPosition
                        seekBar.progress = pos
                        tvCur.text = fmtTime(pos)
                    }
                } catch (_: Exception) {}
                uiHandler.postDelayed(this, 300L)
            }
        }

        videoView.setOnPreparedListener { mp ->
            mediaPlayer = mp
            mp.isLooping = isLooping
            seekBar.max = videoView.duration.coerceAtLeast(1)
            tvDur.text = fmtTime(videoView.duration)
            videoView.start()
            uiHandler.post(tick)
        }
        videoView.setOnErrorListener { _, _, _ -> ExtensionManager.openInExternalApp(context, file); true }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) { videoView.seekTo(p); tvCur.text = fmtTime(p) } }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        btnPlayPause.setOnClickListener {
            if (videoView.isPlaying) { videoView.pause(); tvPP.text = " Play" }
            else { videoView.start(); tvPP.text = " Pause" }
        }
        btnBack10.setOnClickListener { videoView.seekTo((videoView.currentPosition - 10000).coerceAtLeast(0)) }
        btnFwd10.setOnClickListener { videoView.seekTo((videoView.currentPosition + 10000).coerceAtMost(videoView.duration)) }
        btnSpeed.setOnClickListener {
            speed = when { speed < 1f -> 1f; speed < 1.5f -> 1.5f; speed < 2f -> 2f; else -> 0.5f }
            tvSpd.text = " ${speed}x"
            try { mediaPlayer?.let { it.playbackParams = it.playbackParams.setSpeed(speed) } } catch (_: Exception) {}
        }
        btnMute.setOnClickListener {
            isMuted = !isMuted
            tvMute.text = if (isMuted) " Muted" else " Sound"
            val v = if (isMuted) 0f else 1f
            mediaPlayer?.setVolume(v, v)
        }
        btnLoop.setOnClickListener {
            isLooping = !isLooping
            tvLoop.text = if (isLooping) " Loop:ON" else " Loop:OFF"
            mediaPlayer?.isLooping = isLooping
        }
        btnExt.setOnClickListener { videoView.stopPlayback(); ExtensionManager.openInExternalApp(context, file) }

        root.addView(topBar); root.addView(stage); root.addView(seekRow); root.addView(ctrlScroll)
        val dlg = AlertDialog.Builder(context).setView(root)
            .setNegativeButton("Close") { _, _ -> closed = true; videoView.stopPlayback() }
            .setOnDismissListener { closed = true; uiHandler.removeCallbacks(tick); videoView.stopPlayback() }.create()
        dlg.show()
        makeDialogLarge(dlg, context, if (isAudio) 0.55f else 0.96f)
    }

    // High-DPI Bangla & Any-Font Sharp PDF Viewer with Pinch-Zoom + SeekBar + Night Mode
    fun showPdfViewer(context: Context, file: File) {
        val d = context.resources.displayMetrics.density
        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#0D1117")) }

        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#161B22")); setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
        }
        topBar.addView(ImageView(context).apply { setImageResource(R.drawable.ic_tree_pdf); layoutParams = LinearLayout.LayoutParams((18 * d).toInt(), (18 * d).toInt()) })
        val tvPage = TextView(context).apply {
            text = " ${file.name} • Opening HD PDF..."; textSize = 12f; setTextColor(Color.parseColor("#E6EDF3"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        topBar.addView(tvPage)

        val ivPage = ZoomableImageView(context).apply {
            setBackgroundColor(Color.parseColor("#161B22"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        val pageSeek = SeekBar(context).apply {
            setBackgroundColor(Color.parseColor("#161B22")); setPadding((20 * d).toInt(), (4 * d).toInt(), (20 * d).toInt(), (4 * d).toInt())
        }

        val ctrlScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false; setBackgroundColor(Color.parseColor("#161B22")); setPadding((8 * d).toInt(), (4 * d).toInt(), (8 * d).toInt(), (8 * d).toInt())
        }
        val ctrlBar = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        ctrlScroll.addView(ctrlBar)

        val bPrev = mkPillBtn(context, R.drawable.ic_history, "Prev")
        val bNext = mkPillBtn(context, R.drawable.ic_play, "Next", "#3FB950")
        val bJump = mkPillBtn(context, R.drawable.ic_line, "Go Page", "#79C0FF")
        val bZoom = mkPillBtn(context, R.drawable.ic_search, "Zoom+")
        val bFit = mkPillBtn(context, R.drawable.ic_code, "Fit")
        val bNight = mkPillBtn(context, R.drawable.ic_tree_css, "Night", "#D2A8FF")
        val bExt = mkPillBtn(context, R.drawable.ic_tools, "Other App")
        ctrlBar.addView(bPrev); ctrlBar.addView(bNext); ctrlBar.addView(bJump); ctrlBar.addView(bZoom); ctrlBar.addView(bFit); ctrlBar.addView(bNight); ctrlBar.addView(bExt)

        root.addView(topBar); root.addView(ivPage); root.addView(pageSeek); root.addView(ctrlScroll)

        var pfd: ParcelFileDescriptor? = null; var renderer: PdfRenderer? = null
        var totalPages = 0; var pageIdx = 0; var currentBmp: Bitmap? = null; var nightMode = false

        val dlg = AlertDialog.Builder(context).setView(root).setNegativeButton("Close", null).create()

        fun renderPageAsync(idx: Int) {
            tvPage.text = " ${file.name} • Rendering ${idx + 1}/$totalPages..."
            bgExec.execute {
                val r = renderer ?: return@execute
                val page = r.openPage(idx)
                // High-DPI scale (1800-2200px wide) so Bangla fonts & matras look razor sharp!
                val scale = (1900f / page.width.coerceAtLeast(1)).coerceIn(1.5f, 3.0f)
                val w = (page.width * scale).toInt().coerceAtMost(2200)
                val h = (page.height * scale).toInt().coerceAtMost(3000)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()
                uiHandler.post {
                    currentBmp?.recycle(); currentBmp = bmp
                    ivPage.setImageBitmap(bmp)
                    tvPage.text = " ${file.name} • Page ${idx + 1} / $totalPages"
                    pageSeek.progress = idx
                }
            }
        }

        bPrev.setOnClickListener { if (pageIdx > 0) { pageIdx--; renderPageAsync(pageIdx) } }
        bNext.setOnClickListener { if (pageIdx + 1 < totalPages) { pageIdx++; renderPageAsync(pageIdx) } }
        bZoom.setOnClickListener { ivPage.zoomBy(1.45f) }
        bFit.setOnClickListener { ivPage.fitToScreen() }
        bNight.setOnClickListener {
            nightMode = !nightMode
            if (nightMode) {
                val inv = floatArrayOf(-1f,0f,0f,0f,255f, 0f,-1f,0f,0f,255f, 0f,0f,-1f,0f,255f, 0f,0f,0f,1f,0f)
                ivPage.colorFilter = ColorMatrixColorFilter(inv)
            } else ivPage.colorFilter = null
        }
        bJump.setOnClickListener {
            val inp = EditText(context).apply { inputType = InputType.TYPE_CLASS_NUMBER; hint = "1 - $totalPages" }
            AlertDialog.Builder(context).setTitle("Go to Page").setView(inp)
                .setPositiveButton("Go") { _, _ ->
                    val p = ((inp.text.toString().toIntOrNull() ?: 1) - 1).coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                    pageIdx = p; renderPageAsync(pageIdx)
                }.setNegativeButton("Cancel", null).show()
        }
        bExt.setOnClickListener { dlg.dismiss(); ExtensionManager.openInExternalApp(context, file) }

        pageSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) tvPage.text = " ${file.name} • Page ${p + 1} / $totalPages" }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {
                val p = s?.progress ?: 0
                if (p != pageIdx && p in 0 until totalPages) { pageIdx = p; renderPageAsync(pageIdx) }
            }
        })

        dlg.setOnDismissListener { bgExec.execute { currentBmp?.recycle(); renderer?.close(); pfd?.close() } }
        dlg.show()
        makeDialogLarge(dlg, context, 0.96f)

        bgExec.execute {
            try {
                pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                renderer = PdfRenderer(pfd!!)
                totalPages = renderer!!.pageCount
                uiHandler.post { pageSeek.max = (totalPages - 1).coerceAtLeast(0) }
                if (totalPages > 0) renderPageAsync(0)
                else uiHandler.post { dlg.dismiss(); ExtensionManager.openInExternalApp(context, file) }
            } catch (_: Exception) {
                uiHandler.post { dlg.dismiss(); ExtensionManager.openInExternalApp(context, file) }
            }
        }
    }

    fun showOfficeViewer(context: Context, file: File, onEditRaw: () -> Unit) {
        val tv = TextView(context).apply {
            text = "Extracting document text..."; typeface = Typeface.MONOSPACE; textSize = 12.5f
            setTextColor(Color.parseColor("#E6EDF3")); setBackgroundColor(Color.parseColor("#0D1117")); setPadding(24, 24, 24, 24)
        }
        val dlg = AlertDialog.Builder(context).setTitle("Docs Viewer: ${file.name}").setView(ScrollView(context).apply { addView(tv) })
            .setPositiveButton("Open Other App") { _, _ -> ExtensionManager.openInExternalApp(context, file) }
            .setNeutralButton("C++ Editor") { _, _ -> onEditRaw() }.setNegativeButton("Close", null).create()
        dlg.show(); makeDialogLarge(dlg, context, 0.96f)

        bgExec.execute {
            val ext = file.extension.lowercase()
            val extracted = try {
                if (ext in setOf("docx", "xlsx", "xlsm", "pptx", "odt")) extractOfficeZipText(file)
                else "Binary Office document (${ProjectTreeHelper.formatSize(file.length())}).\nTap 'Open Other App' to view in Word/Excel/WPS."
            } catch (e: Exception) { "Preview unavailable (${e.message})." }
            uiHandler.post { tv.text = extracted }
        }
    }

    private fun extractOfficeZipText(file: File): String {
        val sb = StringBuilder(); val buf = ByteArray(8192)
        ZipInputStream(FileInputStream(file)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null && sb.length < 60000) {
                val n = entry.name.lowercase()
                if (n.endsWith("document.xml") || n.endsWith("sharedstrings.xml") || n.contains("slides/slide") || n == "content.xml") {
                    val baos = ByteArrayOutputStream(); var r = zis.read(buf)
                    while (r > 0 && baos.size() < 200000) { baos.write(buf, 0, r); r = zis.read(buf) }
                    val plain = baos.toString("UTF-8").replace(Regex("</w:p>|</row>|</a:p>|<text:p[^>]*>"), "\n").replace(Regex("<[^>]+>"), " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace(Regex("[ \\t]+"), " ")
                    sb.append("=== ${entry.name} ===\n").append(plain.trim()).append("\n\n")
                }
                zis.closeEntry(); entry = zis.nextEntry
            }
        }
        return if (sb.isEmpty()) "No readable XML text found." else sb.toString()
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun showGeoJsonPreview(context: Context, file: File) {
        val wv = WebView(context).apply {
            settings.javaScriptEnabled = true; webViewClient = WebViewClient()
            loadDataWithBaseURL(null, "<html><body style='background:#0d1117;color:#58a6ff;font-family:sans-serif;padding:24px;'><h3>Parsing ${file.name}...</h3></body></html>", "text/html", "UTF-8", null)
        }
        val dlg = AlertDialog.Builder(context).setTitle("GeoJSON Map: ${file.name}").setView(wv).setNegativeButton("Close", null).create()
        dlg.show(); makeDialogLarge(dlg, context, 0.90f)
        bgExec.execute {
            val featuresJson = parseGeoJsonStreaming(file)
            val html = buildInteractiveGeoJsonHtml(file.name, file.length(), featuresJson)
            uiHandler.post { wv.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null) }
        }
    }

    private fun parseGeoJsonStreaming(file: File): String {
        val arr = JSONArray()
        try {
            JsonReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8)).use { reader ->
                reader.isLenient = true; if (reader.peek() != JsonToken.BEGIN_OBJECT) return "[]"
                reader.beginObject()
                var sType = ""; var sProps = JSONObject(); var sCoords = JSONArray()
                while (reader.hasNext() && arr.length() < 1500) {
                    when (reader.nextName()) {
                        "features" -> if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                            reader.beginArray(); while (reader.hasNext() && arr.length() < 1500) parseSingleFeature(reader)?.let { arr.put(it) }
                            while (reader.hasNext()) reader.skipValue(); reader.endArray()
                        } else reader.skipValue()
                        "geometry" -> if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                            reader.beginObject()
                            while (reader.hasNext()) when (reader.nextName()) {
                                "type" -> sType = if (reader.peek() == JsonToken.STRING) reader.nextString() else ""
                                "coordinates" -> sCoords = extractPaths(reader)
                                else -> reader.skipValue()
                            }
                            reader.endObject()
                        } else reader.skipValue()
                        "properties" -> if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                            reader.beginObject()
                            while (reader.hasNext()) {
                                val pk = reader.nextName()
                                when (reader.peek()) {
                                    JsonToken.STRING -> sProps.put(pk, reader.nextString())
                                    JsonToken.NUMBER -> sProps.put(pk, reader.nextDouble())
                                    JsonToken.BOOLEAN -> sProps.put(pk, reader.nextBoolean())
                                    else -> reader.skipValue()
                                }
                            }
                            reader.endObject()
                        } else reader.skipValue()
                        else -> reader.skipValue()
                    }
                }
                if (arr.length() == 0 && sType.isNotEmpty() && sCoords.length() > 0) arr.put(JSONObject().apply { put("t", sType); put("p", sProps); put("c", sCoords) })
            }
        } catch (_: Exception) {}
        return arr.toString()
    }

    private fun parseSingleFeature(reader: JsonReader): JSONObject? {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) { reader.skipValue(); return null }
        reader.beginObject(); val props = JSONObject(); var geomType = ""; var rings = JSONArray()
        while (reader.hasNext()) when (reader.nextName()) {
            "properties" -> if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                reader.beginObject(); var pc = 0
                while (reader.hasNext()) {
                    val k = reader.nextName()
                    if (pc < 14) {
                        when (reader.peek()) { JsonToken.STRING -> props.put(k, reader.nextString()); JsonToken.NUMBER -> props.put(k, reader.nextDouble()); JsonToken.BOOLEAN -> props.put(k, reader.nextBoolean()); else -> reader.skipValue() }
                        pc++
                    } else reader.skipValue()
                }
                reader.endObject()
            } else reader.skipValue()
            "geometry" -> if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                reader.beginObject()
                while (reader.hasNext()) when (reader.nextName()) {
                    "type" -> geomType = if (reader.peek() == JsonToken.STRING) reader.nextString() else ""
                    "coordinates" -> rings = extractPaths(reader)
                    else -> reader.skipValue()
                }
                reader.endObject()
            } else reader.skipValue()
            else -> reader.skipValue()
        }
        reader.endObject(); if (geomType.isEmpty() || rings.length() == 0) return null
        return JSONObject().apply { put("t", geomType); put("p", props); put("c", rings) }
    }

    private fun extractPaths(reader: JsonReader): JSONArray {
        val paths = JSONArray()
        if (reader.peek() != JsonToken.BEGIN_ARRAY) { reader.skipValue(); return paths }
        reader.beginArray()
        if (!reader.hasNext()) { reader.endArray(); return paths }
        if (reader.peek() == JsonToken.NUMBER) {
            val lon = reader.nextDouble(); val lat = if (reader.hasNext() && reader.peek() == JsonToken.NUMBER) reader.nextDouble() else 0.0
            while (reader.hasNext()) reader.skipValue(); reader.endArray()
            paths.put(JSONArray().put(JSONArray().put(lon).put(lat))); return paths
        }
        val curPath = JSONArray(); var idx = 0
        while (reader.hasNext()) {
            if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                reader.beginArray()
                if (reader.hasNext() && reader.peek() == JsonToken.NUMBER) {
                    val lon = reader.nextDouble(); val lat = if (reader.hasNext() && reader.peek() == JsonToken.NUMBER) reader.nextDouble() else 0.0
                    while (reader.hasNext()) reader.skipValue(); reader.endArray()
                    if (idx % 2 == 0 || curPath.length() < 60) curPath.put(JSONArray().put(lon).put(lat)); idx++
                } else {
                    while (reader.hasNext() && paths.length() < 30) {
                        if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                            val sub = JSONArray(); reader.beginArray(); var si = 0
                            while (reader.hasNext()) {
                                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                    reader.beginArray()
                                    if (reader.hasNext() && reader.peek() == JsonToken.NUMBER) {
                                        val lon = reader.nextDouble(); val lat = if (reader.hasNext() && reader.peek() == JsonToken.NUMBER) reader.nextDouble() else 0.0
                                        while (reader.hasNext()) reader.skipValue()
                                        if (si % 2 == 0 || sub.length() < 60) sub.put(JSONArray().put(lon).put(lat)); si++
                                    } else while (reader.hasNext()) reader.skipValue()
                                    reader.endArray()
                                } else reader.skipValue()
                            }
                            reader.endArray(); if (sub.length() > 0) paths.put(sub)
                        } else reader.skipValue()
                    }
                    while (reader.hasNext()) reader.skipValue(); reader.endArray()
                }
            } else reader.skipValue()
        }
        reader.endArray(); if (curPath.length() > 0 && paths.length() < 30) paths.put(curPath)
        return paths
    }

    private fun buildInteractiveGeoJsonHtml(name: String, bytes: Long, featuresJson: String): String {
        val mb = String.format("%.2f MB", bytes / (1024.0 * 1024.0))
        val safe = featuresJson.replace("</", "<\\/")
        return """
            <!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1.0,user-scalable=no">
            <style>body{margin:0;background:#0d1117;color:#e6edf3;font-family:sans-serif;overflow:hidden;}#bar{display:flex;gap:6px;padding:6px;background:#161b22;align-items:center;}#bar input{flex:1;background:#0d1117;border:1px solid #30363d;color:#e6edf3;padding:4px 8px;border-radius:6px;}button{background:#21262d;color:#79c0ff;border:1px solid #30363d;border-radius:6px;padding:4px 9px;}#cv{display:block;width:100vw;height:52vh;background:#090c10;touch-action:none;}#info{height:30vh;overflow:auto;padding:10px;background:#161b22;border-top:1px solid #30363d;font-size:12px;}.kv{display:flex;justify-content:space-between;border-bottom:1px solid #21262d;padding:3px 0;}.k{color:#79c0ff;font-weight:bold;}.v{color:#e6edf3;margin-left:8px;}</style></head><body>
            <div id="bar"><input id="q" placeholder="Search feature..." oninput="findProp(this.value)"><button onclick="zoomBy(1.4)">+</button><button onclick="zoomBy(0.7)">−</button><button onclick="resetView()">Reset</button></div>
            <canvas id="cv"></canvas><div id="info">Tap any feature...</div>
            <script>const feats=$safe;const cv=document.getElementById('cv'),ctx=cv.getContext('2d'),info=document.getElementById('info');cv.width=window.innerWidth*2;cv.height=Math.floor(window.innerHeight*0.52)*2;let minX=180,maxX=-180,minY=90,maxY=-90,ptCnt=0,lnCnt=0,pgCnt=0;feats.forEach(f=>{if(f.t.includes('Point'))ptCnt++;else if(f.t.includes('Line'))lnCnt++;else pgCnt++;f.c.forEach(ring=>ring.forEach(pt=>{if(pt[0]<minX)minX=pt[0];if(pt[0]>maxX)maxX=pt[0];if(pt[1]<minY)minY=pt[1];if(pt[1]>maxY)maxY=pt[1];}));});if(minX>maxX){minX=0;maxX=1;minY=0;maxY=1;}let scale=1,offX=0,offY=0,selected=-1;function resetView(){scale=1;offX=0;offY=0;draw();}function zoomBy(k){scale*=k;draw();}function toScr(lon,lat){const pad=36,w=cv.width-pad*2,h=cv.height-pad*2,dx=Math.max(1e-7,maxX-minX),dy=Math.max(1e-7,maxY-minY),s=Math.min(w/dx,h/dy)*scale;return[cv.width/2+offX+(lon-(minX+maxX)/2)*s,cv.height/2+offY-(lat-(minY+maxY)/2)*s];}function draw(){ctx.clearRect(0,0,cv.width,cv.height);feats.forEach((f,idx)=>{const isSel=(idx===selected);ctx.strokeStyle=isSel?'#FFD700':(f.t.includes('Line')?'#58A6FF':(f.t.includes('Polygon')?'#D2A8FF':'#3FB950'));ctx.fillStyle=isSel?'rgba(255,215,0,0.35)':(f.t.includes('Polygon')?'rgba(210,168,255,0.16)':'#3FB950');ctx.lineWidth=isSel?5:2.2;f.c.forEach(ring=>{if(f.t.includes('Point')){ring.forEach(pt=>{const p=toScr(pt[0],pt[1]);ctx.beginPath();ctx.arc(p[0],p[1],isSel?10:6,0,Math.PI*2);ctx.fill();if(isSel)ctx.stroke();});}else{ctx.beginPath();ring.forEach((pt,i)=>{const p=toScr(pt[0],pt[1]);if(i===0)ctx.moveTo(p[0],p[1]);else ctx.lineTo(p[0],p[1]);});if(f.t.includes('Polygon')){ctx.closePath();ctx.fill();}ctx.stroke();}});});}function showFeature(idx){selected=idx;draw();const f=feats[idx];let h='<div style="color:#3FB950;font-weight:bold;margin-bottom:6px;">#'+(idx+1)+' • '+f.t+'</div>';for(const k in f.p)h+='<div class="kv"><span class="k">'+k+'</span><span class="v">'+f.p[k]+'</span></div>';info.innerHTML=h;}function findProp(q){if(!q){selected=-1;draw();return;}q=q.toLowerCase();for(let i=0;i<feats.length;i++)if(JSON.stringify(feats[i].p).toLowerCase().includes(q)){showFeature(i);break;}}let drag=false,sx=0,sy=0,moved=false;cv.addEventListener('pointerdown',e=>{drag=true;moved=false;sx=e.clientX;sy=e.clientY;});cv.addEventListener('pointermove',e=>{if(!drag)return;const dx=(e.clientX-sx)*2,dy=(e.clientY-sy)*2;if(Math.abs(dx)>6||Math.abs(dy)>6)moved=true;offX+=dx;offY+=dy;sx=e.clientX;sy=e.clientY;draw();});cv.addEventListener('pointerup',e=>{drag=false;if(moved)return;const rect=cv.getBoundingClientRect(),px=(e.clientX-rect.left)*(cv.width/rect.width),py=(e.clientY-rect.top)*(cv.height/rect.height);let best=-1,bestD=32;feats.forEach((f,idx)=>f.c.forEach(ring=>{for(let i=0;i<ring.length;i++){const a=toScr(ring[i][0],ring[i][1]);let d=Math.hypot(px-a[0],py-a[1]);if(d<bestD){bestD=d;best=idx;}}}));if(best>=0)showFeature(best);});info.innerHTML='<b>$name</b> ($mb) • Features: '+feats.length;draw();</script></body></html>
        """.trimIndent()
    }
}
