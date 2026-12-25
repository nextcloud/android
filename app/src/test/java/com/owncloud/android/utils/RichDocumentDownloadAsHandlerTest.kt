/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.utils

import android.net.Uri
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.utils.SnackbarUtil
import com.owncloud.android.R
import com.owncloud.android.lib.common.OwnCloudAccount
import com.owncloud.android.ui.activity.EditorWebView
import com.owncloud.android.ui.asynctasks.PrintAsyncTask
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RichDocumentDownloadAsHandlerTest {

    private val uri = mockk<Uri>()
    private val activity = mockk<EditorWebView>(relaxed = true)
    private val accountManager = mockk<UserAccountManager>()
    private val downloads = mutableListOf<Pair<Uri, String?>>()
    private val handler = RichDocumentDownloadAsHandler(activity, accountManager) { url, name ->
        downloads.add(url to name)
    }

    @Before
    fun setUp() {
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } returns uri
        every { activity.runOnUiThread(any()) } answers { firstArg<Runnable>().run() }
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `downloads an export with its file name`() {
        handler.handle("""{"Type":"pdf","filename":"a.pdf","URL":"https://example.com/a"}""")

        assertEquals(listOf(uri to "a.pdf"), downloads)
    }

    @Test
    fun `downloads an export without a file name`() {
        handler.handle("""{"format":"pdf","url":"https://example.com/a"}""")

        assertEquals(listOf<Pair<Uri, String?>>(uri to null), downloads)
    }

    @Test
    fun `opens a slideshow instead of downloading it`() {
        handler.handle("""{"Type":"slideshow","URL":"https://example.com/a"}""")

        assertTrue(downloads.isEmpty())
        verify { activity.startActivity(any()) }
    }

    @Test
    fun `reports a print request without an account`() {
        mockkStatic(SnackbarUtil::class)
        every { SnackbarUtil.show(activity, R.string.failed_to_print) } returns Unit
        every { accountManager.currentOwnCloudAccount } returns null

        handler.handle("""{"Type":"print","URL":"https://example.com/a"}""")

        assertTrue(downloads.isEmpty())
        verify { SnackbarUtil.show(activity, R.string.failed_to_print) }
    }

    @Test
    fun `starts print task when account is available`() {
        val account = mockk<OwnCloudAccount>()
        every { account.name } returns "user@example.com"
        every { accountManager.currentOwnCloudAccount } returns account

        mockkStatic(FileStorageUtils::class)
        every { FileStorageUtils.getTemporalPath("user@example.com") } returns "/tmp"

        mockkConstructor(PrintAsyncTask::class)
        every { anyConstructed<PrintAsyncTask>().execute() } returns mockk()

        handler.handle("""{"Type":"print","URL":"https://example.com/a"}""")

        assertTrue(downloads.isEmpty())
        verify { anyConstructed<PrintAsyncTask>().execute() }
    }

    @Test
    fun `ignores a message it cannot read`() {
        handler.handle("not json")

        assertTrue(downloads.isEmpty())
        verify(exactly = 0) { activity.startActivity(any()) }
    }
}
