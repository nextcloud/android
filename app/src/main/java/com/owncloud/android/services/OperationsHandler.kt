/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.services

import android.accounts.AccountsException
import android.os.Handler
import android.os.Looper
import android.os.Message
import com.owncloud.android.lib.common.OwnCloudAccount
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.OwnCloudClientManagerFactory
import com.owncloud.android.lib.common.operations.RemoteOperation
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.utils.Log_OC
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue

internal class OperationsHandler(looper: Looper, private val service: OperationsService) : Handler(looper) {
    val pendingOperations = ConcurrentLinkedQueue<Pair<OperationTarget, RemoteOperation<*>>>()
    private var clientTarget: OperationTarget? = null
    private lateinit var ownCloudClient: OwnCloudClient

    override fun handleMessage(msg: Message) {
        runNextOperation()
        Log_OC.d(TAG, "Command ${msg.arg1} done, requesting stop")

        service.stopSelf(msg.arg1)
    }

    private fun runNextOperation() {
        val (target, operation) = pendingOperations.peek() ?: return
        val result = try {
            val ownCloudAccount = updateClientIfTargetChanged(target)
            executeWithFallback(operation, ownCloudAccount)
        } catch (e: Exception) {
            logFailure(target, operation, e)
            RemoteOperationResult<Any>(e)
        } finally {
            pendingOperations.poll()
        }

        service.dispatchResultToOperationListeners(operation, result)
    }

    private fun updateClientIfTargetChanged(target: OperationTarget): OwnCloudAccount? {
        if (target == clientTarget) return null

        clientTarget = target
        val ownCloudAccount = target.account
            ?.let { OwnCloudAccount(it, service) }
            ?: OwnCloudAccount(target.serverUrl, null)
        ownCloudClient = OwnCloudClientManagerFactory.getDefaultSingleton().getClientFor(ownCloudAccount, service)

        return ownCloudAccount
    }

    private fun executeWithFallback(
        operation: RemoteOperation<*>,
        ownCloudAccount: OwnCloudAccount?
    ): RemoteOperationResult<*> = try {
        operation.execute(ownCloudClient).also {
            if (!it.isSuccess) {
                Log_OC.e(TAG, "${operation.javaClass.simpleName} failed: ${it.code}, HTTP ${it.httpCode}")
            }
        }
    } catch (e: UnsupportedOperationException) {
        if (ownCloudAccount == null) throw e
        val nextcloudClient = OwnCloudClientManagerFactory.getDefaultSingleton()
            .getNextcloudClientFor(ownCloudAccount, service.baseContext)

        operation.run(nextcloudClient)
    }

    private fun logFailure(target: OperationTarget, operation: RemoteOperation<*>, e: Exception) {
        val targetName = target.account?.name ?: target.serverUrl
        if (e is AccountsException || e is IOException) {
            Log_OC.e(TAG, "Cannot create client for $targetName", e)
        } else {
            Log_OC.e(TAG, "${operation.javaClass.simpleName} failed unexpectedly for $targetName", e)
        }
    }

    companion object {
        private val TAG = OperationsHandler::class.java.simpleName
    }
}
