/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.notifications.action

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.owncloud.android.R

enum class NotificationActions(val requestCode: Int, val key: String) {
    LOCATE_FOLDER(179, "LOCATE_FOLDER");

    fun action(context: Context): NotificationCompat.Action {
        return when (this) {
            LOCATE_FOLDER -> NotificationCompat.Action(
                null,
                context.getString(R.string.locate_folder),
                pendingIntent(context)
            )
        }
    }

    private fun pendingIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, NotificationActionReceiver::class.java)
                .setAction(key)
                .putExtra(EXTRA_NOTIFICATION_ID, requestCode),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    companion object {
        const val EXTRA_NOTIFICATION_ID = "notification_id"
    }
}
