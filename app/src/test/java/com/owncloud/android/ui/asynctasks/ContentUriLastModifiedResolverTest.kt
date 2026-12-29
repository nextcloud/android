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
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import android.system.StructTimespec
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.io.FileDescriptor
import java.io.FileNotFoundException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class ContentUriLastModifiedResolverTest {

    companion object {
        private const val LAST_MODIFIED = DocumentsContract.Document.COLUMN_LAST_MODIFIED
        private const val DATE_MODIFIED = MediaStore.MediaColumns.DATE_MODIFIED
        private const val READ_MODE = "r"

        private val PHOTO_DATE = 1_700_000_000.seconds
        private val OTHER_PHOTO_DATE = 1_600_000_000.seconds
        private val BROKEN_PROVIDER_JANUARY_1972 = 730.days
        private val EARLIEST_VALID_DATE = 1.milliseconds
        private val HALF_SECOND = 500.milliseconds

        private const val SECONDS_LIMIT = 100_000_000_000L

        private const val REGULAR_FILE_MODE = 1
        private const val PIPE_MODE = 2
    }

    private val uri = mockk<Uri>()
    private val contentResolver = mockk<ContentResolver>()
    private val sut = ContentUriLastModifiedResolver(contentResolver)

    @Before
    fun setUp() {
        mockkStatic(Os::class, OsConstants::class)
        every { OsConstants.S_ISREG(any()) } answers { firstArg<Int>() == REGULAR_FILE_MODE }
        every { contentResolver.openFileDescriptor(uri, READ_MODE) } returns null
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `last_modified is returned as milliseconds`() {
        givenColumns(LAST_MODIFIED to PHOTO_DATE.inWholeMilliseconds)

        assertEquals(PHOTO_DATE.inWholeMilliseconds, sut.resolve(uri))
    }

    @Test
    fun `last_modified is preferred over date_modified`() {
        givenColumns(LAST_MODIFIED to PHOTO_DATE.inWholeMilliseconds, DATE_MODIFIED to OTHER_PHOTO_DATE.inWholeSeconds)

        assertEquals(PHOTO_DATE.inWholeMilliseconds, sut.resolve(uri))
    }

    @Test
    fun `date_modified in seconds is converted to milliseconds`() {
        givenColumns(DATE_MODIFIED to PHOTO_DATE.inWholeSeconds)

        assertEquals(PHOTO_DATE.inWholeMilliseconds, sut.resolve(uri))
    }

    @Test
    fun `date_modified in milliseconds from broken provider is not multiplied again`() {
        givenColumns(DATE_MODIFIED to PHOTO_DATE.inWholeMilliseconds)

        assertEquals(PHOTO_DATE.inWholeMilliseconds, sut.resolve(uri))
    }

    @Test
    fun `date_modified equal to SECONDS_LIMIT is read as seconds and rejected as future date`() {
        givenColumns(DATE_MODIFIED to SECONDS_LIMIT)

        assertEquals(0L, sut.resolve(uri))
    }

    @Test
    fun `date_modified above SECONDS_LIMIT is read as milliseconds`() {
        givenColumns(DATE_MODIFIED to SECONDS_LIMIT + 1)

        assertEquals(SECONDS_LIMIT + 1, sut.resolve(uri))
    }

    @Test
    fun `broken provider date before 1973 is rejected instead of sent as future date`() {
        givenColumns(DATE_MODIFIED to BROKEN_PROVIDER_JANUARY_1972.inWholeMilliseconds)

        assertEquals(0L, sut.resolve(uri))
    }

    @Test
    fun `Long MAX_VALUE in date_modified is rejected`() {
        givenColumns(DATE_MODIFIED to Long.MAX_VALUE)

        assertEquals(0L, sut.resolve(uri))
    }

    @Test
    fun `invalid last_modified falls back to date_modified`() {
        listOf(0L, -PHOTO_DATE.inWholeMilliseconds, null, fromNow(2.days).inWholeMilliseconds).forEach { invalid ->
            givenColumns(LAST_MODIFIED to invalid, DATE_MODIFIED to PHOTO_DATE.inWholeSeconds)

            assertEquals(PHOTO_DATE.inWholeMilliseconds, sut.resolve(uri))
        }
    }

    @Test
    fun `unreadable last_modified falls back to date_modified`() {
        val cursor = givenColumns(
            LAST_MODIFIED to PHOTO_DATE.inWholeMilliseconds,
            DATE_MODIFIED to PHOTO_DATE.inWholeSeconds
        )
        every { cursor.getLong(0) } throws IllegalStateException()

        assertEquals(PHOTO_DATE.inWholeMilliseconds, sut.resolve(uri))
    }

    @Test
    fun `date up to one day in the future is accepted`() {
        val almostOneDayAhead = fromNow(1.days - 1.minutes).inWholeMilliseconds
        givenColumns(LAST_MODIFIED to almostOneDayAhead)

        assertEquals(almostOneDayAhead, sut.resolve(uri))
    }

    @Test
    fun `date more than one day in the future is rejected`() {
        givenColumns(LAST_MODIFIED to fromNow(1.days + 1.minutes).inWholeMilliseconds)

        assertEquals(0L, sut.resolve(uri))
    }

    @Test
    fun `earliest valid date is one millisecond after 1970`() {
        givenColumns(LAST_MODIFIED to EARLIEST_VALID_DATE.inWholeMilliseconds)

        assertEquals(EARLIEST_VALID_DATE.inWholeMilliseconds, sut.resolve(uri))
    }

    @Test
    fun `missing metadata returns zero when file time is not available`() {
        every { contentResolver.query(uri, null, null, null, null) } returns null
        assertEquals(0L, sut.resolve(uri))

        givenColumns().also { every { it.moveToFirst() } returns false }
        assertEquals(0L, sut.resolve(uri))

        every { contentResolver.query(uri, null, null, null, null) } throws SecurityException()
        assertEquals(0L, sut.resolve(uri))
    }

    @Test
    fun `valid metadata does not open the file`() {
        givenColumns(LAST_MODIFIED to PHOTO_DATE.inWholeMilliseconds)

        sut.resolve(uri)

        verify(exactly = 0) { contentResolver.openFileDescriptor(any(), any()) }
    }

    @Test
    fun `file time is used when provider has no date columns`() {
        givenColumns()
        givenFile(REGULAR_FILE_MODE, PHOTO_DATE)

        assertEquals(PHOTO_DATE.inWholeMilliseconds, sut.resolve(uri))
    }

    @Test
    fun `file time is used when metadata date is in the future`() {
        givenColumns(DATE_MODIFIED to BROKEN_PROVIDER_JANUARY_1972.inWholeMilliseconds)
        givenFile(REGULAR_FILE_MODE, PHOTO_DATE)

        assertEquals(PHOTO_DATE.inWholeMilliseconds, sut.resolve(uri))
    }

    @Test
    fun `file time keeps milliseconds from nanoseconds`() {
        givenColumns()
        givenFile(REGULAR_FILE_MODE, PHOTO_DATE + HALF_SECOND)

        assertEquals((PHOTO_DATE + HALF_SECOND).inWholeMilliseconds, sut.resolve(uri))
    }

    @Test
    fun `file time of a non regular file is ignored`() {
        givenColumns()
        givenFile(PIPE_MODE, PHOTO_DATE)

        assertEquals(0L, sut.resolve(uri))
    }

    @Test
    fun `future file time is rejected`() {
        givenColumns()
        givenFile(REGULAR_FILE_MODE, fromNow(2.days))

        assertEquals(0L, sut.resolve(uri))
    }

    @Test
    fun `file that cannot be opened returns zero`() {
        givenColumns()
        every { contentResolver.openFileDescriptor(uri, READ_MODE) } throws FileNotFoundException()

        assertEquals(0L, sut.resolve(uri))
    }

    private fun fromNow(duration: Duration): Duration = System.currentTimeMillis().milliseconds + duration

    private fun givenColumns(vararg columns: Pair<String, Long?>): Cursor {
        val cursor = mockk<Cursor>(relaxed = true)
        every { cursor.moveToFirst() } returns true
        every { cursor.getColumnIndex(any()) } returns -1
        columns.forEachIndexed { index, (name, value) ->
            every { cursor.getColumnIndex(name) } returns index
            every { cursor.isNull(index) } returns (value == null)
            every { cursor.getLong(index) } returns (value ?: 0L)
        }
        every { contentResolver.query(uri, null, null, null, null) } returns cursor

        return cursor
    }

    private fun givenFile(mode: Int, modified: Duration) {
        val descriptor = mockk<ParcelFileDescriptor>(relaxed = true)
        every { descriptor.fileDescriptor } returns FileDescriptor()
        every { contentResolver.openFileDescriptor(uri, READ_MODE) } returns descriptor
        every { Os.fstat(any()) } returns structStat(mode, modified)
    }

    private fun structStat(mode: Int, modified: Duration): StructStat {
        val modifiedTime = mockk<StructTimespec>()
        modified.toComponents { seconds, nanoseconds ->
            modifiedTime.setField("tv_sec", seconds)
            modifiedTime.setField("tv_nsec", nanoseconds.toLong())
        }

        return mockk<StructStat>().apply {
            setField("st_mode", mode)
            setField("st_mtim", modifiedTime)
        }
    }

    private fun Any.setField(name: String, value: Any) {
        javaClass.getField(name).apply { isAccessible = true }.set(this, value)
    }
}
