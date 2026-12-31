package com.example.apkextractor

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppAdapter(
    context: Context,
    private val scope: CoroutineScope,
    private val onClick: (AppItem) -> Unit,
    private val onLongClick: (AppItem) -> Unit,
) : ListAdapter<AppItem, AppAdapter.Holder>(Diff) {

    private val pm = context.applicationContext.packageManager
    private val icons = LruCache<String, Drawable>(150)
    private var selected: Set<String> = emptySet()

    fun setSelection(newSelection: Set<String>) {
        selected = newSelection
        notifyItemRangeChanged(0, itemCount, SELECTION_PAYLOAD)
    }

    inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.icon)
        val name: TextView = view.findViewById(R.id.name)
        val pkg: TextView = view.findViewById(R.id.pkg)
        val info: TextView = view.findViewById(R.id.info)
        var iconJob: Job? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false)
        return Holder(v)
    }

    override fun onBindViewHolder(h: Holder, position: Int, payloads: MutableList<Any>) {
        val app = getItem(position)
        h.itemView.isActivated = app.packageName in selected
        if (payloads.isNotEmpty()) return // only selection changed
        super.onBindViewHolder(h, position, payloads)
    }

    override fun onBindViewHolder(h: Holder, position: Int) {
        val app = getItem(position)
        val res = h.itemView.resources
        h.name.text = app.label
        h.pkg.text = app.packageName
        val mb = app.sizeBytes / 1048576.0
        h.info.text = if (app.apkPaths.size > 1) {
            res.getString(R.string.app_info_split, app.version, mb, app.apkPaths.size)
        } else {
            res.getString(R.string.app_info, app.version, mb)
        }
        h.itemView.setOnClickListener { onClick(app) }
        h.itemView.setOnLongClickListener { onLongClick(app); true }

        h.iconJob?.cancel()
        val cached = icons.get(app.packageName)
        if (cached != null) {
            h.icon.setImageDrawable(cached)
        } else {
            h.icon.setImageDrawable(null)
            h.iconJob = scope.launch {
                val d = withContext(Dispatchers.IO) {
                    runCatching { pm.getApplicationIcon(app.packageName) }.getOrNull()
                } ?: return@launch
                icons.put(app.packageName, d)
                h.icon.setImageDrawable(d)
            }
        }
    }

    override fun onViewRecycled(h: Holder) {
        h.iconJob?.cancel()
    }

    private object Diff : DiffUtil.ItemCallback<AppItem>() {
        override fun areItemsTheSame(a: AppItem, b: AppItem) = a.packageName == b.packageName
        override fun areContentsTheSame(a: AppItem, b: AppItem) = a == b
    }

    private companion object {
        val SELECTION_PAYLOAD = Any()
    }
}
