/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.utils

import org.junit.AfterClass
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

private const val PATTERN_STEP = 31
private const val PATTERN_OFFSET = 7
private const val PATTERN_MASK = 0xFF
private val PATTERN = ByteArray(256) { ((it * PATTERN_STEP + PATTERN_OFFSET) and PATTERN_MASK).toByte() }
private val SAMPLE = ByteArray(64 * 1024) { ((it * 13 + 5) and 0xFF).toByte() }

class FileExportUtilsBoundaryCopyTest {

    private val utils = FileExportUtils()

    @Test
    fun `counters cross the 2 GiB and 4 GiB boundaries exactly`() {
        listOf(
            TWO_GIB - 1,
            TWO_GIB,
            TWO_GIB + 1,
            FOUR_GIB - 1,
            FOUR_GIB,
            FOUR_GIB + 1
        ).forEach { length ->
            val sink = VerifyingSink()

            val copied = utils.copyWithVerification(
                PatternInputStream(length),
                sink,
                length,
                { false }
            )

            assertEquals(length, copied)
            assertEquals(length, sink.count)
        }
    }

    @Test
    fun `copy of exactly 8 GiB keeps the SHA-256 of the reference file`() {
        val digestSink = DigestSink(MessageDigest.getInstance("SHA-256"))

        val copied = utils.copyWithVerification(
            Section5InputStream(REFERENCE_BLOCK_COUNT),
            digestSink,
            REFERENCE_LENGTH,
            { false }
        )

        assertEquals(REFERENCE_LENGTH, copied)
        assertEquals(REFERENCE_SHA_256, digestSink.digest().toHex())
    }

    @Test
    fun `copy past 16 GiB keeps exact count and non-multiple tail content`() {
        val length = SIXTEEN_GIB + TAIL_BYTES
        val sink = VerifyingSink()

        val copied = utils.copyWithVerification(
            PatternInputStream(length),
            sink,
            length,
            { false }
        )

        assertEquals(length, copied)
        assertEquals(length, sink.count)
    }

    @Test
    fun `sparse 2 GiB file round-trips through file streams with exact length and content edges`() {
        roundTripSparse(TWO_GIB + 1)
    }

    @Test
    fun `sparse 4 GiB file round-trips through file streams with exact length and content edges`() {
        roundTripSparse(FOUR_GIB + 1)
    }

    private fun roundTripSparse(length: Long) {
        val dir = largeDir()
        val source = File(dir, "sparse-$length.bin")
        val target = File(dir, "copy-$length.bin")
        val tail = SAMPLE.map { (it.toInt() xor TAIL_MASK).toByte() }.toByteArray()

        try {
            RandomAccessFile(source, "rw").use { randomAccess ->
                randomAccess.setLength(length)
                randomAccess.seek(0)
                randomAccess.write(SAMPLE)
                randomAccess.seek(length - SAMPLE.size.toLong())
                randomAccess.write(tail)
            }

            val copied = utils.copyWithVerification(
                FileInputStream(source),
                FileOutputStream(target),
                source.length(),
                { false }
            )

            assertEquals(length, copied)
            assertEquals(length, target.length())

            RandomAccessFile(target, "r").use { randomAccess ->
                val head = ByteArray(SAMPLE.size)
                randomAccess.seek(0)
                randomAccess.readFully(head)
                assertArrayEquals(SAMPLE, head)

                val tailRead = ByteArray(SAMPLE.size)
                randomAccess.seek(length - SAMPLE.size)
                randomAccess.readFully(tailRead)
                assertArrayEquals(tail, tailRead)
            }
        } finally {
            source.delete()
            target.delete()
        }
    }

    private fun largeDir(): File = File("build/tmp/export-large-test").apply { mkdirs() }

    private class PatternInputStream(private val total: Long) : InputStream() {
        private var position = 0L

        override fun read(): Int = if (position >= total) -1 else PATTERN[patternIndex(position++)].toInt() and 0xFF

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= total) return -1

            val count = minOf(length.toLong(), total - position).toInt()
            var index = patternIndex(position)
            for (i in 0 until count) {
                buffer[offset + i] = PATTERN[index]
                index = (index + PATTERN_STEP) and PATTERN_MASK
            }
            position += count
            return count
        }

        private fun patternIndex(position: Long): Int =
            (((position % PATTERN_PERIOD) * PATTERN_STEP + PATTERN_OFFSET) and PATTERN_MASK.toLong()).toInt()
    }

    private class Section5InputStream(blockCount: Int) : InputStream() {
        private val block = ByteArray(BLOCK_BYTES)
        private var blockIndex = 0
        private var offsetInBlock = 0
        private var blocksLeft = blockCount

        init {
            fillBlock()
        }

        override fun read(): Int = -1

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (blocksLeft == 0) return -1

            val count = minOf(length, BLOCK_BYTES - offsetInBlock)
            System.arraycopy(block, offsetInBlock, buffer, offset, count)
            offsetInBlock += count
            if (offsetInBlock == BLOCK_BYTES) {
                offsetInBlock = 0
                blocksLeft--
                if (blocksLeft > 0) fillBlock()
            }
            return count
        }

        private fun fillBlock() {
            val unit = MessageDigest.getInstance("SHA-256")
                .digest("$LABEL_PREFIX:$blockIndex".toByteArray())
            for (repeat in 0 until REPEATS_PER_BLOCK) {
                System.arraycopy(unit, 0, block, repeat * unit.size, unit.size)
            }
            blockIndex++
        }

        private companion object {
            const val LABEL_PREFIX = "wd5946-8G"
            const val UNIT_BYTES = 32
            const val REPEATS_PER_BLOCK = 32768
            const val BLOCK_BYTES = UNIT_BYTES * REPEATS_PER_BLOCK
        }
    }

    private class VerifyingSink : OutputStream() {
        var count = 0L
            private set

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            val first = PATTERN[expectedIndex(count)]
            val middle = PATTERN[expectedIndex(count + length / 2)]
            val last = PATTERN[expectedIndex(count + length - 1)]
            val edgesMatch = buffer[offset] == first &&
                buffer[offset + length / 2] == middle &&
                buffer[offset + length - 1] == last
            if (!edgesMatch) {
                throw IOException("content mismatch at position $count")
            }
            count += length
        }

        override fun write(value: Int) = throw UnsupportedOperationException("buffered writes only")

        private fun expectedIndex(position: Long): Int =
            (((position % PATTERN_PERIOD) * PATTERN_STEP + PATTERN_OFFSET) and PATTERN_MASK.toLong()).toInt()
    }

    private class DigestSink(private val digest: MessageDigest) : OutputStream() {
        var count = 0L
            private set

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            digest.update(buffer, offset, length)
            count += length
        }

        override fun write(value: Int) = throw UnsupportedOperationException("buffered writes only")

        fun digest(): ByteArray = digest.digest()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    companion object {
        const val TWO_GIB = 1L shl 31
        const val FOUR_GIB = 1L shl 32
        const val SIXTEEN_GIB = 1L shl 34
        const val TAIL_BYTES = 123L
        const val TAIL_MASK = 0x55
        const val REFERENCE_LENGTH = 8589934592L
        const val REFERENCE_BLOCK_COUNT = 8192
        const val REFERENCE_SHA_256 = "b8f514ebf9f7d33840f8e5c99065ff97cc44e92cf0dffadee0d283877e796469"
        const val PATTERN_PERIOD = 256L

        @AfterClass
        fun cleanUpLargeDirectory() {
            File("build/tmp/export-large-test").deleteRecursively()
        }
    }
}
