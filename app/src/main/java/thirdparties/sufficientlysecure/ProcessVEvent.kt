/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2015 Jon Griffiths (jon_p_griffiths@yahoo.com)
 * SPDX-FileCopyrightText: 2013 Dominik Schürmann <dominik@dominikschuermann.de>
 * SPDX-FileCopyrightText: 2010-2011 Lukas Aichbauer
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package thirdparties.sufficientlysecure

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Reminders
import android.text.format.DateUtils
import androidx.core.content.contentValuesOf
import com.nextcloud.utils.extensions.toEpochMilli
import com.nextcloud.utils.extensions.toInstant
import com.owncloud.android.lib.common.utils.Log_OC
import net.fortuna.ical4j.model.Calendar
import net.fortuna.ical4j.model.Parameter
import net.fortuna.ical4j.model.Property
import net.fortuna.ical4j.model.component.VAlarm
import net.fortuna.ical4j.model.component.VEvent
import net.fortuna.ical4j.model.parameter.FbType
import net.fortuna.ical4j.model.parameter.Related
import net.fortuna.ical4j.model.property.Action
import net.fortuna.ical4j.model.property.DateListProperty
import net.fortuna.ical4j.model.property.DtStart
import net.fortuna.ical4j.model.property.Duration
import net.fortuna.ical4j.model.property.FreeBusy
import net.fortuna.ical4j.model.property.RDate
import net.fortuna.ical4j.model.property.Transp
import net.fortuna.ical4j.model.property.Trigger
import net.fortuna.ical4j.model.property.immutable.ImmutableAction
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.Temporal
import java.time.temporal.TemporalAmount
import java.util.Locale
import java.util.UUID

class ProcessVEvent(
    context: Context,
    private val iCalCalendar: Calendar,
    private val selectedCal: AndroidCalendar,
    private val isInserter: Boolean
) {
    private val resolver: ContentResolver = context.contentResolver

    fun run() {
        Log_OC.i(TAG, "${if (isInserter) "Insert" else "Delete"} for id ${selectedCal.mIdStr}")

        iCalCalendar.getComponents<VEvent>(VEvent.VEVENT).forEach { event ->
            try {
                processEvent(event)
            } catch (e: RuntimeException) {
                Log_OC.e(TAG, "Skipping invalid event", e)
            }
        }
    }

    private fun processEvent(event: VEvent) {
        if (event.getRecurrenceId<Temporal>() != null) {
            Log_OC.w(TAG, "Ignoring edited instance of a recurring event")
            return
        }

        val start = event.getStart()
        if (start == null) {
            Log_OC.w(TAG, "Ignoring event without start date")
            return
        }

        val end = event.getEnd(start)
        val values = createEventValues(event, start, end)
        val existingEventIds = findExistingEventIds(values)
        if (isInserter && !insertEvent(values, getReminderMinutes(event, start, end))) return

        existingEventIds.forEach {
            resolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, it), null, null)
        }
    }

    private fun createEventValues(event: VEvent, start: Temporal, end: Temporal) = ContentValues().apply {
        put(Events.CALENDAR_ID, selectedCal.mId)
        TEXT_COLUMNS.forEach { (property, column) -> event.getValue(property)?.let { put(column, it) } }
        event.getValue(Property.UID)?.takeIf(String::isNotEmpty)?.let { put(Events.UID_2445, it) }
        STATUS_VALUES[event.getValue(Property.STATUS)]?.let { put(Events.STATUS, it) }
        event.getValue(Property.CLASS)?.let { put(Events.ACCESS_LEVEL, ACCESS_LEVELS[it] ?: Events.ACCESS_DEFAULT) }
        put(Events.AVAILABILITY, getAvailability(event, start))
        putOrganizer(event)
        putDates(Events.RDATE, event, Property.RDATE)
        putDates(Events.EXDATE, event, Property.EXDATE)

        if (start is LocalDate) {
            put(Events.ALL_DAY, 1)
        }

        putTime(Events.DTSTART, Events.EVENT_TIMEZONE, start)
        if (event.hasProperty(Property.RRULE) || event.hasProperty(Property.RDATE)) {
            put(Events.DURATION, event.getValue(Property.DURATION) ?: Duration(start, end).value)
        } else {
            putTime(Events.DTEND, Events.EVENT_END_TIMEZONE, end)
        }
    }

    private fun ContentValues.putOrganizer(event: VEvent) {
        val address = event.organizer?.calAddress ?: return
        if (!MAIL_TO_SCHEME.equals(address.scheme, ignoreCase = true)) {
            Log_OC.w(TAG, "Ignoring organizer without mail address")
            return
        }

        put(Events.ORGANIZER, address.schemeSpecificPart.substringBefore(MAIL_QUERY_SEPARATOR))
        put(Events.GUESTS_CAN_MODIFY, 1)
    }

    private fun ContentValues.putTime(timeColumn: String, timeZoneColumn: String, time: Temporal) {
        put(timeColumn, time.toEpochMilli())
        put(timeZoneColumn, (time as? ZonedDateTime)?.zone?.id ?: UTC)
    }

    private fun ContentValues.putDates(column: String, event: VEvent, propertyName: String) {
        val dates = event.getProperties<DateListProperty<Temporal>>(propertyName).flatMap { it.getAllDates() }
        if (dates.isEmpty()) return

        put(column, dates.joinToString(DATE_SEPARATOR, transform = ::formatDate))
    }

    private fun DateListProperty<Temporal>.getAllDates(): List<Temporal> {
        val periods = (this as? RDate<Temporal>)?.periods?.orElse(null).orEmpty()

        return dates + periods.map { it.start }
    }

    private fun formatDate(date: Temporal): String = if (date is LocalDate) {
        DateTimeFormatter.BASIC_ISO_DATE.format(date)
    } else {
        UTC_DATE_TIME_FORMAT.format(date.inDeviceTimeZone().toInstant())
    }

    private fun getAvailability(event: VEvent, start: Temporal): Int {
        if (start !is LocalDate && !event.hasEnd()) return Events.AVAILABILITY_FREE

        val transparency = event.getValue(Property.TRANSP)
        if (transparency != null) {
            return if (transparency == Transp.VALUE_TRANSPARENT) Events.AVAILABILITY_FREE else Events.AVAILABILITY_BUSY
        }

        val freeBusy = event.getProperty<FreeBusy>(Property.FREEBUSY).orElse(null)

        return when (freeBusy?.getParameter<FbType>(Parameter.FBTYPE)?.orElse(null)) {
            FbType.FREE -> Events.AVAILABILITY_FREE
            FbType.BUSY_TENTATIVE -> Events.AVAILABILITY_TENTATIVE
            else -> Events.AVAILABILITY_BUSY
        }
    }

    private fun getReminderMinutes(event: VEvent, start: Temporal, end: Temporal): List<Int> {
        val startMillis = start.toEpochMilli()

        return event.alarms
            .mapNotNull { getAlarmMillis(it, startMillis, end) }
            .map { ((startMillis - it) / DateUtils.MINUTE_IN_MILLIS).toInt() }
            .distinct()
    }

    private fun getAlarmMillis(alarm: VAlarm, startMillis: Long, end: Temporal): Long? {
        val action = alarm.getProperty<Action>(Property.ACTION).orElse(null)
        if (ImmutableAction.AUDIO != action && ImmutableAction.DISPLAY != action) return null

        val trigger = alarm.getProperty<Trigger>(Property.TRIGGER).orElse(null) ?: return null
        if (trigger.isAbsolute) return trigger.date.toEpochMilli()

        val offset = trigger.duration ?: return null
        val isRelatedToEnd = trigger.getParameter<Related>(Parameter.RELATED).orElse(null) == Related.END

        return (if (isRelatedToEnd) end.toEpochMilli() else startMillis) + offset.toMillis()
    }

    private fun findExistingEventIds(values: ContentValues): List<Long> {
        val columns =
            if (values.containsKey(Events.UID_2445)) listOf(Events.UID_2445) else listOf(Events.DTSTART, Events.TITLE)
        val (missing, present) = columns.partition { values.getAsString(it) == null }
        val conditions = listOf(CALENDAR_SELECTION) + present.map { "$it = ?" } + missing.map { "$it IS NULL" }
        val selection = conditions.joinToString(" AND ")
        val args = arrayOf(selectedCal.mIdStr) + present.map(values::getAsString)

        return resolver.query(Events.CONTENT_URI, arrayOf(Events._ID), selection, args, null)
            ?.use { cursor -> generateSequence { cursor.takeIf { it.moveToNext() }?.getLong(0) }.toList() }
            .orEmpty()
    }

    private fun insertEvent(values: ContentValues, reminderMinutes: List<Int>): Boolean {
        if (!values.containsKey(Events.UID_2445)) {
            values.put(Events.UID_2445, "${UUID.randomUUID()}$UID_DOMAIN")
        }
        if (reminderMinutes.isNotEmpty()) {
            values.put(Events.HAS_ALARM, 1)
        }

        val eventUri = resolver.insert(Events.CONTENT_URI, values)
        if (eventUri == null) {
            Log_OC.e(TAG, "Failed to insert event")
            return false
        }

        insertReminders(ContentUris.parseId(eventUri), reminderMinutes)

        return true
    }

    private fun insertReminders(eventId: Long, reminderMinutes: List<Int>) {
        if (reminderMinutes.isEmpty()) return

        val reminders = reminderMinutes.map {
            contentValuesOf(
                Reminders.EVENT_ID to eventId,
                Reminders.MINUTES to it,
                Reminders.METHOD to Reminders.METHOD_ALERT
            )
        }

        resolver.bulkInsert(Reminders.CONTENT_URI, reminders.toTypedArray())
    }

    private fun VEvent.getStart(): Temporal? =
        getProperty<DtStart<Temporal>>(Property.DTSTART).orElse(null)?.date?.inDeviceTimeZone()

    private fun VEvent.getEnd(start: Temporal): Temporal {
        val end = if (hasEnd()) getEndDate<Temporal>().orElse(null)?.date?.inDeviceTimeZone() else null

        return end ?: if (start is LocalDate) start.plusDays(1) else start
    }

    private fun VEvent.hasEnd(): Boolean = hasProperty(Property.DTEND) || hasProperty(Property.DURATION)

    private fun VEvent.hasProperty(name: String): Boolean = getProperty<Property>(name).isPresent

    private fun VEvent.getValue(name: String): String? = getProperty<Property>(name).orElse(null)?.value

    private fun Temporal.inDeviceTimeZone(): Temporal =
        if (this is LocalDateTime) atZone(ZoneId.systemDefault()) else this

    private fun TemporalAmount.toMillis(): Long = units.sumOf { get(it) * it.duration.toMillis() }

    companion object {
        private const val TAG = "ICS_ProcessVEvent"
        private const val UTC = "UTC"
        private const val UID_DOMAIN = "@nextcloud.com"
        private const val MAIL_TO_SCHEME = "mailto"
        private const val MAIL_QUERY_SEPARATOR = "?"
        private const val DATE_SEPARATOR = ","
        private const val CALENDAR_SELECTION = "${Events.DELETED} = 0 AND ${Events.CALENDAR_ID} = ?"

        private val UTC_DATE_TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC)

        private val TEXT_COLUMNS = mapOf(
            Property.SUMMARY to Events.TITLE,
            Property.DESCRIPTION to Events.DESCRIPTION,
            Property.LOCATION to Events.EVENT_LOCATION,
            Property.RRULE to Events.RRULE,
            Property.EXRULE to Events.EXRULE,
            Property.URL to Events.CUSTOM_APP_URI
        )

        private val STATUS_VALUES = mapOf(
            "TENTATIVE" to Events.STATUS_TENTATIVE,
            "CONFIRMED" to Events.STATUS_CONFIRMED,
            "CANCELLED" to Events.STATUS_CANCELED
        )

        private val ACCESS_LEVELS = mapOf(
            "CONFIDENTIAL" to Events.ACCESS_CONFIDENTIAL,
            "PRIVATE" to Events.ACCESS_PRIVATE,
            "PUBLIC" to Events.ACCESS_PUBLIC
        )
    }
}
