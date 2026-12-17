/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.notifications.action

import android.accounts.AuthenticatorException
import android.accounts.OperationCanceledException
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.nextcloud.client.account.User
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.client.di.ApplicationScope
import com.owncloud.android.lib.common.OwnCloudClientFactory
import com.owncloud.android.lib.common.OwnCloudClientManagerFactory
import com.owncloud.android.lib.common.operations.RemoteOperation
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.notifications.DeleteNotificationRemoteOperation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.apache.commons.httpclient.HttpMethod
import org.apache.commons.httpclient.HttpStatus
import org.apache.commons.httpclient.methods.DeleteMethod
import org.apache.commons.httpclient.methods.GetMethod
import org.apache.commons.httpclient.methods.PutMethod
import org.apache.commons.httpclient.methods.Utf8PostMethod
import java.io.IOException
import javax.inject.Inject

class ServerNotificationActionHandler @Inject constructor(
    private val context: Context,
    private val accountManager: UserAccountManager,
    private val notificationManager: NotificationManager,
    @param:ApplicationScope private val scope: CoroutineScope
) {

    companion object {
        private const val TAG = "ServerNotificationActionHandler"
    }

    fun handle(intent: Intent, notificationId: Int, dismissedNotification: Notification?) {
        val accountName = intent.getStringExtra(NotificationAction.EXTRA_ACCOUNT_NAME)
        val actionType = intent.getStringExtra(NotificationAction.EXTRA_SERVER_ACTION_TYPE)
        val actionLink = intent.getStringExtra(NotificationAction.EXTRA_SERVER_ACTION_LINK)

        scope.launch {
            val user = accountManager.getUser(accountName).orElse(null) ?: return@launch

            val succeeded = try {
                if (actionType.isNullOrEmpty() || actionLink.isNullOrEmpty()) {
                    deleteNotification(user, notificationId)
                } else {
                    executeAction(user, actionType, actionLink)
                }
            } catch (e: IOException) {
                Log_OC.e(TAG, "Error initializing client", e)
                return@launch
            } catch (e: OperationCanceledException) {
                Log_OC.e(TAG, "Error initializing client", e)
                return@launch
            } catch (e: AuthenticatorException) {
                Log_OC.e(TAG, "Error initializing client", e)
                return@launch
            }

            if (succeeded) {
                if (dismissedNotification == null) notificationManager.cancel(notificationId)
                return@launch
            }

            dismissedNotification?.let { notificationManager.notify(notificationId, it) }
        }
    }

    private fun deleteNotification(user: User, notificationId: Int): Boolean {
        val client = OwnCloudClientFactory.createNextcloudClient(user, context)

        return DeleteNotificationRemoteOperation(notificationId).execute(client).isSuccess
    }

    private fun executeAction(user: User, actionType: String, actionLink: String): Boolean {
        if (actionType == "WEB") {
            openInBrowser(actionLink)
            return true
        }

        val method: HttpMethod = when (actionType) {
            "GET" -> GetMethod(actionLink)
            "POST" -> Utf8PostMethod(actionLink)
            "DELETE" -> DeleteMethod(actionLink)
            "PUT" -> PutMethod(actionLink)
            else -> return false
        }
        method.setRequestHeader(RemoteOperation.OCS_API_HEADER, RemoteOperation.OCS_API_HEADER_VALUE)

        val client = OwnCloudClientManagerFactory.getDefaultSingleton().getClientFor(user.toOwnCloudAccount(), context)
        val status = try {
            client.executeMethod(method)
        } catch (e: IOException) {
            Log_OC.e(TAG, "Execution of notification action failed: $e")
            return false
        }

        return status == HttpStatus.SC_OK || status == HttpStatus.SC_ACCEPTED
    }

    private fun openInBrowser(link: String) {
        val intent = Intent(Intent.ACTION_VIEW, link.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        context.startActivity(intent)
    }
}
