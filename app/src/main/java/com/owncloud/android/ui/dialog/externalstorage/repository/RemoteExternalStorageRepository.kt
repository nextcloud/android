/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.ui.dialog.externalstorage.repository

import com.nextcloud.android.lib.resources.externalstorage.ExternalStorageAuthMountRemoteOperation
import com.nextcloud.android.lib.resources.externalstorage.ExternalStorageListMountsRemoteOperation
import com.nextcloud.android.lib.resources.externalstorage.model.ExternalStorageCredentials
import com.nextcloud.android.lib.resources.externalstorage.model.StorageStatus
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.common.NextcloudClient
import com.nextcloud.repository.ClientRepository
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.status.NextcloudVersion
import com.owncloud.android.ui.dialog.externalstorage.model.ExternalStorageAuthResult
import com.owncloud.android.ui.dialog.externalstorage.model.ExternalStorageMountsResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import java.net.HttpURLConnection
import javax.inject.Inject

class RemoteExternalStorageRepository @Inject constructor(
    private val clientRepository: ClientRepository,
    private val accountManager: UserAccountManager
) : ExternalStorageRepository {

    override suspend fun fetchMounts(): ExternalStorageMountsResult {
        val client = clientRepository.getNextcloudClient() ?: return ExternalStorageMountsResult.Failure
        val result = withContext(Dispatchers.IO) { ExternalStorageListMountsRemoteOperation().execute(client) }
        if (!result.isSuccess) {
            Log_OC.e(TAG, "Could not fetch external storage mounts")
            return ExternalStorageMountsResult.Failure
        }
        return ExternalStorageMountsResult.Success(result.resultData.orEmpty())
    }

    override suspend fun authenticateMount(
        mountId: Long,
        credentials: ExternalStorageCredentials,
        nextcloudPassword: String?
    ): ExternalStorageAuthResult {
        val client = clientRepository.getNextcloudClient() ?: return ExternalStorageAuthResult.Failure
        val authClient = if (nextcloudPassword == null) {
            client
        } else {
            client.withLoginPassword(nextcloudPassword) ?: return ExternalStorageAuthResult.Failure
        }
        val result = withContext(Dispatchers.IO) {
            ExternalStorageAuthMountRemoteOperation(mountId, credentials).execute(authClient)
        }
        return when {
            result.isPasswordConfirmationRequired() -> ExternalStorageAuthResult.PasswordConfirmationRequired

            !result.isSuccess -> ExternalStorageAuthResult.Failure

            result.resultData?.status == StorageStatus.Success -> {
                // The server keeps reporting the storage as missing for the rest of any session that saw it
                // unavailable, so the folder can only be listed from a new session
                clientRepository.startNewOwncloudSession()
                ExternalStorageAuthResult.Success
            }

            else -> ExternalStorageAuthResult.InvalidCredentials
        }
    }

    // The server confirms the password by checking the Basic auth header, which must carry the login password
    // instead of the app password
    private fun NextcloudClient.withLoginPassword(password: String): NextcloudClient? {
        val loginName = UserAccountManager.getUsername(accountManager.user) ?: return null
        return NextcloudClient(baseUri, userId, Credentials.basic(loginName, password), client, context)
    }

    // Servers before 34 don't flag password confirmation failures, so any 403 is assumed to be one
    private fun RemoteOperationResult<*>.isPasswordConfirmationRequired(): Boolean {
        if (code == ResultCode.PASSWORD_CONFIRMATION_REQUIRED) return true
        val serverFlagsIt = accountManager.user.server.version.isNewerOrEqual(NextcloudVersion.nextcloud_34)
        return !serverFlagsIt && httpCode == HttpURLConnection.HTTP_FORBIDDEN
    }

    companion object {
        private const val TAG = "ExternalStorageRepository"
    }
}
