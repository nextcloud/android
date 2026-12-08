/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.datamodel

import android.os.Parcel
import com.nextcloud.utils.extensions.getDepth
import com.owncloud.android.R
import com.owncloud.android.lib.common.network.WebdavEntry.MountType
import com.owncloud.android.lib.resources.shares.ShareType
import com.owncloud.android.lib.resources.shares.ShareeUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OCFileTests {

    private lateinit var sut: OCFile

    @Before
    fun setUp() {
        sut = OCFile(PATH)
    }

    @Test
    fun parcelRoundTripKeepsAllFields() {
        sut.apply {
            fileId = ID
            parentId = PARENT_ID
            storagePath = STORAGE_PATH
            setMimeType(MIME_TYPE)
            setFileLength(FILE_LENGTH)
            uploadTimestamp = UPLOADED_TIMESTAMP
            creationTimestamp = CREATION_TIMESTAMP
            modificationTimestamp = MODIFICATION_TIMESTAMP
            modificationTimestampAtLastSyncForData = MODIFICATION_TIMESTAMP_AT_LAST_SYNC_FOR_DATA
            lastSyncDateForProperties = LAST_SYNC_DATE_FOR_PROPERTIES
            lastSyncDateForData = LAST_SYNC_DATE_FOR_DATA
            etag = ETAG
            isSharedViaLink = true
            isSharedWithSharee = true
            permissions = PERMISSIONS
            setRemoteId(REMOTE_ID)
            isUpdateThumbnailNeeded = true
            isDownloading = true
            etagInConflict = ETAG_IN_CONFLICT
        }

        val restored = sut.parcelRoundTrip()

        with(restored) {
            assertEquals(PATH, getRemotePath())
            assertEquals(ID, fileId)
            assertEquals(PARENT_ID, parentId)
            assertEquals(STORAGE_PATH, storagePath)
            assertEquals(MIME_TYPE, getMimeType())
            assertEquals(FILE_LENGTH, getFileLength())
            assertEquals(UPLOADED_TIMESTAMP, uploadTimestamp)
            assertEquals(CREATION_TIMESTAMP, creationTimestamp)
            assertEquals(MODIFICATION_TIMESTAMP, modificationTimestamp)
            assertEquals(MODIFICATION_TIMESTAMP_AT_LAST_SYNC_FOR_DATA, modificationTimestampAtLastSyncForData)
            assertEquals(LAST_SYNC_DATE_FOR_PROPERTIES, lastSyncDateForProperties)
            assertEquals(LAST_SYNC_DATE_FOR_DATA, lastSyncDateForData)
            assertEquals(ETAG, etag)
            assertTrue(isSharedViaLink)
            assertTrue(isSharedWithSharee)
            assertEquals(PERMISSIONS, permissions)
            assertEquals(REMOTE_ID, getRemoteId())
            assertTrue(isUpdateThumbnailNeeded)
            assertTrue(isDownloading)
            assertEquals(ETAG_IN_CONFLICT, etagInConflict)
        }
    }

    @Test
    fun overlayIconIsUploadForAutoUploadFolder() {
        assertEquals(R.drawable.ic_folder_overlay_upload, sut.getFileOverlayIconId(true))
    }

    @Test
    fun overlayIconIsKeyForEncryptedFolder() {
        sut.isEncrypted = true

        assertEquals(R.drawable.ic_folder_overlay_key, sut.getFileOverlayIconId(false))
    }

    @Test
    fun overlayIconIsAccountGroupForGroupFolder() {
        sut.mountType = MountType.GROUP

        assertEquals(R.drawable.ic_folder_overlay_account_group, sut.getFileOverlayIconId(false))
    }

    @Test
    fun overlayIconIsLinkForFolderSharedViaLink() {
        sut.isSharedViaLink = true

        assertEquals(R.drawable.ic_folder_overlay_link, sut.getFileOverlayIconId(false))
    }

    @Test
    fun overlayIconIsShareForFolderSharedWithSharee() {
        sut.isSharedWithSharee = true

        assertEquals(R.drawable.ic_folder_overlay_share, sut.getFileOverlayIconId(false))
    }

    @Test
    fun overlayIconIsExternalForExternalFolder() {
        sut.mountType = MountType.EXTERNAL

        assertEquals(R.drawable.ic_folder_overlay_external, sut.getFileOverlayIconId(false))
    }

    @Test
    fun overlayIconIsLockForLockedFolder() {
        sut.isLocked = true

        assertEquals(R.drawable.ic_folder_overlay_lock, sut.getFileOverlayIconId(false))
    }

    @Test
    fun overlayIconIsNullForPlainFolder() {
        assertNull(sut.getFileOverlayIconId(false))
    }

    @Test
    fun shareesDefaultToEmptyMutableList() {
        assertTrue(sut.sharees.isEmpty())

        sut.sharees.add(sharee(ALICE))

        assertEquals(1, sut.sharees.size)
    }

    @Test
    fun shareesStayMutableWhenSetFromImmutableList() {
        sut.setSharees(listOf(sharee(ALICE)))

        sut.sharees.add(sharee(BOB))

        assertEquals(2, sut.sharees.size)
    }

    @Test
    fun localIdIsParsedFromRemoteIdPrefix() {
        sut.setRemoteId(REMOTE_ID_WITH_LOCAL_ID)
        assertEquals(LOCAL_ID, sut.getLocalId())

        sut.setRemoteId(REMOTE_ID_WITH_ZERO_PADDED_LOCAL_ID)
        assertEquals(ZERO_PADDED_LOCAL_ID, sut.getLocalId())
    }

    @Test
    fun localIdIsTruncatedWhenRemoteIdPrefixIsTooLong() {
        sut.setRemoteId(REMOTE_ID_WITH_LONG_LOCAL_ID)

        assertNotEquals(LONG_LOCAL_ID, sut.getLocalId())
    }

    @Test
    fun explicitLocalIdOverridesRemoteIdPrefix() {
        sut.setRemoteId(REMOTE_ID_WITH_LONG_LOCAL_ID)

        sut.setLocalId(LONG_LOCAL_ID)

        assertEquals(LONG_LOCAL_ID, sut.getLocalId())
    }

    @Test
    fun depthIsNullForNullFile() {
        val file: OCFile? = null

        assertNull(file.getDepth())
    }

    @Test
    fun depthIsRootForRootFolder() {
        assertEquals(OCFileDepth.Root, folder(OCFile.ROOT_PATH).getDepth())
    }

    @Test
    fun depthIsFirstLevelForChildOfRoot() {
        assertEquals(OCFileDepth.FirstLevel, folder(FIRST_LEVEL_PATH).getDepth())
    }

    @Test
    fun depthIsDeepLevelForNestedFolder() {
        assertEquals(OCFileDepth.DeepLevel, folder(DEEP_LEVEL_PATH).getDepth())
    }

    private fun sharee(name: String): ShareeUser = ShareeUser(name.lowercase(), name, ShareType.USER)

    private fun folder(path: String): OCFile = OCFile(path).apply { decryptedRemotePath = path }

    private fun OCFile.parcelRoundTrip(): OCFile {
        val parcel = Parcel.obtain()

        return try {
            writeToParcel(parcel, describeContents())
            parcel.setDataPosition(0)
            OCFile.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }

    companion object {
        private const val PATH = "/path/to/a/file.txt"
        private const val ID = 12345L
        private const val PARENT_ID = 567890L
        private const val STORAGE_PATH = "/mnt/sd/localpath/to/a/file.txt"
        private const val MIME_TYPE = "text/plain"
        private const val FILE_LENGTH = 9876543210L
        private const val UPLOADED_TIMESTAMP = 8765431109L
        private const val CREATION_TIMESTAMP = 8765432109L
        private const val MODIFICATION_TIMESTAMP = 7654321098L
        private const val MODIFICATION_TIMESTAMP_AT_LAST_SYNC_FOR_DATA = 6543210987L
        private const val LAST_SYNC_DATE_FOR_PROPERTIES = 5432109876L
        private const val LAST_SYNC_DATE_FOR_DATA = 4321098765L
        private const val ETAG = "adshfas98ferqw8f9yu2"
        private const val PERMISSIONS = "SRKNVD"
        private const val REMOTE_ID = "jadñgiadf8203:9jrp98v2mn3er2089fh"
        private const val ETAG_IN_CONFLICT = "2adshfas98ferqw8f9yu"
        private const val ALICE = "Alice"
        private const val BOB = "Bob"
        private const val REMOTE_ID_WITH_LOCAL_ID = "12345678ocjycgrudn78"
        private const val LOCAL_ID = 12345678L
        private const val REMOTE_ID_WITH_ZERO_PADDED_LOCAL_ID = "00000008ocjycgrudn78"
        private const val ZERO_PADDED_LOCAL_ID = 8L
        private const val REMOTE_ID_WITH_LONG_LOCAL_ID = "1234567891011ocjycgrudn78"
        private const val LONG_LOCAL_ID = 1234567891011L
        private const val FIRST_LEVEL_PATH = "/Abc/"
        private const val DEEP_LEVEL_PATH = "/Abc/Ba/"
    }
}
