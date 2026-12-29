/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2025 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.jobs.gallery

import android.content.Context
import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import android.view.Gravity
import android.widget.ImageView
import androidx.core.content.ContextCompat
import com.nextcloud.android.common.ui.image.blurhash.BlurHash
import com.nextcloud.client.account.User
import com.nextcloud.utils.extensions.getBigThumbnailKey
import com.nextcloud.utils.extensions.getSmallThumbnail
import com.nextcloud.utils.extensions.isPNG
import com.nextcloud.utils.extensions.toFile
import com.nextcloud.utils.thumbnail.ResizedImageGenerator
import com.nextcloud.utils.view.ScreenMetrics
import com.owncloud.android.MainApp
import com.owncloud.android.R
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.datamodel.ThumbnailsCacheManager
import com.owncloud.android.lib.common.OwnCloudClientManagerFactory
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.utils.BitmapUtils
import com.owncloud.android.utils.MimeTypeUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.WeakHashMap

@Suppress("DEPRECATION")
class GalleryImageGenerationJob(private val user: User, private val storageManager: FileDataStorageManager) {

    companion object {
        private const val TAG = "GalleryImageGenerationJob"
        private val semaphore = Semaphore(maxOf(3, Runtime.getRuntime().availableProcessors() / 2))
        private val activeJobs = Collections.synchronizedMap(WeakHashMap<ImageView, Job>())

        fun cancelAllActiveJobs() {
            val jobsToCancel = synchronized(activeJobs) {
                val list = activeJobs.values.toList()
                activeJobs.clear()
                list
            }
            for (job in jobsToCancel) {
                job.cancel()
            }
        }

        fun removeActiveJob(imageView: ImageView, job: Job) {
            synchronized(activeJobs) {
                if (isActiveJob(imageView, job)) {
                    removeJob(imageView)
                }
            }
        }

        fun isActiveJob(imageView: ImageView, job: Job): Boolean = synchronized(activeJobs) {
            activeJobs[imageView] === job
        }

        fun storeJob(job: Job, imageView: ImageView) {
            synchronized(activeJobs) {
                activeJobs[imageView] = job
            }
        }

        fun cancelPreviousJob(imageView: ImageView) {
            synchronized(activeJobs) {
                activeJobs[imageView]?.cancel()
                activeJobs.remove(imageView)
            }
        }

        fun removeJob(imageView: ImageView) {
            synchronized(activeJobs) {
                activeJobs.remove(imageView)
            }
        }
    }

    suspend fun run(file: OCFile, imageView: ImageView, listener: GalleryImageGenerationListener) {
        try {
            if (file.remoteId == null && !file.isPreviewAvailable) {
                Log_OC.e(TAG, "file has no remoteId and no preview")
                withContext(Dispatchers.Main) { listener.onError() }
                return
            }

            val bitmap: Bitmap? = getBitmap(file, imageView)

            if (bitmap == null) {
                withContext(Dispatchers.Main) { listener.onError() }
                return
            }

            setThumbnail(bitmap, file, imageView)
        } catch (_: Exception) {
            withContext(Dispatchers.Main) { listener.onError() }
        }
    }

    private suspend fun getBitmap(file: OCFile, imageView: ImageView): Bitmap? = withContext(Dispatchers.IO) {
        val cached = ThumbnailsCacheManager.getBitmapFromDiskCacheWithoutLock(file.getBigThumbnailKey())
        if (cached != null && !file.isUpdateThumbnailNeeded) {
            return@withContext cached
        }

        showBlurHash(file, imageView)

        if (file.isDown) {
            val local = decodeLocalThumbnail(file, imageView.context)
            if (local != null) {
                ThumbnailsCacheManager.addBitmapToCache(file.getBigThumbnailKey(), local)
                return@withContext local
            }
        }

        val remote = semaphore.withPermit { fetchFromServer(file) }
        if (remote != null) {
            return@withContext remote
        }

        file.getSmallThumbnail()?.let { small ->
            return@withContext small
        }

        null
    }

    private suspend fun showBlurHash(file: OCFile, imageView: ImageView) {
        val blurHash = file.blurHash?.let { BlurHash.decodeBitmap(it) } ?: return

        withContext(Dispatchers.Main) {
            if (imageView.tag.toString() == file.fileId.toString()) {
                setBlurHashPlaceholder(imageView, blurHash)
            }
        }
    }

    private fun setBlurHashPlaceholder(imageView: ImageView, blurHash: Bitmap) {
        imageView.scaleType = ImageView.ScaleType.CENTER_CROP
        imageView.setPadding(0, 0, 0, 0)
        imageView.background = null
        imageView.setImageBitmap(blurHash)
    }

    private fun decodeLocalThumbnail(file: OCFile, context: Context): Bitmap? =
        if (MimeTypeUtil.isVideo(file.mimeType)) {
            file.storagePath?.let { createVideoThumbnail(it, context) }
        } else {
            createImageThumbnail(file)
        }

    private fun createImageThumbnail(file: OCFile): Bitmap? {
        val p = ScreenMetrics.size()

        val pxW = p.x
        val pxH = p.y

        val cacheKey = file.getBigThumbnailKey()

        var bitmap = BitmapUtils.decodeSampledBitmapFromFile(file.storagePath, pxW, pxH) ?: return null

        if (file.isPNG()) {
            bitmap = BitmapUtils.centerCropOnPngBackground(bitmap, pxW, pxH)
        }

        val thumbnail = ThumbnailsCacheManager.addThumbnailToCache(cacheKey, bitmap, file.storagePath, pxW, pxH)
        file.isUpdateThumbnailNeeded = false

        return thumbnail
    }

    private fun createVideoThumbnail(storagePath: String, context: Context): Bitmap? {
        val ioFile = storagePath.toFile() ?: return null
        val size = ScreenMetrics.getThumbnailDimension(context)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                ThumbnailUtils.createVideoThumbnail(ioFile, Size(size, size), null)
            } catch (e: Exception) {
                Log_OC.e(TAG, "Failed to create video thumbnail from local file: ${e.message}")
                null
            }
        } else {
            @Suppress("DEPRECATION")
            ThumbnailUtils.createVideoThumbnail(storagePath, MediaStore.Images.Thumbnails.MINI_KIND)
        }
    }

    private suspend fun fetchFromServer(file: OCFile): Bitmap? = try {
        val client = withContext(Dispatchers.IO) {
            OwnCloudClientManagerFactory.getDefaultSingleton()
                .getClientFor(user.toOwnCloudAccount(), MainApp.getAppContext())
        }
        ThumbnailsCacheManager.setClient(client)
        ResizedImageGenerator.getOrCreate(file, client, storageManager)
    } catch (t: Throwable) {
        Log_OC.e(TAG, "Server fetch failed for $file", t)
        null
    }

    private suspend fun setThumbnail(bitmap: Bitmap, file: OCFile, imageView: ImageView) =
        withContext(Dispatchers.Main) {
            val tagId = file.fileId.toString()

            if (imageView.tag.toString() == tagId) {
                setMediaThumbnail(imageView, file, bitmap)
            }
        }

    private fun setMediaThumbnail(imageView: ImageView, file: OCFile, bitmap: Bitmap) {
        imageView.scaleType = ImageView.ScaleType.CENTER_CROP
        imageView.setPadding(0, 0, 0, 0)

        if (file.isPNG()) {
            imageView.setBackgroundResource(R.color.bg_default)
        } else {
            imageView.background = null
        }

        applyVideoOverlay(imageView, file)

        imageView.setImageBitmap(bitmap)
        imageView.setTag(R.id.media_thumbnail_file_id, file.fileId)
    }

    private fun applyVideoOverlay(imageView: ImageView, file: OCFile) {
        if (!MimeTypeUtil.isVideo(file.mimeType)) {
            imageView.foreground = null
            return
        }

        // without a gravity the foreground is stretched over the whole cell, which distorts the icon
        imageView.foregroundGravity = Gravity.CENTER
        imageView.foreground = ContextCompat.getDrawable(imageView.context, R.drawable.video_white)
    }
}
