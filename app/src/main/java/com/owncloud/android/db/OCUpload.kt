/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2021 Chris Narkiewicz <hello@ezaquarii.com>
 * SPDX-FileCopyrightText: 2020 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2019 Alice Gaudon <alice@gaudon.pro>
 * SPDX-FileCopyrightText: 2018 Nextcloud GmbH
 * SPDX-FileCopyrightText: 2017 Andy Scherzinger <info@andy-scherzinger.de>
 * SPDX-FileCopyrightText: 2016 ownCloud Inc.
 * SPDX-FileCopyrightText: 2014 Luke Owncloud <owncloud@ohrt.org>
 * SPDX-FileCopyrightText: 2015-2016 David A. Velasco <dvelasco@solidgear.es>
 * SPDX-FileCopyrightText: 2015-2016 María Asensio Valverde <masensio@solidgear.es>
 * SPDX-License-Identifier: GPL-2.0-only AND (AGPL-3.0-or-later OR GPL-2.0-only)
 */
package com.owncloud.android.db

import android.os.Parcel
import android.os.Parcelable
import com.nextcloud.client.account.User
import com.nextcloud.client.jobs.upload.FileUploadHelper
import com.nextcloud.client.jobs.upload.FileUploadWorker
import com.nextcloud.utils.extensions.readEnum
import com.nextcloud.utils.extensions.readIntBoolean
import com.nextcloud.utils.extensions.writeIntBoolean
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.datamodel.UploadsStorageManager.UploadStatus
import com.owncloud.android.files.services.NameCollisionPolicy
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.operations.UploadFileOperation
import com.owncloud.android.utils.MimeTypeUtil
import java.io.File

class OCUpload : Parcelable {
    var uploadId: Long = -1
    var localPath: String
    var remotePath: String
    val accountName: String
    var fileSize: Long = 0
    var localAction: Int = FileUploadWorker.LOCAL_BEHAVIOUR_COPY
    var nameCollisionPolicy: NameCollisionPolicy = NameCollisionPolicy.DEFAULT
    var isCreateRemoteFolder: Boolean = false
    var lastResult: UploadResult = UploadResult.UNKNOWN
    var uploadStatus: UploadStatus = UploadStatus.UPLOAD_IN_PROGRESS
        set(value) {
            field = value
            lastResult = UploadResult.UNKNOWN
        }
    var createdBy: Int = UploadFileOperation.CREATED_BY_USER
    var uploadEndTimestamp: Long = 0
    var isUseWifiOnly: Boolean = true

    /** Connected to a power source, even if the battery is not charging. See `BatteryStatus.isPluggedIn`. */
    var isWhilePluggedInOnly: Boolean = false
    var folderUnlockToken: String = ""

    var fixedUploadStatus: UploadStatus? = null
        private set
    var isFixedUploadingNow: Boolean = false
        private set
    var fixedUploadEndTimeStamp: Long = 0
        private set
    var fixedUploadId: Long = 0
        private set

    val mimeType: String
        get() = MimeTypeUtil.getBestMimeTypeByFilename(localPath)

    constructor(localPath: String?, remotePath: String?, accountName: String?) {
        this.localPath = requireAbsolutePath(
            localPath,
            File.separator,
            "local path",
            "Local path must be an absolute path in the local file system"
        )
        this.remotePath = requireAbsolutePath(
            remotePath,
            OCFile.PATH_SEPARATOR,
            "remote path",
            "Remote path must be an absolute path in the local file system"
        )
        this.accountName = requireNotNull(accountName?.takeIf { it.isNotEmpty() }) { "Invalid account name" }

        fileSize = -1
    }

    constructor(ocFile: OCFile, user: User) : this(ocFile.storagePath, ocFile.remotePath, user.accountName)

    private constructor(source: Parcel) {
        uploadId = source.readLong()
        localPath = source.readString().orEmpty()
        remotePath = source.readString().orEmpty()
        accountName = source.readString().orEmpty()
        localAction = source.readInt()
        nameCollisionPolicy = NameCollisionPolicy.deserialize(source.readInt())
        isCreateRemoteFolder = source.readIntBoolean()
        uploadStatus = source.readEnum(UploadStatus.UPLOAD_IN_PROGRESS)
        uploadEndTimestamp = source.readLong()
        lastResult = source.readEnum(UploadResult.UNKNOWN)
        createdBy = source.readInt()
        isUseWifiOnly = source.readIntBoolean()
        isWhilePluggedInOnly = source.readIntBoolean()
        folderUnlockToken = source.readString().orEmpty()
    }

    fun setDataFixed(uploadHelper: FileUploadHelper) {
        fixedUploadStatus = uploadStatus
        isFixedUploadingNow = uploadHelper.isUploadingNow(this)
        fixedUploadEndTimeStamp = uploadEndTimestamp
        fixedUploadId = uploadId
    }

    fun toFormattedString(): String = "$localPath status:$uploadStatus result:${lastResult.value}"

    fun exists(): Boolean = File(localPath).exists()

    private fun requireAbsolutePath(path: String?, separator: String, logLabel: String, error: String): String {
        if (path != null && path.startsWith(separator)) return path

        Log_OC.e(TAG, "oc upload, $logLabel: $path")
        throw IllegalArgumentException(error)
    }

    override fun describeContents(): Int = hashCode()

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeLong(uploadId)
        dest.writeString(localPath)
        dest.writeString(remotePath)
        dest.writeString(accountName)
        dest.writeInt(localAction)
        dest.writeInt(nameCollisionPolicy.serialize())
        dest.writeIntBoolean(isCreateRemoteFolder)
        dest.writeString(uploadStatus.name)
        dest.writeLong(uploadEndTimestamp)
        dest.writeString(lastResult.name)
        dest.writeInt(createdBy)
        dest.writeIntBoolean(isUseWifiOnly)
        dest.writeIntBoolean(isWhilePluggedInOnly)
        dest.writeString(folderUnlockToken)
    }

    companion object {
        private val TAG = OCUpload::class.java.simpleName

        @JvmField
        val CREATOR: Parcelable.Creator<OCUpload> = object : Parcelable.Creator<OCUpload> {
            override fun createFromParcel(source: Parcel): OCUpload = OCUpload(source)

            override fun newArray(size: Int): Array<OCUpload?> = arrayOfNulls(size)
        }
    }
}
