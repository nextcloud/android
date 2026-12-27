/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.client.database.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nextcloud.client.database.NextcloudDatabase
import com.nextcloud.client.database.entity.FilesystemEntity
import com.nextcloud.client.database.typeConverter.OfflineOperationTypeConverter
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FileSystemDaoTest {

    private lateinit var database: NextcloudDatabase
    private lateinit var dao: FileSystemDao

    @Before
    fun setup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, NextcloudDatabase::class.java)
            .addTypeConverter(OfflineOperationTypeConverter())
            .build()
        dao = database.fileSystemDao()
    }

    @After
    fun cleanup() {
        database.close()
    }

    @Test
    fun returnsOnlyFilesThatReachedTheMinimumAge() = runBlocking {
        insert("old", CUTOFF)
        insert("young", CUTOFF + 1)
        insert("just modified", NOW)

        assertEquals(listOf("old"), eligiblePaths(CUTOFF))
        assertTrue(dao.hasPendingFiles(FOLDER_ID, CUTOFF, NOW))
    }

    @Test
    fun hasNoPendingFilesWhileAllFilesAreTooYoung() = runBlocking {
        insert("young", CUTOFF + 1)

        assertFalse(dao.hasPendingFiles(FOLDER_ID, CUTOFF, NOW))
    }

    @Test
    fun doesNotHoldBackFilesDatedInTheFuture() = runBlocking {
        insert("future", NOW + 1)

        assertEquals(listOf("future"), eligiblePaths(CUTOFF))
        assertTrue(dao.hasPendingFiles(FOLDER_ID, CUTOFF, NOW))
    }

    @Test
    fun returnsAllFilesWithoutMinimumAge() = runBlocking {
        insert("old", CUTOFF)
        insert("just modified", NOW)
        insert("future", NOW + 1)

        assertEquals(listOf("old", "just modified", "future"), eligiblePaths(maxFileTimestamp = NOW))
    }

    private suspend fun eligiblePaths(maxFileTimestamp: Long): List<String?> =
        dao.getAutoUploadFilesEntities(FOLDER_ID, LIMIT, 0, maxFileTimestamp, NOW).map { it.localPath }

    private suspend fun insert(path: String, modified: Long) = dao.insertOrReplace(
        FilesystemEntity(
            id = null,
            localPath = path,
            remotePath = null,
            fileIsFolder = 0,
            fileFoundRecently = NOW,
            fileSentForUpload = 0,
            syncedFolderId = FOLDER_ID,
            crc32 = null,
            fileModified = modified
        )
    )

    companion object {
        private const val FOLDER_ID = "1"
        private const val LIMIT = 50
        private const val NOW = 10_000L
        private const val CUTOFF = 4_000L
    }
}
