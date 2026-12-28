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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.File
import java.net.URLDecoder
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

class RichDocumentDownloader(private val activity: AppCompatActivity, private val clientRepository: ClientRepository) {
    fun download(uri: Uri, filename: String?, userAgent: String?) {
        activity.lifecycleScope.launch(Dispatchers.IO) {
            val isSaved = try {
                downloadAndSave(uri.toString(), filename, userAgent)
            } catch (e: Exception) {
                Log_OC.e(TAG, "download failed: $e")
                false
            }

            showMessage(isSaved)
        }
    }

    private suspend fun downloadAndSave(url: String, filename: String?, userAgent: String?): Boolean {
        val client = createHttpClient() ?: return false
        val request = createRequest(url, userAgent)

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Log_OC.e(TAG, "server returned ${response.code} for download")
                return false
            }

            val resolvedFilename = if (filename.isNullOrBlank()) {
                getFilenameFromHeader(response)
            } else {
                decodeFilename(filename)
            }

            return saveToDownloads(response.body, resolvedFilename)
        }
    }

    private suspend fun createHttpClient(): OkHttpClient? {
        val nextcloudClient = clientRepository.getNextcloudClient() ?: return null

        return nextcloudClient.client.newBuilder()
            .hostnameVerifier(HttpsURLConnection.getDefaultHostnameVerifier())
            .build()
    }

    private fun createRequest(url: String, userAgent: String?): Request {
        val requestBuilder = Request.Builder().url(url)
        val cookie = CookieManager.getInstance().getCookie(url)

        if (cookie != null) {
            requestBuilder.header(COOKIE_HEADER, cookie)
        }

        if (userAgent != null) {
            requestBuilder.header(USER_AGENT_HEADER, userAgent)
        }

        return requestBuilder.build()
    }

    private fun decodeFilename(filename: String): String {
        val decodedFilename = Uri.decode(filename)

        return File(decodedFilename).name
    }

    private fun getFilenameFromHeader(response: Response): String {
        val contentDisposition = response.header(CONTENT_DISPOSITION_HEADER)

        return extractFilenameFromDisposition(contentDisposition) ?: randomFilename()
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

    private fun extractFilenameFromDisposition(disposition: String?): String? {
        if (disposition.isNullOrBlank()) return null
        return extractExtendedFilename(disposition) ?: extractPlainFilename(disposition)
    }

    private fun extractExtendedFilename(disposition: String): String? {
        val regex = EXTENDED_FILENAME_REGEX.toRegex(RegexOption.IGNORE_CASE)
        val value = regex.find(disposition)?.groupValues?.get(1)?.trim() ?: return null
        return runCatching { URLDecoder.decode(value, EXTENDED_FILENAME_ENCODER) }.getOrNull()
    }

    private fun extractPlainFilename(disposition: String): String? {
        val regex = PLAIN_FILENAME_REGEX.toRegex(RegexOption.IGNORE_CASE)
        return regex.find(disposition)?.groupValues?.get(1)?.trim()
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
        private const val EXTENDED_FILENAME_REGEX = """filename\*\s*=\s*[^']*''([^;]+)"""
        private const val PLAIN_FILENAME_REGEX = """filename\s*=\s*"?([^";]+)"?"""
        private const val EXTENDED_FILENAME_ENCODER = "UTF-8"
    }
}
