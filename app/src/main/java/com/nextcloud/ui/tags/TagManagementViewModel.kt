/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.ui.tags

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nextcloud.repository.ClientRepository
import com.nextcloud.ui.tags.model.TagUiState
import com.nextcloud.utils.ResultParser
import com.owncloud.android.R
import com.owncloud.android.lib.common.operations.RemoteOperation
import com.owncloud.android.lib.resources.tags.CreateTagRemoteOperation
import com.owncloud.android.lib.resources.tags.DeleteTagRemoteOperation
import com.owncloud.android.lib.resources.tags.GetTagsRemoteOperation
import com.owncloud.android.lib.resources.tags.PutTagRemoteOperation
import com.owncloud.android.lib.resources.tags.Tag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

class TagManagementViewModel @Inject constructor(private val clientRepository: ClientRepository) : ViewModel() {

    private val _uiState = MutableStateFlow<TagUiState>(TagUiState.Loading)
    val uiState: StateFlow<TagUiState> = _uiState

    private val _assignedTagsChanges = Channel<List<Tag>>(Channel.CONFLATED)
    val assignedTagsChanges: Flow<List<Tag>> = _assignedTagsChanges.receiveAsFlow()

    private var fileId: Long = -1

    fun load(fileId: Long, currentTags: List<Tag>) {
        this.fileId = fileId
        val assignedTagNames = currentTags.map { it.name }.toSet()

        viewModelScope.launch(Dispatchers.IO) {
            val allTags = fetchAllTags()
            if (allTags == null) {
                _uiState.value = TagUiState.Error(R.string.failed_to_load_tags)
                return@launch
            }

            val assignedIds = allTags.filter { it.name in assignedTagNames }.map { it.id }.toSet()

            _uiState.value = TagUiState.Loaded(allTags = allTags, assignedTagIds = assignedIds)
        }
    }

    fun assignTag(tag: Tag) = updateAssignment(PutTagRemoteOperation(tag.id, fileId)) { it + tag.id }

    fun unassignTag(tag: Tag) = updateAssignment(DeleteTagRemoteOperation(tag.id, fileId)) { it - tag.id }

    fun createAndAssignTag(name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val client = clientRepository.getNextcloudClient() ?: return@launch
            if (!CreateTagRemoteOperation(name).execute(client).isSuccess) return@launch

            val allTags = fetchAllTags() ?: return@launch
            val newTag = allTags.find { it.name == name } ?: return@launch
            PutTagRemoteOperation(newTag.id, fileId).execute(client)

            _uiState.update { state ->
                if (state is TagUiState.Loaded) {
                    state.copy(allTags = allTags, assignedTagIds = state.assignedTagIds + newTag.id)
                } else {
                    TagUiState.Loaded(allTags = allTags, assignedTagIds = setOf(newTag.id))
                }
            }

            notifyAssignedTagsChanged()
        }
    }

    fun setSearchQuery(query: String) = updateLoadedState { it.copy(query = query) }

    private fun updateAssignment(operation: RemoteOperation<Void>, transform: (Set<String>) -> Set<String>) {
        viewModelScope.launch(Dispatchers.IO) {
            val client = clientRepository.getNextcloudClient() ?: return@launch
            if (!operation.execute(client).isSuccess) return@launch

            updateLoadedState { it.copy(assignedTagIds = transform(it.assignedTagIds)) }

            notifyAssignedTagsChanged()
        }
    }

    private suspend fun fetchAllTags(): List<Tag>? {
        val client = clientRepository.getOwncloudClient() ?: return null
        val result = GetTagsRemoteOperation().execute(client)

        return ResultParser.resultData(result)
    }

    private fun updateLoadedState(transform: (TagUiState.Loaded) -> TagUiState.Loaded) {
        _uiState.update { state -> if (state is TagUiState.Loaded) transform(state) else state }
    }

    private fun notifyAssignedTagsChanged() {
        val state = _uiState.value as? TagUiState.Loaded ?: return

        _assignedTagsChanges.trySend(state.allTags.filter { it.id in state.assignedTagIds })
    }
}
