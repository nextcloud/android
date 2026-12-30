/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.client.database.entity

import com.owncloud.android.datamodel.AutoUploadFolder
import com.owncloud.android.datamodel.MediaFolderType
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoUploadFolderEntityTest {

    @Test
    fun `toAutoUploadFolder preserves full 64-bit enabledTimestampMs`() {
        val enabledAt = 1_798_382_400_123L
        val entity = AutoUploadFolderEntity(
            id = 1,
            localPath = "/storage/emulated/0/DCIM/Camera",
            remotePath = "/InstantUpload/Camera",
            wifiOnly = 1,
            chargingOnly = 0,
            existing = 0,
            enabled = 1,
            enabledTimestampMs = enabledAt,
            subfolderByDate = 1,
            account = "user@example.com",
            uploadAction = 0,
            nameCollisionPolicy = 0,
            type = MediaFolderType.IMAGE.id,
            hidden = 0,
            subFolderRule = 0,
            excludeHidden = 0,
            lastScanTimestampMs = enabledAt
        )

        assertEquals(enabledAt, entity.toAutoUploadFolder().enabledTimestampMs)
    }

    @Test
    fun `toAutoUploadFolder maps null enabledTimestampMs to empty constant`() {
        val entity = AutoUploadFolderEntity(
            id = 2,
            localPath = "/storage/emulated/0/DCIM/Camera",
            remotePath = "/InstantUpload/Camera",
            wifiOnly = 0,
            chargingOnly = 0,
            existing = 0,
            enabled = 1,
            enabledTimestampMs = null,
            subfolderByDate = 0,
            account = "user@example.com",
            uploadAction = 0,
            nameCollisionPolicy = 0,
            type = MediaFolderType.IMAGE.id,
            hidden = 0,
            subFolderRule = 0,
            excludeHidden = 0,
            lastScanTimestampMs = null
        )

        assertEquals(AutoUploadFolder.EMPTY_ENABLED_TIMESTAMP_MS, entity.toAutoUploadFolder().enabledTimestampMs)
    }
}
