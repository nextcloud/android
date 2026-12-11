/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.ui.activity.filedisplayactivity.model

import com.nextcloud.android.lib.resources.externalstorage.model.ExternalStorageCredentials
import com.owncloud.android.datamodel.OCFile

data class ExternalStorageAuthRequest(
    val folder: OCFile,
    val mountId: Long,
    val credentials: ExternalStorageCredentials
)
