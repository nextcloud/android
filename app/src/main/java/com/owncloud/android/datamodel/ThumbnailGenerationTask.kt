/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.datamodel

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.provider.MediaStore
import android.widget.ImageView
import com.nextcloud.client.account.User
import com.nextcloud.utils.AppConstants
import com.nextcloud.utils.centerCropIfPng
import com.nextcloud.utils.extensions.getBigThumbnailKey
import com.nextcloud.utils.extensions.getSmallThumbnailKey
import com.nextcloud.utils.thumbnail.VideoOverlayGenerator
import com.owncloud.android.MainApp
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.OwnCloudClientManagerFactory
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.files.model.ServerFileInterface
import com.owncloud.android.lib.resources.trashbin.model.TrashbinFile
import com.owncloud.android.utils.BitmapUtils
import com.owncloud.android.utils.FileStorageUtils
import com.owncloud.android.utils.MimeTypeUtil
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.apache.commons.httpclient.HttpStatus
import org.apache.commons.httpclient.methods.GetMethod
import java.io.File
import java.io.InputStream
import java.lang.ref.WeakReference

@Suppress("TooManyFunctions")
class ThumbnailGenerationTask private constructor(
    private val imageViewReference: WeakReference<ImageView>?,
    private val storageManager: FileDataStorageManager?,
    private val user: User?,
    private val activeTasks: MutableList<ThumbnailGenerationTask>,
    private val gridViewEnabled: Boolean,
    private val hideVideoOverlay: Boolean
) {

    @JvmOverloads
    constructor(
        imageView: ImageView,
        storageManager: FileDataStorageManager?,
        user: User?,
        activeTasks: MutableList<ThumbnailGenerationTask> = mutableListOf(),
        gridViewEnabled: Boolean = false,
        hideVideoOverlay: Boolean = false
    ) : this(
        WeakReference(imageView),
        requireStorageManager(storageManager),
        user,
        activeTasks,
        gridViewEnabled,
        hideVideoOverlay
    )

    constructor(storageManager: FileDataStorageManager, user: User) :
        this(null, storageManager, user, mutableListOf(), false, false)

    constructor(imageView: ImageView) : this(WeakReference(imageView), null, null, mutableListOf(), false, false)

    @Volatile
    internal var source: ThumbnailSource? = null
        private set

    @Volatile
    private var job: Job? = null

    private var listener: ThumbnailGenerationListener? = null

    val isFinished: Boolean
        get() = job?.let { it.isCancelled || it.isCompleted } == true

    // region public methods
    fun setListener(listener: ThumbnailGenerationListener) {
        this.listener = listener
    }

    @JvmOverloads
    fun execute(target: ThumbnailTarget, dispatcher: CoroutineDispatcher = serialDispatcher) {
        job = mainScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val thumbnail = runInterruptible(dispatcher) { generateInBackground(target) }

            onGenerated(thumbnail)
        }
    }

    fun cancel() {
        job?.cancel()
    }
    // endregion

    // region private methods
    @SuppressFBWarnings("Dm")
    @Suppress("TooGenericExceptionCaught")
    private fun generateInBackground(target: ThumbnailTarget): Bitmap? = try {
        val client = user?.let(::createClient)
        source = target.source

        generateThumbnail(target, client)
    } catch (_: OutOfMemoryError) {
        Log_OC.e(TAG, "Out of memory while generating thumbnail: $source")
        null
    } catch (t: Throwable) {
        Log_OC.e(TAG, "Thumbnail generation failed: $source", t)
        null
    }

    private fun createClient(user: User): OwnCloudClient = OwnCloudClientManagerFactory.getDefaultSingleton()
        .getClientFor(user.toOwnCloudAccount(), MainApp.getAppContext())

    private fun onGenerated(thumbnail: Bitmap?) {
        if (thumbnail != null && imageViewReference != null) {
            showThumbnail(thumbnail, imageViewReference)
            listener?.onSuccess()
        } else {
            listener?.onError()
        }

        activeTasks.remove(this)
    }

    private fun showThumbnail(thumbnail: Bitmap, imageViewReference: WeakReference<ImageView>) {
        val imageView = imageViewReference.get()
        if (imageView == null) {
            Log_OC.v(TAG, "View is gone, not showing thumbnail: $source")
            return
        }
        if (this !== ThumbnailsCacheManager.getThumbnailTask(imageView)) {
            Log_OC.v(TAG, "View belongs to another task, not showing thumbnail: $source")
            return
        }
        if (imageView.tag.toString() != expectedViewTag()) {
            Log_OC.v(TAG, "View shows another file, not showing thumbnail: $source")
            return
        }

        BitmapUtils.setRoundedBitmapAccordingToListType(gridViewEnabled, thumbnail, imageView)
    }

    private fun expectedViewTag(): String = when (val current = source) {
        is ThumbnailSource.ServerFile -> when (val file = current.file) {
            is OCFile -> file.fileId.toString()
            is TrashbinFile -> file.remoteId.toString()
            else -> ""
        }

        is ThumbnailSource.LocalFile -> current.file.hashCode().toString()

        null -> ""
    }

    private fun generateThumbnail(target: ThumbnailTarget, client: OwnCloudClient?): Bitmap? =
        when (val source = target.source) {
            is ThumbnailSource.ServerFile -> thumbnailFromServerFile(source.file, client)
                ?.withVideoOverlay(source.file.mimeType)

            is ThumbnailSource.LocalFile -> thumbnailFromLocalFile(source.file, target.cacheKey)
                ?.withVideoOverlay(FileStorageUtils.getMimeTypeFromName(source.file.absolutePath))
        }

    private fun Bitmap.withVideoOverlay(mimeType: String?): Bitmap =
        if (!hideVideoOverlay && MimeTypeUtil.isVideo(mimeType)) {
            VideoOverlayGenerator.addOverlay(this, MainApp.getAppContext())
        } else {
            this
        }

    private fun thumbnailFromServerFile(file: ServerFileInterface, client: OwnCloudClient?): Bitmap? {
        val cacheKey = file.getSmallThumbnailKey()
        val updateEnforced = file is OCFile && file.isUpdateThumbnailNeeded

        if (updateEnforced) {
            Log_OC.d(TAG, "Thumbnail update enforced: ${file.fileName}")
        } else {
            ThumbnailsCacheManager.getBitmapFromDiskCache(cacheKey)?.let {
                Log_OC.v(TAG, "Thumbnail found in disk cache: ${file.fileName}")
                return it
            }
        }

        val sizePx = ThumbnailsCacheManager.getPowerOfTwoThumbnailDimension()
        val localCopy = (file as? OCFile)?.takeIf { it.isDown }
        val thumbnail = localCopy?.let { thumbnailFromLocalCopy(it, cacheKey, sizePx) }
            ?: thumbnailFromResizedImage(file, sizePx, updateEnforced)
            ?: downloadThumbnail(file, sizePx, client)

        if (thumbnail == null) {
            Log_OC.w(TAG, "No thumbnail available: ${file.fileName}")
            return null
        }

        ThumbnailsCacheManager.addBitmapToCache(cacheKey, thumbnail)

        return thumbnail
    }

    private fun thumbnailFromResizedImage(file: ServerFileInterface, sizePx: Int, updateEnforced: Boolean): Bitmap? {
        if (updateEnforced) return null

        val resizedImage = ThumbnailsCacheManager.getBitmapFromDiskCache(file.getBigThumbnailKey())
        if (resizedImage == null) {
            Log_OC.v(TAG, "No resized image in disk cache: ${file.fileName}")
            return null
        }

        val thumbnail =
            ThumbnailUtils.extractThumbnail(resizedImage, sizePx, sizePx, ThumbnailUtils.OPTIONS_RECYCLE_INPUT)
        Log_OC.d(TAG, "Thumbnail made from resized image: ${file.fileName}")

        return thumbnail
    }

    @Suppress("TooGenericExceptionCaught")
    private fun downloadThumbnail(file: ServerFileInterface, sizePx: Int, client: OwnCloudClient?): Bitmap? {
        if (file is OCFile && !file.isPreviewAvailable) {
            Log_OC.d(TAG, "Server has no preview: ${file.fileName}")
            return null
        }
        if (client == null) {
            Log_OC.w(TAG, "No client, cannot download thumbnail: ${file.fileName}")
            return null
        }

        var thumbnail: Bitmap? = null
        var getMethod: GetMethod? = null

        try {
            val uri = previewUri(client, file, sizePx)
            Log_OC.d(TAG, "Downloading thumbnail of ${file.fileName}: $uri")

            val request = ThumbnailsCacheManager.newThumbnailRequest(uri)
            getMethod = request

            val status = client.executeMethod(
                request,
                AppConstants.DEFAULT_READ_TIMEOUT_MS,
                AppConstants.DEFAULT_CONNECTION_TIMEOUT_MS
            )
            if (status == HttpStatus.SC_OK) {
                request.responseBodyAsStream.use { thumbnail = decodeDownloadedThumbnail(it, file, sizePx) }
            } else {
                client.exhaustResponse(request.responseBodyAsStream)
                Log_OC.w(TAG, "Thumbnail download failed with HTTP $status: ${file.fileName}")
            }

            val downloadedThumbnail = thumbnail
            if (downloadedThumbnail != null && PNG_MIMETYPE.equals(file.mimeType, ignoreCase = true)) {
                thumbnail = BitmapUtils.centerCropOnPngBackground(downloadedThumbnail, sizePx, sizePx)
            }
        } catch (e: Exception) {
            Log_OC.e(TAG, "Thumbnail download failed: ${file.fileName}", e)
        } finally {
            getMethod?.releaseConnection()
        }

        return thumbnail
    }

    private fun previewUri(client: OwnCloudClient, file: ServerFileInterface, sizePx: Int): String {
        val query = "?fileId=${file.localId}&x=$sizePx&y=$sizePx"

        return if (file is OCFile) {
            "${client.baseUri}$PREVIEW_PATH$query$PREVIEW_COVER_PARAMS"
        } else {
            "${client.baseUri}$TRASHBIN_PREVIEW_PATH$query"
        }
    }

    private fun decodeDownloadedThumbnail(inputStream: InputStream?, file: ServerFileInterface, sizePx: Int): Bitmap? {
        val bitmap = BitmapFactory.decodeStream(inputStream)
        if (bitmap == null) {
            Log_OC.w(TAG, "Cannot decode downloaded thumbnail: ${file.fileName}")
            return null
        }

        val thumbnail = ThumbnailUtils.extractThumbnail(bitmap, sizePx, sizePx, ThumbnailUtils.OPTIONS_RECYCLE_INPUT)
        Log_OC.d(TAG, "Downloaded thumbnail: ${file.fileName}")

        return thumbnail
    }

    @Suppress("DEPRECATION")
    private fun thumbnailFromLocalCopy(ocFile: OCFile, cacheKey: String, sizePx: Int): Bitmap? {
        val storagePath = ocFile.storagePath
        if (storagePath == null) {
            Log_OC.w(TAG, "Downloaded file has no local path: ${ocFile.fileName}")
            return null
        }

        val bitmap = if (MimeTypeUtil.isVideo(ocFile.mimeType)) {
            ThumbnailUtils.createVideoThumbnail(storagePath, MediaStore.Images.Thumbnails.MINI_KIND)
        } else {
            BitmapUtils.decodeSampledBitmapFromFile(storagePath, sizePx, sizePx)
        }
        if (bitmap == null) {
            Log_OC.w(TAG, "Cannot decode local copy: ${ocFile.fileName}")
            return null
        }

        val croppedBitmap = bitmap.centerCropIfPng(ocFile, sizePx, sizePx)
        val thumbnail = ThumbnailsCacheManager.addThumbnailToCache(cacheKey, croppedBitmap, storagePath, sizePx, sizePx)
        ocFile.isUpdateThumbnailNeeded = false
        checkNotNull(storageManager).saveFile(ocFile)
        Log_OC.d(TAG, "Thumbnail made from local copy: ${ocFile.fileName}")

        return thumbnail
    }

    private fun thumbnailFromLocalFile(file: File, cacheKey: String?): Bitmap? {
        val localCacheKey = cacheKey ?: file.hashCode().toString()

        ThumbnailsCacheManager.getBitmapFromDiskCache(localCacheKey)?.let {
            Log_OC.v(TAG, "Thumbnail found in disk cache: ${file.path}")
            return it
        }

        val sizePx = ThumbnailsCacheManager.getPowerOfTwoThumbnailDimension()
        val bitmap = BitmapUtils.decodeSampledBitmapFromFile(file.absolutePath, sizePx, sizePx)
        if (bitmap == null) {
            Log_OC.w(TAG, "Cannot decode local file: ${file.path}")
            return null
        }

        Log_OC.d(TAG, "Thumbnail made from local file: ${file.path}")

        return ThumbnailsCacheManager.addThumbnailToCache(localCacheKey, bitmap, file.path, sizePx, sizePx)
    }
    // endregion

    // region static
    private companion object {
        val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val serialDispatcher = Dispatchers.IO.limitedParallelism(1)

        const val TAG = "ThumbnailGenerationTask"
        const val PNG_MIMETYPE = "image/png"
        const val PREVIEW_PATH = "/index.php/core/preview"
        const val TRASHBIN_PREVIEW_PATH = "/index.php/apps/files_trashbin/preview"
        const val PREVIEW_COVER_PARAMS = "&a=1&mode=cover&forceIcon=0"

        fun requireStorageManager(storageManager: FileDataStorageManager?): FileDataStorageManager =
            requireNotNull(storageManager) { "storageManager must not be NULL" }
    }
    // endregion
}
