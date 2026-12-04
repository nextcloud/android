/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2018-2023 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2021-2026 TSI-mc <surinder.kumar@t-systems.com>
 * SPDX-FileCopyrightText: 2019 Chris Narkiewicz <hello@ezaquarii.com>
 * SPDX-FileCopyrightText: 2017-2018 Andy Scherzinger <info@andy-scherzinger.de>
 * SPDX-FileCopyrightText: 2015 ownCloud Inc.
 * SPDX-FileCopyrightText: 2015 María Asensio Valverde <masensio@solidgear.es>
 * SPDX-FileCopyrightText: 2014 David A. Velasco <dvelasco@solidgear.es>
 * SPDX-License-Identifier: GPL-2.0-only AND (AGPL-3.0-or-later OR GPL-2.0-only)
 */
package com.owncloud.android.services

import android.accounts.Account
import android.accounts.AccountsException
import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Process
import androidx.core.net.toUri
import com.nextcloud.client.account.User
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.utils.extensions.getParcelableArgument
import com.nextcloud.utils.extensions.getSerializableArgument
import com.owncloud.android.MainApp
import com.owncloud.android.datamodel.ArbitraryDataProvider
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.OwnCloudAccount
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.OwnCloudClientManagerFactory
import com.owncloud.android.lib.common.operations.OnRemoteOperationListener
import com.owncloud.android.lib.common.operations.RemoteOperation
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.albums.CreateNewAlbumRemoteOperation
import com.owncloud.android.lib.resources.albums.PublicShareLinkAlbumRemoteOperation
import com.owncloud.android.lib.resources.albums.RemoveAlbumRemoteOperation
import com.owncloud.android.lib.resources.albums.RenameAlbumRemoteOperation
import com.owncloud.android.lib.resources.files.RestoreFileVersionRemoteOperation
import com.owncloud.android.lib.resources.files.model.FileVersion
import com.owncloud.android.lib.resources.shares.OCShare
import com.owncloud.android.lib.resources.shares.ShareType
import com.owncloud.android.lib.resources.users.GetUserInfoRemoteOperation
import com.owncloud.android.operations.CheckCurrentCredentialsOperation
import com.owncloud.android.operations.CopyFileOperation
import com.owncloud.android.operations.CreateFolderOperation
import com.owncloud.android.operations.CreateShareViaLinkOperation
import com.owncloud.android.operations.CreateShareWithShareeOperation
import com.owncloud.android.operations.GetServerInfoOperation
import com.owncloud.android.operations.MoveFileOperation
import com.owncloud.android.operations.RemoveFileOperation
import com.owncloud.android.operations.RenameFileOperation
import com.owncloud.android.operations.SetFilesDownloadLimitOperation
import com.owncloud.android.operations.SynchronizeFileOperation
import com.owncloud.android.operations.SynchronizeFolderOperation
import com.owncloud.android.operations.UnshareOperation
import com.owncloud.android.operations.UpdateNoteForShareOperation
import com.owncloud.android.operations.UpdateShareInfoOperation
import com.owncloud.android.operations.UpdateSharePermissionsOperation
import com.owncloud.android.operations.UpdateShareViaLinkOperation
import com.owncloud.android.operations.albums.CopyFileToAlbumOperation
import dagger.android.AndroidInjection
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import javax.inject.Inject
import android.util.Pair as AndroidPair

class OperationsService : Service() {

    @Inject
    lateinit var accountManager: UserAccountManager

    @Inject
    lateinit var arbitraryDataProvider: ArbitraryDataProvider

    private lateinit var operationsHandler: OperationsHandler
    private lateinit var syncFolderHandler: SyncFolderHandler
    @Volatile
    private var operationsBinder: OperationsServiceBinder? = null

    private val undeliveredResults =
        ConcurrentHashMap<Int, Pair<RemoteOperation<*>, RemoteOperationResult<*>>>()

    private class OperationTarget(val account: Account?, val serverUrl: Uri?)

    override fun onCreate() {
        super.onCreate()
        AndroidInjection.inject(this)
        Log_OC.d(TAG, "Service created")

        operationsHandler = OperationsHandler(startBackgroundLooper("Operations thread"), this)
        operationsBinder = OperationsServiceBinder()
        syncFolderHandler = SyncFolderHandler(startBackgroundLooper("Syncfolder thread"), this)
    }

    private fun startBackgroundLooper(threadName: String): Looper =
        HandlerThread(threadName, Process.THREAD_PRIORITY_BACKGROUND).apply { start() }.looper

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log_OC.d(TAG, "Start command $startId: ${intent?.action}")

        if (intent != null && intent.action == ACTION_SYNC_FOLDER) {
            queueFolderSync(intent, startId)
        } else {
            operationsHandler.sendMessage(operationsHandler.obtainMessage().apply { arg1 = startId })
        }

        return START_NOT_STICKY
    }

    private fun queueFolderSync(intent: Intent, startId: Int) {
        val account = intent.getParcelableArgument(EXTRA_ACCOUNT, Account::class.java)
        val remotePath = intent.getStringExtra(EXTRA_REMOTE_PATH)
        if (account == null || remotePath == null) {
            Log_OC.e(TAG, "Folder sync skipped: missing account or remote path")
            return
        }

        val (_, operation) = createPendingOperation(intent) ?: return
        syncFolderHandler.add(account, remotePath, operation as SynchronizeFolderOperation)
        val message = syncFolderHandler.obtainMessage().apply {
            arg1 = startId
            obj = AndroidPair(account, remotePath)
        }

        syncFolderHandler.sendMessage(message)
    }

    override fun onDestroy() {
        Log_OC.v(TAG, "Service destroyed")
        OwnCloudClientManagerFactory.getDefaultSingleton()
            .saveAllClients(this, MainApp.getAccountType(applicationContext))
        undeliveredResults.clear()
        operationsBinder = null
        operationsHandler.looper.quit()
        syncFolderHandler.looper.quit()

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = operationsBinder

    override fun onUnbind(intent: Intent?): Boolean {
        operationsBinder?.clearListeners()

        return false
    }

    inner class OperationsServiceBinder : Binder() {
        private val boundListeners = ConcurrentHashMap<OnRemoteOperationListener, Handler>()

        val isPerformingBlockingOperation: Boolean
            get() = operationsHandler.pendingOperations.isNotEmpty()

        fun cancel(account: Account, file: OCFile) {
            syncFolderHandler.cancel(account, file)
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

        fun queueNewOperation(operationIntent: Intent): Long {
            val pendingOperation = createPendingOperation(operationIntent) ?: return Long.MAX_VALUE
            operationsHandler.pendingOperations.add(pendingOperation)
            startService(Intent(this@OperationsService, OperationsService::class.java))

            return pendingOperation.second.hashCode().toLong()
        }

        fun dispatchResultIfFinished(operationId: Int, listener: OnRemoteOperationListener): Boolean {
            val (operation, result) = undeliveredResults.remove(operationId)
                ?: return operationsHandler.pendingOperations.isNotEmpty()
            listener.onRemoteOperationFinish(operation, result)

            return true
        }

        fun isSynchronizing(user: User, file: OCFile): Boolean =
            syncFolderHandler.isSynchronizing(user, file.remotePath)

        internal fun postResultToListeners(operation: RemoteOperation<*>, result: RemoteOperationResult<*>): Int {
            var listenerCount = 0
            for ((listener, handler) in boundListeners) {
                handler.post { listener.onRemoteOperationFinish(operation, result) }
                listenerCount++
            }

            return listenerCount
        }
    }

    private class OperationsHandler(looper: Looper, private val service: OperationsService) : Handler(looper) {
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
                if (!it.isSuccess) Log_OC.e(TAG, "${operation.logName} failed: ${it.code}, HTTP ${it.httpCode}")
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
                Log_OC.e(TAG, "${operation.logName} failed unexpectedly for $targetName", e)
            }
        }
    }

    private fun createPendingOperation(intent: Intent): Pair<OperationTarget, RemoteOperation<*>>? {
        if (!intent.hasExtra(EXTRA_ACCOUNT) && !intent.hasExtra(EXTRA_SERVER_URL)) {
            Log_OC.e(TAG, "Cannot create ${intent.action}: missing account and server URL")
            return null
        }

        return try {
            val account = intent.getParcelableArgument(EXTRA_ACCOUNT, Account::class.java)
            val user = toUser(account)
            val serverUrl = intent.getStringExtra(EXTRA_SERVER_URL)
            val target = OperationTarget(account, serverUrl?.toUri())
            val storageManager = FileDataStorageManager(user, contentResolver)

            createRemoteOperation(intent, user, serverUrl, storageManager)?.let { target to it }
        } catch (e: IllegalArgumentException) {
            Log_OC.e(TAG, "Cannot create ${intent.action}: ${e.message}")
            null
        }
    }

    @Suppress("CyclomaticComplexMethod")
    private fun createRemoteOperation(
        intent: Intent,
        user: User,
        serverUrl: String?,
        storageManager: FileDataStorageManager
    ): RemoteOperation<*>? = when (intent.action) {
        ACTION_CREATE_SHARE_VIA_LINK -> intent.getStringExtra(EXTRA_REMOTE_PATH)
            ?.takeIf { it.isNotEmpty() }
            ?.let { CreateShareViaLinkOperation(it, intent.getStringExtra(EXTRA_SHARE_PASSWORD), storageManager) }

        ACTION_CREATE_SECURE_FILE_DROP -> CreateShareViaLinkOperation(
            intent.getStringExtra(EXTRA_REMOTE_PATH),
            storageManager,
            OCShare.CREATE_PERMISSION_FLAG
        )

        ACTION_UPDATE_PUBLIC_SHARE -> createUpdatePublicShareOperation(intent, storageManager)

        ACTION_UPDATE_USER_SHARE -> createUpdateUserShareOperation(intent, storageManager)

        ACTION_UPDATE_SHARE_NOTE -> intent.shareIdOrNull()?.let {
            UpdateNoteForShareOperation(it, intent.getStringExtra(EXTRA_SHARE_NOTE), storageManager)
        }

        ACTION_CREATE_SHARE_WITH_SHAREE -> createShareWithShareeOperation(intent, user, storageManager)

        ACTION_UPDATE_SHARE_INFO -> createUpdateShareInfoOperation(intent, storageManager)

        ACTION_UNSHARE -> intent.shareIdOrNull()?.let {
            UnshareOperation(intent.getStringExtra(EXTRA_REMOTE_PATH), it, storageManager, user, applicationContext)
        }

        ACTION_GET_SERVER_INFO -> GetServerInfoOperation(serverUrl, this)

        ACTION_GET_USER_NAME -> GetUserInfoRemoteOperation()

        ACTION_RENAME -> RenameFileOperation(
            intent.getStringExtra(EXTRA_REMOTE_PATH),
            intent.getStringExtra(EXTRA_NEWNAME),
            storageManager
        )

        ACTION_REMOVE -> createRemoveFileOperation(intent, user, storageManager)

        ACTION_CREATE_FOLDER -> CreateFolderOperation(
            intent.getStringExtra(EXTRA_REMOTE_PATH),
            user,
            applicationContext,
            storageManager
        ).apply { setEncrypt(intent.getBooleanExtra(EXTRA_ENCRYPTED, false)) }

        ACTION_SYNC_FILE -> SynchronizeFileOperation(
            intent.requireStringExtra(EXTRA_REMOTE_PATH),
            user,
            intent.getBooleanExtra(EXTRA_SYNC_FILE_CONTENTS, true),
            applicationContext,
            storageManager,
            true,
            intent.getBooleanExtra(EXTRA_POST_DIALOG_EVENT, true)
        )

        ACTION_SYNC_FOLDER -> createSyncFolderOperation(intent, user, storageManager)

        ACTION_MOVE_FILE -> MoveFileOperation(
            intent.getStringExtra(EXTRA_REMOTE_PATH),
            intent.getStringExtra(EXTRA_NEW_PARENT_PATH),
            storageManager
        )

        ACTION_COPY_FILE -> CopyFileOperation(
            intent.getStringExtra(EXTRA_REMOTE_PATH),
            intent.getStringExtra(EXTRA_NEW_PARENT_PATH),
            storageManager
        )

        ACTION_CHECK_CURRENT_CREDENTIALS -> CheckCurrentCredentialsOperation(user, storageManager)

        ACTION_RESTORE_VERSION -> createRestoreVersionOperation(intent)

        ACTION_UPDATE_FILES_DOWNLOAD_LIMIT -> intent.shareIdOrNull()?.let {
            val newLimit = intent.getIntExtra(EXTRA_FILES_DOWNLOAD_LIMIT, -1)
            SetFilesDownloadLimitOperation(it, newLimit, storageManager, applicationContext)
        }

        ACTION_CREATE_ALBUM -> CreateNewAlbumRemoteOperation(intent.requireStringExtra(EXTRA_ALBUM_NAME))

        ACTION_ALBUM_COPY_FILE -> CopyFileToAlbumOperation(
            intent.requireStringExtra(EXTRA_REMOTE_PATH),
            intent.requireStringExtra(EXTRA_NEW_PARENT_PATH),
            storageManager
        )

        ACTION_RENAME_ALBUM -> RenameAlbumRemoteOperation(
            intent.requireStringExtra(EXTRA_REMOTE_PATH),
            intent.requireStringExtra(EXTRA_NEWNAME)
        )

        ACTION_REMOVE_ALBUM -> RemoveAlbumRemoteOperation(intent.requireStringExtra(EXTRA_ALBUM_NAME))

        ACTION_PUBLIC_SHARE_LINK_ALBUM -> PublicShareLinkAlbumRemoteOperation(
            intent.requireStringExtra(EXTRA_ALBUM_NAME),
            intent.getBooleanExtra(EXTRA_CREATE_ALBUM_SHARE, false)
        )

        else -> null
    }

    private fun createUpdatePublicShareOperation(
        intent: Intent,
        storageManager: FileDataStorageManager
    ): RemoteOperation<*>? {
        val shareId = intent.shareIdOrNull() ?: return null

        return UpdateShareViaLinkOperation(shareId, storageManager).apply {
            setPassword(intent.getStringExtra(EXTRA_SHARE_PASSWORD))
            setExpirationDateInMillis(intent.getLongExtra(EXTRA_SHARE_EXPIRATION_DATE_IN_MILLIS, 0))
            setHideFileDownload(intent.getBooleanExtra(EXTRA_SHARE_HIDE_FILE_DOWNLOAD, false))
            if (intent.hasExtra(EXTRA_SHARE_PUBLIC_LABEL)) {
                setLabel(intent.getStringExtra(EXTRA_SHARE_PUBLIC_LABEL))
            }
        }
    }

    private fun createUpdateUserShareOperation(
        intent: Intent,
        storageManager: FileDataStorageManager
    ): RemoteOperation<*>? {
        val shareId = intent.shareIdOrNull() ?: return null

        return UpdateSharePermissionsOperation(shareId, storageManager).apply {
            setPermissions(intent.getIntExtra(EXTRA_SHARE_PERMISSIONS, -1))
            setExpirationDateInMillis(intent.getLongExtra(EXTRA_SHARE_EXPIRATION_DATE_IN_MILLIS, 0L))
            setPassword(intent.getStringExtra(EXTRA_SHARE_PASSWORD))
        }
    }

    private fun createShareWithShareeOperation(
        intent: Intent,
        user: User,
        storageManager: FileDataStorageManager
    ): RemoteOperation<*>? {
        val remotePath = intent.getStringExtra(EXTRA_REMOTE_PATH)
        if (remotePath.isNullOrEmpty()) return null

        return CreateShareWithShareeOperation(
            remotePath,
            intent.getStringExtra(EXTRA_SHARE_WITH),
            intent.getSerializableArgument(EXTRA_SHARE_TYPE, ShareType::class.java),
            intent.getIntExtra(EXTRA_SHARE_PERMISSIONS, -1),
            intent.getStringExtra(EXTRA_SHARE_NOTE),
            intent.getStringExtra(EXTRA_SHARE_PASSWORD),
            intent.getLongExtra(EXTRA_SHARE_EXPIRATION_DATE_IN_MILLIS, 0L),
            intent.getBooleanExtra(EXTRA_SHARE_HIDE_FILE_DOWNLOAD, false),
            intent.getStringExtra(EXTRA_SHARE_ATTRIBUTES),
            storageManager,
            applicationContext,
            user,
            arbitraryDataProvider
        ).apply {
            if (intent.hasExtra(EXTRA_SHARE_PUBLIC_LABEL)) {
                setLabel(intent.getStringExtra(EXTRA_SHARE_PUBLIC_LABEL))
            }
        }
    }

    private fun createUpdateShareInfoOperation(
        intent: Intent,
        storageManager: FileDataStorageManager
    ): RemoteOperation<*>? {
        val shareId = intent.getLongExtra(EXTRA_SHARE_ID, -1)
        val shareRemoteId = intent.getLongExtra(EXTRA_SHARE_REMOTE_ID, -1)
        if (shareId <= 0 && shareRemoteId <= 0) return null

        return UpdateShareInfoOperation(shareId, shareRemoteId, storageManager).apply {
            setPermissions(intent.getIntExtra(EXTRA_SHARE_PERMISSIONS, -1))
            setExpirationDateInMillis(intent.getLongExtra(EXTRA_SHARE_EXPIRATION_DATE_IN_MILLIS, 0L))
            setPassword(intent.getStringExtra(EXTRA_SHARE_PASSWORD))
            setHideFileDownload(intent.getBooleanExtra(EXTRA_SHARE_HIDE_FILE_DOWNLOAD, false))
            if (intent.hasExtra(EXTRA_SHARE_PUBLIC_LABEL)) {
                setLabel(intent.getStringExtra(EXTRA_SHARE_PUBLIC_LABEL))
            }
            setAttributes(intent.getStringExtra(EXTRA_SHARE_ATTRIBUTES))
        }
    }

    private fun createRemoveFileOperation(
        intent: Intent,
        user: User,
        storageManager: FileDataStorageManager
    ): RemoteOperation<*>? {
        val file = intent.getParcelableArgument(EXTRA_FILE, OCFile::class.java)
        if (file == null) {
            Log_OC.w(TAG, "Cannot remove file: no file in intent")
            return null
        }

        return RemoveFileOperation(
            file,
            intent.getBooleanExtra(EXTRA_REMOVE_ONLY_LOCAL, false),
            user,
            intent.getBooleanExtra(EXTRA_IN_BACKGROUND, false),
            applicationContext,
            storageManager
        )
    }

    private fun createSyncFolderOperation(
        intent: Intent,
        user: User,
        storageManager: FileDataStorageManager
    ): RemoteOperation<*> {
        val syncAll = intent.getBooleanExtra(EXTRA_SYNC_ALL, false)

        return SynchronizeFolderOperation(
            this,
            intent.requireStringExtra(EXTRA_REMOTE_PATH),
            user,
            storageManager,
            !syncAll,
            syncAll
        )
    }

    private fun createRestoreVersionOperation(intent: Intent): RemoteOperation<*>? {
        val fileVersion = intent.getParcelableArgument(EXTRA_FILE_VERSION, FileVersion::class.java)
        if (fileVersion == null) {
            Log_OC.w(TAG, "Cannot restore version: no file version in intent")
            return null
        }

        return RestoreFileVersionRemoteOperation(fileVersion.localId, fileVersion.fileName)
    }

    private fun Intent.shareIdOrNull(): Long? = getLongExtra(EXTRA_SHARE_ID, -1).takeIf { it > 0 }

    private fun Intent.requireStringExtra(key: String): String =
        requireNotNull(getStringExtra(key)) { "missing $key" }

    private fun toUser(account: Account?): User =
        accountManager.getUser(account?.name.orEmpty()).orElseGet(accountManager::getAnonymousUser)

    fun dispatchResultToOperationListeners(operation: RemoteOperation<*>, result: RemoteOperationResult<*>) {
        val listenerCount = operationsBinder?.postResultToListeners(operation, result) ?: 0
        if (listenerCount == 0) {
            undeliveredResults[operation.hashCode()] = operation to result
            Log_OC.d(TAG, "${operation.logName} done, no listener, result kept")
            return
        }

        Log_OC.d(TAG, "${operation.logName} done, result sent to $listenerCount listeners")
    }

    companion object {
        private val TAG = OperationsService::class.java.simpleName

        private val RemoteOperation<*>.logName: String
            get() = javaClass.simpleName

        const val EXTRA_ENCRYPTED = "ENCRYPTED"
        const val EXTRA_ACCOUNT = "ACCOUNT"
        const val EXTRA_POST_DIALOG_EVENT = "EXTRA_POST_DIALOG_EVENT"
        const val EXTRA_SERVER_URL = "SERVER_URL"
        const val EXTRA_REMOTE_PATH = "REMOTE_PATH"
        const val EXTRA_SYNC_ALL = "SYNC_ALL"
        const val EXTRA_NEWNAME = "NEWNAME"
        const val EXTRA_REMOVE_ONLY_LOCAL = "REMOVE_LOCAL_COPY"
        const val EXTRA_SYNC_FILE_CONTENTS = "SYNC_FILE_CONTENTS"
        const val EXTRA_NEW_PARENT_PATH = "NEW_PARENT_PATH"
        const val EXTRA_FILE = "FILE"
        const val EXTRA_FILE_VERSION = "FILE_VERSION"
        const val EXTRA_SHARE_PASSWORD = "SHARE_PASSWORD"
        const val EXTRA_SHARE_TYPE = "SHARE_TYPE"
        const val EXTRA_SHARE_WITH = "SHARE_WITH"
        const val EXTRA_SHARE_EXPIRATION_DATE_IN_MILLIS = "SHARE_EXPIRATION_YEAR"
        const val EXTRA_SHARE_PERMISSIONS = "SHARE_PERMISSIONS"
        const val EXTRA_SHARE_PUBLIC_LABEL = "SHARE_PUBLIC_LABEL"
        const val EXTRA_SHARE_HIDE_FILE_DOWNLOAD = "HIDE_FILE_DOWNLOAD"
        const val EXTRA_SHARE_ID = "SHARE_ID"
        const val EXTRA_SHARE_REMOTE_ID = "SHARE_REMOTE_ID"
        const val EXTRA_SHARE_NOTE = "SHARE_NOTE"
        const val EXTRA_IN_BACKGROUND = "IN_BACKGROUND"
        const val EXTRA_FILES_DOWNLOAD_LIMIT = "FILES_DOWNLOAD_LIMIT"
        const val EXTRA_SHARE_ATTRIBUTES = "SHARE_ATTRIBUTES"
        const val EXTRA_CREATE_ALBUM_SHARE = "CREATE_ALBUM_SHARE"
        const val EXTRA_ALBUM_NAME = "ALBUM_NAME"

        const val ACTION_CREATE_SHARE_VIA_LINK = "CREATE_SHARE_VIA_LINK"
        const val ACTION_CREATE_SECURE_FILE_DROP = "CREATE_SECURE_FILE_DROP"
        const val ACTION_CREATE_SHARE_WITH_SHAREE = "CREATE_SHARE_WITH_SHAREE"
        const val ACTION_UNSHARE = "UNSHARE"
        const val ACTION_UPDATE_PUBLIC_SHARE = "UPDATE_PUBLIC_SHARE"
        const val ACTION_UPDATE_USER_SHARE = "UPDATE_USER_SHARE"
        const val ACTION_UPDATE_SHARE_NOTE = "UPDATE_SHARE_NOTE"
        const val ACTION_UPDATE_SHARE_INFO = "UPDATE_SHARE_INFO"
        const val ACTION_GET_SERVER_INFO = "GET_SERVER_INFO"
        const val ACTION_GET_USER_NAME = "GET_USER_NAME"
        const val ACTION_RENAME = "RENAME"
        const val ACTION_REMOVE = "REMOVE"
        const val ACTION_CREATE_FOLDER = "CREATE_FOLDER"
        const val ACTION_SYNC_FILE = "SYNC_FILE"
        const val ACTION_SYNC_FOLDER = "SYNC_FOLDER"
        const val ACTION_MOVE_FILE = "MOVE_FILE"
        const val ACTION_COPY_FILE = "COPY_FILE"
        const val ACTION_CHECK_CURRENT_CREDENTIALS = "CHECK_CURRENT_CREDENTIALS"
        const val ACTION_RESTORE_VERSION = "RESTORE_VERSION"
        const val ACTION_UPDATE_FILES_DOWNLOAD_LIMIT = "UPDATE_FILES_DOWNLOAD_LIMIT"
        const val ACTION_CREATE_ALBUM = "CREATE_ALBUM"
        const val ACTION_ALBUM_COPY_FILE = "ALBUM_COPY_FILE"
        const val ACTION_RENAME_ALBUM = "RENAME_ALBUM"
        const val ACTION_REMOVE_ALBUM = "REMOVE_ALBUM"
        const val ACTION_PUBLIC_SHARE_LINK_ALBUM = "PUBLIC_SHARE_LINK_ALBUM"
    }
}
