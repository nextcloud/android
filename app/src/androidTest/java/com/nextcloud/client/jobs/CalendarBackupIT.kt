/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.client.jobs

import android.Manifest
import android.content.ComponentName
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import android.provider.CalendarContract.Reminders
import androidx.core.content.contentValuesOf
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.work.Data
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.nextcloud.client.account.MockUser
import com.nextcloud.client.account.UserAccountManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.fortuna.ical4j.data.CalendarBuilder
import net.fortuna.ical4j.model.TimeZoneRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import thirdparties.sufficientlysecure.AndroidCalendar
import thirdparties.sufficientlysecure.ProcessVEvent
import java.io.File
import java.time.Instant
import java.util.Optional
import java.util.TimeZone

class CalendarBackupIT {
    @get:Rule
    val permissionRule: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

    @get:Rule
    val folder = TemporaryFolder()

    private val targetContext: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver: ContentResolver = targetContext.contentResolver
    private val context = object : ContextWrapper(targetContext) {
        override fun getCacheDir(): File = folder.root

        override fun startService(service: Intent): ComponentName? = null
    }

    @Before
    fun setUp() {
        // MockK unlocks a hidden API on old Android versions that makes ical4j use ids unknown to the calendar provider
        TimeZoneRegistry.getGlobalZoneId(TIME_ZONE)
        TimeZoneRegistry.ZONE_IDS.clear()

        deleteTestCalendars()
    }

    @After
    fun tearDown() = deleteTestCalendars()

    @Test
    fun restoredEventsMatchTheOriginals() {
        val source = insertCalendar(SOURCE)
        val target = insertCalendar(TARGET)
        insertEvent(source, "plain", Events.DTEND to END, Events.EVENT_END_TIMEZONE to "America/New_York")
        insertEvent(source, "free", Events.DTEND to END, Events.AVAILABILITY to Events.AVAILABILITY_FREE)
        insertEvent(source, "tentative", Events.DTEND to END, Events.AVAILABILITY to Events.AVAILABILITY_TENTATIVE)
        insertEvent(source, "fixed offset", Events.DTEND to END, Events.EVENT_TIMEZONE to "Etc/GMT+5")
        insertEvent(
            source,
            "special, chars; \\ and\nnew line",
            Events.DTEND to END,
            Events.DESCRIPTION to "first, line\nsecond; line",
            Events.EVENT_LOCATION to "Room 1, HQ",
            Events.ORGANIZER to "me@example.com",
            Events.ACCESS_LEVEL to Events.ACCESS_PRIVATE,
            Events.STATUS to Events.STATUS_CONFIRMED
        )
        insertEvent(
            source,
            "all day",
            Events.DTSTART to millis("2026-03-01T00:00:00Z"),
            Events.DTEND to millis("2026-03-02T00:00:00Z"),
            Events.ALL_DAY to 1,
            Events.EVENT_TIMEZONE to "UTC"
        )
        insertEvent(source, "weekly", Events.DURATION to "PT1H", Events.RRULE to "FREQ=WEEKLY;COUNT=5")
        insertEvent(source, "seconds", Events.DURATION to "P5400S", Events.RRULE to "FREQ=DAILY;COUNT=2")
        insertEvent(source, "two days", Events.DURATION to "P2D", Events.RRULE to "FREQ=WEEKLY;COUNT=3")

        assertEquals(Result.success(), backup())
        restore(backupFile(SOURCE) to target)

        assertEquals(events(source), events(target))
        assertEquals(occurrences(source), occurrences(target))
    }

    @Test
    fun cancelledAndExtraDatesOfRecurringEventsAreRestored() {
        val source = insertCalendar(SOURCE)
        val target = insertCalendar(TARGET)
        insertEvent(
            source,
            "weekly",
            Events.DURATION to "P3600S",
            Events.RRULE to "FREQ=WEEKLY;COUNT=6",
            Events.EXDATE to "Europe/Berlin;20260308T110000,20260405T110000",
            Events.RDATE to "Europe/Berlin;20260310T110000"
        )

        backup()
        restore(backupFile(SOURCE) to target)

        assertEquals(WEEKLY_OCCURRENCES, occurrences(source).size)
        assertEquals(occurrences(source), occurrences(target))
    }

    @Test
    fun remindersAreRestored() {
        val source = insertCalendar(SOURCE)
        val target = insertCalendar(TARGET)
        val event = insertEvent(source, "reminders", Events.DTEND to END, Events.HAS_ALARM to 1)
        REMINDER_MINUTES.forEach { insertReminder(event, it) }

        backup()
        restore(backupFile(SOURCE) to target)

        assertEquals(REMINDER_MINUTES, reminders(target))
    }

    @Test
    fun failingCalendarDoesNotStopTheOthers() {
        val tooLongFileName = "x".repeat(300)
        insertEvent(insertCalendar(tooLongFileName), "lost", Events.DTEND to END)
        insertEvent(insertCalendar(SOURCE), "saved", Events.DTEND to END)

        assertEquals(Result.failure(), backup())

        assertTrue(backupFile(SOURCE).readText().contains("SUMMARY:saved"))
    }

    @Test
    fun backupFilesAreNamedAfterTheirCalendar() {
        insertEvent(insertCalendar("Backup/Slash"), "slash", Events.DTEND to END)
        insertEvent(insertCalendar(displayName = null, name = "backup-internal"), "unnamed", Events.DTEND to END)

        backup()

        assertTrue(backupFile("Backup-Slash").readText().contains("SUMMARY:slash"))
        assertTrue(backupFile("backup-internal").readText().contains("SUMMARY:unnamed"))
    }

    @Test
    fun backupWithoutCalendarsFails() {
        assertEquals(Result.failure(), backup(mockk(relaxed = true)))
    }

    @Test
    fun eventsAreRestoredIntoTheSelectedCalendar() {
        val first = insertCalendar(TARGET)
        val selected = insertCalendar(TARGET)

        restore(externalFile() to selected)

        assertEquals(emptySet<List<String?>>(), events(first))
        assertEquals(1, events(selected).size)
    }

    @Test
    fun filesOfOtherAppsAreRestored() {
        val target = insertCalendar(TARGET)

        restore(externalFile() to target)

        val expected = setOf(
            listOf("external, event", "2026-03-01T10:00:00Z", "2026-03-03T11:00:00Z", "0"),
            listOf("external, event", "2026-03-08T10:00:00Z", "2026-03-10T11:00:00Z", "0")
        )
        assertEquals(expected, occurrences(target))
        assertEquals(setOf(EXTERNAL_REMINDER_MINUTES), reminders(target))
    }

    @Test
    fun brokenFileDoesNotStopTheOthers() {
        val first = insertCalendar(SOURCE)
        val second = insertCalendar(TARGET)
        val brokenFile = folder.newFile("broken.ics").apply { writeText("BEGIN:VCALENDAR\r\nbroken") }

        restore(brokenFile to first, externalFile() to second)

        assertEquals(1, events(second).size)
    }

    @Test
    fun allCancelledDatesOfOtherAppsAreRestored() {
        val target = insertCalendar(TARGET)

        restore(
            calendarFile(
                "UID:cancelled@example.com",
                "SUMMARY:cancelled",
                "DTSTART;TZID=Europe/Berlin:20260301T110000",
                "DTEND;TZID=Europe/Berlin:20260301T120000",
                "RRULE:FREQ=WEEKLY;COUNT=6",
                "EXDATE;TZID=Europe/Berlin:20260308T110000",
                "EXDATE;TZID=Europe/Berlin:20260315T110000,20260405T110000",
                "RDATE;TZID=Europe/Berlin:20260310T110000"
            ) to target
        )

        val expected = setOf(
            "2026-03-01T10:00:00Z",
            "2026-03-10T10:00:00Z",
            "2026-03-22T10:00:00Z",
            "2026-03-29T09:00:00Z"
        )
        assertEquals(expected, occurrences(target).map { it[1] }.toSet())
    }

    @Test
    fun eventWithoutUidIsRestoredOnlyOnce() {
        val target = insertCalendar(TARGET)
        val file = calendarFile("SUMMARY:no uid", "DTSTART:20260301T100000Z", "DTEND:20260301T110000Z")

        restore(file to target)
        restore(file to target)

        assertEquals(1, eventIds(target).size)
    }

    @Test
    fun restoringTheSameFileTwiceReplacesTheEvent() {
        val target = insertCalendar(TARGET)
        val file = externalFile()

        restore(file to target)
        restore(file to target)

        assertEquals(1, eventIds(target).size)
    }

    @Test
    fun invalidEventsDoNotStopTheOthers() {
        val target = insertCalendar(TARGET)

        restore(
            calendarFile(
                "UID:no-start@example.com",
                "SUMMARY:no start",
                "END:VEVENT",
                "BEGIN:VEVENT",
                "UID:invalid-duration@example.com",
                "SUMMARY:invalid duration",
                "DTSTART;VALUE=DATE:20260301",
                "DURATION:PT24H",
                "END:VEVENT",
                "BEGIN:VEVENT",
                "UID:valid@example.com",
                "SUMMARY:valid",
                "DTSTART:20260301T100000Z",
                "DTEND:20260301T110000Z"
            ) to target
        )

        assertEquals(listOf("valid"), events(target).map { it.first() })
    }

    @Test
    fun allDayEventWithoutEndLastsOneDay() {
        val target = insertCalendar(TARGET)

        restore(calendarFile("UID:day@example.com", "SUMMARY:day", "DTSTART;VALUE=DATE:20260301") to target)

        assertEquals(setOf(listOf("day", "2026-03-01T00:00:00Z", "2026-03-02T00:00:00Z", "1")), occurrences(target))
    }

    @Test
    fun timeWithoutTimeZoneUsesTheDeviceTimeZone() {
        val target = insertCalendar(TARGET)
        val deviceTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))

        try {
            restore(
                calendarFile(
                    "UID:floating@example.com",
                    "SUMMARY:floating",
                    "DTSTART:20260301T100000",
                    "DTEND:20260301T110000"
                ) to target
            )
        } finally {
            TimeZone.setDefault(deviceTimeZone)
        }

        val expected = setOf(listOf("floating", "2026-03-01T01:00:00Z", "2026-03-01T02:00:00Z", "0"))
        assertEquals(expected, occurrences(target))
    }

    @Test
    fun organizerWithUppercaseSchemeIsRestored() {
        val target = insertCalendar(TARGET)

        restore(
            calendarFile(
                "UID:organizer@example.com",
                "SUMMARY:organizer",
                "ORGANIZER:MAILTO:me@example.com",
                "DTSTART:20260301T100000Z",
                "DTEND:20260301T110000Z"
            ) to target
        )

        val organizer = query(Events.CONTENT_URI, arrayOf(Events.ORGANIZER), "${Events.CALENDAR_ID} = $target")
        assertEquals(setOf(listOf("me@example.com")), organizer)
    }

    @Test
    fun eventWithoutRemindersStaysWithoutReminders() {
        val source = insertCalendar(SOURCE)
        val target = insertCalendar(TARGET)
        insertEvent(source, "silent", Events.DTEND to END)

        backup()
        restore(backupFile(SOURCE) to target)

        assertEquals(1, eventIds(target).size)
        assertEquals(emptySet<String?>(), reminders(target))
    }

    @Test
    fun existingEventIsKeptWhenItsReplacementCannotBeSaved() {
        val failingResolver = mockk<ContentResolver>(relaxed = true) {
            every { query(any(), any(), any(), any(), any()) } returns
                MatrixCursor(arrayOf(Events._ID)).apply { addRow(arrayOf(1L)) }
            every { insert(any(), any()) } returns null
        }
        val failingContext = mockk<Context> { every { contentResolver } returns failingResolver }
        val calendar = externalFile().inputStream().use { CalendarBuilder().build(it) }

        ProcessVEvent(failingContext, calendar, AndroidCalendar(1L, "1", TARGET, null, null), true).run()

        verify { failingResolver.insert(any(), any()) }
        verify(exactly = 0) { failingResolver.delete(any(), any(), any()) }
    }

    private fun backup(contentResolver: ContentResolver = resolver): Result {
        val input = workDataOf(CalendarBackupWork.ACCOUNT to ACCOUNT, CalendarBackupWork.FORCE to true)
        val accountManager = mockk<UserAccountManager> {
            every { getUser(ACCOUNT) } returns Optional.of(MockUser(ACCOUNT, ACCOUNT))
        }

        return CalendarBackupWork(
            context,
            workerParameters(input),
            contentResolver,
            accountManager,
            mockk(relaxed = true)
        ).doWork()
    }

    private fun restore(vararg files: Pair<File, Long>) {
        val input = Data.Builder()
            .putAll(files.associate { (file, calendarId) -> file.absolutePath to calendarId })
            .build()

        CalendarImportWork(context, workerParameters(input), mockk(relaxed = true), resolver).doWork()
    }

    private fun workerParameters(input: Data): WorkerParameters = mockk(relaxed = true) {
        every { inputData } returns input
    }

    private fun backupFile(calendarName: String): File =
        folder.root.listFiles().orEmpty().single { it.name.startsWith("${calendarName}_") }

    private fun externalFile(): File = folder.newFile("external.ics").apply {
        writeText(EXTERNAL_CALENDAR.trimIndent().replace("\n", "\r\n") + "\r\n")
    }

    private fun calendarFile(vararg eventLines: String): File {
        val lines = listOf("BEGIN:VCALENDAR", "PRODID:-//Example//EN", "VERSION:2.0", "BEGIN:VEVENT") +
            eventLines + listOf("END:VEVENT", "END:VCALENDAR")

        return folder.newFile("event.ics").apply { writeText(lines.joinToString("\r\n", postfix = "\r\n")) }
    }

    private fun insertCalendar(displayName: String?, name: String? = displayName): Long = insert(
        Calendars.CONTENT_URI,
        Calendars.ACCOUNT_NAME to ACCOUNT,
        Calendars.ACCOUNT_TYPE to CalendarContract.ACCOUNT_TYPE_LOCAL,
        Calendars.OWNER_ACCOUNT to ACCOUNT,
        Calendars.CALENDAR_DISPLAY_NAME to displayName,
        Calendars.NAME to name,
        Calendars.CALENDAR_ACCESS_LEVEL to Calendars.CAL_ACCESS_OWNER,
        Calendars.CALENDAR_TIME_ZONE to TIME_ZONE,
        Calendars.SYNC_EVENTS to 1,
        Calendars.VISIBLE to 1
    )

    private fun insertEvent(calendarId: Long, title: String, vararg values: Pair<String, Any?>): Long {
        val defaults = mapOf(
            Events.CALENDAR_ID to calendarId,
            Events.TITLE to title,
            Events.DTSTART to START,
            Events.EVENT_TIMEZONE to TIME_ZONE,
            Events.AVAILABILITY to Events.AVAILABILITY_BUSY
        )

        return insert(Events.CONTENT_URI, *(defaults + values).toList().toTypedArray())
    }

    private fun insertReminder(eventId: Long, minutes: String) = insert(
        Reminders.CONTENT_URI,
        Reminders.EVENT_ID to eventId,
        Reminders.MINUTES to minutes.toInt(),
        Reminders.METHOD to Reminders.METHOD_ALERT
    )

    private fun insert(uri: Uri, vararg values: Pair<String, Any?>): Long =
        ContentUris.parseId(checkNotNull(resolver.insert(asSyncAdapter(uri), contentValuesOf(*values))))

    private fun deleteTestCalendars() {
        resolver.delete(asSyncAdapter(Calendars.CONTENT_URI), "${Calendars.ACCOUNT_NAME} = ?", arrayOf(ACCOUNT))
    }

    private fun asSyncAdapter(uri: Uri): Uri = uri.buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, true.toString())
        .appendQueryParameter(Calendars.ACCOUNT_NAME, ACCOUNT)
        .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
        .build()

    private fun events(calendarId: Long): Set<List<String?>> =
        query(Events.CONTENT_URI, EVENT_COLUMNS, "${Events.CALENDAR_ID} = $calendarId")

    private fun eventIds(calendarId: Long): List<String?> =
        query(Events.CONTENT_URI, arrayOf(Events._ID), "${Events.CALENDAR_ID} = $calendarId").flatten()

    private fun reminders(calendarId: Long): Set<String?> =
        eventIds(calendarId)
            .flatMap { query(Reminders.CONTENT_URI, arrayOf(Reminders.MINUTES), "${Reminders.EVENT_ID} = $it") }
            .flatten()
            .toSet()

    private fun occurrences(calendarId: Long): Set<List<String?>> {
        val uri = Instances.CONTENT_URI.buildUpon()
            .appendPath(RANGE_START.toString())
            .appendPath(RANGE_END.toString())
            .build()

        return query(uri, OCCURRENCE_COLUMNS, "${Instances.CALENDAR_ID} = $calendarId")
            .map { (title, begin, end, allDay) -> listOf(title, toDate(begin), toDate(end), allDay) }
            .toSet()
    }

    private fun query(uri: Uri, columns: Array<String>, selection: String): Set<List<String?>> =
        checkNotNull(resolver.query(uri, columns, selection, null, null)).use { cursor ->
            generateSequence { cursor.takeIf { it.moveToNext() } }
                .map { row -> columns.indices.map(row::getString) }
                .toSet()
        }

    private fun toDate(millis: String?): String = Instant.ofEpochMilli(checkNotNull(millis).toLong()).toString()

    companion object {
        private const val ACCOUNT = "calendar-backup-test"
        private const val SOURCE = "backup-source"
        private const val TARGET = "backup-target"
        private const val TIME_ZONE = "Europe/Berlin"
        private const val WEEKLY_OCCURRENCES = 5
        private const val EXTERNAL_REMINDER_MINUTES = "1560"

        private val REMINDER_MINUTES = setOf("10", "90", "1440")
        private val START = millis("2026-03-01T10:00:00Z")
        private val END = millis("2026-03-01T11:00:00Z")
        private val RANGE_START = millis("2026-02-01T00:00:00Z")
        private val RANGE_END = millis("2026-06-01T00:00:00Z")

        private val OCCURRENCE_COLUMNS = arrayOf(Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY)
        private val EVENT_COLUMNS = arrayOf(
            Events.TITLE,
            Events.DESCRIPTION,
            Events.EVENT_LOCATION,
            Events.ORGANIZER,
            Events.EVENT_TIMEZONE,
            Events.ALL_DAY,
            Events.AVAILABILITY,
            Events.ACCESS_LEVEL,
            Events.STATUS
        )

        private const val EXTERNAL_CALENDAR = """
            BEGIN:VCALENDAR
            PRODID:-//Example//EN
            VERSION:2.0
            BEGIN:VEVENT
            UID:external@example.com
            DTSTAMP:20260101T000000Z
            DTSTART;TZID=Europe/Berlin:20260301T110000
            DTEND;TZID="Europe/Berlin":20260303T120000
            SUMMARY:external\, event
            CATEGORIES:first,second
            RESOURCES:projector
            REQUEST-STATUS:2.0;ok
            RRULE:FREQ=WEEKLY;COUNT=2
            BEGIN:VALARM
            TRIGGER:-P1DT2H
            ACTION:DISPLAY
            DESCRIPTION:reminder
            END:VALARM
            END:VEVENT
            END:VCALENDAR
        """

        private fun millis(date: String): Long = Instant.parse(date).toEpochMilli()
    }
}
