/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.utils

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException

class FileExportCopyTest {

    private val utils = FileExportUtils()

    @Test
    fun `copy keeps full content and returns exact byte count`() {
        val content = ByteArray(TEST_BYTES) { (it % PRIME).toByte() }
        val output = ByteArrayOutputStream()

        val copied = utils.copyWithVerification(
            ByteArrayInputStream(content),
            output,
            content.size.toLong(),
            { false }
        )

        assertEquals(TEST_BYTES.toLong(), copied)
        assertArrayEquals(content, output.toByteArray())
    }

    @Test
    fun `empty source with zero expected length succeeds`() {
        val copied = utils.copyWithVerification(
            ByteArrayInputStream(ByteArray(0)),
            ByteArrayOutputStream(),
            0L,
            { false }
        )

        assertEquals(0L, copied)
    }

    @Test
    fun `unknown expected length accepts any copied count`() {
        val copied = utils.copyWithVerification(
            ByteArrayInputStream(ByteArray(SHORT_BYTES)),
            ByteArrayOutputStream(),
            null,
            { false }
        )

        assertEquals(SHORT_BYTES.toLong(), copied)
    }

    @Test
    fun `source ending early fails against expected length`() {
        val output = ByteArrayOutputStream()

        val exception = assertThrows(IOException::class.java) {
            utils.copyWithVerification(
                ByteArrayInputStream(ByteArray(SHORT_BYTES)),
                output,
                SHORT_BYTES + 1L,
                { false }
            )
        }

        assertTrue(exception.message!!.contains("expected ${SHORT_BYTES + 1}"))
        assertTrue(exception.message!!.contains("copied $SHORT_BYTES"))
    }

    @Test
    fun `cancellation before the first read writes nothing`() {
        val output = ByteArrayOutputStream()

        assertThrows(InterruptedIOException::class.java) {
            utils.copyWithVerification(
                ByteArrayInputStream(ByteArray(TEST_BYTES)),
                output,
                TEST_BYTES.toLong(),
                { true }
            )
        }

        assertEquals(0, output.size())
    }

    @Test
    fun `cancellation mid copy reports already copied bytes`() {
        val output = ByteArrayOutputStream()
        var calls = 0
        val source = object : InputStream() {
            override fun read(): Int = -1

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                calls++
                return if (calls <= CHUNK_READS_BEFORE_END) length else -1
            }
        }

        val exception = assertThrows(InterruptedIOException::class.java) {
            utils.copyWithVerification(source, output, null, { calls > CHUNK_READS_BEFORE_CANCEL })
        }

        assertTrue(exception.message!!.contains("writing ${output.size()} bytes"))
        assertTrue(output.size() > 0)
    }

    @Test
    fun `a zero read does not spin the copy loop`() {
        var calls = 0
        val source = object : InputStream() {
            override fun read(): Int = -1

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                calls++
                return if (calls == 1) 0 else -1
            }
        }

        val copied = utils.copyWithVerification(source, ByteArrayOutputStream(), null, { false })

        assertEquals(0L, copied)
        assertEquals(2, calls)
    }

    private companion object {
        const val TEST_BYTES = 10 * 1024
        const val SHORT_BYTES = 999
        const val PRIME = 251
        const val CHUNK_READS_BEFORE_END = 8
        const val CHUNK_READS_BEFORE_CANCEL = 5
    }
}
