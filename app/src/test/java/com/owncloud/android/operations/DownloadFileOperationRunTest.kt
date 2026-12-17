/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.operations

import android.content.Context
import android.net.Uri
import com.nextcloud.client.account.User
import com.nextcloud.common.NextcloudClient
import com.nextcloud.utils.extensions.toNextcloudClient
import com.owncloud.android.MainApp
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.resources.files.DownloadFileRemoteOperation
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.io.File
import java.io.IOException
import java.nio.file.Files

class DownloadFileOperationRunTest {

    private val operationContext = mockk<Context>(relaxed = true)

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `run cancels before starting the download`() {
        val operation = operationWith(null)
        operation.externalCancellation = { true }

        @Suppress("DEPRECATION")
        val result = operation.execute(Mockito.mock(OwnCloudClient::class.java))

        assertFalse(result.isSuccess)
    }

    @Test
    fun `run cancels after the download and removes the temporary file`() {
        val tempDir = Files.createTempDirectory("export-run-cancel").toFile()
        val operation = operationWith(null)
        stubMainAppPaths(tempDir)
        stubDownloadWriting(operation, "partial")
        var checks = 0
        operation.externalCancellation = { checks++ > 0 }

        @Suppress("DEPRECATION")
        val result = operation.execute(Mockito.mock(OwnCloudClient::class.java))

        assertFalse(result.isSuccess)
        assertFalse(File(operation.tmpPath).exists())
        tempDir.deleteRecursively()
    }

    @Test
    fun `run replaces the destination and deletes the temporary ciphertext for encrypted downloads`() {
        val tempDir = Files.createTempDirectory("run-encrypted").toFile()
        val operation = operationWith("image/jpeg", encrypted = true)
        stubMainAppPaths(tempDir)
        stubDownloadWriting(operation, "cipher")
        val decrypted = File(tempDir, "decrypted-ok.bin")
        mockkConstructor(DownloadFileDecryption::class)
        every { anyConstructed<DownloadFileDecryption>().decrypt(any(), any(), any(), any()) } returns null
        every { anyConstructed<DownloadFileDecryption>().decryptedFile } returns decrypted
        every { anyConstructed<DownloadFileDecryption>().replaceDestinationWithDecryptedFile(any()) } returns null
        every { anyConstructed<DownloadFileDecryption>().cleanup() } just Runs

        @Suppress("DEPRECATION")
        val result = operation.execute(Mockito.mock(OwnCloudClient::class.java))

        assertTrue(result.isSuccess)
        verify(exactly = 1) { anyConstructed<DownloadFileDecryption>().replaceDestinationWithDecryptedFile(any()) }
        verify(exactly = 1) { anyConstructed<DownloadFileDecryption>().cleanup() }
        assertFalse(File(operation.tmpPath).exists())
        tempDir.deleteRecursively()
    }

    @Test
    fun `run cleans the temporary files when the metadata decryption throws`() {
        val tempDir = Files.createTempDirectory("run-encrypted-fail").toFile()
        val operation = operationWith("image/jpeg", encrypted = true)
        stubMainAppPaths(tempDir)
        stubDownloadWriting(operation, "cipher")
        mockkConstructor(DownloadFileDecryption::class)
        every {
            anyConstructed<DownloadFileDecryption>().decrypt(any(), any(), any(), any())
        } throws IOException("metadata unreadable")

        assertThrows(IOException::class.java) {
            @Suppress("DEPRECATION")
            operation.execute(Mockito.mock(OwnCloudClient::class.java))
        }

        assertFalse(File(operation.tmpPath).exists())
        verify(exactly = 1) { anyConstructed<DownloadFileDecryption>().cleanup() }
        tempDir.deleteRecursively()
    }

    @Test
    fun `run removes the temporary download when the move to destination fails`() {
        val tempDir = Files.createTempDirectory("run-move-fail").toFile()
        val destination = File(tempDir, "destination").apply { mkdirs() }
        File(destination, "previous.bin").writeText("previous")
        val operation = operationWith("image/jpeg", storagePath = destination.path)
        stubMainAppPaths(tempDir)
        stubDownloadWriting(operation, "downloaded")

        @Suppress("DEPRECATION")
        val result = operation.execute(Mockito.mock(OwnCloudClient::class.java))

        assertEquals(ResultCode.LOCAL_STORAGE_NOT_MOVED, result.code)
        assertFalse(File(operation.tmpPath).exists())
        assertEquals("previous", File(destination, "previous.bin").readText())
        tempDir.deleteRecursively()
    }

    private fun stubMainAppPaths(tempDir: File) {
        mockkObject(MainApp.Companion)
        every { MainApp.Companion.getStoragePath() } returns tempDir.path
        every { MainApp.Companion.dataFolder } returns "data"
        mockkStatic(Uri::class)
        every { Uri.encode(any(), any()) } answers { firstArg<String>() }
    }

    private fun stubDownloadExecution() {
        mockkStatic("com.nextcloud.utils.extensions.OwnCloudClientExtensionsKt")
        every { any<OwnCloudClient>().toNextcloudClient(any<Context>()) } returns mockk(relaxed = true)
        mockkConstructor(DownloadFileRemoteOperation::class)
        every { anyConstructed<DownloadFileRemoteOperation>().execute(any<NextcloudClient>()) } answers {
            RemoteOperationResult<Any>(RemoteOperationResult.ResultCode.OK)
        }
    }

    private fun stubDownloadWriting(operation: DownloadFileOperation, content: String) {
        mockkStatic("com.nextcloud.utils.extensions.OwnCloudClientExtensionsKt")
        every { any<OwnCloudClient>().toNextcloudClient(any<Context>()) } returns mockk(relaxed = true)
        mockkConstructor(DownloadFileRemoteOperation::class)
        every { anyConstructed<DownloadFileRemoteOperation>().execute(any<NextcloudClient>()) } answers {
            File(operation.tmpPath).apply {
                parentFile?.mkdirs()
                writeText(content)
            }
            RemoteOperationResult<Any>(RemoteOperationResult.ResultCode.OK)
        }
    }

    private fun operationWith(
        mimeType: String?,
        encrypted: Boolean = false,
        storagePath: String? = null
    ): DownloadFileOperation {
        val ocFile = OCFile("/photos/cat.jpg").apply {
            this.mimeType = mimeType
            isEncrypted = encrypted
            storagePath?.let { this.storagePath = it }
        }

        return DownloadFileOperation(mockk<User>(relaxed = true), ocFile, operationContext)
    }
}
