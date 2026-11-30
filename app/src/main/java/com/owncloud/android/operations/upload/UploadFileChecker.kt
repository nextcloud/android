/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.operations.upload

import com.nextcloud.client.device.PowerManagementService
import com.nextcloud.client.network.ConnectivityService
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.common.utils.Log_OC
import java.io.File

class UploadFileChecker(
    private val connectivityService: ConnectivityService,
    private val powerManagementService: PowerManagementService
) {
    companion object {
        private const val TAG = "UploadFileChecker"
    }

    fun checkConditions(
        remotePath: String,
        originalFile: File,
        wifiOnly: Boolean,
        chargingOnly: Boolean,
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

        if (!ignoringPowerSaveMode && powerManagementService.isAppRestrictedByPowerSaving) {
            Log_OC.d(TAG, "Upload delayed because device is in power save mode: $remotePath")
            return RemoteOperationResult(ResultCode.DELAYED_IN_POWER_SAVE_MODE)
        }

        if (chargingOnly && !powerManagementService.battery.isCharging) {
            Log_OC.d(TAG, "Upload delayed until the device is charging: $remotePath")
            return RemoteOperationResult(ResultCode.DELAYED_FOR_CHARGING)
        }

        if (wifiOnly && (!connectivity.isWifi || connectivity.isMetered)) {
            Log_OC.d(TAG, "Upload delayed until WiFi is available: $remotePath")
            return RemoteOperationResult(ResultCode.DELAYED_FOR_WIFI)
        }

        return null
    }
}
