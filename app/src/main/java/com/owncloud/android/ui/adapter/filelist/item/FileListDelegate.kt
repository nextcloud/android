/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2022 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2022 Nextcloud GmbH
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.adapter.filelist.item

import android.content.Context
import android.view.View
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import com.nextcloud.android.common.ui.theme.utils.ColorRole
import com.nextcloud.client.account.User
import com.nextcloud.client.jobs.upload.FileUploadHelper
import com.nextcloud.utils.extensions.makeRounded
import com.nextcloud.utils.extensions.matchesMimeType
import com.nextcloud.utils.extensions.setVisibleIf
import com.nextcloud.utils.mdm.MDMConfig
import com.nextcloud.utils.thumbnail.ThumbnailArguments
import com.nextcloud.utils.thumbnail.ThumbnailGenerator
import com.owncloud.android.R
import com.owncloud.android.datamodel.AutoUploadFolderProvider
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.ui.activity.ComponentsGetter
import com.owncloud.android.ui.activity.FolderPickerActivity
import com.owncloud.android.ui.adapter.filelist.FileListSelection
import com.owncloud.android.ui.interfaces.FileListAdapterListener
import com.owncloud.android.utils.EncryptionUtils
import com.owncloud.android.utils.MimeTypeUtil
import com.owncloud.android.utils.theme.ViewThemeUtils

class FileListDelegate(
    fileUploadHelper: FileUploadHelper,
    private val context: Context,
    private val listener: FileListAdapterListener,
    private val selection: FileListSelection,
    private val hideItemOptions: Boolean,
    transferServiceGetter: ComponentsGetter,
    private val viewThemeUtils: ViewThemeUtils,
    private val thumbnailGenerator: ThumbnailGenerator,
    private val syncFolderProvider: AutoUploadFolderProvider?
) {
    private val localFileIndicatorBinder = LocalFileIndicatorBinder(fileUploadHelper, transferServiceGetter)
    private val cornerRadius = context.resources.getDimension(R.dimen.selected_grid_container_radius)

    var showMetadata = true
    var showShareAvatar = true

    fun bindViewHolder(
        viewHolder: FileViewHolder,
        file: OCFile,
        currentDirectory: OCFile?,
        user: User,
        storageManager: FileDataStorageManager,
        isGrid: Boolean
    ) {
        bindThumbnail(file, viewHolder, isGrid)
        bindItemLayout(file, viewHolder)
        bindUnreadComments(file, viewHolder)
        viewHolder.checkbox.setVisibleIf(selection.isMultiSelect && context !is FolderPickerActivity)
        bindMetadata(file, viewHolder, user, storageManager)

        if (shouldHideShare(file, currentDirectory, user)) {
            viewHolder.shared.visibility = View.GONE
        } else {
            configureSharedIconView(viewHolder, file)
        }
    }

    fun bindLongClick(holder: FileViewHolder, file: OCFile) {
        if (hideItemOptions) {
            return
        }

        holder.itemLayout.setOnLongClickListener { listener.onLongItemClicked(file) }
    }

    fun updateLocalFileIndicator(holder: FileViewHolder, @DrawableRes icon: Int) {
        if (!showMetadata) {
            return
        }

        localFileIndicatorBinder.show(holder, icon)
    }

    fun cleanup() {
        localFileIndicatorBinder.cleanup()
    }

    private fun bindThumbnail(file: OCFile, viewHolder: FileViewHolder, isGrid: Boolean) {
        val thumbnail = viewHolder.thumbnail
        thumbnail.tag = file.fileId
        if (isGrid) {
            applyGridThumbnailLayout(file, thumbnail)
        }

        thumbnailGenerator.setThumbnail(
            file,
            thumbnail,
            ThumbnailArguments(isGrid = isGrid, hideVideoOverlay = false)
        )

        if (!file.isOfflineOperation && !file.isFolder) {
            thumbnail.makeRounded(cornerRadius)
        }
    }

    private fun applyGridThumbnailLayout(file: OCFile, thumbnail: ImageView) {
        if (file.matchesMimeType(MimeTypeUtil::isImage) || MimeTypeUtil.isVideo(file.mimeType)) {
            thumbnail.scaleType = ImageView.ScaleType.CENTER_CROP
            thumbnail.setPadding(0, 0, 0, 0)
            return
        }

        val padding = context.resources.getDimensionPixelSize(R.dimen.standard_padding)
        thumbnail.scaleType = ImageView.ScaleType.FIT_CENTER
        thumbnail.setPadding(padding, padding, padding, padding)
    }

    private fun bindUnreadComments(file: OCFile, viewHolder: FileViewHolder) {
        if (file.unreadCommentsCount <= 0) {
            viewHolder.unreadComments.visibility = View.GONE
            return
        }

        viewHolder.unreadComments.visibility = View.VISIBLE
        viewHolder.unreadComments.setOnClickListener { listener.showActivityDetailView(file) }
    }

    private fun bindItemLayout(file: OCFile, viewHolder: FileViewHolder) {
        setItemLayoutBackgroundColor(file, viewHolder)
        setCheckBoxImage(file, viewHolder)

        viewHolder.itemLayout.setOnClickListener { listener.onItemClicked(file) }
    }

    private fun setItemLayoutBackgroundColor(file: OCFile, viewHolder: FileViewHolder) {
        val isDarkModeActive = syncFolderProvider?.preferences?.isDarkModeEnabled == true
        val backgroundColorId = when {
            !selection.isHighlighted(file) && !selection.isChecked(file) -> R.color.bg_default
            isDarkModeActive -> R.color.action_mode_background
            else -> R.color.selected_item_background
        }

        viewHolder.itemLayout.run {
            makeRounded(cornerRadius)
            setBackgroundColor(ContextCompat.getColor(context, backgroundColorId))
        }
    }

    private fun setCheckBoxImage(file: OCFile, viewHolder: FileViewHolder) {
        if (!selection.isChecked(file)) {
            viewHolder.checkbox.setImageResource(R.drawable.ic_checkbox_blank_outline)
            return
        }

        viewHolder.checkbox.setImageDrawable(
            viewThemeUtils.platform.tintDrawable(context, R.drawable.ic_checkbox_marked, ColorRole.PRIMARY)
        )
    }

    private fun bindMetadata(
        file: OCFile,
        viewHolder: FileViewHolder,
        user: User,
        storageManager: FileDataStorageManager
    ) {
        viewHolder.favorite.setVisibleIf(showMetadata && file.isFavorite)

        if (showMetadata) {
            localFileIndicatorBinder.bind(viewHolder, file, user, storageManager)
        } else {
            localFileIndicatorBinder.hide(viewHolder)
        }
    }

    private fun shouldHideShare(file: OCFile, currentDirectory: OCFile?, user: User): Boolean {
        if (hideItemOptions) return true

        val isInEncryptedFolder = file.isFolder && currentDirectory?.isEncrypted == true
        if (isInEncryptedFolder) return true

        return file.isEncrypted && !EncryptionUtils.supportsSecureFiledrop(file, user)
    }

    private fun configureSharedIconView(viewHolder: FileViewHolder, file: OCFile) {
        val result = getShareIconIdAndContentDescriptionId(file)

        viewHolder.shared.run {
            if (result == null) {
                visibility = View.GONE
                return
            }

            setImageResource(result.first)
            contentDescription = context.getString(result.second)
            visibility = View.VISIBLE
            setOnClickListener { listener.onShareIconClick(file) }
        }
    }

    private fun getShareIconIdAndContentDescriptionId(file: OCFile): Pair<Int, Int>? {
        if (!MDMConfig.sharingSupport(context)) {
            return null
        }

        if (file.isOfflineOperation) return null

        return when {
            file.isSharedWithSharee || file.isSharedWithMe -> {
                if (showShareAvatar) null else R.drawable.shared_via_users to R.string.shared_icon_shared
            }

            file.isShared || file.isSharedViaLink -> R.drawable.shared_via_link to R.string.shared_icon_shared_via_link

            else -> R.drawable.ic_unshared to R.string.shared_icon_share
        }
    }
}
