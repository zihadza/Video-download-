package com.zihad.fileeditor

import android.content.Context
import java.io.File

object NativeEngine {
    @Volatile private var loaded = false
    fun isLoaded(): Boolean = loaded

    fun init(context: Context) {
        if (loaded) return
        for (lib in listOf("native_editor", "native-lib", "app", "fileeditor", "main")) {
            try { System.loadLibrary(lib); nativeGetLineCount(); loaded = true; return } catch (_: Throwable) {}
        }
        File(context.applicationInfo.nativeLibraryDir).listFiles()
            ?.filter { it.name.endsWith(".so") && it.name != "libc++_shared.so" }
            ?.forEach { so ->
                try { System.load(so.absolutePath); nativeGetLineCount(); loaded = true; return } catch (_: Throwable) {}
            }
    }

    external fun nativeInspectFileType(path: String): Int
    external fun nativeOpenFile(path: String): Boolean
    external fun nativeOpenFileWithEncoding(path: String, encMode: Int): Boolean
    external fun nativeCloseFile()
    external fun nativeGetLineCount(): Long
    external fun nativeGetFileSize(): Long
    external fun nativeIsCrlf(): Boolean
    external fun nativeConvertLineEndings(toCrlf: Boolean): Boolean
    external fun nativeGetLineLength(lineIndex: Long): Long
    external fun nativeGetMaxLineLengthInRange(startLine: Long, lineCount: Long): Long
    external fun nativeUndo(): Boolean
    external fun nativeRedo(): Boolean
    external fun nativeGetViewportLines(startLine: Long, count: Long): Array<ByteArray>?
    external fun nativeTokenizeViewport(startLine: Long, count: Long, langMode: Int): IntArray
    external fun nativeInsertAt(line: Long, col: Long, utf8: ByteArray): LongArray
    external fun nativeDeleteRange(sLine: Long, sCol: Long, eLine: Long, eCol: Long): LongArray
    external fun nativeCopyRange(sLine: Long, sCol: Long, eLine: Long, eCol: Long): ByteArray?
    external fun nativeCutRange(sLine: Long, sCol: Long, eLine: Long, eCol: Long): LongArray
    external fun nativePasteAt(sLine: Long, sCol: Long, eLine: Long, eCol: Long, useCpp: Boolean, fallbackUtf8: ByteArray?): LongArray
    external fun nativeGetLine(lineIndex: Long): ByteArray?
    external fun nativeGetLinesRange(startLine: Long, lineCount: Long): ByteArray?
    external fun nativeGetSafeLinesWindow(startLine: Long, maxLines: Long, maxBytes: Long): ByteArray?
    external fun nativeReplaceLine(lineIndex: Long, contentUtf8: ByteArray): Boolean
    external fun nativeReplaceLinesBlock(startLine: Long, lineCount: Long, contentUtf8: ByteArray): Boolean
    external fun nativeInsertLineAfter(lineIndex: Long, contentUtf8: ByteArray): Boolean
    external fun nativeDeleteLine(lineIndex: Long): Boolean
    external fun nativeCopyAll(): ByteArray?
    external fun nativeCutAll(): ByteArray?
    external fun nativePasteCppClip(): Boolean
    external fun nativeHasCppClip(): Boolean
    external fun nativeSortOrDedup(dedupOnly: Boolean): Boolean
    external fun nativeSearchFirst(query: String, startLine: Long): Long
    external fun nativeReplaceAll(query: String, replacement: String): Long
    external fun nativeSaveFile(path: String): Boolean
    external fun nativeSaveFileWithEncoding(path: String, encMode: Int): Boolean
    external fun nativeReadHexChunk(path: String, offset: Long, rowCount: Int): ByteArray?
    external fun nativeGetFileStats(path: String): String
    external fun nativeCheckBrackets(path: String): String
    external fun nativeCompareFiles(pathA: String, pathB: String): String
    external fun nativeComputeVisualDiff(pathA: String, pathB: String): ByteArray?
    external fun nativeFormatCode(textUtf8: ByteArray, isJson: Boolean): ByteArray?
    external fun nativeFormatCodeLang(textUtf8: ByteArray, langMode: Int, minify: Boolean): ByteArray?
    external fun nativeGrepFolder(dir: String, query: String, caseSensitive: Boolean, maxMatches: Int): ByteArray?
    external fun nativeStartHttpServer(rootDir: String, port: Int): Boolean
    external fun nativeStartHttpServerEx(rootDir: String, port: Int, allowLan: Boolean): Boolean
    external fun nativeGetLocalIp(): String
    external fun nativeStopHttpServer()
    external fun nativeIsHttpServerRunning(): Boolean

    fun insertAt(line: Long, col: Long, text: String): LongArray {
        if (!loaded) return longArrayOf(line, col)
        return nativeInsertAt(line, col, text.toByteArray(Charsets.UTF_8))
    }
    fun copyRangeText(sLine: Long, sCol: Long, eLine: Long, eCol: Long): String {
        if (!loaded) return ""
        return String(nativeCopyRange(sLine, sCol, eLine, eCol) ?: ByteArray(0), Charsets.UTF_8)
    }
    fun pasteAt(sLine: Long, sCol: Long, eLine: Long, eCol: Long, useCpp: Boolean, fallbackText: String?): LongArray {
        if (!loaded) return longArrayOf(sLine, sCol)
        return nativePasteAt(sLine, sCol, eLine, eCol, useCpp, fallbackText?.toByteArray(Charsets.UTF_8))
    }
    fun getViewportLines(startLine: Long, count: Long): Array<String> {
        if (!loaded) return emptyArray()
        val raw = nativeGetViewportLines(startLine, count) ?: return emptyArray()
        return Array(raw.size) { i -> String(raw[i], Charsets.UTF_8) }
    }
    fun getLineText(lineIndex: Long): String = if (!loaded) "" else String(nativeGetLine(lineIndex) ?: ByteArray(0), Charsets.UTF_8)
    fun getLinesRangeText(startLine: Long, lineCount: Long): String = if (!loaded) "" else String(nativeGetLinesRange(startLine, lineCount) ?: ByteArray(0), Charsets.UTF_8)
    fun getSafeLinesWindow(startLine: Long, maxLines: Long = 120L, maxBytes: Long = 16384L): Pair<Long, String> {
        if (!loaded) return 0L to ""
        val raw = String(nativeGetSafeLinesWindow(startLine, maxLines, maxBytes) ?: return 0L to "", Charsets.UTF_8)
        val nl = raw.indexOf('\n'); if (nl < 0) return 0L to ""
        return (raw.substring(0, nl).toLongOrNull() ?: 0L) to raw.substring(nl + 1)
    }
    fun replaceLineText(lineIndex: Long, newText: String) = loaded && nativeReplaceLine(lineIndex, newText.toByteArray(Charsets.UTF_8))
    fun replaceLinesBlockText(startLine: Long, lineCount: Long, newText: String) = loaded && nativeReplaceLinesBlock(startLine, lineCount, newText.toByteArray(Charsets.UTF_8))
    fun insertLineAfterText(lineIndex: Long, newText: String) = loaded && nativeInsertLineAfter(lineIndex, newText.toByteArray(Charsets.UTF_8))
    fun copyAllText(): String = if (!loaded) "" else String(nativeCopyAll() ?: ByteArray(0), Charsets.UTF_8)
    fun cutAllText(): String = if (!loaded) "" else String(nativeCutAll() ?: ByteArray(0), Charsets.UTF_8)
    fun readHexText(path: String, offset: Long, rows: Int = 48): String {
        if (!loaded) return "C++ Engine not loaded"
        val bytes = nativeReadHexChunk(path, offset, rows) ?: return "Cannot read hex"
        return String(bytes, Charsets.UTF_8)
    }
    fun formatCodeText(text: String, isJson: Boolean): String {
        if (!loaded) return text
        val bytes = nativeFormatCode(text.toByteArray(Charsets.UTF_8), isJson) ?: return text
        return String(bytes, Charsets.UTF_8)
    }
    fun formatCodeLangText(text: String, langMode: Int, minify: Boolean = false): String {
        if (!loaded) return text
        val bytes = nativeFormatCodeLang(text.toByteArray(Charsets.UTF_8), langMode, minify) ?: return text
        return String(bytes, Charsets.UTF_8)
    }
    fun grepFolder(dir: String, query: String, caseSensitive: Boolean = false, maxMatches: Int = 200): String = if (!loaded) "" else String(nativeGrepFolder(dir, query, caseSensitive, maxMatches) ?: ByteArray(0), Charsets.UTF_8)
    fun computeVisualDiff(pathA: String, pathB: String): String = if (!loaded) "" else String(nativeComputeVisualDiff(pathA, pathB) ?: ByteArray(0), Charsets.UTF_8)
}
