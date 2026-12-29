/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2021 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2021 Nextcloud GmbH
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package thirdparties.sufficientlysecure

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import androidx.core.content.ContextCompat
import com.owncloud.android.lib.common.utils.Log_OC

class AndroidCalendar(
    @JvmField val mId: Long,
    @JvmField val mIdStr: String,
    @JvmField val mDisplayName: String,
    @JvmField val mOwner: String?,
    @JvmField val mTimezone: String?
) {
    @JvmField
    var mNumEntries: Int = 0

    override fun toString(): String = "$mDisplayName ($mIdStr)"

    companion object {
        private const val TAG = "ICS_AndroidCalendar"
        private const val MISSING_VALUE = -1L
        private const val NOT_DELETED = 0L

        private val CALENDAR_COLUMNS = arrayOf(
            Calendars._ID,
            Calendars.DELETED,
            Calendars.NAME,
            Calendars.CALENDAR_DISPLAY_NAME,
            Calendars.ACCOUNT_NAME,
            Calendars.OWNER_ACCOUNT,
            Calendars.CALENDAR_TIME_ZONE
        )

        private val DISPLAY_NAME_COLUMNS = arrayOf(
            Calendars.CALENDAR_DISPLAY_NAME,
            Calendars.NAME,
            Calendars.ACCOUNT_NAME
        )

        fun loadAll(context: Context): List<AndroidCalendar> {
            val permission = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR)
            if (permission != PackageManager.PERMISSION_GRANTED) {
                Log_OC.w(TAG, "Cannot load calendars, READ_CALENDAR permission is not granted")
                return emptyList()
            }

            return loadAll(context.contentResolver)
        }

        fun loadAll(resolver: ContentResolver): List<AndroidCalendar> {
            if (isMissing(resolver, Calendars.CONTENT_URI) || isMissing(resolver, Events.CONTENT_URI)) {
                return emptyList()
            }

            val calendarCursor = queryCalendars(resolver)
            if (calendarCursor == null) {
                Log_OC.w(TAG, "Cannot load calendars, calendar provider returned no result")
                return emptyList()
            }

            return calendarCursor.use { cursor ->
                buildList(cursor.count) {
                    while (cursor.moveToNext()) {
                        readCalendar(cursor)?.let(::add)
                    }
                }
            }
        }

        private fun queryCalendars(resolver: ContentResolver): Cursor? = try {
            resolver.query(Calendars.CONTENT_URI, CALENDAR_COLUMNS, null, null, null)
        } catch (_: Exception) {
            Log_OC.w(TAG, "Calendar provider is missing columns, continuing anyway")
            resolver.query(Calendars.CONTENT_URI, null, null, null, null)
        }

        private fun readCalendar(cursor: Cursor): AndroidCalendar? {
            if (cursor.getLong(Calendars.DELETED) != NOT_DELETED) return null

            val id = cursor.getLong(Calendars._ID)
            if (id == MISSING_VALUE) return null

            val idStr = id.toString()

            return AndroidCalendar(
                mId = id,
                mIdStr = idStr,
                mDisplayName = cursor.getDisplayName() ?: idStr,
                mOwner = cursor.getString(Calendars.OWNER_ACCOUNT),
                mTimezone = cursor.getString(Calendars.CALENDAR_TIME_ZONE)
            )
        }

        private fun isMissing(resolver: ContentResolver, uri: Uri): Boolean = try {
            resolver.acquireContentProviderClient(uri).use { it == null }
        } catch (e: SecurityException) {
            Log_OC.w(TAG, "Calendar provider is not accessible: ${e.message}")
            true
        }

        private fun Cursor.getDisplayName(): String? =
            DISPLAY_NAME_COLUMNS.firstNotNullOfOrNull { getString(it)?.takeIf(String::isNotBlank) }

        private fun Cursor.getLong(column: String): Long {
            val index = getColumnIndex(column)

            return if (index < 0) MISSING_VALUE else getLong(index)
        }

        private fun Cursor.getString(column: String): String? {
            val index = getColumnIndex(column)

            return if (index < 0) null else getString(index)
        }
    }
}
