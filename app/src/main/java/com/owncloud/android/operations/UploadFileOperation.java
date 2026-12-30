/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2020-2023 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2021 Chris Narkiewicz <hello@ezaquarii.com>
 * SPDX-FileCopyrightText: 2017-2018 Andy Scherzinger <info@andy-scherzinger.de>
 * SPDX-FileCopyrightText: 2016 ownCloud Inc.
 * SPDX-FileCopyrightText: 2012 David A. Velasco <dvelasco@solidgear.es>
 * SPDX-License-Identifier: GPL-2.0-only AND (AGPL-3.0-or-later OR GPL-2.0-only)
 */
package com.owncloud.android.operations;

import android.content.Context;
import android.text.TextUtils;
import android.text.format.Formatter;

import com.nextcloud.client.account.User;
import com.nextcloud.client.device.PowerManagementService;
import com.nextcloud.client.jobs.upload.FileUploadHelper;
import com.nextcloud.client.jobs.upload.FileUploadWorker;
import com.nextcloud.client.network.ConnectivityService;
import com.nextcloud.utils.AppConstants;
import com.nextcloud.utils.autoRename.AutoRename;
import com.nextcloud.utils.thumbnail.job.ServerFileThumbnailCreator;
import com.nextcloud.utils.thumbnail.job.ThumbnailGenerationJob;
import com.owncloud.android.datamodel.FileDataStorageManager;
import com.owncloud.android.datamodel.OCFile;
import com.owncloud.android.datamodel.UploadsStorageManager;
import com.owncloud.android.db.OCUpload;
import com.owncloud.android.files.services.NameCollisionPolicy;
import com.owncloud.android.lib.common.OwnCloudClient;
import com.owncloud.android.lib.common.network.OnDatatransferProgressListener;
import com.owncloud.android.lib.common.network.ProgressiveDataTransfer;
import com.owncloud.android.lib.common.operations.OperationCancelledException;
import com.owncloud.android.lib.common.operations.RemoteOperationResult;
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode;
import com.owncloud.android.lib.common.utils.Log_OC;
import com.owncloud.android.lib.resources.files.ChunkedFileUploadRemoteOperation;
import com.owncloud.android.lib.resources.files.ReadFileRemoteOperation;
import com.owncloud.android.lib.resources.files.UploadFileRemoteOperation;
import com.owncloud.android.lib.resources.files.model.RemoteFile;
import com.owncloud.android.lib.resources.status.NextcloudVersion;
import com.owncloud.android.lib.resources.status.OCCapability;
import com.owncloud.android.operations.common.SyncOperation;
import com.owncloud.android.operations.upload.RemoteFileExistence;
import com.owncloud.android.operations.upload.UploadFileChecker;
import com.owncloud.android.operations.upload.UploadFileException;
import com.owncloud.android.operations.upload.UploadFileOperationExtensionsKt;
import com.owncloud.android.operations.upload.UploadFileResolver;
import com.owncloud.android.operations.upload.UploadLocalFileTransfer;
import com.owncloud.android.utils.FileStorageUtils;
import com.owncloud.android.utils.FileUtil;
import com.owncloud.android.utils.MimeTypeUtil;
import com.owncloud.android.utils.theme.CapabilityUtils;

import org.apache.commons.httpclient.HttpStatus;
import org.apache.commons.httpclient.methods.RequestEntity;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import androidx.annotation.CheckResult;
import androidx.annotation.Nullable;

/**
 * Operation performing the update in the ownCloud server of a file that was modified locally.
 */
public class UploadFileOperation extends SyncOperation {

    private static final String TAG = UploadFileOperation.class.getSimpleName();

    public static final int CREATED_BY_USER = 0;
    public static final int CREATED_AS_INSTANT_PICTURE = 1;
    public static final int CREATED_AS_INSTANT_VIDEO = 2;
    public static final int MISSING_FILE_PERMISSION_NOTIFICATION_ID = 2501;

    /**
     * OCFile which is to be uploaded.
     */
    private OCFile mFile;

    /**
     * Original OCFile which is to be uploaded in case file had to be renamed (if nameCollisionPolicy==RENAME and remote
     * file already exists).
     */
    private OCFile mOldFile;
    private String mRemotePath;
    String mFolderUnlockToken;
    private volatile boolean mRemoteFolderToBeCreated;
    private NameCollisionPolicy mNameCollisionPolicy;
    private int mLocalBehaviour;
    private volatile int mCreatedBy;
    private boolean mOnWifiOnly;
    private boolean mWhilePluggedInOnly;
    private boolean mIgnoringPowerSaveMode;
    final boolean mDisableRetries;

    private volatile boolean mWasRenamed;
    private volatile boolean mWasSkipped;
    private long mOCUploadId;
    /**
     * Local path to file which is to be uploaded (before any possible renaming or moving).
     */
    private String mOriginalStoragePath;
    private final Set<OnDatatransferProgressListener> mDataTransferListeners = new HashSet<>();
    private OnRenameListener mRenameUploadListener;

    final AtomicBoolean mCancellationRequested = new AtomicBoolean(false);
    final AtomicBoolean mUploadStarted = new AtomicBoolean(false);
    private final AtomicBoolean mPaused = new AtomicBoolean(false);

    private Context mContext;

    UploadFileRemoteOperation mUploadOperation;

    private RequestEntity mEntity;

    private final User user;
    final OCUpload mUpload;
    private final UploadsStorageManager uploadsStorageManager;
    final ConnectivityService connectivityService;

    private volatile boolean encryptedAncestor;
    volatile OCFile unlockingFolder;
    OCFile duplicatedEncryptedFile;
    private AtomicBoolean missingPermissionThrown = new AtomicBoolean(false);
    final UploadFileResolver uploadFileResolver;
    final UploadLocalFileTransfer localFileTransfer;
    final UploadFileChecker uploadFileChecker;

    public static OCFile obtainNewOCFileToUpload(String remotePath, String localPath, String mimeType) {
        return UploadFileResolver.obtainNewOCFileToUpload(remotePath, localPath, mimeType);
    }

    public UploadFileOperation(UploadsStorageManager uploadsStorageManager,
                               ConnectivityService connectivityService,
                               PowerManagementService powerManagementService,
                               User user,
                               OCFile file,
                               OCUpload upload,
                               NameCollisionPolicy nameCollisionPolicy,
                               int localBehaviour,
                               Context context,
                               boolean onWifiOnly,
                               boolean whilePluggedInOnly,
                               FileDataStorageManager storageManager) {
        this(uploadsStorageManager,
             connectivityService,
             powerManagementService,
             user,
             file,
             upload,
             nameCollisionPolicy,
             localBehaviour,
             context,
             onWifiOnly,
             whilePluggedInOnly,
             true,
             storageManager);
    }

    public UploadFileOperation(UploadsStorageManager uploadsStorageManager,
                               ConnectivityService connectivityService,
                               PowerManagementService powerManagementService,
                               User user,
                               OCFile file,
                               OCUpload upload,
                               NameCollisionPolicy nameCollisionPolicy,
                               int localBehaviour,
                               Context context,
                               boolean onWifiOnly,
                               boolean whilePluggedInOnly,
                               boolean disableRetries,
                               FileDataStorageManager storageManager) {
        super(storageManager);

        if (upload == null) {
            Log_OC.e(TAG, "UploadFileOperation upload is null cant construct");
            throw new IllegalArgumentException("Illegal NULL file in UploadFileOperation creation");
        }
        if (TextUtils.isEmpty(upload.getLocalPath())) {
            Log_OC.e(TAG, "UploadFileOperation local path is null cant construct");
            throw new IllegalArgumentException(
                "Illegal file in UploadFileOperation; storage path invalid: "
                    + upload.getLocalPath());
        }
        Log_OC.d(TAG, "creating upload file operation, user: " + user.getAccountName() + " upload account name " + upload.getAccountName());
        this.uploadsStorageManager = uploadsStorageManager;
        this.connectivityService = connectivityService;
        this.user = user;
        mUpload = upload;
        if (file == null) {
            Log_OC.w(TAG, "UploadFileOperation file is null, obtaining from upload");
            mFile = obtainNewOCFileToUpload(
                upload.getRemotePath(),
                upload.getLocalPath(),
                upload.getMimeType());
        } else {
            mFile = file;
        }
        mOnWifiOnly = onWifiOnly;
        mWhilePluggedInOnly = whilePluggedInOnly;
        mRemotePath = upload.getRemotePath();
        mNameCollisionPolicy = nameCollisionPolicy;
        mLocalBehaviour = localBehaviour;
        mOriginalStoragePath = Objects.requireNonNull(mFile.getStoragePath(), "Missing storage path");
        mContext = context;
        mOCUploadId = upload.getUploadId();
        mCreatedBy = upload.getCreatedBy();
        mRemoteFolderToBeCreated = upload.isCreateRemoteFolder();
        // Ignore power save mode only if user explicitly created this upload
        mIgnoringPowerSaveMode = mCreatedBy == CREATED_BY_USER;
        mFolderUnlockToken = upload.getFolderUnlockToken();
        mDisableRetries = disableRetries;
        uploadFileResolver = new UploadFileResolver(this);
        localFileTransfer = new UploadLocalFileTransfer(context,
                                                        user.getAccountName(),
                                                        mOriginalStoragePath,
                                                        localBehaviour,
                                                        mCancellationRequested);
        uploadFileChecker = new UploadFileChecker(connectivityService,
                                                  powerManagementService,
                                                  user,
                                                  context,
                                                  uploadFileResolver);
    }

    public boolean isWifiRequired() {
        return mOnWifiOnly;
    }

    public boolean isPluggedInRequired() {
        return mWhilePluggedInOnly;
    }

    public boolean isIgnoringPowerSaveMode() {
        return mIgnoringPowerSaveMode;
    }

    public void setIgnoringPowerSaveMode(boolean value) {
        this.mIgnoringPowerSaveMode = value;
    }

    public User getUser() {
        return user;
    }

    public String getFileName() {
        return (mFile != null) ? mFile.getFileName() : null;
    }

    public OCFile getFile() {
        return mFile;
    }

    /**
     * If remote file was renamed, return original OCFile which was uploaded. Is null is file was not renamed.
     */
    @Nullable
    public OCFile getOldFile() {
        return mOldFile;
    }

    public String getOriginalStoragePath() {
        return mOriginalStoragePath;
    }

    public String getStoragePath() {
        return mFile.getStoragePath();
    }

    public String getRemotePath() {
        return mFile.getRemotePath();
    }

    public String getDecryptedRemotePath() {
        return mFile.getDecryptedRemotePath();
    }

    @Nullable
    public OCFile getUnlockingFolder() {
        return unlockingFolder;
    }

    public String getMimeType() {
        return mFile.getMimeType();
    }

    public int getLocalBehaviour() {
        return mLocalBehaviour;
    }

    public UploadFileOperation setRemoteFolderToBeCreated() {
        mRemoteFolderToBeCreated = true;

        return this;
    }

    public boolean wasRenamed() {
        return mWasRenamed;
    }

    public boolean wasSkipped() {
        return mWasSkipped;
    }

    public void setCreatedBy(int createdBy) {
        mCreatedBy = createdBy;
        if (createdBy < CREATED_BY_USER || CREATED_AS_INSTANT_VIDEO < createdBy) {
            mCreatedBy = CREATED_BY_USER;
        }
    }

    public int getCreatedBy() {
        return mCreatedBy;
    }

    public boolean isInstantPicture() {
        return mCreatedBy == CREATED_AS_INSTANT_PICTURE;
    }

    public boolean isInstantVideo() {
        return mCreatedBy == CREATED_AS_INSTANT_VIDEO;
    }

    public void setOCUploadId(long id) {
        mOCUploadId = id;
    }

    public long getOCUploadId() {
        return mOCUploadId;
    }

    public UploadsStorageManager getUploadsStorageManager() {
        return uploadsStorageManager;
    }

    public Set<OnDatatransferProgressListener> getDataTransferListeners() {
        return mDataTransferListeners;
    }

    public void addDataTransferProgressListener(OnDatatransferProgressListener listener) {
        synchronized (mDataTransferListeners) {
            mDataTransferListeners.add(listener);
        }
        if (mEntity != null) {
            ((ProgressiveDataTransfer) mEntity).addDataTransferProgressListener(listener);
        }
        if (mUploadOperation != null) {
            mUploadOperation.addDataTransferProgressListener(listener);
        }
    }

    public void removeDataTransferProgressListener(OnDatatransferProgressListener listener) {
        synchronized (mDataTransferListeners) {
            mDataTransferListeners.remove(listener);
        }
        if (mEntity != null) {
            ((ProgressiveDataTransfer) mEntity).removeDataTransferProgressListener(listener);
        }
        if (mUploadOperation != null) {
            mUploadOperation.removeDataTransferProgressListener(listener);
        }
    }

    public UploadFileOperation addRenameUploadListener(OnRenameListener listener) {
        mRenameUploadListener = listener;

        return this;
    }

    public Context getContext() {
        return mContext;
    }

    public boolean isMissingPermissionThrown() {
        return missingPermissionThrown.get();
    }

    @Override
    @SuppressWarnings("PMD.AvoidDuplicateLiterals")
    protected RemoteOperationResult run(OwnCloudClient client) {
        Log_OC.d(TAG, "------- Upload File Operation Started -------");
        if (TextUtils.isEmpty(getStoragePath())) {
            Log_OC.e(TAG, "Upload cancelled for " + getStoragePath() + ": file path is null or empty.");
            return new RemoteOperationResult<>(new UploadFileException.EmptyOrNullFilePath());
        }

        final var localFile = new File(getStoragePath());
        if (!localFile.exists()) {
            Log_OC.e(TAG, "Upload cancelled for " + getStoragePath() + ": local file not exists.");
            return new RemoteOperationResult<>(ResultCode.LOCAL_FILE_NOT_FOUND);
        }

        if (!localFile.canRead()) {
            Log_OC.e(TAG, "Upload cancelled for " + getStoragePath() + ": file is not readable or inaccessible.");
            UploadFileOperationExtensionsKt.showStoragePermissionNotification(this);
            missingPermissionThrown.set(true);
            return new RemoteOperationResult<>(new UploadFileException.MissingPermission());
        }

        mCancellationRequested.set(false);
        mPaused.set(false);
        mUploadStarted.set(true);

        uploadFileResolver.updateSize(0);
        Log_OC.d(TAG, "file size set to 0KB before upload");

        String remoteParentPath = new File(getRemotePath()).getParent();
        if (remoteParentPath == null) {
            Log_OC.e(TAG, "remoteParentPath is null: " + getRemotePath());
            return new RemoteOperationResult<>(ResultCode.UNKNOWN_ERROR);
        }
        remoteParentPath = remoteParentPath.endsWith(OCFile.PATH_SEPARATOR)
            ? remoteParentPath
            : remoteParentPath + OCFile.PATH_SEPARATOR;

        final String renamedRemoteParentPath = AutoRename.INSTANCE.rename(remoteParentPath, getCapabilities());
        if (!remoteParentPath.equals(renamedRemoteParentPath)) {
            Log_OC.w(TAG, "remoteParentPath was renamed: " + remoteParentPath + " → " + renamedRemoteParentPath);
        }
        remoteParentPath = renamedRemoteParentPath;

        OCFile parent = getStorageManager().getFileByPath(remoteParentPath);
        Log_OC.d(TAG, "parent lookup for path: " + remoteParentPath + " → " +
            (parent == null ? "not found in DB" : "found, id=" + parent.getFileId()));


        // Nextcloud 32+ creates missing parent folders on PUT, but not for chunked uploads.
        // After server implement this check should be removed: https://github.com/nextcloud/server/issues/57875
        final boolean serverCreatesParentFolders =
            getCapabilities().getVersion().isNewerOrEqual(NextcloudVersion.nextcloud_32) &&
                !isChunkedUpload(localFile.length());
        if (!serverCreatesParentFolders) {
            final boolean isResumingEncryptedUpload = (mFolderUnlockToken != null && !mFolderUnlockToken.isEmpty());
            if (!isResumingEncryptedUpload && (parent == null || mRemoteFolderToBeCreated)) {
                Log_OC.d(TAG, "verifying remote parent folder exists: " + remoteParentPath);
                final var result = uploadFileChecker.ensureFolderExists(client,
                                                                        getStorageManager(),
                                                                        remoteParentPath,
                                                                        mRemoteFolderToBeCreated);

                if (!result.isSuccess()) {
                    Log_OC.e(TAG, "ensureFolderExists failed for: " + remoteParentPath + ", code: " +
                        result.getCode() + ", message: " + result.getMessage());
                    return result;
                }

                parent = getStorageManager().getFileByPath(remoteParentPath);
                if (parent == null) {
                    Log_OC.e(TAG, "parent still null after ensureFolderExists: " + remoteParentPath);
                    return new RemoteOperationResult<>(ResultCode.UNKNOWN_ERROR);
                }

                Log_OC.d(TAG, "remote parent folder confirmed: " + remoteParentPath + ", id=" + parent.getFileId());
            }

            if (parent == null) {
                Log_OC.e(TAG, "parent is null, cannot proceed: " + remoteParentPath + "," + " unlock token: " + mFolderUnlockToken);
                return new RemoteOperationResult<>(false, "Parent folder not found", HttpStatus.SC_NOT_FOUND);
            }
        }

        // check if any parent is encrypted
        encryptedAncestor = FileStorageUtils.checkEncryptionStatus(parent, getStorageManager());
        mFile.setEncrypted(encryptedAncestor);
        if (parent != null) {
            mFile.setParentId(parent.getFileId());
        }

        RemoteOperationResult result;
        if (encryptedAncestor) {
            Log_OC.d(TAG, "⬆️🔗" + "encrypted upload");
            final var encryptedParent = Objects.requireNonNull(parent, "Encrypted upload requires a parent folder");
            result = new EncryptedFileUploader(this, client, encryptedParent).upload();
        } else {
            Log_OC.d(TAG, "⬆️" + "normal upload");
            result = normalUpload(client);
        }

        if (result.isSuccess() && serverCreatesParentFolders) {
            // Add the folders that the server creates automatically (from Nextcloud 32) to local db
            getStorageManager().createDirectoryTree(remoteParentPath, null);
        }

        return result;
    }

    boolean isChunkedUpload(long size) {
        final long serverMaxChunkSize = getCapabilities().getChunkedUploadMaxSize();

        return size > ChunkedFileUploadRemoteOperation.chunkSize(mOnWifiOnly, serverMaxChunkSize);
    }

    private RemoteOperationResult normalUpload(OwnCloudClient client) {
        RemoteOperationResult<?> result = null;
        File temporalFile = null;
        File originalFile = new File(mOriginalStoragePath);
        File expectedFile = null;

        try {
            result = uploadFileChecker.checkConditions(getRemotePath(), originalFile, mOnWifiOnly, mWhilePluggedInOnly, mIgnoringPowerSaveMode);
            if (result != null) {
                return result;
            }

            final var collisionResult = checkNameCollision(null, client, null, false);
            if (collisionResult != null) {
                Log_OC.e(TAG, "name collision detected");
                result = collisionResult;
                return collisionResult;
            }

            String expectedPath = FileStorageUtils.getDefaultSavePathFor(user.getAccountName(), mFile);
            expectedFile = new File(expectedPath);

            result = localFileTransfer.copyToTemporalFileIfNeeded(mFile, originalFile, expectedPath);
            if (!result.isSuccess()) {
                Log_OC.e(TAG, "file copying failed");
                return result;
            }

            // Get the last modification date of the file from the file system
            long lastModifiedTimestamp = originalFile.lastModified() / AppConstants.MILLIS_PER_SECOND;
            final Long creationTimestamp = FileUtil.getCreationTimestamp(originalFile);

            Path filePath = Paths.get(mFile.getStoragePath());

            // file does not exists in storage
            if (!Files.exists(filePath)) {
                Log_OC.e(TAG, "file not found exception: normal upload, probably file in sd card");
                String temporalPath = FileStorageUtils.getInternalTemporalPath(user.getAccountName(), mContext) +
                    mFile.getRemotePath();
                mFile.setStoragePath(temporalPath);
                temporalFile = new File(temporalPath);

                Files.deleteIfExists(Paths.get(temporalPath));
                result = localFileTransfer.copy(originalFile, temporalFile);

                if (!result.isSuccess()) return result;

                if (temporalFile.length() != originalFile.length()) {
                    Log_OC.e(TAG, "temporal file and original file lengths are not same - result is LOCK_FAILED");
                    result = new RemoteOperationResult<>(ResultCode.LOCK_FAILED);
                }
                filePath = temporalFile.toPath();
            }

            // file exists in storage
            try (FileChannel channel = FileChannel.open(filePath, StandardOpenOption.READ)) {
                FileLock fileLock = null;
                try {
                    // request a shared lock instead of exclusive one, since we are just reading file
                    fileLock = channel.tryLock(0L, Long.MAX_VALUE, true);
                    Log_OC.d(TAG ,"🔒" + "file locked");
                } catch (OverlappingFileLockException e) {
                    Log_OC.e(TAG, "shared lock overlap detected; proceeding safely.");
                }

                // determine size
                long size;
                try {
                    size = channel.size();
                } catch (Exception e) {
                    Log_OC.e(TAG, "failed to determine file size from channel: ", e);

                    try {
                        size = Files.size(filePath);
                    } catch (Exception exception) {
                        Log_OC.e(TAG, "failed to determine file size from nio.File: ", exception);
                        result = new RemoteOperationResult<>(ResultCode.FILE_NOT_FOUND);
                        return result;
                    }
                }

                final var formattedFileSize = Formatter.formatFileSize(mContext, size);
                uploadFileResolver.updateSize(size);
                Log_OC.d(TAG, "file size set to " + formattedFileSize);

                final long serverMaxChunkSize = getCapabilities().getChunkedUploadMaxSize();
                if (isChunkedUpload(size)) {
                    Log_OC.d(TAG, "chunked upload operation will be used");

                    boolean onWifiConnection = connectivityService.getConnectivity().isWifi();
                    mUploadOperation = new ChunkedFileUploadRemoteOperation(
                        mFile.getStoragePath(), mFile.getRemotePath(), mFile.getMimeType(),
                        mFile.getEtagInConflict(), lastModifiedTimestamp, creationTimestamp,
                        onWifiConnection, mDisableRetries, serverMaxChunkSize);
                } else {
                    Log_OC.d(TAG, "upload file operation will be used");

                    mUploadOperation = new UploadFileRemoteOperation(
                        mFile.getStoragePath(), mFile.getRemotePath(), mFile.getMimeType(),
                        mFile.getEtagInConflict(), lastModifiedTimestamp, creationTimestamp,
                        mDisableRetries);
                }

                Log_OC.d(TAG, "upload type operation determined");

                /**
                 * Adds the onTransferProgress in FileUploadWorker
                 * {@link FileUploadWorker#onTransferProgress(long, long, long, String)()}
                 */
                for (OnDatatransferProgressListener mDataTransferListener : mDataTransferListeners) {
                    mUploadOperation.addDataTransferProgressListener(mDataTransferListener);
                }

                if (mCancellationRequested.get()) {
                    Log_OC.e(TAG, "upload operation cancelled");
                    throw new OperationCancelledException();
                }

                // execute
                if (result.isSuccess() && mUploadOperation != null) {
                    Log_OC.d(TAG, "upload operation completed");
                    result = mUploadOperation.execute(client);
                }

                // move local temporal file or original file to its corresponding
                // location in the Nextcloud local folder
                if (!result.isSuccess() && result.getHttpCode() == HttpStatus.SC_PRECONDITION_FAILED) {
                    Log_OC.e(TAG, "upload operation failed with SC_PRECONDITION_FAILED");
                    result = new RemoteOperationResult<>(ResultCode.SYNC_CONFLICT);
                }

                if (fileLock != null && fileLock.isValid()) {
                    fileLock.release();
                    Log_OC.d(TAG ,"🔓" + "file lock released");
                }
            }
        } catch (FileNotFoundException e) {
            Log_OC.e(TAG, "normalupload(): file not found exception");
            result = new RemoteOperationResult<>(ResultCode.LOCAL_FILE_NOT_FOUND);
        } catch (Exception e) {
            Log_OC.e(TAG, "normalupload(): exception: ", e);
            result = new RemoteOperationResult<>(e);
        } finally {
            Log_OC.d(TAG, "normalupload(): finally block");

            mUploadStarted.set(false);

            // clean up temporal file if it exists
            try {
                if (temporalFile != null) {
                    if (temporalFile.exists() && !temporalFile.delete()) {
                        Log_OC.e(TAG, "Could not delete temporal file");
                    }
                } else {
                    Log_OC.d(TAG, "temporal file is null - internal storage is used instead of sd-card");
                }
            } catch (Exception e) {
                Log_OC.e(TAG, "an exception occurred during deletion of temporal file: ", e);
            }

            if (result == null) {
                Log_OC.e(TAG, "result is null, UNKNOWN_ERROR");
                result = new RemoteOperationResult<>(ResultCode.UNKNOWN_ERROR);
            }

            logResult(result, mOriginalStoragePath, mRemotePath);
            uploadsStorageManager.updateDatabaseUploadResult(result, this);
            localFileTransfer.deleteTemporalCopyUnlessConflict(result.getCode());
        }

        if (result.isSuccess()) {
            handleLocalBehaviour(temporalFile, expectedFile, originalFile, client);
        } else if (result.getCode() == ResultCode.SYNC_CONFLICT) {
            getStorageManager().saveConflict(mFile, mFile.getEtagInConflict());
        }

        Log_OC.d(TAG, "returning normalupload() result");

        return result;
    }

    void logResult(RemoteOperationResult<?> result, String sourcePath, String targetPath) {
        if (result.isSuccess()) {
            Log_OC.i(TAG, "Upload of " + sourcePath + " to " + targetPath + ": " + result.getLogMessage());
        } else {
            if (result.getException() != null) {
                if (result.isCancelled()) {
                    Log_OC.w(TAG, "Upload of " + sourcePath + " to " + targetPath + ": "
                        + result.getLogMessage());
                } else {
                    Log_OC.e(TAG, "Upload of " + sourcePath + " to " + targetPath + ": "
                        + result.getLogMessage(), result.getException());
                }
            } else {
                Log_OC.e(TAG, "Upload of " + sourcePath + " to " + targetPath + ": " + result.getLogMessage());
            }
        }
    }

    @CheckResult
    RemoteOperationResult checkNameCollision(OCFile parentFile,
                                             OwnCloudClient client,
                                             List<String> fileNames,
                                             boolean encrypted)
        throws OperationCancelledException {
        Log_OC.d(TAG, "Checking name collision in server");

        final var existence = UploadFileChecker.checkFileExistence(client, mRemotePath, fileNames, encrypted);

        if (existence == RemoteFileExistence.UNAUTHORIZED) {
            Log_OC.e(TAG, "existence check answered with unauthorized, credentials are no longer valid");
            return new RemoteOperationResult<>(ResultCode.UNAUTHORIZED);
        }

        if (existence == RemoteFileExistence.CHECK_FAILED) {
            Log_OC.e(TAG, "existence check failed, cannot tell whether the upload would overwrite " + mRemotePath);
            return new RemoteOperationResult<>(ResultCode.UNKNOWN_ERROR);
        }

        if (existence == RemoteFileExistence.EXISTS) {
            switch (mNameCollisionPolicy) {
                case SKIP:
                    Log_OC.d(TAG, "user choose to skip upload if same file exists");
                    mWasSkipped = true;
                    return new RemoteOperationResult<>(ResultCode.OK);
                case RENAME:
                    final String availableRemotePath =
                        UploadFileChecker.findAvailableRemotePath(client, mRemotePath, fileNames, encrypted);
                    if (availableRemotePath == null) {
                        Log_OC.e(TAG, "no available remote path to rename " + mRemotePath);
                        return new RemoteOperationResult<>(ResultCode.UNKNOWN_ERROR);
                    }

                    mRemotePath = availableRemotePath;
                    mWasRenamed = true;

                    final var newFile = uploadFileResolver.createNewOCFile(mFile, mRemotePath);
                    mOldFile = mFile;
                    mFile = newFile;

                    Log_OC.d(TAG, "File renamed as " + mRemotePath);
                    if (mRenameUploadListener != null) {
                        mRenameUploadListener.onRenameUpload();
                    }
                    break;
                case OVERWRITE:
                    if (parentFile != null && encrypted) {
                        duplicatedEncryptedFile = getStorageManager().findDuplicatedFile(parentFile, mFile);
                    }

                    Log_OC.d(TAG, "Overwriting file");
                    break;
                case ASK_USER:
                    Log_OC.d(TAG, "Name collision; asking the user what to do");

                    // check if its real SYNC_CONFLICT
                    boolean isSameFileOnRemote = false;
                    if (mFile != null) {
                        isSameFileOnRemote = FileUploadHelper.Companion.instance()
                            .isSameFileOnRemote(user, mFile.getStoragePath(), mRemotePath, mContext);
                    }

                    if (isSameFileOnRemote) {
                        return new RemoteOperationResult<>(ResultCode.OK);
                    } else {
                        return new RemoteOperationResult<>(ResultCode.SYNC_CONFLICT);
                    }
            }
        }

        if (mCancellationRequested.get()) {
            throw new OperationCancelledException();
        }

        return null;
    }

    private void deleteNonExistingFile(File file) {
        if (file.exists()) {
            return;
        }

        Log_OC.d(TAG, "deleting non-existing file from upload list and file list");

        uploadsStorageManager.removeUpload(mOCUploadId);

        // some chunks can be uploaded and can still exists in db thus we have to remove it as well
        getStorageManager().removeFile(mFile, true, true);
    }

    void handleLocalBehaviour(File temporalFile,
                              File expectedFile,
                              File originalFile,
                              OwnCloudClient client) {

        // only LOCAL_BEHAVIOUR_COPY not using original file
        if (mLocalBehaviour != FileUploadWorker.LOCAL_BEHAVIOUR_COPY) {
            // if file is not exists we should only delete from our app
            deleteNonExistingFile(originalFile);
        }

        Log_OC.d(TAG, "handling local behaviour for: " + originalFile.getName() + " behaviour: " + mLocalBehaviour);

        switch (mLocalBehaviour) {
            case FileUploadWorker.LOCAL_BEHAVIOUR_DELETE:
                Log_OC.d(TAG, "DELETE local behaviour will be handled");
                try {
                    Files.delete(originalFile.toPath());
                } catch (IOException e) {
                    Log_OC.e(TAG, "Could not delete original file: " + originalFile.getAbsolutePath(), e);
                }
                mFile.setStoragePath("");
                getStorageManager().deleteFileInMediaScan(originalFile.getAbsolutePath());
                saveUploadedFile(client);
                break;

            case FileUploadWorker.LOCAL_BEHAVIOUR_COPY:
                Log_OC.d(TAG, "COPY local behaviour will be handled");
                if (temporalFile != null) {
                    try {
                        localFileTransfer.move(temporalFile, expectedFile);
                    } catch (IOException e) {
                        Log_OC.e(TAG, e.getMessage());

                        // handling non-existing file for local copy as well
                        deleteNonExistingFile(temporalFile);
                    }
                } else if (originalFile != null) {
                    try {
                        localFileTransfer.copy(originalFile, expectedFile);
                    } catch (IOException e) {
                        Log_OC.e(TAG, e.getMessage());
                    }
                }
                mFile.setStoragePath(expectedFile.getAbsolutePath());
                saveUploadedFile(client);
                if (MimeTypeUtil.isMedia(mFile.getMimeType())) {
                    FileDataStorageManager.triggerMediaScan(expectedFile.getAbsolutePath());
                }
                break;

            case FileUploadWorker.LOCAL_BEHAVIOUR_MOVE:
                Log_OC.d(TAG, "MOVE local behaviour will be handled");
                String expectedPath = FileStorageUtils.getDefaultSavePathFor(user.getAccountName(), mFile);
                File newFile = new File(expectedPath);

                try {
                    localFileTransfer.move(originalFile, newFile);
                } catch (IOException e) {
                    Log_OC.e(TAG, "Error moving file, keeping original: " + originalFile.getAbsolutePath(), e);
                    mFile.setStoragePath("");
                    saveUploadedFile(client);
                    break;
                }

                if (!originalFile.equals(newFile)) {
                    getStorageManager().deleteFileInMediaScan(originalFile.getAbsolutePath());
                }
                mFile.setStoragePath(newFile.getAbsolutePath());
                saveUploadedFile(client);
                if (MimeTypeUtil.isMedia(mFile.getMimeType())) {
                    FileDataStorageManager.triggerMediaScan(newFile.getAbsolutePath());
                }
                break;

            default:
                Log_OC.d(TAG, "DEFAULT local behaviour will be handled");
                mFile.setStoragePath("");
                saveUploadedFile(client);
                break;
        }
    }

    OCCapability getCapabilities() {
        return CapabilityUtils.getCapability(user, mContext);
    }

    /**
     * Cancels the current upload process.
     *
     * <p>
     * Behavior depends on the current state of the upload:
     * <ul>
     *   <li><b>Upload in preparation:</b> Upload will not start and a cancellation flag is set.</li>
     *   <li><b>Upload in progress:</b> The ongoing upload operation is cancelled via
     *       {@link UploadFileRemoteOperation#cancel(ResultCode)}.</li>
     *   <li><b>No upload operation:</b> A cancellation flag is still set, but this situation is unexpected
     *       and logged as an error.</li>
     * </ul>
     *
     * <p>
     * Once cancelled, the database will be updated through
     * {@link UploadsStorageManager#updateDatabaseUploadResult(RemoteOperationResult, UploadFileOperation)}.
     *
     * @param cancellationReason the reason for cancellation
     */
    public void cancel(ResultCode cancellationReason) {
        if (mUploadOperation != null) {
            // Cancel an active upload
            Log_OC.d(TAG, "Cancelling upload during actual upload operation.");
            mUploadOperation.cancel(cancellationReason);
        } else {
            // Cancel while preparing or when no upload exists
            mCancellationRequested.set(true);
            if (mUploadStarted.get()) {
                Log_OC.d(TAG, "Cancelling upload during preparation.");
            } else {
                Log_OC.e(TAG, "No upload in progress. This should not happen.");
            }
        }
    }

    public void pause() {
        mPaused.set(true);
        cancel(ResultCode.USER_CANCELLED);
    }

    public boolean isPaused() {
        return mPaused.get();
    }

    /**
     * As soon as this method return true, upload can be cancel via cancel().
     */
    public boolean isUploadInProgress() {
        return mUploadStarted.get();

    }

    /**
     * Saves a OC File after a successful upload.
     * <p>
     * A PROPFIND is necessary to keep the props in the local database synchronized with the server, specially the
     * modification time and Etag (where available)
     */
    private void saveUploadedFile(OwnCloudClient client) {
        OCFile file = mFile;
        if (file.fileExists()) {
            file = getStorageManager().getFileById(file.getFileId());
        }
        if (file == null) {
            // this can happen e.g. when the file gets deleted during upload
            return;
        }
        long syncDate = System.currentTimeMillis();
        file.setLastSyncDateForData(syncDate);

        // new PROPFIND to keep data consistent with server
        // in theory, should return the same we already have
        // TODO from the appropriate OC server version, get data from last PUT response headers, instead
        // TODO     of a new PROPFIND; the latter may fail, specially for chunked uploads
        String path;
        if (encryptedAncestor) {
            path = file.getParentRemotePath() + mFile.getEncryptedFileName();
        } else {
            path = getRemotePath();
        }

        ReadFileRemoteOperation operation = new ReadFileRemoteOperation(path);
        RemoteOperationResult result = operation.execute(client);
        if (result.isSuccess()) {
            uploadFileResolver.updateOCFile(file, (RemoteFile) result.getData().get(0));
            file.setLastSyncDateForProperties(syncDate);
        } else {
            Log_OC.e(TAG, "Error reading properties of file after successful upload; this is gonna hurt...");
        }

        if (mWasRenamed) {
            OCFile oldFile = getStorageManager().getFileByPath(mOldFile.getRemotePath());
            if (oldFile != null) {
                oldFile.setStoragePath(null);
                getStorageManager().saveFile(oldFile);
                getStorageManager().saveConflict(oldFile, null);
            }
            // else: it was just an automatic renaming due to a name
            // coincidence; nothing else is needed, the storagePath is right
            // in the instance returned by mCurrentUpload.getFile()
        }
        file.setUpdateThumbnailNeeded(true);
        getStorageManager().saveFile(file);
        getStorageManager().saveConflict(file, null);

        if (MimeTypeUtil.isMedia(file.getMimeType())) {
            FileDataStorageManager.triggerMediaScan(file.getStoragePath(), file);
        }

        // generate new Thumbnail
        final var creator = new ServerFileThumbnailCreator(mContext, getStorageManager(), user);
        new ThumbnailGenerationJob<>(mContext, creator).execute(file);
    }

    public interface OnRenameListener {
        void onRenameUpload();
    }
}
