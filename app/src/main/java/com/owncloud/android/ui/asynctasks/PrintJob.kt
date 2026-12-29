/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2019 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2019 Nextcloud GmbH
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.asynctasks

import android.print.PrintAttributes
import android.print.PrintManager
import androidx.core.content.getSystemService
import androidx.lifecycle.lifecycleScope
import com.nextcloud.utils.SnackbarUtil
import com.owncloud.android.R
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.ui.activity.FileActivity
import com.owncloud.android.ui.adapter.PrintAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.apache.commons.httpclient.HttpClient
import org.apache.commons.httpclient.HttpStatus
import org.apache.commons.httpclient.methods.GetMethod
import java.io.File
import java.io.IOException
import java.nio.file.Files

class PrintJob(private val activity: FileActivity, private val url: String, private val targetFile: File) {

    fun execute(): Job = activity.lifecycleScope.launch(Dispatchers.Main) {
        activity.showLoadingDialog(activity.getString(R.string.common_loading))
        val isDownloaded = withContext(Dispatchers.IO) { download() }
        activity.dismissLoadingDialog()

        val isPrintStarted = isDownloaded && print()
        if (!isPrintStarted) {
            SnackbarUtil.show(activity, R.string.failed_to_print)
        }
    }

    private fun download(): Boolean {
        var getMethod: GetMethod? = null

        return try {
            getMethod = GetMethod(url)
            val status = HttpClient().executeMethod(getMethod)
            if (status != HttpStatus.SC_OK) throw IOException("Unexpected HTTP status $status")

            val body = getMethod.responseBodyAsStream ?: throw IOException("Response has no body")
            val targetPath = targetFile.toPath()
            Files.createDirectories(targetPath.parent)
            Files.deleteIfExists(targetPath)

            val transferred = body.use { Files.copy(it, targetPath) }
            val expected = getMethod.responseContentLength
            if (expected > 0 && transferred != expected) {
                throw IOException("Transferred bytes ($transferred) != expected ($expected)")
            }

            true
        } catch (e: Exception) {
            Log_OC.e(TAG, "Error downloading file", e)
            false
        } finally {
            getMethod?.releaseConnection()
        }
    }

    private fun print(): Boolean {
        val printManager = activity.getSystemService<PrintManager>() ?: return false
        val printAdapter = PrintAdapter(targetFile.absolutePath)
        printManager.print(JOB_NAME, printAdapter, PrintAttributes.Builder().build())

        return true
    }

    companion object {
        private val TAG = PrintJob::class.java.simpleName
        private const val JOB_NAME = "Document"
    }
}
