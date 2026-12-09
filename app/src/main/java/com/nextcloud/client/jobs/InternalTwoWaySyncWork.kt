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
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.client.device.PowerManagementService
import com.nextcloud.client.network.ConnectivityService
import com.nextcloud.client.preferences.AppPreferences
import com.owncloud.android.MainApp
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.operations.RemoteOperationResult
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

    @Volatile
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

        for (user in userAccountManager.allUsers) {
            val fileDataStorageManager = FileDataStorageManager(user, context.contentResolver)

            for (folder in fileDataStorageManager.getInternalTwoWaySyncFolders(user)) {
                val folderOperation =
                    SynchronizeFolderOperation(context, folder.remotePath, user, fileDataStorageManager, false, true)
                operation = folderOperation

                if (isStopped) {
                    Log_OC.d(TAG, "Worker was stopped!")
                    return Result.failure()
                }

                val operationResult = syncFolder(folder, folderOperation)
                if (!operationResult.isSuccess) {
                    result = false
                }

                saveSyncResult(folder.remotePath, operationResult.code, fileDataStorageManager)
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

    override fun onStopped() {
        Log_OC.d(TAG, "OnStopped of worker called!")
        operation?.cancel()
        super.onStopped()
    }

    private fun syncFolder(folder: OCFile, folderOperation: SynchronizeFolderOperation): RemoteOperationResult<*> {
        if (!hasEnoughFreeSpace(folder)) {
            Log_OC.d(TAG, "Folder ${folder.remotePath}: not enough space left!")
            return RemoteOperationResult<Any>(ResultCode.LOCAL_STORAGE_FULL)
        }

        Log_OC.d(TAG, "Folder ${folder.remotePath}: started!")
        val operationResult = folderOperation.execute(context)
        if (operationResult.isSuccess) {
            Log_OC.d(TAG, "Folder ${folder.remotePath}: finished!")
        } else {
            Log_OC.d(TAG, "Folder ${folder.remotePath} failed!")
        }

        return operationResult
    }

    private fun saveSyncResult(remotePath: String, code: ResultCode, fileDataStorageManager: FileDataStorageManager) {
        val folder = fileDataStorageManager.getFileByPath(remotePath) ?: return
        folder.internalFolderSyncResult = code.toString()
        folder.internalFolderSyncTimestamp = System.currentTimeMillis()

        fileDataStorageManager.saveFile(folder)
    }

    private fun hasEnoughFreeSpace(folder: OCFile): Boolean {
        val appDownloadFolder = MainApp.getStoragePath()?.let(::File) ?: return true
        if (!appDownloadFolder.exists()) return true

        return try {
            val freeBytesOnStorageVolume = appDownloadFolder.freeSpace
            val folderBytesOnServer = folder.fileLength
            val folderBytesOnDevice = folder.storagePath?.let { FileStorageUtils.getFolderSize(File(it)) } ?: 0L
            val bytesLeftToDownload = folderBytesOnServer - folderBytesOnDevice

            freeBytesOnStorageVolume >= bytesLeftToDownload
        } catch (e: SecurityException) {
            Log_OC.e(TAG, "Free space check failed for ${folder.remotePath}", e)
            true
        }
    }

    companion object {
        const val TAG = "InternalTwoWaySyncWork"
    }
}
