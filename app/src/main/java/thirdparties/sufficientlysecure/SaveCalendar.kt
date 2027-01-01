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

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager.NameNotFoundException
import android.database.Cursor
import android.database.DatabaseUtils
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Reminders
import android.text.format.DateFormat
import com.nextcloud.client.account.User
import com.nextcloud.client.files.UploadRequest
import com.nextcloud.client.jobs.transfer.TransferManagerConnection
import com.nextcloud.client.jobs.upload.PostUploadAction
import com.nextcloud.client.jobs.upload.UploadTrigger
import com.nextcloud.client.preferences.AppPreferences
import com.owncloud.android.R
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.files.services.NameCollisionPolicy
import com.owncloud.android.lib.common.utils.Log_OC
import net.fortuna.ical4j.data.CalendarOutputter
import net.fortuna.ical4j.model.Calendar
import net.fortuna.ical4j.model.ParameterList
import net.fortuna.ical4j.model.PeriodList
import net.fortuna.ical4j.model.Property
import net.fortuna.ical4j.model.PropertyList
import net.fortuna.ical4j.model.TemporalAmountAdapter
import net.fortuna.ical4j.model.TimeZone
import net.fortuna.ical4j.model.TimeZoneRegistry
import net.fortuna.ical4j.model.TimeZoneRegistryFactory
import net.fortuna.ical4j.model.component.CalendarComponent
import net.fortuna.ical4j.model.component.VAlarm
import net.fortuna.ical4j.model.component.VEvent
import net.fortuna.ical4j.model.parameter.FbType
import net.fortuna.ical4j.model.property.Clazz
import net.fortuna.ical4j.model.property.Description
import net.fortuna.ical4j.model.property.DtEnd
import net.fortuna.ical4j.model.property.DtStamp
import net.fortuna.ical4j.model.property.DtStart
import net.fortuna.ical4j.model.property.ExDate
import net.fortuna.ical4j.model.property.ExRule
import net.fortuna.ical4j.model.property.Location
import net.fortuna.ical4j.model.property.Organizer
import net.fortuna.ical4j.model.property.ProdId
import net.fortuna.ical4j.model.property.RDate
import net.fortuna.ical4j.model.property.RRule
import net.fortuna.ical4j.model.property.Status
import net.fortuna.ical4j.model.property.Summary
import net.fortuna.ical4j.model.property.Uid
import net.fortuna.ical4j.model.property.Url
import net.fortuna.ical4j.model.property.XProperty
import net.fortuna.ical4j.model.property.immutable.ImmutableAction
import net.fortuna.ical4j.model.property.immutable.ImmutableCalScale
import net.fortuna.ical4j.model.property.immutable.ImmutableMethod
import net.fortuna.ical4j.model.property.immutable.ImmutableTransp
import net.fortuna.ical4j.model.property.immutable.ImmutableVersion
import net.fortuna.ical4j.util.CompatibilityHints
import org.threeten.extra.Interval
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.Temporal
import java.time.temporal.TemporalAmount
import java.util.Locale
import java.util.UUID
import net.fortuna.ical4j.model.property.Duration as DurationProperty

@SuppressLint("NewApi")
class SaveCalendar(
    private val context: Context,
    private val selectedCal: AndroidCalendar,
    private val preferences: AppPreferences,
    private val user: User
) {
    private val resolver: ContentResolver = context.contentResolver
    private val timeZoneRegistry: TimeZoneRegistry by lazy { TimeZoneRegistryFactory.getInstance().createRegistry() }
    private val insertedTimeZones = mutableSetOf<TimeZone>()
    private val failedOrganizers = mutableSetOf<String>()
    private val uidTail: String by lazy { getOrCreateUidPid() + UID_DOMAIN }
    private var uidMillis = 0L

    @Throws(Exception::class)
    fun start() {
        insertedTimeZones.clear()
        failedOrganizers.clear()

        val file = File(context.cacheDir, createFileName())
        Log_OC.i(TAG, "Save id ${selectedCal.mIdStr} to file ${file.absolutePath}")

        val calendar = createCalendar()
        ensureUids()
        CompatibilityHints.setHintEnabled(CompatibilityHints.KEY_RELAXED_VALIDATION, true)
        getEvents(calendar).forEach { calendar.add<Calendar>(it) }

        if (calendar.getComponents<CalendarComponent>().isEmpty()) {
            Log_OC.w(TAG, "Calendar '${selectedCal.mIdStr}' has no components")
            return
        }

        file.outputStream().use { CalendarOutputter(false).output(calendar, it) }

        upload(file)
    }

    private fun createFileName(): String {
        val name = selectedCal.mDisplayName.replace(OCFile.PATH_SEPARATOR, PATH_SEPARATOR_REPLACEMENT)
        val date = DateFormat.format(FILE_DATE_PATTERN, System.currentTimeMillis())

        return "${name}_$date$FILE_EXTENSION"
    }

    private fun createCalendar(): Calendar {
        val prodId = "-//${selectedCal.mOwner}//$PRODUCT_NAME ${getAppVersion()}//$PRODUCT_LANGUAGE"

        return Calendar().apply {
            add<Calendar>(ProdId(prodId))
            add<Calendar>(ImmutableVersion.VERSION_2_0)
            add<Calendar>(ImmutableMethod.PUBLISH)
            add<Calendar>(ImmutableCalScale.GREGORIAN)
            selectedCal.mTimezone?.let { add<Calendar>(XProperty(CALENDAR_TIME_ZONE_PROPERTY, it)) }
        }
    }

    private fun getAppVersion(): String? = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    } catch (_: NameNotFoundException) {
        UNKNOWN_VERSION
    }

    private fun ensureUids() {
        val cursor = resolver.query(
            Events.CONTENT_URI,
            arrayOf(Events._ID),
            EVENTS_WITHOUT_UID_SELECTION,
            arrayOf(selectedCal.mIdStr),
            null
        )
        val newUids = checkNotNull(cursor).use {
            buildMap<Long, String> {
                while (it.moveToNext()) {
                    put(it.getLong(Events._ID), generateUid())
                }
            }
        }

        newUids.forEach { (id, uid) ->
            val values = ContentValues().apply { put(Events.UID_2445, uid) }
            resolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, id), values, null, null)
            Log_OC.i(TAG, "Generated UID $uid for event $id")
        }
    }

    private fun queryEvents(): Cursor? {
        val args = arrayOf(selectedCal.mIdStr)

        return try {
            resolver.query(Events.CONTENT_URI, EVENT_COLUMNS, EVENTS_SELECTION, args, EVENTS_SORT_ORDER)
        } catch (_: Exception) {
            Log_OC.w(TAG, "Calendar provider is missing columns, continuing anyway")
            resolver.query(Events.CONTENT_URI, null, EVENTS_SELECTION, args, EVENTS_SORT_ORDER)
        }
    }

    private fun getEvents(calendar: Calendar): List<VEvent> = checkNotNull(queryEvents()).use { cursor ->
        val timestamp = DtStamp()

        buildList {
            while (cursor.moveToNext()) {
                try {
                    val event = convertFromDb(cursor, calendar, timestamp) ?: continue
                    add(event)
                    Log_OC.d(TAG, "Adding event: $event")
                } catch (e: RuntimeException) {
                    Log_OC.e(TAG, "Skipping invalid event ${cursor.getLong(Events._ID)}", e)
                }
            }
        }
    }

    private fun convertFromDb(cursor: Cursor, calendar: Calendar, timestamp: DtStamp): VEvent? {
        Log_OC.d(TAG, "cursor: ${DatabaseUtils.dumpCurrentRowToString(cursor)}")

        if (!cursor.getString(Events.ORIGINAL_ID).isNullOrEmpty()) {
            Log_OC.w(TAG, "Ignoring edited instance of a recurring event")
            return null
        }

        val startMillis = getMillis(cursor, Events.DTSTART) ?: return null
        val properties = mutableListOf<Property>(timestamp)
        copyProperty(properties, Uid(), cursor, Events.UID_2445)
        val summary = copyProperty(properties, Summary(), cursor, Events.TITLE)
        val description = copyProperty(properties, Description(), cursor, Events.DESCRIPTION)
        copyOrganizer(properties, cursor)
        copyProperty(properties, Location(), cursor, Events.EVENT_LOCATION)
        copyEnumProperty(properties, Status(), cursor, Events.STATUS, STATUS_VALUES)

        if (cursor.getString(Events.ALL_DAY) == ALL_DAY_ENABLED) {
            copyAllDayPeriod(properties, cursor, startMillis)
        } else {
            copyTimedPeriod(properties, cursor, startMillis, calendar)
        }

        copyProperty(properties, RRule<Temporal>(), cursor, Events.RRULE)
        copyDates(properties, RDate<Temporal>(), cursor, Events.RDATE)
        copyProperty(properties, ExRule<Temporal>(), cursor, Events.EXRULE)
        copyDates(properties, ExDate<Temporal>(), cursor, Events.EXDATE)
        if (cursor.getString(Events.CUSTOM_APP_PACKAGE).isNullOrEmpty()) {
            copyProperty(properties, Url(), cursor, Events.CUSTOM_APP_URI)
        }

        val event = VEvent(PropertyList(properties))
        if (cursor.getInt(Events.HAS_ALARM) == 1) {
            addAlarms(event, cursor.getLong(Events._ID), Description(summary ?: description ?: ""))
        }

        return event
    }

    private fun copyOrganizer(properties: MutableList<Property>, cursor: Cursor) {
        val value = cursor.getString(Events.ORGANIZER)
        if (value.isNullOrEmpty()) return

        val organizer = if (value.startsWith(MAIL_TO)) value else MAIL_TO + value
        try {
            properties.add(Organizer(organizer))
        } catch (_: IllegalArgumentException) {
            if (failedOrganizers.add(organizer)) {
                Log_OC.e(TAG, "Failed to create mailTo for organizer $organizer")
            }
        }
    }

    private fun copyAllDayPeriod(properties: MutableList<Property>, cursor: Cursor, startMillis: Long) {
        val start = toDate(startMillis)
        val end = getMillis(cursor, Events.DTEND)?.let(::toDate) ?: start.plusDays(1)

        properties.add(DtStart(start))
        properties.add(DtEnd(end))
        copyEnumProperty(properties, Clazz(), cursor, Events.ACCESS_LEVEL, CLASS_VALUES)
        addOpaqueIfNotFree(properties, cursor)
    }

    private fun copyTimedPeriod(
        properties: MutableList<Property>,
        cursor: Cursor,
        startMillis: Long,
        calendar: Calendar
    ) {
        properties.add(DtStart(toDateTime(cursor, startMillis, Events.EVENT_TIMEZONE, calendar)))

        val durationText = cursor.getString(Events.DURATION)
        val end = if (durationText.isNullOrEmpty()) {
            copyEnd(properties, cursor, startMillis, calendar)
        } else {
            copyDuration(properties, startMillis, durationText)
        }

        copyEnumProperty(properties, Clazz(), cursor, Events.ACCESS_LEVEL, CLASS_VALUES)

        if (end == null) {
            addOpaqueIfNotFree(properties, cursor)
            return
        }

        val freeBusyType = FREE_BUSY_TYPES[cursor.getInt(Events.AVAILABILITY)] ?: return
        val interval = Interval.of(Instant.ofEpochMilli(startMillis), end)

        properties.add(createFreeBusyProperty(freeBusyType, interval))
    }

    private fun copyEnd(
        properties: MutableList<Property>,
        cursor: Cursor,
        startMillis: Long,
        calendar: Calendar
    ): Instant? {
        val endMillis = getMillis(cursor, Events.DTEND) ?: return null
        val end = toDateTime(cursor, endMillis, Events.EVENT_END_TIMEZONE, calendar)
        if (endMillis == startMillis) return null

        properties.add(DtEnd(end))

        return Instant.ofEpochMilli(endMillis)
    }

    private fun copyDuration(properties: MutableList<Property>, startMillis: Long, durationText: String): Instant? {
        val amount = TemporalAmountAdapter.parse(durationText, true).duration
        if (amount == Duration.ZERO) return null

        val property = if (amount is Duration) {
            createDurationProperty(Property.DURATION, amount)
        } else {
            DurationProperty(amount)
        }
        properties.add(property)

        return Instant.ofEpochMilli(startMillis).plus(toJavaDuration(amount))
    }

    private fun createFreeBusyProperty(type: String, interval: Interval): Property {
        val parameters = ParameterList(listOf(FbType(type)))

        return XProperty(Property.FREEBUSY, parameters, PeriodList<Instant>(arrayOf(interval)).toString())
    }

    private fun createDurationProperty(name: String, duration: Duration): Property {
        val sign = if (duration.isNegative) NEGATIVE_DURATION_SIGN else ""

        return XProperty(name, "$sign${duration.abs()}")
    }

    private fun addOpaqueIfNotFree(properties: MutableList<Property>, cursor: Cursor) {
        val availability = cursor.getInt(Events.AVAILABILITY)
        if (availability == Events.AVAILABILITY_BUSY || availability == Events.AVAILABILITY_TENTATIVE) {
            properties.add(ImmutableTransp.OPAQUE)
        }
    }

    private fun addAlarms(event: VEvent, eventId: Long, description: Description) {
        Reminders.query(resolver, eventId, REMINDER_COLUMNS)?.use { cursor ->
            while (cursor.moveToNext()) {
                createAlarm(cursor, description)?.let { event.add<VEvent>(it) }
            }
        }
    }

    private fun createAlarm(cursor: Cursor, description: Description): VAlarm? {
        val method = cursor.getInt(Reminders.METHOD)
        if (method != Reminders.METHOD_DEFAULT && method != Reminders.METHOD_ALERT) return null

        val minutes = cursor.getInt(Reminders.MINUTES)
            .let { if (it == Reminders.MINUTES_DEFAULT) DEFAULT_REMINDER_MINUTES else it }

        return VAlarm().apply {
            add<VAlarm>(createDurationProperty(Property.TRIGGER, Duration.ofMinutes(-minutes.toLong())))
            add<VAlarm>(ImmutableAction.DISPLAY)
            add<VAlarm>(description)
        }
    }

    private fun getMillis(cursor: Cursor, column: String): Long? {
        val index = cursor.getColumnIndexOrThrow(column)
        if (cursor.isNull(index)) {
            Log_OC.e(TAG, "No valid $column column found, index: $index")
            return null
        }

        return cursor.getLong(index)
    }

    private fun toDate(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

    private fun toDateTime(cursor: Cursor, millis: Long, timeZoneColumn: String, calendar: Calendar): Temporal {
        val instant = Instant.ofEpochMilli(millis)
        val timeZoneId = cursor.getString(timeZoneColumn)
        if (timeZoneId.isNullOrEmpty() || isUtcTimeZone(timeZoneId)) return instant

        val timeZone: TimeZone? = timeZoneRegistry.getTimeZone(timeZoneId)
        if (timeZone == null) {
            Log_OC.e(TAG, "Unknown TZ $timeZoneId, assuming UTC")
            return instant
        }

        if (insertedTimeZones.add(timeZone)) {
            calendar.add<Calendar>(timeZone.vTimeZone)
        }

        return instant.atZone(timeZone.toZoneId())
    }

    private fun isUtcTimeZone(timeZoneId: String): Boolean {
        val id = timeZoneId.uppercase()

        return id in UTC_TIME_ZONES || id.endsWith(UTC_TIME_ZONE_SUFFIX)
    }

    private fun toJavaDuration(amount: TemporalAmount): Duration =
        Duration.ofMillis(amount.units.sumOf { amount.get(it) * it.duration.toMillis() })

    private fun copyProperty(
        properties: MutableList<Property>,
        property: Property,
        cursor: Cursor,
        column: String
    ): String? = try {
        cursor.getString(column)?.also {
            property.setValue(it)
            properties.add(property)
        }
    } catch (_: RuntimeException) {
        null
    }

    private fun copyDates(properties: MutableList<Property>, property: Property, cursor: Cursor, column: String) {
        val value = cursor.getString(column) ?: return

        try {
            property.setValue(toUtcDates(value))
            properties.add(property)
        } catch (e: RuntimeException) {
            Log_OC.e(TAG, "Skipping invalid $column of event ${cursor.getLong(Events._ID)}", e)
        }
    }

    /** The calendar provider stores dates with a timezone as `Europe/Berlin;20251229T180000,20251117T180000`. */
    private fun toUtcDates(value: String): String {
        if (TIME_ZONE_SEPARATOR !in value) return value
        val zone = ZoneId.of(value.substringBefore(TIME_ZONE_SEPARATOR))
        val dates = value.substringAfter(TIME_ZONE_SEPARATOR).split(DATE_SEPARATOR)

        return dates.joinToString(DATE_SEPARATOR) { toUtcDate(it, zone) }
    }

    private fun toUtcDate(date: String, zone: ZoneId): String {
        if (date.endsWith(UTC_SUFFIX) || TIME_PREFIX !in date) return date
        val utcDate = LocalDateTime.parse(date, DATE_TIME_FORMAT).atZone(zone).withZoneSameInstant(ZoneOffset.UTC)

        return DATE_TIME_FORMAT.format(utcDate) + UTC_SUFFIX
    }

    private fun copyEnumProperty(
        properties: MutableList<Property>,
        property: Property,
        cursor: Cursor,
        column: String,
        values: List<String?>
    ) {
        try {
            val index = cursor.getColumnIndexOrThrow(column)
            if (cursor.isNull(index)) return
            val value = values.getOrNull(cursor.getLong(index).toInt()) ?: return

            property.setValue(value)
            properties.add(property)
        } catch (_: RuntimeException) {
        }
    }

    private fun generateUid(): String {
        uidMillis = maxOf(uidMillis, System.currentTimeMillis())

        return "${uidMillis++}$uidTail"
    }

    private fun getOrCreateUidPid(): String {
        val savedUidPid = preferences.uidPid
        if (savedUidPid.isNotEmpty()) return savedUidPid

        val uidPid = UUID.randomUUID().toString().replace("-", "")
        preferences.uidPid = uidPid

        return uidPid
    }

    private fun upload(file: File) {
        val backupFolder = context.getString(R.string.calendar_backup_folder) + OCFile.PATH_SEPARATOR
        val request = UploadRequest.Builder(user, file.absolutePath, backupFolder + file.name)
            .setFileSize(file.length())
            .setNameConflicPolicy(NameCollisionPolicy.RENAME)
            .setCreateRemoteFolder(true)
            .setTrigger(UploadTrigger.USER)
            .setPostAction(PostUploadAction.MOVE_TO_APP)
            .setRequireWifi(false)
            .setRequirePluggedIn(false)
            .build()

        TransferManagerConnection(context, user).enqueue(request)
    }

    private fun Cursor.getString(column: String): String? = getString(getColumnIndexOrThrow(column))

    private fun Cursor.getLong(column: String): Long = getLong(getColumnIndexOrThrow(column))

    private fun Cursor.getInt(column: String): Int = getInt(getColumnIndexOrThrow(column))

    companion object {
        private const val TAG = "ICS_SaveCalendar"
        private const val FILE_DATE_PATTERN = "yyyy-MM-dd_HH-mm-ss"
        private const val FILE_EXTENSION = ".ics"
        private const val PATH_SEPARATOR_REPLACEMENT = "-"
        private const val PRODUCT_NAME = "iCal Import/Export"
        private const val PRODUCT_LANGUAGE = "EN"
        private const val UNKNOWN_VERSION = "Unknown Build"
        private const val CALENDAR_TIME_ZONE_PROPERTY = "X-WR-TIMEZONE"
        private const val UID_DOMAIN = "@nextcloud.com"
        private const val MAIL_TO = "mailto:"
        private const val ALL_DAY_ENABLED = "1"
        private const val NEGATIVE_DURATION_SIGN = "-"
        private const val UTC_TIME_ZONE_SUFFIX = "/UTC"
        private const val EVENTS_SELECTION = "${Events.CALENDAR_ID}=?"
        private const val EVENTS_WITHOUT_UID_SELECTION = "${Events.CALENDAR_ID} = ? AND ${Events.UID_2445} IS NULL"
        private const val EVENTS_SORT_ORDER = "${Events.CALENDAR_ID} ASC"
        private const val TIME_ZONE_SEPARATOR = ";"
        private const val DATE_SEPARATOR = ","
        private const val TIME_PREFIX = "T"
        private const val UTC_SUFFIX = "Z"
        private const val DEFAULT_REMINDER_MINUTES = 60

        private val DATE_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.ROOT)
        private val STATUS_VALUES = listOf("TENTATIVE", "CONFIRMED", "CANCELLED")
        private val CLASS_VALUES = listOf(null, "CONFIDENTIAL", "PRIVATE", "PUBLIC")
        private val FREE_BUSY_TYPES = mapOf(
            Events.AVAILABILITY_FREE to "FREE",
            Events.AVAILABILITY_TENTATIVE to "BUSY-TENTATIVE"
        )
        private val UTC_TIME_ZONES = setOf("UTC", "UTC-0", "UTC+0")

        private val EVENT_COLUMNS = arrayOf(
            Events._ID,
            Events.ORIGINAL_ID,
            Events.UID_2445,
            Events.TITLE,
            Events.DESCRIPTION,
            Events.ORGANIZER,
            Events.EVENT_LOCATION,
            Events.STATUS,
            Events.ALL_DAY,
            Events.RDATE,
            Events.RRULE,
            Events.DTSTART,
            Events.EVENT_TIMEZONE,
            Events.DURATION,
            Events.DTEND,
            Events.EVENT_END_TIMEZONE,
            Events.ACCESS_LEVEL,
            Events.AVAILABILITY,
            Events.EXDATE,
            Events.EXRULE,
            Events.CUSTOM_APP_PACKAGE,
            Events.CUSTOM_APP_URI,
            Events.HAS_ALARM
        )

        private val REMINDER_COLUMNS = arrayOf(Reminders.MINUTES, Reminders.METHOD)
    }
}
