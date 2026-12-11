/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.operations.externalstorage

import com.nextcloud.utils.ResultParser.list
import com.nextcloud.utils.extensions.webDavParentPath
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.network.WebdavEntry
import com.owncloud.android.lib.common.operations.OperationCancelledException
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.files.ReadFileRemoteOperation
import com.owncloud.android.lib.resources.files.model.RemoteFile
import java.util.concurrent.atomic.AtomicBoolean

class ExternalStorageChecker(private val cancellationRequested: AtomicBoolean) {
    companion object {
        private const val TAG = "ExternalStorageChecker"
    }

    /**
     * The server answers 404 both for a deleted folder and for any folder below an external storage it can't mount,
     * so the closest ancestor that exists tells the two apart. Runs network requests: call it off the main thread.
     *
     * Returns the result the refresh of [folder] stops with, or null when this result applies as it is.
     */
    fun checkFailureIfNecessaryReadParentFolder(
        result: RemoteOperationResult<*>,
        client: OwnCloudClient,
        folder: OCFile
    ): RemoteOperationResult<Any>? {
        if (folder.mountType != WebdavEntry.MountType.EXTERNAL) return null
        if (result.isSuccess) return failureIfUnavailableExternalStorage(result, folder)
        if (result.code != ResultCode.FILE_NOT_FOUND) return null

        var path = folder.remotePath
        var ancestorResult: RemoteOperationResult<Any>
        do {
            if (cancellationRequested.get()) return RemoteOperationResult(OperationCancelledException())
            path = path.webDavParentPath()
            ancestorResult = ReadFileRemoteOperation(path).execute(client)
        } while (ancestorResult.code == ResultCode.FILE_NOT_FOUND && path != OCFile.ROOT_PATH)

        if (ancestorResult.code == ResultCode.FILE_NOT_FOUND) return null

        // Without a reachable ancestor the folder is kept, as removing it would also delete its downloaded files
        if (!ancestorResult.isSuccess) return ancestorResult

        return failureIfUnavailableExternalStorage(ancestorResult, folder)
    }

    /**
     * The server serves an external storage it can't mount (e.g. user provided credentials are missing) as an empty
     * folder with no file id and an empty eTag.
     */
    private fun RemoteFile.isUnavailableExternalStorage(): Boolean =
        mountType == WebdavEntry.MountType.EXTERNAL && etag.isNullOrEmpty() && localId <= 0

    private fun failureIfUnavailableExternalStorage(
        result: RemoteOperationResult<*>,
        folder: OCFile
    ): RemoteOperationResult<Any>? {
        if (result.list<RemoteFile>().firstOrNull()?.isUnavailableExternalStorage() != true) return null
        Log_OC.i(TAG, "Folder ${folder.remotePath} is in an external storage the user isn't authenticated for")

        return RemoteOperationResult(ResultCode.FILE_NOT_FOUND)
    }
}
