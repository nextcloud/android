/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.jobs.upload

import android.accounts.AccountManager
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.Data
import androidx.work.WorkerParameters
import com.nextcloud.client.account.User
import com.nextcloud.client.database.NextcloudDatabase
import com.nextcloud.client.jobs.autoUpload.FileSystemRepository
import com.nextcloud.client.jobs.autoUpload.SyncFolderHelper
import com.nextcloud.client.jobs.utils.UploadErrorNotificationManager
import com.nextcloud.client.preferences.SubFolderRule
import com.nextcloud.utils.thumbnail.job.ThumbnailGenerationJob
import com.owncloud.android.datamodel.AutoUploadFolder
import com.owncloud.android.datamodel.MediaFolderType
import com.owncloud.android.datamodel.UploadsStorageManager
import com.owncloud.android.db.OCUpload
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.OwnCloudClientManager
import com.owncloud.android.lib.common.OwnCloudClientManagerFactory
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.operations.UploadFileOperation
import com.owncloud.android.operations.factory.UploadFileOperationFactory
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import java.io.File
import java.util.Optional

class FileUploadWorkerAutoUploadTest {

    companion object {
        private const val ACCOUNT = "user@example.com"
        private const val OTHER_ACCOUNT = "other@example.com"
        private const val REMOTE_PATH = "/Photos/photo.jpg"
        private const val UPLOAD_ID = 1L
        private const val HOUR_MS = 3_600_000L
    }

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val user: User = mockk(relaxed = true) { every { accountName } returns ACCOUNT }
    private val context: Context = mockk(relaxed = true) {
        every { getSystemService(Context.NOTIFICATION_SERVICE) } returns mockk<NotificationManager>(relaxed = true)
    }
    private val client = mock<OwnCloudClient>()
    private val clientManager = mock<OwnCloudClientManager> {
        on { getClientFor(anyOrNull(), anyOrNull()) } doReturn client
    }
    private val uploadsStorageManager: UploadsStorageManager = mockk(relaxed = true)
    private val repository: FileSystemRepository = mockk(relaxed = true)
    private val operation: UploadFileOperation = mockk(relaxed = true)
    private val operationFactory: UploadFileOperationFactory = mockk {
        every { create(any(), any(), any(), any(), any(), any()) } returns operation
    }

    private lateinit var file: File

    @Before
    fun setUp() {
        file = temporaryFolder.newFile("photo.jpg")

        mockkStatic(AccountManager::class, OwnCloudClientManagerFactory::class)
        every { AccountManager.get(any()) } returns mockk(relaxed = true)
        every { OwnCloudClientManagerFactory.getDefaultSingleton() } returns clientManager
        mockkConstructor(
            SyncFolderHelper::class,
            FileUploaderIntents::class,
            UploadNotificationManager::class,
            ThumbnailGenerationJob::class,
            NotificationCompat.Builder::class
        )
        every { anyConstructed<NotificationCompat.Builder>().setSound(any()) } returns mockk()
        every { anyConstructed<SyncFolderHelper>().getAutoUploadRemotePath(any(), any()) } returns REMOTE_PATH
        every { anyConstructed<FileUploaderIntents>().openUploadListIntent(any()) } returns mockk()
        every { anyConstructed<UploadNotificationManager>().prepareForStart(any(), any(), any(), any()) } just Runs
        every { anyConstructed<UploadNotificationManager>().dismissNotification(any<Long>()) } just Runs
        every { anyConstructed<UploadNotificationManager>().dismissErrorNotification() } just Runs
        every { anyConstructed<ThumbnailGenerationJob<File>>().execute(any(), any()) } returns mockk()
        mockkObject(NextcloudDatabase.Companion, UploadErrorNotificationManager)
        every { NextcloudDatabase.instance() } returns mockk(relaxed = true)
        coEvery {
            UploadErrorNotificationManager.handleResult(any(), any(), any(), any(), any(), any())
        } just Runs

        coEvery { repository.isBelongToAnyAutoFolder(any()) } returns true
        every { operation.wasSkipped() } returns false
        every { operation.execute(client) } returns RemoteOperationResult<Any?>(RemoteOperationResult.ResultCode.OK)
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `manual upload of a waiting file is uploaded and marked as handled`() = runTest {
        val folder = folder(minFileAgeMs = HOUR_MS)

        runWorker(listOf(folder))

        assertUploaded()
        coVerify { repository.markFileAsHandled(file.absolutePath, folder) }
    }

    @Test
    fun `manual upload of a file old enough is left to auto upload`() = runTest {
        runWorker(listOf(folder(minFileAgeMs = 0)))

        assertLeftToAutoUpload()
    }

    @Test
    fun `retried auto upload of a waiting file is left to auto upload`() = runTest {
        runWorker(
            listOf(folder(minFileAgeMs = HOUR_MS)),
            createdBy = UploadFileOperation.CREATED_AS_INSTANT_PICTURE
        )

        assertLeftToAutoUpload()
    }

    @Test
    fun `upload skipping the auto upload check is uploaded and marked as handled`() = runTest {
        val folder = folder(minFileAgeMs = 0)

        runWorker(listOf(folder), skipAutoUploadCheck = true)

        assertUploaded()
        coVerify { repository.markFileAsHandled(file.absolutePath, folder) }
    }

    @Test
    fun `manual upload is not left to a disabled folder`() = runTest {
        runWorker(listOf(folder(enabled = false)))

        assertUploaded()
    }

    @Test
    fun `manual upload is not left to a folder of another account`() = runTest {
        runWorker(listOf(folder(account = OTHER_ACCOUNT)))

        assertUploaded()
    }

    @Test
    fun `manual upload is not left to a folder without the file`() = runTest {
        runWorker(listOf(folder(localPath = temporaryFolder.newFolder().absolutePath)))

        assertUploaded()
    }

    @Test
    fun `retried auto upload of a disabled folder is not uploaded`() = runTest {
        runWorker(listOf(folder(enabled = false)), createdBy = UploadFileOperation.CREATED_AS_INSTANT_PICTURE)

        assertLeftToAutoUpload()
    }

    private fun assertUploaded() {
        verify(exactly = 1) { operation.execute(client) }
        coVerify(exactly = 0) { uploadsStorageManager.uploadDao.deleteByRemotePathAndAccountName(any(), any()) }
    }

    private fun assertLeftToAutoUpload() {
        verify(exactly = 0) { operation.execute(client) }
        coVerify { uploadsStorageManager.uploadDao.deleteByRemotePathAndAccountName(REMOTE_PATH, ACCOUNT) }
    }

    private suspend fun runWorker(
        folders: List<AutoUploadFolder>,
        createdBy: Int = UploadFileOperation.CREATED_BY_USER,
        skipAutoUploadCheck: Boolean = false
    ) {
        val upload = OCUpload(file.absolutePath, REMOTE_PATH, ACCOUNT).apply {
            uploadId = UPLOAD_ID
            this.createdBy = createdBy
        }
        every { uploadsStorageManager.getUploadsByIds(any(), ACCOUNT) } returns listOf(upload)

        val input = Data.Builder()
            .putString(FileUploadWorker.ACCOUNT, ACCOUNT)
            .putLongArray(FileUploadWorker.UPLOAD_IDS, longArrayOf(UPLOAD_ID))
            .putInt(FileUploadWorker.CURRENT_BATCH_INDEX, 0)
            .putInt(FileUploadWorker.TOTAL_UPLOAD_SIZE, 1)
            .putBoolean(FileUploadWorker.SKIP_AUTO_UPLOAD_CHECK, skipAutoUploadCheck)
            .build()

        FileUploadWorker(
            uploadsStorageManager,
            mockk(relaxed = true) {
                every { isConnected } returns true
                every { isInternetWalled() } returns false
            },
            mockk(relaxed = true),
            mockk(relaxed = true) { every { getUser(ACCOUNT) } returns Optional.of(user) },
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true) { every { isGlobalUploadPaused } returns false },
            repository,
            mockk(relaxed = true) { every { syncedFolders } returns folders.toMutableList() },
            context,
            operationFactory,
            mockk<WorkerParameters>(relaxed = true) { every { inputData } returns input }
        ).doWork()
    }

    private fun folder(
        minFileAgeMs: Long = 0,
        enabled: Boolean = true,
        account: String = ACCOUNT,
        localPath: String = temporaryFolder.root.absolutePath
    ) = AutoUploadFolder(
        1,
        localPath,
        "/Photos",
        isWifiOnly = false,
        isChargingOnly = false,
        alsoUploadExistingFiles = true,
        isSubfolderByDate = false,
        account = account,
        uploadAction = FileUploadWorker.LOCAL_BEHAVIOUR_FORGET,
        nameCollisionPolicyInt = 0,
        uploadMinFileAgeMs = minFileAgeMs,
        enabled = enabled,
        timestampMs = 0,
        type = MediaFolderType.CUSTOM,
        isHidden = false,
        subfolderRule = SubFolderRule.YEAR_MONTH,
        isExcludeHidden = false,
        lastScanTimestampMs = AutoUploadFolder.NOT_SCANNED_YET
    )
}
