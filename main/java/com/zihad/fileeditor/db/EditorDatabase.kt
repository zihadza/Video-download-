package com.zihad.fileeditor.db

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class RecentFile(val path: String, val name: String, val sizeBytes: Long, val lastOpened: Long, val cursorLine: Long)
data class LineBookmark(val id: Long, val filePath: String, val lineNumber: Long, val note: String)
data class CodeSnippet(val id: Long, val title: String, val code: String)
data class OpenTabRecord(val path: String, val scrollLine: Long, val isActive: Boolean)
data class PinnedFolder(val path: String, val label: String)
data class HistorySnapshot(val id: Long, val filePath: String, val savedAt: Long, val sizeBytes: Long)
data class ClosedTabRecord(val id: Long, val path: String, val scrollLine: Long)

class EditorDatabase(context: Context) : SQLiteOpenHelper(context, "zihad_file_editor.db", null, 5) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS recent_files (path TEXT PRIMARY KEY, name TEXT NOT NULL, size_bytes INTEGER NOT NULL, last_opened INTEGER NOT NULL, cursor_line INTEGER DEFAULT 0)")
        db.execSQL("CREATE TABLE IF NOT EXISTS bookmarks (id INTEGER PRIMARY KEY AUTOINCREMENT, file_path TEXT NOT NULL, line_number INTEGER NOT NULL, note TEXT DEFAULT '')")
        db.execSQL("CREATE TABLE IF NOT EXISTS autosave_state (file_path TEXT PRIMARY KEY, is_dirty INTEGER NOT NULL, updated_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS snippets (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, code TEXT NOT NULL)")
        createV2(db); createV3(db); createV4(db); createV5(db)
        insertDefaultSnippet(db, "HTML5 Boilerplate", "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n  <meta charset=\"UTF-8\">\n  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">\n  <title>Zihad Page</title>\n</head>\n<body>\n  <h1>Hello World!</h1>\n</body>\n</html>")
        insertDefaultSnippet(db, "C++ Main Template", "#include <iostream>\nusing namespace std;\nint main() {\n    return 0;\n}")
        insertDefaultSnippet(db, "GeoJSON FeatureCollection", "{\n  \"type\": \"FeatureCollection\",\n  \"features\": []\n}")
    }
    private fun createV2(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS search_history (query TEXT PRIMARY KEY, used_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS editor_prefs (pref_key TEXT PRIMARY KEY, pref_value TEXT NOT NULL)")
    }
    private fun createV3(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS open_tabs (path TEXT PRIMARY KEY, scroll_line INTEGER DEFAULT 0, is_active INTEGER DEFAULT 0, opened_at INTEGER NOT NULL)")
    }
    private fun createV4(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS custom_extensions (ext TEXT PRIMARY KEY, action TEXT NOT NULL)")
    }
    private fun createV5(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS pinned_folders (path TEXT PRIMARY KEY, label TEXT NOT NULL, pinned_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS local_history (id INTEGER PRIMARY KEY AUTOINCREMENT, file_path TEXT NOT NULL, saved_at INTEGER NOT NULL, size_bytes INTEGER NOT NULL, content_gz BLOB NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS closed_tabs (id INTEGER PRIMARY KEY AUTOINCREMENT, path TEXT NOT NULL, scroll_line INTEGER DEFAULT 0, closed_at INTEGER NOT NULL)")
    }
    private fun insertDefaultSnippet(db: SQLiteDatabase, t: String, c: String) {
        db.insert("snippets", null, ContentValues().apply { put("title", t); put("code", c) })
    }
    override fun onUpgrade(db: SQLiteDatabase, oldV: Int, newV: Int) {
        if (oldV < 2) createV2(db); if (oldV < 3) createV3(db); if (oldV < 4) createV4(db); if (oldV < 5) createV5(db)
    }

    fun upsertRecentFile(path: String, name: String, sizeBytes: Long, cursorLine: Long) {
        writableDatabase.insertWithOnConflict("recent_files", null, ContentValues().apply {
            put("path", path); put("name", name); put("size_bytes", sizeBytes)
            put("last_opened", System.currentTimeMillis()); put("cursor_line", cursorLine)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun updateCursorLine(path: String, line: Long) { writableDatabase.update("recent_files", ContentValues().apply { put("cursor_line", line) }, "path = ?", arrayOf(path)) }
    fun getRecentFiles(limit: Int = 25): List<RecentFile> = buildList {
        readableDatabase.rawQuery("SELECT path, name, size_bytes, last_opened, cursor_line FROM recent_files ORDER BY last_opened DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) add(RecentFile(c.getString(0), c.getString(1), c.getLong(2), c.getLong(3), c.getLong(4)))
        }
    }
    fun addBookmark(filePath: String, lineNumber: Long, note: String) {
        writableDatabase.insert("bookmarks", null, ContentValues().apply { put("file_path", filePath); put("line_number", lineNumber); put("note", note) })
    }
    fun toggleBookmark(filePath: String, lineNumber: Long, note: String = "Starred"): Boolean {
        val has = readableDatabase.rawQuery("SELECT id FROM bookmarks WHERE file_path = ? AND line_number = ?", arrayOf(filePath, lineNumber.toString())).use { it.moveToFirst() }
        return if (has) { writableDatabase.delete("bookmarks", "file_path = ? AND line_number = ?", arrayOf(filePath, lineNumber.toString())); false }
        else { addBookmark(filePath, lineNumber, note); true }
    }
    fun getBookmarks(filePath: String): List<LineBookmark> = buildList {
        readableDatabase.rawQuery("SELECT id, file_path, line_number, note FROM bookmarks WHERE file_path = ? ORDER BY line_number ASC", arrayOf(filePath)).use { c ->
            while (c.moveToNext()) add(LineBookmark(c.getLong(0), c.getString(1), c.getLong(2), c.getString(3)))
        }
    }
    fun getSnippets(): List<CodeSnippet> = buildList {
        readableDatabase.rawQuery("SELECT id, title, code FROM snippets ORDER BY id DESC", null).use { c ->
            while (c.moveToNext()) add(CodeSnippet(c.getLong(0), c.getString(1), c.getString(2)))
        }
    }
    fun addSnippet(title: String, code: String) { writableDatabase.insert("snippets", null, ContentValues().apply { put("title", title); put("code", code) }) }
    fun setDirtyState(filePath: String, isDirty: Boolean) {
        writableDatabase.insertWithOnConflict("autosave_state", null, ContentValues().apply {
            put("file_path", filePath); put("is_dirty", if (isDirty) 1 else 0); put("updated_at", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun saveSearchQuery(query: String) {
        if (query.isBlank()) return
        writableDatabase.insertWithOnConflict("search_history", null, ContentValues().apply { put("query", query); put("used_at", System.currentTimeMillis()) }, SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun getSearchHistory(limit: Int = 10): List<String> = buildList {
        readableDatabase.rawQuery("SELECT query FROM search_history ORDER BY used_at DESC LIMIT ?", arrayOf(limit.toString())).use { c -> while (c.moveToNext()) add(c.getString(0)) }
    }
    fun setPref(key: String, value: String) { writableDatabase.insertWithOnConflict("editor_prefs", null, ContentValues().apply { put("pref_key", key); put("pref_value", value) }, SQLiteDatabase.CONFLICT_REPLACE) }
    fun getPref(key: String, defaultVal: String): String {
        readableDatabase.rawQuery("SELECT pref_value FROM editor_prefs WHERE pref_key = ?", arrayOf(key)).use { c -> if (c.moveToFirst()) return c.getString(0) }
        return defaultVal
    }
    fun upsertOpenTab(path: String, scrollLine: Long, setActive: Boolean) {
        if (setActive) writableDatabase.update("open_tabs", ContentValues().apply { put("is_active", 0) }, null, null)
        writableDatabase.insertWithOnConflict("open_tabs", null, ContentValues().apply {
            put("path", path); put("scroll_line", scrollLine); put("is_active", if (setActive) 1 else 0); put("opened_at", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun removeOpenTab(path: String) {
        val line = readableDatabase.rawQuery("SELECT scroll_line FROM open_tabs WHERE path = ?", arrayOf(path)).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        pushClosedTab(path, line)
        writableDatabase.delete("open_tabs", "path = ?", arrayOf(path))
    }
    fun getOpenTabs(): List<OpenTabRecord> = buildList {
        readableDatabase.rawQuery("SELECT path, scroll_line, is_active FROM open_tabs ORDER BY opened_at ASC", null).use { c ->
            while (c.moveToNext()) add(OpenTabRecord(c.getString(0), c.getLong(1), c.getInt(2) == 1))
        }
    }
    fun pushClosedTab(path: String, scrollLine: Long) {
        writableDatabase.insert("closed_tabs", null, ContentValues().apply { put("path", path); put("scroll_line", scrollLine); put("closed_at", System.currentTimeMillis()) })
        writableDatabase.execSQL("DELETE FROM closed_tabs WHERE id NOT IN (SELECT id FROM closed_tabs ORDER BY id DESC LIMIT 20)")
    }
    fun popClosedTab(): ClosedTabRecord? {
        val r = readableDatabase.rawQuery("SELECT id, path, scroll_line FROM closed_tabs ORDER BY id DESC LIMIT 1", null).use { c ->
            if (c.moveToFirst()) ClosedTabRecord(c.getLong(0), c.getString(1), c.getLong(2)) else null
        }
        if (r != null) writableDatabase.delete("closed_tabs", "id = ?", arrayOf(r.id.toString()))
        return r
    }
    fun setExtensionAction(ext: String, action: String) {
        writableDatabase.insertWithOnConflict("custom_extensions", null, ContentValues().apply { put("ext", ext.lowercase()); put("action", action) }, SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun getAllExtensionOverrides(): Map<String, String> = buildMap {
        readableDatabase.rawQuery("SELECT ext, action FROM custom_extensions", null).use { c -> while (c.moveToNext()) put(c.getString(0), c.getString(1)) }
    }
    fun pinFolder(path: String, label: String) {
        writableDatabase.insertWithOnConflict("pinned_folders", null, ContentValues().apply { put("path", path); put("label", label); put("pinned_at", System.currentTimeMillis()) }, SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun unpinFolder(path: String) { writableDatabase.delete("pinned_folders", "path = ?", arrayOf(path)) }
    fun getPinnedFolders(): List<PinnedFolder> = buildList {
        readableDatabase.rawQuery("SELECT path, label FROM pinned_folders ORDER BY pinned_at ASC", null).use { c -> while (c.moveToNext()) add(PinnedFolder(c.getString(0), c.getString(1))) }
    }
    fun saveHistorySnapshot(filePath: String, rawBytes: ByteArray) {
        if (rawBytes.isEmpty() || rawBytes.size > 1024 * 1024) return
        val gz = ByteArrayOutputStream().use { b -> GZIPOutputStream(b).use { it.write(rawBytes) }; b.toByteArray() }
        writableDatabase.insert("local_history", null, ContentValues().apply { put("file_path", filePath); put("saved_at", System.currentTimeMillis()); put("size_bytes", rawBytes.size.toLong()); put("content_gz", gz) })
        writableDatabase.execSQL("DELETE FROM local_history WHERE file_path = ? AND id NOT IN (SELECT id FROM local_history WHERE file_path = ? ORDER BY id DESC LIMIT 12)", arrayOf(filePath, filePath))
    }
    fun getHistorySnapshots(filePath: String): List<HistorySnapshot> = buildList {
        readableDatabase.rawQuery("SELECT id, file_path, saved_at, size_bytes FROM local_history WHERE file_path = ? ORDER BY id DESC", arrayOf(filePath)).use { c ->
            while (c.moveToNext()) add(HistorySnapshot(c.getLong(0), c.getString(1), c.getLong(2), c.getLong(3)))
        }
    }
    fun readHistorySnapshotContent(id: Long): ByteArray? {
        val gz = readableDatabase.rawQuery("SELECT content_gz FROM local_history WHERE id = ?", arrayOf(id.toString())).use { c -> if (c.moveToFirst()) c.getBlob(0) else null } ?: return null
        return GZIPInputStream(ByteArrayInputStream(gz)).use { it.readBytes() }
    }
}
