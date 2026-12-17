/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.utils

import android.content.ContentResolver
import android.net.Uri
import android.os.Environment
import com.owncloud.android.datamodel.OCFile
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.nio.file.Files

class FileExportUtilsTest {

    private val utils = FileExportUtils()
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("export-utils-test").toFile()
    }

    @After
    fun tearDown() {
        unmockkAll()
        tempDir.deleteRecursively()
    }

    @Test
    fun `legacy export writes verified copy into downloads folder`() {
        mockDownloadsDirectory()
        val content = "legacy content".toByteArray()
        val source = File(tempDir, "source.bin").apply { writeBytes(content) }

        utils.exportToDownloadsFolder(
            "legacy.bin",
            mockk<ContentResolver>(),
            null,
            source,
            ExportSourceKind.EXTERNAL_FILE,
            { false }
        )

        assertEquals("legacy content", File(tempDir, "legacy.bin").readText())
    }

    @Test
    fun `legacy export keeps existing file and uses suffixed name`() {
        mockDownloadsDirectory()
        val existing = File(tempDir, "doc.txt").apply { writeText("OLD") }
        val source = File(tempDir, "src.txt").apply { writeText("NEW") }

        utils.exportToDownloadsFolder(
            "doc.txt",
            mockk<ContentResolver>(),
            null,
            source,
            ExportSourceKind.EXTERNAL_FILE,
            { false }
        )

        assertEquals("OLD", existing.readText())
        assertEquals("NEW", File(tempDir, "doc (2).txt").readText())
    }

    @Test
    fun `legacy export failure deletes only its own incomplete target`() {
        mockDownloadsDirectory()
        val resolver = resolverServing(ByteArrayInputStream(ByteArray(SHORT_BYTES)))
        val ocFile = localCopyOcFile(databaseLength = SHORT_BYTES + 1L)

        assertThrows(IOException::class.java) {
            utils.exportToDownloadsFolder(
                "broken.bin",
                resolver,
                ocFile,
                null,
                ExportSourceKind.LOCAL_COPY,
                { false }
            )
        }

        assertTrue(tempDir.listFiles()!!.isEmpty())
    }

    @Test
    fun `legacy export fails when unmodified local copy is shorter than the database length`() {
        mockDownloadsDirectory()
        val truncated = File(tempDir, "truncated.bin").apply { writeBytes(ByteArray(SHORT_BYTES - 1)) }
        val ocFile = localCopyOcFile(databaseLength = SHORT_BYTES.toLong(), localPath = truncated.path)
        val resolver = resolverServing(FileInputStream(truncated))

        val exception = assertThrows(IOException::class.java) {
            utils.exportToDownloadsFolder(
                "short.bin",
                resolver,
                ocFile,
                null,
                ExportSourceKind.LOCAL_COPY,
                { false }
            )
        }

        assertTrue(exception.message!!.contains("expected $SHORT_BYTES"))
        assertEquals(listOf("truncated.bin"), tempDir.listFiles()!!.map { it.name })
    }

    @Test
    fun `legacy export trusts the local copy when it is locally modified`() {
        mockDownloadsDirectory()
        val local = File(tempDir, "modified.bin").apply { writeBytes(ByteArray(LOCAL_BYTES)) }
        val ocFile = localCopyOcFile(
            databaseLength = SHORT_BYTES * 5L,
            localPath = local.path,
            modifiedLocally = true
        )
        val resolver = resolverServing(FileInputStream(local))

        utils.exportToDownloadsFolder(
            "modified-copy.bin",
            resolver,
            ocFile,
            null,
            ExportSourceKind.LOCAL_COPY,
            { false }
        )

        assertEquals(LOCAL_BYTES.toLong(), File(tempDir, "modified-copy.bin").length())
    }

    @Test
    fun `legacy export of an empty unmodified local copy succeeds`() {
        mockDownloadsDirectory()
        val empty = File(tempDir, "empty-local.bin").apply { createNewFile() }
        val ocFile = localCopyOcFile(databaseLength = 0L, localPath = empty.path)
        val resolver = resolverServing(FileInputStream(empty))

        utils.exportToDownloadsFolder(
            "empty.bin",
            resolver,
            ocFile,
            null,
            ExportSourceKind.LOCAL_COPY,
            { false }
        )

        val target = File(tempDir, "empty.bin")
        assertTrue(target.exists())
        assertEquals(0L, target.length())
    }

    @Test
    fun `legacy export cancelled after the copy deletes its target`() {
        mockDownloadsDirectory()
        val content = ByteArray(SHORT_BYTES)
        val source = File(tempDir, "late-source.bin").apply { writeBytes(content) }
        var checks = 0

        assertThrows(InterruptedIOException::class.java) {
            utils.exportToDownloadsFolder(
                "late.bin",
                resolverServing(ByteArrayInputStream(content)),
                null,
                source,
                ExportSourceKind.EXTERNAL_FILE,
                { ++checks >= CANCEL_AFTER_COPY_CHECKS }
            )
        }

        assertEquals(listOf("late-source.bin"), tempDir.listFiles()!!.map { it.name })
    }

    @Test
    fun `legacy export failure when provider gives no input stream deletes the target`() {
        mockDownloadsDirectory()
        val resolver = mockk<ContentResolver> {
            every { openInputStream(any()) } returns null
        }
        val ocFile = localCopyOcFile(databaseLength = 0L)

        assertThrows(IOException::class.java) {
            utils.exportToDownloadsFolder(
                "nostream.bin",
                resolver,
                ocFile,
                null,
                ExportSourceKind.LOCAL_COPY,
                { false }
            )
        }

        assertTrue(tempDir.listFiles()!!.isEmpty())
    }

    private fun mockDownloadsDirectory() {
        mockkStatic(Environment::class)
        every { Environment.getExternalStoragePublicDirectory(any()) } returns tempDir
    }

    private fun resolverServing(stream: InputStream): ContentResolver = mockk {
        every { openInputStream(any()) } returns stream
    }

    private fun localCopyOcFile(
        databaseLength: Long,
        localPath: String? = null,
        modifiedLocally: Boolean = false
    ): OCFile = mockk {
        every { storagePath } returns localPath
        every { isEncrypted } returns false
        every { fileLength } returns databaseLength
        every { localModificationTimestamp } returns if (modifiedLocally) LOCAL_MTIME else SYNCED_MTIME
        every { modificationTimestamp } returns SYNCED_MTIME
        every { storageUri } returns mockk<Uri>()
    }

    private companion object {
        const val SHORT_BYTES = 999
        const val LOCAL_BYTES = 900
        const val SYNCED_MTIME = 1_000L
        const val LOCAL_MTIME = 2_000L
        const val CANCEL_AFTER_COPY_CHECKS = 3
    }
}
