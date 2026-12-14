/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.asynctasks

import androidx.lifecycle.lifecycleScope
import com.nextcloud.client.account.User
import com.owncloud.android.BuildConfig
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.files.SearchRemoteOperation
import com.owncloud.android.lib.resources.files.model.RemoteFile
import com.owncloud.android.operations.RefreshFolderOperation
import com.owncloud.android.ui.fragment.GalleryFragment
import com.owncloud.android.utils.FileStorageUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.nextcloud.utils.AppConstants.MILLIS_PER_SECOND

class GallerySearchTask(
    private val fragment: GalleryFragment,
    private val user: User,
    private val storageManager: FileDataStorageManager,
    private val endDate: Long,
    private val limit: Int
) {
    companion object {
        private const val NO_TIMESTAMP = -1L
        private const val DATE_FORMAT = "yyyy-MM-dd HH:mm:ss"
        private const val MAX_LIMIT_MULTIPLIER = 32
        private const val PAGE_GROWTH_FACTOR = 2
    }

    fun execute(): Job = fragment.lifecycleScope.launch(Dispatchers.IO) {
        if (!isActive) return@launch

        val context = fragment.context ?: return@launch
        val result = performSearch(context)

        withContext(Dispatchers.Main) {
            fragment.searchCompleted(result)
        }
    }

    private fun performSearch(context: android.content.Context): Result =
        searchPage(context, storageManager.getCapability(user.accountName), limit)

    @Suppress("DEPRECATION")
    private fun searchPage(
        context: android.content.Context,
        ocCapability: com.owncloud.android.lib.resources.status.OCCapability,
        pageLimit: Int
    ): Result {
        logSearchStart(pageLimit)

        val operationResult = buildSearchOperation(ocCapability, pageLimit).execute(user, context)
        if (!operationResult.isSuccess) {
            return Result(operationResult.code, false, false, NO_TIMESTAMP)
        }

        val remoteFiles = operationResult.data.filterIsInstance<RemoteFile>()
        val isPageFull = remoteFiles.size >= pageLimit
        val canGrowPage = pageLimit < limit * MAX_LIMIT_MULTIPLIER
        if (isPageFull && remoteFiles.hasSingleTimestamp() && canGrowPage) {
            return searchPage(context, ocCapability, pageLimit * PAGE_GROWTH_FACTOR)
        }

        return handleSuccess(operationResult.code, remoteFiles, isPageFull)
    }

    private fun buildSearchOperation(
        ocCapability: com.owncloud.android.lib.resources.status.OCCapability,
        pageLimit: Int
    ): SearchRemoteOperation =
        SearchRemoteOperation("", SearchRemoteOperation.SearchType.GALLERY_SEARCH, false, ocCapability).apply {
            limit = pageLimit
            endDate = this@GallerySearchTask.endDate

            // workaround to keep SearchRemoteOperation functioning correctly even if we don't actively use startDate
            startDate = 0L
        }

    private fun logSearchStart(pageLimit: Int) {
        val dateFormat = SimpleDateFormat(DATE_FORMAT, Locale.US)
        Log_OC.d(
            this,
            "Start gallery search since ${dateFormat.format(Date(endDate * MILLIS_PER_SECOND))} with limit: $pageLimit"
        )
    }

    private fun handleSuccess(
        resultCode: RemoteOperationResult.ResultCode,
        remoteFiles: List<RemoteFile>,
        isPageFull: Boolean
    ): Result {
        val lastTimestamp = findLastTimestamp(remoteFiles)
        val isLastTimestampComplete = !isPageFull || remoteFiles.hasSingleTimestamp()
        val syncStartDate = if (isPageFull) lastTimestamp + 1 else lastTimestamp
        val nextEndDate = if (isLastTimestampComplete) lastTimestamp else lastTimestamp + 1

        parseMedia(syncStartDate, endDate, remoteFiles)

        return Result(resultCode, true, remoteFiles.isEmpty(), nextEndDate)
    }

    private fun findLastTimestamp(remoteFiles: List<RemoteFile>): Long =
        remoteFiles.lastOrNull()?.modifiedTimestamp?.div(MILLIS_PER_SECOND) ?: NO_TIMESTAMP

    private fun List<RemoteFile>.hasSingleTimestamp(): Boolean {
        val first = firstOrNull() ?: return false

        return first.modifiedTimestamp / MILLIS_PER_SECOND == last().modifiedTimestamp / MILLIS_PER_SECOND
    }

    /**
     * Sync local media files with theirs remote counterparts for the provided timespan (downloads missing,
     * deletes removed ones, updates metadata).
     *
     * @param startDate start of timespan
     * @param endDate end of timespan
     * @param remoteFiles list of remote files in the folder. Only ones in the provided timespan are taken into
     * consideration.
     */
    private fun parseMedia(startDate: Long, endDate: Long, remoteFiles: List<RemoteFile>) {
        val localFiles = storageManager.getGalleryItems(startDate * MILLIS_PER_SECOND, endDate * MILLIS_PER_SECOND)

        if (BuildConfig.DEBUG) {
            logParseMediaRange(startDate, endDate, localFiles)
        }

        val localFilesMap = RefreshFolderOperation.prefillLocalFilesMap(null, localFiles)

        var filesAdded = 0L
        var filesUpdated = 0L
        var unchangedFiles = 0L

        for (file in remoteFiles) {
            enrichFromLocalStorage(file)
            val ocFile = FileStorageUtils.fillOCFile(file)

            if (BuildConfig.DEBUG) {
                logRemoteFile(ocFile)
            }

            val localFile = localFilesMap.remove(ocFile.remotePath)
            when {
                localFile == null -> {
                    storageManager.saveFile(ocFile)
                    filesAdded++
                }

                localFile.etag != ocFile.etag -> {
                    ocFile.lastSyncDateForData = System.currentTimeMillis()
                    storageManager.saveFile(ocFile)
                    filesUpdated++
                }

                else -> unchangedFiles++
            }
        }

        val filesDeleted = localFilesMap.size.toLong()
        for (file in localFilesMap.values) {
            if (BuildConfig.DEBUG) {
                Log_OC.d(this, "Gallery Sync: File deleted ${file.remotePath}")
            }
            storageManager.removeFile(file, true, true)
        }

        if (BuildConfig.DEBUG) {
            Log_OC.d(
                this,
                "Gallery search result: new: $filesAdded updated: $filesUpdated" +
                    " deleted: $filesDeleted unchanged: $unchangedFiles"
            )
        }
    }

    private fun enrichFromLocalStorage(file: RemoteFile) {
        val existingFile = storageManager.getFileByDecryptedRemotePath(file.remotePath) ?: return
        existingFile.imageDimension?.let { file.imageDimension = it }
        file.localId = existingFile.localId
        file.creationTimestamp = existingFile.creationTimestamp
        file.uploadTimestamp = existingFile.uploadTimestamp
    }

    private fun logParseMediaRange(startDate: Long, endDate: Long, localFiles: List<OCFile>) {
        val dateFormat = SimpleDateFormat(DATE_FORMAT, Locale.US)
        Log_OC.d(
            this,
            "parseMedia - start: ${dateFormat.format(Date(startDate * MILLIS_PER_SECOND))}" +
                " - ${dateFormat.format(Date(endDate * MILLIS_PER_SECOND))}"
        )
        for (localFile in localFiles) {
            Log_OC.d(
                this,
                "local file: modified: ${dateFormat.format(Date(localFile.modificationTimestamp))}" +
                    " path: ${localFile.remotePath}"
            )
        }
    }

    private fun logRemoteFile(ocFile: OCFile) {
        val dateFormat = SimpleDateFormat(DATE_FORMAT, Locale.US)
        Log_OC.d(
            this,
            "remote file: modified: ${dateFormat.format(Date(ocFile.modificationTimestamp))}" +
                " path: ${ocFile.remotePath}"
        )
    }

    data class Result(
        val resultCode: RemoteOperationResult.ResultCode,
        val isSuccess: Boolean,
        val emptySearch: Boolean,
        val nextEndDate: Long
    )
}
