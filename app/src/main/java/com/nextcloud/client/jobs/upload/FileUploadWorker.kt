/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2023 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2023 Nextcloud GmbH
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.nextcloud.client.jobs.upload

import android.app.Notification
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.nextcloud.client.account.User
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.client.device.PowerManagementService
import com.nextcloud.client.jobs.BackgroundJobManager
import com.nextcloud.client.jobs.BackgroundJobManagerImpl
import com.nextcloud.client.jobs.autoUpload.FileSystemRepository
import com.nextcloud.client.jobs.autoUpload.SyncFolderHelper
import com.nextcloud.client.jobs.utils.UploadErrorNotificationManager
import com.nextcloud.client.network.ConnectivityService
import com.nextcloud.client.preferences.AppPreferences
import com.nextcloud.utils.ForegroundServiceHelper
import com.nextcloud.utils.extensions.getPercent
import com.nextcloud.utils.extensions.isNonRetryable
import com.nextcloud.utils.extensions.isUserCancellation
import com.nextcloud.utils.extensions.isWaitingForMinFileAge
import com.nextcloud.utils.extensions.toFile
import com.owncloud.android.R
import com.owncloud.android.datamodel.ForegroundServiceType
import com.owncloud.android.datamodel.AutoUploadFolder
import com.owncloud.android.datamodel.AutoUploadFolderProvider
import com.owncloud.android.datamodel.OCFile
import com.nextcloud.utils.thumbnail.job.LocalFileThumbnailCreator
import com.nextcloud.utils.thumbnail.job.ThumbnailGenerationJob
import com.owncloud.android.datamodel.UploadsStorageManager
import com.owncloud.android.datamodel.UploadsStorageManager.UploadStatus
import com.owncloud.android.db.OCUpload
import com.owncloud.android.db.UploadResult
import com.owncloud.android.lib.common.OwnCloudAccount
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.OwnCloudClientManagerFactory
import com.owncloud.android.lib.common.network.OnDatatransferProgressListener
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.operations.UploadFileOperation
import com.owncloud.android.operations.factory.UploadFileOperationFactory
import com.owncloud.android.ui.notifications.NotificationUtils
import com.owncloud.android.utils.theme.ViewThemeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds

class FileUploadWorker(
    val uploadsStorageManager: UploadsStorageManager,
    val connectivityService: ConnectivityService,
    val powerManagementService: PowerManagementService,
    val userAccountManager: UserAccountManager,
    val viewThemeUtils: ViewThemeUtils,
    val localBroadcastManager: LocalBroadcastManager,
    private val backgroundJobManager: BackgroundJobManager,
    val preferences: AppPreferences,
    val filesystemRepository: FileSystemRepository,
    val syncedFolderProvider: AutoUploadFolderProvider,
    val context: Context,
    val uploadFileOperationFactory: UploadFileOperationFactory,
    params: WorkerParameters
) : CoroutineWorker(context, params),
    OnDatatransferProgressListener {

    companion object {
        val TAG: String = FileUploadWorker::class.java.simpleName

        const val NOTIFICATION_ERROR_ID: Int = 413

        const val ACCOUNT = "data_account"
        const val UPLOAD_IDS = "uploads_ids"
        const val CURRENT_BATCH_INDEX = "batch_index"
        const val TOTAL_UPLOAD_SIZE = "total_upload_size"
        const val SHOW_SAME_FILE_ALREADY_EXISTS_NOTIFICATION = "show_same_file_already_exists_notification"
        const val SKIP_AUTO_UPLOAD_CHECK = "skip_auto_upload_check"
        private const val BATCH_SIZE = 100

        const val EXTRA_ACCOUNT_NAME = "ACCOUNT_NAME"
        const val ACTION_CANCEL_BROADCAST = "CANCEL"
        const val LOCAL_BEHAVIOUR_COPY = 0
        const val LOCAL_BEHAVIOUR_MOVE = 1
        const val LOCAL_BEHAVIOUR_FORGET = 2
        const val LOCAL_BEHAVIOUR_DELETE = 3

        private val activeOperations = ConcurrentHashMap<Long, UploadFileOperation>()

        @JvmOverloads
        fun cancelUpload(remotePath: String?, accountName: String?, onCompleted: () -> Unit = {}) {
            val operation =
                activeOperations.values.find { it.remotePath == remotePath && it.user.accountName == accountName }

            operation?.let {
                Log_OC.d(TAG, "upload operation is cancelled: $remotePath")
                operation.cancel(ResultCode.USER_CANCELLED)
                activeOperations.remove(operation.ocUploadId)
            }

            onCompleted()
        }

        suspend fun cancelUploads(remotePaths: List<String>, accountName: String) {
            withContext(Dispatchers.IO) {
                remotePaths.forEach {
                    cancelUpload(it, accountName)
                }
            }
        }

        fun pauseActiveUploads() {
            activeOperations.values.forEach {
                Log_OC.d(TAG, "upload operation is paused: ${it.remotePath}")
                it.pause()
            }
            activeOperations.clear()
        }

        fun getCurrentUpload(id: Long?): UploadFileOperation? = activeOperations[id]

        fun isUploading(remotePath: String?, accountName: String?): Boolean = activeOperations.values.any {
            it.remotePath == remotePath && it.user.accountName == accountName
        }

        fun isUnlockingFolder(folder: OCFile): Boolean = activeOperations.values.any {
            it.unlockingFolder?.fileId == folder.fileId
        }

        /**
         * [activeOperations] tracks every upload running in this process, not only the ones this worker started.
         * Auto upload has to register here too, otherwise a retry pass sees its in-progress row as abandoned and
         * reschedules it, and the cancel action in the upload list has nothing to cancel.
         */
        fun registerActiveUpload(operation: UploadFileOperation) {
            activeOperations[operation.ocUploadId] = operation
        }

        fun unregisterActiveUpload(uploadId: Long) {
            activeOperations.remove(uploadId)
        }

        fun getUploadAction(action: String): Int = when (action) {
            "LOCAL_BEHAVIOUR_FORGET" -> LOCAL_BEHAVIOUR_FORGET
            "LOCAL_BEHAVIOUR_MOVE" -> LOCAL_BEHAVIOUR_MOVE
            "LOCAL_BEHAVIOUR_DELETE" -> LOCAL_BEHAVIOUR_DELETE
            else -> LOCAL_BEHAVIOUR_FORGET
        }
    }

    private var lastPercent = 0
    private val notificationId = Random.nextInt()
    private val notificationManager = UploadNotificationManager(context, viewThemeUtils, notificationId)
    private val intents = FileUploaderIntents(context)
    private val fileUploadEventBroadcaster = FileUploadEventBroadcaster(localBroadcastManager)
    private val retryPolicy = UploadDelayPolicy()

    override suspend fun doWork(): Result = try {
        trySetForeground()

        Log_OC.d(TAG, "FileUploadWorker started")
        val workerName = BackgroundJobManagerImpl.formatClassTag(this::class)
        backgroundJobManager.logStartOfWorker(workerName)

        val result = uploadFiles()
        backgroundJobManager.logEndOfWorker(workerName, result)
        notificationManager.dismissNotification()
        result
    } catch (t: Throwable) {
        Log_OC.e(TAG, "exception $t")
        activeOperations.values.forEach { it.cancel(null) }
        activeOperations.clear()
        Result.failure()
    } finally {
        notificationManager.dismissNotification()
        retryPolicy.reset()
    }

    private suspend fun trySetForeground() {
        try {
            val notificationTitle = notificationManager.currentOperationTitle
                ?: context.getString(R.string.foreground_service_upload)
            val notification = createNotification(notificationTitle)
            updateForegroundInfo(notification)
        } catch (e: Exception) {
            // Continue without foreground service - uploads will still work
            Log_OC.w(TAG, "Could not set foreground service: ${e.message}")
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val notificationTitle = notificationManager.currentOperationTitle
            ?: context.getString(R.string.foreground_service_upload)
        val notification = createNotification(notificationTitle)

        return ForegroundServiceHelper.createWorkerForegroundInfo(
            notificationId,
            notification,
            ForegroundServiceType.DataSync
        )
    }

    private suspend fun updateForegroundInfo(notification: Notification) {
        val foregroundInfo = ForegroundServiceHelper.createWorkerForegroundInfo(
            notificationId,
            notification,
            ForegroundServiceType.DataSync
        )
        setForeground(foregroundInfo)
    }

    private fun createNotification(title: String): Notification =
        NotificationCompat.Builder(context, NotificationUtils.NOTIFICATION_CHANNEL_UPLOAD)
            .setContentTitle(title)
            .setSmallIcon(R.drawable.uploads)
            .setOngoing(true)
            .setSound(null)
            .setVibrate(null)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .build()

    private enum class UploadFilesResult {
        Success,
        Error,
        Retry;

        fun toWorkerResult(): Result = when (this) {
            Success -> Result.success()
            Error -> Result.failure()
            Retry -> Result.retry()
        }
    }

    @Suppress("LongMethod", "DEPRECATION", "CyclomaticComplexMethod")
    private suspend fun uploadFiles(): Result = withContext(Dispatchers.IO) {
        val accountName = inputData.getString(ACCOUNT)
        if (accountName == null) {
            Log_OC.e(TAG, "accountName is null")
            return@withContext Result.failure()
        }

        val uploadIds = inputData.getLongArray(UPLOAD_IDS)
        if (uploadIds == null) {
            Log_OC.e(TAG, "uploadIds is null")
            return@withContext Result.failure()
        }

        val currentBatchIndex = inputData.getInt(CURRENT_BATCH_INDEX, -1)
        if (currentBatchIndex == -1) {
            Log_OC.e(TAG, "currentBatchIndex is -1, cancelling")
            return@withContext Result.failure()
        }

        val totalUploadSize = inputData.getInt(TOTAL_UPLOAD_SIZE, -1)
        if (totalUploadSize == -1) {
            Log_OC.e(TAG, "totalUploadSize is -1, cancelling")
            return@withContext Result.failure()
        }

        // since worker's policy is append or replace and account name comes from there no need check in the loop
        val optionalUser = userAccountManager.getUser(accountName)
        if (!optionalUser.isPresent) {
            Log_OC.e(TAG, "User not found for account: $accountName")
            return@withContext Result.failure()
        }

        val skipAutoUploadCheck = inputData.getBoolean(SKIP_AUTO_UPLOAD_CHECK, false)

        val user = optionalUser.get()
        val previouslyUploadedFileSize = currentBatchIndex * FileUploadHelper.MAX_FILE_COUNT
        val uploads = uploadsStorageManager.getUploadsByIds(uploadIds, accountName)
        val ocAccount = OwnCloudAccount(user.toPlatformAccount(), context)
        val client = OwnCloudClientManagerFactory.getDefaultSingleton().getClientFor(ocAccount, context)
        val syncFolderHelper = SyncFolderHelper(context)
        val syncedFolders = syncedFolderProvider.syncedFolders
        var hasRetryableFailure = false
        var hasNonRetryableFailure = false

        for ((index, upload) in uploads.withIndex()) {
            ensureActive()

            if (skip(upload)) {
                Log_OC.d(
                    TAG,
                    "skipping already settled upload: ${upload.remotePath}, " +
                        "status: ${upload.uploadStatus}, result: ${upload.lastResult}"
                )
                continue
            }

            if (isUploading(upload.remotePath, accountName)) {
                Log_OC.d(TAG, "skipping upload, another worker is still transferring it: ${upload.remotePath}")
                continue
            }

            delay(retryPolicy.getDelay().milliseconds)

            val matchingFolders = getMatchingSyncedFolders(upload, syncFolderHelper, syncedFolders)

            if (!skipAutoUploadCheck && isHandledByAutoUpload(upload, matchingFolders)) {
                Log_OC.d(TAG, "skipping upload, will be handled by AutoUploadWorker: ${upload.localPath}")
                uploadsStorageManager.uploadDao.deleteByRemotePathAndAccountName(
                    remotePath = upload.remotePath,
                    accountName = accountName
                )
                continue
            }

            if (preferences.isGlobalUploadPaused) {
                Log_OC.d(TAG, "Upload is paused, skip uploading files!")
                notificationManager.notifyPaused(
                    intents.openUploadListIntent(null)
                )
                return@withContext Result.success()
            }

            if (canExitEarly()) {
                notificationManager.showConnectionErrorNotification()
                return@withContext Result.retry()
            }

            fileUploadEventBroadcaster.sendUploadEnqueued(context)
            val operation = uploadFileOperationFactory.create(context, upload, this@FileUploadWorker, user = user)
            activeOperations[upload.uploadId] = operation

            val currentIndex = (index + 1)
            val currentUploadIndex = (currentIndex + previouslyUploadedFileSize)
            notificationManager.prepareForStart(
                operation,
                startIntent = intents.openUploadListIntent(operation),
                currentUploadIndex = currentUploadIndex,
                totalUploadSize = totalUploadSize
            )

            val result = try {
                withContext(Dispatchers.IO) {
                    upload(operation, user, client)
                }
            } finally {
                activeOperations.remove(upload.uploadId)
            }

            if (result.isSuccess && !operation.wasSkipped()) {
                markAsHandledInAutoUpload(upload, matchingFolders)
            }

            // check quota first
            if (result.code == ResultCode.QUOTA_EXCEEDED) {
                Log_OC.w(TAG, "Quota exceeded, stopping uploads")
                uploadsStorageManager.markInProgressUploadsAsQuotaExceeded(accountName)
                fileUploadEventBroadcaster.sendUploadCompleted(operation, result, context)
                return@withContext Result.failure()
            }

            if (!result.isSuccess && !result.code.isUserCancellation()) {
                Log_OC.e(TAG, "upload failed for ${upload.remotePath}: ${result.code}")
                if (UploadResult.fromOperationResult(result).isNonRetryable()) {
                    hasNonRetryableFailure = true
                } else {
                    hasRetryableFailure = true
                }
            }

            sendUploadFinishEvent(totalUploadSize, currentUploadIndex, operation, result)

            if (result.code == ResultCode.UNAUTHORIZED) {
                Log_OC.e(TAG, "credentials are no longer valid, stopping uploads")
                break
            }
        }

        val uploadFilesResult = when {
            hasRetryableFailure -> UploadFilesResult.Retry
            hasNonRetryableFailure -> UploadFilesResult.Error
            else -> UploadFilesResult.Success
        }

        return@withContext uploadFilesResult.toWorkerResult()
    }

    private fun skip(upload: OCUpload): Boolean = when (upload.uploadStatus) {
        UploadStatus.UPLOAD_SUCCEEDED, UploadStatus.UPLOAD_CANCELLED -> true
        UploadStatus.UPLOAD_FAILED -> upload.lastResult.isNonRetryable()
        else -> false
    }

    private suspend fun getMatchingSyncedFolders(
        upload: OCUpload,
        syncFolderHelper: SyncFolderHelper,
        syncedFolders: List<AutoUploadFolder>
    ): List<AutoUploadFolder> {
        if (!filesystemRepository.isBelongToAnyAutoFolder(upload.localPath)) return emptyList()
        val file = upload.localPath.toFile() ?: return emptyList()

        return syncedFolders.filter {
            it.account == upload.accountName &&
                it.isFileInFolderWithCorrectMediaType(file, upload.localPath) &&
                syncFolderHelper.getAutoUploadRemotePath(it, file) == upload.remotePath
        }
    }

    private fun isHandledByAutoUpload(upload: OCUpload, matchingFolders: List<AutoUploadFolder>): Boolean {
        // a retried auto upload always goes back to its folder, otherwise it would bypass the minimum file age
        if (upload.createdBy != UploadFileOperation.CREATED_BY_USER) return matchingFolders.isNotEmpty()

        val lastModified = File(upload.localPath).lastModified()
        val now = System.currentTimeMillis()
        return matchingFolders.any { it.isEnabled && !it.isWaitingForMinFileAge(lastModified, now) }
    }

    /**
     * Without this, auto upload would upload the file a second time once it reaches the minimum age.
     */
    private suspend fun markAsHandledInAutoUpload(upload: OCUpload, matchingFolders: List<AutoUploadFolder>) {
        matchingFolders.forEach { filesystemRepository.markFileAsHandled(upload.localPath, it) }
    }

    private fun sendUploadFinishEvent(
        totalUploadSize: Int,
        currentUploadIndex: Int,
        operation: UploadFileOperation,
        result: RemoteOperationResult<*>
    ) {
        val isLastUpload = currentUploadIndex == totalUploadSize

        val shouldBroadcast =
            (currentUploadIndex % BATCH_SIZE == 0 && totalUploadSize > BATCH_SIZE) ||
                isLastUpload

        if (shouldBroadcast) {
            fileUploadEventBroadcaster.sendUploadCompleted(
                operation,
                result,
                context
            )
        }
    }

    private fun canExitEarly(): Boolean {
        val result = !connectivityService.isConnected ||
            connectivityService.isInternetWalled() ||
            isStopped

        if (result) {
            Log_OC.d(TAG, "No internet connection, stopping worker.")
        } else {
            notificationManager.dismissErrorNotification()
        }

        return result
    }

    @Suppress("DEPRECATION")
    private suspend fun upload(
        operation: UploadFileOperation,
        user: User,
        client: OwnCloudClient
    ): RemoteOperationResult<Any?> = withContext(Dispatchers.IO) {
        var result: RemoteOperationResult<Any?>

        try {
            fileUploadEventBroadcaster.sendUploadStarted(operation, context)
            result = operation.execute(client)

            // only generate a thumbnail if the upload actually succeeded
            if (result.isSuccess) {
                val file = File(operation.originalStoragePath)
                val remoteId: String? = operation.file.remoteId
                ThumbnailGenerationJob(context, LocalFileThumbnailCreator(remoteId)).execute(file)
            }
        } catch (e: Exception) {
            Log_OC.e(TAG, "Error uploading", e)
            result = RemoteOperationResult(e)
        }

        if (!isStopped) {
            UploadErrorNotificationManager.handleResult(
                context,
                notificationManager,
                operation,
                result,
                onSameFileConflict = {
                    withContext(Dispatchers.Main) {
                        val showSameFileAlreadyExistsNotification =
                            inputData.getBoolean(SHOW_SAME_FILE_ALREADY_EXISTS_NOTIFICATION, false)
                        if (showSameFileAlreadyExistsNotification) {
                            notificationManager.showSameFileAlreadyExistsNotification(operation.fileName)
                        }
                    }
                },
                onLocked = {
                    retryPolicy.increase()
                }
            )
        }

        return@withContext result
    }

    @Suppress("MagicNumber")
    private val minProgressUpdateInterval = 750
    private var lastUpdateTime = 0L

    /**
     * Receives from [UploadFileOperation.normalUpload]
     */
    @Suppress("MagicNumber")
    override fun onTransferProgress(
        progressRate: Long,
        totalTransferredSoFar: Long,
        totalToTransfer: Long,
        fileAbsoluteName: String
    ) {
        val percent = getPercent(totalTransferredSoFar, totalToTransfer)
        val currentTime = System.currentTimeMillis()

        if (percent != lastPercent && (currentTime - lastUpdateTime) >= minProgressUpdateInterval) {
            notificationManager.run {
                val currentUploadFileOperation =
                    activeOperations.values.find { it.originalStoragePath == fileAbsoluteName }

                val accountName = currentUploadFileOperation?.user?.accountName
                val remotePath = currentUploadFileOperation?.remotePath

                updateUploadProgress(percent, currentUploadFileOperation)

                if (accountName != null && remotePath != null) {
                    val key: String = FileUploadHelper.buildRemoteName(accountName, remotePath)
                    val boundListener = FileUploadHelper.mBoundListeners[key]
                    val filename = currentUploadFileOperation.fileName ?: ""

                    boundListener?.onTransferProgress(
                        progressRate,
                        totalTransferredSoFar,
                        totalToTransfer,
                        filename
                    )
                }

                dismissOldErrorNotification(currentUploadFileOperation)
            }
            lastUpdateTime = currentTime
        }

        lastPercent = percent
    }
}
