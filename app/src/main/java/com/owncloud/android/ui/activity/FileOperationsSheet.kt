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
import com.google.android.material.button.MaterialButton
import com.google.android.material.textview.MaterialTextView
import com.owncloud.android.R
import com.owncloud.android.operations.FileOperationMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException
import kotlin.math.roundToInt

class FileOperationsSheet : BottomSheetDialogFragment() {
    private var displayedAccount: String? = null
    private var expanded: String? = null
    private var refresh: Job? = null
    private var visibleEntries = 25

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        expanded = savedInstanceState?.getString("expanded")
        return NestedScrollView(requireContext()).apply {
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val padding = (16 * resources.displayMetrics.density).roundToInt()
                setPadding(padding, padding, padding, padding)
            })
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("expanded", expanded)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val content = (view as NestedScrollView).getChildAt(0) as LinearLayout
        content.addView(MaterialTextView(requireContext()).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
            setText(R.string.notification_channel_background_operations_name)
            androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
        })
        val list = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        content.addView(list)
        list.addView(MaterialTextView(requireContext()).apply { setText(R.string.common_loading) })
        observe(list)
    }

    private fun observe(list: LinearLayout) {
        refresh?.cancel()
        refresh = viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var previous: Pair<List<FileOperationMonitor.Batch>, List<FileOperationMonitor.Entry>>? = null
                while (isActive) {
                    val client = (activity as? FileDisplayActivity)?.clientRepository?.getOwncloudClient()
                    val account = client?.filesDavUri?.toString()
                    if (displayedAccount != account) {
                        displayedAccount = account
                        expanded = null
                        previous = null
                        list.removeAllViews()
                    }
                    val data = if (client == null) null else withContext(Dispatchers.IO) {
                        try {
                            val local = FileOperationMonitor.localBatches(client)
                            val remote = try {
                                FileOperationMonitor.recent(client)
                            } catch (error: IOException) {
                                if (local.isEmpty()) throw error else emptyList()
                            }
                            val selected = expanded?.let { id -> local.find { it.id == id } }
                            val id = expanded?.takeIf { id -> remote.any { it.id == id } }
                            val entries = selected?.entries ?: if (selected != null && selected.name != null) {
                                listOf(FileOperationMonitor.Entry(selected.name, selected.state))
                            } else {
                                id?.let { FileOperationMonitor.details(client, it) } ?: emptyList()
                            }
                            FileOperationMonitor.merge(local, remote) to entries
                        } catch (_: IOException) {
                            null
                        } catch (_: JSONException) {
                            null
                        }
                    }
                    if ((activity as? FileDisplayActivity)?.clientRepository?.getOwncloudClient()?.filesDavUri?.toString() != account) {
                        list.removeAllViews()
                        expanded = null
                        previous = null
                        continue
                    }
                    if (data == null || data != previous) {
                        list.removeAllViews()
                        if (data == null || data.first.isEmpty()) {
                            list.addView(MaterialTextView(requireContext()).apply {
                                setText(if (data == null) R.string.file_details_no_content else R.string.activities_no_results_headline)
                            })
                        } else {
                            for (batch in data.first) renderBatch(list, batch, data.second)
                        }
                        previous = data
                    }
                    delay(4000)
                }
            }
        }
    }

    private fun renderBatch(list: LinearLayout, batch: FileOperationMonitor.Batch, items: List<FileOperationMonitor.Entry>) {
        val operation = when (batch.operation) {
            "empty-trash" -> R.string.action_empty_trashbin
            "rename" -> R.string.common_rename
            "purge" -> R.string.trashbin_file_remove
            "copy" -> R.string.common_copy
            "delete" -> R.string.common_delete
            else -> R.string.folder_picker_move_button_text
        }
        list.addView(MaterialButton(requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            val title = batch.name?.let { getString(R.string.file_operations_item, getString(operation), it) } ?: getString(operation)
            text = getString(R.string.file_operations_count, title, getString(stateLabel(batch.state)), batch.total)
            isAllCaps = false
            setOnClickListener {
                expanded = if (expanded == batch.id) null else batch.id
                visibleEntries = 25
                observe(list)
            }
        })
        if (batch.done != null && batch.done < batch.total) {
            list.addView(ProgressBar(requireContext(), null, android.R.attr.progressBarStyleHorizontal).apply {
                max = batch.total
                progress = batch.done
            })
        }
        if (batch.id != expanded) return
        for (entry in items.take(visibleEntries)) {
            list.addView(MaterialTextView(requireContext()).apply {
                text = getString(R.string.file_operations_item, entry.name, getString(stateLabel(entry.state)))
            })
        }
        if (batch.entries != null && batch.entries.size < batch.total && visibleEntries >= items.size) {
            list.addView(MaterialTextView(requireContext()).apply {
                text = getString(R.string.file_operations_details_shown, batch.entries.size, batch.total)
            })
        }
        if (items.size > visibleEntries) {
            list.addView(MaterialButton(requireContext()).apply {
                setText(R.string.show_all)
                setOnClickListener {
                    visibleEntries = items.size
                    observe(list)
                }
            })
        }
    }

    private fun stateLabel(state: String): Int = when (state) {
        "completed" -> R.string.file_migration_ok_finished
        "succeeded" -> R.string.assistant_task_status_successful
        "queued" -> R.string.assistant_task_status_scheduled
        "running" -> R.string.assistant_task_status_running
        "failed", "conflict" -> R.string.assistant_task_status_failed
        "skipped" -> R.string.uploads_view_upload_status_skip
        else -> R.string.assistant_task_status_unknown
    }
}
