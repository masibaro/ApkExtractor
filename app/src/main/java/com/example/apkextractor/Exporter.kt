package com.example.apkextractor

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.TimeUnit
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
        fun copy(path: String, to: OutputStream) {
            val file = File(path)
            val modified = file.lastModified()
            file.inputStream().use { input ->
                val expected = input.channel.size()
                var copied = 0L
                if (expected <= 0L) throw IOException("Empty APK: ${file.name}")
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    copied += n
                    if (copied > expected) throw IOException("APK changed while reading: ${file.name}")
                    to.write(buf, 0, n)
                    onBytes(n.toLong())
                }
                if (copied != expected || file.length() != expected || file.lastModified() != modified) {
                    throw IOException("APK changed while reading: ${file.name}")
                }
            }
        }
        if (app.apkPaths.size == 1) {
            copy(app.apkPaths[0], out)
        } else {
            val keepOpen = object : FilterOutputStream(out) {
                override fun write(bytes: ByteArray, offset: Int, count: Int) = out.write(bytes, offset, count)
                override fun close() = flush()
            }
            ZipOutputStream(keepOpen).use { zip ->
                zip.setLevel(Deflater.NO_COMPRESSION) // APKs are already compressed
                app.apkPaths.forEach { path ->
                    zip.putNextEntry(ZipEntry(File(path).name))
                    copy(path, zip)
                    zip.closeEntry()
                }
            }
        }
    }

    /** Saves a new download. Existing exports are never opened for writing. */
    fun saveToDownloads(app: AppItem, onBytes: (Long) -> Unit): String? {
        val name = outputName(app)
        val relPath = Environment.DIRECTORY_DOWNLOADS + "/" + DOWNLOAD_SUBDIR + "/"
        val resolver = context.contentResolver
        val uri = resolver.insert(
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, if (name.endsWith(".apks")) "application/octet-stream" else "application/vnd.android.package-archive")
                put(MediaStore.Downloads.RELATIVE_PATH, relPath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            },
        ) ?: throw IOException("Could not create download")
        writePendingExport(
            write = {
                val output = resolver.openOutputStream(uri, "w") ?: throw IOException("Could not open download")
                output.use { write(app, it, onBytes) }
            },
            publish = {
                val complete = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                if (resolver.update(uri, complete, null, null) != 1) throw IOException("Could not publish download")
            },
            discard = {
                if (resolver.delete(uri, null, null) != 1) throw IOException("Could not remove unfinished download")
            },
        )
        return try {
            resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (error: SecurityException) {
            Log.w(TAG, "Download published, but its display name is not accessible", error)
            null
        }
    }

    /** Writes the app into the app cache and returns a shareable content Uri. */
    fun exportToCache(app: AppItem, onBytes: (Long) -> Unit): Uri {
        val root = cacheDir
        if (!root.isDirectory && !root.mkdirs()) throw IOException("Could not create share cache")
        val dir = Files.createTempDirectory(root.toPath(), "share-").toFile()
        val file = File(dir, outputName(app))
        return writePendingExport(
            write = { file.outputStream().use { write(app, it, onBytes) } },
            publish = {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                if (!dir.setLastModified(System.currentTimeMillis())) Log.w(TAG, "Could not refresh share cache age")
                uri
            },
            discard = {
                if (!dir.deleteRecursively()) throw IOException("Could not remove unfinished share")
            },
        )
    }

    fun pruneShares() {
        val entries = cacheDir.listFiles()?.sortedBy { it.lastModified() } ?: return
        val now = System.currentTimeMillis()
        val sizes = entries.associateWith { dir -> dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        var bytes = sizes.values.sum()
        for (entry in entries) {
            val age = now - entry.lastModified()
            if (age < SHARE_LIFETIME_MS && (age < SHARE_GRACE_MS || bytes <= SHARE_CACHE_BYTES)) continue
            if (entry.deleteRecursively()) bytes -= sizes.getValue(entry)
            else Log.w(TAG, "Could not prune an old share")
        }
    }

    companion object {
        const val DOWNLOAD_SUBDIR = "ApkExtractor"
        private const val TAG = "ApkExtractor"
        private val SHARE_LIFETIME_MS = TimeUnit.DAYS.toMillis(1)
        private val SHARE_GRACE_MS = TimeUnit.HOURS.toMillis(1)
        private const val SHARE_CACHE_BYTES = 512L * 1024 * 1024
    }
}
