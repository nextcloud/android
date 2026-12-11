/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.ui.dialog.externalstorage.extensions

import com.nextcloud.android.lib.resources.externalstorage.model.AuthMechanism
import com.nextcloud.android.lib.resources.externalstorage.model.ExternalStorageMount
import com.nextcloud.utils.ResultParser.list
import com.nextcloud.utils.extensions.isUnavailableExternalStorage
import com.nextcloud.utils.extensions.webDavParentPath
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.network.WebdavEntry
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.resources.files.ReadFileRemoteOperation
import com.owncloud.android.lib.resources.files.model.RemoteFile

private val USER_PROVIDED_AUTH_MECHANISMS = setOf(AuthMechanism.PasswordUserProvided, AuthMechanism.PasswordGlobalUser)

fun ExternalStorageMount.remotePath(): String {
    val segments = listOf(path.trim(OCFile.PATH_SEPARATOR[0]), name).filter { it.isNotEmpty() }
    return segments.joinToString(OCFile.PATH_SEPARATOR, OCFile.PATH_SEPARATOR, OCFile.PATH_SEPARATOR)
}

fun ExternalStorageMount.requiresUserProvidedCredentials(): Boolean =
    config?.authMechanism in USER_PROVIDED_AUTH_MECHANISMS

/**
 * The server answers 404 both for a deleted folder and for any folder below an external storage it can't mount,
 * so the closest ancestor that exists tells the two apart. Runs network requests: call it off the main thread.
 */
fun RemoteOperationResult<*>.isInUnavailableExternalStorage(client: OwnCloudClient, folder: OCFile): Boolean {
    if (folder.mountType != WebdavEntry.MountType.EXTERNAL) return false
    if (isSuccess) return isUnavailableExternalStorage()
    if (code != ResultCode.FILE_NOT_FOUND) return false

    var path = folder.remotePath
    var ancestorResult: RemoteOperationResult<*>
    do {
        path = path.webDavParentPath()
        ancestorResult = ReadFileRemoteOperation(path).execute(client)
    } while (ancestorResult.code == ResultCode.FILE_NOT_FOUND && path != OCFile.ROOT_PATH)

    // Without a reachable ancestor the folder is kept, as removing it would also delete its downloaded files
    if (!ancestorResult.isSuccess) return ancestorResult.code != ResultCode.FILE_NOT_FOUND
    return ancestorResult.isUnavailableExternalStorage()
}

private fun RemoteOperationResult<*>.isUnavailableExternalStorage(): Boolean =
    list<RemoteFile>().firstOrNull()?.isUnavailableExternalStorage() == true
