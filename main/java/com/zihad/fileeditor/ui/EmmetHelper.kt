package com.zihad.fileeditor.ui

object EmmetHelper {

    fun expandAtCursor(fullText: String, cursor: Int): Triple<Int, Int, String>? {
        if (cursor <= 0 || cursor > fullText.length) return null
        var start = cursor
        while (start > 0) {
            val ch = fullText[start - 1]
            if (ch.isWhitespace() || ch == '<' || ch == '>') break
            start--
        }
        val abbr = fullText.substring(start, cursor).trim()
        if (abbr.isEmpty()) return null

        val expanded = expandAbbr(abbr) ?: return null
        return Triple(start, cursor, expanded)
    }

    private fun expandAbbr(abbr: String): String? {
        return when (abbr) {
            "!" -> """<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>Document</title>
</head>
<body>
  
</body>
</html>"""
            "link:css" -> "<link rel=\"stylesheet\" href=\"style.css\">"
            "script:src" -> "<script src=\"app.js\"></script>"
            "a" -> "<a href=\"\"></a>"
            "img" -> "<img src=\"\" alt=\"\">"
            "input" -> "<input type=\"text\" placeholder=\"\">"
            "btn", "button" -> "<button type=\"button\"></button>"
            "meta:vp" -> "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">"
            else -> expandComplex(abbr)
        }
    }

    private fun expandComplex(abbr: String): String? {
        // Check parent>child*N (e.g., ul>li*5 or table>tr*3)
        if (abbr.contains(">")) {
            val parts = abbr.split(">", limit = 2)
            val parent = buildSingleTag(parts[0], "") ?: return null
            val childExpr = parts[1]
            var count = 1
            var childTagRaw = childExpr
            if (childExpr.contains("*")) {
                val mult = childExpr.split("*", limit = 2)
                childTagRaw = mult[0]
                count = (mult[1].toIntOrNull() ?: 1).coerceIn(1, 50)
            }
            val inner = StringBuilder()
            for (i in 1..count) {
                val c = buildSingleTag(childTagRaw, "") ?: return null
                inner.append("  ").append(c)
                if (i < count) inner.append("\n")
            }
            return buildSingleTag(parts[0], "\n$inner\n")
        }

        // Check tag*N (e.g., p*3)
        if (abbr.contains("*")) {
            val mult = abbr.split("*", limit = 2)
            val count = (mult[1].toIntOrNull() ?: 1).coerceIn(1, 50)
            val sb = StringBuilder()
            for (i in 1..count) {
                val t = buildSingleTag(mult[0], "") ?: return null
                sb.append(t)
                if (i < count) sb.append("\n")
            }
            return sb.toString()
        }

        return buildSingleTag(abbr, "")
    }

    private fun buildSingleTag(expr: String, innerContent: String): String? {
        if (expr.isEmpty()) return null
        val tokens = Regex("([.#]?[a-zA-Z0-9_-]+)").findAll(expr).map { it.value }.toList()
        if (tokens.isEmpty()) return null

        var tag = "div"
        var idAttr = ""
        val classes = mutableListOf<String>()

        for (tok in tokens) {
            when {
                tok.startsWith("#") -> idAttr = tok.substring(1)
                tok.startsWith(".") -> classes.add(tok.substring(1))
                else -> tag = tok
            }
        }
        if (!tag.all { it.isLetterOrDigit() }) return null

        val attrs = StringBuilder()
        if (idAttr.isNotEmpty()) attrs.append(" id=\"$idAttr\"")
        if (classes.isNotEmpty()) attrs.append(" class=\"${classes.joinToString(" ")}\"")

        val voidTags = setOf("br", "hr", "img", "input", "meta", "link")
        return if (tag.lowercase() in voidTags) {
            "<$tag$attrs>"
        } else {
            "<$tag$attrs>$innerContent</$tag>"
        }
    }
}
