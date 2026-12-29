/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.ui.asynctasks

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

class ContentUriLastModifiedResolver(private val contentResolver: ContentResolver) {
    companion object {
        private const val SECONDS_LIMIT = 100_000_000_000L
        private val ALLOWED_FUTURE_TIME = 1.days
    }

    fun resolve(uri: Uri): Long {
        val metadataLastModified = fromMetadata(uri)
        if (isValidDate(metadataLastModified)) return metadataLastModified

        val fileLastModified = fromFileDescriptor(uri)
        if (isValidDate(fileLastModified)) return fileLastModified

        return 0L
    }

    private fun fromMetadata(uri: Uri): Long = runCatching {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use 0L

            val lastModifiedMillis = cursor.getLongOrZero(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            if (isValidDate(lastModifiedMillis)) return@use lastModifiedMillis

            // MediaColumns.DATE_MODIFIED should return in seconds
            val dateModifiedInSeconds = cursor.getLongOrZero(MediaStore.MediaColumns.DATE_MODIFIED)

            // some providers returning instead milliseconds thus SECONDS_LIMIT is used to prevent writing
            // wrong data
            if (dateModifiedInSeconds > SECONDS_LIMIT) return@use dateModifiedInSeconds

            dateModifiedInSeconds.seconds.inWholeMilliseconds
        } ?: 0L
    }.getOrDefault(0L)

    private fun fromFileDescriptor(uri: Uri): Long = runCatching {
        contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            val stat = Os.fstat(pfd.fileDescriptor)
            if (!OsConstants.S_ISREG(stat.st_mode)) return@use 0L

            stat.lastModifiedMillis()
        } ?: 0L
    }.getOrDefault(0L)

    /** True if the date is after 1970 and at most one day in the future. */
    private fun isValidDate(lastModifiedMillis: Long): Boolean {
        val latestValidDate = System.currentTimeMillis() + ALLOWED_FUTURE_TIME.inWholeMilliseconds

        return lastModifiedMillis in 1..latestValidDate
    }

    private fun Cursor.getLongOrZero(column: String): Long = runCatching {
        val index = getColumnIndex(column)
        if (index < 0 || isNull(index)) return@runCatching 0L

        getLong(index)
    }.getOrDefault(0L)

    private fun StructStat.lastModifiedMillis(): Long =
        (st_mtim.tv_sec.seconds + st_mtim.tv_nsec.nanoseconds).inWholeMilliseconds
}
