package com.zihad.fileeditor.ui

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object ProNetworkAndExport {

    fun fetchWebsiteSource(urlString: String, outDir: File): Result<File> {
        return try {
            val normalized = if (urlString.startsWith("http://") || urlString.startsWith("https://")) {
                urlString
            } else {
                "https://$urlString"
            }
            val url = URL(normalized)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = 12000
                setRequestProperty("User-Agent", "Mozilla/5.0 ZihadFileEditor/1.0")
            }
            val html = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            conn.disconnect()

            if (!outDir.exists()) outDir.mkdirs()
            val safeHost = (url.host ?: "site").replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val outFile = File(outDir, "inspected_${safeHost}.html")
            outFile.writeText(html, Charsets.UTF_8)
            Result.success(outFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun zipProjectFolder(sourceDir: File, destZip: File): Result<File> {
        return try {
            destZip.parentFile?.mkdirs()
            ZipOutputStream(BufferedOutputStream(FileOutputStream(destZip))).use { zos ->
                val baseLen = sourceDir.absolutePath.length + 1
                fun walk(dir: File) {
                    val files = dir.listFiles() ?: return
                    for (f in files) {
                        if (f.name == ".git" || f.name == "build") continue
                        if (f.isDirectory) {
                            walk(f)
                        } else {
                            val rel = f.absolutePath.substring(baseLen)
                            zos.putNextEntry(ZipEntry(rel))
                            BufferedInputStream(FileInputStream(f), 32768).use { bis ->
                                bis.copyTo(zos, 32768)
                            }
                            zos.closeEntry()
                        }
                    }
                }
                walk(sourceDir)
            }
            Result.success(destZip)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
