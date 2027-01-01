/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.thumbnail.job

import android.content.Context
import android.graphics.Bitmap
import android.widget.ImageView
import com.nextcloud.utils.thumbnail.VideoOverlayGenerator
import com.owncloud.android.R
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.utils.BitmapUtils
import com.owncloud.android.utils.MimeTypeUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.lang.ref.WeakReference
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow

class ThumbnailGenerationJob<T : Any> @JvmOverloads constructor(
    context: Context,
    private val creator: ThumbnailCreator<T>,
    imageView: ImageView? = null,
    private val isGridViewEnabled: Boolean = false,
    private val hideVideoOverlay: Boolean = false
) {
    companion object {
        private const val TAG = "ThumbnailGenerationJob"
        private const val MIN_THREADS = 3
        private const val CORES_PER_THREAD = 2

        private val ioDispatcher = Dispatchers.IO.limitedParallelism(
            maxOf(MIN_THREADS, Runtime.getRuntime().availableProcessors() / CORES_PER_THREAD)
        )
        private val backgroundScope = newScope()

        @JvmStatic
        fun newScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

        @JvmStatic
        fun cancelAll(scope: CoroutineScope) {
            scope.coroutineContext.cancelChildren()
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
    }

    private val context = context.applicationContext

    private val imageViewReference = imageView?.let { WeakReference(it) }

    var listener: ThumbnailGenerationListener? = null

    @Volatile
    var file: T? = null
        private set

    private var job: Job? = null

    @JvmOverloads
    @Suppress("TooGenericExceptionCaught")
    fun execute(file: T, scope: CoroutineScope = backgroundScope): Job {
        val launched = scope.launch(Dispatchers.Main) {
            val thumbnail = runInterruptible(ioDispatcher) {
                try {
                    this@ThumbnailGenerationJob.file = file

                    creator.create(file, thumbnailDimension()).withVideoOverlay(creator.mimeType(file))
                } catch (_: OutOfMemoryError) {
                    Log_OC.e(TAG, "Out of memory")
                    null
                } catch (t: Throwable) {
                    Log_OC.e(TAG, "Generation of thumbnail for $file failed", t)
                    null
                }
            }

            onGenerated(file, thumbnail)
        }
        job = launched

        return launched
    }

    fun cancel() {
        job?.cancel()
        creator.cancel()
    }

    private fun Bitmap?.withVideoOverlay(mimeType: String?): Bitmap? {
        if (this == null || hideVideoOverlay || !MimeTypeUtil.isVideo(mimeType)) return this

        return VideoOverlayGenerator.addOverlay(this, context)
    }

    private fun thumbnailDimension(): Int {
        val iconSize = context.resources.getDimension(R.dimen.file_icon_size_grid).toDouble()

        return 2.0.pow(floor(ln(iconSize) / ln(2.0))).toInt()
    }

    private fun onGenerated(file: T, thumbnail: Bitmap?) {
        val imageViewReference = imageViewReference
        if (thumbnail == null || imageViewReference == null) {
            listener?.onError()
        } else {
            setThumbnailIfViewUnchanged(imageViewReference.get(), file, thumbnail)
        }
    }

    private fun setThumbnailIfViewUnchanged(imageView: ImageView?, file: T, thumbnail: Bitmap) {
        if (imageView == null || getBitmapWorkerTask(imageView) !== this) return
        if (imageView.tag.toString() != creator.tagId(file)) return

        BitmapUtils.setRoundedBitmapAccordingToListType(isGridViewEnabled, thumbnail, imageView)
    }
}
