/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.notifications.action

import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.net.toUri
import com.nextcloud.client.jobs.BackgroundJobManager
import com.nextcloud.client.jobs.download.FileDownloadWorker
import com.nextcloud.client.jobs.upload.FileUploadHelper
import com.nextcloud.client.jobs.upload.FileUploadWorker
import com.nextcloud.client.preferences.AppPreferences
import com.nextcloud.model.OfflineOperationType
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.UploadsStorageManager
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.ui.navigation.NavigatorActivity
import com.owncloud.android.ui.navigation.NavigatorScreen
import dagger.android.AndroidInjection
import javax.inject.Inject

class NotificationActionReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "NotificationActionReceiver"
        private const val NO_NOTIFICATION_ID = -1
        private const val INVALID_FILE_ID = -1L
        private const val INVALID_OFFLINE_OPERATION_ID = -1
        private const val INVALID_UPLOAD_ID = -1L
    }

    @Inject
    lateinit var preferences: AppPreferences

    @Inject
    lateinit var backgroundJobManager: BackgroundJobManager

    @Inject
    lateinit var storageManager: FileDataStorageManager

    @Inject
    lateinit var uploadsStorageManager: UploadsStorageManager

    @Inject
    lateinit var serverNotificationActionHandler: ServerNotificationActionHandler

    override fun onReceive(context: Context, intent: Intent) {
        val action = NotificationAction.entries.find { it.name == intent.action } ?: return

        AndroidInjection.inject(this, context)

        val notificationId = intent.getIntExtra(NotificationAction.EXTRA_NOTIFICATION_ID, NO_NOTIFICATION_ID)
        val dismissedNotification = dismissNotification(context, notificationId)

        when (action) {
            NotificationAction.LOCATE_FOLDER -> openDownloads(context)
            NotificationAction.DISABLE_MEDIA_FOLDER_DETECTION -> preferences.isShowMediaScanNotifications = false
            NotificationAction.CANCEL_FOLDER_DOWNLOAD -> backgroundJobManager.cancelFolderDownload()
            NotificationAction.CANCEL_FILE_DOWNLOAD -> cancelFileDownload(intent)
            NotificationAction.CANCEL_OFFLINE_OPERATION -> cancelOfflineOperation(context, intent)
            NotificationAction.PAUSE_UPLOAD, NotificationAction.CANCEL_UPLOAD -> stopUpload(intent, action)
            NotificationAction.RESOLVE_SYNC_CONFLICTS -> openUploadList(context)
            NotificationAction.ALLOW_ALL_FILES_ACCESS -> openAllFilesAccessSettings(context)
            NotificationAction.OPEN_APP_PERMISSIONS -> openAppInfo(context)
            NotificationAction.REMOVE_SERVER_NOTIFICATION, NotificationAction.EXECUTE_SERVER_NOTIFICATION_ACTION ->
                serverNotificationActionHandler.handle(intent, notificationId, dismissedNotification)
        }
    }

    private fun dismissNotification(context: Context, notificationId: Int): Notification? {
        if (notificationId == NO_NOTIFICATION_ID) return null

        val notificationManager = context.getSystemService(NotificationManager::class.java)
        val notification = notificationManager.activeNotifications.find { it.id == notificationId }?.notification
        notificationManager.cancel(notificationId)

        return notification
    }

    private fun cancelFileDownload(intent: Intent) {
        val accountName = intent.getStringExtra(NotificationAction.EXTRA_ACCOUNT_NAME)
        if (accountName.isNullOrEmpty()) return

        val fileId = intent.getLongExtra(NotificationAction.EXTRA_FILE_ID, INVALID_FILE_ID)
        if (fileId == INVALID_FILE_ID) return

        Log_OC.d(TAG, "cancelling download of file: $fileId")
        FileDownloadWorker.cancelOperation(accountName, fileId)
    }

    private fun cancelOfflineOperation(context: Context, intent: Intent) {
        val operationId =
            intent.getIntExtra(NotificationAction.EXTRA_OFFLINE_OPERATION_ID, INVALID_OFFLINE_OPERATION_ID)
        if (operationId == INVALID_OFFLINE_OPERATION_ID) return

        val operation = storageManager.offlineOperationDao.getById(operationId)
        storageManager.offlineOperationDao.deleteById(operationId)

        val folderPath = operation?.path?.takeIf { operation.type is OfflineOperationType.CreateFolder } ?: return
        val notificationManager = context.getSystemService(NotificationManager::class.java)

        storageManager.offlineOperationsRepository.deleteOperationsInsideFolder(folderPath)
            .forEach { notificationManager.cancel(it) }
    }

    private fun stopUpload(intent: Intent, action: NotificationAction) {
        val uploadId = intent.getLongExtra(NotificationAction.EXTRA_UPLOAD_ID, INVALID_UPLOAD_ID)
        if (uploadId == INVALID_UPLOAD_ID) return

        val accountName = intent.getStringExtra(NotificationAction.EXTRA_ACCOUNT_NAME)
        if (accountName.isNullOrEmpty()) return

        val remotePath = intent.getStringExtra(NotificationAction.EXTRA_REMOTE_PATH)
        if (remotePath.isNullOrEmpty()) return

        Log_OC.d(TAG, "upload: $remotePath action: $action")
        FileUploadWorker.cancelUpload(remotePath, accountName)

        if (action == NotificationAction.CANCEL_UPLOAD) {
            storageManager.getFileByPath(remotePath)?.let { storageManager.removeFile(it, true, false) }
            uploadsStorageManager.removeUpload(uploadId)
            return
        }

        FileUploadHelper.instance().updateUploadStatus(
            remotePath,
            accountName,
            UploadsStorageManager.UploadStatus.UPLOAD_CANCELLED
        )
    }

    private fun openUploadList(context: Context) {
        val intent = NavigatorActivity.intent(context, NavigatorScreen.UploadList)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        context.startActivity(intent)
    }

    private fun openAllFilesAccessSettings(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            openAppInfo(context)
            return
        }

        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
            .setData("package:${context.packageName}".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        context.startActivity(intent)
    }

    private fun openAppInfo(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        context.startActivity(intent)
    }

    private fun openDownloads(context: Context) {
        val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        context.startActivity(intent)
    }
}
