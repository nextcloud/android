/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.ui.fragment

import com.nextcloud.client.account.User
import com.nextcloud.utils.SnackbarUtil
import com.owncloud.android.R
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.e2ee.ToggleEncryptionRemoteOperation
import com.owncloud.android.ui.dialog.setupEncryption.EncryptionKeyGenerator
import com.owncloud.android.ui.events.EncryptionEvent
import com.owncloud.android.utils.EncryptionUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.apache.commons.httpclient.HttpStatus
import java.util.concurrent.ConcurrentHashMap

class FolderEncryption(private val fragment: OCFileListFragment) {

    companion object {
        private const val TAG = "FolderEncryption"
    }

    private val pendingToggles = ConcurrentHashMap<String, Job>()

    suspend fun awaitPendingToggle(folder: OCFile) {
        val remoteId = folder.remoteId ?: return

        pendingToggles[remoteId]?.join()
    }

    suspend fun toggle(event: EncryptionEvent): Boolean = withContext(Dispatchers.IO) {
        val localId = event.localId
        val remoteId = event.remoteId
        val remotePath = event.remotePath
        val shouldBeEncrypted = event.shouldBeEncrypted
        pendingToggles[remoteId] = coroutineContext.job

        try {
            val storageManager = fragment.requireContainerActivity().storageManager
            val folder = storageManager.getFileByRemoteId(remoteId) ?: run {
                Log_OC.e(TAG, "folder is null, cannot encrypt")
                return@withContext false
            }

            val user = fragment.accountManager.user
            val provider = fragment.arbitraryDataProvider
            val certificate = provider.getValue(user, EncryptionUtils.CERTIFICATE)
            val privateKey = provider.getValue(user, EncryptionUtils.PRIVATE_KEY)
            val client = fragment.clientRepository.getOwncloudClient() ?: run {
                Log_OC.e(TAG, "client is not available, cannot toggle encryption of $remotePath")
                return@withContext false
            }

            val result = ToggleEncryptionRemoteOperation(localId, remotePath, shouldBeEncrypted)
                .execute(client)

            return@withContext when {
                result.isSuccess -> onToggleSuccess(
                    remoteId,
                    shouldBeEncrypted,
                    folder,
                    client,
                    user,
                    certificate,
                    privateKey,
                    storageManager
                )

                result.httpCode == HttpStatus.SC_FORBIDDEN -> {
                    showSnackbar(
                        R.string.end_to_end_encryption_folder_not_empty
                    )
                    false
                }

                else -> {
                    showSnackbar(R.string.common_error_unknown)
                    false
                }
            }
        } catch (t: Throwable) {
            Log_OC.e(TAG, "error encrypting folder", t)
            false
        } finally {
            pendingToggles.remove(remoteId)
        }
    }

    suspend fun onToggleSuccess(
        remoteId: String,
        shouldBeEncrypted: Boolean,
        folder: OCFile,
        client: OwnCloudClient,
        user: User,
        certificate: String,
        privateKey: String,
        storageManager: FileDataStorageManager
    ): Boolean {
        val result = EncryptionKeyGenerator(fragment.requireContext(), user)
            .uploadEncryptedFolderMetadata(
                folder,
                client,
                certificate,
                privateKey,
                storageManager,
                fragment.arbitraryDataProvider
            )

        withContext(Dispatchers.Main) {
            fragment.adapter?.run {
                if (getFileByRemoteId(remoteId) == null) {
                    insertFile(storageManager.getFileByRemoteId(remoteId))
                }

                updateFileEncryptionById(remoteId, shouldBeEncrypted)
            }
        }

        return result
    }

    private suspend fun showSnackbar(messageResId: Int) = withContext(Dispatchers.Main) {
        SnackbarUtil.show(fragment, messageResId)
    }
}
