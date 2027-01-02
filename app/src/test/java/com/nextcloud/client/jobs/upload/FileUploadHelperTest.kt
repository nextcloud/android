/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.jobs.upload

import com.nextcloud.client.account.User
import com.nextcloud.client.database.dao.UploadDao
import com.nextcloud.client.database.entity.UploadEntity
import com.nextcloud.client.database.entity.toUploadEntity
import com.nextcloud.model.OCUploadLocalPathData
import com.nextcloud.utils.autoRename.AutoRename
import com.owncloud.android.MainApp
import com.owncloud.android.db.OCUpload
import com.owncloud.android.operations.UploadFileOperation
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class FileUploadHelperTest {

    companion object {
        private const val ACCOUNT = "user@example.com"
        private const val LOCAL_PATH = "/storage/DCIM/photo.jpg"
        private const val REMOTE_PATH = "/Photos/photo.jpg"
        private const val UPLOAD_ID = 1L
    }

    private val user: User = mockk(relaxed = true) { every { accountName } returns ACCOUNT }
    private val uploadDao: UploadDao = mockk(relaxed = true)
    private lateinit var helper: FileUploadHelper

    @Before
    fun setUp() {
        mockkObject(MainApp.Companion)
        every { MainApp.getAppComponent() } returns mockk(relaxed = true)
        mockkObject(AutoRename)
        every { AutoRename.rename(any(), any(), any()) } answers { firstArg() }

        helper = FileUploadHelper().apply {
            backgroundJobManager = mockk(relaxed = true)
            uploadsStorageManager = mockk(relaxed = true) {
                every { uploadDao } returns this@FileUploadHelperTest.uploadDao
            }
            fileStorageManager = mockk(relaxed = true)
        }
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `manual upload reusing a failed auto upload counts as created by the user`() {
        val autoUpload = OCUpload(LOCAL_PATH, REMOTE_PATH, ACCOUNT).apply {
            uploadId = UPLOAD_ID
            createdBy = UploadFileOperation.CREATED_AS_INSTANT_PICTURE
        }
        every { uploadDao.getUploadByAccountAndPaths(ACCOUNT, LOCAL_PATH, REMOTE_PATH) } returns
            autoUpload.toUploadEntity()
        val saved = slot<UploadEntity>()
        every { uploadDao.insertOrReplace(capture(saved)) } returns UPLOAD_ID

        helper.uploadNewFiles(
            OCUploadLocalPathData.forFile(
                user,
                arrayOf(LOCAL_PATH),
                arrayOf(REMOTE_PATH),
                FileUploadWorker.LOCAL_BEHAVIOUR_FORGET
            )
        )

        assertEquals(UPLOAD_ID.toInt(), saved.captured.id)
        assertEquals(UploadFileOperation.CREATED_BY_USER, saved.captured.createdBy)
    }
}
