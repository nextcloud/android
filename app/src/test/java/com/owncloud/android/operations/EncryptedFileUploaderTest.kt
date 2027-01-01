/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.operations

import android.content.Context
import com.nextcloud.client.account.User
import com.nextcloud.client.database.NextcloudDatabase
import com.nextcloud.client.device.PowerManagementService
import com.nextcloud.client.jobs.upload.FileUploadHelper
import com.nextcloud.client.jobs.upload.FileUploadWorker
import com.nextcloud.client.network.Connectivity
import com.nextcloud.client.network.ConnectivityService
import com.nextcloud.utils.e2ee.E2EVersionHelper
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.datamodel.UploadsStorageManager
import com.owncloud.android.datamodel.e2e.v1.decrypted.DecryptedFolderMetadataFileV1
import com.owncloud.android.datamodel.e2e.v2.decrypted.DecryptedFile
import com.owncloud.android.datamodel.e2e.v2.decrypted.DecryptedFolderMetadataFile
import com.owncloud.android.datamodel.e2e.v2.decrypted.DecryptedMetadata
import com.owncloud.android.db.OCUpload
import com.owncloud.android.files.services.NameCollisionPolicy
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.resources.files.UploadFileRemoteOperation
import com.owncloud.android.utils.EncryptionUtils
import com.owncloud.android.utils.EncryptionUtilsV2
import com.owncloud.android.utils.FileStorageUtils
import io.mockk.MockKMatcherScope
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.spyk
import io.mockk.unmockkAll
import io.mockk.verify
import io.mockk.verifyOrder
import org.apache.commons.httpclient.HttpStatus
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import java.io.File
import java.io.RandomAccessFile
import java.util.Base64
import javax.crypto.Cipher
import android.util.Base64 as AndroidBase64

class EncryptedFileUploaderTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val context: Context = mockk(relaxed = true)
    private val client: OwnCloudClient = mock()
    private val user: User = mockk(relaxed = true) { every { accountName } returns ACCOUNT_NAME }
    private val storageManager: FileDataStorageManager = mockk(relaxed = true)
    private val uploadsStorageManager: UploadsStorageManager = mockk(relaxed = true)
    private val uploadHelper: FileUploadHelper = mockk(relaxed = true)
    private val connectivityService: ConnectivityService = mockk(relaxed = true) {
        every { connectivity } returns Connectivity.CONNECTED_WIFI
        every { isInternetWalled() } returns false
    }
    private val duplicatedFile = OCFile("/encrypted/old-id")
    private val v2Metadata = DecryptedFolderMetadataFile(
        DecryptedMetadata(counter = COUNTER, metadataKey = ByteArray(KEY_SIZE)),
        version = "2.0"
    )
    private val parentFile = OCFile("/encrypted/").apply {
        decryptedRemotePath = PARENT_PATH
        isEncrypted = true
    }

    private lateinit var localFile: File
    private lateinit var encryptedFolder: File
    private var uploadedContent: ByteArray? = null

    @Before
    fun setUp() {
        localFile = temporaryFolder.newFile(FILE_NAME).apply { writeText(CONTENT) }
        encryptedFolder = temporaryFolder.newFolder("encrypted")

        mockkStatic(AndroidBase64::class)
        every { AndroidBase64.encodeToString(any(), any()) } answers {
            Base64.getEncoder().encodeToString(firstArg<ByteArray>())
        }

        mockkStatic(FileStorageUtils::class)
        every { FileStorageUtils.getDefaultSavePathFor(any(), any()) } returns
            File(temporaryFolder.root, "expected.txt").absolutePath
        every { FileStorageUtils.getTemporalEncryptedFolderPath(any()) } returns encryptedFolder.absolutePath
        every { FileStorageUtils.getInternalTemporalPath(any(), any()) } returns
            File(temporaryFolder.root, "temporal").absolutePath
        every { FileStorageUtils.usableSpace } returns Long.MAX_VALUE

        mockkObject(NextcloudDatabase.Companion)
        every { NextcloudDatabase.getInstance(any()) } returns mockk(relaxed = true)

        mockkObject(FileUploadHelper.Companion)
        every { FileUploadHelper.instance() } returns uploadHelper

        mockkObject(E2EVersionHelper)
        every { E2EVersionHelper.isV2Plus(any<Context>()) } returns true

        mockkStatic(EncryptionUtils::class)
        every { EncryptionUtils.downloadFolderMetadata(any(), any(), any(), any()) } returns v2Metadata
        every { EncryptionUtils.lockFolder(any(), any(), any()) } returns TOKEN
        every { EncryptionUtils.unlockFolder(any(), any(), any()) } returns RemoteOperationResult(ResultCode.OK)
        every { EncryptionUtils.unlockFolderV1(any(), any(), any()) } returns RemoteOperationResult(ResultCode.OK)

        mockkConstructor(EncryptionUtilsV2::class)
        every { uploadV2Metadata() } just runs

        mockkConstructor(UploadFileRemoteOperation::class)
        every { anyConstructed<UploadFileRemoteOperation>().execute(client) } answers {
            uploadedContent = encryptedFolder.listFiles()?.single()?.readBytes()
            RemoteOperationResult(ResultCode.OK)
        }

        mockkConstructor(RemoveFileOperation::class)
        every { anyConstructed<RemoveFileOperation>().execute(client) } returns
            RemoteOperationResult<Any>(ResultCode.OK)

        every { storageManager.findDuplicatedFile(any(), any()) } returns duplicatedFile
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `uploaded content decrypts with the key stored in metadata`() {
        val operation = createOperation()

        val result = upload(operation)

        assertTrue(result.isSuccess)
        val (encryptedName, entry) = v2Metadata.metadata.files.entries.single()
        val decoder = Base64.getDecoder()
        val cipher =
            EncryptionUtils.getCipher(Cipher.DECRYPT_MODE, decoder.decode(entry.key), decoder.decode(entry.nonce))
        val content = checkNotNull(uploadedContent)
        assertFalse(content.contentEquals(CONTENT.toByteArray()))
        assertArrayEquals(CONTENT.toByteArray(), cipher.doFinal(content))
        assertArrayEquals(
            content.takeLast(TAG_SIZE).toByteArray(),
            decoder.decode(entry.authenticationTag)
        )
        assertEquals(FILE_NAME, entry.filename)
        assertEquals(parentFile.remotePath + encryptedName, operation.file.remotePath)
        assertTrue(encryptedFolder.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `successful upload locks uploads and unlocks in order`() {
        val operation = createOperation()

        val result = upload(operation)

        assertTrue(result.isSuccess)
        assertEquals(TOKEN, operation.mUpload.folderUnlockToken)
        assertNull(operation.unlockingFolder)
        assertFalse(operation.isUploadInProgress)
        verifyOrder {
            EncryptionUtils.downloadFolderMetadata(parentFile, client, context, user)
            EncryptionUtils.lockFolder(parentFile, client, COUNTER + 1)
            uploadsStorageManager.updateUpload(operation.mUpload)
            anyConstructed<UploadFileRemoteOperation>().execute(client)
            uploadV2Metadata()
            EncryptionUtils.unlockFolder(parentFile, client, TOKEN)
            storageManager.updateE2EECounter(parentFile, v2Metadata)
            uploadsStorageManager.updateDatabaseUploadResult(result, operation)
            operation.handleLocalBehaviour(any(), any(), any(), client)
        }
    }

    @Test
    fun `v1 upload saves v1 metadata and unlocks with v1`() {
        val v1Metadata = DecryptedFolderMetadataFileV1()
        every { E2EVersionHelper.isV2Plus(any<Context>()) } returns false
        every { EncryptionUtils.downloadFolderMetadata(any(), any(), any(), any()) } returns v1Metadata
        every { EncryptionUtils.encryptStringAsymmetric(any(), any<String>()) } returns "encryptedKey"
        every { EncryptionUtils.encryptFolderMetadata(any(), any(), any(), any(), any()) } returns mockk(relaxed = true)
        every { EncryptionUtils.serializeJSON(any(), any()) } returns SERIALIZED_METADATA
        every {
            EncryptionUtils.uploadMetadata(any(), any(), any(), any(), any(), any(), any(), any(), any())
        } just runs
        v1Metadata.metadata.metadataKey = "metadataKey"

        val result = upload(createOperation())

        assertTrue(result.isSuccess)
        assertEquals(FILE_NAME, v1Metadata.files.values.single().encrypted.filename)
        verify(exactly = 1) {
            EncryptionUtils.uploadMetadata(
                parentFile,
                SERIALIZED_METADATA,
                TOKEN,
                client,
                true,
                any(),
                "",
                any(),
                user
            )
        }
        verify(exactly = 1) { EncryptionUtils.unlockFolderV1(parentFile, client, TOKEN) }
        verify(exactly = 0) { EncryptionUtils.unlockFolder(any(), any(), any()) }
    }

    @Test
    fun `overwrite removes the old file after a successful upload`() {
        addExistingFile()

        val result = upload(createOperation())

        assertTrue(result.isSuccess)
        verifyOrder {
            EncryptionUtils.unlockFolder(parentFile, client, TOKEN)
            storageManager.updateE2EECounter(parentFile, v2Metadata)
            anyConstructed<RemoveFileOperation>().execute(client)
        }
    }

    @Test
    fun `overwrite keeps the local file when it is the uploaded one`() {
        addExistingFile()
        duplicatedFile.storagePath = localFile.absolutePath
        every { FileStorageUtils.getDefaultSavePathFor(any(), any()) } returns localFile.absolutePath

        val result = upload(createOperation())

        assertTrue(result.isSuccess)
        assertNull(duplicatedFile.storagePath)
        verify(exactly = 1) { anyConstructed<RemoveFileOperation>().execute(client) }
    }

    @Test
    fun `overwrite keeps the old file when the upload fails`() {
        addExistingFile()
        givenUploadReturns(RemoteOperationResult(ResultCode.QUOTA_EXCEEDED))

        val result = upload(createOperation())

        assertEquals(ResultCode.QUOTA_EXCEEDED, result.code)
        verifyOldFileKeptAndFolderUnlocked()
        verify(exactly = 0) { uploadV2Metadata() }
    }

    @Test
    fun `overwrite keeps the old file when the metadata upload fails`() {
        addExistingFile()
        every { uploadV2Metadata() } throws UploadException("metadata")

        val result = upload(createOperation())

        assertFalse(result.isSuccess)
        verifyOldFileKeptAndFolderUnlocked()
    }

    @Test
    fun `overwrite keeps the old file when the upload is cancelled`() {
        addExistingFile()
        val operation = createOperation()
        every { EncryptionUtils.lockFolder(any(), any(), any()) } answers {
            operation.cancel(ResultCode.USER_CANCELLED)
            TOKEN
        }

        val result = upload(operation)

        assertTrue(result.isCancelled)
        verifyNothingUploaded()
        verifyOldFileKeptAndFolderUnlocked()
    }

    @Test
    fun `folder is unlocked when the token cannot be stored`() {
        every { uploadsStorageManager.updateUpload(any()) } throws IllegalStateException("database")

        val result = upload(createOperation())

        assertFalse(result.isSuccess)
        verifyNothingUploaded()
        verify(exactly = 1) { EncryptionUtils.unlockFolder(parentFile, client, TOKEN) }
    }

    @Test
    fun `nothing is uploaded or unlocked when the folder cannot be locked`() {
        val exception = UploadException("lock")
        every { EncryptionUtils.lockFolder(any(), any(), any()) } throws exception

        val result = upload(createOperation())

        assertSame(exception, result.exception)
        verifyNothingUploaded()
        verify(exactly = 0) { EncryptionUtils.unlockFolder(any(), any(), any()) }
    }

    @Test
    fun `stored token is reused without locking again`() {
        every { uploadV2Metadata(STORED_TOKEN) } just runs

        val result = upload(createOperation(storedToken = STORED_TOKEN))

        assertTrue(result.isSuccess)
        verify(exactly = 0) { EncryptionUtils.lockFolder(any(), any(), any()) }
        verify(exactly = 1) { EncryptionUtils.unlockFolder(parentFile, client, STORED_TOKEN) }
    }

    @Test
    fun `folder is not locked when a condition is not met`() {
        every { connectivityService.connectivity } returns Connectivity.DISCONNECTED

        val result = upload(createOperation())

        assertEquals(ResultCode.NO_NETWORK_CONNECTION, result.code)
        verifyNothingUploaded()
        verify(exactly = 0) { EncryptionUtils.lockFolder(any(), any(), any()) }
    }

    @Test
    fun `folder is not locked when v2 metadata is missing`() {
        every { EncryptionUtils.downloadFolderMetadata(any(), any(), any(), any()) } returns null

        val result = upload(createOperation())

        assertFalse(result.isSuccess)
        verifyNothingUploaded()
        verify(exactly = 0) { EncryptionUtils.lockFolder(any(), any(), any()) }
    }

    @Test
    fun `failed unlock fails the upload and keeps the local counter`() {
        every { EncryptionUtils.unlockFolder(any(), any(), any()) } returns RemoteOperationResult(ResultCode.FORBIDDEN)

        val result = upload(createOperation())

        assertEquals(ResultCode.FORBIDDEN, result.code)
        verify(exactly = 0) { storageManager.updateE2EECounter(any(), any<DecryptedFolderMetadataFile>()) }
    }

    @Test
    fun `precondition failure is saved as conflict`() {
        givenUploadReturns(
            mockk(relaxed = true) {
                every { isSuccess } returns false
                every { httpCode } returns HttpStatus.SC_PRECONDITION_FAILED
            }
        )
        val operation = createOperation()

        val result = upload(operation)

        assertEquals(ResultCode.SYNC_CONFLICT, result.code)
        val file = operation.file
        verify(exactly = 1) { storageManager.saveConflict(file, any()) }
        verify(exactly = 1) { EncryptionUtils.unlockFolder(parentFile, client, TOKEN) }
    }

    @Test
    fun `folder is unlocked when the local file is already locked`() {
        val result = RandomAccessFile(localFile, "rw").use { file ->
            file.channel.lock().use { upload(createOperation()) }
        }

        assertEquals(ResultCode.LOCK_FAILED, result.code)
        verifyNothingUploaded()
        verify(exactly = 1) { EncryptionUtils.unlockFolder(parentFile, client, TOKEN) }
    }

    @Test
    fun `failed temporal copy reports the real error`() {
        assertTrue(localFile.setWritable(false))
        every { FileStorageUtils.usableSpace } returns 0L

        val result = upload(createOperation())

        assertEquals(ResultCode.LOCAL_STORAGE_FULL, result.code)
        verifyNothingUploaded()
        verify(exactly = 1) { EncryptionUtils.unlockFolder(parentFile, client, TOKEN) }
    }

    private fun createOperation(storedToken: String = ""): UploadFileOperation {
        val file = OCFile(PARENT_PATH + FILE_NAME).apply {
            storagePath = localFile.absolutePath
            mimeType = "text/plain"
            isEncrypted = true
        }
        val upload = OCUpload(localFile.absolutePath, PARENT_PATH + FILE_NAME, ACCOUNT_NAME).apply {
            folderUnlockToken = storedToken
        }
        val operation = UploadFileOperation(
            uploadsStorageManager,
            connectivityService,
            mockk<PowerManagementService>(relaxed = true),
            user,
            file,
            upload,
            NameCollisionPolicy.OVERWRITE,
            FileUploadWorker.LOCAL_BEHAVIOUR_FORGET,
            context,
            false,
            false,
            storageManager
        )

        return spyk(operation) {
            every { isChunkedUpload(any()) } returns false
            every { handleLocalBehaviour(any(), any(), any(), any()) } just runs
        }
    }

    private fun upload(operation: UploadFileOperation) = EncryptedFileUploader(operation, client, parentFile).upload()

    private fun addExistingFile() {
        v2Metadata.metadata.files["old-id"] = DecryptedFile(FILE_NAME, "text/plain", "", "", "")
    }

    private fun givenUploadReturns(result: RemoteOperationResult<String>) {
        every { anyConstructed<UploadFileRemoteOperation>().execute(client) } returns result
    }

    private fun MockKMatcherScope.uploadV2Metadata(token: String = TOKEN) =
        anyConstructed<EncryptionUtilsV2>().serializeAndUploadMetadata(
            parentFile,
            v2Metadata,
            token,
            client,
            true,
            context,
            user,
            storageManager
        )

    private fun verifyNothingUploaded() {
        verify(exactly = 0) { anyConstructed<UploadFileRemoteOperation>().execute(client) }
    }

    private fun verifyOldFileKeptAndFolderUnlocked() {
        verify(exactly = 0) { anyConstructed<RemoveFileOperation>().execute(any<OwnCloudClient>()) }
        verify(exactly = 1) { EncryptionUtils.unlockFolder(parentFile, client, TOKEN) }
    }

    companion object {
        private const val ACCOUNT_NAME = "user@example.com"
        private const val PARENT_PATH = "/Secret/"
        private const val FILE_NAME = "note.txt"
        private const val CONTENT = "secret content"
        private const val TOKEN = "token"
        private const val STORED_TOKEN = "storedToken"
        private const val SERIALIZED_METADATA = "{}"
        private const val COUNTER = 5L
        private const val KEY_SIZE = 16
        private const val TAG_SIZE = 16
    }
}
