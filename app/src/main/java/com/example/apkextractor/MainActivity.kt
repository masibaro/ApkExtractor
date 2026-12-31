package com.example.apkextractor

import android.content.ContentValues
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

data class AppItem(
    val label: String,
    val packageName: String,
    val version: String,
    val icon: Drawable,
    val apkPaths: List<String>, // base + split APKs
    val isSystem: Boolean,
    val sizeBytes: Long,
)

class MainActivity : AppCompatActivity() {

    private val allApps = mutableListOf<AppItem>()
    private val adapter = AppAdapter()
    private lateinit var search: EditText
    private lateinit var showSystem: CheckBox

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        search = findViewById(R.id.search)
        showSystem = findViewById(R.id.showSystem)
        val list = findViewById<ListView>(R.id.list)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ -> showActions(adapter.getItem(pos)) }

        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = applyFilter()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        showSystem.setOnCheckedChangeListener { _, _ -> applyFilter() }

        loadApps()
    }

    private fun loadApps() {
        thread {
            val pm = packageManager
            val items = pm.getInstalledApplications(PackageManager.GET_META_DATA).map { ai ->
                val paths = buildList {
                    add(ai.sourceDir)
                    ai.splitSourceDirs?.let { addAll(it) }
                }
                val version = try {
                    pm.getPackageInfo(ai.packageName, 0).versionName ?: "?"
                } catch (e: Exception) {
                    "?"
                }
                AppItem(
                    label = ai.loadLabel(pm).toString(),
                    packageName = ai.packageName,
                    version = version,
                    icon = ai.loadIcon(pm),
                    apkPaths = paths,
                    isSystem = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                    sizeBytes = paths.sumOf { File(it).length() },
                )
            }.sortedBy { it.label.lowercase() }
            runOnUiThread {
                allApps.clear()
                allApps.addAll(items)
                applyFilter()
            }
        }
    }

    private fun applyFilter() {
        val q = search.text.toString().trim().lowercase()
        adapter.items = allApps.filter {
            (showSystem.isChecked || !it.isSystem) &&
                (q.isEmpty() || it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q))
        }
        adapter.notifyDataSetChanged()
    }

    private fun showActions(app: AppItem) {
        AlertDialog.Builder(this)
            .setTitle(app.label)
            .setItems(arrayOf("Downloads에 저장", "공유")) { _, which ->
                if (which == 0) saveToDownloads(app) else share(app)
            }
            .show()
    }

    // Single APK -> .apk, split APKs -> zipped .apks
    private fun outputName(app: AppItem): String {
        val base = "${app.packageName}-${app.version}".replace(Regex("[^A-Za-z0-9._-]"), "_")
        return if (app.apkPaths.size > 1) "$base.apks" else "$base.apk"
    }

    private fun writeApp(app: AppItem, out: OutputStream) {
        if (app.apkPaths.size == 1) {
            File(app.apkPaths[0]).inputStream().use { it.copyTo(out) }
        } else {
            ZipOutputStream(out).use { zip ->
                app.apkPaths.forEach { path ->
                    zip.putNextEntry(ZipEntry(File(path).name))
                    File(path).inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
    }

    private fun saveToDownloads(app: AppItem) {
        val name = outputName(app)
        thread {
            val result = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, name)
                        put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ApkExtractor")
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: error("저장 실패")
                    contentResolver.openOutputStream(uri)!!.use { writeApp(app, it) }
                } else {
                    @Suppress("DEPRECATION")
                    val dir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        "ApkExtractor"
                    ).apply { mkdirs() }
                    File(dir, name).outputStream().use { writeApp(app, it) }
                }
            }
            runOnUiThread {
                val msg = result.fold(
                    { "저장됨: Download/ApkExtractor/$name" },
                    { "오류: ${it.message}" }
                )
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun share(app: AppItem) {
        val name = outputName(app)
        thread {
            val result = runCatching {
                val dir = File(cacheDir, "apks").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
                val file = File(dir, name)
                file.outputStream().use { writeApp(app, it) }
                FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            }
            runOnUiThread {
                result.onSuccess { uri ->
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/octet-stream"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(intent, "APK 공유"))
                }.onFailure {
                    Toast.makeText(this, "오류: ${it.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private inner class AppAdapter : BaseAdapter() {
        var items: List<AppItem> = emptyList()

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView
                ?: LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false)
            val app = items[position]
            v.findViewById<ImageView>(R.id.icon).setImageDrawable(app.icon)
            v.findViewById<TextView>(R.id.name).text = app.label
            v.findViewById<TextView>(R.id.pkg).text = app.packageName
            val splits = if (app.apkPaths.size > 1) " · split ${app.apkPaths.size}개" else ""
            v.findViewById<TextView>(R.id.info).text =
                "v${app.version} · ${"%.1f".format(app.sizeBytes / 1048576.0)} MB$splits"
            return v
        }
    }
}
