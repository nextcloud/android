/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.services

import android.accounts.Account
import android.content.Intent
import android.os.Binder
import android.os.Handler
import com.nextcloud.client.account.User
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.operations.OnRemoteOperationListener
import com.owncloud.android.lib.common.operations.RemoteOperation
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import java.util.concurrent.ConcurrentHashMap

class OperationsServiceBinder internal constructor(private val service: OperationsService) : Binder() {
    private val boundListeners = ConcurrentHashMap<OnRemoteOperationListener, Handler>()

    val isPerformingBlockingOperation: Boolean
        get() = service.hasPendingOperations()

    fun cancel(account: Account, file: OCFile) {
        service.cancelFolderSync(account, file)
    }

    fun clearListeners() {
        boundListeners.clear()
    }

    fun addOperationListener(listener: OnRemoteOperationListener, callbackHandler: Handler) {
        boundListeners[listener] = callbackHandler
    }

    fun removeOperationListener(listener: OnRemoteOperationListener) {
        boundListeners.remove(listener)
    }

    fun queueNewOperation(operationIntent: Intent): Long = service.queueOperation(operationIntent)

    fun dispatchResultIfFinished(operationId: Int, listener: OnRemoteOperationListener): Boolean {
        val (operation, result) = service.takeUndeliveredResult(operationId) ?: return service.hasPendingOperations()
        listener.onRemoteOperationFinish(operation, result)

        return true
    }

    fun isSynchronizing(user: User, file: OCFile): Boolean = service.isSynchronizingFolder(user, file.remotePath)

    internal fun postResultToListeners(operation: RemoteOperation<*>, result: RemoteOperationResult<*>): Int {
        var listenerCount = 0
        for ((listener, handler) in boundListeners) {
            handler.post { listener.onRemoteOperationFinish(operation, result) }
            listenerCount++
        }

        return listenerCount
    }
}
