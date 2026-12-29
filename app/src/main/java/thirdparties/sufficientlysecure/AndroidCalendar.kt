/*
 * Nextcloud - Android Client
 *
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
    @JvmField val mName: String?,
    @JvmField val mDisplayName: String?,
    @JvmField val mAccountName: String?,
    @JvmField val mAccountType: String?,
    @JvmField val mOwner: String?,
    @JvmField val mIsActive: Boolean,
    @JvmField val mTimezone: String?,
    @JvmField var mNumEntries: Int
) {
    override fun toString(): String = "$mDisplayName ($mIdStr)"

    fun differsFrom(other: AndroidCalendar): Boolean = mId != other.mId ||
        mIsActive != other.mIsActive ||
        mNumEntries != other.mNumEntries ||
        mName != other.mName ||
        mDisplayName != other.mDisplayName ||
        mAccountName != other.mAccountName ||
        mAccountType != other.mAccountType ||
        mOwner != other.mOwner ||
        mTimezone != other.mTimezone

    companion object {
        private const val TAG = "ICS_AndroidCalendar"
        private const val INVALID_ID = -1L
        private const val NOT_DELETED = 0L
        private const val VISIBLE = 1L
        private const val ACTIVE_EVENTS_WHERE = "${Events.CALENDAR_ID}=? AND ${Events.DELETED}=0"

        private val CALENDAR_COLUMNS = arrayOf(
            Calendars._ID,
            Calendars.DELETED,
            Calendars.NAME,
            Calendars.CALENDAR_DISPLAY_NAME,
            Calendars.ACCOUNT_NAME,
            Calendars.ACCOUNT_TYPE,
            Calendars.OWNER_ACCOUNT,
            Calendars.VISIBLE,
            Calendars.CALENDAR_TIME_ZONE
        )

        private val EVENT_ID_COLUMNS = arrayOf(Events._ID)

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

            return checkNotNull(queryCalendars(resolver)).use { cursor ->
                buildList(cursor.count) {
                    while (cursor.moveToNext()) {
                        readCalendar(resolver, cursor)?.let(::add)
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

        private fun readCalendar(resolver: ContentResolver, cursor: Cursor): AndroidCalendar? {
            if (cursor.getLong(Calendars.DELETED) != NOT_DELETED) return null

            val id = cursor.getLong(Calendars._ID)
            if (id == INVALID_ID) return null

            val idStr = id.toString()

            return AndroidCalendar(
                mId = id,
                mIdStr = idStr,
                mName = cursor.getString(Calendars.NAME),
                mDisplayName = cursor.getString(Calendars.CALENDAR_DISPLAY_NAME),
                mAccountName = cursor.getString(Calendars.ACCOUNT_NAME),
                mAccountType = cursor.getString(Calendars.ACCOUNT_TYPE),
                mOwner = cursor.getString(Calendars.OWNER_ACCOUNT),
                mIsActive = cursor.getLong(Calendars.VISIBLE) == VISIBLE,
                mTimezone = cursor.getString(Calendars.CALENDAR_TIME_ZONE),
                mNumEntries = countEvents(resolver, idStr)
            )
        }

        private fun countEvents(resolver: ContentResolver, calendarId: String): Int {
            val cursor = resolver.query(
                Events.CONTENT_URI,
                EVENT_ID_COLUMNS,
                ACTIVE_EVENTS_WHERE,
                arrayOf(calendarId),
                null
            )

            return checkNotNull(cursor).use { it.count }
        }

        private fun isMissing(resolver: ContentResolver, uri: Uri): Boolean = try {
            resolver.acquireContentProviderClient(uri).use { it == null }
        } catch (e: SecurityException) {
            Log_OC.w(TAG, "Calendar provider is not accessible: ${e.message}")
            true
        }

        private fun Cursor.getLong(column: String): Long = getLong(getColumnIndexOrThrow(column))

        private fun Cursor.getString(column: String): String? = getString(getColumnIndexOrThrow(column))
    }
}
