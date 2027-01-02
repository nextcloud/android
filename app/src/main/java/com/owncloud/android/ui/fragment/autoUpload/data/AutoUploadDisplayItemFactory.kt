/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.fragment.autoUpload.data

import com.nextcloud.client.core.Clock
import com.nextcloud.client.jobs.upload.FileUploadWorker
import com.nextcloud.client.preferences.SubFolderRule
import com.owncloud.android.datamodel.MediaFolder
import com.owncloud.android.datamodel.MediaFolderType
import com.owncloud.android.datamodel.AutoUploadFolder
import com.owncloud.android.files.services.NameCollisionPolicy
import com.owncloud.android.utils.AutoUploadFolderUtils
import java.io.File

class AutoUploadDisplayItemFactory(
    private val clock: Clock,
    private val itemsDisplayedPerFolder: Int,
    private val instantUploadPath: String
) {

    fun createAutoUploadFolderWithoutMediaFolder(syncedFolder: AutoUploadFolder): AutoUploadFolder {
        val localFolder = File(syncedFolder.localPath)
        val files = AutoUploadFolderUtils.getFileList(localFolder)
        return createFromAutoUploadFolder(
            syncedFolder,
            filePaths = getDisplayFilePaths(files),
            folderName = localFolder.name,
            numberOfFiles = files.size.toLong(),
            type = syncedFolder.type
        )
    }

    fun createAutoUploadFolder(syncedFolder: AutoUploadFolder, mediaFolder: MediaFolder): AutoUploadFolder =
        createFromAutoUploadFolder(
            syncedFolder,
            filePaths = mediaFolder.filePaths,
            folderName = mediaFolder.folderName,
            numberOfFiles = mediaFolder.numberOfFiles,
            type = mediaFolder.type ?: syncedFolder.type
        )

    fun createAutoUploadFolderFromMediaFolder(mediaFolder: MediaFolder, accountName: String): AutoUploadFolder =
        AutoUploadFolder(
            AutoUploadFolder.UNPERSISTED_ID,
            mediaFolder.absolutePath,
            "$instantUploadPath/${mediaFolder.folderName}",
            true,
            false,
            true,
            false,
            accountName,
            FileUploadWorker.LOCAL_BEHAVIOUR_FORGET,
            NameCollisionPolicy.ASK_USER.serialize(),
            0,
            false,
            clock.currentTime,
            mediaFolder.type ?: MediaFolderType.CUSTOM,
            false,
            SubFolderRule.YEAR_MONTH,
            false,
            AutoUploadFolder.NOT_SCANNED_YET,
            filePaths = mediaFolder.filePaths,
            folderName = mediaFolder.folderName,
            numberOfFiles = mediaFolder.numberOfFiles
        )

    fun createEmptyCustomFolder(accountName: String): AutoUploadFolder = AutoUploadFolder(
        AutoUploadFolder.UNPERSISTED_ID,
        null,
        null,
        true,
        false,
        true,
        false,
        accountName,
        FileUploadWorker.LOCAL_BEHAVIOUR_FORGET,
        NameCollisionPolicy.ASK_USER.serialize(),
        0,
        true,
        clock.currentTime,
        MediaFolderType.CUSTOM,
        false,
        SubFolderRule.YEAR_MONTH,
        false,
        AutoUploadFolder.NOT_SCANNED_YET
    )

    fun updateAutoUploadFolderItem(item: AutoUploadFolder, syncedFolder: AutoUploadFolder) {
        item.apply {
            id = syncedFolder.id
            localPath = syncedFolder.localPath
            remotePath = syncedFolder.remotePath
            isWifiOnly = syncedFolder.isWifiOnly
            isPluggedInOnly = syncedFolder.isPluggedInOnly
            alsoUploadExistingFiles = syncedFolder.alsoUploadExistingFiles
            isSubfolderByDate = syncedFolder.isSubfolderByDate
            uploadAction = syncedFolder.uploadAction
            nameCollisionPolicyInt = syncedFolder.nameCollisionPolicy.serialize()
            uploadMinFileAgeMs = syncedFolder.uploadMinFileAgeMs
            setEnabled(syncedFolder.isEnabled, syncedFolder.enabledTimestampMs)
            subfolderRule = syncedFolder.subfolderRule
            isExcludeHidden = syncedFolder.isExcludeHidden
        }
    }

    private fun createFromAutoUploadFolder(
        syncedFolder: AutoUploadFolder,
        filePaths: List<String>?,
        folderName: String?,
        numberOfFiles: Long,
        type: MediaFolderType
    ): AutoUploadFolder = AutoUploadFolder(
        syncedFolder.id,
        syncedFolder.localPath,
        syncedFolder.remotePath,
        syncedFolder.isWifiOnly,
        syncedFolder.isPluggedInOnly,
        syncedFolder.alsoUploadExistingFiles,
        syncedFolder.isSubfolderByDate,
        syncedFolder.account,
        syncedFolder.uploadAction,
        syncedFolder.nameCollisionPolicyInt,
        syncedFolder.uploadMinFileAgeMs,
        syncedFolder.isEnabled,
        syncedFolder.enabledTimestampMs,
        type,
        syncedFolder.isHidden,
        syncedFolder.subfolderRule,
        syncedFolder.isExcludeHidden,
        syncedFolder.lastScanTimestampMs,
        filePaths = filePaths,
        folderName = folderName,
        numberOfFiles = numberOfFiles
    )

    private fun getDisplayFilePaths(files: List<File>): List<String>? =
        files.take(itemsDisplayedPerFolder).map { it.absolutePath }.ifEmpty { null }
}
