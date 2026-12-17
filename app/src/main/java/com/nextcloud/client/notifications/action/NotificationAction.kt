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

enum class NotificationAction(
    @StringRes private val titleRes: Int? = null,
    @DrawableRes private val iconRes: Int? = null
) {
    LOCATE_FOLDER(R.string.locate_folder),
    DISABLE_MEDIA_FOLDER_DETECTION(R.string.disable_new_media_folder_detection_notifications, R.drawable.ic_close),
    CANCEL_FOLDER_DOWNLOAD(R.string.common_cancel, R.drawable.ic_cancel),
    CANCEL_FILE_DOWNLOAD(R.string.common_cancel, R.drawable.ic_cancel),
    CANCEL_OFFLINE_OPERATION(R.string.common_cancel, R.drawable.ic_delete),
    PAUSE_UPLOAD(R.string.pause_upload, R.drawable.ic_cancel),
    CANCEL_UPLOAD(R.string.cancel_upload, R.drawable.ic_delete),
    RESOLVE_SYNC_CONFLICTS(R.string.sync_conflict_notification_action_title, R.drawable.ic_cloud_upload),
    ALLOW_ALL_FILES_ACCESS(R.string.upload_missing_storage_permission_allow_file_access),
    OPEN_APP_PERMISSIONS(R.string.upload_missing_storage_permission_app_permissions),
    REMOVE_SERVER_NOTIFICATION(R.string.remove_push_notification, R.drawable.ic_close),
    EXECUTE_SERVER_NOTIFICATION_ACTION;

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
        val intent = Intent(context, NotificationActionReceiver::class.java)
            .setAction(name)
            .putExtra(EXTRA_NOTIFICATION_ID, notificationId)
            .putExtras(extras)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val iconCompat = icon?.let { IconCompat.createWithResource(context, it) }

        return NotificationCompat.Action(iconCompat, title, pendingIntent)
    }

    companion object {
        const val EXTRA_NOTIFICATION_ID = "notification_id"
        const val EXTRA_ACCOUNT_NAME = "account_name"
        const val EXTRA_FILE_ID = "file_id"
        const val EXTRA_OFFLINE_OPERATION_ID = "offline_operation_id"
        const val EXTRA_UPLOAD_ID = "upload_id"
        const val EXTRA_REMOTE_PATH = "remote_path"
        const val EXTRA_SERVER_ACTION_TYPE = "server_action_type"
        const val EXTRA_SERVER_ACTION_LINK = "server_action_link"
    }
}
