/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.asynctasks

import androidx.lifecycle.lifecycleScope
import com.nextcloud.android.lib.resources.directediting.DirectEditingOpenFileRemoteOperation
import com.nextcloud.client.account.User
import com.nextcloud.utils.EditorUtils
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.ui.activity.EditorWebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TextEditorLoadUrlTask(
    private val editorWebView: EditorWebView,
    private val user: User,
    private val file: OCFile,
    private val editorUtils: EditorUtils
) {
    fun execute(): Job = editorWebView.lifecycleScope.launch(Dispatchers.Main) {
        val url = withContext(Dispatchers.IO) { fetchUrl() }

        editorWebView.onUrlLoaded(url)
    }

    private fun fetchUrl(): String? {
        val editor = editorUtils.getAvailableEditor(user, file.mimeType) ?: return null
        val result = DirectEditingOpenFileRemoteOperation(file.remotePath, editor.id)
            .executeNextcloudClient(user, editorWebView)
        if (!result.isSuccess) return null

        return result.resultData
    }
}
