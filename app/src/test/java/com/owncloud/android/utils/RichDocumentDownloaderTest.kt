/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.utils

import android.app.Activity
import android.content.ContentResolver
import android.net.Uri
import android.webkit.CookieManager
import androidx.appcompat.app.AppCompatActivity
import com.nextcloud.common.NextcloudClient
import com.nextcloud.repository.ClientRepository
import com.nextcloud.utils.SnackbarUtil
import com.owncloud.android.R
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class RichDocumentDownloaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val activity = mockk<AppCompatActivity>(relaxed = true)
    private val contentResolver = mockk<ContentResolver>()
    private val clientRepository = mockk<ClientRepository>()
    private val cookieManager = mockk<CookieManager>()
    private val downloader = RichDocumentDownloader(activity, clientRepository)

    @Before
    fun setUp() {
        every { activity.cacheDir } returns tempFolder.root
        every { activity.contentResolver } returns contentResolver
        every { activity.runOnUiThread(any()) } answers { firstArg<Runnable>().run() }

        mockkStatic(CookieManager::class)
        every { CookieManager.getInstance() } returns cookieManager
        every { cookieManager.getCookie(any()) } returns "session=abc"

        mockkStatic(SnackbarUtil::class)
        every { SnackbarUtil.show(any<Activity>(), any<Int>()) } returns Unit

        mockkConstructor(FileExportUtils::class)
        every { anyConstructed<FileExportUtils>().exportFile(any(), any(), any(), any(), any()) } returns Unit
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `shows failure when client is unavailable`() = runBlocking {
        coEvery { clientRepository.getNextcloudClient() } returns null

        downloader.downloadWithOkHttp("https://example.com/export", "doc.pdf", "TestAgent")

        verify { SnackbarUtil.show(activity, R.string.failed_to_download) }
    }

    @Test
    fun `shows failure on unsuccessful response`() = runBlocking {
        stubNextcloudClient { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(HTTP_FORBIDDEN)
                .message("Forbidden")
                .body("".toResponseBody("text/plain".toMediaType()))
                .build()
        }

        downloader.downloadWithOkHttp("https://example.com/export", "doc.pdf", "TestAgent")

        verify { SnackbarUtil.show(activity, R.string.failed_to_download) }
        verify(exactly = 0) { anyConstructed<FileExportUtils>().exportFile(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `sends cookies and user agent and exports downloaded file`() = runBlocking {
        var capturedRequest: Request? = null
        stubNextcloudClient { chain ->
            capturedRequest = chain.request()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(HTTP_OK)
                .message("OK")
                .header("Content-Disposition", """attachment; filename="header.pdf"""")
                .body("pdf-data".toResponseBody("application/pdf".toMediaType()))
                .build()
        }

        downloader.downloadWithOkHttp("https://example.com/export", "My%20doc.pdf", "TestAgent")

        assertEquals("session=abc", capturedRequest?.header("Cookie"))
        assertEquals("TestAgent", capturedRequest?.header("User-Agent"))
        verify {
            anyConstructed<FileExportUtils>().exportFile(
                "My doc.pdf",
                "application/pdf",
                contentResolver,
                null,
                any()
            )
        }
        verify { SnackbarUtil.show(activity, R.string.downloader_download_succeeded_ticker) }
    }

    @Test
    fun `uses random file name when none is provided`() {
        stubNextcloudClient { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(HTTP_OK)
                .message("OK")
                .body("raw-data".toResponseBody(null))
                .build()
        }

        runBlocking {
            RichDocumentDownloader(activity, clientRepository, scope = this)
                .download(mockUri("https://example.com/export"), null, null)
        }

        verify {
            anyConstructed<FileExportUtils>().exportFile(
                match { it.startsWith("file_") },
                "application/octet-stream",
                contentResolver,
                null,
                any()
            )
        }
        verify { SnackbarUtil.show(activity, R.string.downloader_download_succeeded_ticker) }
    }

    @Test
    fun `shows failure when download throws`() {
        coEvery { clientRepository.getNextcloudClient() } throws IOException("network error")

        runBlocking {
            RichDocumentDownloader(activity, clientRepository, scope = this)
                .download(mockUri("https://example.com/export"), "doc.pdf", null)
        }

        verify { SnackbarUtil.show(activity, R.string.failed_to_download) }
    }

    @Test
    fun `does not show failure when download is cancelled`() {
        coEvery { clientRepository.getNextcloudClient() } throws CancellationException("cancelled")

        runBlocking {
            RichDocumentDownloader(activity, clientRepository, scope = this)
                .download(mockUri("https://example.com/export"), "doc.pdf", null)
        }

        verify(exactly = 0) { SnackbarUtil.show(activity, R.string.failed_to_download) }
    }

    private fun mockUri(value: String): Uri = mockk {
        every { this@mockk.toString() } returns value
    }

    private fun stubNextcloudClient(interceptor: Interceptor) {
        val okHttpClient = OkHttpClient.Builder().addInterceptor(interceptor).build()
        val nextcloudClient = mockk<NextcloudClient>()
        every { nextcloudClient.client } returns okHttpClient
        coEvery { clientRepository.getNextcloudClient() } returns nextcloudClient
    }

    companion object {
        private const val HTTP_OK = 200
        private const val HTTP_FORBIDDEN = 403
    }
}
