/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.ui.fragment.autoUpload.data

import com.owncloud.android.datamodel.AutoUploadFolder
import com.owncloud.android.datamodel.MediaFolder
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoUploadDisplayItemFactoryTest {

    companion object {
        private const val ACCOUNT = "user@example.com"
        private const val MIN_FILE_AGE = 1_800_000L
    }

    private val sut = AutoUploadDisplayItemFactory(mockk(relaxed = true), 1, "/InstantUpload")
    private val folder = sut.createEmptyCustomFolder(ACCOUNT).apply { uploadMinFileAgeMs = MIN_FILE_AGE }

    @Test
    fun `new folders upload immediately`() {
        assertEquals(0L, sut.createEmptyCustomFolder(ACCOUNT).uploadMinFileAgeMs)
        assertEquals(0L, sut.createAutoUploadFolderFromMediaFolder(MediaFolder(), ACCOUNT).uploadMinFileAgeMs)
    }

    @Test
    fun `display item keeps the minimum file age`() {
        assertEquals(MIN_FILE_AGE, sut.createAutoUploadFolder(folder, MediaFolder()).uploadMinFileAgeMs)
    }

    @Test
    fun `updating an item takes over the minimum file age`() {
        val item: AutoUploadFolder = sut.createEmptyCustomFolder(ACCOUNT)

        sut.updateAutoUploadFolderItem(item, folder)

        assertEquals(MIN_FILE_AGE, item.uploadMinFileAgeMs)
    }
}
