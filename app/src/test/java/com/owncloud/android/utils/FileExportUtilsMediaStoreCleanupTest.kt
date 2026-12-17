/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.utils

import android.content.ContentResolver
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore
import com.owncloud.android.datamodel.OCFile
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.verify
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.file.Files

class FileExportUtilsMediaStoreCleanupTest {

    private val utils = FileExportUtils()

    @Test
    fun `export failure deletes the incomplete pending entry`() {
        val tempDir = Files.createTempDirectory("export-ms-cleanup").toFile()
        val target = File(tempDir, "target-short.bin")
        val uri = mockk<Uri>()
        val resolver = resolverServing(
            ByteArray(SHORT_BYTES),
            target,
            publishedSize = SHORT_BYTES.toLong(),
            uri = uri
        )
        val ocFile = ocFileWithDatabaseLength(SHORT_BYTES + 1L)

        assertThrows(IOException::class.java) {
            utils.exportToMediaStore(
                "short.bin",
                MIME_TYPE,
                resolver,
                ocFile,
                null,
                ExportSourceKind.LOCAL_COPY,
                { false }
            )
        }

        verify(exactly = 1) { resolver.delete(uri, null, null) }
        tempDir.deleteRecursively()
    }

    @Test
    fun `export fails when published size differs from copied bytes`() {
        val tempDir = Files.createTempDirectory("export-ms-cleanup").toFile()
        val content = ByteArray(SHORT_BYTES) { (it % PRIME).toByte() }
        val source = File(tempDir, "source.bin").apply { writeBytes(content) }
        val target = File(tempDir, "target.bin")
        val uri = mockk<Uri>()
        val resolver = resolverServing(content, target, publishedSize = SHORT_BYTES - 2L, uri = uri)

        assertThrows(IOException::class.java) {
            utils.exportToMediaStore(
                "mismatch.bin",
                MIME_TYPE,
                resolver,
                null,
                source,
                ExportSourceKind.EXTERNAL_FILE,
                { false }
            )
        }

        verify(exactly = 1) { resolver.delete(uri, null, null) }
        tempDir.deleteRecursively()
    }

    @Test
    fun `export without output stream fails and cleans up`() {
        val tempDir = Files.createTempDirectory("export-ms-cleanup").toFile()
        val source = File(tempDir, "source.bin").apply { writeBytes("x".toByteArray()) }
        val uri = mockk<Uri>()
        val resolver = mockk<ContentResolver> {
            every { insert(any(), any()) } returns uri
            every { openOutputStream(any(), any()) } returns null
        }

        assertThrows(IOException::class.java) {
            utils.exportToMediaStore(
                "nostream.bin",
                MIME_TYPE,
                resolver,
                null,
                source,
                ExportSourceKind.EXTERNAL_FILE,
                { false }
            )
        }

        verify(exactly = 1) { resolver.delete(uri, null, null) }
        tempDir.deleteRecursively()
    }

    @Test
    fun `failed publish deletes the entry`() {
        val tempDir = Files.createTempDirectory("export-ms-cleanup").toFile()
        val content = ByteArray(TEST_BYTES)
        val source = File(tempDir, "source.bin").apply { writeBytes(content) }
        val target = File(tempDir, "target.bin")
        val uri = mockk<Uri>()
        val resolver =
            resolverServing(content, target, publishedSize = content.size.toLong(), publishResult = 0, uri = uri)

        assertThrows(IOException::class.java) {
            utils.exportToMediaStore(
                "unpublished.bin",
                MIME_TYPE,
                resolver,
                null,
                source,
                ExportSourceKind.EXTERNAL_FILE,
                { false }
            )
        }

        verify(exactly = 1) { resolver.delete(uri, null, null) }
        tempDir.deleteRecursively()
    }

    @Test
    fun `cancellation mid copy deletes the pending entry and never publishes`() {
        val tempDir = Files.createTempDirectory("export-ms-cleanup").toFile()
        val content = ByteArray(COPY_BUFFER * 2 + TAIL_BYTES)
        val source = File(tempDir, "source.bin").apply { writeBytes(content) }
        val target = File(tempDir, "target.bin")
        val uri = mockk<Uri>()
        var checks = 0
        val resolver = resolverServing(content, target, publishedSize = content.size.toLong(), uri = uri)

        assertThrows(InterruptedIOException::class.java) {
            utils.exportToMediaStore(
                "cancel.bin",
                MIME_TYPE,
                resolver,
                null,
                source,
                ExportSourceKind.EXTERNAL_FILE,
                { checks++ >= CANCEL_AFTER_CHECKS }
            )
        }

        verify(exactly = 1) { resolver.delete(uri, null, null) }
        verify(exactly = 0) { resolver.update(any(), any(), any(), any()) }
        tempDir.deleteRecursively()
    }

    @Test
    fun `cancellation after the copy deletes the pending entry and never publishes`() {
        val tempDir = Files.createTempDirectory("export-ms-cleanup").toFile()
        val content = ByteArray(SHORT_BYTES)
        val source = File(tempDir, "source.bin").apply { writeBytes(content) }
        val target = File(tempDir, "target.bin")
        val uri = mockk<Uri>()
        var checks = 0
        val resolver = resolverServing(content, target, publishedSize = content.size.toLong(), uri = uri)

        assertThrows(InterruptedIOException::class.java) {
            utils.exportToMediaStore(
                "late-cancel.bin",
                MIME_TYPE,
                resolver,
                null,
                source,
                ExportSourceKind.EXTERNAL_FILE,
                { ++checks >= CANCEL_AFTER_COPY_CHECKS }
            )
        }

        verify(exactly = 1) { resolver.delete(uri, null, null) }
        verify(exactly = 0) { resolver.update(any(), any(), any(), any()) }
        tempDir.deleteRecursively()
    }

    @Test
    fun `cancellation before publishing keeps the entry pending and deletes it`() {
        val tempDir = Files.createTempDirectory("export-ms-cleanup").toFile()
        val content = ByteArray(SHORT_BYTES)
        val source = File(tempDir, "source.bin").apply { writeBytes(content) }
        val target = File(tempDir, "target-publish.bin")
        val uri = mockk<Uri>()
        var checks = 0
        val resolver = resolverServing(content, target, publishedSize = content.size.toLong(), uri = uri)

        assertThrows(InterruptedIOException::class.java) {
            utils.exportToMediaStore(
                "late-publish.bin",
                MIME_TYPE,
                resolver,
                null,
                source,
                ExportSourceKind.EXTERNAL_FILE,
                { ++checks >= CANCEL_BEFORE_PUBLISH_CHECKS }
            )
        }

        verify(exactly = 1) { resolver.delete(uri, null, null) }
        verify(exactly = 0) { resolver.update(any(), any(), any(), any()) }
        tempDir.deleteRecursively()
    }

    @Test
    fun `cleanup that fails to delete the pending entry keeps the original export error`() {
        val tempDir = Files.createTempDirectory("export-ms-cleanup").toFile()
        val target = File(tempDir, "target-nodelete.bin")
        val uri = mockk<Uri>()
        val resolver = resolverServing(
            ByteArray(SHORT_BYTES),
            target,
            publishedSize = SHORT_BYTES.toLong(),
            deleteResult = 0,
            uri = uri
        )
        val ocFile = ocFileWithDatabaseLength(SHORT_BYTES + 1L)

        assertThrows(IOException::class.java) {
            utils.exportToMediaStore(
                "nodelete.bin",
                MIME_TYPE,
                resolver,
                ocFile,
                null,
                ExportSourceKind.LOCAL_COPY,
                { false }
            )
        }

        verify(exactly = 1) { resolver.delete(uri, null, null) }
        tempDir.deleteRecursively()
    }

    private fun resolverServing(
        content: ByteArray,
        target: File,
        publishedSize: Long? = null,
        uri: Uri = mockk(),
        publishResult: Int = 1,
        deleteResult: Int = 1
    ): ContentResolver = mockk {
        every { insert(any(), any()) } returns uri
        every { openInputStream(any()) } returns ByteArrayInputStream(content)
        every { openOutputStream(any(), any()) } returns FileOutputStream(target)
        every { update(any(), any(), any(), any()) } returns publishResult
        every { delete(any(), any(), any()) } returns deleteResult
        every { query(any(), any(), any(), any(), any()) } returns sizeCursor(requireNotNull(publishedSize))
    }

    private fun sizeCursor(size: Long): Cursor = mockk(relaxed = true) {
        every { moveToFirst() } returns true
        every { isNull(any<Int>()) } returns false
        every { getLong(any()) } returns size
    }

    private fun ocFileWithDatabaseLength(databaseLength: Long): OCFile = mockk {
        every { storagePath } returns null
        every { isEncrypted } returns false
        every { fileLength } returns databaseLength
        every { localModificationTimestamp } returns SYNCED_MTIME
        every { modificationTimestamp } returns SYNCED_MTIME
        every { storageUri } returns mockk<Uri>()
    }

    private companion object {
        const val MIME_TYPE = "application/octet-stream"
        const val TEST_BYTES = 10 * 1024
        const val SHORT_BYTES = 999
        const val PRIME = 251
        const val COPY_BUFFER = 256 * 1024
        const val TAIL_BYTES = 1000
        const val CANCEL_AFTER_CHECKS = 2
        const val CANCEL_AFTER_COPY_CHECKS = 3
        const val CANCEL_BEFORE_PUBLISH_CHECKS = 4
        const val SYNCED_MTIME = 1_000L
    }
}
