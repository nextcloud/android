/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.ui.dialog.externalstorage.repository

import com.nextcloud.android.lib.resources.externalstorage.model.ExternalStorageCredentials
import com.owncloud.android.ui.dialog.externalstorage.model.ExternalStorageAuthResult
import com.owncloud.android.ui.dialog.externalstorage.model.ExternalStorageMountsResult

interface ExternalStorageRepository {
    suspend fun fetchMounts(): ExternalStorageMountsResult

    suspend fun authenticateMount(
        mountId: Long,
        credentials: ExternalStorageCredentials,
        nextcloudPassword: String? = null
    ): ExternalStorageAuthResult
}
