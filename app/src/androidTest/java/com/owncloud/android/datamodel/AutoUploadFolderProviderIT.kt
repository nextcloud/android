/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.datamodel

import com.nextcloud.client.core.ClockImpl
import com.nextcloud.client.jobs.upload.FileUploadWorker
import com.nextcloud.client.preferences.SubFolderRule
import com.owncloud.android.AbstractIT
import com.owncloud.android.files.services.NameCollisionPolicy
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

class AutoUploadFolderProviderIT : AbstractIT() {

    private val sut = AutoUploadFolderProvider(
        targetContext.contentResolver,
        mockk(relaxed = true),
        ClockImpl()
    )

    @After
    fun deleteFolders() {
        sut.deleteSyncFoldersForAccount(user)
    }

    @Test
    fun minimumFileAgeIsStored() {
        val id = sut.storeSyncedFolder(createFolder(HALF_AN_HOUR))

        assertEquals(HALF_AN_HOUR, sut.getSyncedFolderByID(id)?.uploadMinFileAgeMs)
        assertEquals(HALF_AN_HOUR, sut.findByLocalPathAndAccount(LOCAL_PATH, user)?.uploadMinFileAgeMs)
    }

    @Test
    fun minimumFileAgeIsUpdated() {
        val id = sut.storeSyncedFolder(createFolder(HALF_AN_HOUR))
        val folder = requireNotNull(sut.getSyncedFolderByID(id))

        folder.uploadMinFileAgeMs = ONE_WEEK
        sut.updateSyncFolder(folder)

        assertEquals(ONE_WEEK, sut.getSyncedFolderByID(id)?.uploadMinFileAgeMs)
    }

    private fun createFolder(minFileAgeMs: Long) = AutoUploadFolder(
        AutoUploadFolder.UNPERSISTED_ID,
        LOCAL_PATH,
        "/InstantUpload",
        isWifiOnly = true,
        isChargingOnly = false,
        alsoUploadExistingFiles = false,
        isSubfolderByDate = false,
        account = user.accountName,
        uploadAction = FileUploadWorker.LOCAL_BEHAVIOUR_FORGET,
        nameCollisionPolicyInt = NameCollisionPolicy.ASK_USER.serialize(),
        uploadMinFileAgeMs = minFileAgeMs,
        enabled = false,
        timestampMs = AutoUploadFolder.EMPTY_ENABLED_TIMESTAMP_MS,
        type = MediaFolderType.IMAGE,
        isHidden = false,
        subfolderRule = SubFolderRule.YEAR_MONTH,
        isExcludeHidden = false,
        lastScanTimestampMs = AutoUploadFolder.NOT_SCANNED_YET
    )

    companion object {
        private const val LOCAL_PATH = "/minimum_file_age_test"
        private val HALF_AN_HOUR = 30.minutes.inWholeMilliseconds
        private val ONE_WEEK = 7.days.inWholeMilliseconds
    }
}
