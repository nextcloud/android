/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.notifications.action

import android.app.DownloadManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import com.owncloud.android.R

enum class NotificationAction(@StringRes private val titleRes: Int, @DrawableRes private val iconRes: Int? = null) {
    LOCATE_FOLDER(R.string.locate_folder) {
        override fun onReceive(context: Context, dependencies: NotificationActionDependencies) {
            val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

            context.startActivity(intent)
        }
    },
    DISABLE_MEDIA_FOLDER_DETECTION(R.string.disable_new_media_folder_detection_notifications, R.drawable.ic_close) {
        override fun onReceive(context: Context, dependencies: NotificationActionDependencies) {
            dependencies.preferences.isShowMediaScanNotifications = false
        }
    };

    abstract fun onReceive(context: Context, dependencies: NotificationActionDependencies)

    fun toAction(context: Context, notificationId: Int): NotificationCompat.Action {
        val intent = Intent(context, NotificationActionReceiver::class.java)
            .setAction(name)
            .putExtra(EXTRA_NOTIFICATION_ID, notificationId)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val icon = iconRes?.let { IconCompat.createWithResource(context, it) }

        return NotificationCompat.Action(icon, context.getString(titleRes), pendingIntent)
    }

    companion object {
        const val EXTRA_NOTIFICATION_ID = "notification_id"
    }
}
