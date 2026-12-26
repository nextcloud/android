/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.datastorage

/**
 * Decides whether the configured data storage path must be reset to the default path.
 *
 * This is evaluated on every start: a custom path (for example on an SD card) can disappear
 * long after it was first validated, when the card is removed, renamed or the app data is
 * restored on another device. If the configured path already is the default path there is
 * nothing better to fall back to, so no reset (and no repeated warning) happens then.
 */
object StoragePathValidator {

    fun shouldResetToDefault(
        storagePath: String,
        defaultStoragePath: String,
        storagePathExists: Boolean
    ): Boolean = storagePath != defaultStoragePath && !storagePathExists
}
