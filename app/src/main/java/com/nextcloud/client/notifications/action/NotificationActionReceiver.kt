/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.notifications.action

import android.app.DownloadManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.nextcloud.client.jobs.BackgroundJobManager
import com.nextcloud.client.preferences.AppPreferences
import dagger.android.AndroidInjection
import javax.inject.Inject

class NotificationActionReceiver : BroadcastReceiver() {

    companion object {
        private const val NO_NOTIFICATION_ID = -1
    }

    @Inject
    lateinit var preferences: AppPreferences

    @Inject
    lateinit var backgroundJobManager: BackgroundJobManager

    override fun onReceive(context: Context, intent: Intent) {
        val action = NotificationAction.entries.find { it.name == intent.action } ?: return

        AndroidInjection.inject(this, context)
        cancelNotification(context, intent)

        when (action) {
            NotificationAction.LOCATE_FOLDER -> openDownloads(context)
            NotificationAction.DISABLE_MEDIA_FOLDER_DETECTION -> preferences.isShowMediaScanNotifications = false
            NotificationAction.CANCEL_FOLDER_DOWNLOAD -> backgroundJobManager.cancelFolderDownload()
        }
    }

    private fun cancelNotification(context: Context, intent: Intent) {
        val notificationId = intent.getIntExtra(NotificationAction.EXTRA_NOTIFICATION_ID, NO_NOTIFICATION_ID)
        if (notificationId == NO_NOTIFICATION_ID) return

        context.getSystemService(NotificationManager::class.java).cancel(notificationId)
    }

    private fun openDownloads(context: Context) {
        val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        context.startActivity(intent)
    }
}
