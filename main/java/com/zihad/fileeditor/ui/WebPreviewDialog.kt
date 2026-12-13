package com.zihad.fileeditor.ui

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Environment
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.*
import android.widget.*
import com.zihad.fileeditor.NativeEngine
import com.zihad.fileeditor.R
import java.io.File
import java.io.FileOutputStream

object WebPreviewDialog {

    @SuppressLint("SetJavaScriptEnabled")
    fun show(context: Context, filePath: String, contentText: String) {
        val file = File(filePath)
        val ext = file.extension.lowercase()
        val parentDir = file.parent ?: "/sdcard"
        val d = context.resources.displayMetrics.density

        var viewportMode = 0
        var useHttpServer = false
        var allowLan = false
        var activeDevTab = 0 // 0=Console, 1=Network, 2=Storage

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D1117"))
        }

        // Top File Badge + Real Icon Toolbar
        val topHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#161B22"))
            setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (4 * d).toInt())
        }
        topHeader.addView(ImageView(context).apply {
            setImageResource(ProjectTreeHelper.iconForFile(file))
            layoutParams = LinearLayout.LayoutParams((18 * d).toInt(), (18 * d).toInt())
        })
        val tvHeaderTitle = TextView(context).apply {
            text = " ${file.name}  •  ${ext.uppercase().ifEmpty { "PREVIEW" }}"
            textSize = 12.5f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#E6EDF3"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        topHeader.addView(tvHeaderTitle)

        val toolScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#161B22"))
            setPadding((8 * d).toInt(), (4 * d).toInt(), (8 * d).toInt(), (8 * d).toInt())
        }
        val toolBar = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        toolScroll.addView(toolBar)

        fun mkPill(iconRes: Int, label: String, accentHex: String = "#E6EDF3"): Pair<LinearLayout, TextView> {
            val pill = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding((10 * d).toInt(), (5 * d).toInt(), (10 * d).toInt(), (5 * d).toInt())
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#21262D")); setStroke((1 * d).toInt(), Color.parseColor("#30363D")); cornerRadius = 8f * d
                }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = (6 * d).toInt() }
            }
            pill.addView(ImageView(context).apply {
                setImageResource(iconRes)
                layoutParams = LinearLayout.LayoutParams((15 * d).toInt(), (15 * d).toInt())
            })
            val tv = TextView(context).apply {
                text = " $label"; textSize = 11f; setTextColor(Color.parseColor(accentHex))
            }
            pill.addView(tv)
            return pill to tv
        }

        val (btnViewport, tvViewport) = mkPill(R.drawable.ic_tools, "Mobile", "#79C0FF")
        val (btnServer, tvServer) = mkPill(R.drawable.ic_play, "Direct", "#3FB950")
        val (btnLan, tvLan) = mkPill(R.drawable.ic_tree_html, "LAN+QR", "#D2A8FF")
        val (btnInspect, _) = mkPill(R.drawable.ic_search, "Inspect", "#FFA657")
        val (btnSaveSnap, _) = mkPill(R.drawable.ic_save, "PNG/PDF", "#A5D6FF")
        val (btnExtOpen, _) = mkPill(R.drawable.ic_tree_code, "Browser", "#E6EDF3")

        toolBar.addView(btnViewport); toolBar.addView(btnServer); toolBar.addView(btnLan)
        toolBar.addView(btnInspect); toolBar.addView(btnSaveSnap); toolBar.addView(btnExtOpen)

        val consoleBuf = StringBuilder("Console ready...\n")
        val networkBuf = StringBuilder("Network monitor ready...\n")
        val storageBuf = StringBuilder("Tap Refresh Storage to inspect localStorage & cookies.\n")

        val devPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            setBackgroundColor(Color.parseColor("#161B22"))
        }

        val devTabBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding((6 * d).toInt(), (3 * d).toInt(), (6 * d).toInt(), (3 * d).toInt())
        }
        val devLogTv = TextView(context).apply {
            typeface = Typeface.MONOSPACE; textSize = 10f
            setTextColor(Color.parseColor("#79C0FF")); setBackgroundColor(Color.parseColor("#090C10"))
            setPadding((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt()); text = consoleBuf.toString()
        }
        val devScroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (100 * d).toInt())
            addView(devLogTv)
        }
        fun refreshDevView() {
            devLogTv.text = when (activeDevTab) {
                0 -> consoleBuf.toString()
                1 -> networkBuf.toString()
                else -> storageBuf.toString()
            }
            devScroll.post { devScroll.fullScroll(View.FOCUS_DOWN) }
        }

        val (tabCon, tvCon) = mkPill(R.drawable.ic_code, "Console", "#58A6FF")
        val (tabNet, tvNet) = mkPill(R.drawable.ic_tree_html, "Network", "#8B949E")
        val (tabSto, tvSto) = mkPill(R.drawable.ic_tree_config, "Storage", "#8B949E")
        val (tabClr, _) = mkPill(R.drawable.ic_delete, "Clear", "#FF7B72")
        fun selectDevTab(idx: Int) {
            activeDevTab = idx
            tvCon.setTextColor(Color.parseColor(if (idx == 0) "#58A6FF" else "#8B949E"))
            tvNet.setTextColor(Color.parseColor(if (idx == 1) "#58A6FF" else "#8B949E"))
            tvSto.setTextColor(Color.parseColor(if (idx == 2) "#58A6FF" else "#8B949E"))
            refreshDevView()
        }
        devTabBar.addView(tabCon); devTabBar.addView(tabNet); devTabBar.addView(tabSto); devTabBar.addView(tabClr)

        // Interactive JS Command Input Bar
        val jsBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding((6 * d).toInt(), (2 * d).toInt(), (6 * d).toInt(), (4 * d).toInt())
        }
        val etJs = EditText(context).apply {
            hint = "> JS Console Eval..."; textSize = 11f; typeface = Typeface.MONOSPACE; isSingleLine = true
            setTextColor(Color.parseColor("#E6EDF3")); setHintTextColor(Color.parseColor("#6E7681"))
            setBackgroundColor(Color.parseColor("#0D1117")); setPadding((6 * d).toInt(), (4 * d).toInt(), (6 * d).toInt(), (4 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val (btnRunJs, _) = mkPill(R.drawable.ic_play, "Run", "#3FB950")
        jsBar.addView(etJs); jsBar.addView(btnRunJs)

        devPanel.addView(devTabBar); devPanel.addView(devScroll); devPanel.addView(jsBar)

        val devToggleBar = TextView(context).apply {
            text = "▲ DevTools (Console, Net, Storage)"; textSize = 10f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#8B949E")); setBackgroundColor(Color.parseColor("#161B22"))
            setPadding(0, (3 * d).toInt(), 0, (3 * d).toInt())
            setOnClickListener {
                val open = devPanel.visibility == View.VISIBLE
                devPanel.visibility = if (open) View.GONE else View.VISIBLE
                text = if (open) "▲ DevTools (Console, Net, Storage)" else "▼ Hide DevTools"
            }
        }

        // webContainer fills all remaining screen space (weight = 1f)!
        val webContainer = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setBackgroundColor(Color.parseColor("#090C10"))
        }
        val webView = WebView(context).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL)
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true; settings.allowFileAccess = true
            webViewClient = object : WebViewClient() {
                override fun onLoadResource(view: WebView?, url: String?) {
                    if (url != null && !url.startsWith("data:")) {
                        networkBuf.append("[LOAD] ").append(url.take(90)).append('\n')
                        if (activeDevTab == 1) refreshDevView()
                    }
                }
                override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                    networkBuf.append("[HTTP ${errorResponse?.statusCode}] ${request?.url}\n")
                    if (activeDevTab == 1) refreshDevView()
                }
                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    networkBuf.append("[ERR] ${error?.description} -> ${request?.url}\n")
                    if (activeDevTab == 1) refreshDevView()
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(cm: ConsoleMessage): Boolean {
                    consoleBuf.append("[${cm.messageLevel().name} L${cm.lineNumber()}] ${cm.message()}\n")
                    if (activeDevTab == 0) refreshDevView()
                    return true
                }
            }
        }
        webContainer.addView(webView)

        fun renderContent() {
            if (useHttpServer) {
                val ok = NativeEngine.nativeStartHttpServerEx(parentDir, 8080, allowLan)
                if (ok) {
                    val ip = if (allowLan) NativeEngine.nativeGetLocalIp() else "127.0.0.1"
                    val url = "http://127.0.0.1:8080/${file.name}?t=${System.currentTimeMillis()}"
                    webView.loadUrl(url)
                    consoleBuf.append("[HTTP] Serving: http://$ip:8080/${file.name}\n"); refreshDevView()
                } else Toast.makeText(context, "Port 8080 busy", Toast.LENGTH_SHORT).show()
                return
            }
            val htmlToLoad = when (ext) {
                "css", "scss" -> buildCssShowcaseHtml(contentText, file.name)
                "json", "geojson", "topojson", "json5" -> buildJsonTreeHtml(contentText, file.name)
                "csv", "tsv" -> buildCsvTableHtml(contentText, file.name, ext == "tsv")
                "md", "markdown" -> markdownToHtml(contentText, file.name)
                "svg" -> buildSvgPreviewHtml(contentText, file.name)
                "js", "mjs" -> "<html><body style='background:#0d1117;color:#7ee787;font-family:monospace;padding:16px;'><h3>JS Sandbox: ${file.name}</h3><p>Check Console below.</p><script>try{\n$contentText\n}catch(e){console.error(e.toString());}</script></body></html>"
                else -> contentText
            }
            webView.loadDataWithBaseURL("file://$parentDir/", htmlToLoad, "text/html", "UTF-8", null)
        }

        tabCon.setOnClickListener { selectDevTab(0) }
        tabNet.setOnClickListener { selectDevTab(1) }
        tabSto.setOnClickListener {
            selectDevTab(2)
            webView.evaluateJavascript("(function(){return 'Cookies: '+document.cookie+'\\nlocalStorage: '+JSON.stringify(localStorage);})()") { r ->
                storageBuf.clear(); storageBuf.append(r?.replace("\\n", "\n") ?: "Empty"); refreshDevView()
            }
        }
        tabClr.setOnClickListener {
            if (activeDevTab == 0) consoleBuf.clear()
            else if (activeDevTab == 1) networkBuf.clear()
            else webView.evaluateJavascript("localStorage.clear();sessionStorage.clear();'Cleared!';") { storageBuf.clear(); storageBuf.append("Storage cleared!\n"); refreshDevView() }
            refreshDevView()
        }

        btnRunJs.setOnClickListener {
            val code = etJs.text.toString().trim(); if (code.isEmpty()) return@setOnClickListener
            selectDevTab(0)
            webView.evaluateJavascript(code) { res ->
                consoleBuf.append("> $code\n<= $res\n"); refreshDevView()
            }
            etJs.setText("")
        }

        btnViewport.setOnClickListener {
            viewportMode = (viewportMode + 1) % 3
            when (viewportMode) {
                0 -> {
                    tvViewport.text = " Mobile"
                    webView.layoutParams = (webView.layoutParams as FrameLayout.LayoutParams).apply { width = (360 * d).toInt().coerceAtMost(webContainer.width.takeIf { it > 0 } ?: 1080) }
                    webView.settings.useWideViewPort = false; webView.settings.loadWithOverviewMode = false; webView.settings.userAgentString = null
                }
                1 -> {
                    tvViewport.text = " Tablet"
                    webView.layoutParams = (webView.layoutParams as FrameLayout.LayoutParams).apply { width = ViewGroup.LayoutParams.MATCH_PARENT }
                    webView.settings.useWideViewPort = true; webView.settings.loadWithOverviewMode = true; webView.settings.userAgentString = null
                }
                else -> {
                    tvViewport.text = " Desktop"
                    webView.layoutParams = (webView.layoutParams as FrameLayout.LayoutParams).apply { width = ViewGroup.LayoutParams.MATCH_PARENT }
                    webView.settings.useWideViewPort = true; webView.settings.loadWithOverviewMode = true
                    webView.settings.userAgentString = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36"
                }
            }
            webView.requestLayout(); renderContent()
        }

        btnServer.setOnClickListener {
            useHttpServer = !useHttpServer
            tvServer.text = if (useHttpServer) " HTTP:8080" else " Direct"
            renderContent()
        }

        btnLan.setOnClickListener {
            allowLan = !allowLan
            useHttpServer = allowLan || useHttpServer
            tvServer.text = if (useHttpServer) " HTTP:8080" else " Direct"
            tvLan.text = if (allowLan) " LAN:ON" else " LAN+QR"
            renderContent()
            if (allowLan) {
                val url = "http://${NativeEngine.nativeGetLocalIp()}:8080/${file.name}"
                showQrCodeDialog(context, url)
            }
        }

        btnInspect.setOnClickListener {
            val js = "(function(){if(window._zInsp)return;window._zInsp=1;document.addEventListener('click',function(e){e.preventDefault();var el=e.target,cs=getComputedStyle(el),r=el.getBoundingClientRect();console.info('INSPECT <'+el.tagName.toLowerCase()+(el.id?'#'+el.id:'')+(el.className?'.'+el.className:'')+'> '+Math.round(r.width)+'x'+Math.round(r.height)+' color:'+cs.color+' bg:'+cs.backgroundColor+' font:'+cs.fontSize+' pad:'+cs.padding);},true);console.info('DOM Inspector Active — tap any element!');})();"
            selectDevTab(0); webView.evaluateJavascript(js, null)
        }

        btnSaveSnap.setOnClickListener {
            AlertDialog.Builder(context).setTitle("Export Preview")
                .setItems(arrayOf("Save PNG Screenshot to Downloads", "Print / Save as PDF")) { _, w ->
                    if (w == 0) {
                        try {
                            val bmp = Bitmap.createBitmap(webView.width.coerceAtLeast(1), webView.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                            webView.draw(Canvas(bmp))
                            val out = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "${file.nameWithoutExtension}_preview.png")
                            FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                            bmp.recycle()
                            Toast.makeText(context, "Saved: ${out.name}", Toast.LENGTH_LONG).show()
                        } catch (e: Exception) { Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_SHORT).show() }
                    } else {
                        val pm = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
                        pm.print(file.name, webView.createPrintDocumentAdapter(file.name), PrintAttributes.Builder().build())
                    }
                }.show()
        }

        btnExtOpen.setOnClickListener {
            if (useHttpServer) {
                try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:8080/${file.name}"))) } catch (_: Exception) {}
            } else ExtensionManager.openInExternalApp(context, file)
        }

        root.addView(topHeader); root.addView(toolScroll); root.addView(webContainer); root.addView(devToggleBar); root.addView(devPanel)
        renderContent()

        val dlg = AlertDialog.Builder(context)
            .setView(root)
            .setPositiveButton("Refresh", null)
            .setNegativeButton("Close") { _, _ -> if (NativeEngine.nativeIsHttpServerRunning()) NativeEngine.nativeStopHttpServer() }
            .create()
        dlg.setOnShowListener {
            val dm = context.resources.displayMetrics
            dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, (dm.heightPixels * 0.98f).toInt())
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { renderContent() }
        }
        dlg.setOnDismissListener { if (NativeEngine.nativeIsHttpServerRunning()) NativeEngine.nativeStopHttpServer() }
        dlg.show()
    }

    private fun showQrCodeDialog(context: Context, url: String) {
        val bmp = generateQrBitmap(url)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#161B22")); setPadding(36, 32, 36, 24)
        }
        if (bmp != null) {
            box.addView(ImageView(context).apply { setImageBitmap(bmp); layoutParams = LinearLayout.LayoutParams(540, 540) })
        }
        box.addView(TextView(context).apply {
            text = "Scan from another phone/PC on same Wi-Fi:\n$url"; textSize = 12f
            setTextColor(Color.parseColor("#79C0FF")); gravity = Gravity.CENTER; setPadding(0, 16, 0, 0)
        })
        AlertDialog.Builder(context).setTitle("LAN Live QR Share").setView(box).setPositiveButton("OK", null).show()
    }

    // Pure Offline QR Code Encoder (Version 2/3/4 Level-L, Mask 0, up to 78 chars)
    private fun generateQrBitmap(text: String): Bitmap? {
        val data = text.toByteArray(Charsets.UTF_8)
        val (ver, cap, eccLen) = when {
            data.size <= 32 -> Triple(2, 34, 10)
            data.size <= 53 -> Triple(3, 55, 15)
            data.size <= 78 -> Triple(4, 80, 20)
            else -> return null
        }
        val size = 17 + ver * 4
        val bits = ArrayList<Int>(cap * 8)
        fun pushBits(v: Int, count: Int) { for (i in count - 1 downTo 0) bits.add((v ushr i) and 1) }
        pushBits(0b0100, 4); pushBits(data.size, 8)
        for (b in data) pushBits(b.toInt() and 0xFF, 8)
        for (k in 0 until minOf(4, cap * 8 - bits.size)) bits.add(0)
        while (bits.size % 8 != 0) bits.add(0)
        var padIdx = 0
        while (bits.size < cap * 8) { pushBits(if (padIdx % 2 == 0) 0xEC else 0x11, 8); padIdx++ }

        val dataBytes = IntArray(cap) { i ->
            var v = 0; for (b in 0..7) v = (v shl 1) or bits[i * 8 + b]; v
        }
        val exp = IntArray(512); val log = IntArray(256)
        var x = 1
        for (i in 0 until 255) { exp[i] = x; exp[i + 255] = x; log[x] = i; x = if (x and 0x80 != 0) ((x shl 1) xor 0x11D) and 0xFF else x shl 1 }
        fun gfMul(a: Int, b: Int) = if (a == 0 || b == 0) 0 else exp[(log[a] + log[b]) % 255]
        var gen = intArrayOf(1)
        for (i in 0 until eccLen) {
            val nxt = IntArray(gen.size + 1)
            for (j in gen.indices) { nxt[j] = nxt[j] xor gen[j]; nxt[j + 1] = nxt[j + 1] xor gfMul(gen[j], exp[i]) }
            gen = nxt
        }
        val rem = IntArray(cap + eccLen)
        System.arraycopy(dataBytes, 0, rem, 0, cap)
        for (i in 0 until cap) {
            val factor = rem[i]
            if (factor != 0) for (j in gen.indices) rem[i + j] = rem[i + j] xor gfMul(gen[j], factor)
        }
        val allCodewords = dataBytes + rem.copyOfRange(cap, cap + eccLen)

        val mod = Array(size) { IntArray(size) { -1 } } // -1=free, 0=white, 1=black
        val fixed = Array(size) { BooleanArray(size) }
        fun setMod(r: Int, c: Int, black: Boolean) { if (r in 0 until size && c in 0 until size) { mod[r][c] = if (black) 1 else 0; fixed[r][c] = true } }
        fun drawFinder(r0: Int, c0: Int) {
            for (dr in -1..7) for (dc in -1..7) {
                val rr = r0 + dr; val cc = c0 + dc
                if (rr !in 0 until size || cc !in 0 until size) continue
                val b = (dr in 0..6 && dc in 0..6) && (dr == 0 || dr == 6 || dc == 0 || dc == 6 || (dr in 2..4 && dc in 2..4))
                setMod(rr, cc, b)
            }
        }
        drawFinder(0, 0); drawFinder(0, size - 7); drawFinder(size - 7, 0)
        val ac = size - 7
        for (dr in -2..2) for (dc in -2..2) setMod(ac + dr, ac + dc, kotlin.math.abs(dr) == 2 || kotlin.math.abs(dc) == 2 || (dr == 0 && dc == 0))
        for (i in 8 until size - 8) { setMod(6, i, i % 2 == 0); setMod(i, 6, i % 2 == 0) }
        setMod(size - 8, 8, true)

        val fmt = 0x77C4 // Level-L Mask-0
        val fCoords1 = arrayOf(8 to 0, 8 to 1, 8 to 2, 8 to 3, 8 to 4, 8 to 5, 8 to 7, 8 to 8, 7 to 8, 5 to 8, 4 to 8, 3 to 8, 2 to 8, 1 to 8, 0 to 8)
        for (i in 0 until 15) {
            val bit = ((fmt ushr (14 - i)) and 1) == 1
            setMod(fCoords1[i].first, fCoords1[i].second, bit)
            if (i < 7) setMod(size - 1 - i, 8, bit) else setMod(8, size - 15 + i, bit)
        }

        val stream = ArrayList<Int>(allCodewords.size * 8)
        for (cw in allCodewords) for (b in 7 downTo 0) stream.add((cw ushr b) and 1)
        var sIdx = 0; var col = size - 1; var up = true
        while (col > 0) {
            if (col == 6) col--
            for (step in 0 until size) {
                val r = if (up) size - 1 - step else step
                for (dc in 0..1) {
                    val cc = col - dc
                    if (!fixed[r][cc]) {
                        val b = if (sIdx < stream.size) stream[sIdx++] else 0
                        mod[r][cc] = b xor (if ((r + cc) % 2 == 0) 1 else 0)
                    }
                }
            }
            up = !up; col -= 2
        }

        val scale = 12; val qz = 2; val imgSz = (size + qz * 2) * scale
        val bmp = Bitmap.createBitmap(imgSz, imgSz, Bitmap.Config.RGB_565)
        bmp.eraseColor(Color.WHITE)
        val cnv = Canvas(bmp); val p = android.graphics.Paint().apply { color = Color.BLACK }
        for (r in 0 until size) for (c in 0 until size) {
            if (mod[r][c] == 1) cnv.drawRect(((c + qz) * scale).toFloat(), ((r + qz) * scale).toFloat(), ((c + qz + 1) * scale).toFloat(), ((r + qz + 1) * scale).toFloat(), p)
        }
        return bmp
    }

    private fun buildCssShowcaseHtml(css: String, title: String) = """
        <!DOCTYPE html><html><head><title>$title</title><style>
        body{font-family:sans-serif;padding:18px;background:#0d1117;color:#e6edf3;}
        $css
        </style></head><body>
        <div class="card container box"><h1>Heading H1 • $title</h1><h2>Subheading H2</h2>
        <p>Live CSS Preview paragraph with <a href="#">Sample Link</a> and <code>inline code</code>.</p>
        <button class="btn button">Primary Button</button> <input placeholder="Sample Input..." />
        <ul><li>List Item One</li><li>List Item Two</li></ul></div></body></html>
    """.trimIndent()

    private fun buildJsonTreeHtml(raw: String, title: String): String {
        val safe = raw.take(300000).replace("</", "<\\/")
        return """
            <!DOCTYPE html><html><head><title>$title</title><style>
            body{margin:0;background:#0d1117;color:#e6edf3;font-family:monospace;padding:10px;font-size:12px;}
            #s{width:94%;padding:7px;background:#161b22;border:1px solid #30363d;color:#e6edf3;border-radius:6px;margin-bottom:8px;}
            details{margin-left:14px;border-left:1px dashed #30363d;padding-left:8px;}
            summary{cursor:pointer;color:#7ee787;padding:2px 0;}
            .k{color:#79c0ff;} .v{color:#a5d6ff;} .n{color:#ffa657;}
            </style></head><body>
            <input id="s" placeholder="Filter JSON keys/values..." oninput="draw(this.value)">
            <div id="tree"></div>
            <script>
            let data; try{data=JSON.parse(${org.json.JSONObject.quote(safe)});}catch(e){document.getElementById('tree').innerText='Invalid JSON: '+e;}
            function render(val,key,q){
              if(val!==null && typeof val==='object'){
                const keys=Object.keys(val); const isArr=Array.isArray(val);
                let inner=''; keys.slice(0,250).forEach(k=>{inner+=render(val[k],k,q);});
                return '<details open><summary>'+key+(isArr?' ['+keys.length+']':' {'+keys.length+'}')+'</summary>'+inner+'</details>';
              }
              const vs=String(val);
              if(q && !String(key).toLowerCase().includes(q) && !vs.toLowerCase().includes(q)) return '';
              return '<div style="margin-left:14px;"><span class="k">'+key+'</span>: <span class="'+(typeof val==='number'?'n':'v')+'">'+vs.replace(/</g,'&lt;')+'</span></div>';
            }
            function draw(q){ if(data!==undefined) document.getElementById('tree').innerHTML=render(data,'root',(q||'').toLowerCase()); }
            draw('');
            </script></body></html>
        """.trimIndent()
    }

    private fun buildCsvTableHtml(raw: String, title: String, isTsv: Boolean): String {
        val delim = if (isTsv) '\t' else ','
        val rows = raw.lines().filter { it.isNotBlank() }.take(400)
        val sb = StringBuilder()
        rows.forEachIndexed { idx, ln ->
            val cols = ln.split(delim)
            sb.append("<tr>")
            cols.forEach { c ->
                val esc = c.trim().replace("<", "&lt;").replace(">", "&gt;")
                sb.append(if (idx == 0) "<th onclick='sortCol(${cols.indexOf(c)})'>$esc ⇅</th>" else "<td>$esc</td>")
            }
            sb.append("</tr>")
        }
        return """
            <!DOCTYPE html><html><head><title>$title</title><style>
            body{margin:0;background:#0d1117;color:#e6edf3;font-family:sans-serif;padding:8px;font-size:12px;}
            input{width:95%;padding:6px;background:#161b22;border:1px solid #30363d;color:#e6edf3;border-radius:6px;margin-bottom:8px;}
            table{border-collapse:collapse;width:100%;} th,td{border:1px solid #30363d;padding:6px 8px;text-align:left;}
            th{background:#161b22;color:#58a6ff;position:sticky;top:0;cursor:pointer;} tr:nth-child(even){background:#11161d;}
            </style></head><body>
            <input placeholder="Filter table rows..." oninput="flt(this.value)">
            <table id="t">$sb</table>
            <script>
            function flt(q){q=q.toLowerCase();const trs=document.querySelectorAll('#t tr');for(let i=1;i<trs.length;i++){trs[i].style.display=trs[i].innerText.toLowerCase().includes(q)?'':'none';}}
            let asc=true;
            function sortCol(c){asc=!asc;const tb=document.getElementById('t'),rows=Array.from(tb.rows).slice(1);rows.sort((a,b)=>asc?a.cells[c].innerText.localeCompare(b.cells[c].innerText):b.cells[c].innerText.localeCompare(a.cells[c].innerText));rows.forEach(r=>tb.appendChild(r));}
            </script></body></html>
        """.trimIndent()
    }

    private fun buildSvgPreviewHtml(svg: String, title: String) = """
        <!DOCTYPE html><html><head><title>$title</title><style>
        body{margin:0;min-height:100vh;display:flex;flex-direction:column;align-items:center;justify-content:center;
        background-color:#0d1117;background-image:linear-gradient(45deg,#161b22 25%,transparent 25%),linear-gradient(-45deg,#161b22 25%,transparent 25%),linear-gradient(45deg,transparent 75%,#161b22 75%),linear-gradient(-45deg,transparent 75%,#161b22 75%);
        background-size:24px 24px;background-position:0 0,0 12px,12px -12px,-12px 0;}
        #box{transition:transform 0.15s;} .bar{position:fixed;top:8px;right:8px;display:flex;gap:6px;}
        button{background:#21262d;color:#79c0ff;border:1px solid #30363d;padding:5px 10px;border-radius:6px;}
        </style></head><body>
        <div class="bar"><button onclick="z*=1.3;u()">+</button><button onclick="z/=1.3;u()">−</button><button onclick="z=1;u()">100%</button></div>
        <div id="box">$svg</div>
        <script>let z=1;function u(){document.getElementById('box').style.transform='scale('+z+')';}</script></body></html>
    """.trimIndent()

    private fun markdownToHtml(md: String, title: String): String {
        val sb = StringBuilder(); var inCode = false; var inTable = false
        for (raw in md.lines()) {
            val line = raw.replace("<", "&lt;").replace(">", "&gt;")
            if (line.trim().startsWith("```")) {
                inCode = !inCode
                sb.append(if (inCode) "<div class='cb'><button onclick=\"navigator.clipboard&&navigator.clipboard.writeText(this.nextSibling.innerText)\">Copy</button><pre><code>" else "</code></pre></div>")
                continue
            }
            if (inCode) { sb.append(line).append("\n"); continue }
            if (line.trim().startsWith("|") && line.trim().endsWith("|")) {
                if (line.contains("---")) continue
                if (!inTable) { sb.append("<table>"); inTable = true }
                val cells = line.trim().trim('|').split('|')
                sb.append("<tr>"); cells.forEach { sb.append("<td>${it.trim()}</td>") }; sb.append("</tr>"); continue
            } else if (inTable) { sb.append("</table>"); inTable = false }

            when {
                line.startsWith("### ") -> sb.append("<h3>").append(line.drop(4)).append("</h3>")
                line.startsWith("## ") -> sb.append("<h2>").append(line.drop(3)).append("</h2>")
                line.startsWith("# ") -> sb.append("<h1>").append(line.drop(2)).append("</h1>")
                line.startsWith("- [x] ") -> sb.append("<div>☑ ").append(line.drop(6)).append("</div>")
                line.startsWith("- [ ] ") -> sb.append("<div>☐ ").append(line.drop(6)).append("</div>")
                line.startsWith("- ") || line.startsWith("* ") -> sb.append("<li>").append(line.drop(2)).append("</li>")
                line.startsWith("> ") -> sb.append("<blockquote>").append(line.drop(2)).append("</blockquote>")
                line.isBlank() -> sb.append("<br>")
                else -> sb.append("<p>").append(line.replace(Regex("\\*\\*(.+?)\\*\\*"), "<b>$1</b>").replace(Regex("\\*(.+?)\\*"), "<i>$1</i>").replace(Regex("`(.+?)`"), "<code>$1</code>")).append("</p>")
            }
        }
        if (inTable) sb.append("</table>")
        return "<html><head><title>$title</title><style>body{background:#0d1117;color:#e6edf3;font-family:sans-serif;padding:16px;line-height:1.6;}h1,h2,h3{color:#58a6ff;border-bottom:1px solid #30363d;padding-bottom:4px;}code{background:#161b22;padding:2px 6px;border-radius:4px;color:#a5d6ff;}pre{background:#161b22;padding:12px;border-radius:8px;overflow:auto;}table{border-collapse:collapse;width:100%;margin:8px 0;}td{border:1px solid #30363d;padding:6px;}blockquote{border-left:3px solid #58a6ff;padding-left:10px;color:#8b949e;margin:6px 0;}.cb{position:relative;}.cb button{position:absolute;top:6px;right:6px;background:#21262d;color:#79c0ff;border:1px solid #30363d;border-radius:4px;font-size:10px;}</style></head><body>$sb</body></html>"
    }
}
