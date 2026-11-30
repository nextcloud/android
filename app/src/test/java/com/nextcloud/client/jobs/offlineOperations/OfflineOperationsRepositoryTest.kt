/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.client.jobs.offlineOperations

import com.nextcloud.client.database.dao.OfflineOperationDao
import com.nextcloud.client.database.entity.OfflineOperationEntity
import com.nextcloud.client.jobs.offlineOperations.repository.OfflineOperationsRepository
import com.nextcloud.model.OfflineOperationRawType
import com.nextcloud.model.OfflineOperationType
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class OfflineOperationsRepositoryTest {

    @Test
    fun isFolderPathDetectsTrailingSlashFolders() {
        assertTrue(OfflineOperationsWorker.isFolderPath("/Documents/"))
        assertTrue(OfflineOperationsWorker.isFolderPath("/v1.2/"))
        assertFalse(OfflineOperationsWorker.isFolderPath("/Documents/note.txt"))
    }

    @Test
    fun updateNextOperationsUpdatesChildPathsAfterFolderRename() {
        val dao: OfflineOperationDao = mock()
        val storageManager: FileDataStorageManager = mock()
        whenever(storageManager.offlineOperationDao).thenReturn(dao)

        val renamedFolder = OCFile("/NewFolder/").apply {
            fileId = 10L
            decryptedRemotePath = "/NewFolder/"
        }
        val childOperation = OfflineOperationEntity(
            id = 2,
            parentOCFileId = 10L,
            path = "/OldFolder/note.txt",
            type = OfflineOperationType.CreateFile(
                type = OfflineOperationRawType.CreateFile.name,
                localPath = "/local/note.txt",
                remotePath = "/OldFolder/note.txt",
                mimeType = "text/plain"
            ),
            filename = "note.txt",
            createdAt = 1000L,
            modifiedAt = 1L
        )

        whenever(storageManager.getFileByDecryptedRemotePath("/OldFolder/")).thenReturn(null)
        whenever(storageManager.getFileById(10L)).thenReturn(renamedFolder)
        whenever(dao.getSubEntitiesByParentOCFileId(10L)).thenReturn(listOf(childOperation))

        val renameEntity = OfflineOperationEntity(
            id = 1,
            parentOCFileId = 0L,
            path = "/OldFolder/",
            type = OfflineOperationType.RenameFile(
                type = OfflineOperationRawType.RenameFile.name,
                ocFileId = 10L,
                newName = "NewFolder"
            ),
            filename = "NewFolder",
            createdAt = 1000L,
            modifiedAt = 1L
        )

        val repository = OfflineOperationsRepository(storageManager)
        repository.updateNextOperations(renameEntity)

        assertEquals("/NewFolder/note.txt", childOperation.path)
        assertEquals(
            "/NewFolder/note.txt",
            (childOperation.type as OfflineOperationType.CreateFile).remotePath
        )
        verify(dao).update(any())
    }
}
