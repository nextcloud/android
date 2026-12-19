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
import io.mockk.Called
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files

class FileExportUtilsMediaStoreTest {

    private val utils = FileExportUtils()
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("export-mediastore-test").toFile()
    }

    @After
    fun tearDown() {
        unmockkAll()
        tempDir.deleteRecursively()
    }

    @Test
    fun `export keeps the entry pending during the copy and publishes after verification`() {
        val content = ByteArray(TEST_BYTES) { (it % PRIME).toByte() }
        val source = sourceFile(content)
        val target = File(tempDir, "target.bin")
        val resolver = resolverServing(content, target, publishedSize = content.size.toLong())
        mockkConstructor(ContentValues::class)

        utils.exportToMediaStore(
            "big.bin",
            MIME_TYPE,
            resolver,
            null,
            source,
            ExportSourceKind.EXTERNAL_FILE,
            { false }
        )

        assertArrayEquals(content, target.readBytes())
        verify { anyConstructed<ContentValues>().put(MediaStore.MediaColumns.IS_PENDING, PENDING) }
        verify { anyConstructed<ContentValues>().put(MediaStore.MediaColumns.IS_PENDING, PUBLISHED) }
        verify { resolver.delete(any(), any(), any()) wasNot Called }
    }

    @Test
    fun `missing published size row does not fail the export`() {
        val content = ByteArray(SHORT_BYTES)
        val source = sourceFile(content)
        val target = File(tempDir, "target-nosize.bin")
        val resolver = resolverServing(content, target, noSizeRow = true)

        utils.exportToMediaStore(
            "nosize.bin",
            MIME_TYPE,
            resolver,
            null,
            source,
            ExportSourceKind.EXTERNAL_FILE,
            { false }
        )

        assertArrayEquals(content, target.readBytes())
        verify(exactly = 0) { resolver.delete(any(), any(), any()) }
    }

    @Test
    fun `null size column does not fail the export`() {
        val content = ByteArray(SHORT_BYTES)
        val source = sourceFile(content)
        val target = File(tempDir, "target-null.bin")
        val resolver = resolverServing(content, target, nullSizeColumn = true)

        utils.exportToMediaStore(
            "nullsize.bin",
            MIME_TYPE,
            resolver,
            null,
            source,
            ExportSourceKind.EXTERNAL_FILE,
            { false }
        )

        assertArrayEquals(content, target.readBytes())
        verify(exactly = 0) { resolver.delete(any(), any(), any()) }
    }

    @Test
    fun `stale zero size right after close does not fail or delete the entry`() {
        val content = ByteArray(TEST_BYTES) { (it % PRIME).toByte() }
        val source = sourceFile(content)
        val target = File(tempDir, "target-stale.bin")
        val resolver = resolverServing(content, target, publishedSize = 0L)

        utils.exportToMediaStore(
            "stale.bin",
            MIME_TYPE,
            resolver,
            null,
            source,
            ExportSourceKind.EXTERNAL_FILE,
            { false }
        )

        assertArrayEquals(content, target.readBytes())
        verify(exactly = 0) { resolver.delete(any(), any(), any()) }
    }

    @Test
    fun `insert loop is bounded`() {
        val resolver = mockk<ContentResolver> {
            every { insert(any(), any()) } returns null
        }

        assertThrows(IOException::class.java) {
            utils.exportToMediaStore(
                "stuck.bin",
                MIME_TYPE,
                resolver,
                null,
                null,
                ExportSourceKind.EXTERNAL_FILE,
                { false }
            )
        }

        verify(atLeast = 2) { resolver.insert(any(), any()) }
    }

    private fun sourceFile(content: ByteArray): File = File(tempDir, "source-${System.nanoTime()}.bin").apply {
        writeBytes(content)
    }

    private fun resolverServing(
        content: ByteArray,
        target: File,
        publishedSize: Long? = null,
        noSizeRow: Boolean = false,
        nullSizeColumn: Boolean = false
    ): ContentResolver = mockk {
        every { insert(any(), any()) } returns mockk<Uri>()
        every { openInputStream(any()) } returns ByteArrayInputStream(content)
        every { openOutputStream(any(), any()) } returns FileOutputStream(target)
        every { update(any(), any(), any(), any()) } returns 1
        every { delete(any(), any(), any()) } returns 1
        every { query(any(), any(), any(), any(), any()) } returns when {
            noSizeRow -> null
            nullSizeColumn -> nullSizeCursor()
            else -> sizeCursor(requireNotNull(publishedSize))
        }
    }

    private fun sizeCursor(size: Long): Cursor = mockk(relaxed = true) {
        every { moveToFirst() } returns true
        every { isNull(any<Int>()) } returns false
        every { getLong(any()) } returns size
    }

    private fun nullSizeCursor(): Cursor = mockk(relaxed = true) {
        every { moveToFirst() } returns true
        every { isNull(any<Int>()) } returns true
    }

    private companion object {
        const val MIME_TYPE = "application/octet-stream"
        const val TEST_BYTES = 10 * 1024
        const val SHORT_BYTES = 999
        const val PRIME = 251
        const val PENDING = 1
        const val PUBLISHED = 0
    }
}
