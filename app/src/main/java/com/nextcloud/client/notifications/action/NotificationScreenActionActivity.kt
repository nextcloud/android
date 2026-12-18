/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.notifications.action

import android.app.Activity
import android.app.DownloadManager
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.core.net.toUri
import com.owncloud.android.ui.navigation.NavigatorActivity
import com.owncloud.android.ui.navigation.NavigatorScreen

/**
 * Opens the screen of a [NotificationScreenAction]. Android blocks activity starts from a broadcast receiver
 * triggered by a notification, so these actions launch this activity directly instead of
 * [NotificationActionReceiver].
 */
class NotificationScreenActionActivity : Activity() {

    companion object {
        private const val NO_NOTIFICATION_ID = -1
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openTargetScreen()

        finish()
    }

    private fun openTargetScreen() {
        val action = NotificationScreenAction.entries.find { it.name == intent.action } ?: return

        dismissNotification()

        val target = when (action) {
            NotificationScreenAction.LOCATE_FOLDER -> Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
            NotificationScreenAction.RESOLVE_SYNC_CONFLICTS -> uploadListIntent()
            NotificationScreenAction.ALLOW_ALL_FILES_ACCESS -> allFilesAccessSettingsIntent()
            NotificationScreenAction.OPEN_APP_PERMISSIONS -> appInfoIntent()
            NotificationScreenAction.OPEN_SERVER_NOTIFICATION_LINK -> serverNotificationLinkIntent() ?: return
        }

        startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun dismissNotification() {
        val notificationId = intent.getIntExtra(NotificationAction.EXTRA_NOTIFICATION_ID, NO_NOTIFICATION_ID)
        if (notificationId == NO_NOTIFICATION_ID) return

        getSystemService(NotificationManager::class.java).cancel(notificationId)
    }

    private fun uploadListIntent(): Intent =
        NavigatorActivity.intent(this, NavigatorScreen.UploadList).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)

    private fun allFilesAccessSettingsIntent(): Intent {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return appInfoIntent()

        return Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).setData("package:$packageName".toUri())
    }

    private fun appInfoIntent(): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.fromParts("package", packageName, null))

    private fun serverNotificationLinkIntent(): Intent? {
        val link = intent.getStringExtra(NotificationAction.EXTRA_SERVER_ACTION_LINK)
        if (link.isNullOrEmpty()) return null

        return Intent(Intent.ACTION_VIEW, link.toUri())
    }
}
