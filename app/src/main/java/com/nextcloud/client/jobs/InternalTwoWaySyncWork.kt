/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2024 Tobias Kaminsky <tobias.kaminsky@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.jobs

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.nextcloud.client.account.User
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.client.device.PowerManagementService
import com.nextcloud.client.network.ConnectivityService
import com.nextcloud.client.preferences.AppPreferences
import com.owncloud.android.MainApp
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.operations.SynchronizeFolderOperation
import com.owncloud.android.utils.FileStorageUtils
import java.io.File

@Suppress("Detekt.NestedBlockDepth")
class InternalTwoWaySyncWork(
    private val context: Context,
    params: WorkerParameters,
    private val userAccountManager: UserAccountManager,
    private val powerManagementService: PowerManagementService,
    private val connectivityService: ConnectivityService,
    private val appPreferences: AppPreferences
) : Worker(context, params) {
    private var shouldRun = true
    private var operation: SynchronizeFolderOperation? = null

    override fun doWork(): Result {
        Log_OC.d(TAG, "Worker started!")

        var result = true

        @Suppress("ComplexCondition")
        if (!appPreferences.isTwoWaySyncEnabled ||
            powerManagementService.isPowerSavingEnabled ||
            !connectivityService.isConnected ||
            connectivityService.isInternetWalled() ||
            !connectivityService.connectivity.isWifi
        ) {
            Log_OC.d(TAG, "Not starting due to constraints!")
            return Result.success()
        }

        val users = userAccountManager.allUsers

        for (user in users) {
            val fileDataStorageManager = FileDataStorageManager(user, context.contentResolver)
            val folders = fileDataStorageManager.getInternalTwoWaySyncFolders(user)

            for (folder in folders) {
                if (!shouldRun) {
                    Log_OC.d(TAG, "Worker was stopped!")
                    return Result.failure()
                }

                if (!syncFolder(folder, user, fileDataStorageManager)) {
                    result = false
                }
            }
        }

        return if (result) {
            Log_OC.d(TAG, "Worker finished with success!")
            Result.success()
        } else {
            Log_OC.d(TAG, "Worker finished with failure!")
            Result.failure()
        }
    }

    private fun syncFolder(folder: OCFile, user: User, fileDataStorageManager: FileDataStorageManager): Boolean {
        if (!hasEnoughFreeSpace(folder, user)) {
            Log_OC.d(TAG, "Folder ${folder.remotePath}: not enough space left!")
            folder.apply {
                internalFolderSyncResult = ResultCode.LOCAL_STORAGE_FULL.toString()
                internalFolderSyncTimestamp = System.currentTimeMillis()
            }
            fileDataStorageManager.saveFile(folder)
            return false
        }

        Log_OC.d(TAG, "Folder ${folder.remotePath}: started!")
        operation =
            SynchronizeFolderOperation(
                context,
                folder.remotePath,
                user,
                fileDataStorageManager,
                false,
                true
            )
        val operationResult = operation?.execute(context)
        val isSuccess = operationResult?.isSuccess == true

        if (isSuccess) {
            Log_OC.d(TAG, "Folder ${folder.remotePath}: finished!")
        } else {
            Log_OC.d(TAG, "Folder ${folder.remotePath} failed!")
        }

        folder.apply {
            operationResult?.let {
                internalFolderSyncResult = it.code.toString()
            }

            internalFolderSyncTimestamp = System.currentTimeMillis()
        }

        fileDataStorageManager.saveFile(folder)
        return isSuccess
    }

    override fun onStopped() {
        Log_OC.d(TAG, "OnStopped of worker called!")
        operation?.cancel()
        shouldRun = false
        super.onStopped()
    }

    private fun hasEnoughFreeSpace(folder: OCFile, user: User): Boolean {
        val localFolder = resolveLocalFolder(folder, user.accountName)
        val probeFile = if (localFolder.exists()) localFolder else File(MainApp.getStoragePath())
        if (!probeFile.exists()) return true

        return try {
            val freeSpaceLeft = probeFile.freeSpace
            val localFolderSize = if (localFolder.exists()) FileStorageUtils.getFolderSize(localFolder) else 0L
            val remoteFolderSize = folder.fileLength

            isFreeSpaceSufficient(freeSpaceLeft, remoteFolderSize, localFolderSize)
        } catch (e: Exception) {
            Log_OC.d(TAG, "Error caught at hasEnoughFreeSpace: $e")
            true
        }
    }

    companion object {
        const val TAG = "InternalTwoWaySyncWork"

        internal fun resolveLocalFolder(folder: OCFile, accountName: String): File {
            val storagePath = folder.storagePath
            return if (!storagePath.isNullOrEmpty()) {
                File(storagePath)
            } else {
                File(FileStorageUtils.getDefaultSavePathFor(accountName, folder))
            }
        }

        internal fun isFreeSpaceSufficient(
            freeSpaceLeft: Long,
            remoteFolderSize: Long,
            localFolderSize: Long
        ): Boolean = freeSpaceLeft >= (remoteFolderSize - localFolderSize)
    }
}
