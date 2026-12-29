/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.thumbnail.job

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.provider.MediaStore
import com.nextcloud.client.account.User
import com.nextcloud.utils.AppConstants
import com.nextcloud.utils.extensions.getBigThumbnailKey
import com.nextcloud.utils.extensions.getSmallThumbnailKey
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.datamodel.ThumbnailsCacheManager
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.OwnCloudClientManagerFactory
import com.owncloud.android.lib.common.operations.RemoteOperation
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.files.model.ServerFileInterface
import com.owncloud.android.lib.resources.trashbin.model.TrashbinFile
import com.owncloud.android.utils.BitmapUtils
import com.owncloud.android.utils.MimeType
import com.owncloud.android.utils.MimeTypeUtil
import org.apache.commons.httpclient.HttpStatus
import org.apache.commons.httpclient.methods.GetMethod
import java.io.InputStream

class ServerFileThumbnailCreator(
    context: Context,
    private val storageManager: FileDataStorageManager,
    private val user: User
) : ThumbnailCreator<ServerFileInterface> {

    private val context = context.applicationContext

    @Volatile
    private var request: GetMethod? = null

    companion object {
        private const val TAG = "ServerFileThumbnailCreator"
        private const val CORE_PREVIEW_PATH = "/index.php/core/preview"
        private const val CORE_PREVIEW_OPTIONS = "a=1&mode=cover&forceIcon=0"
        private const val TRASHBIN_PREVIEW_PATH = "/index.php/apps/files_trashbin/preview"
        private const val COOKIE_HEADER = "Cookie"
        private const val SAME_SITE_COOKIES = "nc_sameSiteCookielax=true;nc_sameSiteCookiestrict=true"
    }

    override fun create(file: ServerFileInterface, px: Int): Bitmap? {
        val client = OwnCloudClientManagerFactory.getDefaultSingleton()
            .getClientFor(user.toOwnCloudAccount(), context)
        ThumbnailsCacheManager.setClient(client)

        val imageKey = file.getSmallThumbnailKey()
        val isUpdateEnforced = file is OCFile && file.isUpdateThumbnailNeeded

        if (isUpdateEnforced) {
            Log_OC.d(TAG, "Thumbnail update enforced for file: ${file.fileName}")
        } else {
            val cachedThumbnail = ThumbnailsCacheManager.getBitmapFromDiskCache(imageKey)
            if (cachedThumbnail != null) {
                Log_OC.d(TAG, "Thumbnail found in disk cache for file: ${file.fileName}")
                return cachedThumbnail
            }
            Log_OC.d(TAG, "Thumbnail not found in cache for file: ${file.fileName}")
        }

        val localThumbnail = if (file is OCFile && file.isDown) generateFromLocalFile(file, imageKey, px) else null
        val thumbnail = localThumbnail
            ?: extractFromResizedImage(file, px, isUpdateEnforced)
            ?: downloadIfPreviewAvailable(client, file, px)

        if (thumbnail == null) {
            Log_OC.w(TAG, "Failed to obtain thumbnail for file: ${file.fileName}")
            return null
        }

        Log_OC.d(TAG, "Adding final thumbnail to cache for file: ${file.fileName}")
        ThumbnailsCacheManager.addBitmapToCache(imageKey, thumbnail)

        return thumbnail
    }

    override fun mimeType(file: ServerFileInterface): String? = file.mimeType

    override fun tagId(file: ServerFileInterface): String = when (file) {
        is OCFile -> file.fileId.toString()
        is TrashbinFile -> file.remoteId.toString()
        else -> ""
    }

    override fun cancel() {
        request?.abort()
    }

    @Suppress("DEPRECATION")
    private fun generateFromLocalFile(ocFile: OCFile, imageKey: String, px: Int): Bitmap? {
        val storagePath = ocFile.storagePath ?: return null

        Log_OC.d(TAG, "Generating thumbnail from local file: ${ocFile.fileName}")

        val bitmap = if (MimeTypeUtil.isVideo(ocFile.mimeType)) {
            ThumbnailUtils.createVideoThumbnail(storagePath, MediaStore.Images.Thumbnails.MINI_KIND)
        } else {
            BitmapUtils.decodeSampledBitmapFromFile(storagePath, px, px)
        } ?: return null

        val source = if (isPng(ocFile.mimeType)) BitmapUtils.centerCropOnPngBackground(bitmap, px, px) else bitmap
        val thumbnail = ThumbnailsCacheManager.addThumbnailToCache(imageKey, source, storagePath, px, px)
        ocFile.isUpdateThumbnailNeeded = false
        storageManager.saveFile(ocFile)

        return thumbnail
    }

    private fun extractFromResizedImage(file: ServerFileInterface, px: Int, isUpdateEnforced: Boolean): Bitmap? {
        val resizedImage = if (isUpdateEnforced) {
            null
        } else {
            ThumbnailsCacheManager.getBitmapFromDiskCache(file.getBigThumbnailKey())
        }

        if (resizedImage == null) {
            Log_OC.d(TAG, "No resized image cache available for file: ${file.fileName}")
            return null
        }

        val thumbnail = ThumbnailUtils.extractThumbnail(resizedImage, px, px, ThumbnailUtils.OPTIONS_RECYCLE_INPUT)
        Log_OC.d(TAG, "Thumbnail generated from resized image cache for file: ${file.fileName}")

        return thumbnail
    }

    private fun downloadIfPreviewAvailable(client: OwnCloudClient, file: ServerFileInterface, px: Int): Bitmap? {
        val isServerPreviewAvailable = file !is OCFile || file.isPreviewAvailable
        if (!isServerPreviewAvailable) {
            Log_OC.d(TAG, "Server reports no preview for file: ${file.fileName}")
            return null
        }

        return download(client, file, px)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun download(client: OwnCloudClient, file: ServerFileInterface, px: Int): Bitmap? {
        Log_OC.d(TAG, "Attempting to download thumbnail from server for file: ${file.fileName}")
        var thumbnail: Bitmap? = null

        try {
            val uri = previewUri(client, file, px)
            Log_OC.d(TAG, "Downloading thumbnail URI: $uri")

            val method = GetMethod(uri).apply {
                setRequestHeader(COOKIE_HEADER, SAME_SITE_COOKIES)
                setRequestHeader(RemoteOperation.OCS_API_HEADER, RemoteOperation.OCS_API_HEADER_VALUE)
            }
            request = method

            val status = client.executeMethod(
                method,
                AppConstants.DEFAULT_READ_TIMEOUT_MS,
                AppConstants.DEFAULT_CONNECTION_TIMEOUT_MS
            )

            if (status == HttpStatus.SC_OK) {
                method.responseBodyAsStream.use { thumbnail = decodeThumbnail(it, file, px) }
            } else {
                client.exhaustResponse(method.responseBodyAsStream)
                Log_OC.w(TAG, "Failed to download thumbnail, HTTP status: $status")
            }

            val downloaded = thumbnail
            if (downloaded != null && isPng(file.mimeType)) {
                thumbnail = BitmapUtils.centerCropOnPngBackground(downloaded, px, px)
                Log_OC.d(TAG, "Handled PNG thumbnail for downloaded file: ${file.fileName}")
            }
        } catch (e: Exception) {
            Log_OC.e(TAG, "Exception downloading thumbnail for file: ${file.fileName}", e)
        } finally {
            request?.releaseConnection()
            request = null
        }

        return thumbnail
    }

    private fun previewUri(client: OwnCloudClient, file: ServerFileInterface, px: Int): String {
        val baseUri = client.baseUri

        return if (file is OCFile) {
            "$baseUri$CORE_PREVIEW_PATH?fileId=${file.localId}&x=$px&y=$px&$CORE_PREVIEW_OPTIONS"
        } else {
            "$baseUri$TRASHBIN_PREVIEW_PATH?fileId=${file.localId}&x=$px&y=$px"
        }
    }

    private fun decodeThumbnail(inputStream: InputStream?, file: ServerFileInterface, px: Int): Bitmap? {
        val bitmap = BitmapFactory.decodeStream(inputStream)
        if (bitmap == null) {
            Log_OC.w(TAG, "Downloaded thumbnail bitmap is null for file: ${file.fileName}")
            return null
        }

        val thumbnail = ThumbnailUtils.extractThumbnail(bitmap, px, px, ThumbnailUtils.OPTIONS_RECYCLE_INPUT)
        Log_OC.d(TAG, "Thumbnail downloaded and extracted for file: ${file.fileName}")

        return thumbnail
    }

    private fun isPng(mimeType: String?): Boolean = MimeType.PNG.equals(mimeType, ignoreCase = true)
}
