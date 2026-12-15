/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.fragment.autoUpload.data

import androidx.appcompat.app.AppCompatActivity
import com.nextcloud.client.preferences.AppPreferences
import com.nextcloud.utils.extensions.filterEnabledOrWithoutEnabledParent
import com.nextcloud.utils.extensions.sortAutoUploadFolderItems
import com.owncloud.android.datamodel.MediaFolder
import com.owncloud.android.datamodel.MediaFolderType
import com.owncloud.android.datamodel.MediaProvider
import com.owncloud.android.datamodel.AutoUploadFolder
import com.owncloud.android.datamodel.AutoUploadFolderProvider
import com.owncloud.android.utils.AutoUploadFolderUtils
import java.io.File

class AutoUploadItemsLoader(
    private val syncedFolderProvider: AutoUploadFolderProvider,
    private val itemFactory: AutoUploadDisplayItemFactory,
    private val preferences: AppPreferences
) {

    fun load(
        activity: AppCompatActivity,
        perFolderMediaItemLimit: Int,
        currentAccountName: String,
        newItemAccountName: String
    ): List<AutoUploadFolder> {
        val mediaFolders = getMediaFolders(activity, perFolderMediaItemLimit)
        val syncedFolders = getAutoUploadFoldersAndDeleteObsolete(currentAccountName)
        val items = mergeFolderData(syncedFolders, mediaFolders, newItemAccountName)
        return items.sortAutoUploadFolderItems().filterNotNull().filterEnabledOrWithoutEnabledParent()
    }

    private fun getMediaFolders(activity: AppCompatActivity, itemLimit: Int): List<MediaFolder> {
        val contentResolver = activity.contentResolver
        return MediaProvider.getImageFolders(contentResolver, itemLimit, activity, preferences, false) +
            MediaProvider.getVideoFolders(contentResolver, itemLimit, activity, preferences, false)
    }

    private fun getAutoUploadFoldersAndDeleteObsolete(accountName: String): List<AutoUploadFolder> {
        val (obsolete, active) = syncedFolderProvider.syncedFolders
            .filter { it.account == accountName }
            .partition { !File(it.localPath).exists() && !it.isEnabled }

        obsolete.forEach { syncedFolderProvider.deleteSyncedFolder(it.id) }
        return active
    }

    private fun mergeFolderData(
        syncedFolders: List<AutoUploadFolder>,
        mediaFolders: List<MediaFolder>,
        accountName: String
    ): List<AutoUploadFolder> {
        val syncedFoldersByKey = syncedFolders.associateByTo(HashMap()) { folderKey(it.localPath, it.type) }

        val mediaItems = mediaFolders.mapNotNull { mediaFolder ->
            val syncedFolder = syncedFoldersByKey.remove(folderKey(mediaFolder.absolutePath, mediaFolder.type))
            createDisplayItem(syncedFolder, mediaFolder, accountName)
        }
        val remainingItems = syncedFoldersByKey.values.map { itemFactory.createAutoUploadFolderWithoutMediaFolder(it) }

        return mediaItems + remainingItems
    }

    private fun createDisplayItem(
        syncedFolder: AutoUploadFolder?,
        mediaFolder: MediaFolder,
        accountName: String
    ): AutoUploadFolder? = when {
        syncedFolder == null -> createQualifyingMediaFolderItem(mediaFolder, accountName)

        !AutoUploadFolderUtils.isQualifyingMediaFolder(syncedFolder) -> null

        syncedFolder.type == MediaFolderType.CUSTOM -> itemFactory.createAutoUploadFolderWithoutMediaFolder(
            syncedFolder
        )

        else -> itemFactory.createAutoUploadFolder(syncedFolder, mediaFolder)
    }

    private fun createQualifyingMediaFolderItem(mediaFolder: MediaFolder, accountName: String): AutoUploadFolder? {
        if (!AutoUploadFolderUtils.isQualifyingMediaFolder(mediaFolder)) {
            return null
        }
        return itemFactory.createAutoUploadFolderFromMediaFolder(mediaFolder, accountName)
    }

    private fun folderKey(path: String?, type: MediaFolderType?): String = "$path-$type"
}
