/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2016 David A. Velasco
 * SPDX-FileCopyrightText: 2016 2016 ownCloud Inc
 * SPDX-License-Identifier: GPL-2.0-only
 */
package com.owncloud.android.datamodel

import android.os.Parcel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OCFileParcelTest {

    @Test
    fun parcelRoundTripKeepsAllFields() {
        val file = OCFile(PATH).apply {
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

        val restored = file.parcelRoundTrip()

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
    }
}
