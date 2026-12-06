/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.ui.asynctasks

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import androidx.annotation.VisibleForTesting
import java.util.concurrent.TimeUnit

class ContentUriLastModifiedResolver(
    private val contentResolver: ContentResolver,
    private val currentTimeMillis: () -> Long = System::currentTimeMillis
) {
    companion object {
        private val TIMESTAMP_COLUMNS = listOf(
            DocumentsContract.Document.COLUMN_LAST_MODIFIED to TimeUnit.MILLISECONDS,
            MediaStore.MediaColumns.DATE_MODIFIED to TimeUnit.SECONDS
        )

        // Some providers (e.g. MIUI / HyperOS gallery, com.miui.gallery.open) put milliseconds into DATE_MODIFIED.
        // As seconds, this limit would be the year 5138, so larger values can only be milliseconds.
        @VisibleForTesting
        const val MAX_SECONDS_VALUE = 100_000_000_000L

        // Allows for clock differences between the device and the content provider.
        @VisibleForTesting
        val MAX_FUTURE_TOLERANCE_MILLIS = TimeUnit.DAYS.toMillis(1)

        @VisibleForTesting
        fun toMillis(value: Long, unit: TimeUnit): Long =
            if (unit == TimeUnit.SECONDS && value > MAX_SECONDS_VALUE) value else unit.toMillis(value)
    }

    fun resolve(uri: Uri): Long = fromMetadata(uri).takeIf(::isPlausible)
        ?: fromFileDescriptor(uri).takeIf(::isPlausible)
        ?: 0L

    @VisibleForTesting
    fun isPlausible(millis: Long): Boolean = millis > 0L && millis <= currentTimeMillis() + MAX_FUTURE_TOLERANCE_MILLIS

    private fun fromMetadata(uri: Uri): Long = runCatching {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null

            TIMESTAMP_COLUMNS.firstNotNullOfOrNull { (column, unit) ->
                runCatching {
                    cursor.getColumnIndex(column)
                        .takeIf { it >= 0 && !cursor.isNull(it) }
                        ?.let(cursor::getLong)
                        ?.let { toMillis(it, unit) }
                        ?.takeIf(::isPlausible)
                }.getOrNull()
            }
        }
    }.getOrNull() ?: 0L

    private fun fromFileDescriptor(uri: Uri): Long = runCatching {
        contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            Os.fstat(pfd.fileDescriptor)
                .takeIf { OsConstants.S_ISREG(it.st_mode) }
                ?.lastModifiedMillis()
                ?.takeIf { it > 0L }
        }
    }.getOrNull() ?: 0L

    private fun StructStat.lastModifiedMillis(): Long =
        TimeUnit.SECONDS.toMillis(st_mtim.tv_sec) + TimeUnit.NANOSECONDS.toMillis(st_mtim.tv_nsec)
}
