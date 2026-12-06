/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2023 TSI-mc
 * SPDX-FileCopyrightText: Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2019 Chris Narkiewicz <hello@ezaquarii.com>
 * SPDX-FileCopyrightText: 2018 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2018 Nextcloud GmbH
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
@file:Suppress("DEPRECATION")

package com.owncloud.android.ui.trashbin

import android.os.AsyncTask
import androidx.annotation.StringRes
import com.nextcloud.client.account.User
import com.nextcloud.client.network.ClientFactory
import com.nextcloud.client.network.ClientFactory.CreationException
import com.owncloud.android.operations.FileOperationMonitor
import com.owncloud.android.operations.DavOperationQueue
import com.owncloud.android.R
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.trashbin.EmptyTrashbinRemoteOperation
import com.owncloud.android.lib.resources.trashbin.ReadTrashbinFolderRemoteOperation
import com.owncloud.android.lib.resources.trashbin.RemoveTrashbinFileRemoteOperation
import com.owncloud.android.lib.resources.trashbin.RestoreTrashbinFileRemoteOperation
import com.owncloud.android.lib.resources.trashbin.model.TrashbinFile
import com.owncloud.android.ui.trashbin.TrashbinRepository.LoadFolderCallback
import com.owncloud.android.ui.trashbin.TrashbinRepository.OperationCallback

class RemoteTrashbinRepository internal constructor(private val user: User, private val clientFactory: ClientFactory) :
    TrashbinRepository {

    private var listedRootNames = emptyMap<Pair<String, Long>, String>()

    override fun removeTrashbinFile(file: TrashbinFile?, callback: OperationCallback?) {
        RemoveTrashbinFileTask(user, clientFactory, file, callback).execute()
    }

    private class RemoveTrashbinFileTask(
        private val user: User,
        private val clientFactory: ClientFactory,
        private val file: TrashbinFile?,
        private val callback: OperationCallback?
    ) : AsyncTask<Void?, Void?, Boolean>() {

        @Deprecated("Deprecated in Java")
        override fun doInBackground(vararg voids: Void?): Boolean = try {
            val client = clientFactory.create(user)
            val entry = requireNotNull(file)
            val queued = DavOperationQueue.tryTrash(client, entry.fullRemotePath, entry.remoteId, entry.fileName)
            if (queued == null) {
                FileOperationMonitor.executeLocal(client, "purge", entry.fileName) {
                    RemoveTrashbinFileRemoteOperation(entry.fullRemotePath).execute(client)
                }.isSuccess
            } else {
                DavOperationQueue.markApplied(queued)
                queued.isSuccess
            }
        } catch (e: CreationException) {
            Log_OC.e(this, "Cannot create client", e)
            false
        }

        @Deprecated("Deprecated in Java")
        override fun onPostExecute(success: Boolean) {
            super.onPostExecute(success)
            callback?.onResult(success)
        }
    }

    override fun emptyTrashbin(callback: OperationCallback?) {
        EmptyTrashbinTask(user, clientFactory, listedRootNames, callback).execute()
    }

    private class EmptyTrashbinTask(
        private val user: User,
        private val clientFactory: ClientFactory,
        private val listedNames: Map<Pair<String, Long>, String>,
        private val callback: OperationCallback?
    ) : AsyncTask<Void?, Void?, Boolean>() {

        @Deprecated("Deprecated in Java")
        override fun doInBackground(vararg voids: Void?): Boolean = try {
            val client = clientFactory.create(user)
            val queued = DavOperationQueue.tryTrash(client, null, null, listedNames = listedNames)
            if (queued == null) {
                FileOperationMonitor.executeLocal(client, "empty-trash", null) {
                    EmptyTrashbinRemoteOperation().execute(clientFactory.createNextcloudClient(user))
                }.isSuccess
            } else {
                DavOperationQueue.markApplied(queued)
                queued.isSuccess
            }
        } catch (e: CreationException) {
            Log_OC.e(this, "Cannot create client", e)
            false
        }

        @Deprecated("Deprecated in Java")
        override fun onPostExecute(success: Boolean) {
            super.onPostExecute(success)
            callback?.onResult(success)
        }
    }

    override fun restoreFile(file: TrashbinFile?, callback: OperationCallback?) {
        RestoreTrashbinFileTask(file, user, clientFactory, callback).execute()
    }

    private class RestoreTrashbinFileTask(
        private val file: TrashbinFile?,
        private val user: User,
        private val clientFactory: ClientFactory,
        private val callback: OperationCallback?
    ) : AsyncTask<Void?, Void?, Boolean>() {

        @Deprecated("Deprecated in Java")
        override fun doInBackground(vararg voids: Void?): Boolean = try {
            val client = clientFactory.create(user)
            val result = RestoreTrashbinFileRemoteOperation(
                file!!.fullRemotePath,
                file.fileName
            ).execute(client)
            result.isSuccess
        } catch (e: CreationException) {
            Log_OC.e(this, "Cannot create client", e)
            false
        }

        @Deprecated("Deprecated in Java")
        override fun onPostExecute(success: Boolean) {
            super.onPostExecute(success)
            callback?.onResult(success)
        }
    }

    override fun getFolder(remotePath: String?, callback: LoadFolderCallback?) {
        callback?.let {
            ReadRemoteTrashbinFolderTask(remotePath, it).execute()
        }
    }

    private inner class ReadRemoteTrashbinFolderTask(
        private val remotePath: String?,
        private val callback: LoadFolderCallback
    ) : AsyncTask<Void?, Void?, Boolean>() {
        private var trashbinFiles: List<TrashbinFile?>? = null

        @StringRes
        private var errorMessage: Int = R.string.trashbin_loading_failed

        @Deprecated("Deprecated in Java")
        override fun doInBackground(vararg voids: Void?): Boolean = try {
            val client = clientFactory.create(user)
            val result = ReadTrashbinFolderRemoteOperation(remotePath).execute(client)
            if (result.isSuccess) {
                trashbinFiles = result.resultData
                true
            } else {
                if (result.code == ResultCode.OUT_OF_MEMORY) {
                    errorMessage = R.string.file_list_out_of_memory_description
                }
                false
            }
        } catch (e: CreationException) {
            false
        }

        @Deprecated("Deprecated in Java")
        override fun onPostExecute(success: Boolean) {
            super.onPostExecute(success)

            if (success) {
                if (remotePath.orEmpty().trim('/').isEmpty()) {
                    listedRootNames = trashbinFiles.orEmpty().asSequence().filterNotNull()
                        .take(DavOperationQueue.MAX_TRASH_DETAILS)
                        .mapNotNull { item ->
                            val id = item.remoteId?.toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                            (item.fullRemotePath.trim('/') to id) to item.fileName
                        }.toMap()
                }
                callback.onSuccess(trashbinFiles)
            } else {
                callback.onError(errorMessage)
            }
        }
    }
}
