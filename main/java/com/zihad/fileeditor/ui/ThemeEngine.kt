package com.zihad.fileeditor.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import com.zihad.fileeditor.db.EditorDatabase
import java.io.File

data class EditorTheme(
    val id: String,
    val name: String,
    val bg: Int,
    val surface: Int,
    val gutterBg: Int,
    val gutterText: Int,
    val text: Int,
    val activeLineBg: Int,
    val indentGuide: Int,
    val bracketBg: Int,
    val kw: Int,
    val str: Int,
    val num: Int,
    val comment: Int,
    val tag: Int,
    val attr: Int,
    val css: Int,
    val variable: Int,
    val key: Int,
    val heading: Int,
    val accent: Int
)

object ThemeEngine {
    val themes = listOf(
        EditorTheme("github_dark", "GitHub Dark",
            Color.parseColor("#0D1117"), Color.parseColor("#161B22"), Color.parseColor("#0B0F14"), Color.parseColor("#6E7681"),
            Color.parseColor("#E6EDF3"), Color.parseColor("#161D26"), Color.parseColor("#21262D"), Color.parseColor("#264F78"),
            Color.parseColor("#FF7B72"), Color.parseColor("#A5D6FF"), Color.parseColor("#79C0FF"), Color.parseColor("#8B949E"),
            Color.parseColor("#FF7B72"), Color.parseColor("#79C0FF"), Color.parseColor("#D2A8FF"), Color.parseColor("#FFA657"),
            Color.parseColor("#7EE787"), Color.parseColor("#58A6FF"), Color.parseColor("#58A6FF")),
        EditorTheme("dracula", "Dracula",
            Color.parseColor("#282A36"), Color.parseColor("#21222C"), Color.parseColor("#232530"), Color.parseColor("#6272A4"),
            Color.parseColor("#F8F8F2"), Color.parseColor("#343746"), Color.parseColor("#44475A"), Color.parseColor("#44475A"),
            Color.parseColor("#FF79C6"), Color.parseColor("#F1FA8C"), Color.parseColor("#BD93F9"), Color.parseColor("#6272A4"),
            Color.parseColor("#FF79C6"), Color.parseColor("#50FA7B"), Color.parseColor("#8BE9FD"), Color.parseColor("#FFB86C"),
            Color.parseColor("#8BE9FD"), Color.parseColor("#BD93F9"), Color.parseColor("#BD93F9")),
        EditorTheme("one_dark", "One Dark Pro",
            Color.parseColor("#282C34"), Color.parseColor("#21252B"), Color.parseColor("#23272E"), Color.parseColor("#5C6370"),
            Color.parseColor("#ABB2BF"), Color.parseColor("#2C313C"), Color.parseColor("#3B4048"), Color.parseColor("#3E4451"),
            Color.parseColor("#C678DD"), Color.parseColor("#98C379"), Color.parseColor("#D19A66"), Color.parseColor("#5C6370"),
            Color.parseColor("#E06C75"), Color.parseColor("#D19A66"), Color.parseColor("#56B6C2"), Color.parseColor("#E5C07B"),
            Color.parseColor("#E06C75"), Color.parseColor("#61AFEF"), Color.parseColor("#61AFEF")),
        EditorTheme("monokai", "Monokai Pro",
            Color.parseColor("#272822"), Color.parseColor("#1E1F1C"), Color.parseColor("#22231E"), Color.parseColor("#75715E"),
            Color.parseColor("#F8F8F2"), Color.parseColor("#3E3D32"), Color.parseColor("#49483E"), Color.parseColor("#49483E"),
            Color.parseColor("#F92672"), Color.parseColor("#E6DB74"), Color.parseColor("#AE81FF"), Color.parseColor("#75715E"),
            Color.parseColor("#F92672"), Color.parseColor("#A6E22E"), Color.parseColor("#66D9EF"), Color.parseColor("#FD971F"),
            Color.parseColor("#A6E22E"), Color.parseColor("#66D9EF"), Color.parseColor("#A6E22E")),
        EditorTheme("nord", "Nord",
            Color.parseColor("#2E3440"), Color.parseColor("#242933"), Color.parseColor("#272C36"), Color.parseColor("#616E88"),
            Color.parseColor("#ECEFF4"), Color.parseColor("#3B4252"), Color.parseColor("#434C5E"), Color.parseColor("#4C566A"),
            Color.parseColor("#81A1C1"), Color.parseColor("#A3BE8C"), Color.parseColor("#B48EAD"), Color.parseColor("#616E88"),
            Color.parseColor("#81A1C1"), Color.parseColor("#8FBCBB"), Color.parseColor("#88C0D0"), Color.parseColor("#EBCB8B"),
            Color.parseColor("#88C0D0"), Color.parseColor("#81A1C1"), Color.parseColor("#88C0D0")),
        EditorTheme("amoled", "AMOLED Pure Black",
            Color.parseColor("#000000"), Color.parseColor("#0A0D12"), Color.parseColor("#05070A"), Color.parseColor("#555E68"),
            Color.parseColor("#E6EDF3"), Color.parseColor("#121820"), Color.parseColor("#1C222B"), Color.parseColor("#1F4B7A"),
            Color.parseColor("#FF7B72"), Color.parseColor("#A5D6FF"), Color.parseColor("#79C0FF"), Color.parseColor("#7D8590"),
            Color.parseColor("#FF7B72"), Color.parseColor("#79C0FF"), Color.parseColor("#D2A8FF"), Color.parseColor("#FFA657"),
            Color.parseColor("#7EE787"), Color.parseColor("#58A6FF"), Color.parseColor("#58A6FF")),
        EditorTheme("light", "GitHub Light",
            Color.parseColor("#FFFFFF"), Color.parseColor("#F6F8FA"), Color.parseColor("#F0F2F5"), Color.parseColor("#6E7781"),
            Color.parseColor("#24292F"), Color.parseColor("#EFF4FA"), Color.parseColor("#D0D7DE"), Color.parseColor("#BBDFFF"),
            Color.parseColor("#CF222E"), Color.parseColor("#0A3069"), Color.parseColor("#0550AE"), Color.parseColor("#6E7781"),
            Color.parseColor("#116329"), Color.parseColor("#0550AE"), Color.parseColor("#8250DF"), Color.parseColor("#953800"),
            Color.parseColor("#116329"), Color.parseColor("#0969DA"), Color.parseColor("#0969DA"))
    )

    var current: EditorTheme = themes[0]
    var currentTypeface: Typeface = Typeface.MONOSPACE
    var currentFontName: String = "Monospace (Default)"

    fun loadSaved(context: Context, db: EditorDatabase) {
        val tid = db.getPref("editor_theme", "github_dark")
        current = themes.firstOrNull { it.id == tid } ?: themes[0]
        loadFont(context, db.getPref("editor_font", "monospace"))
    }

    fun setTheme(db: EditorDatabase, id: String) {
        current = themes.firstOrNull { it.id == id } ?: themes[0]
        db.setPref("editor_theme", current.id)
    }

    fun getAvailableFonts(context: Context): List<Pair<String, String>> {
        val list = mutableListOf(
            "monospace" to "Monospace (System)",
            "sans" to "Sans Serif",
            "serif" to "Serif"
        )
        try {
            context.assets.list("fonts")?.filter { it.endsWith(".ttf") || it.endsWith(".otf") }?.forEach {
                list.add("asset:$it" to it.substringBeforeLast('.'))
            }
        } catch (_: Exception) {}
        val sdFonts = File("/sdcard/Fonts")
        if (sdFonts.exists() && sdFonts.isDirectory) {
            sdFonts.listFiles()?.filter { it.extension.lowercase() in setOf("ttf", "otf") }?.take(15)?.forEach {
                list.add("file:${it.absolutePath}" to "${it.nameWithoutExtension} (SD)")
            }
        }
        return list
    }

    fun loadFont(context: Context, key: String) {
        currentTypeface = try {
            when {
                key == "sans" -> { currentFontName = "Sans Serif"; Typeface.SANS_SERIF }
                key == "serif" -> { currentFontName = "Serif"; Typeface.SERIF }
                key.startsWith("asset:") -> {
                    val fn = key.removePrefix("asset:")
                    currentFontName = fn
                    Typeface.createFromAsset(context.assets, "fonts/$fn")
                }
                key.startsWith("file:") -> {
                    val f = File(key.removePrefix("file:"))
                    currentFontName = f.nameWithoutExtension
                    if (f.exists()) Typeface.createFromFile(f) else Typeface.MONOSPACE
                }
                else -> { currentFontName = "Monospace"; Typeface.MONOSPACE }
            }
        } catch (_: Exception) {
            currentFontName = "Monospace"
            Typeface.MONOSPACE
        }
    }
}
