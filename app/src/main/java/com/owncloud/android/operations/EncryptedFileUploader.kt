/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.operations

import com.nextcloud.utils.AppConstants
import com.nextcloud.utils.e2ee.E2ECounterHelper
import com.nextcloud.utils.e2ee.E2EVersionHelper
import com.nextcloud.utils.extensions.isConflict
import com.owncloud.android.datamodel.ArbitraryDataProviderImpl
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.datamodel.e2e.v1.decrypted.Data
import com.owncloud.android.datamodel.e2e.v1.decrypted.DecryptedFile
import com.owncloud.android.datamodel.e2e.v1.decrypted.DecryptedFolderMetadataFileV1
import com.owncloud.android.datamodel.e2e.v1.decrypted.DecryptedMetadata
import com.owncloud.android.datamodel.e2e.v2.decrypted.DecryptedFolderMetadataFile
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.operations.OperationCancelledException
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.files.ChunkedFileUploadRemoteOperation
import com.owncloud.android.lib.resources.files.UploadFileRemoteOperation
import com.owncloud.android.operations.e2e.E2EClientData
import com.owncloud.android.operations.e2e.E2EData
import com.owncloud.android.operations.e2e.E2EFiles
import com.owncloud.android.utils.EncryptionUtils
import com.owncloud.android.utils.EncryptionUtilsV2
import com.owncloud.android.utils.FileStorageUtils
import com.owncloud.android.utils.FileUtil
import org.apache.commons.httpclient.HttpStatus
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import javax.crypto.Cipher

internal class EncryptedFileUploader(
    private val operation: UploadFileOperation,
    private val client: OwnCloudClient,
    private val parentFile: OCFile
) {
    companion object {
        private const val TAG = "EncryptedFileUploader"
        private const val V1_METADATA_VERSION = 1.2
        private const val READ_WRITE_MODE = "rw"
    }

    private val context = operation.context
    private val user = operation.user
    private val storageManager = operation.storageManager
    private val arbitraryDataProvider = ArbitraryDataProviderImpl(context)
    private val certificate = arbitraryDataProvider.getValue(user.accountName, EncryptionUtils.CERTIFICATE)
    private val files = E2EFiles(parentFile, null, File(operation.originalStoragePath), null, null)

    private lateinit var metadata: Any
    private var isV1MetadataExists = false
    private var folderToken: String? = null
    private var fileChannel: FileChannel? = null
    private var fileLock: FileLock? = null

    fun upload(): RemoteOperationResult<*> {
        var result: RemoteOperationResult<*> = RemoteOperationResult<Any>(ResultCode.UNKNOWN_ERROR)

        try {
            val earlyResult = prepare()
            if (earlyResult != null) {
                result = earlyResult
                return earlyResult
            }

            result = encryptAndUpload()
        } catch (e: FileNotFoundException) {
            Log_OC.e(TAG, "${operation.storagePath} does not exist anymore", e)
            result = RemoteOperationResult<Any>(ResultCode.LOCAL_FILE_NOT_FOUND)
        } catch (e: OverlappingFileLockException) {
            Log_OC.e(TAG, "Overlapping file lock exception", e)
            result = RemoteOperationResult<Any>(ResultCode.LOCK_FAILED)
        } catch (e: Exception) {
            Log_OC.e(TAG, "Encrypted upload failed", e)
            result = RemoteOperationResult<Any>(e)
        } finally {
            result = releaseResources(result)
            operation.uploadsStorageManager.updateDatabaseUploadResult(result, operation)
        }

        handleLocalFiles(result)

        return result
    }

    // region Preparation
    private fun prepare(): RemoteOperationResult<*>? {
        val unmetCondition = operation.uploadFileChecker.checkConditions(
            operation.remotePath,
            files.originalFile,
            operation.isWifiRequired,
            operation.isPluggedInRequired,
            operation.isIgnoringPowerSaveMode
        )
        if (unmetCondition != null) {
            return unmetCondition
        }

        metadata = loadMetadata()
            ?: return RemoteOperationResult<Any>(IllegalStateException("Metadata does not exist"))
        lockFolder()

        val fileNames = operation.uploadFileResolver.getCollidedFileNames(metadata)
        val collisionResult = operation.checkNameCollision(parentFile, client, fileNames, parentFile.isEncrypted)
        if (collisionResult != null) {
            return collisionResult
        }

        return copyToTemporalFileIfNeeded().takeUnless { it.isSuccess }
    }

    private fun loadMetadata(): Any? {
        val downloadedMetadata = EncryptionUtils.downloadFolderMetadata(parentFile, client, context, user)
        val v1Metadata = downloadedMetadata as? DecryptedFolderMetadataFileV1
        isV1MetadataExists = v1Metadata?.metadata != null

        if (E2EVersionHelper.isV2Plus(context)) {
            return downloadedMetadata
        }

        val newMetadata = createV1Metadata()

        return v1Metadata ?: newMetadata
    }

    private fun createV1Metadata(): DecryptedFolderMetadataFileV1 {
        val key = EncryptionUtils.encodeBytesToBase64String(EncryptionUtils.generateKey())
        val decryptedMetadata = DecryptedMetadata().apply {
            version = V1_METADATA_VERSION
            metadataKeys = mutableMapOf()
            metadataKey = EncryptionUtils.encryptStringAsymmetric(key, certificate)
        }

        return DecryptedFolderMetadataFileV1(decryptedMetadata, mutableMapOf())
    }

    private fun lockFolder() {
        val existingToken = operation.mFolderUnlockToken
        if (!existingToken.isNullOrEmpty()) {
            Log_OC.d(TAG, "Reusing existing folder unlock token from previous upload attempt")
            folderToken = existingToken
            return
        }

        val counter = E2ECounterHelper.getCounter(context, parentFile, metadata)
        Log_OC.d(TAG, "Locking folder, counter: $counter")

        val token = EncryptionUtils.lockFolder(parentFile, client, counter)
        folderToken = token
        operation.mUpload.folderUnlockToken = token
        operation.uploadsStorageManager.updateUpload(operation.mUpload)

        Log_OC.d(TAG, "Folder locked successfully, token saved")
    }

    private fun copyToTemporalFileIfNeeded(): RemoteOperationResult<*> {
        val file = operation.file
        file.decryptedRemotePath = parentFile.decryptedRemotePath + files.originalFile.name
        val expectedPath = FileStorageUtils.getDefaultSavePathFor(user.accountName, file)
        files.expectedFile = File(expectedPath)

        return operation.localFileTransfer.copyToTemporalFileIfNeeded(file, files.originalFile, expectedPath)
    }
    // endregion

    // region Upload
    private fun encryptAndUpload(): RemoteOperationResult<*> {
        val lastModifiedTimestamp = files.originalFile.lastModified() / AppConstants.MILLIS_PER_SECOND
        val creationTimestamp = checkNotNull(FileUtil.getCreationTimestamp(files.originalFile)) {
            "creationTimestamp cannot be null"
        }

        val clientData = E2EClientData(client, checkNotNull(folderToken) { "folder is not locked" }, certificate)
        val e2eData = encryptFile()
        files.encryptedTempFile = e2eData.encryptedFile.encryptedFile

        val lockResult = lockLocalFile()
        if (!lockResult.isSuccess) {
            return lockResult
        }

        val size = getLocalFileSize()
        operation.uploadFileResolver.updateSize(size)

        val uploadOperation =
            createUploadOperation(e2eData, clientData.token, lastModifiedTimestamp, creationTimestamp, size)
        val result = execute(uploadOperation)
        if (result.isSuccess) {
            saveMetadata(e2eData, clientData)
        }

        return result
    }

    private fun encryptFile(): E2EData {
        val key = EncryptionUtils.generateKey()
        val iv = EncryptionUtils.randomBytes(EncryptionUtils.ivLength)
        val cipher = EncryptionUtils.getCipher(Cipher.ENCRYPT_MODE, key, iv)
        val encryptedFile = EncryptionUtils.encryptFile(user.accountName, File(operation.storagePath), cipher)

        return E2EData(key, iv, encryptedFile, generateEncryptedFileName())
    }

    private fun generateEncryptedFileName(): String {
        val usedNames = when (val folderMetadata = metadata) {
            is DecryptedFolderMetadataFileV1 -> folderMetadata.files.keys
            is DecryptedFolderMetadataFile -> folderMetadata.metadata.files.keys
            else -> error("Unsupported metadata: ${folderMetadata.javaClass.simpleName}")
        }

        return generateSequence { EncryptionUtils.generateUid() }.first { it !in usedNames }
    }

    private fun createUploadOperation(
        e2eData: E2EData,
        token: String,
        lastModifiedTimestamp: Long,
        creationTimestamp: Long,
        size: Long
    ): UploadFileRemoteOperation {
        val file = operation.file
        val localPath = e2eData.encryptedFile.encryptedFile.absolutePath
        val remotePath = file.parentRemotePath + e2eData.encryptedFileName

        if (!operation.isChunkedUpload(size)) {
            return UploadFileRemoteOperation(
                localPath,
                remotePath,
                file.mimeType,
                file.etagInConflict,
                lastModifiedTimestamp,
                creationTimestamp,
                token,
                operation.mDisableRetries
            )
        }

        return ChunkedFileUploadRemoteOperation(
            localPath,
            remotePath,
            file.mimeType,
            file.etagInConflict,
            lastModifiedTimestamp,
            operation.connectivityService.connectivity.isWifi,
            token,
            creationTimestamp,
            operation.mDisableRetries,
            operation.capabilities.chunkedUploadMaxSize
        )
    }

    private fun execute(uploadOperation: UploadFileRemoteOperation): RemoteOperationResult<*> {
        operation.mUploadOperation = uploadOperation

        val listeners = operation.dataTransferListeners
        synchronized(listeners) {
            listeners.forEach { uploadOperation.addDataTransferProgressListener(it) }
        }

        if (operation.mCancellationRequested.get()) {
            throw OperationCancelledException()
        }

        val result = uploadOperation.execute(client)
        if (!result.isSuccess && result.httpCode == HttpStatus.SC_PRECONDITION_FAILED) {
            return RemoteOperationResult<Any>(ResultCode.SYNC_CONFLICT)
        }

        return result
    }
    // endregion

    // region Metadata
    private fun saveMetadata(e2eData: E2EData, clientData: E2EClientData) {
        operation.file.apply {
            decryptedRemotePath = parentFile.decryptedRemotePath + File(remotePath).name
            remotePath = parentFile.remotePath + e2eData.encryptedFileName
        }

        when (val folderMetadata = metadata) {
            is DecryptedFolderMetadataFileV1 -> saveV1Metadata(folderMetadata, e2eData, clientData)
            is DecryptedFolderMetadataFile -> saveV2Metadata(folderMetadata, e2eData, clientData)
        }
    }

    private fun saveV1Metadata(
        folderMetadata: DecryptedFolderMetadataFileV1,
        e2eData: E2EData,
        clientData: E2EClientData
    ) {
        folderMetadata.files[e2eData.encryptedFileName] = createV1File(e2eData)

        val encryptedMetadata = EncryptionUtils.encryptFolderMetadata(
            folderMetadata,
            clientData.certificate,
            parentFile.localId,
            user,
            arbitraryDataProvider
        )
        val excludeTransient = folderMetadata.metadata.metadataKey != null

        EncryptionUtils.uploadMetadata(
            parentFile,
            EncryptionUtils.serializeJSON(encryptedMetadata, excludeTransient),
            clientData.token,
            clientData.client,
            isV1MetadataExists,
            storageManager.getE2EEVersionObject(user),
            "",
            arbitraryDataProvider,
            user
        )
    }

    private fun createV1File(e2eData: E2EData): DecryptedFile {
        val file = operation.file
        val data = Data().apply {
            filename = file.decryptedFileName
            mimetype = file.mimeType
            key = EncryptionUtils.encodeBytesToBase64String(e2eData.key)
        }

        return DecryptedFile().apply {
            encrypted = data
            initializationVector = EncryptionUtils.encodeBytesToBase64String(e2eData.iv)
            authenticationTag = e2eData.encryptedFile.authenticationTag
        }
    }

    private fun saveV2Metadata(
        folderMetadata: DecryptedFolderMetadataFile,
        e2eData: E2EData,
        clientData: E2EClientData
    ) {
        val encryptionUtils = EncryptionUtilsV2()
        encryptionUtils.addFileToMetadata(
            e2eData.encryptedFileName,
            operation.file,
            e2eData.iv,
            e2eData.encryptedFile.authenticationTag,
            e2eData.key,
            folderMetadata
        )

        encryptionUtils.serializeAndUploadMetadata(
            parentFile,
            folderMetadata,
            clientData.token,
            clientData.client,
            true,
            context,
            user,
            storageManager
        )
    }
    // endregion

    // region Local file
    private fun lockLocalFile(): RemoteOperationResult<*> = try {
        val channel = RandomAccessFile(operation.storagePath, READ_WRITE_MODE).channel
        fileChannel = channel
        fileLock = channel.tryLock()

        RemoteOperationResult<Any>(ResultCode.OK)
    } catch (e: IOException) {
        Log_OC.w(TAG, "Local file cannot be locked, probably on SD card, using a temporal copy: $e")
        copyToTemporalFileAndCheckLock()
    }

    private fun copyToTemporalFileAndCheckLock(): RemoteOperationResult<*> {
        val file = operation.file
        val temporalPath = FileStorageUtils.getInternalTemporalPath(user.accountName, context) + file.remotePath
        val temporalFile = File(temporalPath)
        file.storagePath = temporalPath
        files.temporalFile = temporalFile

        Files.deleteIfExists(temporalFile.toPath())
        val copyResult = operation.localFileTransfer.copy(files.originalFile, temporalFile)
        if (!copyResult.isSuccess) {
            return copyResult
        }

        if (temporalFile.length() != files.originalFile.length()) {
            Log_OC.e(TAG, "Temporal file and original file lengths are not same")
            return RemoteOperationResult<Any>(ResultCode.LOCK_FAILED)
        }

        try {
            RandomAccessFile(temporalFile, READ_WRITE_MODE).use { it.channel.tryLock() }
        } catch (e: FileNotFoundException) {
            Log_OC.e(TAG, "Temporal file cannot be opened", e)
            return RemoteOperationResult<Any>(ResultCode.LOCK_FAILED)
        } catch (e: IOException) {
            Log_OC.w(TAG, "Temporal file cannot be locked: $e")
        }

        return copyResult
    }

    private fun getLocalFileSize(): Long {
        val channelSize = try {
            fileChannel?.size()
        } catch (e: IOException) {
            Log_OC.w(TAG, "Channel size cannot be read: $e")
            null
        }

        return channelSize ?: File(operation.storagePath).length()
    }

    private fun releaseLocalFile() {
        try {
            fileLock?.takeIf { it.isValid }?.release()
        } catch (e: IOException) {
            Log_OC.e(TAG, "Failed to unlock file with path ${operation.storagePath}", e)
        }

        try {
            fileChannel?.close()
        } catch (e: IOException) {
            Log_OC.e(TAG, "Failed to close file channel", e)
        }
    }

    private fun handleLocalFiles(result: RemoteOperationResult<*>) {
        if (result.isSuccess) {
            operation.handleLocalBehaviour(files.temporalFile, files.expectedFile, files.originalFile, client)
        } else if (result.code.isConflict()) {
            storageManager.saveConflict(operation.file, operation.file.etagInConflict)
        }

        files.deleteTemporalFile()
    }
    // endregion

    // region Cleanup
    private fun releaseResources(result: RemoteOperationResult<*>): RemoteOperationResult<*> {
        operation.mUploadStarted.set(false)
        releaseLocalFile()
        files.deleteTemporalFileWithOriginalFileComparison()
        operation.localFileTransfer.deleteTemporalCopyUnlessConflict(result.code)
        operation.logResult(result, operation.storagePath, operation.remotePath)

        val token = folderToken ?: return result
        val unlockResult = unlockFolder(token)
        if (unlockResult.isSuccess) {
            onFolderUnlocked(result)
        }
        files.deleteEncryptedTempFile()

        return if (unlockResult.isSuccess) result else unlockResult
    }

    private fun unlockFolder(token: String): RemoteOperationResult<*> {
        operation.unlockingFolder = parentFile

        return try {
            if (metadata is DecryptedFolderMetadataFileV1) {
                EncryptionUtils.unlockFolderV1(parentFile, client, token)
            } else {
                EncryptionUtils.unlockFolder(parentFile, client, token)
            }
        } catch (e: Exception) {
            Log_OC.e(TAG, "CRITICAL ERROR: Exception during folder unlock", e)
            RemoteOperationResult<Any>(e)
        } finally {
            operation.unlockingFolder = null
        }
    }

    private fun onFolderUnlocked(result: RemoteOperationResult<*>) {
        Log_OC.d(TAG, "Folder successfully unlocked: ${parentFile.fileName}")

        (metadata as? DecryptedFolderMetadataFile)?.let { storageManager.updateE2EECounter(parentFile, it) }

        if (result.isSuccess) {
            operation.duplicatedEncryptedFile?.let { removeReplacedFile(it) }
        }
    }

    private fun removeReplacedFile(replacedFile: OCFile) {
        val replacedLocalFile = File(FileStorageUtils.getDefaultSavePathFor(user.accountName, replacedFile))
        if (replacedLocalFile == files.originalFile) {
            replacedFile.storagePath = null
        }

        val removeResult = RemoveFileOperation(replacedFile, false, user, true, context, storageManager).execute(client)
        if (!removeResult.isSuccess) {
            Log_OC.e(TAG, "Replaced file could not be removed: ${removeResult.logMessage}")
        }
    }
    // endregion
}
