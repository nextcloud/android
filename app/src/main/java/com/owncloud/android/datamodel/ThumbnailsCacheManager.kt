/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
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

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.widget.ImageView
import androidx.annotation.VisibleForTesting
import com.nextcloud.utils.AppConstants
import com.nextcloud.utils.allocationKilobyte
import com.nextcloud.utils.extensions.getBigThumbnailKey
import com.nextcloud.utils.extensions.getExifOrientation
import com.nextcloud.utils.extensions.getThumbnailKeys
import com.nextcloud.utils.extensions.isPNG
import com.nextcloud.utils.rotateBitmapViaExif
import com.nextcloud.utils.scaleUntil
import com.nextcloud.utils.thumbnail.job.ThumbnailGenerationJob
import com.nextcloud.utils.thumbnail.job.ThumbnailJobDrawable
import com.nextcloud.utils.view.ScreenMetrics
import com.owncloud.android.MainApp
import com.owncloud.android.R
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.ui.adapter.DiskLruImageCache
import com.owncloud.android.utils.BitmapUtils
import com.owncloud.android.utils.FileStorageUtils
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.Executors
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.roundToInt

@Suppress("TooGenericExceptionCaught")
object ThumbnailsCacheManager {
    /** Cache key prefix `<prefix><remoteId>`; sized from [ScreenMetrics.size]. */
    const val PREFIX_RESIZED_IMAGE = "r"

    /** Cache key prefix `<prefix><remoteId>`; square, sized from [getThumbnailDimension]. */
    const val PREFIX_THUMBNAIL = "t"

    /** Memory-only cache key prefix `<prefix><thumbnailKey>` for thumbnails with the video play overlay. */
    const val PREFIX_VIDEO_OVERLAY = "o"

    const val AVATAR = "avatar"
    const val THUMBNAIL_SIZE_IN_KB = 512

    private val TAG = ThumbnailsCacheManager::class.java.simpleName
    private const val CACHE_FOLDER = "thumbnailCache"
    private const val DISK_CACHE_SIZE = 200 * AppConstants.BYTES_PER_MB
    private const val COMPRESS_QUALITY = 70
    private const val RESIZED_IMAGE_SIZE_IN_KB = 10240

    private val compressFormat = Bitmap.CompressFormat.JPEG

    private val diskCacheLock = ReentrantLock()
    private val diskCacheStarted = diskCacheLock.newCondition()

    @Volatile
    private var diskCache: DiskLruImageCache? = null

    @Volatile
    private var isDiskCacheStarting = true

    var ownCloudClient: OwnCloudClient? = null
        private set

    @JvmField
    val mDefaultImg: Bitmap? = decodeDrawable(R.drawable.file_image)

    @JvmField
    val mDefaultVideo: Bitmap? = decodeDrawable(R.drawable.file_movie)

    private val executor = Executors.newSingleThreadExecutor()

    fun initDiskCacheAsync() {
        executor.execute {
            diskCacheLock.withLock {
                isDiskCacheStarting = true

                if (diskCache == null) {
                    diskCache = openDiskCache()
                }

                isDiskCacheStarting = false

                // Wake any waiting threads
                diskCacheStarted.signalAll()
            }
        }
    }

    private fun openDiskCache(): DiskLruImageCache? = try {
        val context = MainApp.getAppContext()
        val cacheDir = context.cacheDir ?: throw FileNotFoundException("Thumbnail cache could not be opened")
        val diskCacheDir = File(cacheDir.path + File.separator + CACHE_FOLDER)
        Log_OC.d(TAG, "thumbnail cache dir: ${diskCacheDir.path}")

        migrateExternalCache(context.externalCacheDir, diskCacheDir)

        DiskLruImageCache(diskCacheDir, DISK_CACHE_SIZE, compressFormat, COMPRESS_QUALITY)
    } catch (e: Exception) {
        Log_OC.d(TAG, "Disk cache init failed", e)
        null
    }

    private fun migrateExternalCache(oldCacheDir: File?, diskCacheDir: File) {
        if (oldCacheDir == null || !oldCacheDir.exists()) return

        val diskOldCacheDir = File(oldCacheDir.path + File.separator + CACHE_FOLDER)
        FileStorageUtils.copyDirs(diskOldCacheDir, diskCacheDir)

        FileStorageUtils.deleteRecursive(diskOldCacheDir)
    }

    fun getThumbnailDimension(): Int {
        return MainApp.getAppContext().resources.getDimension(R.dimen.file_icon_size_grid).roundToInt()
    }

    fun addThumbnailToCache(imageKey: String, bitmap: Bitmap, path: String?, pxW: Int, pxH: Int): Bitmap? {
        val extracted = ThumbnailUtils.extractThumbnail(bitmap, pxW, pxH, ThumbnailUtils.OPTIONS_RECYCLE_INPUT)

        // Rotate image, obeying exif tag
        val orientation = getExifOrientation(requireNotNull(path))
        val thumbnail = extracted.rotateBitmapViaExif(orientation) ?: return null

        if (!containsBitmap(imageKey)) {
            addBitmapToCache(imageKey, thumbnail)
        }

        return thumbnail
    }

    fun removeFromCache(file: OCFile?) {
        if (file == null) return

        val keys = file.getThumbnailKeys()

        diskCacheLock.withLock {
            val cache = diskCache ?: return

            keys.forEach(cache::removeKey)
        }
    }

    fun addBitmapToCache(key: String, bitmap: Bitmap) {
        diskCacheLock.withLock {
            val cache = diskCache ?: return

            val cachedSizeInKB = cache.getDecodedSizeInKB(key)
            if (cachedSizeInKB != null && cachedSizeInKB <= THUMBNAIL_SIZE_IN_KB) {
                Log_OC.d(TAG, "Cached version is already within size limits, no need to scale: $key")
                return
            }

            cache.put(key, scaleToCacheLimit(key, bitmap))
        }
    }

    private fun scaleToCacheLimit(key: String, bitmap: Bitmap): Bitmap {
        val maxSizeInKB = if (key.startsWith(PREFIX_RESIZED_IMAGE)) RESIZED_IMAGE_SIZE_IN_KB else THUMBNAIL_SIZE_IN_KB
        if (bitmap.allocationKilobyte() <= maxSizeInKB) return bitmap

        Log_OC.d(TAG, "Scaling bitmap before caching: $key")

        return bitmap.scaleUntil(maxSizeInKB)
    }

    fun containsBitmap(key: String): Boolean = checkNotNull(diskCache).containsKey(key)

    fun getScaledBitmapFromDiskCache(key: String, width: Int, height: Int): Bitmap? =
        readFromStartedDiskCache { it.getScaledBitmap(key, width, height) }

    fun getBitmapFromDiskCacheWithoutLock(key: String): Bitmap? = diskCache?.getBitmap(key)

    @JvmStatic
    fun getBitmapFromDiskCache(key: String): Bitmap? = readFromStartedDiskCache { it.getBitmap(key) }

    private inline fun readFromStartedDiskCache(read: (DiskLruImageCache) -> Bitmap?): Bitmap? =
        diskCacheLock.withLock {
            while (isDiskCacheStarting) {
                try {
                    diskCacheStarted.await()
                } catch (e: InterruptedException) {
                    Log_OC.e(TAG, "Wait in diskCacheLock was interrupted", e)
                }
            }

            diskCache?.let(read)
        }

    fun cancelPotentialThumbnailWork(file: Any, imageView: ImageView): Boolean {
        val bitmapWorkerTask = getBitmapWorkerTask(imageView) ?: return true
        if (bitmapWorkerTask.file == file) return false

        bitmapWorkerTask.cancel()
        Log_OC.v(TAG, "Cancelled generation of thumbnail for a reused imageView")

        return true
    }

    fun getBitmapWorkerTask(imageView: ImageView): ThumbnailGenerationJob<*>? =
        (imageView.drawable as? ThumbnailJobDrawable)?.job

    fun generateResizedImage(file: OCFile) {
        val storagePath = file.storagePath ?: return
        val screenSize = ScreenMetrics.size()
        val pxW = screenSize.x
        val pxH = screenSize.y

        val decoded = BitmapUtils.decodeSampledBitmapFromFile(storagePath, pxW, pxH) ?: return
        val bitmap = if (file.isPNG()) BitmapUtils.centerCropOnPngBackground(decoded, pxW, pxH) else decoded

        addThumbnailToCache(file.getBigThumbnailKey(), bitmap, storagePath, pxW, pxH)
    }

    private fun decodeDrawable(drawableId: Int): Bitmap? =
        BitmapFactory.decodeResource(MainApp.getAppContext().resources, drawableId)

    @VisibleForTesting
    fun clearCache() {
        diskCacheLock.withLock {
            diskCache?.clearCache()
            diskCache = null
        }
    }

    fun setClient(client: OwnCloudClient) {
        ownCloudClient = client
    }
}
