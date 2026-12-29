/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.asynctasks

import androidx.lifecycle.lifecycleScope
import com.nextcloud.client.account.User
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.operations.RichDocumentsUrlOperation
import com.owncloud.android.ui.activity.EditorWebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RichDocumentsLoadUrlTask(
    private val editorWebView: EditorWebView,
    private val user: User,
    private val file: OCFile
) {
    fun execute(): Job = editorWebView.lifecycleScope.launch(Dispatchers.Main) {
        val url = withContext(Dispatchers.IO) { fetchUrl() }

        editorWebView.onUrlLoaded(url)
    }

    private fun fetchUrl(): String? {
        val result = RichDocumentsUrlOperation(file.localId).execute(user, editorWebView)
        if (!result.isSuccess) return null

        return result.singleData as? String
    }
}
