/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2025 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.jobs.utils

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.nextcloud.client.jobs.notification.WorkerNotificationManager
import com.nextcloud.client.jobs.upload.FileUploadHelper
import com.nextcloud.client.notifications.AppWideNotificationManager
import com.nextcloud.client.notifications.action.NotificationAction
import com.nextcloud.utils.extensions.isConflict
import com.nextcloud.utils.extensions.isFileSpecificError
import com.owncloud.android.R
import com.owncloud.android.authentication.AuthenticatorActivity
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.operations.UploadFileOperation
import com.owncloud.android.operations.upload.notificationAction
import com.owncloud.android.ui.activity.ConflictsResolveActivity
import com.owncloud.android.utils.ErrorMessageAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object UploadErrorNotificationManager {
    private const val TAG = "UploadErrorNotificationManager"

    fun dismissConflictResolveNotification(context: Context, id: Long) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(id.toInt())
    }

    /**
     * Processes the result of an upload operation and manages error notifications.
     * * It filters out successful or silent results and handles [ResultCode.SYNC_CONFLICT], [ResultCode.CONFLICT]
     * by checking if the remote file is identical. If it's a "real" conflict or error,
     * it displays a notification with relevant actions (e.g., Resolve Conflict, Pause, Cancel).
     *
     * @param onSameFileConflict Triggered only if result code is CONFLICT or SYNC_CONFLICT and files are identical.
     */
    suspend fun handleResult(
        context: Context,
        notificationManager: WorkerNotificationManager,
        operation: UploadFileOperation,
        result: RemoteOperationResult<Any?>,
        onSameFileConflict: suspend () -> Unit = {},
        onLocked: () -> Unit = {}
    ) {
        Log_OC.d(TAG, "handle upload result with result code: " + result.code)

        if (result.isSuccess || operation.isMissingPermissionThrown) {
            Log_OC.d(TAG, "operation is successful, cancelled or lack of storage permission, notification skipped")
            return
        }

        val silentCodes = setOf(
            ResultCode.DELAYED_FOR_WIFI,
            ResultCode.DELAYED_FOR_CHARGING,
            ResultCode.DELAYED_IN_POWER_SAVE_MODE,
            ResultCode.LOCAL_FILE_NOT_FOUND,
            ResultCode.LOCK_FAILED,
            ResultCode.CANCELLED,
            ResultCode.USER_CANCELLED
        )

        if (result.code in silentCodes) {
            Log_OC.d(TAG, "silent error code, notification skipped")
            return
        }

        if (result.code == ResultCode.QUOTA_EXCEEDED) {
            AppWideNotificationManager.showQuotaExceededNotification(context)
            return
        }

        // do not show an error notification when uploading the same file again
        if (result.code.isConflict()) {
            val isSameFile = withContext(Dispatchers.IO) {
                FileUploadHelper.instance().isSameFileOnRemote(
                    operation.user,
                    operation.storagePath,
                    operation.remotePath,
                    context
                )
            }

            if (isSameFile) {
                Log_OC.w(TAG, "exact same file already exists on remote, error notification skipped")

                // only show notification for manual uploads
                onSameFileConflict()
                return
            }
        }

        // now we can show error notification
        val notification = getNotification(
            context,
            notificationManager.notificationBuilder,
            operation,
            result
        )

        Log_OC.d(TAG, "🔔" + "notification created")

        withContext(Dispatchers.Main) {
            if (result.code == ResultCode.LOCKED) {
                onLocked()
            }

            // if error code is file specific show new notification for each file
            if (result.code.isFileSpecificError()) {
                notificationManager.showNotification(operation.ocUploadId.toInt(), notification)
            } else {
                notificationManager.showNotification(notification)
            }
        }
    }

    private fun getNotification(
        context: Context,
        builder: NotificationCompat.Builder,
        operation: UploadFileOperation,
        result: RemoteOperationResult<Any?>
    ): Notification {
        val textId = result.code.toFailedResultTitleId()
        val errorMessage = ErrorMessageAdapter.getErrorCauseMessage(result, operation, context.resources)

        return builder.apply {
            setTicker(context.getString(textId))
            setContentTitle(context.getString(textId))
            setContentText(errorMessage)
            setAutoCancel(false)
            setOngoing(false)
            setProgress(0, 0, false)
            clearActions()

            setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(
                        context.getString(
                            R.string.uploader_upload_failed_sync_conflict_error_content_expanded,
                            operation.fileName
                        )
                    )
            )

            // actions for all error types
            addAction(operation.notificationAction(context, NotificationAction.CANCEL_UPLOAD))

            if (result.code.isConflict()) {
                addAction(
                    R.drawable.ic_cloud_upload,
                    context.getString(R.string.upload_list_resolve_conflict),
                    conflictResolvePendingIntent(context, operation)
                )
            }

            val pendingIntent = if (result.code == ResultCode.UNAUTHORIZED) {
                credentialPendingIntent(context, operation)
            } else {
                AppWideNotificationManager.getUploadListPendingIntent(context)
            }
            setContentIntent(pendingIntent)
        }.build()
    }

    private fun ResultCode.toFailedResultTitleId(): Int = when (this) {
        ResultCode.UNAUTHORIZED -> R.string.uploader_upload_failed_credentials_error
        ResultCode.SYNC_CONFLICT -> R.string.uploader_upload_failed_sync_conflict_error
        ResultCode.CONFLICT -> R.string.uploader_upload_failed_sync_conflict_error
        ResultCode.LOCKED -> R.string.upload_locked_title
        else -> R.string.uploader_upload_failed_ticker
    }

    @Suppress("DEPRECATION")
    private fun credentialPendingIntent(context: Context, operation: UploadFileOperation): PendingIntent {
        val intent = Intent(context, AuthenticatorActivity::class.java).apply {
            putExtra(AuthenticatorActivity.EXTRA_ACCOUNT, operation.user.toPlatformAccount())
            putExtra(AuthenticatorActivity.EXTRA_ACTION, AuthenticatorActivity.ACTION_UPDATE_EXPIRED_TOKEN)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
                    Intent.FLAG_FROM_BACKGROUND
            )
            setClass(context, AuthenticatorActivity::class.java)
            setPackage(context.packageName)
        }

        return PendingIntent.getActivity(
            context,
            System.currentTimeMillis().toInt(),
            intent,
            PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun conflictResolvePendingIntent(context: Context, operation: UploadFileOperation): PendingIntent {
        val intent = ConflictsResolveActivity.createIntent(
            operation.file,
            operation.user,
            conflictUploadId = operation.ocUploadId,
            Intent.FLAG_ACTIVITY_CLEAR_TOP,
            context
        ).apply {
            setClass(context, ConflictsResolveActivity::class.java)
            setPackage(context.packageName)
        }

        return PendingIntent.getActivity(
            context,
            operation.ocUploadId.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
