package com.zihad.fileeditor.ui

import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan

data class ColorSpanToken(val start: Int, val end: Int, val color: Int)

object SyntaxHighlighter {

    private val keywords = hashSetOf(
        "fun", "val", "var", "class", "object", "interface", "if", "else", "elif", "for", "while", "do",
        "switch", "case", "break", "continue", "return", "import", "package", "from", "as", "def", "lambda",
        "async", "await", "try", "catch", "except", "finally", "throw", "throws", "new", "this", "super",
        "extends", "implements", "public", "private", "protected", "static", "final", "void", "int", "long",
        "float", "double", "boolean", "bool", "char", "string", "String", "auto", "const", "struct",
        "include", "define", "namespace", "using", "function", "let", "echo", "print", "println",
        "SELECT", "FROM", "WHERE", "INSERT", "UPDATE", "DELETE", "CREATE", "TABLE", "JOIN", "ORDER", "GROUP",
        "true", "false", "null", "None", "self", "override", "data", "companion", "lateinit", "require", "include_once"
    )

    private val htaccessKeywords = hashSetOf(
        "RewriteEngine", "RewriteRule", "RewriteCond", "RewriteBase", "Options", "AllowOverride",
        "Order", "Allow", "Deny", "Require", "SetEnv", "Header", "Redirect", "ErrorDocument",
        "DirectoryIndex", "AuthType", "AuthName", "FilesMatch", "IfModule", "AddType", "ExpiresActive", "On", "Off"
    )

    fun highlightToSpannable(text: String, fileName: String): CharSequence {
        if (text.isEmpty() || text.length > 1200 || text.indexOf('\uFFFD') >= 0) return text
        val tokens = computeTokens(text, fileName)
        if (tokens.isEmpty()) return text
        val sp = SpannableString(text)
        for (t in tokens) sp.setSpan(ForegroundColorSpan(t.color), t.start, t.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return sp
    }

    fun applyToEditable(editable: Editable, fileName: String) {
        if (editable.length > 24000) return
        applyTokens(editable, computeTokens(editable, fileName))
    }

    fun applyTokens(editable: Editable, tokens: List<ColorSpanToken>) {
        applyTokensInRange(editable, tokens, 0, editable.length)
    }

    fun applyTokensInRange(editable: Editable, tokens: List<ColorSpanToken>, rangeStart: Int, rangeEnd: Int) {
        val len = editable.length
        val rs = rangeStart.coerceIn(0, len)
        val re = rangeEnd.coerceIn(rs, len)
        val old = editable.getSpans(rs, re, ForegroundColorSpan::class.java)
        for (span in old) editable.removeSpan(span)
        for (t in tokens) {
            if (t.start in rs until t.end && t.end <= re) {
                editable.setSpan(ForegroundColorSpan(t.color), t.start, t.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    fun computeTokens(text: CharSequence, fileName: String): List<ColorSpanToken> =
        computeTokensForSlice(text, 0, fileName)

    fun computeTokensForSlice(text: CharSequence, baseOffset: Int, fileName: String): List<ColorSpanToken> {
        val n = text.length
        if (n == 0 || n > 20000) return emptyList()
        val th = ThemeEngine.current
        val lower = fileName.lowercase()
        val isMarkup = lower.endsWith(".html") || lower.endsWith(".htm") || lower.endsWith(".xml") ||
                       lower.endsWith(".svg") || lower.endsWith(".php") || lower.endsWith(".xhtml")
        val isCss = lower.endsWith(".css") || lower.endsWith(".scss") || lower.endsWith(".sass") || lower.endsWith(".less")
        val isHtaccess = lower.endsWith(".htaccess") || lower.endsWith(".conf") || lower.endsWith(".env") || lower.endsWith(".ini")
        val isMarkdown = lower.endsWith(".md") || lower.endsWith(".markdown")
        val isJson = lower.endsWith(".json") || lower.endsWith(".geojson") || lower.endsWith(".json5")
        val isPhp = lower.endsWith(".php") || lower.endsWith(".phtml")
        val supportsHashComment = !isMarkdown && !isCss && !isMarkup

        val out = ArrayList<ColorSpanToken>(minOf(512, n / 6 + 16))
        var i = 0
        var inHtmlTag = false

        while (i < n && out.size < 1800) {
            val c = text[i]
            if (isMarkdown && c == '#' && (i == 0 || text[i - 1] == '\n')) {
                var end = i; while (end < n && text[end] != '\n') end++
                out.add(ColorSpanToken(baseOffset + i, baseOffset + end, th.heading)); i = end; continue
            }
            if (isMarkup && c == '<' && i + 3 < n && text[i + 1] == '!' && text[i + 2] == '-' && text[i + 3] == '-') {
                var end = i + 4
                while (end + 2 < n && !(text[end] == '-' && text[end + 1] == '-' && text[end + 2] == '>')) end++
                end = if (end + 2 < n) end + 3 else n
                out.add(ColorSpanToken(baseOffset + i, baseOffset + end, th.comment)); i = end; continue
            }
            if (c == '/' && i + 1 < n && text[i + 1] == '/') {
                var end = i + 2; while (end < n && text[end] != '\n') end++
                out.add(ColorSpanToken(baseOffset + i, baseOffset + end, th.comment)); i = end; continue
            }
            if (c == '/' && i + 1 < n && text[i + 1] == '*') {
                var end = i + 2
                while (end + 1 < n && !(text[end] == '*' && text[end + 1] == '/')) end++
                end = if (end + 1 < n) end + 2 else n
                out.add(ColorSpanToken(baseOffset + i, baseOffset + end, th.comment)); i = end; continue
            }
            if (supportsHashComment && c == '#') {
                var end = i + 1; while (end < n && text[end] != '\n') end++
                out.add(ColorSpanToken(baseOffset + i, baseOffset + end, th.comment)); i = end; continue
            }
            if ((isCss || isMarkup) && c == '#') {
                var end = i + 1; while (end < n && isHex(text[end])) end++
                if (end - i - 1 in 3..8) { out.add(ColorSpanToken(baseOffset + i, baseOffset + end, th.css)); i = end; continue }
            }
            if (c == '"' || c == '\'' || c == '`') {
                val quote = c; var end = i + 1
                while (end < n) {
                    val sc = text[end]
                    if (sc == '\\') { end += 2; continue }
                    if (sc == quote) { end++; break }
                    if (sc == '\n' && quote != '`') break
                    end++
                }
                val safeEnd = minOf(end, n)
                var color = th.str
                if (isJson && quote == '"') {
                    var k = safeEnd; while (k < n && (text[k] == ' ' || text[k] == '\t')) k++
                    if (k < n && text[k] == ':') color = th.key
                }
                out.add(ColorSpanToken(baseOffset + i, baseOffset + safeEnd, color)); i = safeEnd; continue
            }
            if (isMarkup && c == '<' && i + 1 < n && (text[i + 1].isLetter() || text[i + 1] == '/' || text[i + 1] == '?' || text[i + 1] == '!')) {
                inHtmlTag = true
                var end = i + 1; if (end < n && (text[end] == '/' || text[end] == '?')) end++
                while (end < n && (text[end].isLetterOrDigit() || text[end] == ':' || text[end] == '-' || text[end] == '_')) end++
                out.add(ColorSpanToken(baseOffset + i, baseOffset + end, th.tag)); i = end; continue
            }
            if (isMarkup && inHtmlTag) {
                if (c == '/' && i + 1 < n && text[i + 1] == '>') { out.add(ColorSpanToken(baseOffset + i, baseOffset + i + 2, th.tag)); inHtmlTag = false; i += 2; continue }
                if (c == '>') { out.add(ColorSpanToken(baseOffset + i, baseOffset + i + 1, th.tag)); inHtmlTag = false; i++; continue }
            }
            if (isPhp && c == '$' && i + 1 < n && (text[i + 1].isLetter() || text[i + 1] == '_')) {
                var end = i + 2; while (end < n && (text[end].isLetterOrDigit() || text[end] == '_')) end++
                out.add(ColorSpanToken(baseOffset + i, baseOffset + end, th.variable)); i = end; continue
            }
            if (c.isDigit() && (i == 0 || !isIdentPart(text[i - 1]))) {
                var end = i + 1; var dotSeen = false
                while (end < n) {
                    val nc = text[end]
                    if (nc.isDigit()) end++
                    else if (nc == '.' && !dotSeen && end + 1 < n && text[end + 1].isDigit()) { dotSeen = true; end++ }
                    else break
                }
                out.add(ColorSpanToken(baseOffset + i, baseOffset + end, th.num)); i = end; continue
            }
            if (c.isLetter() || c == '_') {
                var end = i + 1
                while (end < n && (isIdentPart(text[end]) || ((isMarkup || isCss) && text[end] == '-'))) end++
                val word = text.subSequence(i, end).toString()
                if (inHtmlTag && isMarkup) {
                    var k = end; while (k < n && (text[k] == ' ' || text[k] == '\t')) k++
                    if (k < n && text[k] == '=') { out.add(ColorSpanToken(baseOffset + i, baseOffset + end, th.attr)); i = end; continue }
                }
                if (isCss) {
                    var k = end; while (k < n && (text[k] == ' ' || text[k] == '\t')) k++
                    if (k < n && text[k] == ':') { out.add(ColorSpanToken(baseOffset + i, baseOffset + end, th.css)); i = end; continue }
                }
                if (isHtaccess && htaccessKeywords.contains(word)) { out.add(ColorSpanToken(baseOffset + i, baseOffset + end, th.variable)); i = end; continue }
                if (keywords.contains(word)) out.add(ColorSpanToken(baseOffset + i, baseOffset + end, th.kw))
                i = end; continue
            }
            i++
        }
        return out
    }

    private fun isIdentPart(c: Char): Boolean = c.isLetterOrDigit() || c == '_'
    private fun isHex(c: Char): Boolean = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
}
