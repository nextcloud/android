/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2023 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2022 Álvaro Brey Vilas <alvaro@alvarobrey.com>
 * SPDX-FileCopyrightText: 2020 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2018 Andy Scherzinger <info@andy-scherzinger.de>
 * SPDX-FileCopyrightText: 2018 Mario Danic <mario@lovelyhq.com>
 * SPDX-FileCopyrightText: 2016 ownCloud Inc.
 * SPDX-FileCopyrightText: 2012-2016 David A. Velasco <dvelasco@solidgear.es>
 * SPDX-FileCopyrightText: 2012 Bartosz Przybylski <bart.p.pl@gmail.com>
 * SPDX-License-Identifier: GPL-2.0-only AND (AGPL-3.0-or-later OR GPL-2.0-only)
 */
package com.owncloud.android.datamodel

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Parcel
import android.os.Parcelable
import androidx.core.content.FileProvider
import com.nextcloud.utils.BuildHelper.isFlavourGPlay
import com.nextcloud.utils.extensions.eTagChanged
import com.owncloud.android.R
import com.owncloud.android.lib.common.network.WebdavEntry.MountType
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.files.model.FileLockType
import com.owncloud.android.lib.resources.files.model.GeoLocation
import com.owncloud.android.lib.resources.files.model.ImageDimension
import com.owncloud.android.lib.resources.files.model.ServerFileInterface
import com.owncloud.android.lib.resources.shares.ShareeUser
import com.owncloud.android.lib.resources.tags.Tag
import com.owncloud.android.utils.MimeType
import com.owncloud.android.utils.sort.AlphanumericComparator
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings
import java.io.File
import java.util.Objects

@Suppress("TooManyFunctions")
class OCFile :
    Parcelable,
    Comparable<OCFile>,
    ServerFileInterface {

    var fileId: Long = -1
    var parentId: Long = 0
    var creationTimestamp: Long = 0
    var modificationTimestamp: Long = 0
    var uploadTimestamp: Long = 0
    var modificationTimestampAtLastSyncForData: Long = 0
    var lastSyncDateForProperties: Long = 0
    var lastSyncDateForData: Long = 0
    var permissions: String? = null
    var etagInConflict: String? = null
    var ownerId: String? = null

    @JvmField
    var livePhotoVideo: OCFile? = null

    var firstShareTimestamp: Long = 0
    val isNeedsUpdatingWhileSaving: Boolean
    var isPreviewAvailable = false
    var linkedFileIdForLivePhoto: String? = null
        private set
    var etag: String? = null
        set(value) {
            field = value.orEmpty()
        }
    var etagOnServer: String? = null
        set(value) {
            field = value.orEmpty()
        }
    var isSharedViaLink = false
    var isUpdateThumbnailNeeded = false
    var isDownloading = false
    var isSharedWithSharee = false
    var isEncrypted = false
    var isReadOnly = false
    var mountType: MountType? = null
    var unreadCommentsCount = 0
    var ownerDisplayName: String? = null
    var note: String? = null
    var richWorkspace: String? = ""
    var isLocked = false
    var lockType: FileLockType? = null
    var lockOwnerId: String? = null
    var lockOwnerDisplayName: String? = null
    var lockOwnerEditor: String? = null
    var lockTimestamp: Long = 0
    var lockTimeout: Long = 0
    var lockToken: String? = null
    var imageDimension: ImageDimension? = null
    var blurHash: String? = null
    var geoLocation: GeoLocation? = null
    var tags: List<Tag> = ArrayList()
    var e2eCounter: Long = -1
        private set
    var internalFolderSyncTimestamp: Long = -1
    var internalFolderSyncResult = ""
    var isRecommendedFile = false
        private set
    var reason: String? = ""

    private var remotePath: String
    private var decryptedPath: String? = null
    private var localPath: String? = null
    private var mimeType: String? = null
    private var fileLength: Long = 0
    private var localId: Long = -1
    private var remoteId: String? = null
    private var favorite = false
    private var hidden = false
    private var shareeUsers: MutableList<ShareeUser> = ArrayList()
    private var localUri: Uri? = null
    private var exposedFileUri: Uri? = null

    constructor(path: String?) {
        require(!path.isNullOrEmpty() && path.startsWith(PATH_SEPARATOR)) {
            "Trying to create a OCFile with a non valid remote path: $path"
        }
        isNeedsUpdatingWhileSaving = false

        remotePath = path
    }

    private constructor(source: Parcel) {
        fileId = source.readLong()
        parentId = source.readLong()
        fileLength = source.readLong()
        uploadTimestamp = source.readLong()
        creationTimestamp = source.readLong()
        modificationTimestamp = source.readLong()
        modificationTimestampAtLastSyncForData = source.readLong()
        remotePath = source.readString().orEmpty()
        decryptedPath = source.readString()
        localPath = source.readString()
        mimeType = source.readString()
        isNeedsUpdatingWhileSaving = source.readInt() == 0
        lastSyncDateForProperties = source.readLong()
        lastSyncDateForData = source.readLong()
        etag = source.readString()
        etagOnServer = source.readString()
        isSharedViaLink = source.readFlag()
        permissions = source.readString()
        localId = source.readLong()
        remoteId = source.readString()
        isUpdateThumbnailNeeded = source.readFlag()
        isDownloading = source.readFlag()
        etagInConflict = source.readString()
        isSharedWithSharee = source.readFlag()
        favorite = source.readFlag()
        hidden = source.readFlag()
        isEncrypted = source.readFlag()
        isReadOnly = source.readFlag()
        ownerId = source.readString()
        ownerDisplayName = source.readString()
        @Suppress("DEPRECATION")
        mountType = source.readSerializable() as MountType?
        richWorkspace = source.readString()
        isPreviewAvailable = source.readFlag()
        firstShareTimestamp = source.readLong()
        isLocked = source.readFlag()
        lockType = FileLockType.fromValue(source.readInt())
        lockOwnerId = source.readString()
        lockOwnerDisplayName = source.readString()
        lockOwnerEditor = source.readString()
        lockTimestamp = source.readLong()
        lockTimeout = source.readLong()
        lockToken = source.readString()
        linkedFileIdForLivePhoto = source.readString()
        blurHash = source.readString()
    }

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeLong(fileId)
        dest.writeLong(parentId)
        dest.writeLong(fileLength)
        dest.writeLong(uploadTimestamp)
        dest.writeLong(creationTimestamp)
        dest.writeLong(modificationTimestamp)
        dest.writeLong(modificationTimestampAtLastSyncForData)
        dest.writeString(remotePath)
        dest.writeString(decryptedPath)
        dest.writeString(localPath)
        dest.writeString(mimeType)
        dest.writeFlag(isNeedsUpdatingWhileSaving)
        dest.writeLong(lastSyncDateForProperties)
        dest.writeLong(lastSyncDateForData)
        dest.writeString(etag)
        dest.writeString(etagOnServer)
        dest.writeFlag(isSharedViaLink)
        dest.writeString(permissions)
        dest.writeLong(localId)
        dest.writeString(remoteId)
        dest.writeFlag(isUpdateThumbnailNeeded)
        dest.writeFlag(isDownloading)
        dest.writeString(etagInConflict)
        dest.writeFlag(isSharedWithSharee)
        dest.writeFlag(favorite)
        dest.writeFlag(hidden)
        dest.writeFlag(isEncrypted)
        dest.writeFlag(isReadOnly)
        dest.writeString(ownerId)
        dest.writeString(ownerDisplayName)
        dest.writeSerializable(mountType)
        dest.writeString(richWorkspace)
        dest.writeFlag(isPreviewAvailable)
        dest.writeLong(firstShareTimestamp)
        dest.writeFlag(isLocked)
        dest.writeInt(lockType?.value ?: -1)
        dest.writeString(lockOwnerId)
        dest.writeString(lockOwnerDisplayName)
        dest.writeString(lockOwnerEditor)
        dest.writeLong(lockTimestamp)
        dest.writeLong(lockTimeout)
        dest.writeString(lockToken)
        dest.writeString(linkedFileIdForLivePhoto)
        dest.writeString(blurHash)
    }

    override fun describeContents(): Int = super.hashCode()

    var decryptedRemotePath: String
        get() {
            if (!isEncrypted && decryptedPath == null) {
                decryptedPath = remotePath
            }
            val path = decryptedPath ?: remotePath

            return if (isFolder()) path.withTrailingSeparator() else path
        }
        set(value) {
            decryptedPath = value
        }

    var storagePath: String?
        get() = localPath
        set(value) {
            localPath = value?.replace("//", PATH_SEPARATOR)?.let { if (isFolder()) it.withTrailingSeparator() else it }
            localUri = null
            exposedFileUri = null
        }

    val storageUri: Uri?
        get() {
            val path = localPath
            if (path.isNullOrEmpty()) return null

            return localUri ?: Uri.Builder()
                .scheme(ContentResolver.SCHEME_FILE)
                .path(path)
                .build()
                .also { localUri = it }
        }

    val decryptedFileName: String
        get() = File(decryptedRemotePath).name.ifEmpty { ROOT_PATH }

    val encryptedFileName: String
        get() = File(remotePath).name.ifEmpty { ROOT_PATH }

    val parentRemotePath: String?
        get() = File(getRemotePath()).parent?.withTrailingSeparator()

    val isDown: Boolean
        get() = !isFolder() && existsOnDevice()

    val localModificationTimestamp: Long
        get() {
            val path = localPath
            if (path.isNullOrEmpty()) return 0

            return File(path).lastModified()
        }

    var isHidden: Boolean
        get() = getFileName().startsWith(HIDDEN_FILE_PREFIX)
        set(value) {
            hidden = value
        }

    val isInConflict: Boolean
        get() = !etagInConflict.isNullOrEmpty()

    val isSharedWithMe: Boolean
        get() = hasPermission(PERMISSION_SHARED)

    val isShared: Boolean
        get() = isSharedViaLink || isSharedWithSharee || isSharedWithMe || shareeUsers.isNotEmpty()

    val isEtagChanged: Boolean
        get() = etag.eTagChanged(etagOnServer)

    val isRootDirectory: Boolean
        get() = ROOT_PATH == decryptedPath

    val isOfflineOperation: Boolean
        get() = remoteId == null

    val isFileEligibleForImmediatePreview: Boolean
        get() = fileLength <= MAX_FILE_SIZE_FOR_IMMEDIATE_PREVIEW_BYTES

    val isInternalFolderSync: Boolean
        get() = internalFolderSyncTimestamp >= 0

    val isAPKorAAB: Boolean
        get() = isFlavourGPlay() && getFileName().let { it.endsWith(APK_EXTENSION) || it.endsWith(AAB_EXTENSION) }

    val sharees: MutableList<ShareeUser>
        get() = shareeUsers

    override fun getRemotePath(): String = if (isFolder()) remotePath.withTrailingSeparator() else remotePath

    fun setRemotePath(remotePath: String) {
        this.remotePath = remotePath
    }

    override fun getFileName(): String = decryptedFileName

    fun setFileName(name: String) {
        Log_OC.d(TAG, "OCFile name changing from $remotePath")
        if (name.isEmpty() || name.contains(PATH_SEPARATOR) || remotePath == ROOT_PATH) return
        val parent = File(getRemotePath()).parent ?: return

        remotePath = parent.withTrailingSeparator() + name
        if (isFolder()) {
            remotePath += PATH_SEPARATOR
        }
        Log_OC.d(TAG, "OCFile name changed to $remotePath")
    }

    override fun getMimeType(): String? = mimeType

    fun setMimeType(mimeType: String?) {
        this.mimeType = mimeType
    }

    override fun getFileLength(): Long = fileLength

    fun setFileLength(fileLength: Long) {
        this.fileLength = fileLength
    }

    override fun getRemoteId(): String? = remoteId

    fun setRemoteId(remoteId: String?) {
        this.remoteId = remoteId
    }

    @SuppressFBWarnings("STT")
    override fun getLocalId(): Long {
        if (localId > 0) return localId
        val id = remoteId
        if (id == null || id.length <= LOCAL_ID_PREFIX_LENGTH) return -1

        return id.take(LOCAL_ID_PREFIX_LENGTH).trimStart('0').toLong()
    }

    fun setLocalId(localId: Long) {
        this.localId = localId
    }

    override fun isFavorite(): Boolean = favorite

    fun setFavorite(favorite: Boolean) {
        this.favorite = favorite
    }

    override fun isFolder(): Boolean = mimeType == MimeType.DIRECTORY || mimeType == MimeType.WEBDAV_FOLDER

    fun setFolder(): OCFile = apply { mimeType = MimeType.DIRECTORY }

    fun shouldHide(): Boolean = hidden

    fun setLivePhoto(livePhoto: String?) {
        linkedFileIdForLivePhoto = livePhoto
    }

    fun setE2eCounter(e2eCounter: Long?) {
        this.e2eCounter = e2eCounter ?: -1
    }

    fun setIsRecommendedFile(value: Boolean) {
        isRecommendedFile = value
    }

    @SuppressFBWarnings(
        value = ["OCP_OVERLY_CONCRETE_COLLECTION_PARAMETER"],
        justification = "List keeps the Kotlin synthetic property in sync with getSharees()"
    )
    fun setSharees(sharees: List<ShareeUser>?) {
        shareeUsers = sharees?.let(::ArrayList) ?: ArrayList()
    }

    fun fileExists(): Boolean = fileId != -1L

    fun existsOnDevice(): Boolean {
        val path = localPath
        if (path.isNullOrEmpty()) return false

        return File(path).exists()
    }

    fun exists(): Boolean = localPath?.let { File(it).exists() } == true

    fun getExposedFileUri(context: Context): Uri? {
        val path = localPath
        if (path.isNullOrEmpty()) return null
        exposedFileUri?.let { return it }

        return try {
            FileProvider.getUriForFile(context, context.getString(R.string.file_provider_authority), File(path))
                .also { exposedFileUri = it }
        } catch (_: IllegalArgumentException) {
            Log_OC.d(TAG, "Given File is outside the paths supported by the provider")
            null
        }
    }

    fun canReshare(): Boolean = hasPermission(PERMISSION_CAN_RESHARE)

    fun canCreateFileAndFolder(): Boolean = hasPermission(PERMISSION_CAN_CREATE_FILE_AND_FOLDER)

    fun mounted(): Boolean = hasPermission(PERMISSION_MOUNTED)

    fun canRead(): Boolean = hasPermission(PERMISSION_CAN_READ)

    fun canCreateFileInsideFolder(): Boolean = hasPermission(PERMISSION_CAN_CREATE_FILE_INSIDE_FOLDER)

    fun canCreateFolderInsideFolder(): Boolean = hasPermission(PERMISSION_CAN_CREATE_FOLDER_INSIDE_FOLDER)

    fun canDeleteOrLeaveShare(): Boolean = hasPermission(PERMISSION_CAN_DELETE_OR_LEAVE_SHARE)

    fun canRename(): Boolean = hasPermission(PERMISSION_CAN_RENAME)

    fun canWrite(): Boolean = hasPermission(PERMISSION_CAN_WRITE)

    fun canMove(): Boolean = hasPermission(PERMISSION_CAN_MOVE)

    private fun hasPermission(permission: String): Boolean = permissions?.contains(permission) == true

    fun getFileOverlayIconId(isAutoUploadFolder: Boolean): Int? = when {
        mountType == MountType.GROUP -> R.drawable.ic_folder_overlay_account_group
        isSharedViaLink && !isEncrypted -> R.drawable.ic_folder_overlay_link
        isSharedWithMe || isSharedWithSharee -> R.drawable.ic_folder_overlay_share
        isEncrypted -> R.drawable.ic_folder_overlay_key
        mountType == MountType.EXTERNAL -> R.drawable.ic_folder_overlay_external
        isLocked -> R.drawable.ic_folder_overlay_lock
        isAutoUploadFolder -> R.drawable.ic_folder_overlay_upload
        else -> null
    }

    fun hasValidParentId(): Boolean = if (isRootDirectory) parentId == 0L else parentId != 0L

    override fun compareTo(other: OCFile): Int = when {
        isFolder() == other.isFolder() -> AlphanumericComparator.compare(this, other)
        isFolder() -> -1
        else -> 1
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || javaClass != other.javaClass) return false
        other as OCFile

        return fileId == other.fileId && parentId == other.parentId
    }

    override fun hashCode(): Int = Objects.hash(fileId, parentId)

    override fun toString(): String = "[id=$fileId, name=${getFileName()}, mime=$mimeType, downloaded=$isDown, " +
        "local=$localPath, remote=$remotePath, parentId=$parentId, etag=$etag, favourite=$favorite]"

    companion object {
        const val PERMISSION_CAN_RESHARE = "R"
        const val PERMISSION_SHARED = "S"
        const val PERMISSION_MOUNTED = "M"
        const val PERMISSION_CAN_CREATE_FILE_INSIDE_FOLDER = "C"
        const val PERMISSION_CAN_CREATE_FOLDER_INSIDE_FOLDER = "K"
        const val PERMISSION_CAN_READ = "G"
        const val PERMISSION_CAN_WRITE = "W"
        const val PERMISSION_CAN_DELETE_OR_LEAVE_SHARE = "D"
        const val PERMISSION_CAN_RENAME = "N"
        const val PERMISSION_CAN_MOVE = "V"
        const val PERMISSION_CAN_CREATE_FILE_AND_FOLDER =
            PERMISSION_CAN_CREATE_FILE_INSIDE_FOLDER + PERMISSION_CAN_CREATE_FOLDER_INSIDE_FOLDER

        const val PATH_SEPARATOR = "/"
        const val ROOT_PATH = PATH_SEPARATOR

        private const val MAX_FILE_SIZE_FOR_IMMEDIATE_PREVIEW_BYTES = 1024000
        private const val LOCAL_ID_PREFIX_LENGTH = 8
        private const val HIDDEN_FILE_PREFIX = '.'
        private const val APK_EXTENSION = ".apk"
        private const val AAB_EXTENSION = ".aab"

        private val TAG = OCFile::class.java.simpleName

        @JvmField
        val CREATOR: Parcelable.Creator<OCFile> = object : Parcelable.Creator<OCFile> {
            override fun createFromParcel(source: Parcel): OCFile = OCFile(source)

            override fun newArray(size: Int): Array<OCFile?> = arrayOfNulls(size)
        }

        private fun String.withTrailingSeparator(): String =
            if (endsWith(PATH_SEPARATOR)) this else this + PATH_SEPARATOR

        private fun Parcel.readFlag(): Boolean = readInt() == 1

        private fun Parcel.writeFlag(value: Boolean) = writeInt(if (value) 1 else 0)
    }
}
