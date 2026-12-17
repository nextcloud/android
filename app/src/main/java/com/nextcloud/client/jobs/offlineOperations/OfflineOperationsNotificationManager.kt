/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2024 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.jobs.offlineOperations

import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.os.bundleOf
import com.nextcloud.client.database.entity.OfflineOperationEntity
import com.nextcloud.client.jobs.notification.WorkerNotificationManager
import com.nextcloud.client.notifications.action.NotificationAction
import com.nextcloud.utils.extensions.getErrorMessage
import com.owncloud.android.R
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.operations.RemoteOperation
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.ui.activity.ConflictsResolveActivity
import com.owncloud.android.ui.notifications.NotificationUtils
import com.owncloud.android.utils.theme.ViewThemeUtils
import com.nextcloud.utils.AppConstants.PROGRESS_PERCENTAGE_MAX

class OfflineOperationsNotificationManager(private val context: Context, viewThemeUtils: ViewThemeUtils) :
    WorkerNotificationManager(
        ID,
        context,
        viewThemeUtils,
        tickerId = R.string.offline_operations_worker_notification_manager_ticker,
        channelId = NotificationUtils.NOTIFICATION_CHANNEL_OFFLINE_OPERATIONS
    ) {

    companion object {
        private const val ID = 121
        const val ERROR_ID = 122
    }

    fun start() {
        notificationBuilder.run {
            setContentTitle(context.getString(R.string.offline_operations_worker_notification_start_text))
            setProgress(PROGRESS_PERCENTAGE_MAX, 0, false)
        }

        showNotification()
    }

    fun update(totalOperationSize: Int, currentOperationIndex: Int, filename: String) {
        val title = if (totalOperationSize > 1) {
            String.format(
                context.getString(R.string.offline_operations_worker_progress_text),
                currentOperationIndex,
                totalOperationSize,
                filename
            )
        } else {
            filename
        }

        val progress = (currentOperationIndex * PROGRESS_PERCENTAGE_MAX) / totalOperationSize

        notificationBuilder.run {
            setContentTitle(title)
            setProgress(PROGRESS_PERCENTAGE_MAX, progress, false)
        }

        showNotification()
    }

    fun showNewNotification(id: Int?, result: RemoteOperationResult<*>, operation: RemoteOperation<*>) {
        val reason = (result to operation).getErrorMessage()
        val text = context.getString(R.string.offline_operations_worker_notification_error_text, reason)
        val cancelOfflineOperationAction = id?.let {
            val extras = bundleOf(NotificationAction.EXTRA_OFFLINE_OPERATION_ID to it)
            NotificationAction.CANCEL_OFFLINE_OPERATION.toAction(context, ERROR_ID, extras)
        }

        notificationBuilder.run {
            cancelOfflineOperationAction?.let {
                addAction(it)
            }
            setContentTitle(text)
            setOngoing(false)
            setProgress(0, 0, false)
            notificationManager.notify(ERROR_ID, this.build())
        }
    }

    fun showConflictNotificationForDeleteOrRemoveOperation(entity: OfflineOperationEntity?) {
        val id = entity?.id
        if (id == null) {
            return
        }

        val title = entity.getConflictText(context)

        notificationBuilder
            .setProgress(0, 0, false)
            .setOngoing(false)
            .clearActions()
            .setContentTitle(title)

        notificationManager.notify(id, notificationBuilder.build())
    }

    fun showConflictResolveNotification(file: OCFile, entity: OfflineOperationEntity?) {
        val path = entity?.path
        val id = entity?.id

        if (path == null || id == null) {
            return
        }

        val resolveConflictAction = getResolveConflictAction(file, id, path)

        val title = entity.getConflictText(context)

        notificationBuilder
            .setProgress(0, 0, false)
            .setOngoing(false)
            .clearActions()
            .setContentTitle(title)
            .setContentIntent(resolveConflictAction.actionIntent)
            .addAction(resolveConflictAction)

        notificationManager.notify(id, notificationBuilder.build())
    }

    private fun getResolveConflictAction(file: OCFile, id: Int, path: String): NotificationCompat.Action {
        val intent = ConflictsResolveActivity.createIntent(file, path, context)
        val pendingIntent = PendingIntent.getActivity(
            context,
            id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Action(
            R.drawable.ic_cloud_upload,
            context.getString(R.string.upload_list_resolve_conflict),
            pendingIntent
        )
    }

    fun dismissNotification(id: Int?) {
        if (id == null) return
        notificationManager.cancel(id)
    }
}
