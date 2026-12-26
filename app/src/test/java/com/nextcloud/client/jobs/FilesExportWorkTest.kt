/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.client.jobs

import android.app.NotificationManager
import android.content.Context
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.nextcloud.client.account.User
import com.nextcloud.client.database.NextcloudDatabase
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.operations.DownloadFileOperation
import com.owncloud.android.ui.helpers.FileOperationsHelper
import com.owncloud.android.utils.FileExportUtils
import com.owncloud.android.utils.theme.ViewThemeUtils
import io.mockk.Called
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException

class FilesExportWorkTest {

    private var notificationManager: NotificationManager? = null

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `empty export request succeeds without any work`() = runTest {
        val result = exportWorker().doWork()

        assertEquals(ListenableWorker.Result.success().javaClass, result.javaClass)
    }

    @Test
    fun `exported local file counts as success`() = runTest {
        mockAvailableSpace()
        val utils = exportUtilsMock()
        val ocFile = ocFile(isDownFlag = true)

        assertTrue(exportWorker().exportOne(null, ocFile, utils))
    }

    @Test
    fun `failed export counts the file as not exported`() = runTest {
        mockAvailableSpace()
        val utils = exportUtilsMock(throwing = IOException("device full"))
        val ocFile = ocFile(isDownFlag = true)

        assertFalse(exportWorker().exportOne(null, ocFile, utils))
    }

    @Test
    fun `stopped worker cancels the local copy mid export`() = runTest {
        mockAvailableSpace()
        val utils = exportUtilsMock(
            throwing = InterruptedIOException("cancelled"),
            captureCancelled = cancelledLambdas
        )
        val ocFile = ocFile(isDownFlag = true)
        val worker = stoppedWorker()

        assertFalse(worker.exportOne(null, ocFile, utils))
        assertTrue(cancelledLambdas.single().invoke())
    }

    @Test
    fun `file without local copy and without client counts as not exported`() = runTest {
        mockAvailableSpace()
        val utils = exportUtilsMock()
        val ocFile = ocFile(isDownFlag = false)

        assertFalse(exportWorker().exportOne(null, ocFile, utils))
        verify { utils wasNot Called }
    }

    @Test
    fun `not enough space skips the export entirely`() = runTest {
        mockAvailableSpace()
        val utils = exportUtilsMock()
        val ocFile = ocFile(isDownFlag = true, databaseLength = Long.MAX_VALUE)

        assertFalse(exportWorker().exportOne(null, ocFile, utils))
        verify { utils wasNot Called }
    }

    @Test
    fun `export after download counts the downloaded file as exported`() = runTest {
        mockAvailableSpace()
        stubDownloadOperation(RemoteOperationResult(RemoteOperationResult.ResultCode.OK))
        val ocFile = ocFile(isDownFlag = false)

        assertTrue(exportWorker().exportOne(Mockito.mock(OwnCloudClient::class.java), ocFile, FileExportUtils()))
    }

    @Test
    fun `download branch passes the worker stop flag into the operation`() = runTest {
        mockAvailableSpace()
        val captured = mutableListOf<(() -> Boolean)?>()
        mockkConstructor(DownloadFileOperation::class)
        every { anyConstructed<DownloadFileOperation>().execute(any<OwnCloudClient>()) } answers {
            RemoteOperationResult<Unit>(RemoteOperationResult.ResultCode.OK)
        }
        every { anyConstructed<DownloadFileOperation>().externalCancellation = captureNullable(captured) } just Runs
        val ocFile = ocFile(isDownFlag = false)
        val worker = stoppedWorker()

        worker.exportOne(Mockito.mock(OwnCloudClient::class.java), ocFile, FileExportUtils())

        assertEquals(1, captured.size)
        assertTrue(captured.single()?.invoke() == true)
    }

    @Test
    fun `failed download counts the file as not exported`() = runTest {
        mockAvailableSpace()
        stubDownloadOperation(RemoteOperationResult(RemoteOperationResult.ResultCode.UNKNOWN_ERROR))
        val ocFile = ocFile(isDownFlag = false)

        assertFalse(exportWorker().exportOne(Mockito.mock(OwnCloudClient::class.java), ocFile, FileExportUtils()))
    }

    @Test
    fun `stopped worker removes the progress notification and shows no summary`() = runTest {
        mockAvailableSpace()
        val nm = mockk<NotificationManager>(relaxed = true)
        notificationManager = nm
        val payload = File.createTempFile("export-payload", ".tmp").apply { writeText("$FILE_ID") }
        mockkObject(NextcloudDatabase.Companion)
        every { NextcloudDatabase.Companion.instance() } returns mockk(relaxed = true)
        mockkConstructor(FileDataStorageManager::class)
        every { anyConstructed<FileDataStorageManager>().getFileById(FILE_ID) } returns ocFile(isDownFlag = true)
        val worker = stoppedWorker(
            data = Data.Builder()
                .putString(FilesExportWork.FILES_TO_DOWNLOAD, payload.path)
                .build()
        )

        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success().javaClass, result.javaClass)
        verify { nm.cancel(any()) }
        verify { nm.notify(any(), any()) wasNot Called }
        payload.delete()
    }

    @Test
    fun `exceptional export stop removes the progress notification and cleans the payload`() = runTest {
        val nm = mockk<NotificationManager>(relaxed = true)
        notificationManager = nm
        val payload = File.createTempFile("export-payload", ".tmp").apply { writeText("$FILE_ID") }
        mockkObject(NextcloudDatabase.Companion)
        every { NextcloudDatabase.Companion.instance() } returns mockk(relaxed = true)
        mockkConstructor(FileDataStorageManager::class)
        every { anyConstructed<FileDataStorageManager>().getFileById(FILE_ID) } returns ocFile(isDownFlag = true)
        val worker = spyk(
            exportWorker(
                Data.Builder()
                    .putString(FilesExportWork.FILES_TO_DOWNLOAD, payload.path)
                    .build()
            )
        )
        coEvery { worker.exportFiles(any(), any()) } throws CancellationException("worker stopped")

        var failure: Throwable? = null
        try {
            worker.doWork()
        } catch (thrown: Throwable) {
            failure = thrown
        }

        assertTrue(failure is CancellationException)
        verify(exactly = 1) { nm.cancel(any()) }
        verify { nm.notify(any(), any()) wasNot Called }
        assertFalse(payload.exists())
    }

    private val cancelledLambdas = mutableListOf<() -> Boolean>()

    private fun exportUtilsMock(
        throwing: IOException? = null,
        captureCancelled: MutableList<() -> Boolean>? = null
    ): FileExportUtils = mockk {
        every {
            exportFile(any(), any(), any(), any(), any(), any(), any())
        } answers {
            captureCancelled?.add(arg<() -> Boolean>(6))
            throwing?.let { throw it }
            Unit
        }
    }

    private fun stubDownloadOperation(result: RemoteOperationResult<Unit>) {
        mockkConstructor(DownloadFileOperation::class)
        every { anyConstructed<DownloadFileOperation>().execute(any<OwnCloudClient>()) } answers { result }
    }

    private fun ocFile(isDownFlag: Boolean, databaseLength: Long = 0L): OCFile = mockk(relaxed = true) {
        every { isDown } returns isDownFlag
        every { fileLength } returns databaseLength
    }

    private fun mockAvailableSpace() {
        mockkObject(FileOperationsHelper.Companion)
        every { FileOperationsHelper.getAvailableSpaceOnDevice() } returns AVAILABLE_SPACE
    }

    private fun stoppedWorker(data: Data = Data.EMPTY): FilesExportWork = spyk(exportWorker(data)) {
        every { isStopped } returns true
    }

    private fun exportWorker(data: Data = Data.EMPTY): FilesExportWork {
        val nm = notificationManager ?: mockk<NotificationManager>(relaxed = true).also { notificationManager = it }
        val context = mockk<Context> {
            every { getSystemService(any()) } returns nm
        }
        val params = mockk<WorkerParameters> { every { inputData } returns data }

        return FilesExportWork(
            context,
            mockk<User>(relaxed = true),
            mockk(relaxed = true),
            mockk<ViewThemeUtils>(relaxed = true),
            params
        )
    }

    private companion object {
        const val AVAILABLE_SPACE = 1000L
        const val FILE_ID = 11L
    }
}
