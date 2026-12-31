package com.example.apkextractor

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

data class Progress(val label: String, val index: Int, val total: Int, val fraction: Float)

sealed interface Event {
    data class Message(val resId: Int, val args: List<Any> = emptyList()) : Event
    data class Share(val uris: List<Uri>) : Event
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val exporter = Exporter(application)
    private val allApps = MutableStateFlow<List<AppItem>>(emptyList())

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
        viewModelScope.launch(Dispatchers.IO) {
            exporter.clearCache() // leftovers from earlier shares
            allApps.value = queryApps()
            loading.value = false
        }
    }

    private fun queryApps(): List<AppItem> {
        val pm = getApplication<Application>().packageManager
        val packages = if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(0)
        }
        return packages.mapNotNull { pi ->
            val ai = pi.applicationInfo ?: return@mapNotNull null
            val paths = buildList {
                add(ai.sourceDir)
                ai.splitSourceDirs?.let { addAll(it) }
            }
            AppItem(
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
    }

    fun toggleSelection(packageName: String) {
        selection.value = selection.value.let {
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
                if (share) exporter.clearCache()
                val total = items.sumOf { it.sizeBytes }.coerceAtLeast(1)
                var done = 0L
                val uris = mutableListOf<Uri>()
                var lastName = ""
                items.forEachIndexed { i, app ->
                    val onBytes = { n: Long ->
                        done += n
                        progress.value = Progress(app.label, i + 1, items.size, done.toFloat() / total)
                    }
                    if (share) uris += exporter.exportToCache(app, onBytes)
                    else lastName = exporter.saveToDownloads(app, onBytes)
                }
                eventChannel.trySend(
                    when {
                        share -> Event.Share(uris)
                        items.size == 1 -> Event.Message(R.string.saved_one, listOf(lastName))
                        else -> Event.Message(R.string.saved_many, listOf(items.size))
                    }
                )
                clearSelection()
            } catch (e: Exception) {
                eventChannel.trySend(Event.Message(R.string.error, listOf(e.message ?: e.javaClass.simpleName)))
            } finally {
                progress.value = null
            }
        }
    }
}
