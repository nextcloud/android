/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2024 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.jobs.offlineOperations.repository

import com.nextcloud.client.database.entity.OfflineOperationEntity
import com.nextcloud.model.OfflineOperationType
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.utils.MimeType
import com.owncloud.android.utils.MimeTypeUtil

class OfflineOperationsRepository(private val fileDataStorageManager: FileDataStorageManager) :
    OfflineOperationsRepositoryType {

    private val dao = fileDataStorageManager.offlineOperationDao
    private val pathSeparator = '/'

    @Suppress("NestedBlockDepth")
    override fun getAllSubEntities(fileId: Long): List<OfflineOperationEntity> {
        val result = mutableListOf<OfflineOperationEntity>()
        val queue = ArrayDeque<Long>()
        queue.add(fileId)
        val processedIds = mutableSetOf<Long>()

        while (queue.isNotEmpty()) {
            val currentFileId = queue.removeFirst()
            if (currentFileId in processedIds || currentFileId == 1L) continue

            processedIds.add(currentFileId)

            val subDirectories = dao.getSubEntitiesByParentOCFileId(currentFileId)
            result.addAll(subDirectories)

            subDirectories.forEach { subEntity ->
                val parentPath = fileDataStorageManager.getFileById(currentFileId)?.decryptedRemotePath
                val resolvedPath = parentPath?.let { subEntity.getPathInside(it) } ?: subEntity.path
                val ocFile = fileDataStorageManager.getFileByDecryptedRemotePath(subEntity.path)
                    ?: fileDataStorageManager.getFileByDecryptedRemotePath(resolvedPath)
                ocFile?.fileId?.let { newFileId ->
                    if (newFileId != 1L && newFileId !in processedIds) {
                        queue.add(newFileId)
                    }
                }
            }
        }

        return result
    }

    override fun deleteOperation(file: OCFile) {
        if (file.isFolder) {
            getAllSubEntities(file.fileId).forEach {
                dao.delete(it)
            }
        }

        file.decryptedRemotePath?.let {
            dao.deleteByPath(it)
        }

        fileDataStorageManager.removeFile(file, true, true)
    }

    override fun updateNextOperations(operation: OfflineOperationEntity) {
        val fileId = (operation.type as? OfflineOperationType.RenameFile)?.ocFileId
            ?: fileDataStorageManager.getFileByDecryptedRemotePath(operation.path)?.fileId
            ?: return

        getAllSubEntities(fileId)
            .mapNotNull { nextOperation ->
                nextOperation.parentOCFileId?.let { parentId ->
                    fileDataStorageManager.getFileById(parentId)?.let { ocFile ->
                        ocFile.decryptedRemotePath
                            ?.let { parentPath -> nextOperation.getPathInside(parentPath) }
                            ?.let { newPath -> updateOperationPath(newPath, nextOperation) }
                    }
                }
            }
            .forEach { dao.update(it) }
    }

    private fun OfflineOperationEntity.getPathInside(parentPath: String): String? {
        val currentPath = path ?: return null
        val isFolder = currentPath.endsWith(pathSeparator)
        val name = currentPath.removeSuffix(pathSeparator.toString()).substringAfterLast(pathSeparator)
        val suffix = if (isFolder) pathSeparator.toString() else ""
        return parentPath + name + suffix
    }

    private fun updateOperationPath(newPath: String, nextOperation: OfflineOperationEntity): OfflineOperationEntity? {
        if (newPath == nextOperation.path) return null

        val updatedType = when (val currentType = nextOperation.type) {
            is OfflineOperationType.CreateFile -> currentType.copy(remotePath = newPath)
            is OfflineOperationType.CreateFolder -> currentType.copy(path = newPath)
            is OfflineOperationType.RemoveFile -> currentType.copy(path = newPath)
            else -> currentType
        }

        return nextOperation.apply {
            type = updatedType
            path = newPath
        }
    }

    override fun deleteOperationsInsideFolder(folderPath: String): List<Int> {
        val operations = dao.getAllInsideFolder(folderPath)
        operations.forEach { dao.delete(it) }
        return operations.mapNotNull { it.id }
    }

    override fun updateOperationForKeepBoth(operation: OfflineOperationEntity, newPath: String) {
        updateOperationPath(newPath, operation)
        dao.update(operation)
    }

    override fun convertToOCFiles(fileId: Long): List<OCFile> =
        dao.getSubEntitiesByParentOCFileId(fileId).map { entity ->
            OCFile(entity.path).apply {
                mimeType = if (entity.type is OfflineOperationType.CreateFolder) {
                    MimeType.DIRECTORY
                } else {
                    MimeTypeUtil.getMimeTypeFromPath(remotePath)
                }
            }
        }
}
