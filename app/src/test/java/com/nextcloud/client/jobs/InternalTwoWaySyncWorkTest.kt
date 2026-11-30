/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.client.jobs

import com.owncloud.android.datamodel.OCFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class InternalTwoWaySyncWorkTest {

    @Test
    fun resolveLocalFolderUsesFolderStoragePathWithoutAppendingDataFolder() {
        val customPath = "/storage/emulated/0/nextcloud/user@server/SyncFolder"
        val folder = OCFile("/SyncFolder/").apply {
            storagePath = customPath
        }

        assertEquals(File(customPath), InternalTwoWaySyncWork.resolveLocalFolder(folder, "user@server"))
    }

    @Test
    fun isFreeSpaceSufficientAccountsForExistingLocalFolderSize() {
        assertTrue(
            InternalTwoWaySyncWork.isFreeSpaceSufficient(
                freeSpaceLeft = 500L,
                remoteFolderSize = 1000L,
                localFolderSize = 600L
            )
        )
        assertFalse(
            InternalTwoWaySyncWork.isFreeSpaceSufficient(
                freeSpaceLeft = 300L,
                remoteFolderSize = 1000L,
                localFolderSize = 600L
            )
        )
    }
}
