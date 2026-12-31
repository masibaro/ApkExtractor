package com.example.apkextractor

import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.ActionMode
import androidx.appcompat.widget.SearchView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private val vm: MainViewModel by viewModels()
    private lateinit var adapter: AppAdapter
    private var actionMode: ActionMode? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        adapter = AppAdapter(
            context = this,
            scope = lifecycleScope,
            onClick = { app ->
                if (vm.selection.value.isNotEmpty()) vm.toggleSelection(app.packageName)
                else showActions(app)
            },
            onLongClick = { app -> vm.toggleSelection(app.packageName) },
        )
        findViewById<RecyclerView>(R.id.list).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
        }

        val progressPanel = findViewById<View>(R.id.progressPanel)
        val progressText = findViewById<TextView>(R.id.progressText)
        val progressBar = findViewById<ProgressBar>(R.id.progress)
        val empty = findViewById<View>(R.id.empty)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    vm.apps.collect { list ->
                        adapter.submitList(list)
                    }
                }
                launch {
                    combine(vm.apps, vm.loading) { list, loading -> list.isEmpty() && !loading }
                        .collect { empty.visibility = if (it) View.VISIBLE else View.GONE }
                }
                launch { vm.selection.collect { onSelectionChanged(it) } }
                launch {
                    vm.progress.collect { p ->
                        progressPanel.visibility = if (p == null) View.GONE else View.VISIBLE
                        if (p != null) {
                            progressText.text = getString(R.string.exporting, p.label, p.index, p.total)
                            progressBar.progress = (p.fraction * progressBar.max).toInt()
                        }
                    }
                }
                launch { vm.events.collect { handleEvent(it) } }
            }
        }
    }

    private fun onSelectionChanged(selection: Set<String>) {
        adapter.setSelection(selection)
        if (selection.isEmpty()) {
            actionMode?.finish()
        } else {
            if (actionMode == null) actionMode = startSupportActionMode(selectionCallback)
            actionMode?.title = getString(R.string.selected_count, selection.size)
        }
    }

    private val selectionCallback = object : ActionMode.Callback {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            menuInflater.inflate(R.menu.selection, menu)
            return true
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            when (item.itemId) {
                R.id.action_save -> vm.exportSelected(share = false)
                R.id.action_share -> vm.exportSelected(share = true)
                R.id.action_select_all -> vm.selectAllVisible()
                else -> return false
            }
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) {
            actionMode = null
            if (!isChangingConfigurations) vm.clearSelection() // keep selection across rotation
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main, menu)

        val searchItem = menu.findItem(R.id.action_search)
        val search = searchItem.actionView as SearchView
        search.queryHint = getString(R.string.search_hint)
        if (vm.query.value.isNotEmpty()) { // restore after rotation
            searchItem.expandActionView()
            search.setQuery(vm.query.value, false)
        }
        search.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?) = true
            override fun onQueryTextChange(newText: String?): Boolean {
                vm.query.value = newText.orEmpty()
                return true
            }
        })

        menu.findItem(R.id.action_show_system).isChecked = vm.showSystem.value
        val sortId = when (vm.sortOrder.value) {
            SortOrder.NAME -> R.id.sort_name
            SortOrder.SIZE -> R.id.sort_size
            SortOrder.INSTALLED -> R.id.sort_installed
            SortOrder.UPDATED -> R.id.sort_updated
        }
        menu.findItem(sortId).isChecked = true
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        val sort = when (item.itemId) {
            R.id.sort_name -> SortOrder.NAME
            R.id.sort_size -> SortOrder.SIZE
            R.id.sort_installed -> SortOrder.INSTALLED
            R.id.sort_updated -> SortOrder.UPDATED
            else -> null
        }
        if (sort != null) {
            vm.sortOrder.value = sort
            item.isChecked = true
            return true
        }
        if (item.itemId == R.id.action_show_system) {
            item.isChecked = !item.isChecked
            vm.showSystem.value = item.isChecked
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun showActions(app: AppItem) {
        AlertDialog.Builder(this)
            .setTitle(app.label)
            .setItems(arrayOf(getString(R.string.action_save), getString(R.string.action_share))) { _, which ->
                vm.export(listOf(app), share = which == 1)
            }
            .show()
    }

    private fun handleEvent(event: Event) {
        when (event) {
            is Event.Message ->
                Toast.makeText(this, getString(event.resId, *event.args.toTypedArray()), Toast.LENGTH_LONG).show()
            is Event.Share -> {
                val intent = if (event.uris.size == 1) {
                    Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, event.uris[0])
                } else {
                    Intent(Intent.ACTION_SEND_MULTIPLE)
                        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(event.uris))
                }
                intent.type = "application/octet-stream"
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(intent, getString(R.string.share_title)))
            }
        }
    }
}
