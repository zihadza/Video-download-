package com.zihad.fileeditor.ui

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.zihad.fileeditor.R
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.regex.Pattern

object ProExtraTools {

    fun showBanglaUserManual(context: Context) {
        val dUri = loadDrawableAsBase64(context, "zihad")
        val html = buildUserManualHtml(dUri)
        val manualFile = File(context.filesDir, "zihad_user_manual.html")
        manualFile.writeText(html, Charsets.UTF_8)
        WebPreviewDialog.show(context, manualFile.absolutePath, html)
    }

    private fun loadDrawableAsBase64(context: Context, resName: String): String {
        return try {
            val resId = context.resources.getIdentifier(resName, "drawable", context.packageName)
            if (resId != 0) {
                val bmp = android.graphics.BitmapFactory.decodeResource(context.resources, resId)
                if (bmp != null) {
                    val baos = java.io.ByteArrayOutputStream()
                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 95, baos)
                    "data:image/png;base64," + android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP)
                } else ""
            } else ""
        } catch (_: Exception) { "" }
    }

    fun showRegexPlayground(context: Context, onInsertPattern: (String) -> Unit) {
        val d = context.resources.displayMetrics.density
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#0D1117")); setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (10 * d).toInt()) }
        val etPat = EditText(context).apply { hint = "Regex pattern e.g. \\b\\w+@\\w+\\.\\w+\\b"; typeface = Typeface.MONOSPACE; setTextColor(Color.parseColor("#79C0FF")); setHintTextColor(Color.parseColor("#6E7681")); setBackgroundColor(Color.parseColor("#161B22")); setPadding(20, 14, 20, 14) }
        val etSample = EditText(context).apply { hint = "Test string..."; setText("Contact: zihad@example.com or dev@test.org"); minLines = 3; typeface = Typeface.MONOSPACE; setTextColor(Color.parseColor("#E6EDF3")); setBackgroundColor(Color.parseColor("#161B22")); setPadding(20, 14, 20, 14) }
        val tvRes = TextView(context).apply { textSize = 12f; typeface = Typeface.MONOSPACE; setTextColor(Color.parseColor("#7EE787")); setPadding(6, 12, 6, 6) }

        fun eval() {
            val pat = etPat.text.toString(); val txt = etSample.text.toString()
            if (pat.isEmpty()) { tvRes.text = "Enter a regex pattern above"; return }
            try {
                val m = Pattern.compile(pat).matcher(txt)
                val sp = SpannableString(txt); var cnt = 0; val groups = StringBuilder()
                while (m.find() && cnt < 50) {
                    cnt++
                    if (m.start() < m.end()) sp.setSpan(BackgroundColorSpan(Color.parseColor("#66E3B341")), m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    groups.append("#$cnt: \"${m.group()}\"\n")
                }
                tvRes.setTextColor(Color.parseColor("#7EE787"))
                tvRes.text = "Matches: $cnt\n$groups"
                etSample.setTextKeepState(sp)
            } catch (e: Exception) {
                tvRes.setTextColor(Color.parseColor("#FF7B72"))
                tvRes.text = "Regex Error: ${e.message}"
            }
        }
        val tw = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { eval() }
        }
        etPat.addTextChangedListener(tw); etSample.addTextChangedListener(tw)
        box.addView(etPat); box.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(1, 14) }); box.addView(etSample); box.addView(ScrollView(context).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 300); addView(tvRes) })
        AlertDialog.Builder(context).setTitle("Live Regex Playground").setView(box)
            .setPositiveButton("Insert Regex") { _, _ -> val p = etPat.text.toString(); if (p.isNotEmpty()) onInsertPattern(p) }
            .setNegativeButton("Close", null).show()
    }

    fun showCssGradientBuilder(context: Context, onInsertCss: (String) -> Unit) {
        val d = context.resources.displayMetrics.density
        var angle = 135; var r1 = 88; var g1 = 166; var b1 = 255; var r2 = 210; var g2 = 168; var b2 = 255; var blur = 20
        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#0D1117")); setPadding((18 * d).toInt(), (16 * d).toInt(), (18 * d).toInt(), (12 * d).toInt()) }
        val preview = View(context).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (95 * d).toInt()) }
        val tvCss = TextView(context).apply { typeface = Typeface.MONOSPACE; textSize = 11.5f; setTextColor(Color.parseColor("#A5D6FF")); setPadding(0, 14, 0, 14) }

        fun refresh() {
            val c1 = Color.rgb(r1, g1, b1); val c2 = Color.rgb(r2, g2, b2)
            val h1 = String.format("#%02X%02X%02X", r1, g1, b1); val h2 = String.format("#%02X%02X%02X", r2, g2, b2)
            preview.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(c1, c2)).apply { cornerRadius = 12f * d }
            tvCss.text = "background: linear-gradient(${angle}deg, $h1, $h2);\nbox-shadow: 0 8px ${blur}px rgba(0, 0, 0, 0.35);"
        }
        fun slider(lbl: String, max: Int, init: Int, onChg: (Int) -> Unit) = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            val t = TextView(context).apply { text = "$lbl:$init"; width = (72 * d).toInt(); textSize = 11f; setTextColor(Color.LTGRAY) }
            val sb = SeekBar(context).apply {
                this.max = max; progress = init; layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) { t.text = "$lbl:$p"; onChg(p); refresh() }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            }
            addView(t); addView(sb)
        }
        refresh()
        root.addView(preview); root.addView(tvCss)
        root.addView(slider("Angle", 360, angle) { angle = it })
        root.addView(slider("C1 R", 255, r1) { r1 = it }); root.addView(slider("C1 G", 255, g1) { g1 = it }); root.addView(slider("C1 B", 255, b1) { b1 = it })
        root.addView(slider("C2 R", 255, r2) { r2 = it }); root.addView(slider("C2 G", 255, g2) { g2 = it }); root.addView(slider("C2 B", 255, b2) { b2 = it })
        root.addView(slider("Shadow", 60, blur) { blur = it })

        AlertDialog.Builder(context).setTitle("CSS Gradient & Shadow Builder").setView(ScrollView(context).apply { addView(root) })
            .setPositiveButton("Insert CSS") { _, _ -> onInsertCss(tvCss.text.toString()) }
            .setNegativeButton("Close", null).show()
    }

    fun showTemplateStudio(context: Context, targetDir: File, onCreateAndOpen: (File) -> Unit) {
        val templates = listOf(
            Triple("HTML5 Responsive Landing", "index.html", "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n  <meta charset=\"UTF-8\">\n  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">\n  <title>Zihad App</title>\n  <style>body{font-family:sans-serif;background:#0d1117;color:#e6edf3;padding:24px;}</style>\n</head>\n<body>\n  <h1>Hello World!</h1>\n</body>\n</html>"),
            Triple("PHP JSON REST API", "api.php", "<?php\nheader('Content-Type: application/json; charset=utf-8');\n\$method = \$_SERVER['REQUEST_METHOD'];\necho json_encode(['ok' => true, 'method' => \$method]);\n?>"),
            Triple("Python Fast CLI Script", "app.py", "import json\n\ndef main():\n    print(\"Running Python...\")\n\nif __name__ == \"__main__\":\n    main()\n"),
            Triple("C++ Competitive / Fast I/O", "main.cpp", "#include <bits/stdc++.h>\nusing namespace std;\n\nint main() {\n    ios::sync_with_stdio(false);\n    cin.tie(nullptr);\n    return 0;\n}\n"),
            Triple("Kotlin Android Helper", "Helper.kt", "package com.example.app\n\nobject Helper {\n    fun greet(name: String): String = \"Hello, \$name!\"\n}\n")
        )
        val items = templates.mapIndexed { i, t -> TreeActionItem(i, "${t.first} (${t.second})", ProjectTreeHelper.iconForFile(File(t.second))) }
        ProjectTreeHelper.showIconActionDialog(context, "Boilerplate Template Studio", items) { w ->
            val t = templates[w]
            val inp = EditText(context).apply { setText(t.second) }
            AlertDialog.Builder(context).setTitle("Create ${t.first}").setView(inp)
                .setPositiveButton("Create") { _, _ ->
                    val name = inp.text.toString().trim().ifEmpty { t.second }
                    val f = File(targetDir, name); f.parentFile?.mkdirs(); f.writeText(t.third, Charsets.UTF_8)
                    onCreateAndOpen(f)
                }.setNegativeButton("Cancel", null).show()
        }
    }

    fun showQuickConverter(context: Context, initialText: String = "") {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#0D1117")); setPadding(30, 24, 30, 16) }
        val etIn = EditText(context).apply { hint = "Paste text to encode/hash..."; setText(initialText); minLines = 3; setTextColor(Color.parseColor("#E6EDF3")); setBackgroundColor(Color.parseColor("#161B22")); setPadding(18, 14, 18, 14) }
        val tvOut = TextView(context).apply { typeface = Typeface.MONOSPACE; textSize = 11.5f; setTextColor(Color.parseColor("#79C0FF")); setPadding(6, 16, 6, 6) }
        fun update(mode: Int) {
            val s = etIn.text.toString()
            tvOut.text = try {
                when (mode) {
                    0 -> Base64.encodeToString(s.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    1 -> String(Base64.decode(s.trim(), Base64.DEFAULT), Charsets.UTF_8)
                    2 -> URLEncoder.encode(s, "UTF-8")
                    3 -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
                    else -> s.toByteArray(Charsets.UTF_8).joinToString(" ") { "%02X".format(it) }
                }
            } catch (e: Exception) { "Error: ${e.message}" }
        }
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 12, 0, 0) }
        listOf("B64 Enc" to 0, "B64 Dec" to 1, "URL" to 2, "SHA256" to 3, "Hex" to 4).forEach { (lbl, m) ->
            row.addView(Button(context).apply { text = lbl; textSize = 10f; layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f); setOnClickListener { update(m) } })
        }
        box.addView(etIn); box.addView(row); box.addView(ScrollView(context).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 320); addView(tvOut) })
        AlertDialog.Builder(context).setTitle("Hash / Base64 / Hex Converter").setView(box)
            .setPositiveButton("Copy Result") { _, _ ->
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("conv", tvOut.text.toString()))
                Toast.makeText(context, "Copied!", Toast.LENGTH_SHORT).show()
            }.setNegativeButton("Close", null).show()
    }
    private fun buildUserManualHtml(imageSrcUri: String = ""): String {
        return """<!DOCTYPE html>
<html lang="bn">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0, user-scalable=no">
  <title>Zihad File Editor — User Manual & Developer Profile</title>
  <style>
    :root {
      --bg: #090d16;
      --card-bg: #131b2e;
      --card-border: #202d4a;
      --accent: #58a6ff;
      --accent-glow: rgba(88, 166, 255, 0.35);
      --green: #3fb950;
      --green-glow: rgba(63, 185, 80, 0.3);
      --gold: #ffd700;
      --purple: #bc8cff;
      --text: #f0f6fc;
      --subtext: #8b949e;
    }
    * { box-sizing: border-box; margin: 0; padding: 0; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Helvetica Neue", sans-serif; }
    body { background: var(--bg); color: var(--text); padding: 14px; line-height: 1.6; overflow-x: hidden; }

    /* Developer Hero Banner */
    .hero-card {
      position: relative;
      background: linear-gradient(135deg, #10192e 0%, #16233d 50%, #0d1627 100%);
      border: 1px solid var(--card-border);
      border-radius: 20px;
      padding: 24px 18px;
      text-align: center;
      margin-bottom: 20px;
      box-shadow: 0 12px 36px rgba(0,0,0,0.5), 0 0 24px var(--accent-glow);
      overflow: hidden;
      animation: fadeIn 0.6s ease-out;
    }
    .hero-card::before {
      content: "";
      position: absolute;
      top: -50%; left: -50%;
      width: 200%; height: 200%;
      background: radial-gradient(circle, rgba(88,166,255,0.08) 0%, transparent 60%);
      pointer-events: none;
    }

    /* Glowing Profile Image Ring */
    .avatar-wrapper {
      position: relative;
      width: 110px; height: 110px;
      margin: 0 auto 14px auto;
      display: flex; align-items: center; justify-content: center;
    }
    .avatar-ring {
      position: absolute;
      width: 100%; height: 100%;
      border-radius: 50%;
      background: conic-gradient(#58a6ff, #3fb950, #bc8cff, #ffd700, #58a6ff);
      animation: rotateRing 4s linear infinite;
      box-shadow: 0 0 20px rgba(88, 166, 255, 0.6);
    }
    .profile-img, .avatar-fallback {
      position: relative;
      width: 100px; height: 100px;
      border-radius: 50%;
      object-fit: cover;
      background: #0d1117;
      border: 3px solid #0d1117;
      z-index: 2;
    }
    .avatar-fallback {
      display: flex; align-items: center; justify-content: center;
      font-size: 32px; font-weight: 800;
      color: #79c0ff;
      background: linear-gradient(135deg, #1f3a5f, #161b22);
    }

    .dev-name { font-size: 22px; font-weight: 800; color: #ffffff; letter-spacing: 0.5px; margin-bottom: 3px; }
    .dev-badge {
      display: inline-flex; align-items: center; gap: 5px;
      background: rgba(88,166,255,0.15); border: 1px solid rgba(88,166,255,0.3);
      color: #79c0ff; font-size: 11.5px; font-weight: 700;
      padding: 3px 10px; border-radius: 20px; margin-bottom: 8px;
    }
    .dev-slogan { font-size: 12.5px; color: var(--subtext); margin-bottom: 14px; max-width: 440px; margin-left: auto; margin-right: auto; line-height: 1.5; }
    .dev-meta {
      display: flex; flex-wrap: wrap; justify-content: center; gap: 10px;
      font-size: 12px; color: #c9d1d9; margin-bottom: 16px;
    }
    .meta-item { display: inline-flex; align-items: center; gap: 5px; background: rgba(255,255,255,0.05); padding: 4px 10px; border-radius: 8px; }

    /* Real Vector Social Links */
    .social-grid {
      display: flex; flex-wrap: wrap; justify-content: center; gap: 8px;
    }
    .social-btn {
      display: inline-flex; align-items: center; gap: 7px;
      padding: 7px 13px; border-radius: 10px;
      font-size: 11.5px; font-weight: 600; text-decoration: none;
      color: #fff; background: rgba(255,255,255,0.08); border: 1px solid rgba(255,255,255,0.12);
      transition: all 0.2s ease;
    }
    .social-btn:active { transform: scale(0.95); }
    .btn-github { background: #24292e; border-color: #444d56; }
    .btn-whatsapp { background: #128c7e; border-color: #25d366; }
    .btn-telegram { background: #0088cc; border-color: #29b6f6; }
    .btn-facebook { background: #1877f2; border-color: #4267b2; }
    .btn-email { background: #ea4335; border-color: #f28b82; }

    /* Interactive Search & Filter */
    .search-box {
      width: 100%; padding: 11px 16px; border-radius: 12px;
      background: var(--card-bg); border: 1px solid var(--card-border);
      color: var(--text); font-size: 13.5px; margin-bottom: 14px;
      box-shadow: 0 4px 14px rgba(0,0,0,0.3); outline: none;
    }
    .search-box:focus { border-color: var(--accent); box-shadow: 0 0 12px var(--accent-glow); }

    .tag-bar {
      display: flex; gap: 6px; overflow-x: auto; padding-bottom: 12px; margin-bottom: 12px;
      scrollbar-width: none;
    }
    .tag-bar::-webkit-scrollbar { display: none; }
    .tab-chip {
      padding: 6px 13px; border-radius: 20px; font-size: 11.5px; font-weight: 700;
      background: var(--card-bg); border: 1px solid var(--card-border); color: var(--subtext);
      cursor: pointer; white-space: nowrap; transition: all 0.2s;
    }
    .tab-chip.active { background: var(--accent); color: #0d1117; border-color: var(--accent); }

    /* Feature Cards */
    .card {
      background: var(--card-bg); border: 1px solid var(--card-border);
      border-radius: 14px; padding: 16px; margin-bottom: 14px;
      box-shadow: 0 4px 16px rgba(0,0,0,0.25);
      animation: fadeInUp 0.4s ease-out;
    }
    .card-title {
      display: flex; align-items: center; gap: 8px;
      font-size: 15px; font-weight: 800; color: #58a6ff; margin-bottom: 10px;
      border-bottom: 1px solid rgba(88,166,255,0.18); padding-bottom: 6px;
    }
    .card-title svg { width: 19px; height: 19px; fill: currentColor; }

    /* Table & Code */
    table { width: 100%; border-collapse: collapse; margin: 10px 0; font-size: 12px; }
    th, td { border: 1px solid var(--card-border); padding: 8px 10px; text-align: left; }
    th { background: #162035; color: var(--accent); }
    tr:nth-child(even) { background: rgba(255,255,255,0.02); }

    .code-box {
      position: relative; background: #070a12; border: 1px solid #1a243b;
      border-radius: 8px; padding: 10px 12px; font-family: monospace; font-size: 11.5px;
      color: #79c0ff; margin: 8px 0; overflow-x: auto;
    }
    .copy-btn {
      position: absolute; top: 6px; right: 6px;
      background: #1f2e4d; border: 1px solid #30446e; color: #c9d1d9;
      font-size: 10px; font-weight: 600; padding: 3px 8px; border-radius: 6px;
      cursor: pointer;
    }

    ul, ol { padding-left: 20px; font-size: 12.5px; color: #d0d7de; }
    li { margin-bottom: 6px; }

    /* Keyframes */
    @keyframes rotateRing { 0% { transform: rotate(0deg); } 100% { transform: rotate(360deg); } }
    @keyframes fadeIn { from { opacity: 0; transform: translateY(-10px); } to { opacity: 1; transform: translateY(0); } }
    @keyframes fadeInUp { from { opacity: 0; transform: translateY(12px); } to { opacity: 1; transform: translateY(0); } }
  </style>
</head>
<body>

  <!-- Developer Profile Hero Card -->
  <div class="hero-card" id="profile-sec">
    <div class="avatar-wrapper">
      <div class="avatar-ring"></div>
      <img src="${if (imageSrcUri.isNotEmpty()) imageSrcUri else "file:///storage/emulated/0/zihad.png"}" 
           onerror="this.onerror=null; this.src='file:///storage/emulated/0/Pictures/zihad.png'; this.onerror=function(){this.style.display='none'; document.getElementById('avatar-fallback').style.display='flex';};" 
           alt="MD ZIHAD HOSSEN" class="profile-img">
      <div id="avatar-fallback" class="avatar-fallback" style="display:none;">ZH</div>
    </div>

    <h1 class="dev-name">MD ZIHAD HOSSEN</h1>
    <div class="dev-badge">
      <svg style="width:13px;height:13px;fill:currentColor;" viewBox="0 0 24 24"><path d="M9 16.17L4.83 12l-1.42 1.41L9 19 21 7l-1.41-1.41z"/></svg>
      Verified Lead Systems Developer
    </div>
    
    <p class="dev-slogan">
      “Empowering Mobile Developers with Blazing Fast C++ Native Speed on Android — পিসির মতো কোডিং ও ফাইল পাওয়ারহাউস এখন আপনার হাতের মুঠোয়।”
    </p>

    <div class="dev-meta">
      <span class="meta-item">
        <svg style="width:14px;height:14px;fill:#ff7b72;" viewBox="0 0 24 24"><path d="M12 2C8.13 2 5 5.13 5 9c0 5.25 7 13 7 13s7-7.75 7-13c0-3.87-3.13-7-7-7zm0 9.5a2.5 2.5 0 0 1 0-5 2.5 2.5 0 0 1 0 5z"/></svg>
        Sonatola, Bogura, Bangladesh 🇧🇩
      </span>
      <span class="meta-item">
        <svg style="width:14px;height:14px;fill:#79c0ff;" viewBox="0 0 24 24"><path d="M20 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zm0 4l-8 5-8-5V6l8 5 8-5v2z"/></svg>
        zihaddhorm@gmail.com
      </span>
    </div>

    <!-- Official Social Action Buttons with Real Vector SVGs -->
    <div class="social-grid">
      <a href="https://github.com/zihadza" class="social-btn btn-github">
        <svg style="width:15px;height:15px;fill:#fff;" viewBox="0 0 24 24"><path d="M12 0C5.37 0 0 5.37 0 12c0 5.31 3.435 9.795 8.205 11.385.6.105.825-.255.825-.57 0-.285-.015-1.23-.015-2.235-3.015.555-3.795-.735-4.035-1.41-.135-.345-.72-1.41-1.23-1.695-.42-.225-1.02-.78-.015-.795.945-.015 1.62.87 1.845 1.23 1.08 1.815 2.805 1.305 3.495.99.105-.78.42-1.305.765-1.605-2.67-.3-5.46-1.335-5.46-5.925 0-1.305.465-2.385 1.23-3.225-.12-.3-.54-1.53.12-3.18 0 0 1.005-.315 3.3 1.23.96-.27 1.98-.405 3-.405s2.04.135 3 .405c2.295-1.56 3.3-1.23 3.3-1.23.66 1.65.24 2.88.12 3.18.765.84 1.23 1.905 1.23 3.225 0 4.605-2.805 5.625-5.475 5.925.435.375.81 1.095.81 2.22 0 1.605-.015 2.895-.015 3.3 0 .315.225.69.825.57A12.02 12.02 0 0 0 24 12c0-6.63-5.37-12-12-12z"/></svg>
        GitHub
      </a>
      <a href="https://wa.me/8801833471558" class="social-btn btn-whatsapp">
        <svg style="width:15px;height:15px;fill:#fff;" viewBox="0 0 24 24"><path d="M17.472 14.382c-.301-.15-1.78-.878-2.056-.978-.276-.1-.476-.15-.676.15-.2.301-.776.978-.952 1.178-.175.2-.351.226-.652.075-.301-.15-1.27-.468-2.42-1.494-.894-.798-1.498-1.784-1.674-2.085-.175-.301-.019-.464.131-.614.136-.135.301-.351.451-.527.15-.175.2-.301.301-.501.1-.2.05-.376-.025-.526-.075-.15-.676-1.63-.927-2.232-.244-.587-.492-.507-.676-.516-.175-.01-.376-.01-.577-.01-.2 0-.526.075-.802.376-.276.301-1.053 1.028-1.053 2.508 0 1.48 1.078 2.909 1.229 3.11.15.2 2.122 3.24 5.141 4.544.718.31 1.278.495 1.716.634.721.23 1.378.197 1.898.12.579-.087 1.78-.727 2.03-1.43.251-.702.251-1.304.176-1.43-.075-.126-.276-.201-.577-.352zM12 2a9.93 9.93 0 0 0-8.52 15.06L2 22l5.06-1.44A9.93 9.93 0 1 0 12 2z"/></svg>
        WhatsApp
      </a>
      <a href="https://t.me/zihaddhorm1234" class="social-btn btn-telegram">
        <svg style="width:15px;height:15px;fill:#fff;" viewBox="0 0 24 24"><path d="M12 0C5.373 0 0 5.373 0 12s5.373 12 12 12 12-5.373 12-12S18.627 0 12 0zm5.894 8.221l-1.97 9.28c-.145.658-.537.818-1.084.508l-3-2.21-1.446 1.394c-.16.16-.295.295-.605.295l.213-3.053 5.56-5.023c.242-.213-.054-.333-.373-.121l-6.871 4.326-2.962-.924c-.643-.204-.657-.643.136-.953l11.57-4.461c.537-.194 1.006.131.832.942z"/></svg>
        Telegram
      </a>
      <a href="https://www.facebook.com/share/1A8hhYRfDw/" class="social-btn btn-facebook">
        <svg style="width:15px;height:15px;fill:#fff;" viewBox="0 0 24 24"><path d="M24 12.073c0-6.627-5.373-12-12-12s-12 5.373-12 12c0 5.99 4.388 10.954 10.125 11.854v-8.385H7.078v-3.47h3.047V9.43c0-3.007 1.792-4.669 4.533-4.669 1.312 0 2.686.235 2.686.235v2.953H15.83c-1.491 0-1.956.925-1.956 1.874v2.25h3.328l-.532 3.47h-2.796v8.385C19.612 23.027 24 18.062 24 12.073z"/></svg>
        Facebook
      </a>
      <a href="mailto:zihaddhorm@gmail.com" class="social-btn btn-email">
        <svg style="width:15px;height:15px;fill:#fff;" viewBox="0 0 24 24"><path d="M20 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zm0 4l-8 5-8-5V6l8 5 8-5v2z"/></svg>
        Email
      </a>
    </div>
  </div>

  <!-- Live Search Bar -->
  <input type="text" id="search" class="search-box" placeholder="🔍 সার্চ করুন (যেমন: Canvas, Grep, PDF, Shortcut, Tab)..." oninput="filterCards()">

  <!-- Tag Bar Filter -->
  <div class="tag-bar">
    <div class="tab-chip active" onclick="filterTag('all', this)">সব নির্দেশিকা (All)</div>
    <div class="tab-chip" onclick="filterTag('canvas', this)">⚡ 120FPS Canvas</div>
    <div class="tab-chip" onclick="filterTag('manager', this)">📂 ফাইল ম্যানেজার</div>
    <div class="tab-chip" onclick="filterTag('preview', this)">🌐 Live Preview</div>
    <div class="tab-chip" onclick="filterTag('tools', this)">🛠️ Pro Tools</div>
    <div class="tab-chip" onclick="filterTag('shortcut', this)">⌨️ শর্টকাট</div>
  </div>

  <!-- SECTION: 120 FPS Canvas -->
  <div class="card" data-cat="canvas">
    <div class="card-title">
      <svg viewBox="0 0 24 24"><path d="M7 2v11h3v9l7-12h-4l4-8z"/></svg>
      ১. 120 FPS Custom Canvas এডিটর ইঞ্জিন
    </div>
    <p>সাধারণ EditText-এর ভারী লেআউট বাদ দিয়ে পুরো এডিটরটি সরাসরি <b>Android GPU Canvas</b>-এ লাইভ রেন্ডার হয়।</p>
    <ul>
      <li><b>কোনো 120-লাইন লিমিট নেই</b>: ফাইল ১ লাইনের হোক বা ৫,০০,০০০ লাইনের (২০০+ MB), স্ক্রলে এক ফোঁটাও ল্যাগ বা জাম্প নেই।</li>
      <li><b>Pinch-to-Zoom</b>: দুই আঙুল দিয়ে জুম ইন/আউট করে ফন্ট সাইজ সাথে সাথে বাড়ানো-কমানো যায়।</li>
      <li><b>Word Wrap (Wrap✓)</b>: লম্বা কোড লাইন সুন্দরভাবে ভেঙে নিচে নামে, অথচ বাম পাশের লাইন নম্বর একদম সমান থাকে।</li>
      <li><b>Rainbow Brackets & Glow</b>: <code>{ }</code>, <code>( )</code>, <code>[ ]</code> প্রতিটি ব্র্যাকেটের পাশে কার্সর রাখলে রঙিন বক্সে জোড়া হাইলাইট হয়।</li>
      <li><b>Inline Color Swatch</b>: কোডে <code>#58A6FF</code>-এর মতো হেক্স কালার থাকলে নিচে রঙের ডট দেখায়—ট্যাপ করলেই Color Picker খুলে যায়।</li>
      <li><b>Selection 💧 Magnifier</b>: টেক্সট সিলেক্ট করার হ্যান্ডেল টানলে আঙুলের ওপরে ম্যাগনিফায়ার জুম লেন্স ভেসে ওঠে।</li>
      <li><b>Gutter ট্যাপ (★ Bookmark)</b>: বাম পাশের লাইন নম্বরে চাপলেই ওই লাইনে স্টার বুকমার্ক যোগ হয়।</li>
    </ul>
  </div>

  <!-- SECTION: File Manager & 200 Days Sync -->
  <div class="card" data-cat="manager">
    <div class="card-title">
      <svg viewBox="0 0 24 24"><path d="M10 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2z"/></svg>
      ২. ফাইল ম্যানেজার ও ২০০ দিনের পার্মানেন্ট ট্যাব সিঙ্ক
    </div>
    <p>Sidebar-এ রয়েছে আধুনিক ফাইল নেভিগেশন ও স্বয়ংক্রিয় সেফটি গার্ড:</p>
    <ul>
      <li><b>🏠 Internal রুট</b>: অপ্রয়োজনীয় <code>/storage/emulated/0</code>-এর বদলে সরাসরি ইন্টারনাল স্টোরেজ থেকে শুরু।</li>
      <li><b>Instant Live Search</b>: সার্চ বক্সে শুধু লিখলেই কারেন্ট ফোল্ডার ও পুরো স্টোরেজে রিয়েল-টাইম ফাইল/ফোল্ডার দেখাবে।</li>
      <li><b>২০০ দিনের পার্মানেন্ট ট্যাব কানেকশন</b>: অ্যাপ বন্ধ বা ২০০ দিন পরে খুললেও আপনার খোলা ট্যাবগুলো আসল ফাইল ও আগের কার্সর লাইনে কানেক্টেড থাকবে।</li>
      <li><b>আনসেভড ● ডট</b>: যে ট্যাবে পরিবর্তন করে এখনো সেভ করেননি, তার নামের পাশে কমলা <b>●</b> ডট জ্বলবে।</li>
      <li><b>ফাইল/ফোল্ডার লং-প্রেস মেনু</b>: Duplicate Here, Copy Path, Zip Here, Share, Checksum (MD5/SHA256), Grep Search, এবং Safe Trash Bin।</li>
    </ul>
  </div>

  <!-- SECTION: Live Preview Pro -->
  <div class="card" data-cat="preview">
    <div class="card-title">
      <svg viewBox="0 0 24 24"><path d="M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm-1 17.93c-3.95-.49-7-3.85-7-7.93 0-.62.08-1.21.21-1.79L9 15v1c0 1.1.9 2 2 2v1.93zm6.9-2.54c-.26-.81-1-1.39-1.9-1.39h-1v-3c0-.55-.45-1-1-1H8v-2h2c.55 0 1-.45 1-1V7h2c1.1 0 2-.9 2-2v-.41c2.93 1.19 5 4.06 5 7.41 0 2.08-.8 3.97-2.1 5.39z"/></svg>
      ৩. Pro Live Preview & Web DevTools
    </div>
    <ul>
      <li><b>সব ফরম্যাটে প্রিভিউ</b>: HTML, CSS (অটো ডেমো UI পেজ), JSON (সার্চেবল ট্রি), CSV (সর্টেবল টেবিল), Markdown (GitHub স্টাইল টেবিল ও কোড কপি), ও SVG।</li>
      <li><b>Device Presets</b>: Mobile (360px), Tablet (768px), Desktop (1280px)।</li>
      <li><b>LAN + Offline QR Share</b>: Wi-Fi-এ এক ক্লিকে অফলাইন কিউআর কোড জেনারেট করে পিসি বা অন্য ফোনে লাইভ ওয়েবসাইট দেখানো।</li>
      <li><b>Mini Chrome DevTools</b>: <code>Console</code> (লাইভ <code>> JS Command</code> ইনপুট), <code>Network 404</code> মনিটর ও <code>Storage/Cookies</code> ক্লিনার।</li>
      <li><b>Export</b>: প্রিভিউ-এর সরাসরি PNG স্ক্রিনশট বা PDF হিসেবে প্রিন্ট।</li>
    </ul>
  </div>

  <!-- SECTION: Pro Tools -->
  <div class="card" data-cat="tools">
    <div class="card-title">
      <svg viewBox="0 0 24 24"><path d="M22.7 19l-9.1-9.1c.9-2.3.4-5-1.5-6.9-2-2-5-2.4-7.4-1.3L9 6 6 9 1.6 4.7C.4 7.1.9 10.1 2.9 12.1c1.9 1.9 4.6 2.4 6.9 1.5l9.1 9.1c.4.4 1 .4 1.4 0l2.3-2.3c.5-.4.5-1.1.1-1.4z"/></svg>
      ৪. প্রো ডেভেলপার টুলস
    </div>
    <ul>
      <li><b>Project-Wide Grep (C++)</b>: পুরো প্রজেক্ট ফোল্ডারের সব ফাইলের ভেতরের টেক্সট খোঁজা।</li>
      <li><b>APK / ZIP Explorer & AXML Decoder</b>: APK-এর ভেতরের বাইনারি <code>AndroidManifest.xml</code> অটো ডিকোড করে আসল XML ও <code>@string/...</code> দেখানো।</li>
      <li><b>High-DPI Bangla PDF Viewer</b>: ২.৫x রেজোলিউশনে যেকোনো বাংলা ফন্টের বই ও ডকুমেন্টে Pinch-to-Zoom, Slider ও Night Mode।</li>
      <li><b>Visual Colored Diff</b>: দুটি ফাইলের লাইন-বাই-লাইন সবুজ (+) ও লাল (-) তুলনা।</li>
      <li><b>Local History (Time Machine)</b>: প্রতিবার Save করার সময় SQLite-এ GZIP ব্যাকআপ রাখা।</li>
      <li><b>Live Regex Playground & CSS Gradient Builder</b>: রিয়েল-টাইম প্যাটার্ন টেস্টিং ও ভিজ্যুয়াল CSS জেনারেটর।</li>
    </ul>
  </div>

  <!-- SECTION: Keyboard & Symbol Bar Shortcuts -->
  <div class="card" data-cat="shortcut">
    <div class="card-title">
      <svg viewBox="0 0 24 24"><path d="M20 5H4c-1.1 0-1.99.9-1.99 2L2 17c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2zm-9 3h2v2h-2V8zm0 3h2v2h-2v-2zM8 8h2v2H8V8zm0 3h2v2H8v-2zm-1 2H5v-2h2v2zm0-3H5V8h2v2zm9 7H8v-2h8v2zm0-4h-2v-2h2v2zm0-3h-2V8h2v2zm3 3h-2v-2h2v2zm0-3h-2V8h2v2z"/></svg>
      ৫. শর্টকাট ও সিম্বল বার গাইড
    </div>
    <table>
      <tr><th>বাটন / কী</th><th>কাজ</th></tr>
      <tr><td><code>⬌ (Glide)</code></td><td>আঙুল স্লাইড করে ল্যাপটপ ট্র্যাকপ্যাডের মতো নিখুঁত কার্সর সরানো</td></tr>
      <tr><td><code>All / Ctrl+A</code></td><td>পুরো ফাইল ১ মুহূর্তে সিলেক্ট করা</td></tr>
      <tr><td><code>Clip</code></td><td>শেষ ২০টি কপি/কাট হওয়া ক্লিপবোর্ড হিস্ট্রি থেকে পেস্ট</td></tr>
      <tr><td><code>@Out</code></td><td>ফাইলের সব ফাংশন, ক্লাস ও JSON Key লিস্ট থেকে জাম্প</td></tr>
      <tr><td><code>Zen</code></td><td>সব টুলবার লুকিয়ে ফুলস্ক্রিন ফোকাস মোডে কোডিং</td></tr>
      <tr><td><code>Dup / Ctrl+D</code></td><td>বর্তমান লাইন ডুপ্লিকেট করা</td></tr>
      <tr><td><code>// / Ctrl+/</code></td><td>সিলেক্ট করা লাইন কমেন্ট / আনকমেন্ট করা</td></tr>
      <tr><td><code>Ctrl+S / F / Z / Y</code></td><td>Save, Find in File, Undo, Redo</td></tr>
    </table>
  </div>

  <script>
    function copyText(btn, txt) {
      navigator.clipboard && navigator.clipboard.writeText(txt);
      btn.innerText = "✓ Copied!";
      setTimeout(() => { btn.innerText = "Copy"; }, 1500);
    }
    function filterCards() {
      const q = document.getElementById('search').value.toLowerCase();
      const cards = document.querySelectorAll('.card');
      cards.forEach(c => {
        c.style.display = c.innerText.toLowerCase().includes(q) ? 'block' : 'none';
      });
    }
    function filterTag(cat, el) {
      document.querySelectorAll('.tab-chip').forEach(c => c.classList.remove('active'));
      el.classList.add('active');
      const cards = document.querySelectorAll('.card');
      cards.forEach(c => {
        if (cat === 'all' || c.getAttribute('data-cat') === cat) c.style.display = 'block';
        else c.style.display = 'none';
      });
    }
  </script>
</body>
</html>"""
    }
}
