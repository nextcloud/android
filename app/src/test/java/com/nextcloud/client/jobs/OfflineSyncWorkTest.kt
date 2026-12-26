/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.client.jobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineSyncWorkTest {

    @Test
    fun resolveFolderRemotePathHandlesRegexMetacharactersInDownloadFolder() {
        val downloadFolder = "/storage/emulated/0/nextcloud/user+test(1)[a]@example.com"
        val subfolderPath = "$downloadFolder/Documents"

        assertEquals("/", OfflineSyncWork.resolveFolderRemotePath(downloadFolder, downloadFolder))
        assertEquals("/Documents/", OfflineSyncWork.resolveFolderRemotePath(subfolderPath, downloadFolder))
    }

    @Test
    fun extractUpdatedEtagReturnsNullForEmptyOrNullResultData() {
        assertNull(OfflineSyncWork.extractUpdatedEtag(null))
        assertNull(OfflineSyncWork.extractUpdatedEtag(emptyList()))
        assertEquals("etag-123", OfflineSyncWork.extractUpdatedEtag(listOf("etag-123")))
    }
}
