/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.providers.documentstorage.open

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.net.Uri
import com.nextcloud.client.account.User
import com.nextcloud.utils.extensions.getSmallThumbnailKey
import com.nextcloud.utils.extensions.isPNG
import com.nextcloud.utils.view.ScreenMetrics
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.datamodel.ThumbnailsCacheManager
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.OwnCloudClientManagerFactory
import com.owncloud.android.lib.common.operations.RemoteOperation
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.utils.BitmapUtils
import org.apache.commons.httpclient.HttpStatus
import org.apache.commons.httpclient.methods.GetMethod

internal class DocumentThumbnailGenerator(private val context: Context) {

    fun generate(file: OCFile, user: User) {
        val px = ScreenMetrics.getThumbnailDimension(context)
        var getMethod: GetMethod? = null

        try {
            val client = ThumbnailsCacheManager.ownCloudClient
                ?: OwnCloudClientManagerFactory.getDefaultSingleton().getClientFor(user.toOwnCloudAccount(), context)

            getMethod = createRequest(client, file, px)
            val thumbnail = download(client, getMethod, px) ?: return
            val bitmap = if (file.isPNG()) BitmapUtils.centerCropOnPngBackground(thumbnail, px, px) else thumbnail

            // Add thumbnail to cache
            Log_OC.d(TAG, "add thumbnail to cache: ${file.fileName}")
            ThumbnailsCacheManager.addBitmapToCache(file.getSmallThumbnailKey(), bitmap)
        } catch (e: Exception) {
            Log_OC.d(TAG, e.message, e)
        } finally {
            getMethod?.releaseConnection()
        }
    }

    private fun createRequest(client: OwnCloudClient, file: OCFile, px: Int): GetMethod {
        val uri = "${client.baseUri}$THUMBNAIL_ENDPOINT/$px/$px${Uri.encode(file.remotePath, "/")}"
        Log_OC.d(TAG, "generate thumbnail: ${file.fileName} URI: $uri")

        return GetMethod(uri).apply {
            setRequestHeader(COOKIE_HEADER, SAME_SITE_COOKIES)
            setRequestHeader(RemoteOperation.OCS_API_HEADER, RemoteOperation.OCS_API_HEADER_VALUE)
        }
    }

    private fun download(client: OwnCloudClient, getMethod: GetMethod, px: Int): Bitmap? {
        val status = client.executeMethod(getMethod)
        if (status != HttpStatus.SC_OK) {
            client.exhaustResponse(getMethod.responseBodyAsStream)
            return null
        }

        val bitmap = BitmapFactory.decodeStream(getMethod.responseBodyAsStream)

        return ThumbnailUtils.extractThumbnail(bitmap, px, px, ThumbnailUtils.OPTIONS_RECYCLE_INPUT)
    }

    companion object {
        private val TAG = DocumentThumbnailGenerator::class.java.simpleName
        private const val THUMBNAIL_ENDPOINT = "/index.php/apps/files/api/v1/thumbnail"
        private const val COOKIE_HEADER = "Cookie"
        private const val SAME_SITE_COOKIES = "nc_sameSiteCookielax=true;nc_sameSiteCookiestrict=true"
    }
}
