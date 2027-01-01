/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.adapter.filelist.item

import android.view.View
import com.nextcloud.utils.extensions.setVisibleIf
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.ui.adapter.filelist.recommended.RecommendedFilesViewHolder
import com.owncloud.android.ui.interfaces.FileListAdapterListener

internal class FileGridItemBinder(private val listener: FileListAdapterListener) {

    fun bind(holder: FileGridItemViewHolder, file: OCFile, showMoreOptions: Boolean) {
        val binding = holder.binding
        bindIndicators(holder, file, binding.gridLivePhotoIndicator)
        bindMoreButton(binding.more, file, showMoreOptions)

        holder.playerProgressIndicator.bind(file)
    }

    fun bind(holder: RecommendedFilesViewHolder, file: OCFile, showMoreOptions: Boolean) {
        val binding = holder.binding
        bindIndicators(holder, file, binding.gridLivePhotoIndicator)

        bindMoreButton(binding.more, file, showMoreOptions)
    }

    private fun bindIndicators(holder: FileViewHolder, file: OCFile, livePhotoIndicator: View) {
        if (file.unreadCommentsCount != 0) {
            holder.shared.visibility = View.GONE
        }

        livePhotoIndicator.setVisibleIf(file.linkedFileIdForLivePhoto != null)

        holder.updateFeaturesVisibility()
    }

    private fun bindMoreButton(more: View, file: OCFile, showMoreOptions: Boolean) {
        more.setOnClickListener { listener.onOverflowIconClicked(file) }
        more.setVisibleIf(showMoreOptions)
    }
}
