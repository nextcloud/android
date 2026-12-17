/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.notifications.action

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.android.AndroidInjection
import javax.inject.Inject

class NotificationActionReceiver : BroadcastReceiver() {

    companion object {
        private const val NO_NOTIFICATION_ID = -1
    }

    @Inject
    lateinit var dependencies: NotificationActionDependencies

    override fun onReceive(context: Context, intent: Intent) {
        val action = NotificationAction.entries.find { it.name == intent.action } ?: return

        AndroidInjection.inject(this, context)

        val notificationId = intent.getIntExtra(NotificationAction.EXTRA_NOTIFICATION_ID, NO_NOTIFICATION_ID)
        if (notificationId != NO_NOTIFICATION_ID) {
            context.getSystemService(NotificationManager::class.java).cancel(notificationId)
        }

        action.onReceive(context, dependencies)
    }
}
