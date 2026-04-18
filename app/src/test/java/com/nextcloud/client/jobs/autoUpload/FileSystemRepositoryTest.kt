/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.jobs.autoUpload

import android.content.Context
import com.nextcloud.client.database.dao.FileSystemDao
import com.nextcloud.client.database.entity.FilesystemEntity
import com.nextcloud.client.preferences.SubFolderRule
import com.owncloud.android.datamodel.AutoUploadFolder
import com.owncloud.android.datamodel.MediaFolderType
import com.owncloud.android.datamodel.UploadsStorageManager
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32

class FileSystemRepositoryTest {

    companion object {
        private const val FILE_CONTENT = "auto upload content"
        private const val LAST_MODIFIED = 1_000L
        private const val STORED_CRC32 = "123"
    }

    private val dao: FileSystemDao = mockk(relaxed = true)
    private val savedEntity = slot<FilesystemEntity>()

    private lateinit var tempDir: File
    private lateinit var file: File
    private lateinit var folder: AutoUploadFolder
    private lateinit var repository: FileSystemRepository

    @Before
    fun setup() {
        tempDir = Files.createTempDirectory("file_system_repository_test_").toFile()
        file = File(tempDir, "photo.jpg").apply { writeText(FILE_CONTENT) }
        folder = AutoUploadFolder(
            AutoUploadFolder.UNPERSISTED_ID,
            tempDir.absolutePath,
            "",
            false,
            false,
            true,
            false,
            "testAccount",
            1,
            1,
            0,
            true,
            0L,
            MediaFolderType.CUSTOM,
            false,
            SubFolderRule.YEAR_MONTH,
            false,
            AutoUploadFolder.NOT_SCANNED_YET
        )
        repository = FileSystemRepository(
            dao,
            mockk<UploadsStorageManager>(relaxed = true),
            mockk<Context>(relaxed = true)
        )
        coEvery { dao.insertOrReplace(capture(savedEntity)) } just Runs
    }

    @After
    fun cleanup() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `stored crc32 is reused when file is unchanged`() = runTest {
        coEvery { dao.getFileByPathAndFolder(any(), any()) } returns pendingEntity(crc32 = STORED_CRC32)

        repository.insertOrReplace(file.absolutePath, LAST_MODIFIED, null, folder)

        assertEquals(STORED_CRC32, savedEntity.captured.crc32)
    }

    @Test
    fun `crc32 is calculated when none is stored`() = runTest {
        coEvery { dao.getFileByPathAndFolder(any(), any()) } returns pendingEntity(crc32 = null)

        repository.insertOrReplace(file.absolutePath, LAST_MODIFIED, null, folder)

        val expected = CRC32().apply { update(FILE_CONTENT.toByteArray()) }.value.toString()
        assertEquals(expected, savedEntity.captured.crc32)
    }

    private fun pendingEntity(crc32: String?) = FilesystemEntity(
        id = 1,
        localPath = file.absolutePath,
        remotePath = null,
        fileIsFolder = 0,
        fileFoundRecently = 0L,
        fileSentForUpload = 0,
        syncedFolderId = folder.id.toString(),
        crc32 = crc32,
        fileModified = LAST_MODIFIED
    )
}
