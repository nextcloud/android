/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2025 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.jobs.autoUpload

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.nextcloud.client.core.Clock
import com.nextcloud.client.core.ClockImpl
import com.nextcloud.client.database.dao.FileSystemDao
import com.nextcloud.client.database.entity.FilesystemEntity
import com.nextcloud.client.database.entity.UploadEntity
import com.nextcloud.utils.extensions.getMaxFileTimestamp
import com.nextcloud.utils.extensions.shouldSkipFile
import com.owncloud.android.datamodel.AutoUploadFolder
import com.owncloud.android.datamodel.UploadsStorageManager
import com.owncloud.android.datamodel.UploadsStorageManager.UploadStatus
import com.owncloud.android.db.OCUpload
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.utils.AutoUploadFolderUtils
import java.io.File
import java.util.zip.CRC32
import com.nextcloud.utils.AppConstants.BYTES_PER_KB
import com.nextcloud.utils.AppConstants.MILLIS_PER_SECOND
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

@Suppress("NestedBlockDepth", "MagicNumber")
class FileSystemRepository(
    private val dao: FileSystemDao,
    private val uploadsStorageManager: UploadsStorageManager,
    private val context: Context,
    private val clock: Clock = ClockImpl()
) {
    private val syncFolderHelper = SyncFolderHelper(context)

    companion object {
        private const val TAG = "FilesystemRepository"
        const val BATCH_SIZE = 50

        private const val CRC32_BUFFER_SIZE = 64 * BYTES_PER_KB
        private const val MAX_PARALLEL_CRC32_READS = 2
        private val crc32Dispatcher = Dispatchers.IO.limitedParallelism(MAX_PARALLEL_CRC32_READS)
    }

    suspend fun isBelongToAnyAutoFolder(localPath: String): Boolean = dao.isBelongToAnyAutoFolder(localPath)

    suspend fun deleteAutoUploadAndUploadEntity(
        syncedFolder: AutoUploadFolder,
        localPath: String,
        entity: FilesystemEntity
    ) {
        Log_OC.d(TAG, "deleting auto upload entity and upload entity")
        val accountName = syncedFolder.account ?: return

        val file = File(localPath)
        val remotePath = syncFolderHelper.getAutoUploadRemotePath(syncedFolder, file)
        uploadsStorageManager.uploadDao.deleteByRemotePathAndAccountName(
            remotePath = remotePath,
            accountName = accountName
        )
        dao.delete(entity)
    }

    suspend fun hasPendingFiles(syncedFolder: AutoUploadFolder): Boolean {
        val now = clock.currentTime
        return dao.hasPendingFiles(syncedFolder.id.toString(), syncedFolder.getMaxFileTimestamp(now), now)
    }

    suspend fun deleteByLocalPathAndId(path: String, id: Int) {
        dao.deleteByLocalPathAndId(path, id)
    }

    suspend fun getFilePathsWithIds(syncedFolder: AutoUploadFolder, lastId: Int): List<Pair<String, Int>> {
        val syncedFolderId = syncedFolder.id.toString()
        Log_OC.d(TAG, "Fetching candidate files for syncedFolderId = $syncedFolderId")

        // The age is deliberately not checked again later: once a file is picked for upload, editing it does not
        // restart the wait.
        val now = clock.currentTime
        val entities = dao.getAutoUploadFilesEntities(
            syncedFolderId,
            BATCH_SIZE,
            lastId,
            syncedFolder.getMaxFileTimestamp(now),
            now
        )
        val filtered = mutableListOf<Pair<String, Int>>()

        for (entity in entities) {
            val file = AutoUploadFolderUtils.validateForAutoUpload(entity.localPath)
            if (file == null) {
                deleteAutoUploadAndUploadEntity(syncedFolder, entity.localPath ?: "", entity)
                continue
            }

            Log_OC.d(TAG, "Adding path to upload: ${entity.localPath}")

            if (entity.id != null) {
                filtered.add(entity.localPath!! to entity.id)
            } else {
                Log_OC.w(TAG, "cant adding path to upload, id is null")
            }
        }

        return filtered
    }

    suspend fun updateRemotePath(upload: OCUpload, syncedFolder: AutoUploadFolder) {
        val syncedFolderIdStr = syncedFolder.id.toString()

        try {
            dao.updateRemotePath(remotePath = upload.remotePath, localPath = upload.localPath, syncedFolderIdStr)
            Log_OC.d(
                TAG,
                "file system entity remote path updated. remotePath: ${upload.remotePath}, localPath: " +
                    "${upload.localPath} for syncedFolderId=$syncedFolderIdStr"
            )
        } catch (e: Exception) {
            Log_OC.e(TAG, "updateRemotePath(): ${e.message}", e)
        }
    }

    suspend fun markFileAsHandled(localPath: String, syncedFolder: AutoUploadFolder) {
        val syncedFolderIdStr = syncedFolder.id.toString()

        try {
            dao.markFileAsUploaded(localPath, syncedFolderIdStr)
            Log_OC.d(TAG, "Marked file as uploaded: $localPath for syncedFolderId=$syncedFolderIdStr")
        } catch (e: Exception) {
            Log_OC.e(TAG, "markFileAsHandled(): ${e.message}", e)
        }
    }

    suspend fun insertFromMediaStore(syncedFolder: AutoUploadFolder) {
        syncedFolder.type.contentUris.forEach { insertFromUri(it, syncedFolder) }
    }

    suspend fun insertFromUri(uri: Uri, syncedFolder: AutoUploadFolder, checkFileType: Boolean = false): Unit =
        withContext(
            Dispatchers.IO
        ) {
            val projection = arrayOf(
                MediaStore.MediaColumns.DATA,
                MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.MediaColumns.DATE_ADDED
            )

            var syncedPath = syncedFolder.localPath
            if (syncedPath.isNullOrEmpty()) {
                Log_OC.w(TAG, "Synced folder path is null or empty")
                return@withContext
            }

            if (!syncedPath.endsWith(File.separator)) {
                syncedPath += File.separator
            }

            val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                "${MediaStore.MediaColumns.DATA} LIKE ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
            } else {
                "${MediaStore.MediaColumns.DATA} LIKE ?"
            }
            val selectionArgs = arrayOf("$syncedPath%")

            Log_OC.d(TAG, "Querying MediaStore for files in: $syncedPath, uri: $uri")

            val cursor = context.contentResolver.query(
                uri,
                projection,
                selection,
                selectionArgs,
                null
            )

            cursor?.use {
                val idxData = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                val idxModified = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                val idxAdded = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)

                if (idxData == -1) {
                    Log_OC.e(TAG, "MediaStore column DATA missing — cannot process URI: $uri")
                    return@use
                }

                while (cursor.moveToNext()) {
                    val filePath = cursor.getString(idxData)

                    val lastModifiedMs = if (idxModified != -1) {
                        cursor.getLong(idxModified) * MILLIS_PER_SECOND
                    } else {
                        null
                    }

                    val creationTimeMs = if (idxAdded != -1) {
                        cursor.getLong(idxAdded) * MILLIS_PER_SECOND
                    } else {
                        null
                    }

                    Log_OC.d(
                        TAG,
                        "Found file: $filePath (created=$creationTimeMs, modified=$lastModifiedMs)"
                    )

                    insertOrReplace(filePath, lastModifiedMs, creationTimeMs, syncedFolder, checkFileType)
                }
            }
        }

    suspend fun insertOrReplace(
        localPath: String?,
        lastModified: Long?,
        creationTime: Long?,
        syncedFolder: AutoUploadFolder,
        checkFileType: Boolean = false
    ): Unit = withContext(Dispatchers.IO) {
        try {
            val file = AutoUploadFolderUtils.validateForAutoUpload(localPath)
            if (file == null) {
                Log_OC.w(TAG, "file null, cannot insert or replace: $localPath")
                return@withContext
            }

            if (checkFileType && !syncedFolder.isFileInFolderWithCorrectMediaType(file, localPath)) {
                Log_OC.w(TAG, "synced folder not contains typed file: $localPath")
                return@withContext
            }

            val entity = dao.getFileByPathAndFolder(localPath!!, syncedFolder.id.toString())

            val fileModified = (lastModified ?: file.lastModified())
            val hasNotChanged = entity?.fileModified == fileModified
            var fileSentForUpload = entity?.fileSentForUpload == 1

            if (entity != null && hasNotChanged && fileSentForUpload) {
                if (wasUploadFinished(entity, syncedFolder, localPath, file)) {
                    Log_OC.d(TAG, "File hasn't changed since last scan. skipping: $localPath")
                    return@withContext
                }

                Log_OC.w(TAG, "marked as sent but upload never finished, queueing again: $localPath")
                deleteUnfinishedUpload(entity, syncedFolder, localPath, file)

                // the upload never finished, so the checks below must not skip it as an already handled old file
                fileSentForUpload = false
            }

            if (syncedFolder.shouldSkipFile(file, fileModified, creationTime, fileSentForUpload)) {
                return@withContext
            }

            val crc32 = resolveCrc32(entity, hasNotChanged, file)

            if (entity != null && hasSameContent(entity, fileSentForUpload, crc32)) {
                Log_OC.d(TAG, "Only the modification date changed, content is the same. skipping: $localPath")
                dao.insertOrReplace(
                    entity.copy(fileModified = fileModified, fileFoundRecently = System.currentTimeMillis())
                )
                return@withContext
            }

            val newEntity = FilesystemEntity(
                id = entity?.id,
                localPath = localPath,
                remotePath = null, // will be updated later
                fileIsFolder = if (file.isDirectory) 1 else 0,
                fileFoundRecently = System.currentTimeMillis(),
                fileSentForUpload = 0, // Reset to 0 to queue for upload
                syncedFolderId = syncedFolder.id.toString(),
                crc32 = crc32,
                fileModified = fileModified
            )

            Log_OC.d(TAG, "inserting new file system entity: $newEntity")

            dao.insertOrReplace(newEntity)
        } catch (e: Exception) {
            Log_OC.e(TAG, "Failed to insert/update file: $localPath", e)
        }
    }

    private suspend fun wasUploadFinished(
        entity: FilesystemEntity,
        syncedFolder: AutoUploadFolder,
        localPath: String,
        file: File
    ): Boolean = withContext(Dispatchers.IO) {
        val upload = getUpload(entity, syncedFolder, localPath, file) ?: return@withContext true

        upload.status == UploadStatus.UPLOAD_SUCCEEDED.value ||
            upload.status == UploadStatus.UPLOAD_CANCELLED.value
    }

    private suspend fun deleteUnfinishedUpload(
        entity: FilesystemEntity,
        syncedFolder: AutoUploadFolder,
        localPath: String,
        file: File
    ) {
        val accountName = syncedFolder.account ?: return
        val remotePath = getUpload(entity, syncedFolder, localPath, file)?.remotePath ?: return

        uploadsStorageManager.uploadDao.deleteByRemotePathAndAccountName(
            remotePath = remotePath,
            accountName = accountName
        )

        Log_OC.d(TAG, "deleted unfinished upload record of remotePath: $remotePath")
    }

    private suspend fun getUpload(
        entity: FilesystemEntity,
        syncedFolder: AutoUploadFolder,
        localPath: String,
        file: File
    ): UploadEntity? = withContext(Dispatchers.IO) {
        val accountName = syncedFolder.account ?: return@withContext null

        // the entity keeps the path the worker used
        val remotePath = entity.remotePath ?: syncFolderHelper.getAutoUploadRemotePath(syncedFolder, file)

        uploadsStorageManager.uploadDao.getUploadByAccountAndPaths(
            accountName = accountName,
            localPath = localPath,
            remotePath = remotePath
        )
    }

    private suspend fun resolveCrc32(entity: FilesystemEntity?, hasNotChanged: Boolean, file: File): String? =
        if (hasNotChanged && entity?.crc32 != null) entity.crc32 else calculateCrc32(file)?.toString()

    private fun hasSameContent(entity: FilesystemEntity, fileSentForUpload: Boolean, crc32: String?): Boolean =
        fileSentForUpload && crc32 != null && entity.crc32 == crc32

    private suspend fun calculateCrc32(file: File): Long? = withContext(crc32Dispatcher) {
        try {
            file.inputStream().use { input ->
                val crc = CRC32()
                val buffer = ByteArray(CRC32_BUFFER_SIZE)
                var bytesRead: Int
                while (input.read(buffer).also { bytesRead = it } > 0) {
                    ensureActive()
                    crc.update(buffer, 0, bytesRead)
                }

                crc.value
            }
        } catch (_: Exception) {
            null
        }
    }
}
