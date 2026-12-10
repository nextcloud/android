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
    private val asyncTasks: MutableList<ThumbnailGenerationTask>,
    private val gridViewEnabled: Boolean,
    imageKey: String?,
    private val hideVideoOverlay: Boolean
) {

    @JvmOverloads
    constructor(
        imageView: ImageView,
        storageManager: FileDataStorageManager?,
        user: User?,
        asyncTasks: MutableList<ThumbnailGenerationTask> = mutableListOf(),
        gridViewEnabled: Boolean = false,
        imageKey: String? = null,
        hideVideoOverlay: Boolean = false
    ) : this(
        WeakReference(imageView),
        requireStorageManager(storageManager),
        user,
        asyncTasks,
        gridViewEnabled,
        imageKey,
        hideVideoOverlay
    )

    constructor(storageManager: FileDataStorageManager, user: User) :
        this(null, storageManager, user, mutableListOf(), false, null, false)

    constructor(imageView: ImageView) : this(WeakReference(imageView), null, null, mutableListOf(), false, null, false)

    @Volatile
    internal var source: ThumbnailSource? = null
        private set

    var imageKey: String? = imageKey
        private set

    @Volatile
    private var job: Job? = null

    private var listener: ThumbnailGenerationListener? = null

    val isFinished: Boolean
        get() = job?.let { it.isCancelled || it.isCompleted } == true

    fun setListener(listener: ThumbnailGenerationListener) {
        this.listener = listener
    }

    @JvmOverloads
    fun execute(target: ThumbnailGenerationTaskObject, dispatcher: CoroutineDispatcher = serialDispatcher) {
        job = mainScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val bitmap = runInterruptible(dispatcher) { generateInBackground(target) }

            onGenerated(bitmap)
        }
    }

    fun cancel() {
        job?.cancel()
    }

    @SuppressFBWarnings("Dm")
    @Suppress("TooGenericExceptionCaught")
    private fun generateInBackground(target: ThumbnailGenerationTaskObject): Bitmap? = try {
        val client = user?.let(::createClient) ?: ThumbnailsCacheManager.ownCloudClient

        source = target.source
        imageKey = target.imageKey

        generateThumbnail(target.source, client)
    } catch (_: OutOfMemoryError) {
        Log_OC.e(TAG, "Out of memory")
        null
    } catch (t: Throwable) {
        Log_OC.e(TAG, "Generation of thumbnail for $source failed", t)
        null
    }

    private fun createClient(user: User): OwnCloudClient = OwnCloudClientManagerFactory.getDefaultSingleton()
        .getClientFor(user.toOwnCloudAccount(), MainApp.getAppContext())
        .also(ThumbnailsCacheManager::setClient)

    private fun onGenerated(bitmap: Bitmap?) {
        if (bitmap != null && imageViewReference != null) {
            showThumbnail(bitmap, imageViewReference)
            listener?.onSuccess()
        } else {
            listener?.onError()
        }

        asyncTasks.remove(this)
    }

    private fun showThumbnail(bitmap: Bitmap, imageViewReference: WeakReference<ImageView>) {
        val imageView = imageViewReference.get() ?: return
        if (this !== ThumbnailsCacheManager.getBitmapWorkerTask(imageView)) return
        if (imageView.tag.toString() != tagId()) return

        BitmapUtils.setRoundedBitmapAccordingToListType(gridViewEnabled, bitmap, imageView)
    }

    private fun tagId(): String = when (val current = source) {
        is ThumbnailSource.ServerFile -> when (val file = current.file) {
            is OCFile -> file.fileId.toString()
            is TrashbinFile -> file.remoteId.toString()
            else -> ""
        }
        is ThumbnailSource.LocalFile -> current.file.hashCode().toString()
        null -> ""
    }

    private fun generateThumbnail(source: ThumbnailSource, client: OwnCloudClient?): Bitmap? = when (source) {
        is ThumbnailSource.ServerFile -> thumbnailFromServerFile(source.file, client)
            ?.withVideoOverlay(source.file.mimeType)
        is ThumbnailSource.LocalFile -> thumbnailFromLocalFile(source.file)
            ?.withVideoOverlay(FileStorageUtils.getMimeTypeFromName(source.file.absolutePath))
    }

    private fun Bitmap.withVideoOverlay(mimeType: String?): Bitmap =
        if (!hideVideoOverlay && MimeTypeUtil.isVideo(mimeType)) {
            VideoOverlayGenerator.addOverlay(this, MainApp.getAppContext())
        } else {
            this
        }

    private fun thumbnailFromServerFile(file: ServerFileInterface, client: OwnCloudClient?): Bitmap? {
        val imageKey = file.getSmallThumbnailKey()
        val updateEnforced = file is OCFile && file.isUpdateThumbnailNeeded

        if (updateEnforced) {
            Log_OC.d(TAG, "Thumbnail update enforced for file: ${file.fileName}")
        } else {
            ThumbnailsCacheManager.getBitmapFromDiskCache(imageKey)?.let {
                Log_OC.d(TAG, "Thumbnail found in disk cache for file: ${file.fileName}")
                return it
            }
            Log_OC.d(TAG, "Thumbnail not found in cache for file: ${file.fileName}")
        }

        val size = ThumbnailsCacheManager.getPowerOfTwoThumbnailDimension()
        val downloadedFile = (file as? OCFile)?.takeIf { it.isDown }
        val thumbnail = downloadedFile?.let { thumbnailFromDownloadedFile(it, imageKey, size) }
            ?: thumbnailFromResizedImage(file, size, updateEnforced)
            ?: downloadThumbnail(file, size, client)

        if (thumbnail == null) {
            Log_OC.w(TAG, "Failed to obtain thumbnail for file: ${file.fileName}")
            return null
        }

        Log_OC.d(TAG, "Adding final thumbnail to cache for file: ${file.fileName}")
        ThumbnailsCacheManager.addBitmapToCache(imageKey, thumbnail)

        return thumbnail
    }

    private fun thumbnailFromResizedImage(file: ServerFileInterface, size: Int, updateEnforced: Boolean): Bitmap? {
        val resizedImageKey = file.getBigThumbnailKey()
        val resizedImage = if (updateEnforced) null else ThumbnailsCacheManager.getBitmapFromDiskCache(resizedImageKey)
        if (resizedImage == null) {
            Log_OC.d(TAG, "No resized image cache available for file: ${file.fileName}")
            return null
        }

        val thumbnail = ThumbnailUtils.extractThumbnail(resizedImage, size, size, ThumbnailUtils.OPTIONS_RECYCLE_INPUT)
        Log_OC.d(TAG, "Thumbnail generated from resized image cache for file: ${file.fileName}")

        return thumbnail
    }

    @Suppress("TooGenericExceptionCaught")
    private fun downloadThumbnail(file: ServerFileInterface, size: Int, client: OwnCloudClient?): Bitmap? {
        if (file is OCFile && !file.isPreviewAvailable) {
            Log_OC.d(TAG, "Server reports no preview for file: ${file.fileName}")
            return null
        }
        if (client == null) return null

        Log_OC.d(TAG, "Attempting to download thumbnail from server for file: ${file.fileName}")
        var thumbnail: Bitmap? = null
        var getMethod: GetMethod? = null

        try {
            val uri = previewUri(client, file, size)
            Log_OC.d(TAG, "Downloading thumbnail URI: $uri")

            val request = ThumbnailsCacheManager.newThumbnailRequest(uri)
            getMethod = request

            val status = client.executeMethod(
                request,
                AppConstants.DEFAULT_READ_TIMEOUT_MS,
                AppConstants.DEFAULT_CONNECTION_TIMEOUT_MS
            )
            if (status == HttpStatus.SC_OK) {
                request.responseBodyAsStream.use { thumbnail = decodeThumbnail(it, file, size) }
            } else {
                client.exhaustResponse(request.responseBodyAsStream)
                Log_OC.w(TAG, "Failed to download thumbnail, HTTP status: $status")
            }

            val downloaded = thumbnail
            if (downloaded != null && PNG_MIMETYPE.equals(file.mimeType, ignoreCase = true)) {
                thumbnail = BitmapUtils.centerCropOnPngBackground(downloaded, size, size)
                Log_OC.d(TAG, "Handled PNG thumbnail for downloaded file: ${file.fileName}")
            }
        } catch (e: Exception) {
            Log_OC.e(TAG, "Exception downloading thumbnail for file: ${file.fileName}", e)
        } finally {
            getMethod?.releaseConnection()
        }

        return thumbnail
    }

    private fun previewUri(client: OwnCloudClient, file: ServerFileInterface, size: Int): String {
        val query = "?fileId=${file.localId}&x=$size&y=$size"

        return if (file is OCFile) {
            "${client.baseUri}$PREVIEW_PATH$query$PREVIEW_COVER_PARAMS"
        } else {
            "${client.baseUri}$TRASHBIN_PREVIEW_PATH$query"
        }
    }

    private fun decodeThumbnail(inputStream: InputStream?, file: ServerFileInterface, size: Int): Bitmap? {
        val bitmap = BitmapFactory.decodeStream(inputStream)
        if (bitmap == null) {
            Log_OC.w(TAG, "Downloaded thumbnail bitmap is null for file: ${file.fileName}")
            return null
        }

        val thumbnail = ThumbnailUtils.extractThumbnail(bitmap, size, size, ThumbnailUtils.OPTIONS_RECYCLE_INPUT)
        Log_OC.d(TAG, "Thumbnail downloaded and extracted for file: ${file.fileName}")

        return thumbnail
    }

    @Suppress("DEPRECATION")
    private fun thumbnailFromDownloadedFile(ocFile: OCFile, imageKey: String, size: Int): Bitmap? {
        val storagePath = ocFile.storagePath ?: return null

        Log_OC.d(TAG, "Generating thumbnail from local file: ${ocFile.fileName}")
        val bitmap = if (MimeTypeUtil.isVideo(ocFile.mimeType)) {
            ThumbnailUtils.createVideoThumbnail(storagePath, MediaStore.Images.Thumbnails.MINI_KIND)
        } else {
            BitmapUtils.decodeSampledBitmapFromFile(storagePath, size, size)
        } ?: return null

        val croppedBitmap = bitmap.centerCropIfPng(ocFile, size, size)
        val thumbnail = ThumbnailsCacheManager.addThumbnailToCache(imageKey, croppedBitmap, storagePath, size, size)
        ocFile.isUpdateThumbnailNeeded = false
        checkNotNull(storageManager).saveFile(ocFile)

        return thumbnail
    }

    private fun thumbnailFromLocalFile(file: File): Bitmap? {
        val cacheKey = imageKey ?: file.hashCode().toString()
        imageKey = file.getSmallThumbnailKey()

        ThumbnailsCacheManager.getBitmapFromDiskCache(cacheKey)?.let { return it }

        val size = ThumbnailsCacheManager.getPowerOfTwoThumbnailDimension()
        val bitmap = BitmapUtils.decodeSampledBitmapFromFile(file.absolutePath, size, size) ?: return null

        return ThumbnailsCacheManager.addThumbnailToCache(cacheKey, bitmap, file.path, size, size)
    }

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
}
