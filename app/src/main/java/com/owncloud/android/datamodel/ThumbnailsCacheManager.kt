/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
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

    private const val TAG = "ThumbnailsCacheManager"
    private const val CACHE_FOLDER = "thumbnailCache"
    private const val DISK_CACHE_SIZE_BYTES = 200 * AppConstants.BYTES_PER_MB
    private const val JPEG_QUALITY = 70
    private const val THUMBNAIL_MAX_SIZE_IN_KB = 512
    private const val RESIZED_IMAGE_MAX_SIZE_IN_KB = 10240
    private const val COOKIE_HEADER = "Cookie"
    private const val SAME_SITE_COOKIES = "nc_sameSiteCookielax=true;nc_sameSiteCookiestrict=true"
    private const val THUMBNAIL_PATH = "/index.php/apps/files/api/v1/thumbnail/"

    private val diskCacheLock = ReentrantLock()
    private val diskCacheReady = diskCacheLock.newCondition()
    private var isDiskCacheStarting = true

    @Volatile
    private var diskCache: DiskLruImageCache? = null

    @JvmField
    val defaultImage: Bitmap? = decodeResource(R.drawable.file_image)

    @JvmField
    val defaultVideo: Bitmap? = decodeResource(R.drawable.file_movie)

    private val diskCacheExecutor = Executors.newSingleThreadExecutor()

    // region public static methods
    @JvmStatic
    fun getBitmapFromDiskCache(cacheKey: String): Bitmap? = diskCacheLock.withLock {
        awaitDiskCacheReady()

        diskCache?.getBitmap(cacheKey)
    }

    @JvmStatic
    fun cancelPotentialThumbnailWork(file: Any, imageView: ImageView): Boolean {
        val task = getThumbnailTask(imageView) ?: return true
        if (task.source?.isFor(file) == true) {
            Log_OC.v(TAG, "Thumbnail already loading for this view: ${task.source}")
            return false
        }

        task.cancel()
        Log_OC.v(TAG, "Cancelled thumbnail of a reused view: ${task.source}")

        return true
    }
    // endregion

    // region public methods
    fun initDiskCacheAsync() {
        diskCacheExecutor.execute {
            diskCacheLock.withLock {
                isDiskCacheStarting = true
                if (diskCache == null) {
                    diskCache = openDiskCache()
                }
                isDiskCacheStarting = false

                diskCacheReady.signalAll()
            }
        }
    }

    fun getThumbnailDimension(): Int = gridFileIconSizePx().roundToInt()

    fun addThumbnailToCache(cacheKey: String, bitmap: Bitmap, path: String?, widthPx: Int, heightPx: Int): Bitmap? {
        val thumbnail = ThumbnailUtils.extractThumbnail(bitmap, widthPx, heightPx, ThumbnailUtils.OPTIONS_RECYCLE_INPUT)
            .rotateBitmapViaExif(getExifOrientation(requireNotNull(path)))

        if (thumbnail == null) return null

        if (diskCache?.containsKey(cacheKey) == true) {
            Log_OC.v(TAG, "Already cached, keeping existing: $cacheKey")
        } else {
            addBitmapToCache(cacheKey, thumbnail)
        }

        return thumbnail
    }

    fun removeFromCache(file: OCFile?) {
        if (file == null) return

        val cacheKeys = file.getThumbnailKeys()
        diskCacheLock.withLock {
            val cache = diskCache
            if (cache == null) {
                Log_OC.w(TAG, "Disk cache unavailable, cannot remove thumbnails: ${file.fileName}")
                return
            }

            cacheKeys.forEach(cache::removeKey)
        }
        Log_OC.d(TAG, "Removed cached thumbnails: ${file.fileName}")
    }

    fun addBitmapToCache(cacheKey: String, bitmap: Bitmap) {
        diskCacheLock.withLock {
            val cache = diskCache
            if (cache == null) {
                Log_OC.w(TAG, "Disk cache unavailable, not caching: $cacheKey")
                return
            }

            val cachedSizeInKB = cache.getDecodedSizeInKB(cacheKey)
            if (cachedSizeInKB != null && cachedSizeInKB <= THUMBNAIL_MAX_SIZE_IN_KB) {
                Log_OC.v(TAG, "Cached version is already small enough: $cacheKey")
                return
            }

            val maxSizeInKB = if (cacheKey.startsWith(PREFIX_RESIZED_IMAGE)) {
                RESIZED_IMAGE_MAX_SIZE_IN_KB
            } else {
                THUMBNAIL_MAX_SIZE_IN_KB
            }
            val scaledBitmap = if (bitmap.allocationKilobyte() > maxSizeInKB) {
                Log_OC.v(TAG, "Scaling down before caching: $cacheKey")
                bitmap.scaleUntil(maxSizeInKB)
            } else {
                bitmap
            }

            cache.put(cacheKey, scaledBitmap)
        }
    }

    fun containsBitmap(cacheKey: String): Boolean = diskCache?.containsKey(cacheKey) == true

    fun getScaledBitmapFromDiskCache(cacheKey: String, widthPx: Int, heightPx: Int): Bitmap? =
        diskCacheLock.withLock {
            awaitDiskCacheReady()

            diskCache?.getScaledBitmap(cacheKey, widthPx, heightPx)
        }

    fun getBitmapFromDiskCacheWithoutLock(cacheKey: String): Bitmap? = diskCache?.getBitmap(cacheKey)

    fun generateResizedImage(file: OCFile) {
        val storagePath = file.storagePath
        if (storagePath == null) {
            Log_OC.d(TAG, "No local copy, skipping resized image: ${file.fileName}")
            return
        }

        val screenSize = ScreenMetrics.size()
        val widthPx = screenSize.x
        val heightPx = screenSize.y
        val bitmap = BitmapUtils.decodeSampledBitmapFromFile(storagePath, widthPx, heightPx)
        if (bitmap == null) {
            Log_OC.w(TAG, "Cannot decode local copy for resized image: ${file.fileName}")
            return
        }

        val resizedImage = bitmap.centerCropIfPng(file, widthPx, heightPx)
        addThumbnailToCache(file.getBigThumbnailKey(), resizedImage, storagePath, widthPx, heightPx)
        Log_OC.d(TAG, "Generated resized image: ${file.fileName}")
    }

    @Suppress("TooGenericExceptionCaught")
    fun downloadThumbnail(file: OCFile, user: User, context: Context) {
        val sizePx = getThumbnailDimension()
        var getMethod: GetMethod? = null

        try {
            val client = OwnCloudClientManagerFactory.getDefaultSingleton()
                .getClientFor(user.toOwnCloudAccount(), context)
            val uri = "${client.baseUri}$THUMBNAIL_PATH$sizePx/$sizePx${Uri.encode(file.remotePath, "/")}"
            Log_OC.d(TAG, "Downloading thumbnail of ${file.fileName}: $uri")

            val request = newThumbnailRequest(uri)
            getMethod = request

            val status = client.executeMethod(request)
            if (status != HttpStatus.SC_OK) {
                client.exhaustResponse(request.responseBodyAsStream)
                Log_OC.w(TAG, "Thumbnail download failed with HTTP $status: ${file.fileName}")
                return
            }

            val bitmap = BitmapFactory.decodeStream(request.responseBodyAsStream)
            val thumbnail: Bitmap? =
                ThumbnailUtils.extractThumbnail(bitmap, sizePx, sizePx, ThumbnailUtils.OPTIONS_RECYCLE_INPUT)
            if (thumbnail == null) {
                Log_OC.w(TAG, "Cannot decode downloaded thumbnail: ${file.fileName}")
                return
            }

            addBitmapToCache(file.getSmallThumbnailKey(), thumbnail.centerCropIfPng(file, sizePx, sizePx))
            Log_OC.d(TAG, "Downloaded thumbnail: ${file.fileName}")
        } catch (e: Exception) {
            Log_OC.e(TAG, "Thumbnail download failed: ${file.fileName}", e)
        } finally {
            getMethod?.releaseConnection()
        }
    }

    @VisibleForTesting
    fun clearCache() {
        diskCacheLock.withLock {
            diskCache?.clearCache()
            diskCache = null
        }
    }
    // endregion

    // region internal methods
    internal fun getPowerOfTwoThumbnailDimension(): Int =
        2.0.pow(floor(ln(gridFileIconSizePx().toDouble()) / ln(2.0))).toInt()

    internal fun getThumbnailTask(imageView: ImageView): ThumbnailGenerationTask? =
        (imageView.drawable as? AsyncThumbnailDrawable)?.task

    internal fun newThumbnailRequest(uri: String): GetMethod = GetMethod(uri).apply {
        setRequestHeader(COOKIE_HEADER, SAME_SITE_COOKIES)
        setRequestHeader(RemoteOperation.OCS_API_HEADER, RemoteOperation.OCS_API_HEADER_VALUE)
    }
    // endregion

    // region private methods
    private fun decodeResource(id: Int): Bitmap? = BitmapFactory.decodeResource(MainApp.getAppContext().resources, id)

    @Suppress("TooGenericExceptionCaught")
    private fun openDiskCache(): DiskLruImageCache? = try {
        val context = MainApp.getAppContext()
        val cacheDir = context.cacheDir ?: throw FileNotFoundException("Thumbnail cache could not be opened")
        val diskCacheDir = File(cacheDir, CACHE_FOLDER)

        context.externalCacheDir
            ?.takeIf { it.exists() }
            ?.let { moveExternalCache(File(it, CACHE_FOLDER), diskCacheDir) }

        DiskLruImageCache(diskCacheDir, DISK_CACHE_SIZE_BYTES, Bitmap.CompressFormat.JPEG, JPEG_QUALITY).also {
            Log_OC.d(TAG, "Disk cache ready: ${diskCacheDir.path}")
        }
    } catch (e: Exception) {
        Log_OC.e(TAG, "Disk cache init failed, thumbnails will not be cached", e)
        null
    }

    private fun moveExternalCache(externalCacheDir: File, internalCacheDir: File) {
        Log_OC.d(TAG, "Moving disk cache from external storage: ${externalCacheDir.path}")
        FileStorageUtils.copyDirs(externalCacheDir, internalCacheDir)

        FileStorageUtils.deleteRecursive(externalCacheDir)
    }

    private fun gridFileIconSizePx(): Float =
        MainApp.getAppContext().resources.getDimension(R.dimen.file_icon_size_grid)

    private fun awaitDiskCacheReady() {
        while (isDiskCacheStarting) {
            try {
                diskCacheReady.await()
            } catch (e: InterruptedException) {
                Log_OC.e(TAG, "Waiting for the disk cache was interrupted", e)
            }
        }
    }
    // endregion
}
