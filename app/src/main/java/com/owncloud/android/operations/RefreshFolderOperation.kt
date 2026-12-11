/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2019-2023 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2015 ownCloud Inc.
 * SPDX-FileCopyrightText: 2013 David A. Velasco <dvelasco@solidgear.es>
 * SPDX-License-Identifier: GPL-2.0-only AND (AGPL-3.0-or-later OR GPL-2.0-only)
 */
package com.owncloud.android.operations

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.common.collect.Maps
import com.google.gson.Gson
import com.nextcloud.android.lib.resources.directediting.DirectEditingObtainRemoteOperation
import com.nextcloud.client.account.User
import com.nextcloud.utils.ResultParser.list
import com.nextcloud.utils.e2ee.E2EVersionHelper.isV1
import com.nextcloud.utils.e2ee.E2EVersionHelper.isV2Plus
import com.nextcloud.utils.extensions.eTagChanged
import com.nextcloud.utils.extensions.isDownloadedFileChanged
import com.nextcloud.utils.extensions.matchesMimeType
import com.nextcloud.utils.share.UnifiedShareSharees
import com.owncloud.android.datamodel.ArbitraryDataProvider
import com.owncloud.android.datamodel.ArbitraryDataProviderImpl
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.datamodel.e2e.v1.decrypted.DecryptedFolderMetadataFileV1
import com.owncloud.android.datamodel.e2e.v2.decrypted.DecryptedFolderMetadataFile
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.OwnCloudClientFactory
import com.owncloud.android.lib.common.accounts.AccountUtils.AccountNotFoundException
import com.owncloud.android.lib.common.operations.OperationCancelledException
import com.owncloud.android.lib.common.operations.RemoteOperation
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.e2ee.GetMetadataRemoteOperation
import com.owncloud.android.lib.resources.files.ReadFileRemoteOperation
import com.owncloud.android.lib.resources.files.ReadFolderRemoteOperation
import com.owncloud.android.lib.resources.files.model.RemoteFile
import com.owncloud.android.lib.resources.status.E2EVersion
import com.owncloud.android.lib.resources.users.GetPredefinedStatusesRemoteOperation
import com.owncloud.android.syncadapter.FileSyncAdapter
import com.owncloud.android.ui.dialog.externalstorage.extensions.isInUnavailableExternalStorage
import com.owncloud.android.utils.DataHolderUtil
import com.owncloud.android.utils.EncryptionUtils
import com.owncloud.android.utils.FileStorageUtils
import com.owncloud.android.utils.MimeType
import com.owncloud.android.utils.MimeTypeUtil
import com.owncloud.android.utils.theme.CapabilityUtils
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@Suppress("DEPRECATION")
class RefreshFolderOperation private constructor(
    private var localFolder: OCFile?,
    private val currentSyncTime: Long,
    private val syncFullAccount: Boolean,
    private val ignoreETag: Boolean,
    private val onlyFileMetadata: Boolean,
    private val storageManager: FileDataStorageManager,
    private val user: User,
    private val context: Context,
    private val syncChangedDownloadedFiles: Boolean,
    private val isMetadataWorkerRefresh: Boolean
) : RemoteOperation<Any>() {

    @JvmOverloads
    constructor(
        folder: OCFile?,
        currentSyncTime: Long,
        syncFullAccount: Boolean,
        ignoreETag: Boolean,
        dataStorageManager: FileDataStorageManager,
        user: User,
        context: Context,
        syncChangedDownloadedFiles: Boolean = false
    ) : this(
        folder,
        currentSyncTime,
        syncFullAccount,
        ignoreETag,
        false,
        dataStorageManager,
        user,
        context,
        syncChangedDownloadedFiles,
        false
    )

    constructor(
        folder: OCFile?,
        dataStorageManager: FileDataStorageManager,
        user: User,
        context: Context
    ) : this(folder, System.currentTimeMillis(), false, false, true, dataStorageManager, user, context, false, true)

    constructor(
        folder: OCFile?,
        currentSyncTime: Long,
        syncFullAccount: Boolean,
        ignoreETag: Boolean,
        onlyFileMetadata: Boolean,
        dataStorageManager: FileDataStorageManager,
        user: User,
        context: Context
    ) : this(
        folder,
        currentSyncTime,
        syncFullAccount,
        ignoreETag,
        onlyFileMetadata,
        dataStorageManager,
        user,
        context,
        false,
        false
    )

    var children: List<OCFile>? = null
        private set

    val forgottenLocalFiles: MutableMap<String, String> = HashMap()

    private val folderPath = localFolder?.remotePath

    private val contentSyncConflicts = AtomicInteger()
    private val contentSyncFailures = AtomicInteger()
    private val cancellationRequested = AtomicBoolean(false)
    private val contentSyncOperations = mutableListOf<SynchronizeFileOperation>()

    @Volatile
    private var remoteFolderChanged = false
    private var sharesChanged = false

    val conflictsFound: Int
        get() = contentSyncConflicts.get()

    val failsInKeptInSyncFound: Int
        get() = contentSyncFailures.get()

    @Deprecated("Deprecated in Java")
    override fun run(client: OwnCloudClient): RemoteOperationResult<Any> {
        val startTime = SystemClock.elapsedRealtime()
        contentSyncFailures.set(0)
        contentSyncConflicts.set(0)
        forgottenLocalFiles.clear()

        val folder = localFolder
        if (folder == null) {
            Log_OC.e(TAG, "Refresh skipped: local folder is null")
            return RemoteOperationResult(ResultCode.FILE_NOT_FOUND)
        }

        Log_OC.d(TAG, "[$folderPath] refresh started")

        val shouldUpdateAccountMetadata =
            OCFile.ROOT_PATH == folder.remotePath && !syncFullAccount && !onlyFileMetadata

        var result = checkForChanges(client, folder)
        if (result.isSuccess) {
            result = refreshFolderContent(client, folder, result)
        }

        if (storageManager.fileExists(folder.getRemotePath())) {
            // Saving a folder removed because it was deleted on the server would insert it again
            folder.lastSyncDateForData = System.currentTimeMillis()
            storageManager.saveFile(folder)
        }

        if (remoteFolderChanged && !cancellationRequested.get()) {
            broadcastSingleFolderEvent(EVENT_SINGLE_FOLDER_CONTENTS_SYNCED, result)
        }

        val remoteFolderAndChildren = result.list<RemoteFile>()
        if (remoteFolderAndChildren.isNotEmpty() && !syncFullAccount && !onlyFileMetadata) {
            sharesChanged = storageManager.saveSharesFromRemoteFile(remoteFolderAndChildren)
        }

        if (sharesChanged) {
            broadcastSingleFolderEvent(EVENT_SINGLE_FOLDER_SHARES_SYNCED, result)
        }

        if (shouldUpdateAccountMetadata) {
            Log_OC.d(TAG, "[$folderPath] updating account metadata")
            updateServerVersionAndCapabilities(client)
            updateUserProfile()
        }

        logRefreshFinished(result, startTime)

        return result
    }

    private fun logRefreshFinished(result: RemoteOperationResult<Any>, startTime: Long) {
        val duration = SystemClock.elapsedRealtime() - startTime
        val state = if (remoteFolderChanged) "changed" else "unchanged"
        val message = "[$folderPath] refresh finished: ${result.code} in ${duration}ms, $state, " +
            "${children?.size ?: 0} children"

        if (result.isSuccess) {
            Log_OC.i(TAG, message)
        } else {
            Log_OC.w(TAG, message)
        }
    }

    private fun logFailure(step: String, result: RemoteOperationResult<*>) {
        val message = "[$folderPath] $step failed: ${result.code}"
        val exception = result.exception
        if (exception == null) {
            Log_OC.e(TAG, message)
            return
        }

        Log_OC.e(TAG, message, exception)
    }

    fun cancel() {
        cancellationRequested.set(true)
    }

    private fun refreshFolderContent(
        client: OwnCloudClient,
        folder: OCFile,
        checkResult: RemoteOperationResult<Any>
    ): RemoteOperationResult<Any> {
        val result = if (remoteFolderChanged) {
            fetchAndSyncRemoteFolder(client, folder)
        } else {
            val databaseChildren = storageManager.getFolderContent(folder, false)
            children = databaseChildren
            Log_OC.d(TAG, "[$folderPath] loaded ${databaseChildren.size} children from database")
            checkResult
        }

        if (result.isSuccess) {
            runContentSynchronizations()
        } else {
            localFolder?.etag = ""
        }

        val latestLocalFolder = localFolder
        if (latestLocalFolder == null) {
            Log_OC.e(TAG, "[$folderPath] missing in database, last sync date not saved")
            return RemoteOperationResult(ResultCode.FILE_NOT_FOUND)
        }

        latestLocalFolder.lastSyncDateForData = System.currentTimeMillis()
        storageManager.saveFile(latestLocalFolder)

        return result
    }

    private fun broadcastSingleFolderEvent(event: String, result: RemoteOperationResult<Any>) {
        if (syncFullAccount || isMetadataWorkerRefresh) return
        val folder = localFolder ?: return

        sendLocalBroadcast(event, folder.remotePath, result)
    }

    private fun updateServerVersionAndCapabilities(client: OwnCloudClient) {
        val result = UpdateOCVersionOperation(user, context).execute(client)
        if (!result.isSuccess) {
            logFailure("server version update", result)
            return
        }

        updateCapabilities()
    }

    private fun updateUserProfile() {
        try {
            val nextcloudClient = OwnCloudClientFactory.createNextcloudClient(user, context)
            val result = GetUserProfileOperation(storageManager).execute(nextcloudClient)
            if (result.isSuccess) {
                Log_OC.d(TAG, "[$folderPath] user profile updated")
            } else {
                logFailure("user profile update", result)
            }
        } catch (e: AccountNotFoundException) {
            Log_OC.e(TAG, "[$folderPath] user profile update failed", e)
        } catch (e: NullPointerException) {
            Log_OC.e(TAG, "[$folderPath] user profile update failed", e)
        }
    }

    private fun updateCapabilities() {
        val arbitraryDataProvider = ArbitraryDataProviderImpl(context)
        val storedDirectEditingEtag = arbitraryDataProvider.getValue(user, ArbitraryDataProvider.DIRECT_EDITING_ETAG)

        val result = GetCapabilitiesOperation(storageManager).execute(context)
        if (!result.isSuccess) {
            logFailure("capabilities update", result)
            return
        }

        val serverDirectEditingEtag = storageManager.getCapability(user.accountName).directEditingEtag
        if (!storedDirectEditingEtag.equals(serverDirectEditingEtag, ignoreCase = true)) {
            Log_OC.d(TAG, "[$folderPath] direct editing eTag changed, updating editors")
            updateDirectEditing(arbitraryDataProvider, serverDirectEditingEtag)
        }

        updatePredefinedStatuses(arbitraryDataProvider)
    }

    private fun updateDirectEditing(
        arbitraryDataProvider: ArbitraryDataProviderImpl,
        serverDirectEditingEtag: String?
    ) {
        val result = DirectEditingObtainRemoteOperation().executeNextcloudClient(user, context)
        storeResultAsJsonOrDelete(arbitraryDataProvider, ArbitraryDataProvider.DIRECT_EDITING, result)
        arbitraryDataProvider.storeOrUpdateKeyValue(
            user.accountName,
            ArbitraryDataProvider.DIRECT_EDITING_ETAG,
            serverDirectEditingEtag
        )
    }

    private fun updatePredefinedStatuses(arbitraryDataProvider: ArbitraryDataProviderImpl) {
        val client = try {
            OwnCloudClientFactory.createNextcloudClient(user, context)
        } catch (e: AccountNotFoundException) {
            Log_OC.e(TAG, "[$folderPath] predefined statuses update failed", e)
            return
        } catch (e: NullPointerException) {
            Log_OC.e(TAG, "[$folderPath] predefined statuses update failed", e)
            return
        }

        val result = GetPredefinedStatusesRemoteOperation().execute(client)
        storeResultAsJsonOrDelete(arbitraryDataProvider, ArbitraryDataProvider.PREDEFINED_STATUS, result)
    }

    private fun storeResultAsJsonOrDelete(
        arbitraryDataProvider: ArbitraryDataProviderImpl,
        key: String,
        result: RemoteOperationResult<*>
    ) {
        if (!result.isSuccess) {
            arbitraryDataProvider.deleteKeyForAccount(user.accountName, key)
            return
        }

        arbitraryDataProvider.storeOrUpdateKeyValue(user.accountName, key, GSON.toJson(result.resultData))
    }

    private fun checkForChanges(client: OwnCloudClient, folder: OCFile): RemoteOperationResult<Any> {
        remoteFolderChanged = true

        if (ignoreETag) {
            Log_OC.d(TAG, "[$folderPath] eTag check skipped, fetching folder")
            return RemoteOperationResult(ResultCode.OK)
        }

        val result = ReadFileRemoteOperation(folder.remotePath).execute(client)
        if (result.isInUnavailableExternalStorage(client, folder)) {
            Log_OC.i(
                TAG, "Folder " + user.accountName + folder.remotePath + " is in an external storage " +
                    "the user isn't authenticated for"
            )
            return RemoteOperationResult<Any>(ResultCode.FILE_NOT_FOUND)
        }

        if (!result.isSuccess) {
            onCheckForChangesFailed(result, folder)
            return result
        }

        val remoteFolder = FileStorageUtils.fillOCFile(result.data[0] as RemoteFile?)
        val remoteFolderETag = remoteFolder.etag
        if (remoteFolderETag == null) {
            Log_OC.w(TAG, "[$folderPath] eTag missing in server response, treating folder as changed")
            return RemoteOperationResult(ResultCode.OK)
        }

        val localFolderEtag = folder.etag
        remoteFolderChanged = remoteFolderETag.eTagChanged(localFolderEtag)
        val state = if (remoteFolderChanged) "changed" else "unchanged"
        Log_OC.d(TAG, "[$folderPath] eTag $state (local: $localFolderEtag, remote: $remoteFolderETag)")

        return RemoteOperationResult(ResultCode.OK)
    }

    private fun onCheckForChangesFailed(result: RemoteOperationResult<Any>, folder: OCFile) {
        logFailure("eTag check", result)

        if (result.code == ResultCode.FILE_NOT_FOUND) {
            removeLocalFolder(folder)
        }
    }

    private fun fetchAndSyncRemoteFolder(client: OwnCloudClient, folder: OCFile): RemoteOperationResult<Any> {
        val remotePath = folder.remotePath
        val result = ReadFolderRemoteOperation(remotePath).execute(client)

        if (result.isInUnavailableExternalStorage(client, folder)) {
            return RemoteOperationResult<Any>(ResultCode.FILE_NOT_FOUND)
        }

        if (!result.isSuccess) {
            logFailure("folder fetch", result)
            if (result.code == ResultCode.FILE_NOT_FOUND) {
                removeLocalFolder(folder)
            }
            return result
        }

        val syncResult = syncLocalFolderWithRemote(client, remotePath, result)
        if (!syncResult.isSuccess) {
            return syncResult
        }

        if (cancellationRequested.get()) {
            return RemoteOperationResult(OperationCancelledException())
        }

        if (contentSyncConflicts.get() > 0 || contentSyncFailures.get() > 0) {
            return RemoteOperationResult(ResultCode.SYNC_CONFLICT)
        }

        return result
    }

    private fun removeLocalFolder(folder: OCFile) {
        if (storageManager.isPendingOfflineCreation(folder)) {
            Log_OC.d(TAG, "[$folderPath] not on server, kept locally: pending offline creation")
            return
        }

        if (!storageManager.fileExists(folder.fileId)) return

        val accountSavePath = FileStorageUtils.getSavePath(user.accountName)
        storageManager.removeFolder(
            folder,
            true,
            folder.isDown && folder.storagePath?.startsWith(accountSavePath) == true
        )
        Log_OC.d(TAG, "[$folderPath] not on server, removed locally")
    }

    private fun syncLocalFolderWithRemote(
        client: OwnCloudClient,
        remotePath: String,
        result: RemoteOperationResult<Any>
    ): RemoteOperationResult<Any> {
        val folder = storageManager.getFileByPath(remotePath)
        localFolder = folder
        if (folder == null) {
            Log_OC.e(TAG, "[$folderPath] missing in database, sync aborted")
            return result
        }

        val remoteFolderAndChildren = result.data
        val remoteFolder = FileStorageUtils.fillOCFile(remoteFolderAndChildren[0] as RemoteFile?).apply {
            parentId = folder.parentId
            fileId = folder.fileId
        }

        contentSyncOperations.clear()

        val encryptedAncestor = FileStorageUtils.checkEncryptionStatus(folder, storageManager)
        folder.apply {
            isEncrypted = encryptedAncestor
            permissions = remoteFolder.permissions
            richWorkspace = remoteFolder.richWorkspace
            etag = remoteFolder.etag
            fileLength = remoteFolder.fileLength
        }

        val metadataResult = if (folder.isEncrypted) {
            GetMetadataRemoteOperation(folder.localId).execute(client)
        } else {
            null
        }

        if (metadataResult != null && !metadataResult.isSuccess) {
            logFailure("metadata fetch", metadataResult)
            return RemoteOperationResult(metadataResult.code)
        }

        val metadata = metadataResult?.let {
            EncryptionUtils.decryptFolderMetadataResponse(it.resultData, folder, client, context, user)
        }

        if (folder.isEncrypted) {
            val metadataState = if (metadata == null) "unavailable" else "downloaded"
            Log_OC.d(TAG, "[$folderPath] encrypted folder, metadata $metadataState")
        }

        val capability = CapabilityUtils.getCapability(context)
        check(!isV2Plus(capability) || !encryptedAncestor || metadata != null) { "metadata is null!" }

        val e2eVersion = storageManager.getE2EEVersionObject(user)
        val localFilesByRemotePath = prefillLocalFilesMap(metadata, storageManager.getFolderContent(folder, false))
        if (metadata is DecryptedFolderMetadataFile) {
            folder.setE2eCounter(metadata.metadata.counter)
        }

        val childCount = remoteFolderAndChildren.size - 1
        val updatedFiles = (1..childCount).mapTo(ArrayList(childCount)) { index ->
            mergeRemoteChild(
                remoteFolderAndChildren[index] as RemoteFile?,
                folder,
                localFilesByRemotePath,
                metadata,
                e2eVersion
            )
        }

        applyDecryptedMetadata(folder, metadata, e2eVersion)

        UnifiedShareSharees.fillBlocking(user, updatedFiles)

        if (cancellationRequested.get()) {
            Log_OC.d(TAG, "[$folderPath] cancelled, database not updated")
            return result
        }

        storageManager.saveFolder(remoteFolder, updatedFiles, localFilesByRemotePath.values)
        children = updatedFiles

        val outdatedThumbnails = updatedFiles.count { it.isUpdateThumbnailNeeded }
        Log_OC.d(
            TAG,
            "[$folderPath] saved ${updatedFiles.size} children, ${localFilesByRemotePath.size} missing on server, " +
                "$outdatedThumbnails thumbnails outdated, ${contentSyncOperations.size} queued for content sync"
        )

        return result
    }

    private fun mergeRemoteChild(
        remoteChild: RemoteFile?,
        folder: OCFile,
        localFilesByRemotePath: MutableMap<String, OCFile>,
        metadata: Any?,
        e2eVersion: E2EVersion
    ): OCFile {
        val remoteFile = FileStorageUtils.fillOCFile(remoteChild)
        val updatedFile = FileStorageUtils.fillOCFile(remoteChild).apply { parentId = folder.fileId }
        val localFile = localFilesByRemotePath.remove(remoteFile.remotePath)
            ?: storageManager.getFileByPath(updatedFile.remotePath)

        updatedFile.lastSyncDateForProperties = currentSyncTime

        val localImageDimension = localFile?.imageDimension
        if (!updatedFile.isUpdateThumbnailNeeded && localImageDimension != null) {
            updatedFile.imageDimension = localImageDimension
        }

        applyLocalState(remoteFile, localFile, updatedFile, folder)
        FileStorageUtils.searchForLocalFileInDefaultPath(updatedFile, user.accountName)

        applyDecryptedMetadata(updatedFile, metadata, e2eVersion)
        if (metadata is DecryptedFolderMetadataFile && localFile != null) {
            updatedFile.setE2eCounter(localFile.e2eCounter)
        }

        val isEncrypted = updatedFile.isEncrypted || folder.isEncrypted
        updatedFile.isEncrypted = isEncrypted
        updatedFile.isReadOnly = localFile?.isReadOnly == true

        if (syncChangedDownloadedFiles && !isEncrypted && localFile.isDownloadedFileChanged(remoteFile)) {
            contentSyncOperations.add(
                SynchronizeFileOperation(updatedFile, remoteFile, user, true, context, storageManager, true)
            )
        }

        return updatedFile
    }

    private fun applyDecryptedMetadata(file: OCFile, metadata: Any?, e2eVersion: E2EVersion) {
        if (isV1(e2eVersion) && metadata is DecryptedFolderMetadataFileV1) {
            updateFileNameForEncryptedFileV1(storageManager, metadata, file)
        } else if (metadata is DecryptedFolderMetadataFile) {
            updateFileNameForEncryptedFile(storageManager, metadata, file)
        }
    }

    private fun applyLocalState(remoteFile: OCFile, localFile: OCFile?, updatedFile: OCFile, folder: OCFile) {
        if (localFile == null) {
            updatedFile.etag = ""
        } else {
            copyLocalState(remoteFile, localFile, updatedFile, folder)
        }

        updatedFile.etagOnServer = remoteFile.etag
    }

    private fun copyLocalState(remoteFile: OCFile, localFile: OCFile, updatedFile: OCFile, folder: OCFile) {
        updatedFile.apply {
            fileId = localFile.fileId
            lastSyncDateForData = localFile.lastSyncDateForData
            internalFolderSyncTimestamp = localFile.internalFolderSyncTimestamp
            modificationTimestampAtLastSyncForData = localFile.modificationTimestampAtLastSyncForData
            storagePath = storagePathFor(localFile, folder)

            if (!isFolder && localFile.isDown && !etag.equals(localFile.etag)) {
                etagInConflict = etag
            }

            etag = localFile.etag

            if (isFolder) {
                fileLength = remoteFile.fileLength
                mountType = remoteFile.mountType
            } else if (remoteFolderChanged &&
                remoteFile.matchesMimeType(MimeTypeUtil::isImage) &&
                remoteFile.modificationTimestamp != localFile.modificationTimestamp
            ) {
                isUpdateThumbnailNeeded = true
            }

            isSharedViaLink = localFile.isSharedViaLink
            isSharedWithSharee = localFile.isSharedWithSharee
        }
    }

    private fun storagePathFor(localFile: OCFile, folder: OCFile): String? {
        if (!localFile.isEncrypted) return localFile.storagePath

        val folderStoragePath = folder.storagePath
            ?: return FileStorageUtils.getDefaultSavePathFor(user.accountName, folder) + localFile.fileName

        return folderStoragePath + OCFile.PATH_SEPARATOR + localFile.fileName
    }

    private fun runContentSynchronizations() {
        for (operation in contentSyncOperations) {
            val result = operation.execute(context)
            when {
                result.isSuccess -> operation.printSuccess()

                result.code == ResultCode.SYNC_CONFLICT -> {
                    operation.printConflict()
                    contentSyncConflicts.incrementAndGet()
                }

                else -> {
                    operation.printFailure()
                    contentSyncFailures.incrementAndGet()
                    logFailure("content sync", result)
                }
            }
        }

        if (contentSyncOperations.isEmpty()) return

        Log_OC.d(
            TAG,
            "[$folderPath] content sync done: ${contentSyncOperations.size} files, " +
                "${contentSyncConflicts.get()} conflicts, ${contentSyncFailures.get()} failed"
        )
    }

    private fun sendLocalBroadcast(event: String, folderRemotePath: String?, result: RemoteOperationResult<Any>) {
        Log_OC.d(TAG, "[$folderRemotePath] broadcast ${event.substringAfterLast('.')}")

        val dataHolderUtil = DataHolderUtil.getInstance()
        val dataHolderItemId = dataHolderUtil.nextItemId()
        dataHolderUtil.save(dataHolderItemId, result)

        val intent = Intent(event).apply {
            putExtra(FileSyncAdapter.EXTRA_ACCOUNT_NAME, user.accountName)
            folderRemotePath?.let { putExtra(FileSyncAdapter.EXTRA_FOLDER_PATH, it) }
            putExtra(FileSyncAdapter.EXTRA_RESULT, dataHolderItemId)
            setPackage(context.packageName)
        }

        LocalBroadcastManager.getInstance(context.applicationContext).sendBroadcast(intent)
    }

    companion object {
        private val TAG: String = RefreshFolderOperation::class.java.simpleName
        private val GSON = Gson()

        @JvmField
        val EVENT_SINGLE_FOLDER_CONTENTS_SYNCED: String =
            RefreshFolderOperation::class.java.name + ".EVENT_SINGLE_FOLDER_CONTENTS_SYNCED"

        @JvmField
        val EVENT_SINGLE_FOLDER_SHARES_SYNCED: String =
            RefreshFolderOperation::class.java.name + ".EVENT_SINGLE_FOLDER_SHARES_SYNCED"

        fun getDecryptedFolderMetadata(
            encryptedAncestor: Boolean,
            localFolder: OCFile,
            client: OwnCloudClient?,
            user: User?,
            context: Context?
        ): Any? = if (encryptedAncestor) {
            EncryptionUtils.downloadFolderMetadata(localFolder, client, context, user)
        } else {
            null
        }

        fun updateFileNameForEncryptedFileV1(
            storageManager: FileDataStorageManager,
            metadata: DecryptedFolderMetadataFileV1,
            updatedFile: OCFile
        ) {
            try {
                val decryptedFile = metadata.files[updatedFile.fileName]
                if (decryptedFile == null) {
                    logMissingDecryptedMetadata(updatedFile)
                    return
                }

                val encrypted = decryptedFile.encrypted
                val mimetype = if (updatedFile.isFolder) MimeType.DIRECTORY else encrypted.mimetype
                setMimeTypeAndDecryptedRemotePath(updatedFile, storageManager, encrypted.filename, mimetype)
            } catch (_: NullPointerException) {
                logMissingDecryptedMetadata(updatedFile)
            }
        }

        fun updateFileNameForEncryptedFile(
            storageManager: FileDataStorageManager,
            metadata: DecryptedFolderMetadataFile,
            updatedFile: OCFile
        ) {
            try {
                if (updatedFile.isFolder) {
                    val decryptedFileName = metadata.metadata.folders[updatedFile.fileName]
                    setMimeTypeAndDecryptedRemotePath(
                        updatedFile,
                        storageManager,
                        decryptedFileName,
                        MimeType.DIRECTORY
                    )
                    return
                }

                val decryptedFile = metadata.metadata.files[updatedFile.fileName]
                if (decryptedFile == null) {
                    logMissingDecryptedMetadata(updatedFile)
                    return
                }

                setMimeTypeAndDecryptedRemotePath(
                    updatedFile,
                    storageManager,
                    decryptedFile.filename,
                    decryptedFile.mimetype
                )
            } catch (_: NullPointerException) {
                logMissingDecryptedMetadata(updatedFile)
            }
        }

        fun prefillLocalFilesMap(metadata: Any?, localFiles: List<OCFile>): MutableMap<String, OCFile> =
            localFiles.associateByTo(Maps.newHashMapWithExpectedSize(localFiles.size)) { file ->
                localFilesMapKey(file, metadata != null)
            }

        private fun localFilesMapKey(file: OCFile, hasMetadata: Boolean): String {
            if (!hasMetadata) return file.remotePath

            val remotePath = file.parentRemotePath + file.encryptedFileName
            return if (file.isFolder && !remotePath.endsWith(OCFile.PATH_SEPARATOR)) {
                remotePath + OCFile.PATH_SEPARATOR
            } else {
                remotePath
            }
        }

        private fun setMimeTypeAndDecryptedRemotePath(
            updatedFile: OCFile,
            storageManager: FileDataStorageManager,
            decryptedFileName: String?,
            mimetype: String?
        ) {
            val parentFile = storageManager.getFileById(updatedFile.parentId)
            if (parentFile == null) {
                logMissingDecryptedMetadata(updatedFile)
                return
            }

            val decryptedRemotePath = if (decryptedFileName != null) {
                parentFile.decryptedRemotePath + decryptedFileName
            } else {
                parentFile.remotePath + updatedFile.fileName
            }

            updatedFile.decryptedRemotePath = if (updatedFile.isFolder) {
                decryptedRemotePath + OCFile.PATH_SEPARATOR
            } else {
                decryptedRemotePath
            }

            updatedFile.mimeType = when {
                !mimetype.isNullOrEmpty() -> mimetype
                updatedFile.isFolder -> MimeType.DIRECTORY
                else -> MimeType.FILE
            }
        }

        private fun logMissingDecryptedMetadata(file: OCFile) {
            Log_OC.e(TAG, "E2E metadata missing for file ${file.fileId}, decrypted name not set")
        }
    }
}
