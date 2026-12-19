/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.operations

import android.content.Context
import android.os.Environment
import com.nextcloud.client.account.User
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.utils.ExportSourceKind
import com.owncloud.android.utils.FileExportUtils
import io.mockk.Runs
import io.mockk.just
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class DownloadFileOperationTest {

    private val operationContext = mockk<Context>(relaxed = true)

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `mime type falls back to octet stream when the file has none`() {
        assertEquals(GENERIC_MIME, operationWith(null).mimeType)
    }

    @Test
    fun `cancellation is detected from both the request and the external check`() {
        val operation = operationWith(null)

        assertFalse(operation.cancelledNow())

        operation.externalCancellation = { true }
        assertTrue(operation.cancelledNow())

        operation.externalCancellation = { false }
        assertFalse(operation.cancelledNow())

        operation.cancel()
        assertTrue(operation.cancelledNow())
    }

    @Test
    fun `handleExport keeps the operation result when export succeeds`() {
        val operation = operationWith("image/jpeg")
        val tmpFile = File.createTempFile("export-ok", ".tmp").apply { writeText("data") }
        mockkConstructor(FileExportUtils::class)
        every {
            anyConstructed<FileExportUtils>().exportFile(any(), any(), any(), any(), any(), any(), any())
        } just Runs
        val result = RemoteOperationResult<Unit>(RemoteOperationResult.ResultCode.OK)

        val exported = operation.handleExport(mockk(relaxed = true), tmpFile, null, result) { false }

        assertEquals(result, exported)
        assertFalse(tmpFile.exists())
    }

    @Test
    fun `handleExport passes the source file, fresh kind and cancellation into the export`() {
        val operation = operationWith("image/jpeg")
        val tmpFile = File.createTempFile("export-args", ".tmp").apply { writeText("data") }
        val ocFileSlot = slot<OCFile?>()
        val fileSlot = slot<File?>()
        val kindSlot = slot<ExportSourceKind>()
        mockkConstructor(FileExportUtils::class)
        every {
            anyConstructed<FileExportUtils>().exportFile(
                any(),
                any(),
                any(),
                captureNullable(ocFileSlot),
                captureNullable(fileSlot),
                capture(kindSlot),
                any()
            )
        } just Runs
        val result = RemoteOperationResult<Unit>(RemoteOperationResult.ResultCode.OK)

        operation.handleExport(mockk(relaxed = true), tmpFile, null, result) { false }

        assertEquals(operation.file, ocFileSlot.captured)
        assertEquals(tmpFile, fileSlot.captured)
        assertEquals(ExportSourceKind.FRESH_DOWNLOAD, kindSlot.captured)
    }

    @Test
    fun `handleExport fails the operation when export throws`() {
        val operation = operationWith("image/jpeg")
        val tmpFile = File.createTempFile("export-fail", ".tmp").apply { writeText("data") }
        mockkConstructor(FileExportUtils::class)
        every {
            anyConstructed<FileExportUtils>().exportFile(any(), any(), any(), any(), any(), any(), any())
        } throws IOException("no space")
        val result = RemoteOperationResult<Unit>(RemoteOperationResult.ResultCode.OK)

        val exported = operation.handleExport(mockk(relaxed = true), tmpFile, null, result) { false }

        assertFalse(exported.isSuccess)
        assertFalse(tmpFile.exists())
    }

    @Test
    fun `handleExport exports even when the file mime type is missing`() {
        val operation = operationWith(null)
        val tmpFile = File.createTempFile("export-mime", ".tmp").apply { writeText("data") }
        val mimeType = slot<String>()
        mockkConstructor(FileExportUtils::class)
        every {
            anyConstructed<FileExportUtils>().exportFile(any(), capture(mimeType), any(), any(), any(), any(), any())
        } just Runs

        operation.handleExport(
            mockk(relaxed = true),
            tmpFile,
            null,
            RemoteOperationResult(RemoteOperationResult.ResultCode.OK)
        ) { false }

        assertEquals(GENERIC_MIME, mimeType.captured)
    }

    @Test
    fun `handleExport exports the decrypted file it is given`() {
        val plaintext = "plaintext".toByteArray()
        val decrypted = File.createTempFile("decrypted-src", ".tmp").apply { writeBytes(plaintext) }
        val tmpFile = File.createTempFile("cipher", ".tmp").apply { writeBytes("ciphertext".toByteArray()) }
        val operation = operationWith("image/jpeg")
        mockkConstructor(FileExportUtils::class)
        var exportedSource: File? = null
        every {
            anyConstructed<FileExportUtils>().exportFile(any(), any(), any(), any(), any(), any(), any())
        } answers {
            exportedSource = arg<File?>(4)
        }

        val result = okResult()

        val exported = operation.handleExport(mockk(relaxed = true), tmpFile, decrypted, result) { false }

        assertEquals(result, exported)
        assertTrue(exportedSource!!.readBytes().contentEquals(plaintext))
        assertFalse(tmpFile.exists())
        decrypted.delete()
    }

    @Test
    fun `export after download cancels mid copy and leaves no partial target`() {
        val tempDir = Files.createTempDirectory("export-mid-copy").toFile()
        mockkStatic(Environment::class)
        every { Environment.getExternalStoragePublicDirectory(any()) } returns tempDir
        val content = ByteArray(COPY_BUFFER * 2 + TAIL_BYTES) { (it % PRIME).toByte() }
        val tmpFile = File.createTempFile("midcopy", ".tmp").apply { writeBytes(content) }
        val ocFile = OCFile("/photos/cat.jpg").apply {
            mimeType = "image/jpeg"
            fileLength = content.size.toLong()
        }
        val operation = DownloadFileOperation(mockk<User>(relaxed = true), ocFile, operationContext)
        var checks = 0

        val exported = operation.handleExport(mockk(relaxed = true), tmpFile, null, okResult()) {
            checks++ >= CANCEL_AFTER_CHECKS
        }

        assertFalse(exported.isSuccess)
        assertFalse(tmpFile.exists())
        assertEquals(0, tempDir.listFiles()!!.size)
        tempDir.deleteRecursively()
    }

    private fun okResult(): RemoteOperationResult<Unit> = RemoteOperationResult(RemoteOperationResult.ResultCode.OK)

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

    private companion object {
        const val GENERIC_MIME = "application/octet-stream"
        const val COPY_BUFFER = 256 * 1024
        const val CANCEL_AFTER_CHECKS = 2
        const val PRIME = 251
        const val TAIL_BYTES = 1000
    }
}
