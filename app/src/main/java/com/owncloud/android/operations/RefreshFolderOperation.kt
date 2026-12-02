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
import com.owncloud.android.lib.resources.files.ReadFileRemoteOperation
import com.owncloud.android.lib.resources.files.ReadFolderRemoteOperation
import com.owncloud.android.lib.resources.files.model.RemoteFile
import com.owncloud.android.lib.resources.status.E2EVersion
import com.owncloud.android.lib.resources.users.GetPredefinedStatusesRemoteOperation
import com.owncloud.android.syncadapter.FileSyncAdapter
import com.owncloud.android.utils.DataHolderUtil
import com.owncloud.android.utils.EncryptionUtils
import com.owncloud.android.utils.FileStorageUtils
import com.owncloud.android.utils.MimeType
import com.owncloud.android.utils.MimeTypeUtil
import com.owncloud.android.utils.theme.CapabilityUtils
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@Suppress("TooManyFunctions", "LongParameterList")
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
    private val isMetadataSyncWorkerRunning: Boolean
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

    private val conflictsCounter = AtomicInteger()
    private val failsInKeptInSyncCounter = AtomicInteger()
    private val cancellationRequested = AtomicBoolean(false)
    private val filesToSyncContents = mutableListOf<SynchronizeFileOperation>()

    @Volatile
    private var remoteFolderChanged = false
    private var sharesChanged = false

    val conflictsFound: Int
        get() = conflictsCounter.get()

    val failsInKeptInSyncFound: Int
        get() = failsInKeptInSyncCounter.get()

    @Deprecated("Deprecated in Java")
    override fun run(client: OwnCloudClient): RemoteOperationResult<Any> {
        failsInKeptInSyncCounter.set(0)
        conflictsCounter.set(0)
        forgottenLocalFiles.clear()

        val folder = localFolder
        if (folder == null) {
            Log_OC.e(TAG, "Local folder is null, cannot run refresh folder operation")
            return RemoteOperationResult(ResultCode.FILE_NOT_FOUND)
        }

        val updateAccountMetadata = OCFile.ROOT_PATH == folder.remotePath && !syncFullAccount && !onlyFileMetadata

        var result = checkForChanges(client, folder)
        if (result.isSuccess) {
            result = refreshFolderContent(client, folder, result)
        }

        if (remoteFolderChanged) {
            sendForegroundBroadcast(EVENT_SINGLE_FOLDER_CONTENTS_SYNCED, result)
        }

        val remoteFiles = result.list<RemoteFile>()
        if (remoteFiles.isNotEmpty() && !syncFullAccount && !onlyFileMetadata) {
            sharesChanged = storageManager.saveSharesFromRemoteFile(remoteFiles)
        }

        if (sharesChanged) {
            sendForegroundBroadcast(EVENT_SINGLE_FOLDER_SHARES_SYNCED, result)
        }

        if (updateAccountMetadata) {
            updateOCVersion(client)
            updateUserProfile()
        }

        return result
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
            Log_OC.d(TAG, "💾 Remote folder is not changed, getting folder content from database")
            children = storageManager.getFolderContent(folder, false)
            checkResult
        }

        if (result.isSuccess) {
            startContentSynchronizations()
        } else {
            localFolder!!.etag = ""
        }

        val syncedFolder = localFolder
        if (syncedFolder == null) {
            Log_OC.e(TAG, "Local folder is null, cannot set last sync date nor save file")
            return RemoteOperationResult(ResultCode.FILE_NOT_FOUND)
        }

        syncedFolder.lastSyncDateForData = System.currentTimeMillis()
        storageManager.saveFile(syncedFolder)

        return result
    }

    private fun sendForegroundBroadcast(event: String, result: RemoteOperationResult<Any>) {
        if (syncFullAccount || isMetadataSyncWorkerRunning) return
        val folder = localFolder ?: return

        sendLocalBroadcast(event, folder.remotePath, result)
    }

    private fun updateOCVersion(client: OwnCloudClient) {
        if (UpdateOCVersionOperation(user, context).execute(client).isSuccess) {
            updateCapabilities()
        }
    }

    private fun updateUserProfile() {
        try {
            val nextcloudClient = OwnCloudClientFactory.createNextcloudClient(user, context)
            val result = GetUserProfileOperation(storageManager).execute(nextcloudClient)
            if (result.isSuccess) {
                Log_OC.i(TAG, "Got display name: ${result.resultData}")
            } else {
                Log_OC.w(TAG, "Couldn't update user profile from server")
            }
        } catch (e: AccountNotFoundException) {
            Log_OC.e(this, "Error updating profile", e)
        } catch (e: NullPointerException) {
            Log_OC.e(this, "Error updating profile", e)
        }
    }

    private fun updateCapabilities() {
        val arbitraryDataProvider = ArbitraryDataProviderImpl(context)
        val oldDirectEditingEtag = arbitraryDataProvider.getValue(user, ArbitraryDataProvider.DIRECT_EDITING_ETAG)

        if (!GetCapabilitiesOperation(storageManager).execute(context).isSuccess) {
            Log_OC.w(TAG, "Update Capabilities unsuccessfully")
            return
        }

        val newDirectEditingEtag = storageManager.getCapability(user.accountName).directEditingEtag
        if (!oldDirectEditingEtag.equals(newDirectEditingEtag, ignoreCase = true)) {
            updateDirectEditing(arbitraryDataProvider, newDirectEditingEtag)
        }

        updatePredefinedStatus(arbitraryDataProvider)
    }

    private fun updateDirectEditing(arbitraryDataProvider: ArbitraryDataProviderImpl, newDirectEditingEtag: String?) {
        val result = DirectEditingObtainRemoteOperation().executeNextcloudClient(user, context)
        storeJsonOrDelete(arbitraryDataProvider, ArbitraryDataProvider.DIRECT_EDITING, result)
        arbitraryDataProvider.storeOrUpdateKeyValue(
            user.accountName,
            ArbitraryDataProvider.DIRECT_EDITING_ETAG,
            newDirectEditingEtag
        )
    }

    private fun updatePredefinedStatus(arbitraryDataProvider: ArbitraryDataProviderImpl) {
        val client = try {
            OwnCloudClientFactory.createNextcloudClient(user, context)
        } catch (_: AccountNotFoundException) {
            Log_OC.e(this, "Update of predefined status not possible!")
            return
        } catch (_: NullPointerException) {
            Log_OC.e(this, "Update of predefined status not possible!")
            return
        }

        val result = GetPredefinedStatusesRemoteOperation().execute(client)
        storeJsonOrDelete(arbitraryDataProvider, ArbitraryDataProvider.PREDEFINED_STATUS, result)
    }

    private fun storeJsonOrDelete(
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
            return RemoteOperationResult(ResultCode.OK)
        }

        val remotePath = folder.remotePath
        Log_OC.d(TAG, "Checking changes in ${user.accountName}$remotePath")

        val result = ReadFileRemoteOperation(remotePath).execute(client)
        if (!result.isSuccess) {
            onCheckForChangesFailed(result, folder)
            return result
        }

        @Suppress("DEPRECATION")
        val remoteFolder = FileStorageUtils.fillOCFile(result.data[0] as RemoteFile?)
        val remoteFolderETag = remoteFolder.etag
        if (remoteFolderETag != null) {
            val localFolderEtag = folder.etag
            remoteFolderChanged = remoteFolderETag.eTagChanged(localFolderEtag)
            Log_OC.d(
                TAG,
                "📂 eTag check\n" +
                    "  Path:        ${remoteFolder.remotePath}\n" +
                    "  Local eTag:  $localFolderEtag\n" +
                    "  Remote eTag: $remoteFolderETag\n" +
                    "  Changed:     $remoteFolderChanged"
            )
        } else {
            Log_OC.e(TAG, "Checked ${user.accountName}$remotePath: No ETag received from server")
        }

        Log_OC.i(
            TAG,
            "Checked ${user.accountName}$remotePath : ${if (remoteFolderChanged) "changed" else "not changed"}"
        )

        return RemoteOperationResult(ResultCode.OK)
    }

    private fun onCheckForChangesFailed(result: RemoteOperationResult<Any>, folder: OCFile) {
        if (result.code == ResultCode.FILE_NOT_FOUND) {
            removeLocalFolder(folder)
        }

        val message = "Checked ${user.accountName}${folder.remotePath} : ${result.logMessage}"
        if (result.isException) {
            Log_OC.e(TAG, message, result.exception)
        } else {
            Log_OC.e(TAG, message)
        }
    }

    private fun fetchAndSyncRemoteFolder(client: OwnCloudClient, folder: OCFile): RemoteOperationResult<Any> {
        val remotePath = folder.remotePath
        val result = ReadFolderRemoteOperation(remotePath).execute(client)
        Log_OC.d(TAG, "⬇ eTag is changed or ignored, fetching folder: ${user.accountName}$remotePath")

        if (!result.isSuccess) {
            if (result.code == ResultCode.FILE_NOT_FOUND) {
                removeLocalFolder(folder)
            }
            return result
        }

        synchronizeData(client, remotePath, result)

        if (cancellationRequested.get()) {
            return RemoteOperationResult(OperationCancelledException())
        }

        if (conflictsCounter.get() > 0 || failsInKeptInSyncCounter.get() > 0) {
            return RemoteOperationResult(ResultCode.SYNC_CONFLICT)
        }

        return result
    }

    private fun removeLocalFolder(folder: OCFile) {
        if (storageManager.isPendingOfflineCreation(folder)) {
            Log_OC.d(TAG, "Keeping ${folder.remotePath}, it is not created on the server yet")
            return
        }

        if (!storageManager.fileExists(folder.fileId)) return

        val currentSavePath = FileStorageUtils.getSavePath(user.accountName)
        storageManager.removeFolder(
            folder,
            true,
            folder.isDown && folder.storagePath.startsWith(currentSavePath)
        )
    }

    private fun synchronizeData(client: OwnCloudClient, remotePath: String, result: RemoteOperationResult<Any>) {
        val folder = storageManager.getFileByPath(remotePath)
        localFolder = folder
        if (folder == null) {
            Log_OC.e(TAG, "mLocalFolder cannot be null")
            return
        }

        @Suppress("DEPRECATION")
        val folderAndFiles = result.data
        val remoteFolder = FileStorageUtils.fillOCFile(folderAndFiles[0] as RemoteFile?).apply {
            parentId = folder.parentId
            fileId = folder.fileId
        }

        Log_OC.d(TAG, "Remote folder path: ${folder.remotePath} changed - starting update of local data ")

        filesToSyncContents.clear()

        val encryptedAncestor = FileStorageUtils.checkEncryptionStatus(folder, storageManager)
        folder.apply {
            isEncrypted = encryptedAncestor
            permissions = remoteFolder.permissions
            richWorkspace = remoteFolder.richWorkspace
            etag = remoteFolder.etag
            fileLength = remoteFolder.fileLength
        }

        val metadata = if (folder.isEncrypted) {
            getDecryptedFolderMetadata(encryptedAncestor, folder, client, user, context)
        } else {
            null
        }

        val capability = CapabilityUtils.getCapability(context)
        check(!isV2Plus(capability) || !encryptedAncestor || metadata != null) { "metadata is null!" }

        val e2EVersion = storageManager.getE2EEVersionObject(user)
        val localFilesMap = prefillLocalFilesMap(metadata, storageManager.getFolderContent(folder, false))
        if (metadata is DecryptedFolderMetadataFile) {
            folder.setE2eCounter(metadata.metadata.counter)
        }

        val updatedFiles = (1 until folderAndFiles.size).mapTo(ArrayList(folderAndFiles.size - 1)) { index ->
            mergeRemoteChild(folderAndFiles[index] as RemoteFile?, folder, localFilesMap, metadata, e2EVersion)
        }

        updateDecryptedFileName(folder, metadata, e2EVersion)

        UnifiedShareSharees.fillBlocking(user, updatedFiles)

        if (cancellationRequested.get()) {
            Log_OC.d(TAG, "Refresh of ${folder.remotePath} cancelled, local data is not updated")
            return
        }

        storageManager.saveFolder(remoteFolder, updatedFiles, localFilesMap.values)
        children = updatedFiles
    }

    private fun mergeRemoteChild(
        remote: RemoteFile?,
        folder: OCFile,
        localFilesMap: MutableMap<String, OCFile>,
        metadata: Any?,
        e2EVersion: E2EVersion
    ): OCFile {
        val remoteFile = FileStorageUtils.fillOCFile(remote)
        val updatedFile = FileStorageUtils.fillOCFile(remote).apply { parentId = folder.fileId }
        val localFile = localFilesMap.remove(remoteFile.remotePath)
            ?: storageManager.getFileByPath(updatedFile.remotePath)

        updatedFile.lastSyncDateForProperties = currentSyncTime

        val localImageDimension = localFile?.imageDimension
        if (!updatedFile.isUpdateThumbnailNeeded && localImageDimension != null) {
            updatedFile.imageDimension = localImageDimension
        }

        applyLocalState(remoteFile, localFile, updatedFile, folder)
        FileStorageUtils.searchForLocalFileInDefaultPath(updatedFile, user.accountName)

        updateDecryptedFileName(updatedFile, metadata, e2EVersion)
        if (metadata is DecryptedFolderMetadataFile && localFile != null) {
            updatedFile.setE2eCounter(localFile.e2eCounter)
        }

        val encrypted = updatedFile.isEncrypted || folder.isEncrypted
        updatedFile.isEncrypted = encrypted
        updatedFile.isReadOnly = localFile?.isReadOnly == true

        if (syncChangedDownloadedFiles && !encrypted && localFile.isDownloadedFileChanged(remoteFile)) {
            filesToSyncContents.add(
                SynchronizeFileOperation(updatedFile, remoteFile, user, true, context, storageManager, true)
            )
        }

        return updatedFile
    }

    private fun updateDecryptedFileName(file: OCFile, metadata: Any?, e2EVersion: E2EVersion) {
        if (isV1(e2EVersion) && metadata is DecryptedFolderMetadataFileV1) {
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

    @Suppress("ReplaceCallWithBinaryOperator")
    private fun copyLocalState(remoteFile: OCFile, localFile: OCFile, updatedFile: OCFile, folder: OCFile) {
        updatedFile.fileId = localFile.fileId
        updatedFile.lastSyncDateForData = localFile.lastSyncDateForData
        updatedFile.internalFolderSyncTimestamp = localFile.internalFolderSyncTimestamp
        updatedFile.modificationTimestampAtLastSyncForData = localFile.modificationTimestampAtLastSyncForData
        updatedFile.storagePath = localStoragePath(localFile, folder)

        if (!updatedFile.isFolder && localFile.isDown && !updatedFile.etag.equals(localFile.etag)) {
            updatedFile.etagInConflict = updatedFile.etag
        }

        updatedFile.etag = localFile.etag

        if (updatedFile.isFolder) {
            updatedFile.fileLength = remoteFile.fileLength
            updatedFile.mountType = remoteFile.mountType
        } else if (remoteFolderChanged &&
            remoteFile.matchesMimeType(MimeTypeUtil::isImage) &&
            remoteFile.modificationTimestamp != localFile.modificationTimestamp
        ) {
            updatedFile.isUpdateThumbnailNeeded = true
            Log_OC.d(TAG, "Image ${remoteFile.fileName} updated on the server")
        }

        updatedFile.isSharedViaLink = localFile.isSharedViaLink
        updatedFile.isSharedWithSharee = localFile.isSharedWithSharee
    }

    private fun localStoragePath(localFile: OCFile, folder: OCFile): String? {
        if (!localFile.isEncrypted) return localFile.storagePath

        val folderStoragePath = folder.storagePath
            ?: return FileStorageUtils.getDefaultSavePathFor(user.accountName, folder) + localFile.fileName

        return folderStoragePath + OCFile.PATH_SEPARATOR + localFile.fileName
    }

    private fun startContentSynchronizations() {
        for (operation in filesToSyncContents) {
            val result = operation.execute(context)
            when {
                result.isSuccess -> operation.printSuccess()

                result.code == ResultCode.SYNC_CONFLICT -> {
                    operation.printConflict()
                    conflictsCounter.incrementAndGet()
                }

                else -> {
                    operation.printFailure()
                    failsInKeptInSyncCounter.incrementAndGet()
                    logContentSynchronizationFailure(result)
                }
            }
        }
    }

    private fun logContentSynchronizationFailure(result: RemoteOperationResult<*>) {
        val message = "Error while synchronizing favourites : ${result.getLogMessage(context)}"
        val exception = result.exception
        if (exception == null) {
            Log_OC.e(TAG, message)
            return
        }

        Log_OC.e(TAG, message, exception)
    }

    private fun sendLocalBroadcast(event: String, dirRemotePath: String?, result: RemoteOperationResult<Any>) {
        Log_OC.d(TAG, "Send broadcast $event")

        val dataHolderUtil = DataHolderUtil.getInstance()
        val dataHolderItemId = dataHolderUtil.nextItemId()
        dataHolderUtil.save(dataHolderItemId, result)

        val intent = Intent(event).apply {
            putExtra(FileSyncAdapter.EXTRA_ACCOUNT_NAME, user.accountName)
            dirRemotePath?.let { putExtra(FileSyncAdapter.EXTRA_FOLDER_PATH, it) }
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

        @JvmStatic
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

        @JvmStatic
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

        @JvmStatic
        fun updateFileNameForEncryptedFile(
            storageManager: FileDataStorageManager,
            metadata: DecryptedFolderMetadataFile,
            updatedFile: OCFile
        ) {
            try {
                if (updatedFile.isFolder) {
                    val decryptedFileName = metadata.metadata.folders[updatedFile.fileName]
                    setMimeTypeAndDecryptedRemotePath(updatedFile, storageManager, decryptedFileName, MimeType.DIRECTORY)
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

        @JvmStatic
        @SuppressFBWarnings("OCP")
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

        @SuppressFBWarnings("CE")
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
            Log_OC.e(TAG, "DecryptedMetadata for file ${file.fileId} not found!")
        }
    }
}
