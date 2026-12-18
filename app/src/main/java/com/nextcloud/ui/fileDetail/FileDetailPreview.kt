/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.ui.fileDetail

import android.graphics.Bitmap
import com.nextcloud.utils.extensions.getBigThumbnail
import com.nextcloud.utils.extensions.getSmallThumbnail
import com.nextcloud.utils.thumbnail.VideoOverlayGenerator
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.ui.activity.ToolbarActivity
import com.owncloud.android.utils.MimeTypeUtil

class FileDetailPreview(private val toolbarActivity: ToolbarActivity) {

    fun show(file: OCFile): Boolean {
        val thumbnail = getThumbnail(file)
        thumbnail?.let { toolbarActivity.previewImageView?.setImageBitmap(it) }

        val isShown = thumbnail != null
        toolbarActivity.setPreviewImageVisibility(isShown)
        return isShown
    }

    private fun getThumbnail(file: OCFile): Bitmap? {
        if (!file.isPreviewAvailable && !MimeTypeUtil.isImageOrVideo(file.mimeType)) return null
        val thumbnail = file.getBigThumbnail() ?: file.getSmallThumbnail() ?: return null

        return thumbnail.withVideoOverlay(file)
    }

    private fun Bitmap.withVideoOverlay(file: OCFile): Bitmap = if (MimeTypeUtil.isVideo(file.mimeType)) {
        VideoOverlayGenerator.addOverlay(this, toolbarActivity)
    } else {
        this
    }
}
