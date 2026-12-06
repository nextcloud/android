/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.activity

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.textview.MaterialTextView
import com.owncloud.android.R
import com.owncloud.android.operations.FileOperationMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.roundToInt

class FileOperationsSheet : BottomSheetDialogFragment() {
    private var expanded: String? = null
    private var cursor = -1
    private val navigation = mutableListOf<Int>()
    private var filter = 0
    private var pendingShortcut: String? = null
    private var controlsExpanded = false
    private lateinit var preferencesBox: LinearLayout
    private lateinit var filters: LinearLayout
    private var refresh: Job? = null
    private var actionJob: Job? = null
    private lateinit var list: LinearLayout
    private val requestIds = mutableMapOf<String,String>()
    private var account: String? = null
    private var batches = emptyList<FileOperationMonitor.Batch>()
    private val screen get() = activity as? BaseActivity
    private val accent get() = (screen as? FileDisplayActivity)?.operationAccent ?: (screen as? com.owncloud.android.ui.navigation.NavigatorActivity)?.trashOperationAccent ?: android.graphics.Color.DKGRAY
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        expanded = savedInstanceState?.getString("expanded")
        pendingShortcut = if (savedInstanceState == null) arguments?.getString("shortcut") else null
        filter = savedInstanceState?.getInt("filter") ?: arguments?.getInt("filter") ?: 0
        return NestedScrollView(requireContext()).apply {
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(12), dp(16), dp(16))
                addView(MaterialTextView(context).apply {
                    setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
                    setText(R.string.notification_channel_background_operations_name)
                    androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
                })
                filters = LinearLayout(context)
                addView(filters)
                updateFilters()
                addView(LinearLayout(context).apply {
                    addView(control(R.string.ops_clear) { confirmForget(null) })
                    addView(iconButton(R.drawable.ic_settings, R.string.ops_settings) {
                        controlsExpanded = !controlsExpanded
                        showPreferences()
                    })
                })
                preferencesBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                addView(preferencesBox)
                list = LinearLayout(context).also { it.orientation = LinearLayout.VERTICAL; addView(it) }
            })
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("expanded", expanded)
        outState.putInt("filter", filter)
    }
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) { refreshList() }

    private fun updateFilters() {
        filters.removeAllViews()
        listOf(R.string.ops_all, R.string.ops_active, R.string.ops_errors).forEachIndexed { index, title ->
            filters.addView(control(title) {
                filter = index
                updateFilters()
                refreshList()
            }.apply {
                isSelected = filter == index
                if (isSelected) background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(18).toFloat()
                    setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(accent, 38))
                }
            })
        }
    }

    private fun iconButton(icon: Int, description: Int, click: () -> Unit) =
        androidx.appcompat.widget.AppCompatImageButton(requireContext(), null, android.R.attr.borderlessButtonStyle).apply {
            setImageResource(icon)
            imageTintList = android.content.res.ColorStateList.valueOf(accent)
            contentDescription = getString(description)
            layoutParams = LinearLayout.LayoutParams(dp(48),dp(48))
            setOnClickListener { click() }
        }

    private fun showPreferences() {
        preferencesBox.removeAllViews()
        if (!controlsExpanded) return
        viewLifecycleOwner.lifecycleScope.launch {
            val client = screen?.clientRepository?.getOwncloudClient() ?: return@launch
            val prefs = withContext(Dispatchers.IO) { runCatching { FileOperationMonitor.preferences(client) }.getOrNull() }
            if (!controlsExpanded || screen?.clientRepository?.getOwncloudClient()?.filesDavUri != client.filesDavUri) return@launch
            preferencesBox.removeAllViews()
            if (prefs == null || !prefs.supported) {
                preferencesBox.addView(label(getString(R.string.ops_unavailable)))
                return@launch
            }
            fun toggle(key: String, title: Int, checked: Boolean, enabled: Boolean) {
                preferencesBox.addView(com.google.android.material.materialswitch.MaterialSwitch(requireContext()).apply {
                    setText(title)
                    isChecked = checked
                    isEnabled = enabled
                    setOnCheckedChangeListener { _, value ->
                        isEnabled = false
                        viewLifecycleOwner.lifecycleScope.launch {
                            val saved = withContext(Dispatchers.IO) {
                                runCatching { FileOperationMonitor.updatePreference(client, key, value) }.isSuccess
                            }
                            if (!saved) android.widget.Toast.makeText(requireContext(), R.string.ops_unavailable, android.widget.Toast.LENGTH_LONG).show()
                            showPreferences()
                        }
                    }
                })
            }
            toggle("operation_auto_open", R.string.ops_auto_open, prefs.autoOpen, true)
            toggle("show_dialog_deletion", R.string.ops_ask_delete, !prefs.skipConfirmation, prefs.trashAvailable)
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): android.app.Dialog =
        object : com.google.android.material.bottomsheet.BottomSheetDialog(requireContext(), theme) {
            override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
                if (event.keyCode == android.view.KeyEvent.KEYCODE_Z && event.isCtrlPressed && !event.isAltPressed) {
                    if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        applyShortcut(if (event.isShiftPressed) "redo" else "undo")
                    }
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }

    private fun applyShortcut(action: String) {
        val batch = FileOperationMonitor.shortcuts.next(account ?: return, batches, action)
        if (batch == null) android.widget.Toast.makeText(requireContext(), R.string.ops_no_receipt, android.widget.Toast.LENGTH_SHORT).show()
        else act(batch.id, action, null)
    }

    private fun control(label: Int, click: () -> Unit) =
        android.widget.Button(requireContext(), null, android.R.attr.borderlessButtonStyle).apply {
            setText(label)
            setTextColor(accent)
            isAllCaps = false
            minimumWidth = 0
            minWidth = 0
            setOnClickListener { click() }
        }

    private fun label(text: String) = MaterialTextView(requireContext()).apply {
        this.text = text
        setPadding(dp(8),dp(6),dp(8),dp(6))
    }

    private fun box(state: String) = LinearLayout(requireContext()).apply {
        orientation = LinearLayout.VERTICAL
        val color = when (state) {
            "preparing", "queued" -> 0xff4789d8
            "running" -> 0xffdeaa36
            "completed", "succeeded" -> 0xff41985c
            "failed","conflict" -> 0xffcc5454
            else -> 0xff977eb5
        }.toInt()
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(color, 12))
            setStroke(dp(if (FileOperationMonitor.isActive(state)) 2 else 1), color)
        }
        layoutParams = LinearLayout.LayoutParams(-1,-2).apply { setMargins(0,dp(4),0,dp(4)) }
        setPadding(dp(6),dp(2),dp(6),dp(2))
    }

    private fun refreshList() {
        refresh?.cancel()
        refresh = viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var previous: Triple<List<FileOperationMonitor.Batch>, FileOperationMonitor.Page?, Boolean>? = null
                while (isActive) {
                    val client = screen?.clientRepository?.getOwncloudClient() ?: return@repeatOnLifecycle
                    val key = client.filesDavUri.toString()
                    if (account != null && account != key) { expanded = null; cursor = -1; navigation.clear(); list.removeAllViews(); controlsExpanded = false; preferencesBox.removeAllViews() }
                    account = key
                    val preparing = FileOperationMonitor.localBatches(client).filter { it.state == "preparing" }
                    if (preparing.isNotEmpty() && previous == null && filter != 2) {
                        list.removeAllViews()
                        preparing.forEach { render(it, null) }
                    }
                    val result = withContext(Dispatchers.IO) {
                        val (batches, failed) = FileOperationMonitor.timeline(client)
                        val batch = batches.find { it.id == expanded }
                        val page = batch?.let {
                            val entries = it.entries
                            when {
                                entries != null -> FileOperationMonitor.Page(entries.drop(cursor+1).take(50), (cursor+50).takeIf { end -> end+1 < entries.size })
                                it.id.matches(Regex("[a-f0-9]{32}")) -> runCatching { FileOperationMonitor.details(client,it.id,cursor) }.getOrNull()
                                it.name != null -> FileOperationMonitor.Page(listOf(FileOperationMonitor.Entry(it.name,it.state)),null)
                                else -> FileOperationMonitor.Page(emptyList(),null)
                            }
                        }
                        Triple(batches,page,failed)
                    }
                    if (screen?.clientRepository?.getOwncloudClient()?.filesDavUri?.toString() != key) continue
                    if (result != previous) {
                        batches = result.first
                        list.removeAllViews()
                        if (result.third) list.addView(label(getString(R.string.file_details_no_content)))
                        val filtered = result.first.filter { b -> when(filter) {
                            1 -> FileOperationMonitor.isActive(b.state)
                            2 -> b.state in setOf("failed","uncertain","conflict","skipped")
                            else -> true
                        } }
                        if (filtered.isEmpty()) list.addView(label(getString(R.string.activities_no_results_headline)))
                        filtered.forEach { render(it,result.second) }
                        previous = result
                        pendingShortcut?.let { action ->
                            pendingShortcut = null
                            applyShortcut(action)
                        }
                    }
                    delay(4000)
                }
            }
        }
    }

    private fun render(batch: FileOperationMonitor.Batch, page: FileOperationMonitor.Page?) {
        val (operation, icon) = when(batch.operation) {
            "restore" -> R.string.restore_item to R.drawable.ic_history_back_arrow
            "empty-trash" -> R.string.action_empty_trashbin to R.drawable.nav_trashbin
            "purge" -> R.string.trashbin_file_remove to R.drawable.ic_delete
            "delete" -> R.string.common_delete to R.drawable.ic_action_delete_grey
            "rename" -> R.string.common_rename to R.drawable.ic_rename
            "copy" -> R.string.common_copy to R.drawable.ic_content_copy
            else -> R.string.folder_picker_move_button_text to R.drawable.ic_history_back_arrow
        }
        val card = box(batch.state)
        list.addView(card)
        val title = when (batch.action) {
            "undo" -> getString(R.string.ops_undo) + " · " + getString(operation)
            "redo" -> getString(R.string.ops_redo) + " · " + getString(operation)
            "retry" -> getString(R.string.ops_retry) + " · " + getString(operation)
            else -> getString(operation)
        }
        val progressLabel = if (batch.state == "preparing") getString(R.string.ops_preparing)
            else batch.done?.let { "$it / ${batch.total}" } ?: batch.total.toString()
        val header = label(title + "   " + progressLabel +
            (batch.name?.let { "\n$it" } ?: ""))
        header.setCompoundDrawablesRelativeWithIntrinsicBounds(icon,0,0,0)
        header.compoundDrawablePadding = dp(10)
        header.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(accent)
        header.contentDescription = header.text.toString() + ", " + getString(stateLabel(batch.state))
        header.minimumHeight = dp(48)
        header.isFocusable = true
        header.setOnClickListener {
            expanded = if (expanded == batch.id) null else batch.id
            cursor = -1; navigation.clear(); refreshList()
        }
        card.addView(LinearLayout(requireContext()).apply {
            addView(header, LinearLayout.LayoutParams(0,-2,1f))
            if (batch.state != "preparing") {
                addView(iconButton(R.drawable.ic_close, R.string.ops_forget) {
                    if (FileOperationMonitor.isActive(batch.state)) {
                        confirmForget(batch.id)
                    } else {
                        act(batch.id, "forget", null)
                    }
                })
            }
        })
        if (batch.done != null && batch.done < batch.total) card.addView(ProgressBar(requireContext(),null,android.R.attr.progressBarStyleHorizontal).apply {
            max = batch.total; progress = batch.done; progressTintList = android.content.res.ColorStateList.valueOf(accent)
        })
        if (expanded != batch.id) return
        fun actions(parent: LinearLayout, state: String, ordinal: Int?) {
            if (FileOperationMonitor.isActive(state)) return
            val row = LinearLayout(requireContext()); parent.addView(row)
            if (state in setOf("failed","conflict","skipped")) row.addView(control(R.string.ops_retry) { act(batch.id,"retry",ordinal) })
            val hasSuccess = if (ordinal == null) batch.succeeded > 0 else state == "succeeded"
            if (hasSuccess && batch.operation !in setOf("purge", "empty-trash")) {
                if (batch.action == "undo") row.addView(control(R.string.ops_redo) { act(batch.id,"redo",ordinal) })
                else row.addView(control(R.string.ops_undo) { act(batch.id,"undo",ordinal) })
            }

        }
        actions(card,batch.state,null)
        if (page == null) card.addView(label(getString(R.string.file_details_no_content)))
        page?.entries?.forEach { e ->
            val item = box(e.state); card.addView(item)
            val info = label(listOfNotNull(e.name,e.destination?.let { "→ $it" },e.error?.let(::reason)).joinToString("\n"))
            info.contentDescription = info.text.toString()+", "+getString(stateLabel(e.state)); item.addView(info)
            e.ordinal?.let { actions(item,e.state,it) }
        }
        if (navigation.isNotEmpty()) card.addView(control(R.string.ops_previous) { cursor = navigation.removeAt(navigation.lastIndex); refreshList() })
        page?.nextAfter?.let { next -> card.addView(control(R.string.ops_next) { navigation.add(cursor); cursor = next; refreshList() }) }
    }

    private fun reason(code: String?): String = when (code) {
        "undo_unavailable", "redo_unavailable", "retry_unavailable" -> getString(R.string.ops_no_receipt)
        "operation_forbidden" -> getString(R.string.ops_forbidden)
        "source_changed", "destination_exists", "operation_conflict", "external_storage_changed" -> getString(R.string.ops_changed)
        "operation_busy", "file_busy", "operation_locked" -> getString(R.string.ops_busy)
        else -> getString(R.string.ops_action_error, code ?: getString(R.string.ops_unavailable))
    }

    private fun confirmForget(id:String?) {
        androidx.appcompat.app.AlertDialog.Builder(requireContext())
            .setMessage(if (id == null) R.string.ops_clear_confirm else R.string.ops_forget_confirm)
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(android.R.string.ok) { _,_ -> act(id,"forget",null) }.show()
    }

    private fun act(id:String?, action:String, ordinal:Int?) {
        if (actionJob?.isActive == true) return
        actionJob = viewLifecycleOwner.lifecycleScope.launch {
            val client = screen?.clientRepository?.getOwncloudClient() ?: return@launch
            if (client.filesDavUri.toString() != account) return@launch
            val commandKey = listOf(account,id,action,ordinal).joinToString("|")
            val uuid = requestIds.getOrPut(commandKey) { java.util.UUID.randomUUID().toString() }
            val local = id != null && !id.matches(Regex("[a-f0-9]{32}"))
            var newBatch: String? = null
            val failure = withContext(Dispatchers.IO) {
                runCatching {
                    if (!local) newBatch = FileOperationMonitor.action(client,id,action,ordinal,uuid)
                    else if (action != "forget") newBatch = FileOperationMonitor.localAction(client, checkNotNull(id), action)
                    else if (FileOperationMonitor.localBatches(client).any { it.id == id && it.done != it.total }) throw IOException("operation_busy")
                }.exceptionOrNull()
            }
            if (failure != null) android.widget.Toast.makeText(requireContext(),reason(failure.message),android.widget.Toast.LENGTH_LONG).show()
            else {
                val owner = client.filesDavUri.toString()
                val result = newBatch
                if (id != null && result != null && action in setOf("undo", "redo")) {
                    FileOperationMonitor.shortcuts.applied(owner, id, ordinal, result)
                }
                if (action != "forget") (screen as? FileDisplayActivity)?.refreshAfterFileAction(owner, result?.takeUnless { local })
                requestIds.remove(commandKey)
                if (action=="forget") { FileOperationMonitor.forgetLocal(client,id); expanded=null }
            }
            refreshList()
        }
    }

    companion object {
        internal fun operationLabel(action: String): Int = when (action) {
            "restore" -> R.string.restore_item
            "empty-trash" -> R.string.action_empty_trashbin
            "purge" -> R.string.trashbin_file_remove
            "delete" -> R.string.common_delete
            "rename" -> R.string.common_rename
            "copy" -> R.string.common_copy
            else -> R.string.folder_picker_move_button_text
        }

        internal fun stateLabel(state: String): Int = when (state) {
            "completed" -> R.string.file_migration_ok_finished
            "succeeded" -> R.string.assistant_task_status_successful
            "preparing" -> R.string.ops_preparing
            "queued" -> R.string.assistant_task_status_scheduled
            "running" -> R.string.assistant_task_status_running
            "failed", "conflict" -> R.string.assistant_task_status_failed
            "skipped" -> R.string.uploads_view_upload_status_skip
            else -> R.string.assistant_task_status_unknown
        }
    }
}
