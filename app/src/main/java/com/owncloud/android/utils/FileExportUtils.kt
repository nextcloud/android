/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2022 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2022 Nextcloud GmbH
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.utils

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.utils.Log_OC
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream

class FileExportUtils {

    @Throws(IOException::class, IllegalStateException::class)
    fun exportFile(
        fileName: String,
        mimeType: String,
        contentResolver: ContentResolver,
        ocFile: OCFile?,
        file: File?,
        sourceKind: ExportSourceKind,
        isCancelled: () -> Boolean = { false }
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportToMediaStore(fileName, mimeType, contentResolver, ocFile, file, sourceKind, isCancelled)
        } else {
            exportToDownloadsFolder(fileName, contentResolver, ocFile, file, sourceKind, isCancelled)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    internal fun exportToMediaStore(
        fileName: String,
        mimeType: String,
        contentResolver: ContentResolver,
        ocFile: OCFile?,
        file: File?,
        sourceKind: ExportSourceKind,
        isCancelled: () -> Boolean
    ) {
        val uri = insertPendingEntry(contentResolver, fileName, mimeType)

        try {
            val expectedLength = ExportExpectedLength.resolve(sourceFileFor(ocFile, file), ocFile, sourceKind)
            Log_OC.i(TAG, "Export started: expected $expectedLength bytes")

            val output = contentResolver.openOutputStream(uri, WRITE_MODE)
                ?: throw IOException("provider returned no output stream")

            val copied = output.use { sink ->
                FileExportCopy.copyVerified(
                    openSource(contentResolver, ocFile, file),
                    sink,
                    expectedLength,
                    isCancelled
                )
            }

            checkCancelledAfterClose(STAGE_AFTER_CLOSE, copied, isCancelled)
            verifyPublishedSize(contentResolver, uri, copied)
            checkCancelledAfterClose(STAGE_BEFORE_PUBLISH, copied, isCancelled)
            publishEntry(contentResolver, uri)
            Log_OC.i(TAG, "Export finished: read=$copied written=$copied expected=$expectedLength")
        } catch (e: Exception) {
            Log_OC.e(TAG, "Export failed: error=${e.javaClass.simpleName}")
            deleteIncompleteEntry(contentResolver, uri)
            throw e
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun insertPendingEntry(contentResolver: ContentResolver, fileName: String, mimeType: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, IS_PENDING)
        }

        contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)?.let { return it }

        var count = INITIAL_RENAME_COUNT
        while (count <= MAX_NAME_ATTEMPTS) {
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, generateNewName(fileName, count))
            contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)?.let { return it }
            count++
        }

        throw IOException("could not create a Downloads entry")
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun verifyPublishedSize(contentResolver: ContentResolver, uri: Uri, copied: Long) {
        contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(COLUMN_INDEX_FIRST)) {
                val published = cursor.getLong(COLUMN_INDEX_FIRST)
                if (published > STALE_LENGTH_GUARD && published != copied) {
                    throw IOException("published size $published does not match copied $copied bytes")
                }
            }
        } ?: Log_OC.d(TAG, "Published size unavailable, skipping the final size check")
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun publishEntry(contentResolver: ContentResolver, uri: Uri) {
        val values = ContentValues()
        values.put(MediaStore.MediaColumns.IS_PENDING, NOT_PENDING)

        if (contentResolver.update(uri, values, null, null) <= 0) {
            throw IOException("could not publish the export entry")
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun deleteIncompleteEntry(contentResolver: ContentResolver, uri: Uri) {
        runCatching { contentResolver.delete(uri, null, null) }
            .onSuccess { rows -> if (rows <= 0) Log_OC.e(TAG, "Could not delete the incomplete export entry") }
            .onFailure { Log_OC.e(TAG, "Could not delete the incomplete export entry", it) }
    }

    private fun checkCancelledAfterClose(stage: String, copied: Long, isCancelled: () -> Boolean) {
        if (isCancelled()) {
            Log_OC.e(TAG, "Export cancelled: stage=$stage read=$copied written=$copied")
            throw InterruptedIOException("export cancelled at stage $stage")
        }
    }

    internal fun exportToDownloadsFolder(
        fileName: String,
        contentResolver: ContentResolver,
        ocFile: OCFile?,
        file: File?,
        sourceKind: ExportSourceKind,
        isCancelled: () -> Boolean
    ) {
        val target = createUniqueTarget(fileName)

        try {
            val expectedLength = ExportExpectedLength.resolve(sourceFileFor(ocFile, file), ocFile, sourceKind)
            Log_OC.i(TAG, "Export started: expected $expectedLength bytes")

            val copied = FileOutputStream(target).use { sink ->
                FileExportCopy.copyVerified(
                    openSource(contentResolver, ocFile, file),
                    sink,
                    expectedLength,
                    isCancelled
                )
            }

            checkCancelledAfterClose(STAGE_BEFORE_SUCCESS, copied, isCancelled)
            if (target.length() != copied) {
                throw IOException("target size ${target.length()} does not match copied $copied bytes")
            }
            Log_OC.i(TAG, "Export finished: read=$copied written=$copied expected=$expectedLength")
        } catch (e: Exception) {
            Log_OC.e(TAG, "Export failed: error=${e.javaClass.simpleName}")
            if (target.exists() && !target.delete()) {
                Log_OC.e(TAG, "Could not delete the incomplete export target")
            }
            throw e
        }
    }

    private fun createUniqueTarget(fileName: String): File {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        var target = File(downloads, fileName)
        var count = INITIAL_RENAME_COUNT

        while (!target.createNewFile()) {
            if (count > MAX_NAME_ATTEMPTS) throw IOException("could not find a free name in Downloads")
            target = File(downloads, generateNewName(fileName, count))
            count++
        }

        return target
    }

    @Throws(IOException::class)
    internal fun copyWithVerification(
        input: InputStream,
        output: OutputStream,
        expectedLength: Long?,
        isCancelled: () -> Boolean
    ): Long = FileExportCopy.copyWithVerification(input, output, expectedLength, isCancelled)

    private fun sourceFileFor(ocFile: OCFile?, file: File?): File? = file ?: ocFile?.storagePath?.let(::File)

    private fun openSource(contentResolver: ContentResolver, ocFile: OCFile?, file: File?): InputStream = when {
        file != null -> FileInputStream(file)

        ocFile != null ->
            contentResolver.openInputStream(requireNotNull(ocFile.storageUri) { "no storage uri" })
                ?: throw IOException("provider returned no input stream")

        else -> throw IllegalStateException("ocFile and file both may not be null")
    }

    private fun generateNewName(name: String, count: Int): String {
        val extPos = name.lastIndexOf('.')
        val suffix = " ($count)"

        return if (extPos >= 0) {
            val extension = name.substring(extPos + 1)
            val nameWithoutExtension = name.substring(0, extPos)

            "$nameWithoutExtension$suffix.$extension"
        } else {
            name + suffix
        }
    }

    companion object {
        private const val TAG = "FileExportUtils"
        private const val INITIAL_RENAME_COUNT = 2
        private const val MAX_NAME_ATTEMPTS = 100
        private const val WRITE_MODE = "w"
        private const val COLUMN_INDEX_FIRST = 0
        private const val IS_PENDING = 1
        private const val NOT_PENDING = 0
        private const val STALE_LENGTH_GUARD = 0L
        private const val STAGE_AFTER_CLOSE = "after_close"
        private const val STAGE_BEFORE_PUBLISH = "before_publish"
        private const val STAGE_BEFORE_SUCCESS = "before_success"
    }
}
