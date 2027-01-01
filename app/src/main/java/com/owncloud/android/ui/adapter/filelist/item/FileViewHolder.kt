/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.adapter.filelist.item

import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.view.children
import androidx.core.view.isVisible
import com.nextcloud.ui.component.filename.FilenameView
import com.nextcloud.utils.extensions.setVisibleIf

interface FileViewHolder {
    val itemLayout: View
    val thumbnail: ImageView
    val checkbox: ImageView
    val favorite: ImageView
    val localFileIndicator: ImageView
    val shared: ImageView
    val unreadComments: ImageView
    val filename: FilenameView
    val featuresLayout: ViewGroup?
        get() = null

    fun updateFeaturesVisibility() {
        featuresLayout?.run { setVisibleIf(children.any { it.isVisible }) }
    }
}
