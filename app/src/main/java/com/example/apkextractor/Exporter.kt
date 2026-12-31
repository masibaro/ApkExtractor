package com.example.apkextractor

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Exporter(private val context: Context) {

    private val cacheDir get() = File(context.cacheDir, "apks")

    // Single APK -> .apk, split APKs -> zipped .apks
    fun outputName(app: AppItem): String {
        val base = "${app.packageName}-${app.version}".replace(Regex("[^A-Za-z0-9._-]"), "_")
        return if (app.apkPaths.size > 1) "$base.apks" else "$base.apk"
    }

    /** Writes the app to [out]; [onBytes] receives the number of bytes just copied. */
    private fun write(app: AppItem, out: OutputStream, onBytes: (Long) -> Unit) {
        val buf = ByteArray(64 * 1024)
        fun copy(path: String, to: OutputStream) = File(path).inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                to.write(buf, 0, n)
                onBytes(n.toLong())
            }
        }
        if (app.apkPaths.size == 1) {
            copy(app.apkPaths[0], out)
        } else {
            ZipOutputStream(out).use { zip ->
                zip.setLevel(Deflater.NO_COMPRESSION) // APKs are already compressed
                app.apkPaths.forEach { path ->
                    zip.putNextEntry(ZipEntry(File(path).name))
                    copy(path, zip)
                    zip.closeEntry()
                }
            }
        }
    }

    /** Saves to Download/ApkExtractor, overwriting a previous export of the same name. */
    fun saveToDownloads(app: AppItem, onBytes: (Long) -> Unit): String {
        val name = outputName(app)
        val relPath = Environment.DIRECTORY_DOWNLOADS + "/" + DOWNLOAD_SUBDIR + "/"
        val resolver = context.contentResolver

        val existing = resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?",
            arrayOf(name, relPath),
            null,
        )?.use { c ->
            if (c.moveToFirst()) {
                Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0).toString())
            } else null
        }

        val uri = existing ?: resolver.insert(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
                put(MediaStore.Downloads.RELATIVE_PATH, relPath)
            },
        ) ?: error("Could not create file")

        try {
            resolver.openOutputStream(uri, "wt")!!.use { write(app, it, onBytes) }
        } catch (e: Exception) {
            if (existing == null) runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return name
    }

    /** Writes the app into the app cache and returns a shareable content Uri. */
    fun exportToCache(app: AppItem, onBytes: (Long) -> Unit): Uri {
        val dir = cacheDir.apply { mkdirs() }
        val file = File(dir, outputName(app))
        file.outputStream().use { write(app, it, onBytes) }
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    fun clearCache() {
        cacheDir.listFiles()?.forEach { it.delete() }
    }

    companion object {
        const val DOWNLOAD_SUBDIR = "ApkExtractor"
    }
}
