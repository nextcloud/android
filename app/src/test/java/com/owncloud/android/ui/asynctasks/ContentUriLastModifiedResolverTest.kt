/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.asynctasks

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.util.concurrent.TimeUnit

class ContentUriLastModifiedResolverTest {

    companion object {
        private const val NOW_MILLIS = 1_796_512_700_000L
        private const val MODIFIED_SECONDS = 1_796_512_683L
        private const val MODIFIED_MILLIS = 1_796_512_683_000L
        private const val LAST_MODIFIED = DocumentsContract.Document.COLUMN_LAST_MODIFIED
        private const val DATE_MODIFIED = MediaStore.MediaColumns.DATE_MODIFIED
    }

    private val uri: Uri = mock()
    private lateinit var contentResolver: ContentResolver
    private lateinit var sut: ContentUriLastModifiedResolver

    @Before
    fun setUp() {
        contentResolver = mock()
        sut = ContentUriLastModifiedResolver(contentResolver) { NOW_MILLIS }
    }

    private fun givenColumns(vararg columns: Pair<String, Long>) {
        val cursor: Cursor = mock {
            on { moveToFirst() } doReturn true
            on { getColumnIndex(any()) } doReturn -1
        }
        columns.forEachIndexed { index, (name, value) ->
            whenever(cursor.getColumnIndex(name)).thenReturn(index)
            whenever(cursor.isNull(index)).thenReturn(false)
            whenever(cursor.getLong(index)).thenReturn(value)
        }
        whenever(contentResolver.query(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull())).thenReturn(cursor)
    }

    @Test
    fun resolveUsesLastModifiedAsMilliseconds() {
        givenColumns(LAST_MODIFIED to MODIFIED_MILLIS)

        assertEquals(MODIFIED_MILLIS, sut.resolve(uri))
    }

    @Test
    fun resolveConvertsDateModifiedFromSeconds() {
        givenColumns(DATE_MODIFIED to MODIFIED_SECONDS)

        assertEquals(MODIFIED_MILLIS, sut.resolve(uri))
    }

    @Test
    fun resolveKeepsDateModifiedThatIsAlreadyInMilliseconds() {
        givenColumns(DATE_MODIFIED to MODIFIED_MILLIS)

        assertEquals(MODIFIED_MILLIS, sut.resolve(uri))
    }

    @Test
    fun resolveSkipsFutureLastModifiedAndUsesDateModified() {
        val farFuture = NOW_MILLIS + TimeUnit.DAYS.toMillis(365)
        givenColumns(LAST_MODIFIED to farFuture, DATE_MODIFIED to MODIFIED_SECONDS)

        assertEquals(MODIFIED_MILLIS, sut.resolve(uri))
    }

    @Test
    fun resolveReturnsZeroWhenNoPlausibleTimestampExists() {
        givenColumns(LAST_MODIFIED to Long.MAX_VALUE)

        assertEquals(0L, sut.resolve(uri))
    }

    @Test
    fun resolveReturnsZeroWhenProviderReturnsNoRow() {
        val cursor: Cursor = mock { on { moveToFirst() } doReturn false }
        whenever(contentResolver.query(any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull())).thenReturn(cursor)

        assertEquals(0L, sut.resolve(uri))
    }

    @Test
    fun isPlausibleAcceptsSmallClockDifference() {
        assertTrue(sut.isPlausible(NOW_MILLIS + ContentUriLastModifiedResolver.MAX_FUTURE_TOLERANCE_MILLIS))
        assertFalse(sut.isPlausible(NOW_MILLIS + ContentUriLastModifiedResolver.MAX_FUTURE_TOLERANCE_MILLIS + 1))
        assertFalse(sut.isPlausible(0L))
    }
}
