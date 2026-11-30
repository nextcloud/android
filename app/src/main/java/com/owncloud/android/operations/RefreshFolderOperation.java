/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2019-2023 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2015 ownCloud Inc.
 * SPDX-FileCopyrightText: 2013 David A. Velasco <dvelasco@solidgear.es>
 * SPDX-License-Identifier: GPL-2.0-only AND (AGPL-3.0-or-later OR GPL-2.0-only)
 */
package com.owncloud.android.operations;

import android.content.Context;
import android.content.Intent;

import com.google.common.collect.Maps;
import com.google.gson.Gson;
import com.nextcloud.android.lib.resources.directediting.DirectEditingObtainRemoteOperation;
import com.nextcloud.client.account.User;
import com.nextcloud.common.NextcloudClient;
import com.nextcloud.utils.ResultParser;
import com.nextcloud.utils.e2ee.E2EVersionHelper;
import com.nextcloud.utils.extensions.FileDataStorageManagerExtensionsKt;
import com.nextcloud.utils.extensions.OCFileExtensionsKt;
import com.nextcloud.utils.extensions.RemoteFileExtensionsKt;
import com.nextcloud.utils.extensions.StringExtensionsKt;
import com.nextcloud.utils.share.UnifiedShareSharees;
import com.owncloud.android.datamodel.ArbitraryDataProvider;
import com.owncloud.android.datamodel.ArbitraryDataProviderImpl;
import com.owncloud.android.datamodel.FileDataStorageManager;
import com.owncloud.android.datamodel.OCFile;
import com.owncloud.android.datamodel.e2e.v1.decrypted.DecryptedFolderMetadataFileV1;
import com.owncloud.android.datamodel.e2e.v2.decrypted.DecryptedFile;
import com.owncloud.android.datamodel.e2e.v2.decrypted.DecryptedFolderMetadataFile;
import com.owncloud.android.lib.common.DirectEditing;
import com.owncloud.android.lib.common.OwnCloudClient;
import com.owncloud.android.lib.common.OwnCloudClientFactory;
import com.owncloud.android.lib.common.UserInfo;
import com.owncloud.android.lib.common.accounts.AccountUtils;
import com.owncloud.android.lib.common.network.WebdavEntry;
import com.owncloud.android.lib.common.operations.OperationCancelledException;
import com.owncloud.android.lib.common.operations.RemoteOperation;
import com.owncloud.android.lib.common.operations.RemoteOperationResult;
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode;
import com.owncloud.android.lib.common.utils.Log_OC;
import com.owncloud.android.lib.resources.files.ReadFileRemoteOperation;
import com.owncloud.android.lib.resources.files.ReadFolderRemoteOperation;
import com.owncloud.android.lib.resources.files.model.RemoteFile;
import com.owncloud.android.lib.resources.status.E2EVersion;
import com.owncloud.android.lib.resources.users.GetPredefinedStatusesRemoteOperation;
import com.owncloud.android.lib.resources.users.PredefinedStatus;
import com.owncloud.android.syncadapter.FileSyncAdapter;
import com.owncloud.android.utils.DataHolderUtil;
import com.owncloud.android.utils.EncryptionUtils;
import com.owncloud.android.utils.FileStorageUtils;
import com.owncloud.android.utils.MimeType;
import com.owncloud.android.utils.MimeTypeUtil;
import com.owncloud.android.utils.theme.CapabilityUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Vector;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;

import static com.owncloud.android.datamodel.OCFile.PATH_SEPARATOR;

/**
 * Remote operation performing the synchronization of the list of files contained in a folder identified with its remote
 * path. Fetches the list and properties of the files contained in the given folder, including their properties, and
 * updates the local database with them. Does NOT enter in the child folders to synchronize their contents also.
 */
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
public class RefreshFolderOperation extends RemoteOperation {

    private static final String TAG = RefreshFolderOperation.class.getSimpleName();

    public static final String EVENT_SINGLE_FOLDER_CONTENTS_SYNCED =
        RefreshFolderOperation.class.getName() + ".EVENT_SINGLE_FOLDER_CONTENTS_SYNCED";
    public static final String EVENT_SINGLE_FOLDER_SHARES_SYNCED =
        RefreshFolderOperation.class.getName() + ".EVENT_SINGLE_FOLDER_SHARES_SYNCED";

    private boolean isMetadataSyncWorkerRunning = false;

    /**
     * Time stamp for the synchronization process in progress
     */
    private final long mCurrentSyncTime;

    /**
     * Remote folder to synchronize
     */
    private OCFile mLocalFolder;

    /**
     * Access to the local database
     */
    private final FileDataStorageManager fileDataStorageManager;

    /**
     * Account where the file to synchronize belongs
     */
    private final User user;

    /**
     * Android context; necessary to send requests to the download service
     */
    private final Context mContext;

    /**
     * Files and folders contained in the synchronized folder after a successful operation
     */
    private List<OCFile> mChildren;

    /**
     * Counter of conflicts found between local and remote files
     */
    private final AtomicInteger mConflictsFound = new AtomicInteger();

    /**
     * Counter of failed operations in synchronization of kept-in-sync files
     */
    private final AtomicInteger mFailsInKeptInSyncFound = new AtomicInteger();

    private final AtomicBoolean cancellationRequested = new AtomicBoolean(false);

    /**
     * Map of remote and local paths to files that where locally stored in a location out of the ownCloud folder and
     * couldn't be copied automatically into it
     **/
    private final Map<String, String> mForgottenLocalFiles;

    /**
     * 'True' means that this operation is part of a full account synchronization
     */
    private final boolean mSyncFullAccount;

    /**
     * 'True' means that the remote folder changed and should be fetched
     */
    private volatile boolean mRemoteFolderChanged;

    /**
     * 'True' means that the sharees of at least one child of the folder changed
     */
    private boolean sharesChanged;

    /**
     * 'True' means that Etag will be ignored
     */
    private final boolean mIgnoreETag;

    /**
     * 'True' means that no share and no capabilities will be updated
     */
    private final boolean mOnlyFileMetadata;

    private final List<SynchronizeFileOperation> mFilesToSyncContents;
    // this will be used for every file when 'folder synchronization' replaces 'folder download'

    private final boolean syncChangedDownloadedFiles;


    /**
     * Creates a new instance of {@link RefreshFolderOperation}.
     *
     * @param folder             Folder to synchronize.
     * @param currentSyncTime    Time stamp for the synchronization process in progress.
     * @param syncFullAccount    'True' means that this operation is part of a full account synchronization.
     * @param ignoreETag         'True' means that the content of the remote folder should be fetched and updated even
     *                           though the 'eTag' did not change.
     * @param dataStorageManager Interface with the local database.
     * @param user               ownCloud account where the folder is located.
     * @param context            Application context.
     */
    public RefreshFolderOperation(OCFile folder,
                                  long currentSyncTime,
                                  boolean syncFullAccount,
                                  boolean ignoreETag,
                                  FileDataStorageManager dataStorageManager,
                                  User user,
                                  Context context) {
        this(folder, currentSyncTime, syncFullAccount, ignoreETag, dataStorageManager, user, context, false);
    }

    public RefreshFolderOperation(OCFile folder,
                                  long currentSyncTime,
                                  boolean syncFullAccount,
                                  boolean ignoreETag,
                                  FileDataStorageManager dataStorageManager,
                                  User user,
                                  Context context,
                                  boolean syncChangedDownloadedFiles) {
        mLocalFolder = folder;
        mCurrentSyncTime = currentSyncTime;
        mSyncFullAccount = syncFullAccount;
        fileDataStorageManager = dataStorageManager;
        this.user = user;
        mContext = context;
        mForgottenLocalFiles = new HashMap<>();
        mRemoteFolderChanged = false;
        mIgnoreETag = ignoreETag;
        mOnlyFileMetadata = false;
        mFilesToSyncContents = new Vector<>();
        this.syncChangedDownloadedFiles = syncChangedDownloadedFiles;
    }

    /**
     * Returns RefreshFolderOperation for metadata sync worker
     */
    public RefreshFolderOperation(OCFile folder,
                                  FileDataStorageManager dataStorageManager,
                                  User user,
                                  Context context) {
        mLocalFolder = folder;
        mCurrentSyncTime = System.currentTimeMillis();
        mSyncFullAccount = false;
        fileDataStorageManager = dataStorageManager;
        this.user = user;
        mContext = context;
        mForgottenLocalFiles = new HashMap<>();
        mRemoteFolderChanged = false;
        mIgnoreETag = false;
        mOnlyFileMetadata = true;
        mFilesToSyncContents = new Vector<>();
        syncChangedDownloadedFiles = false;

        // since metadata worker working in background for sub-folders no need send folder refresh event
        isMetadataSyncWorkerRunning = true;
    }

    public RefreshFolderOperation(OCFile folder,
                                  long currentSyncTime,
                                  boolean syncFullAccount,
                                  boolean ignoreETag,
                                  boolean onlyFileMetadata,
                                  FileDataStorageManager dataStorageManager,
                                  User user,
                                  Context context) {
        mLocalFolder = folder;
        mCurrentSyncTime = currentSyncTime;
        mSyncFullAccount = syncFullAccount;
        fileDataStorageManager = dataStorageManager;
        this.user = user;
        mContext = context;
        mForgottenLocalFiles = new HashMap<>();
        mRemoteFolderChanged = false;
        mIgnoreETag = ignoreETag;
        mOnlyFileMetadata = onlyFileMetadata;
        mFilesToSyncContents = new Vector<>();
        syncChangedDownloadedFiles = false;
    }

    public int getConflictsFound() {
        return mConflictsFound.get();
    }

    public int getFailsInKeptInSyncFound() {
        return mFailsInKeptInSyncFound.get();
    }

    public Map<String, String> getForgottenLocalFiles() {
        return mForgottenLocalFiles;
    }

    /**
     * Returns the list of files and folders contained in the synchronized folder, if called after synchronization is
     * complete.
     *
     * @return List of files and folders contained in the synchronized folder.
     */
    public List<OCFile> getChildren() {
        return mChildren;
    }

    /**
     * Performs the synchronization.
     * <p>
     * {@inheritDoc}
     */
    @Override
    protected RemoteOperationResult run(OwnCloudClient client) {
        RemoteOperationResult result;
        mFailsInKeptInSyncFound.set(0);
        mConflictsFound.set(0);
        mForgottenLocalFiles.clear();

        if (mLocalFolder == null) {
            Log_OC.e(TAG, "Local folder is null, cannot run refresh folder operation");
            return new RemoteOperationResult<>(ResultCode.FILE_NOT_FOUND);
        }

        // Account metadata is refreshed after the folder listing so that it never delays the file list. It is not
        // needed to render the folder, and blocking on it adds several sequential requests before the first PROPFIND.
        final boolean updateAccountMetadata =
            OCFile.ROOT_PATH.equals(mLocalFolder.getRemotePath()) && !mSyncFullAccount && !mOnlyFileMetadata;

        result = checkForChanges(client);

        if (result.isSuccess()) {
            if (mRemoteFolderChanged) {
                result = fetchAndSyncRemoteFolder(client);
            } else {
                Log_OC.d(TAG, "💾 Remote folder is not changed, getting folder content from database");
                mChildren = fileDataStorageManager.getFolderContent(mLocalFolder, false);
            }

            if (result.isSuccess()) {
                // request for the synchronization of KEPT-IN-SYNC file contents
                startContentSynchronizations(mFilesToSyncContents);
            } else {
                mLocalFolder.setEtag("");
            }

            if (mLocalFolder != null) {
                mLocalFolder.setLastSyncDateForData(System.currentTimeMillis());
                fileDataStorageManager.saveFile(mLocalFolder);
            } else {
                Log_OC.e(TAG, "Local folder is null, cannot set last sync date nor save file");
                result = new RemoteOperationResult<>(ResultCode.FILE_NOT_FOUND);
            }
        }

        if (!mSyncFullAccount && mRemoteFolderChanged && mLocalFolder != null && !isMetadataSyncWorkerRunning) {
            sendLocalBroadcast(EVENT_SINGLE_FOLDER_CONTENTS_SYNCED, mLocalFolder.getRemotePath(), result);
        }

        final var remoteFiles = ResultParser.list(result, RemoteFile.class);
        if (!remoteFiles.isEmpty() && !mSyncFullAccount && !mOnlyFileMetadata) {
            // this needed because if file has new share or share is removed, eTag is not changing.
            // that's why another separate EVENT_SINGLE_FOLDER_SHARES_SYNCED introduced before.
            sharesChanged = fileDataStorageManager.saveSharesFromRemoteFile(remoteFiles);
        }

        if (!mSyncFullAccount && sharesChanged && mLocalFolder != null && !isMetadataSyncWorkerRunning) {
            sendLocalBroadcast(EVENT_SINGLE_FOLDER_SHARES_SYNCED, mLocalFolder.getRemotePath(), result);
        }

        if (updateAccountMetadata) {
            updateOCVersion(client);
            updateUserProfile();
        }

        return result;
    }

    public void cancel() {
        cancellationRequested.set(true);
    }

    private void updateOCVersion(OwnCloudClient client) {
        UpdateOCVersionOperation update = new UpdateOCVersionOperation(user, mContext);
        RemoteOperationResult result = update.execute(client);
        if (result.isSuccess()) {
            // Update Capabilities for this account
            updateCapabilities();
        }
    }

    private void updateUserProfile() {
        try {
            NextcloudClient nextcloudClient = OwnCloudClientFactory.createNextcloudClient(user, mContext);

            RemoteOperationResult<UserInfo> result = new GetUserProfileOperation(fileDataStorageManager).execute(nextcloudClient);
            if (!result.isSuccess()) {
                Log_OC.w(TAG, "Couldn't update user profile from server");
            } else {
                Log_OC.i(TAG, "Got display name: " + result.getResultData());
            }
        } catch (AccountUtils.AccountNotFoundException | NullPointerException e) {
            Log_OC.e(this, "Error updating profile", e);
        }
    }

    private void updateCapabilities() {
        ArbitraryDataProvider arbitraryDataProvider = new ArbitraryDataProviderImpl(mContext);
        String oldDirectEditingEtag = arbitraryDataProvider.getValue(user,
                                                                     ArbitraryDataProvider.DIRECT_EDITING_ETAG);

        RemoteOperationResult result = new GetCapabilitiesOperation(fileDataStorageManager).execute(mContext);
        if (result.isSuccess()) {
            String newDirectEditingEtag = fileDataStorageManager.getCapability(user.getAccountName()).getDirectEditingEtag();

            if (!oldDirectEditingEtag.equalsIgnoreCase(newDirectEditingEtag)) {
                updateDirectEditing(arbitraryDataProvider, newDirectEditingEtag);
            }

            updatePredefinedStatus(arbitraryDataProvider);
        } else {
            Log_OC.w(TAG, "Update Capabilities unsuccessfully");
        }
    }

    private void updateDirectEditing(ArbitraryDataProvider arbitraryDataProvider, String newDirectEditingEtag) {
        RemoteOperationResult<DirectEditing> result =
            new DirectEditingObtainRemoteOperation().executeNextcloudClient(user, mContext);

        if (result.isSuccess()) {
            DirectEditing directEditing = result.getResultData();
            String json = new Gson().toJson(directEditing);
            arbitraryDataProvider.storeOrUpdateKeyValue(user.getAccountName(), ArbitraryDataProvider.DIRECT_EDITING, json);
        } else {
            arbitraryDataProvider.deleteKeyForAccount(user.getAccountName(), ArbitraryDataProvider.DIRECT_EDITING);
        }

        arbitraryDataProvider.storeOrUpdateKeyValue(user.getAccountName(),
                                                    ArbitraryDataProvider.DIRECT_EDITING_ETAG,
                                                    newDirectEditingEtag);
    }

    private void updatePredefinedStatus(ArbitraryDataProvider arbitraryDataProvider) {
        NextcloudClient client;

        try {
            client = OwnCloudClientFactory.createNextcloudClient(user, mContext);
        } catch (AccountUtils.AccountNotFoundException | NullPointerException e) {
            Log_OC.e(this, "Update of predefined status not possible!");
            return;
        }

        RemoteOperationResult<ArrayList<PredefinedStatus>> result =
            new GetPredefinedStatusesRemoteOperation().execute(client);

        if (result.isSuccess()) {
            ArrayList<PredefinedStatus> predefinedStatuses = result.getResultData();
            String json = new Gson().toJson(predefinedStatuses);
            arbitraryDataProvider.storeOrUpdateKeyValue(user.getAccountName(), ArbitraryDataProvider.PREDEFINED_STATUS, json);
        } else {
            arbitraryDataProvider.deleteKeyForAccount(user.getAccountName(), ArbitraryDataProvider.PREDEFINED_STATUS);
        }
    }

    private RemoteOperationResult checkForChanges(OwnCloudClient client) {
        mRemoteFolderChanged = true;

        if (mIgnoreETag) {
            return new RemoteOperationResult<>(ResultCode.OK);
        }

        RemoteOperationResult<?> result;
        String remotePath = mLocalFolder.getRemotePath();

        Log_OC.d(TAG, "Checking changes in " + user.getAccountName() + remotePath);

        // remote request
        result = new ReadFileRemoteOperation(remotePath).execute(client);
        if (isUnavailableExternalStorage(result)) {
            result = new RemoteOperationResult<>(ResultCode.FILE_NOT_FOUND);
        }

        if (result.isSuccess()) {
            OCFile remoteFolder = FileStorageUtils.fillOCFile((RemoteFile) result.getData().get(0));

            // check if remote and local folder are different
            String remoteFolderETag = remoteFolder.getEtag();
            if (remoteFolderETag != null) {
                String localFolderEtag = mLocalFolder.getEtag();
                mRemoteFolderChanged = StringExtensionsKt.eTagChanged(remoteFolderETag, localFolderEtag);
                Log_OC.d(
                    TAG,
                    "📂 eTag check\n" +
                        "  Path:        " + remoteFolder.getRemotePath() + "\n" +
                        "  Local eTag:  " + localFolderEtag + "\n" +
                        "  Remote eTag: " + remoteFolderETag + "\n" +
                        "  Changed:     " + mRemoteFolderChanged
                        );
            } else {
                Log_OC.e(TAG, "Checked " + user.getAccountName() + remotePath + ": No ETag received from server");
            }

            result = new RemoteOperationResult<>(ResultCode.OK);

            Log_OC.i(TAG, "Checked " + user.getAccountName() + remotePath + " : " +
                (mRemoteFolderChanged ? "changed" : "not changed"));

        } else if (
            result.getCode() == ResultCode.FILE_NOT_FOUND &&
            WebdavEntry.MountType.EXTERNAL == mLocalFolder.getMountType()
        ) {
            // External storages with no credentials are reported as 404 by server
            Log_OC.i(TAG, "Folder " + user.getAccountName() + remotePath + " is an external storage " +
                "the user isn't authenticated for");
        } else {
            // check failed
            if (result.getCode() == ResultCode.FILE_NOT_FOUND) {
                removeLocalFolder();
            }
            if (result.isException()) {
                Log_OC.e(TAG, "Checked " + user.getAccountName() + remotePath + " : " +
                    result.getLogMessage(), result.getException());
            } else {
                Log_OC.e(TAG, "Checked " + user.getAccountName() + remotePath + " : " +
                    result.getLogMessage());
            }
        }

        return result;
    }

    private RemoteOperationResult fetchAndSyncRemoteFolder(OwnCloudClient client) {
        String remotePath = mLocalFolder.getRemotePath();
        RemoteOperationResult result = new ReadFolderRemoteOperation(remotePath).execute(client);
        Log_OC.d(TAG, "⬇ eTag is changed or ignored, fetching folder: " + user.getAccountName() + remotePath);

        if (isUnavailableExternalStorage(result)) {
            return new RemoteOperationResult<>(ResultCode.FILE_NOT_FOUND);
        }

        if (result.isSuccess()) {
            synchronizeData(result.getData());

            if (cancellationRequested.get()) {
                return new RemoteOperationResult<>(new OperationCancelledException());
            }

            if (mConflictsFound.get() > 0 || mFailsInKeptInSyncFound.get() > 0) {
                result = new RemoteOperationResult(ResultCode.SYNC_CONFLICT);
                // should be a different result code, but will do the job
            }
        } else {
            if (result.getCode() == ResultCode.FILE_NOT_FOUND) {
                removeLocalFolder();
            }
        }

        return result;
    }

    private boolean isUnavailableExternalStorage(RemoteOperationResult<?> result) {
        return result.isSuccess() &&
            RemoteFileExtensionsKt.isUnavailableExternalStorage((RemoteFile) result.getData().get(0));
    }

    private void removeLocalFolder() {
        if (FileDataStorageManagerExtensionsKt.isPendingOfflineCreation(fileDataStorageManager, mLocalFolder)) {
            Log_OC.d(TAG, "Keeping " + mLocalFolder.getRemotePath() + ", it is not created on the server yet");
            return;
        }

        if (fileDataStorageManager.fileExists(mLocalFolder.getFileId())) {
            String currentSavePath = FileStorageUtils.getSavePath(user.getAccountName());
            fileDataStorageManager.removeFolder(
                mLocalFolder,
                true,
                mLocalFolder.isDown() && mLocalFolder.getStoragePath().startsWith(currentSavePath)
                                               );
        }
    }


    /**
     * Synchronizes the data retrieved from the server about the contents of the target folder with the current data in
     * the local database.
     * <p>
     * Grants that mChildren is updated with fresh data after execution.
     *
     * @param folderAndFiles Remote folder and children files in Folder
     */
    private void synchronizeData(List<Object> folderAndFiles) {
        // get 'fresh data' from the database
        mLocalFolder = fileDataStorageManager.getFileByPath(mLocalFolder.getRemotePath());

        if (mLocalFolder == null) {
            Log_OC.e(TAG,"mLocalFolder cannot be null");
            return;
        }

        // parse data from remote folder
        OCFile remoteFolder = FileStorageUtils.fillOCFile((RemoteFile) folderAndFiles.get(0));
        remoteFolder.setParentId(mLocalFolder.getParentId());
        remoteFolder.setFileId(mLocalFolder.getFileId());

        Log_OC.d(TAG, "Remote folder path: " + mLocalFolder.getRemotePath() + " changed - starting update of local data ");

        List<OCFile> updatedFiles = new ArrayList<>(folderAndFiles.size() - 1);
        mFilesToSyncContents.clear();

        // if local folder is encrypted, download fresh metadata
        boolean encryptedAncestor = FileStorageUtils.checkEncryptionStatus(mLocalFolder, fileDataStorageManager);
        mLocalFolder.setEncrypted(encryptedAncestor);

        // update permission
        mLocalFolder.setPermissions(remoteFolder.getPermissions());

        // update richWorkspace
        mLocalFolder.setRichWorkspace(remoteFolder.getRichWorkspace());

        // update eTag
        mLocalFolder.setEtag(remoteFolder.getEtag());

        // update size
        mLocalFolder.setFileLength(remoteFolder.getFileLength());

        Object object = null;
        if (mLocalFolder.isEncrypted()) {
            object = getDecryptedFolderMetadata(encryptedAncestor,
                                                mLocalFolder,
                                                getClient(),
                                                user,
                                                mContext);
        }

        final var capability = CapabilityUtils.getCapability(mContext);

        if (E2EVersionHelper.INSTANCE.isV2Plus(capability)) {
            if (encryptedAncestor && object == null) {
                throw new IllegalStateException("metadata is null!");
            }
        }

        // get current data about local contents of the folder to synchronize
        Map<String, OCFile> localFilesMap;
        E2EVersion e2EVersion = fileDataStorageManager.getE2EEVersionObject(user);
        if (object instanceof DecryptedFolderMetadataFileV1 metadataFileV1) {
            localFilesMap = prefillLocalFilesMap(metadataFileV1, fileDataStorageManager.getFolderContent(mLocalFolder, false));
        } else {
            localFilesMap = prefillLocalFilesMap(object, fileDataStorageManager.getFolderContent(mLocalFolder, false));
            if (object instanceof DecryptedFolderMetadataFile metadataFile) {
                mLocalFolder.setE2eCounter(metadataFile.getMetadata().getCounter());
            }
        }

        // loop to update every child
        OCFile remoteFile;
        OCFile localFile;
        OCFile updatedFile;
        RemoteFile remote;

        for (int i = 1; i < folderAndFiles.size(); i++) {
            /// new OCFile instance with the data from the server
            remote = (RemoteFile) folderAndFiles.get(i);
            remoteFile = FileStorageUtils.fillOCFile(remote);

            // new OCFile instance to merge fresh data from server with local state
            updatedFile = FileStorageUtils.fillOCFile(remote);
            updatedFile.setParentId(mLocalFolder.getFileId());

            // retrieve local data for the read file
            localFile = localFilesMap.remove(remoteFile.getRemotePath());

            // TODO better implementation is needed
            if (localFile == null) {
                localFile = fileDataStorageManager.getFileByPath(updatedFile.getRemotePath());
            }

            // add to updatedFile data about LOCAL STATE (not existing in server)
            updatedFile.setLastSyncDateForProperties(mCurrentSyncTime);

            // keep thumbnail info
            if (!updatedFile.isUpdateThumbnailNeeded() && localFile != null && localFile.getImageDimension() != null) {
                updatedFile.setImageDimension(localFile.getImageDimension());
            }

            // add to updatedFile data from local and remote file
            setLocalFileDataOnUpdatedFile(remoteFile, localFile, updatedFile, mRemoteFolderChanged);

            // check and fix, if needed, local storage path
            FileStorageUtils.searchForLocalFileInDefaultPath(updatedFile, user.getAccountName());

            // update file name for encrypted files
            if (E2EVersionHelper.INSTANCE.isV1(e2EVersion) && object instanceof DecryptedFolderMetadataFileV1 metadata) {
                updateFileNameForEncryptedFileV1(fileDataStorageManager, metadata, updatedFile);
            } else if (object instanceof DecryptedFolderMetadataFile metadata) {
                updateFileNameForEncryptedFile(fileDataStorageManager, metadata, updatedFile);
                if (localFile != null) {
                    updatedFile.setE2eCounter(localFile.getE2eCounter());
                }
            }

            // we parse content, so either the folder itself or its direct parent (which we check) must be encrypted
            boolean encrypted = updatedFile.isEncrypted() || mLocalFolder.isEncrypted();
            updatedFile.setEncrypted(encrypted);
            updatedFile.setReadOnly(localFile != null && localFile.isReadOnly());

            if (syncChangedDownloadedFiles && !encrypted &&
                OCFileExtensionsKt.isDownloadedFileChanged(localFile, remoteFile)) {
                mFilesToSyncContents.add(new SynchronizeFileOperation(updatedFile, remoteFile, user, true, mContext,
                                                                      fileDataStorageManager, true));
            }

            updatedFiles.add(updatedFile);
        }


        // save updated contents in local database
        // update file name for encrypted files
        if (E2EVersionHelper.INSTANCE.isV1(e2EVersion) && object instanceof DecryptedFolderMetadataFileV1 metadata) {
            updateFileNameForEncryptedFileV1(fileDataStorageManager, metadata, mLocalFolder);
        } else if (object instanceof DecryptedFolderMetadataFile metadata) {
            updateFileNameForEncryptedFile(fileDataStorageManager, metadata, mLocalFolder);
        }

        UnifiedShareSharees.fillBlocking(user, updatedFiles);

        if (cancellationRequested.get()) {
            Log_OC.d(TAG, "Refresh of " + mLocalFolder.getRemotePath() + " cancelled, local data is not updated");
            return;
        }

        FileDataStorageManagerExtensionsKt.saveFolder(fileDataStorageManager,
                                                      remoteFolder,
                                                      updatedFiles,
                                                      localFilesMap.values());

        mChildren = updatedFiles;
    }

    @Nullable
    public static Object getDecryptedFolderMetadata(boolean encryptedAncestor,
                                                    OCFile localFolder,
                                                    OwnCloudClient client,
                                                    User user,
                                                    Context context) {
        Object metadata;
        if (encryptedAncestor) {
            metadata = EncryptionUtils.downloadFolderMetadata(localFolder, client, context, user);
        } else {
            metadata = null;
        }
        return metadata;
    }

    @SuppressFBWarnings("CE")
    private static void setMimeTypeAndDecryptedRemotePath(OCFile updatedFile, FileDataStorageManager storageManager, String decryptedFileName, String mimetype) {
        OCFile parentFile = storageManager.getFileById(updatedFile.getParentId());

        if (parentFile == null) {
            throw new NullPointerException("parentFile cannot be null");
        }

        String decryptedRemotePath;
        if (decryptedFileName != null) {
            decryptedRemotePath = parentFile.getDecryptedRemotePath() + decryptedFileName;
        } else {
            decryptedRemotePath = parentFile.getRemotePath() + updatedFile.getFileName();
        }

        if (updatedFile.isFolder()) {
            decryptedRemotePath += "/";
        }
        updatedFile.setDecryptedRemotePath(decryptedRemotePath);

        if (mimetype == null || mimetype.isEmpty()) {
            if (updatedFile.isFolder()) {
                updatedFile.setMimeType(MimeType.DIRECTORY);
            } else {
                updatedFile.setMimeType("application/octet-stream");
            }
        } else {
            updatedFile.setMimeType(mimetype);
        }
    }

    public static void updateFileNameForEncryptedFileV1(FileDataStorageManager storageManager,
                                                        @NonNull DecryptedFolderMetadataFileV1 metadata,
                                                        OCFile updatedFile) {
        try {
            String decryptedFileName;
            String mimetype;

            if (updatedFile.isFolder()) {
                decryptedFileName = metadata.getFiles().get(updatedFile.getFileName()).getEncrypted().getFilename();
                mimetype = MimeType.DIRECTORY;
            } else {
                com.owncloud.android.datamodel.e2e.v1.decrypted.DecryptedFile decryptedFile =
                    metadata.getFiles().get(updatedFile.getFileName());

                if (decryptedFile == null) {
                    throw new NullPointerException("decryptedFile cannot be null");
                }

                decryptedFileName = decryptedFile.getEncrypted().getFilename();
                mimetype = decryptedFile.getEncrypted().getMimetype();
            }

            setMimeTypeAndDecryptedRemotePath(updatedFile, storageManager, decryptedFileName, mimetype);
        } catch (NullPointerException e) {
            Log_OC.e(TAG, "DecryptedMetadata for file " + updatedFile.getFileId() + " not found!");
        }
    }

    public static void updateFileNameForEncryptedFile(FileDataStorageManager storageManager,
                                                      @NonNull DecryptedFolderMetadataFile metadata,
                                                      OCFile updatedFile) {
        try {
            String decryptedFileName;
            String mimetype;

            if (updatedFile.isFolder()) {
                decryptedFileName = metadata.getMetadata().getFolders().get(updatedFile.getFileName());
                mimetype = MimeType.DIRECTORY;
            } else {
                DecryptedFile decryptedFile = metadata.getMetadata().getFiles().get(updatedFile.getFileName());

                if (decryptedFile == null) {
                    throw new NullPointerException("decryptedFile cannot be null");
                }

                decryptedFileName = decryptedFile.getFilename();
                mimetype = decryptedFile.getMimetype();
            }

            setMimeTypeAndDecryptedRemotePath(updatedFile, storageManager, decryptedFileName, mimetype);
        } catch (NullPointerException e) {
            Log_OC.e(TAG, "DecryptedMetadata for file " + updatedFile.getFileId() + " not found!");
        }
    }

    private void setLocalFileDataOnUpdatedFile(OCFile remoteFile, OCFile localFile, OCFile updatedFile, boolean remoteFolderChanged) {
        if (localFile != null) {
            updatedFile.setFileId(localFile.getFileId());
            updatedFile.setLastSyncDateForData(localFile.getLastSyncDateForData());
            updatedFile.setInternalFolderSyncTimestamp(localFile.getInternalFolderSyncTimestamp());
            updatedFile.setModificationTimestampAtLastSyncForData(
                localFile.getModificationTimestampAtLastSyncForData()
                                                                 );
            if (localFile.isEncrypted()) {
                if (mLocalFolder.getStoragePath() == null) {
                    updatedFile.setStoragePath(FileStorageUtils.getDefaultSavePathFor(user.getAccountName(), mLocalFolder) +
                                                   localFile.getFileName());
                } else {
                    updatedFile.setStoragePath(mLocalFolder.getStoragePath() +
                                                   PATH_SEPARATOR +
                                                   localFile.getFileName());
                }
            } else {
                updatedFile.setStoragePath(localFile.getStoragePath());
            }

            // eTag will not be updated unless file CONTENTS are synchronized
            if (!updatedFile.isFolder() && localFile.isDown() &&
                !updatedFile.getEtag().equals(localFile.getEtag())) {
                updatedFile.setEtagInConflict(updatedFile.getEtag());
            }

            updatedFile.setEtag(localFile.getEtag());

            if (updatedFile.isFolder()) {
                updatedFile.setFileLength(remoteFile.getFileLength());
                updatedFile.setMountType(remoteFile.getMountType());
            } else if (remoteFolderChanged && MimeTypeUtil.isImage(remoteFile) &&
                remoteFile.getModificationTimestamp() !=
                    localFile.getModificationTimestamp()) {
                updatedFile.setUpdateThumbnailNeeded(true);
                Log_OC.d(TAG, "Image " + remoteFile.getFileName() + " updated on the server");
            }

            updatedFile.setSharedViaLink(localFile.isSharedViaLink());
            updatedFile.setSharedWithSharee(localFile.isSharedWithSharee());
        } else {
            // remote eTag will not be updated unless file CONTENTS are synchronized
            updatedFile.setEtag("");
        }

        // eTag on Server is used for thumbnail validation
        updatedFile.setEtagOnServer(remoteFile.getEtag());
    }

    @NonNull
    @SuppressFBWarnings("OCP")
    public static Map<String, OCFile> prefillLocalFilesMap(Object metadata, List<OCFile> localFiles) {
        Map<String, OCFile> localFilesMap = Maps.newHashMapWithExpectedSize(localFiles.size());

        for (OCFile file : localFiles) {
            String remotePath = file.getRemotePath();

            if (metadata != null) {
                remotePath = file.getParentRemotePath() + file.getEncryptedFileName();
                if (file.isFolder() && !remotePath.endsWith(PATH_SEPARATOR)) {
                    remotePath = remotePath + PATH_SEPARATOR;
                }
            }
            localFilesMap.put(remotePath, file);
        }
        return localFilesMap;
    }

    /**
     * Performs a list of synchronization operations, determining if a download or upload is needed or if exists
     * conflict due to changes both in local and remote contents of the each file.
     * <p>
     * If download or upload is needed, request the operation to the corresponding service and goes on.
     *
     * @param filesToSyncContents Synchronization operations to execute.
     */
    private void startContentSynchronizations(List<SynchronizeFileOperation> filesToSyncContents) {
        // won't let these fails break the synchronization process
        for (SynchronizeFileOperation operation : filesToSyncContents) {
            final RemoteOperationResult<?> result = operation.execute(mContext);
            if (result.isSuccess()) {
                operation.printSuccess();
                continue;
            }

            if (result.getCode() == ResultCode.SYNC_CONFLICT) {
                operation.printConflict();
                mConflictsFound.incrementAndGet();
                continue;
            }

            operation.printFailure();
            mFailsInKeptInSyncFound.incrementAndGet();
            logContentSynchronizationFailure(result);
        }
    }

    private void logContentSynchronizationFailure(RemoteOperationResult<?> result) {
        final String message = "Error while synchronizing favourites : " + result.getLogMessage(mContext);
        final Exception exception = result.getException();
        if (exception == null) {
            Log_OC.e(TAG, message);
            return;
        }

        Log_OC.e(TAG, message, exception);
    }

    /**
     * Sends a message to any application component interested in the progress of the synchronization.
     *
     * @param event         broadcast event (Intent Action)
     * @param dirRemotePath Remote path of a folder that was just synchronized (with or without success)
     * @param result        remote operation result
     */
    private void sendLocalBroadcast(String event, String dirRemotePath, RemoteOperationResult result) {
        Log_OC.d(TAG, "Send broadcast " + event);
        Intent intent = new Intent(event);
        intent.putExtra(FileSyncAdapter.EXTRA_ACCOUNT_NAME, user.getAccountName());

        if (dirRemotePath != null) {
            intent.putExtra(FileSyncAdapter.EXTRA_FOLDER_PATH, dirRemotePath);
        }

        DataHolderUtil dataHolderUtil = DataHolderUtil.getInstance();
        String dataHolderItemId = dataHolderUtil.nextItemId();
        dataHolderUtil.save(dataHolderItemId, result);
        intent.putExtra(FileSyncAdapter.EXTRA_RESULT, dataHolderItemId);

        intent.setPackage(mContext.getPackageName());
        LocalBroadcastManager.getInstance(mContext.getApplicationContext()).sendBroadcast(intent);
    }
}
