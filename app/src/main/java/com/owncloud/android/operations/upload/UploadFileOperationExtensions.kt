/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2025 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.operations.upload

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import com.nextcloud.client.notifications.action.NotificationAction
import com.nextcloud.client.notifications.action.NotificationScreenAction
import com.owncloud.android.R
import com.owncloud.android.operations.UploadFileOperation
import com.owncloud.android.operations.UploadFileOperation.MISSING_FILE_PERMISSION_NOTIFICATION_ID
import com.owncloud.android.ui.notifications.NotificationUtils

fun UploadFileOperation.notificationAction(context: Context, action: NotificationAction): NotificationCompat.Action {
    val extras = bundleOf(
        NotificationAction.EXTRA_UPLOAD_ID to ocUploadId,
        NotificationAction.EXTRA_ACCOUNT_NAME to user.accountName,
        NotificationAction.EXTRA_REMOTE_PATH to remotePath
    )

    return action.toAction(context, ocUploadId.toInt(), extras)
}

fun UploadFileOperation.showStoragePermissionNotification() {
    val notificationManager = ContextCompat.getSystemService(context, NotificationManager::class.java)
        ?: return
    val alreadyShown = notificationManager.activeNotifications.any {
        it.id == MISSING_FILE_PERMISSION_NOTIFICATION_ID
    }
    if (alreadyShown) {
        return
    }

    val allowAllFilesAccessAction =
        NotificationScreenAction.ALLOW_ALL_FILES_ACCESS.toAction(context, MISSING_FILE_PERMISSION_NOTIFICATION_ID)
    val appPermissionsAction =
        NotificationScreenAction.OPEN_APP_PERMISSIONS.toAction(context, MISSING_FILE_PERMISSION_NOTIFICATION_ID)

    val notificationBuilder =
        NotificationCompat.Builder(context, NotificationUtils.NOTIFICATION_CHANNEL_UPLOAD)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(context.getString(R.string.upload_missing_storage_permission_title))
            .setContentText(context.getString(R.string.upload_missing_storage_permission_description))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(allowAllFilesAccessAction)
            .addAction(appPermissionsAction)
            .setAutoCancel(true)

    notificationManager.notify(MISSING_FILE_PERMISSION_NOTIFICATION_ID, notificationBuilder.build())
}
