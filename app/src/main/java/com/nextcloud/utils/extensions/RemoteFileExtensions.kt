/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.extensions

import androidx.annotation.VisibleForTesting
import com.nextcloud.utils.AppConstants
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.network.WebdavEntry
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.files.model.RemoteFile
import com.owncloud.android.lib.resources.shares.ShareeUser
import com.owncloud.android.lib.resources.tags.Tag
import com.owncloud.android.utils.FileStorageUtils
import com.owncloud.android.utils.FileUtil
import com.owncloud.android.utils.MimeTypeUtil

private const val TAG = "RemoteFileExtensions"

fun RemoteFile.isSame(path: String?): Boolean {
    val localFile = path?.toFile() ?: return false

    // remote file timestamp in millisecond not microsecond
    val localLastModifiedTimestamp = localFile.lastModified() / AppConstants.MILLIS_PER_SECOND
    val localCreationTimestamp = FileUtil.getCreationTimestamp(localFile)
    val localSize: Long = localFile.length()

    return size == localSize &&
        localCreationTimestamp != null &&
        localCreationTimestamp == creationTimestamp &&
        modifiedTimestamp == localLastModifiedTimestamp * AppConstants.MILLIS_PER_SECOND &&
        this.areImageDimensionsSame(path)
}

fun RemoteFile.sharedViaLink(): Boolean = sharees?.any { it.shareType?.isLink == true } ?: false

fun RemoteFile.sharedWithSharee(): Boolean = sharees?.isNotEmpty() ?: false

fun RemoteFile.getShareeList(): List<ShareeUser> = sharees?.toList() ?: emptyList()

fun RemoteFile.tags(): List<Tag> = tags?.mapNotNull { it } ?: emptyList()

/**
 * The server serves an external storage it can't mount (e.g. user provided credentials are missing) as an empty
 * folder with no file id and an empty eTag.
 */
fun RemoteFile.isUnavailableExternalStorage(): Boolean =
    mountType == WebdavEntry.MountType.EXTERNAL && etag.isNullOrEmpty() && localId <= 0

/**
 * Album responses carry no remote id, so the local id doubles as one to keep thumbnail generation working.
 *
 * Shared by [com.owncloud.android.operations.albums.ReadAlbumItemsOperation], which stores album items, and by the
 * album screens falling back to a non persisted item, so both end up with the same file.
 */
fun RemoteFile.toAlbumItem(): OCFile = FileStorageUtils.fillOCFile(this).apply {
    remoteId = this@toAlbumItem.localId.toString()
}

@VisibleForTesting
fun RemoteFile.areImageDimensionsSame(path: String): Boolean {
    if (!MimeTypeUtil.isImage(mimeType)) {
        Log_OC.i(TAG, "areImageDimensionsSame: Can't compare: it's not an image")
        return true
    }

    val localFileImageDimension = path.getExifSize() ?: path.getBitmapSize()
    if (localFileImageDimension == null) {
        Log_OC.w(TAG, "areImageDimensionsSame: Can't compare: local file image dimension is not determined")
        return true
    }

    val remoteFileImageDimension = imageDimension
    if (remoteFileImageDimension == null) {
        Log_OC.w(TAG, "areImageDimensionsSame: Can't compare: remote file image dimension is not determined")
        return true
    }

    return localFileImageDimension.first.toFloat() == remoteFileImageDimension.width &&
        localFileImageDimension.second.toFloat() == remoteFileImageDimension.height
}
