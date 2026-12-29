/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.operations

import androidx.lifecycle.lifecycleScope
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.files.CheckEtagRemoteOperation
import com.owncloud.android.ui.activity.FileDisplayActivity
import com.owncloud.android.ui.fragment.OCFileListFragment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class FolderRefreshScheduler(private val activity: FileDisplayActivity) {
    companion object {
        private val ETAG_POLL_INTERVAL = 10.seconds
        private val MAX_ETAG_POLL_INTERVAL = 5.minutes
        private const val TAG = "FolderRefreshScheduler"
    }

    private var job: Job? = null
    private var pollInterval = ETAG_POLL_INTERVAL

    fun start() {
        stop()

        job = activity.lifecycleScope.launch {
            while (isActive) {
                delay(pollInterval)
                checkAndRefreshIfETagChanged()
            }
        }

        Log_OC.d(TAG, "eTag polling started interval $pollInterval")
    }

    fun onFolderSyncFinished(result: RemoteOperationResult<*>) {
        Log_OC.d(TAG, "folder sync finished: ${result.code}")

        updatePollInterval(isServerReachable = result.isSuccess)
    }

    private fun updatePollInterval(isServerReachable: Boolean) {
        val previousInterval = pollInterval
        pollInterval = if (isServerReachable) {
            ETAG_POLL_INTERVAL
        } else {
            (pollInterval * 2).coerceAtMost(MAX_ETAG_POLL_INTERVAL)
        }

        if (pollInterval == previousInterval) return

        Log_OC.d(TAG, "eTag poll interval $previousInterval → $pollInterval")

        // needed to take immediate reaction
        if (job != null && pollInterval < previousInterval) {
            start()
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        Log_OC.d(TAG, "eTag polling stopped")
    }

    private suspend fun checkAndRefreshIfETagChanged() {
        if (activity.isFinishing || activity.isSearchOpen()) {
            Log_OC.w(TAG, "activity is finished or search is opened")
            return
        }

        val fragment = (activity.leftFragment)
        if (fragment !is OCFileListFragment) {
            Log_OC.w(TAG, "OCFileListFragment not active")
            return
        }

        val currentUser = activity.user.orElse(null)
        if (currentUser == null) {
            Log_OC.w(TAG, "current user is null")
            return
        }

        val currentDir =
            activity.getCurrentDir() ?: activity.storageManager.getFileByDecryptedRemotePath(OCFile.ROOT_PATH)
        if (currentDir == null) {
            Log_OC.w(TAG, "current directory is null")
            return
        }

        if (activity.isSyncingFolder(currentDir)) {
            Log_OC.d(TAG, "eTag poll → sync of '${currentDir.remotePath}' still running, skipped")
            return
        }

        val localEtag = currentDir.etag ?: ""

        Log_OC.d(TAG, "eTag poll → checking '${currentDir.remotePath}' (local eTag='$localEtag')")

        val result = withContext(Dispatchers.IO) {
            try {
                CheckEtagRemoteOperation(currentDir.remotePath, localEtag).execute(currentUser, activity)
            } catch (e: Exception) {
                Log_OC.e(TAG, e.message)
                null
            }
        } ?: return

        handleEtagResult(result.code, currentDir)
    }

    private fun handleEtagResult(code: RemoteOperationResult.ResultCode, currentDir: OCFile) {
        when (code) {
            RemoteOperationResult.ResultCode.ETAG_CHANGED -> {
                Log_OC.i(TAG, "eTag poll → eTag changed for '${currentDir.remotePath}', triggering sync")
                activity.refreshFolderSilently(currentDir)
            }

            RemoteOperationResult.ResultCode.ETAG_UNCHANGED -> {
                Log_OC.d(TAG, "eTag poll → no change for '${currentDir.remotePath}'")
                updatePollInterval(isServerReachable = true)
            }

            RemoteOperationResult.ResultCode.FILE_NOT_FOUND -> {
                Log_OC.w(TAG, "eTag poll → directory not found on server")
                activity.refreshFolderSilently(currentDir)
            }

            else -> {
                Log_OC.w(TAG, "eTag poll → unexpected result code: $code")
            }
        }
    }
}
