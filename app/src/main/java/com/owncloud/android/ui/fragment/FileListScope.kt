/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.fragment

import android.os.Parcelable
import com.owncloud.android.R
import kotlinx.parcelize.Parcelize

@Parcelize
enum class FileListScope : Parcelable {
    ALL,
    PERSONAL,
    ON_DEVICE;

    fun titleId(): Int? = if (this == ON_DEVICE) R.string.drawer_item_on_device else null
}
