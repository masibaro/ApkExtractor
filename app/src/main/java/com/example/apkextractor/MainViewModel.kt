package com.example.apkextractor

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

data class Progress(val label: String, val index: Int, val total: Int, val fraction: Float)

sealed interface Event {
    data class Message(val resId: Int, val args: List<Any> = emptyList()) : Event
    data class Share(val uris: List<Uri>) : Event
    data class ExportFailures(val completed: Int, val details: List<String>, val uris: List<Uri>) : Event
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val exporter = Exporter(application)
    private val pm = application.packageManager
    private val allApps = MutableStateFlow<List<AppItem>>(emptyList())
    private var refreshJob: Job? = null

    val loading = MutableStateFlow(true)
    val query = MutableStateFlow("")
    val showSystem = MutableStateFlow(false)
    val sortOrder = MutableStateFlow(SortOrder.NAME)
    val selection = MutableStateFlow<Set<String>>(emptySet())
    val progress = MutableStateFlow<Progress?>(null)

    val apps: StateFlow<List<AppItem>> =
        combine(allApps, query, showSystem, sortOrder) { all, q, system, sort ->
            val needle = q.trim().lowercase()
            val filtered = all.filter {
                (system || !it.isSystem) &&
                    (needle.isEmpty() ||
                        it.label.lowercase().contains(needle) ||
                        it.packageName.lowercase().contains(needle))
            }
            when (sort) {
                SortOrder.NAME -> filtered.sortedBy { it.label.lowercase() }
                SortOrder.SIZE -> filtered.sortedByDescending { it.sizeBytes }
                SortOrder.INSTALLED -> filtered.sortedByDescending { it.installTime }
                SortOrder.UPDATED -> filtered.sortedByDescending { it.updateTime }
            }
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val eventChannel = Channel<Event>(Channel.BUFFERED)
    val events = eventChannel.receiveAsFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) { exporter.pruneShares() }
    }

    fun refreshApps() {
        if (refreshJob?.isActive == true) return
        loading.value = true
        refreshJob = viewModelScope.launch {
            try {
                val installed = withContext(Dispatchers.IO) { queryApps() }
                allApps.value = installed
                val availablePackages = installed.mapTo(HashSet()) { it.packageName }
                selection.update { it.intersect(availablePackages) }
            } catch (error: SecurityException) {
                eventChannel.send(Event.Message(R.string.error, listOf(error.message ?: error.javaClass.simpleName)))
            } finally {
                loading.value = false
            }
        }
    }

    private fun queryApps(): List<AppItem> {
        val packages = if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(0)
        }
        return packages.mapNotNull(::appItem)
    }

    private fun resolveApp(packageName: String): AppItem {
        val info = if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, 0)
        }
        return appItem(info) ?: throw PackageManager.NameNotFoundException(packageName)
    }

    private fun appItem(pi: PackageInfo): AppItem? {
        val ai = pi.applicationInfo ?: return null
        val base = ai.sourceDir?.takeIf { it.isNotBlank() } ?: return null
        val paths = listOf(base) + ai.splitSourceDirs.orEmpty()
        return AppItem(
            label = ai.loadLabel(pm).toString(),
            packageName = pi.packageName,
            version = pi.versionName ?: "?",
            apkPaths = paths,
            isSystem = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0,
            sizeBytes = paths.sumOf { File(it).length() },
            installTime = pi.firstInstallTime,
            updateTime = pi.lastUpdateTime,
        )
    }

    fun toggleSelection(packageName: String) {
        selection.update {
            if (packageName in it) it - packageName else it + packageName
        }
    }

    fun selectAllVisible() {
        selection.value = apps.value.mapTo(HashSet()) { it.packageName }
    }

    fun clearSelection() {
        selection.value = emptySet()
    }

    fun exportSelected(share: Boolean) {
        val chosen = selection.value
        export(allApps.value.filter { it.packageName in chosen }, share)
    }

    fun export(items: List<AppItem>, share: Boolean) {
        if (items.isEmpty()) return
        if (progress.value != null) {
            eventChannel.trySend(Event.Message(R.string.busy))
            return
        }
        progress.value = Progress(items.first().label, 1, items.size, 0f)

        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (share) exporter.pruneShares()
                var total = items.sumOf { it.sizeBytes }
                var done = 0L
                val uris = mutableListOf<Uri>()
                val failures = linkedMapOf<String, String>()
                var lastName: String? = null
                fun fraction() = (done.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f)
                items.forEachIndexed { i, selected ->
                    ensureActive()
                    progress.value = Progress(selected.label, i + 1, items.size, fraction())
                    try {
                        val app = resolveApp(selected.packageName)
                        total += app.sizeBytes - selected.sizeBytes
                        val onBytes = { n: Long ->
                            ensureActive()
                            done += n
                            progress.value = Progress(app.label, i + 1, items.size, fraction())
                        }
                        if (share) uris += exporter.exportToCache(app, onBytes)
                        else lastName = exporter.saveToDownloads(app, onBytes)
                    } catch (error: Exception) {
                        if (error.suppressed.isNotEmpty()) Log.w("ApkExtractor", "An unfinished export could not be removed", error)
                        val reason = when (error) {
                            is CancellationException -> throw error
                            is PackageManager.NameNotFoundException -> getApplication<Application>().getString(R.string.app_unavailable)
                            is IOException, is SecurityException, is IllegalStateException, is IllegalArgumentException ->
                                error.message ?: error.javaClass.simpleName
                            else -> throw error
                        }
                        failures[selected.packageName] = "${selected.label}: $reason"
                    }
                }
                eventChannel.send(
                    when {
                        failures.isNotEmpty() -> Event.ExportFailures(items.size - failures.size, failures.values.toList(), uris)
                        share -> Event.Share(uris)
                        items.size == 1 -> lastName?.let { Event.Message(R.string.saved_one, listOf(it)) }
                            ?: Event.Message(R.string.saved_name_unknown)
                        else -> Event.Message(R.string.saved_many, listOf(items.size))
                    }
                )
                val exportedPackages = items.map { it.packageName }.filterNot(failures::containsKey)
                selection.update { it - exportedPackages }
            } finally {
                progress.value = null
            }
        }
    }
}
