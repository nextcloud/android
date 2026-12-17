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
import android.os.Bundle
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import com.owncloud.android.R

/**
 * Notification actions that open a screen, handled by [NotificationScreenActionActivity].
 * Use [NotificationAction] for actions that run in the background without opening a screen.
 */
enum class NotificationScreenAction(
    @StringRes private val titleRes: Int? = null,
    @DrawableRes private val iconRes: Int? = null
) {
    LOCATE_FOLDER(R.string.locate_folder),
    RESOLVE_SYNC_CONFLICTS(R.string.sync_conflict_notification_action_title, R.drawable.ic_cloud_upload),
    ALLOW_ALL_FILES_ACCESS(R.string.upload_missing_storage_permission_allow_file_access),
    OPEN_APP_PERMISSIONS(R.string.upload_missing_storage_permission_app_permissions),
    OPEN_SERVER_NOTIFICATION_LINK;

    fun toAction(context: Context, notificationId: Int, extras: Bundle = Bundle.EMPTY): NotificationCompat.Action =
        toAction(context, notificationId, notificationId, titleRes?.let { context.getString(it) }, iconRes, extras)

    fun toAction(
        context: Context,
        notificationId: Int,
        requestCode: Int,
        title: CharSequence?,
        @DrawableRes icon: Int?,
        extras: Bundle
    ): NotificationCompat.Action {
        val intent = Intent(context, NotificationScreenActionActivity::class.java)
            .setAction(name)
            .putExtra(NotificationAction.EXTRA_NOTIFICATION_ID, notificationId)
            .putExtras(extras)
        val pendingIntent = PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val iconCompat = icon?.let { IconCompat.createWithResource(context, it) }

        return NotificationCompat.Action(iconCompat, title, pendingIntent)
    }
}
