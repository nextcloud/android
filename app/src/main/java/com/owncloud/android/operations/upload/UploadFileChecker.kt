/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.operations.upload

import android.content.Context
import com.nextcloud.client.account.User
import com.nextcloud.client.device.PowerManagementService
import com.nextcloud.client.network.ConnectivityService
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.files.ExistenceCheckRemoteOperation
import com.owncloud.android.operations.CreateFolderOperation
import java.io.File

class UploadFileChecker(
    private val connectivityService: ConnectivityService,
    private val powerManagementService: PowerManagementService,
    private val user: User,
    private val context: Context,
    private val uploadFileResolver: UploadFileResolver
) {
    companion object {
        private const val TAG = "UploadFileChecker"
        private const val EXTENSION_SEPARATOR = '.'
        private const val FIRST_COPY_NUMBER = 2
        private const val MAX_COPY_NUMBER = 100

        @JvmStatic
        fun findAvailableRemotePath(
            client: OwnCloudClient,
            remotePath: String,
            fileNames: List<String>?,
            encrypted: Boolean
        ): String? {
            val nameStart = remotePath.lastIndexOf(OCFile.PATH_SEPARATOR) + 1
            val extensionStart = remotePath.lastIndexOf(EXTENSION_SEPARATOR).takeIf { it > nameStart }
                ?: remotePath.length
            val basePath = remotePath.substring(0, extensionStart)
            val extension = remotePath.substring(extensionStart)
            val candidates = (FIRST_COPY_NUMBER..MAX_COPY_NUMBER).asSequence().map { "$basePath ($it)$extension" }

            return findFirstAvailablePath(client, candidates, fileNames, encrypted)
        }

        fun findFirstAvailablePath(
            client: OwnCloudClient,
            candidates: Sequence<String>,
            fileNames: List<String>?,
            encrypted: Boolean
        ): String? {
            for (candidate in candidates) {
                when (checkFileExistence(client, candidate, fileNames, encrypted)) {
                    RemoteFileExistence.DOES_NOT_EXIST -> return candidate

                    // A failed check may hide an existing file, so stop instead of risking an overwrite
                    RemoteFileExistence.UNAUTHORIZED, RemoteFileExistence.CHECK_FAILED -> return null

                    // The name is taken, try the next one
                    RemoteFileExistence.EXISTS -> Unit
                }
            }

            Log_OC.e(TAG, "every candidate remote path is taken")

            return null
        }

        @JvmStatic
        fun checkFileExistence(
            client: OwnCloudClient,
            remotePath: String,
            fileNames: List<String>?,
            encrypted: Boolean
        ): RemoteFileExistence {
            if (!encrypted) {
                val result = ExistenceCheckRemoteOperation(remotePath, false).execute(client)

                return RemoteFileExistence.fromExistenceCheck(result)
            }

            val fileName = File(remotePath).name
            val exists = fileNames.orEmpty().any { it.equals(fileName, ignoreCase = true) }

            return if (exists) RemoteFileExistence.EXISTS else RemoteFileExistence.DOES_NOT_EXIST
        }
    }

    fun checkConditions(
        remotePath: String,
        originalFile: File,
        wifiOnly: Boolean,
        pluggedInOnly: Boolean,
        ignoringPowerSaveMode: Boolean
    ): RemoteOperationResult<Any>? {
        Log_OC.d(TAG, "checking conditions")

        val connectivity = connectivityService.connectivity
        if (!connectivity.isConnected || connectivityService.isInternetWalled()) {
            return RemoteOperationResult(ResultCode.NO_NETWORK_CONNECTION)
        }

        if (!originalFile.exists()) {
            Log_OC.d(TAG, "${originalFile.path} does not exist anymore")
            return RemoteOperationResult(ResultCode.LOCAL_FILE_NOT_FOUND)
        }

        if (!pluggedInOnly && !ignoringPowerSaveMode && powerManagementService.isAppRestrictedByPowerSaving) {
            Log_OC.d(TAG, "Upload delayed because device is in power save mode: $remotePath")
            return RemoteOperationResult(ResultCode.DELAYED_IN_POWER_SAVE_MODE)
        }

        if (pluggedInOnly && !powerManagementService.battery.isPluggedIn) {
            Log_OC.d(TAG, "Upload delayed until the device is plugged in: $remotePath")
            return RemoteOperationResult(ResultCode.DELAYED_FOR_CHARGING)
        }

        if (wifiOnly && (!connectivity.isWifi || connectivity.isMetered)) {
            Log_OC.d(TAG, "Upload delayed until WiFi is available: $remotePath")
            return RemoteOperationResult(ResultCode.DELAYED_FOR_WIFI)
        }

        return null
    }

    fun ensureFolderExists(
        client: OwnCloudClient,
        storageManager: FileDataStorageManager,
        folderPath: String,
        createIfMissing: Boolean
    ): RemoteOperationResult<*> {
        val remoteResult = ensureRemoteFolderExists(client, storageManager, folderPath, createIfMissing)
        if (!remoteResult.isSuccess) {
            return remoteResult
        }

        val localFolder = storageManager.getFileByPath(folderPath) ?: uploadFileResolver.createLocalFolder(folderPath)
        val code = if (localFolder != null) ResultCode.OK else ResultCode.CANNOT_CREATE_FILE

        return RemoteOperationResult<Any>(code)
    }

    private fun ensureRemoteFolderExists(
        client: OwnCloudClient,
        storageManager: FileDataStorageManager,
        folderPath: String,
        createIfMissing: Boolean
    ): RemoteOperationResult<*> {
        val existenceResult = ExistenceCheckRemoteOperation(folderPath, false).execute(client)
        val existence = RemoteFileExistence.fromExistenceCheck(existenceResult)

        if (existence == RemoteFileExistence.UNAUTHORIZED) {
            return RemoteOperationResult<Any>(ResultCode.UNAUTHORIZED)
        }

        if (existence != RemoteFileExistence.DOES_NOT_EXIST || !createIfMissing) {
            return existenceResult
        }

        return CreateFolderOperation(folderPath, user, context, storageManager).execute(client)
    }
}
