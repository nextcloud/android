/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.thumbnail.job

import android.graphics.Bitmap
import com.owncloud.android.datamodel.ThumbnailsCacheManager
import com.owncloud.android.utils.BitmapUtils
import com.owncloud.android.utils.FileStorageUtils
import java.io.File

class LocalFileThumbnailCreator @JvmOverloads constructor(private val imageKey: String? = null) :
    ThumbnailCreator<File> {

    override fun create(file: File, px: Int): Bitmap? {
        val key = imageKey ?: file.hashCode().toString()
        ThumbnailsCacheManager.getBitmapFromDiskCache(key)?.let { return it }

        val bitmap = BitmapUtils.decodeSampledBitmapFromFile(file.absolutePath, px, px) ?: return null

        return ThumbnailsCacheManager.addThumbnailToCache(key, bitmap, file.path, px, px)
    }

    override fun mimeType(file: File): String = FileStorageUtils.getMimeTypeFromName(file.absolutePath)

    override fun tagId(file: File): String = file.hashCode().toString()
}
