/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.operations

import android.content.Context
import com.nextcloud.client.account.User
import com.owncloud.android.datamodel.ArbitraryDataProvider
import com.owncloud.android.datamodel.ArbitraryDataProviderImpl
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.datamodel.e2e.v1.decrypted.DecryptedFolderMetadataFileV1
import com.owncloud.android.datamodel.e2e.v2.decrypted.DecryptedFolderMetadataFile
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.operations.OperationCancelledException
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.utils.EncryptionUtils
import com.owncloud.android.utils.FileExportCopy
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.crypto.Cipher

internal class DownloadFileDecryption(private val user: User, private val file: OCFile, private val savePath: String) {

    private var decryptedTempFile: File? = null

    val decryptedFile: File?
        get() = decryptedTempFile

    fun decrypt(
        client: OwnCloudClient,
        operationContext: Context,
        tmpFile: File,
        deleteTemporaryDownload: (File) -> Unit
    ): RemoteOperationResult<Unit>? {
        val storageManager = FileDataStorageManager(user, operationContext.contentResolver)
        val parent = storageManager.getFileByEncryptedRemotePath(file.parentRemotePath)
        val metadata = EncryptionUtils.downloadFolderMetadata(parent, client, operationContext, user)
        if (metadata == null) {
            deleteTemporaryDownload(tmpFile)
            return RemoteOperationResult(RemoteOperationResult.ResultCode.METADATA_NOT_FOUND)
        }

        val keys = extractEncryptionKeys(metadata)
        if (keys == null) {
            deleteTemporaryDownload(tmpFile)
            return RemoteOperationResult(RemoteOperationResult.ResultCode.METADATA_NOT_FOUND)
        }

        return runCatching {
            decryptToTempFile(
                EncryptionUtils.decodeStringToBase64Bytes(keys.key),
                EncryptionUtils.decodeStringToBase64Bytes(keys.nonce),
                keys.authenticationTag,
                ArbitraryDataProviderImpl(operationContext),
                tmpFile
            )
        }.fold(
            onSuccess = { null },
            onFailure = { exception ->
                deleteTemporaryDownload(tmpFile)
                RemoteOperationResult(exception as? Exception ?: Exception(exception))
            }
        )
    }

    internal fun decryptToTempFile(
        key: ByteArray,
        iv: ByteArray,
        authenticationTag: String?,
        arbitraryDataProvider: ArbitraryDataProvider,
        tmpFile: File
    ): File {
        val decrypted = File.createTempFile(DECRYPTED_PREFIX, DECRYPTED_SUFFIX, requireNotNull(tmpFile.parentFile))

        try {
            val cipher = EncryptionUtils.getCipher(Cipher.DECRYPT_MODE, key, iv)
            EncryptionUtils.decryptFile(cipher, tmpFile, decrypted, authenticationTag, arbitraryDataProvider, user)
            return decrypted.also { decryptedTempFile = it }
        } catch (exception: Exception) {
            deleteOwnFile(decrypted)
            throw exception
        }
    }

    fun replaceDestinationWithDecryptedFile(isCancelled: () -> Boolean = { false }): RemoteOperationResult<Unit>? {
        val decrypted = requireNotNull(decryptedTempFile)
        val destination = File(savePath)

        if (isCancelled()) return RemoteOperationResult(OperationCancelledException())

        val parent = destination.parentFile
        if (parent == null || (!parent.exists() && !parent.mkdirs())) {
            Log_OC.e(TAG, "Could not prepare the destination folder")
            return RemoteOperationResult(RemoteOperationResult.ResultCode.LOCAL_STORAGE_NOT_MOVED)
        }

        val staged = try {
            copyToStagingFile(decrypted, parent, isCancelled)
        } catch (exception: InterruptedIOException) {
            Log_OC.e(TAG, "Replacement cancelled: error=${exception.javaClass.simpleName}")
            return RemoteOperationResult(OperationCancelledException())
        } catch (exception: IOException) {
            Log_OC.e(TAG, "Could not stage the decrypted file: ${exception.javaClass.simpleName}")
            return RemoteOperationResult(RemoteOperationResult.ResultCode.LOCAL_STORAGE_NOT_MOVED)
        }

        if (isCancelled()) {
            deleteOwnFile(staged)
            return RemoteOperationResult(OperationCancelledException())
        }

        return try {
            Files.move(
                staged.toPath(),
                destination.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
            destination.setLastModified(file.modificationTimestamp)
            null
        } catch (exception: IOException) {
            deleteOwnFile(staged)
            Log_OC.e(TAG, "Could not replace the destination: ${exception.javaClass.simpleName}")
            RemoteOperationResult(RemoteOperationResult.ResultCode.LOCAL_STORAGE_NOT_MOVED)
        }
    }

    private fun copyToStagingFile(source: File, parent: File, isCancelled: () -> Boolean): File {
        val staged = File.createTempFile(DECRYPTED_PREFIX, DECRYPTED_SUFFIX, parent)
        try {
            FileInputStream(source).use { input ->
                FileOutputStream(staged).use { output ->
                    FileExportCopy.copyVerified(input, output, source.length(), isCancelled)
                }
            }
            return staged
        } catch (exception: Exception) {
            deleteOwnFile(staged)
            throw exception
        }
    }

    fun cleanup() {
        decryptedTempFile?.let(::deleteOwnFile)
        decryptedTempFile = null
    }

    private fun deleteOwnFile(target: File) {
        if (target.exists() && !target.delete()) {
            Log_OC.e(TAG, "Deletion of the incomplete decrypted file failed")
        }
    }

    private fun extractEncryptionKeys(metadata: Any): EncryptionKeys? = when (metadata) {
        is DecryptedFolderMetadataFile -> metadata.metadata.files[file.encryptedFileName]?.let {
            EncryptionKeys(it.key, it.nonce, it.authenticationTag)
        }

        is DecryptedFolderMetadataFileV1 -> metadata.files[file.encryptedFileName]?.let {
            EncryptionKeys(it.encrypted.key, it.initializationVector, it.authenticationTag)
        }

        else -> null
    }

    private data class EncryptionKeys(val key: String?, val nonce: String?, val authenticationTag: String?)

    companion object {
        private const val DECRYPTED_PREFIX = "decrypted"
        private const val DECRYPTED_SUFFIX = ".tmp"
        private val TAG = DownloadFileDecryption::class.java.simpleName
    }
}
