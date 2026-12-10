/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2022-2023 Álvaro Brey <alvaro@alvarobrey.com>
 * SPDX-FileCopyrightText: 2017-2020 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2016-2020 Andy Scherzinger <info@andy-scherzinger.de>
 * SPDX-FileCopyrightText: 2019 Chris Narkiewicz <hello@ezaquarii.com>
 * SPDX-FileCopyrightText: 2015 ownCloud Inc.
 * SPDX-FileCopyrightText: 2014 David A. Velasco <dvelasco@solidgear.es>
 * SPDX-FileCopyrightText: 2026 TSI-mc <surinder.kumar@t-systems.com>
 * SPDX-License-Identifier: GPL-2.0-only AND (AGPL-3.0-or-later OR GPL-2.0-only)
 */
package com.owncloud.android.datamodel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.net.Uri
import android.widget.ImageView
import androidx.annotation.VisibleForTesting
import com.nextcloud.client.account.User
import com.nextcloud.utils.AppConstants
import com.nextcloud.utils.allocationKilobyte
import com.nextcloud.utils.centerCropIfPng
import com.nextcloud.utils.extensions.getBigThumbnailKey
import com.nextcloud.utils.extensions.getExifOrientation
import com.nextcloud.utils.extensions.getSmallThumbnailKey
import com.nextcloud.utils.extensions.getThumbnailKeys
import com.nextcloud.utils.rotateBitmapViaExif
import com.nextcloud.utils.scaleUntil
import com.nextcloud.utils.view.ScreenMetrics
import com.owncloud.android.MainApp
import com.owncloud.android.R
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.OwnCloudClientManagerFactory
import com.owncloud.android.lib.common.operations.RemoteOperation
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.ui.adapter.DiskLruImageCache
import com.owncloud.android.utils.BitmapUtils
import com.owncloud.android.utils.FileStorageUtils
import org.apache.commons.httpclient.HttpStatus
import org.apache.commons.httpclient.methods.GetMethod
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.Executors
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

object ThumbnailsCacheManager {
    const val PREFIX_RESIZED_IMAGE = "r"
    const val PREFIX_THUMBNAIL = "t"
    const val PREFIX_VIDEO_OVERLAY = "o"
    const val AVATAR = "avatar"
    const val THUMBNAIL_SIZE_IN_KB = 512

    private const val TAG = "ThumbnailsCacheManager"
    private const val CACHE_FOLDER = "thumbnailCache"
    private const val DISK_CACHE_SIZE = 200 * AppConstants.BYTES_PER_MB
    private const val COMPRESS_QUALITY = 70
    private const val RESIZED_IMAGE_SIZE_IN_KB = 10240
    private const val COOKIE_HEADER = "Cookie"
    private const val SAME_SITE_COOKIES = "nc_sameSiteCookielax=true;nc_sameSiteCookiestrict=true"
    private const val THUMBNAIL_PATH = "/index.php/apps/files/api/v1/thumbnail/"

    private val diskCacheLock = ReentrantLock()
    private val diskCacheStarted = diskCacheLock.newCondition()
    private var isDiskCacheStarting = true

    @Volatile
    private var thumbnailCache: DiskLruImageCache? = null

    internal var ownCloudClient: OwnCloudClient? = null
        private set

    @JvmField
    val mDefaultImg: Bitmap? = decodeResource(R.drawable.file_image)

    @JvmField
    val mDefaultVideo: Bitmap? = decodeResource(R.drawable.file_movie)

    private val executor = Executors.newSingleThreadExecutor()

    private fun decodeResource(id: Int): Bitmap? = BitmapFactory.decodeResource(MainApp.getAppContext().resources, id)

    fun initDiskCacheAsync() {
        executor.execute {
            diskCacheLock.withLock {
                isDiskCacheStarting = true
                if (thumbnailCache == null) {
                    thumbnailCache = openDiskCache()
                }
                isDiskCacheStarting = false

                diskCacheStarted.signalAll()
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun openDiskCache(): DiskLruImageCache? = try {
        val context = MainApp.getAppContext()
        val cacheDir = context.cacheDir ?: throw FileNotFoundException("Thumbnail cache could not be opened")
        val diskCacheDir = File(cacheDir, CACHE_FOLDER)
        Log_OC.d(TAG, "thumbnail cache dir: ${diskCacheDir.path}")

        context.externalCacheDir
            ?.takeIf { it.exists() }
            ?.let { migrateExternalCache(File(it, CACHE_FOLDER), diskCacheDir) }

        DiskLruImageCache(diskCacheDir, DISK_CACHE_SIZE, Bitmap.CompressFormat.JPEG, COMPRESS_QUALITY)
    } catch (e: Exception) {
        Log_OC.d(TAG, "Disk cache init failed", e)
        null
    }

    private fun migrateExternalCache(oldCacheDir: File, cacheDir: File) {
        FileStorageUtils.copyDirs(oldCacheDir, cacheDir)

        FileStorageUtils.deleteRecursive(oldCacheDir)
    }

    fun getThumbnailDimension(): Int = gridFileIconSize().roundToInt()

    internal fun getPowerOfTwoThumbnailDimension(): Int =
        2.0.pow(floor(ln(gridFileIconSize().toDouble()) / ln(2.0))).toInt()

    private fun gridFileIconSize(): Float =
        MainApp.getAppContext().resources.getDimension(R.dimen.file_icon_size_grid)

    fun addThumbnailToCache(imageKey: String, bitmap: Bitmap, path: String?, pxW: Int, pxH: Int): Bitmap? {
        val thumbnail = ThumbnailUtils.extractThumbnail(bitmap, pxW, pxH, ThumbnailUtils.OPTIONS_RECYCLE_INPUT)
            .rotateBitmapViaExif(getExifOrientation(requireNotNull(path)))

        if (thumbnail != null && !requireDiskCache().containsKey(imageKey)) {
            addBitmapToCache(imageKey, thumbnail)
        }

        return thumbnail
    }

    fun removeFromCache(file: OCFile?) {
        if (file == null) return

        val keys = file.getThumbnailKeys()
        diskCacheLock.withLock {
            val cache = thumbnailCache ?: return

            keys.forEach(cache::removeKey)
        }
    }

    fun addBitmapToCache(key: String, bitmap: Bitmap) {
        diskCacheLock.withLock {
            val cache = thumbnailCache ?: return

            val cachedSizeInKB = cache.getDecodedSizeInKB(key)
            if (cachedSizeInKB != null && cachedSizeInKB <= THUMBNAIL_SIZE_IN_KB) {
                Log_OC.d(TAG, "Cached version is already within size limits, no need to scale: $key")
                return
            }

            val maxSizeInKB =
                if (key.startsWith(PREFIX_RESIZED_IMAGE)) RESIZED_IMAGE_SIZE_IN_KB else THUMBNAIL_SIZE_IN_KB
            val scaledBitmap = if (bitmap.allocationKilobyte() > maxSizeInKB) {
                Log_OC.d(TAG, "Scaling bitmap before caching: $key")
                bitmap.scaleUntil(maxSizeInKB)
            } else {
                bitmap
            }

            cache.put(key, scaledBitmap)
        }
    }

    fun containsBitmap(key: String): Boolean = requireDiskCache().containsKey(key)

    private fun requireDiskCache(): DiskLruImageCache =
        checkNotNull(thumbnailCache) { "Thumbnail disk cache is not initialized" }

    fun getScaledBitmapFromDiskCache(key: String, width: Int, height: Int): Bitmap? = diskCacheLock.withLock {
        awaitDiskCacheStarted()

        thumbnailCache?.getScaledBitmap(key, width, height)
    }

    fun getBitmapFromDiskCacheWithoutLock(key: String): Bitmap? = thumbnailCache?.getBitmap(key)

    @JvmStatic
    fun getBitmapFromDiskCache(key: String): Bitmap? = diskCacheLock.withLock {
        awaitDiskCacheStarted()

        thumbnailCache?.getBitmap(key)
    }

    private fun awaitDiskCacheStarted() {
        while (isDiskCacheStarting) {
            try {
                diskCacheStarted.await()
            } catch (e: InterruptedException) {
                Log_OC.e(TAG, "Waiting for the thumbnail disk cache was interrupted", e)
            }
        }
    }

    @JvmStatic
    fun cancelPotentialThumbnailWork(file: Any?, imageView: ImageView?): Boolean {
        val task = getBitmapWorkerTask(imageView) ?: return true

        val taskFile = task.file
        if (taskFile != null && taskFile == file) return false

        task.cancel(true)
        Log_OC.v(TAG, "Cancelled generation of thumbnail for a reused imageView")

        return true
    }

    fun getBitmapWorkerTask(imageView: ImageView?): ThumbnailGenerationTask? =
        (imageView?.drawable as? AsyncThumbnailDrawable)?.bitmapWorkerTask

    fun generateResizedImage(file: OCFile) {
        val storagePath = file.storagePath ?: return

        val screenSize = ScreenMetrics.size()
        val pxW = screenSize.x
        val pxH = screenSize.y
        val bitmap = BitmapUtils.decodeSampledBitmapFromFile(storagePath, pxW, pxH) ?: return

        addThumbnailToCache(file.getBigThumbnailKey(), bitmap.centerCropIfPng(file, pxW, pxH), storagePath, pxW, pxH)
    }

    @Suppress("TooGenericExceptionCaught")
    fun generateThumbnailFromOCFile(file: OCFile, user: User, context: Context?) {
        val size = getThumbnailDimension()
        val imageKey = file.getSmallThumbnailKey()
        var getMethod: GetMethod? = null

        try {
            val client = ownCloudClient
                ?: OwnCloudClientManagerFactory.getDefaultSingleton().getClientFor(user.toOwnCloudAccount(), context)
            val uri = "${client.baseUri}$THUMBNAIL_PATH$size/$size${Uri.encode(file.remotePath, "/")}"
            Log_OC.d(TAG, "generate thumbnail: ${file.fileName} URI: $uri")

            val request = newThumbnailRequest(uri)
            getMethod = request

            val thumbnail: Bitmap? = if (client.executeMethod(request) == HttpStatus.SC_OK) {
                val bitmap = BitmapFactory.decodeStream(request.responseBodyAsStream)
                ThumbnailUtils.extractThumbnail(bitmap, size, size, ThumbnailUtils.OPTIONS_RECYCLE_INPUT)
            } else {
                client.exhaustResponse(request.responseBodyAsStream)
                null
            }

            if (thumbnail != null) {
                val croppedThumbnail = thumbnail.centerCropIfPng(file, size, size)
                Log_OC.d(TAG, "add thumbnail to cache: ${file.fileName}")
                addBitmapToCache(imageKey, croppedThumbnail)
            }
        } catch (e: Exception) {
            Log_OC.d(TAG, e.message, e)
        } finally {
            getMethod?.releaseConnection()
        }
    }

    internal fun newThumbnailRequest(uri: String): GetMethod = GetMethod(uri).apply {
        setRequestHeader(COOKIE_HEADER, SAME_SITE_COOKIES)
        setRequestHeader(RemoteOperation.OCS_API_HEADER, RemoteOperation.OCS_API_HEADER_VALUE)
    }

    @VisibleForTesting
    fun clearCache() {
        diskCacheLock.withLock {
            thumbnailCache?.clearCache()
            thumbnailCache = null
        }
    }

    fun setClient(client: OwnCloudClient?) {
        ownCloudClient = client
    }
}
