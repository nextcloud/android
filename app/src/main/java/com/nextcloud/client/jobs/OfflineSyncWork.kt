/*
 * Nextcloud Android client application
 *
 * @author Mario Danic
 * @author Chris Narkiewicz
 * Copyright (C) 2018 Mario Danic
 * Copyright (C) 2020 Chris Narkiewicz <hello@ezaquarii.com>
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.nextcloud.client.jobs

import android.content.ContentResolver
import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.nextcloud.client.account.User
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.client.device.PowerManagementService
import com.nextcloud.client.network.ConnectivityService
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.files.CheckEtagRemoteOperation
import com.owncloud.android.operations.SynchronizeFileOperation
import com.owncloud.android.utils.FileStorageUtils
import java.io.File

class OfflineSyncWork(
    private val context: Context,
    params: WorkerParameters,
    private val contentResolver: ContentResolver,
    private val userAccountManager: UserAccountManager,
    private val connectivityService: ConnectivityService,
    private val powerManagementService: PowerManagementService
) : Worker(context, params) {

    companion object {
        const val TAG = "OfflineSyncJob"

        internal fun resolveFolderRemotePath(folderAbsolutePath: String, downloadFolder: String): String =
            folderAbsolutePath.removePrefix(downloadFolder) + OCFile.PATH_SEPARATOR

        internal fun extractUpdatedEtag(data: List<Any?>?): String? = data?.firstOrNull() as? String
    }

    override fun doWork(): Result {
        if (!powerManagementService.isPowerSavingEnabled) {
            val users = userAccountManager.allUsers
            for (user in users) {
                val storageManager = FileDataStorageManager(user, contentResolver)
                val rootStoragePath = storageManager.rootFolder.storagePath
                    ?: FileStorageUtils.getSavePath(user.accountName)
                if (rootStoragePath.isEmpty()) {
                    continue
                }
                recursive(File(rootStoragePath), storageManager, user)
            }
        }
        return Result.success()
    }

    private fun recursive(folder: File, storageManager: FileDataStorageManager, user: User) {
        val downloadFolder = FileStorageUtils.getSavePath(user.accountName)
        val folderName = resolveFolderRemotePath(folder.absolutePath, downloadFolder)
        Log_OC.d(TAG, "$folderName: enter")
        // exit
        if (folder.listFiles() == null) {
            return
        }

        val updatedEtag = checkETagChanged(folderName, storageManager, user) ?: return

        // iterate over downloaded files
        val files = folder.listFiles { obj: File -> obj.isFile }
        if (files != null) {
            for (file in files) {
                val ocFile = storageManager.getFileByLocalPath(file.path)
                val remotePath = ocFile?.remotePath
                if (remotePath == null) {
                    Log_OC.w(TAG, "remote path is null can't sync")
                    continue
                }

                val synchronizeFileOperation = SynchronizeFileOperation(
                    remotePath,
                    user,
                    true,
                    context,
                    storageManager,
                    false,
                    false
                )
                synchronizeFileOperation.execute(context)
            }
        }
        // recursive into folder
        val subfolders = folder.listFiles { obj: File -> obj.isDirectory }
        if (subfolders != null) {
            for (subfolder in subfolders) {
                recursive(subfolder, storageManager, user)
            }
        }
        // update eTag
        try {
            val ocFolder = storageManager.getFileByEncryptedRemotePath(folderName) ?: return
            ocFolder.etagOnServer = updatedEtag
            storageManager.saveFile(ocFolder)
        } catch (e: Exception) {
            Log_OC.e(TAG, "Failed to update etag on " + folder.absolutePath, e)
        }
    }

    /**
     * @return new eTag if changed, `null` otherwise
     */
    private fun checkETagChanged(folderName: String, storageManager: FileDataStorageManager, user: User): String? {
        val folder = storageManager.getFileByEncryptedRemotePath(folderName) ?: return null

        Log_OC.d(TAG, "$folderName: current eTag: ${folder.etag}")

        // check for etag change, if false, skip
        val operation = CheckEtagRemoteOperation(folder.remotePath, folder.etagOnServer)
        val result = operation.execute(user, context)

        return when (result.code) {
            ResultCode.ETAG_UNCHANGED -> {
                Log_OC.d(TAG, "$folderName: eTag unchanged")
                null
            }

            ResultCode.FILE_NOT_FOUND -> {
                val removalResult = storageManager.removeFolder(folder, true, true)
                if (!removalResult) {
                    Log_OC.e(TAG, "removal of " + folder.storagePath + " failed: file not found")
                }
                null
            }

            ResultCode.ETAG_CHANGED -> {
                Log_OC.d(TAG, "$folderName: eTag changed")
                extractUpdatedEtag(result?.data)
            }

            else -> if (connectivityService.isInternetWalled()) {
                Log_OC.d(TAG, "No connectivity, skipping sync")
                null
            } else {
                Log_OC.d(TAG, "$folderName: eTag check failed with ${result.code}, skipping sync")
                extractUpdatedEtag(result?.data)
            }
        }
    }
}
