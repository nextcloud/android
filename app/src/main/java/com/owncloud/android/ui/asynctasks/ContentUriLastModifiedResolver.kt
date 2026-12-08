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
import java.util.concurrent.TimeUnit

class ContentUriLastModifiedResolver(private val contentResolver: ContentResolver) {
    companion object {
        private const val MAX_SECONDS_TIMESTAMP = 100_000_000_000L
    }

    fun resolve(uri: Uri): Long {
        val lastModified = fromMetadata(uri)
        if (lastModified > 0L) return lastModified

        return fromFileDescriptor(uri)
    }

    private fun fromMetadata(uri: Uri): Long = runCatching {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use 0L

            val lastModifiedMillis = cursor.getLongOrZero(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            if (lastModifiedMillis > 0L) return@use lastModifiedMillis

            // MediaColumns.DATE_MODIFIED should return in seconds
            val dateModifiedInSeconds = cursor.getLongOrZero(MediaStore.MediaColumns.DATE_MODIFIED)

            // some providers returning instead milliseconds thus MAX_SECONDS_TIMESTAMP is used to prevent writing
            // wrong data
            if (dateModifiedInSeconds > MAX_SECONDS_TIMESTAMP) return@use dateModifiedInSeconds

            TimeUnit.SECONDS.toMillis(dateModifiedInSeconds)
        } ?: 0L
    }.getOrDefault(0L)

    private fun fromFileDescriptor(uri: Uri): Long = runCatching {
        contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            val stat = Os.fstat(pfd.fileDescriptor)
            if (!OsConstants.S_ISREG(stat.st_mode)) return@use 0L

            stat.lastModifiedMillis()
        } ?: 0L
    }.getOrDefault(0L)

    private fun Cursor.getLongOrZero(column: String): Long = runCatching {
        val index = getColumnIndex(column)
        if (index < 0 || isNull(index)) return@runCatching 0L

        getLong(index)
    }.getOrDefault(0L)

    private fun StructStat.lastModifiedMillis(): Long =
        TimeUnit.SECONDS.toMillis(st_mtim.tv_sec) + TimeUnit.NANOSECONDS.toMillis(st_mtim.tv_nsec)
}
