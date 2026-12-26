/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.utils

import android.net.Uri
import android.webkit.CookieManager
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.nextcloud.repository.ClientRepository
import com.nextcloud.utils.SnackbarUtil
import com.owncloud.android.R
import com.owncloud.android.lib.common.utils.Log_OC
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import java.io.File
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

class RichDocumentDownloader(
    private val activity: AppCompatActivity,
    private val clientRepository: ClientRepository,
    private val scope: CoroutineScope? = null
) {
    fun download(uri: Uri, filename: String?, userAgent: String?) {
        (scope ?: activity.lifecycleScope).launch(Dispatchers.IO) {
            try {
                downloadWithOkHttp(uri.toString(), filename, userAgent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log_OC.e(TAG, "download failed: $e")
                showMessage(false)
            }
        }
    }

    private suspend fun createClient(): OkHttpClient? = clientRepository.getNextcloudClient()?.client
        ?.newBuilder()
        ?.hostnameVerifier(HttpsURLConnection.getDefaultHostnameVerifier())
        ?.build()

    internal suspend fun downloadWithOkHttp(url: String, filename: String?, userAgent: String?) {
        val client = createClient() ?: return showMessage(false)
        val requestBuilder = Request.Builder().url(url).get()

        CookieManager.getInstance().getCookie(url)?.let { requestBuilder.header(COOKIE_HEADER, it) }
        userAgent?.let { requestBuilder.header(USER_AGENT_HEADER, it) }

        client.newCall(requestBuilder.build()).execute().use { response ->
            val body = response.body
            if (!response.isSuccessful) {
                Log_OC.e(TAG, "server returned ${response.code} for download")
                showMessage(false)
                return
            }

            val disposition = response.header(CONTENT_DISPOSITION_HEADER)
            val resolvedName = DownloadFileName.resolve(filename, disposition) ?: randomFilename()
            val result = saveToDownloads(body, resolvedName)
            showMessage(result)
        }
    }

    private fun showMessage(success: Boolean) {
        activity.runOnUiThread {
            val message = if (success) {
                R.string.downloader_download_succeeded_ticker
            } else {
                R.string.failed_to_download
            }

            SnackbarUtil.show(activity, message)
        }
    }

    private fun saveToDownloads(body: ResponseBody, filename: String): Boolean {
        val mimeType = body.contentType()?.let { "${it.type}/${it.subtype}" } ?: DEFAULT_MIME_TYPE
        val tempFile = File.createTempFile(TEMP_PREFIX, null, activity.cacheDir)

        return try {
            tempFile.outputStream().use { output -> body.byteStream().copyTo(output) }
            FileExportUtils().exportFile(filename, mimeType, activity.contentResolver, null, tempFile)
            true
        } finally {
            tempFile.delete()
        }
    }

    private fun randomFilename(): String = "file_" + UUID.randomUUID().toString().take(RANDOM_NAME_LENGTH)

    companion object {
        private const val TAG = "RichDocumentDownloader"
        private const val COOKIE_HEADER = "Cookie"
        private const val USER_AGENT_HEADER = "User-Agent"
        private const val CONTENT_DISPOSITION_HEADER = "Content-Disposition"
        private const val DEFAULT_MIME_TYPE = "application/octet-stream"
        private const val TEMP_PREFIX = "richdocument_download"
        private const val RANDOM_NAME_LENGTH = 8
    }
}
