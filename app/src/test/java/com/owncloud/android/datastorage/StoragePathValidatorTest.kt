/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.datastorage

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoragePathValidatorTest {

    private val defaultPath = "/storage/emulated/0"

    @Test
    fun `existing custom path is kept`() {
        assertFalse(
            StoragePathValidator.shouldResetToDefault(
                storagePath = "/storage/1234-5678",
                defaultStoragePath = defaultPath,
                storagePathExists = true
            )
        )
    }

    @Test
    fun `custom path that disappeared is reset`() {
        // e.g. SD card removed or renamed after the path had already been validated once
        assertTrue(
            StoragePathValidator.shouldResetToDefault(
                storagePath = "/storage/1234-5678",
                defaultStoragePath = defaultPath,
                storagePathExists = false
            )
        )
    }

    @Test
    fun `missing default path is not reset again`() {
        assertFalse(
            StoragePathValidator.shouldResetToDefault(
                storagePath = defaultPath,
                defaultStoragePath = defaultPath,
                storagePathExists = false
            )
        )
    }

    @Test
    fun `existing default path is kept`() {
        assertFalse(
            StoragePathValidator.shouldResetToDefault(
                storagePath = defaultPath,
                defaultStoragePath = defaultPath,
                storagePathExists = true
            )
        )
    }
}
