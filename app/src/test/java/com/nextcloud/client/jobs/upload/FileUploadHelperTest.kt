/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Raphael Vieira raphaelecv.projects@gmail.com
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */

package com.nextcloud.client.jobs.upload

import com.nextcloud.client.account.User
import com.nextcloud.client.di.AppComponent
import com.owncloud.android.MainApp
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.db.OCUpload
import com.owncloud.android.lib.common.network.OnDatatransferProgressListener
import com.owncloud.android.operations.UploadFileOperation
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FileUploadHelperTest {

    private lateinit var fileUploadHelper: FileUploadHelper

    @Before
    fun setUp() {
        mockkObject(MainApp)
        val appComponent = mockk<AppComponent>(relaxed = true)
        every { MainApp.getAppComponent() } returns appComponent

        fileUploadHelper = FileUploadHelper()
        FileUploadWorker.activeOperations.clear()
    }

    @After
    fun tearDown() {
        unmockkAll()
        FileUploadWorker.activeOperations.clear()
    }

    @Test
    fun `isUploadingNow returns false for null upload`() {
        assertFalse(fileUploadHelper.isUploadingNow(null))
    }

    @Test
    fun `isUploadingNow returns false when no active operations`() {
        val upload = mockk<OCUpload>()
        every { upload.uploadId } returns 1

        assertFalse(fileUploadHelper.isUploadingNow(upload))
    }

    @Test
    fun `isUploadingNow returns true when remotePath matches`() {
        val accountName = "account"
        val remotePath = "/file.txt"

        val upload = mockk<OCUpload>()
        every { upload.accountName } returns accountName
        every { upload.remotePath } returns remotePath
        every { upload.uploadId } returns 1

        val operation = mockk<UploadFileOperation>()
        val user = mockk<User>()
        every { user.accountName } returns accountName
        every { operation.user } returns user
        every { operation.remotePath } returns remotePath
        every { operation.oldFile } returns null

        FileUploadWorker.activeOperations[1] = operation

        assertTrue(fileUploadHelper.isUploadingNow(upload))
    }

    @Test
    fun `isUploadingNow returns true when old remotePath matches`() {
        val accountName = "account"
        val remotePath = "/file_renamed.txt"
        val oldRemotePath = "/file.txt"

        val upload = mockk<OCUpload>()
        every { upload.accountName } returns accountName
        every { upload.remotePath } returns oldRemotePath
        every { upload.uploadId } returns 1

        val operation = mockk<UploadFileOperation>()
        val user = mockk<User>()
        every { user.accountName } returns accountName
        every { operation.user } returns user
        every { operation.remotePath } returns remotePath

        val oldFile = mockk<OCFile>()
        every { oldFile.remotePath } returns oldRemotePath
        every { operation.oldFile } returns oldFile

        FileUploadWorker.activeOperations[1] = operation

        assertTrue(fileUploadHelper.isUploadingNow(upload))
    }

    @Test
    fun `isUploadingNow returns false when accountName does not match`() {
        val remotePath = "/file.txt"

        val upload = mockk<OCUpload>()
        every { upload.accountName } returns "account1"
        every { upload.remotePath } returns remotePath
        every { upload.uploadId } returns 1

        val operation = mockk<UploadFileOperation>()
        val user = mockk<User>()
        every { user.accountName } returns "account2"
        every { operation.user } returns user
        every { operation.remotePath } returns remotePath
        every { operation.oldFile } returns null

        FileUploadWorker.activeOperations[1] = operation

        assertFalse(fileUploadHelper.isUploadingNow(upload))
    }

    @Test
    fun `isUploadingNow returns false when paths do not match`() {
        val accountName = "account"

        val upload = mockk<OCUpload>()
        every { upload.accountName } returns accountName
        every { upload.remotePath } returns "/other.txt"
        every { upload.uploadId } returns 1

        val operation = mockk<UploadFileOperation>()
        val user = mockk<User>()
        every { user.accountName } returns accountName
        every { operation.user } returns user
        every { operation.remotePath } returns "/file.txt"
        every { operation.oldFile } returns null

        FileUploadWorker.activeOperations[1] = operation

        assertFalse(fileUploadHelper.isUploadingNow(upload))
    }

    @Test
    fun `addUploadTransferProgressListener registers multiple listeners concurrently`() {
        val listener1 = mockk<OnDatatransferProgressListener>()
        val listener2 = mockk<OnDatatransferProgressListener>()
        val key1 = FileUploadHelper.buildRemoteName("user1", "/file1.txt")
        val key2 = FileUploadHelper.buildRemoteName("user1", "/file2.txt")

        fileUploadHelper.addUploadTransferProgressListener(listener1, key1)
        fileUploadHelper.addUploadTransferProgressListener(listener2, key2)

        assertEquals(listener1, FileUploadHelper.mBoundListeners[key1])
        assertEquals(listener2, FileUploadHelper.mBoundListeners[key2])
        assertEquals(2, FileUploadHelper.mBoundListeners.size)
    }

    @Test
    fun `removeUploadTransferProgressListener removes specific listener without affecting others`() {
        val listener1 = mockk<OnDatatransferProgressListener>()
        val listener2 = mockk<OnDatatransferProgressListener>()
        val key1 = FileUploadHelper.buildRemoteName("user1", "/file1.txt")
        val key2 = FileUploadHelper.buildRemoteName("user1", "/file2.txt")

        fileUploadHelper.addUploadTransferProgressListener(listener1, key1)
        fileUploadHelper.addUploadTransferProgressListener(listener2, key2)

        fileUploadHelper.removeUploadTransferProgressListener(listener1, key1)

        assertNull(FileUploadHelper.mBoundListeners[key1])
        assertEquals(listener2, FileUploadHelper.mBoundListeners[key2])
        assertEquals(1, FileUploadHelper.mBoundListeners.size)
    }

    @Test
    fun `removeUploadTransferProgressListener does not remove listener if instances do not match`() {
        val listener1 = mockk<OnDatatransferProgressListener>()
        val listener2 = mockk<OnDatatransferProgressListener>()
        val key = FileUploadHelper.buildRemoteName("user1", "/file1.txt")

        fileUploadHelper.addUploadTransferProgressListener(listener1, key)
        fileUploadHelper.removeUploadTransferProgressListener(listener2, key)

        assertEquals(listener1, FileUploadHelper.mBoundListeners[key])
    }
}
