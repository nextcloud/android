/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.utils.extensions

import android.content.Context
import com.nextcloud.utils.AppConstants.MINUTES_PER_HOUR
import com.nextcloud.utils.AppConstants.SECONDS_PER_MINUTE
import com.owncloud.android.R
import com.owncloud.android.lib.resources.users.ClearAt

private const val CLEAR_AT_TYPE_PERIOD = "period"
private const val CLEAR_AT_TYPE_END_OF = "end-of"
private const val END_OF_DAY = "day"
private const val END_OF_WEEK = "week"
private const val SECONDS_PER_HOUR = SECONDS_PER_MINUTE * MINUTES_PER_HOUR

/**
 * When a predefined status clears, as shown in its list: how long it lasts ("30 minutes", "1 hour"),
 * until when ("Today", "This week"), or that it is not cleared.
 */
fun ClearAt?.toDisplayText(context: Context): String {
    if (this == null) return context.getString(R.string.dontClear)

    return when (type) {
        CLEAR_AT_TYPE_PERIOD -> {
            val seconds = time.toInt()
            if (seconds % SECONDS_PER_HOUR == 0) {
                context.hourPlural(seconds / SECONDS_PER_HOUR)
            } else {
                context.minPlural(seconds / SECONDS_PER_MINUTE)
            }
        }

        CLEAR_AT_TYPE_END_OF -> when (time) {
            END_OF_DAY -> context.getString(R.string.today)
            END_OF_WEEK -> context.getString(R.string.thisWeek)
            else -> ""
        }

        else -> ""
    }
}
