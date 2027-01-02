/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.dialog

import androidx.fragment.app.Fragment
import com.owncloud.android.datamodel.AutoUploadFolder

class AutoUploadConfigurationTestFragment :
    Fragment(),
    AutoUploadFolderConfigurationListener {

    var savedFolder: AutoUploadFolder? = null
        private set

    override fun onSaveAutoUploadFolderConfiguration(syncedFolder: AutoUploadFolder) {
        savedFolder = syncedFolder
    }

    override fun onCancelAutoUploadFolderConfiguration() = Unit

    override fun onDeleteAutoUploadFolderConfiguration(syncedFolder: AutoUploadFolder) = Unit

    override fun onRemoteFolderPickerRequested() = Unit

    override fun onLocalFolderPickerRequested() = Unit
}
