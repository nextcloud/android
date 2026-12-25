/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.utils

import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.utils.SnackbarUtil
import com.owncloud.android.R
import com.owncloud.android.ui.activity.EditorWebView
import com.owncloud.android.ui.activity.ExternalSiteWebView
import com.owncloud.android.ui.asynctasks.PrintAsyncTask
import java.io.File
import java.lang.ref.WeakReference

class RichDocumentDownloadAsHandler(
    private val activity: EditorWebView,
    private val accountManager: UserAccountManager,
    private val download: (Uri, String?) -> Unit
) {
    fun handle(json: String?) {
        val result = RichDocumentDownloadAsParser.parse(json) ?: return
        val url = result.url.toUri()
        when (result.format) {
            PRINT -> printFile(url)
            SLIDESHOW -> showSlideShow(url)
            else -> download(url, result.filename)
        }
    }

    private fun printFile(url: Uri) {
        activity.runOnUiThread {
            val account = accountManager.currentOwnCloudAccount
            if (account == null) {
                SnackbarUtil.show(activity, R.string.failed_to_print)
                return@runOnUiThread
            }
            val targetFile = File(FileStorageUtils.getTemporalPath(account.name) + "/print.pdf")
            PrintAsyncTask(targetFile, url.toString(), WeakReference(activity)).execute()
        }
    }

    private fun showSlideShow(url: Uri) {
        activity.runOnUiThread {
            val intent = Intent(activity, ExternalSiteWebView::class.java)
            intent.putExtra(ExternalSiteWebView.EXTRA_URL, url.toString())
            intent.putExtra(ExternalSiteWebView.EXTRA_SHOW_SIDEBAR, false)
            intent.putExtra(ExternalSiteWebView.EXTRA_SHOW_TOOLBAR, false)
            activity.startActivity(intent)
        }
    }

    companion object {
        private const val PRINT = "print"
        private const val SLIDESHOW = "slideshow"
    }
}
