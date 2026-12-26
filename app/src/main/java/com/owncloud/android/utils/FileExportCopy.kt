/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.utils

import com.owncloud.android.lib.common.utils.Log_OC
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream

internal object FileExportCopy {

    private const val TAG = "FileExportCopy"
    private const val STAGE_READ = "read"
    private const val STAGE_WRITE = "write"
    private const val STAGE_FLUSH = "flush"
    private const val COPY_BUFFER_SIZE = 256 * 1024

    fun copyVerified(
        source: InputStream,
        output: OutputStream,
        expectedLength: Long?,
        isCancelled: () -> Boolean
    ): Long = source.use { input -> copyWithVerification(input, output, expectedLength, isCancelled) }

    @Throws(IOException::class)
    fun copyWithVerification(
        input: InputStream,
        output: OutputStream,
        expectedLength: Long?,
        isCancelled: () -> Boolean
    ): Long {
        val progress = CopyProgress()

        try {
            copyUntilEnd(input, output, isCancelled, progress)
            progress.stage = STAGE_FLUSH
            output.flush()
            expectedLength?.let {
                if (progress.readBytes != it) throw sourceEndedException(it, progress)
            }
        } catch (exception: IOException) {
            Log_OC.e(TAG, diagnostic(progress, expectedLength, exception))
            throw exception
        }

        return progress.readBytes
    }

    private fun copyUntilEnd(
        input: InputStream,
        output: OutputStream,
        isCancelled: () -> Boolean,
        progress: CopyProgress
    ) {
        val buffer = ByteArray(COPY_BUFFER_SIZE)

        while (true) {
            if (isCancelled()) throw cancelledException(progress)

            progress.stage = STAGE_READ
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) {
                progress.readBytes += read
                progress.stage = STAGE_WRITE
                output.write(buffer, 0, read)
                progress.writtenBytes += read
            }
        }
    }

    private fun cancelledException(progress: CopyProgress): InterruptedIOException = InterruptedIOException(
        "export cancelled after reading ${progress.readBytes} and writing ${progress.writtenBytes} bytes"
    )

    private fun sourceEndedException(expectedLength: Long, progress: CopyProgress): IOException = IOException(
        "source ended early: expected $expectedLength bytes, copied ${progress.readBytes}"
    )

    private fun diagnostic(progress: CopyProgress, expectedLength: Long?, exception: IOException): String {
        val outcome = if (exception is InterruptedIOException) "cancelled" else "failed"
        return "Export $outcome: stage=${progress.stage} read=${progress.readBytes} " +
            "written=${progress.writtenBytes} expected=$expectedLength error=${exception.javaClass.simpleName}"
    }

    private class CopyProgress {
        var readBytes = 0L
        var writtenBytes = 0L
        var stage = STAGE_READ
    }
}
