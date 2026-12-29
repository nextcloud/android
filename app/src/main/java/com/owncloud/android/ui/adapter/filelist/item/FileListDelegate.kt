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
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.nextcloud.android.common.ui.theme.utils.ColorRole
import com.nextcloud.client.account.User
import com.nextcloud.client.jobs.download.FileDownloadHelper
import com.nextcloud.client.jobs.gallery.GalleryImageGenerationJob
import com.nextcloud.client.jobs.gallery.GalleryImageGenerationListener
import com.nextcloud.client.jobs.upload.FileUploadHelper
import com.nextcloud.utils.OCFileUtils
import com.nextcloud.utils.extensions.makeRounded
import com.nextcloud.utils.extensions.matchesMimeType
import com.nextcloud.utils.extensions.setVisibleIf
import com.nextcloud.utils.mdm.MDMConfig
import com.nextcloud.utils.thumbnail.ThumbnailArguments
import com.nextcloud.utils.thumbnail.ThumbnailGenerator
import com.owncloud.android.R
import com.owncloud.android.databinding.GalleryUnsupportedCellBinding
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.datamodel.AutoUploadFolderProvider
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.ui.activity.AlbumsPickerActivity
import com.owncloud.android.ui.activity.ComponentsGetter
import com.owncloud.android.ui.activity.FolderPickerActivity
import com.owncloud.android.ui.adapter.GalleryRowHolder
import com.owncloud.android.ui.fragment.albums.AlbumItemsFragment
import com.owncloud.android.ui.interfaces.FileListAdapterListener
import com.owncloud.android.ui.navigation.animator.NavigationAnimator
import com.owncloud.android.utils.EncryptionUtils
import com.owncloud.android.utils.MimeTypeUtil
import com.owncloud.android.utils.theme.ViewThemeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

class FileListDelegate(
    private val fileUploadHelper: FileUploadHelper,
    private val context: Context,
    private val listener: FileListAdapterListener,
    private val user: User,
    private val storageManager: FileDataStorageManager,
    private val hideItemOptions: Boolean,
    private val transferServiceGetter: ComponentsGetter,
    private val showMetadata: Boolean,
    private var showShareAvatar: Boolean,
    private var viewThemeUtils: ViewThemeUtils,
    private val syncFolderProvider: AutoUploadFolderProvider? = null
) {
    private val checkedFiles: MutableSet<OCFile> = HashSet()
    private var highlightedItem: OCFile? = null
    var isMultiSelect = false
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val galleryImageGenerationJob = GalleryImageGenerationJob(user, storageManager)

    fun setHighlightedItem(highlightedItem: OCFile?) {
        this.highlightedItem = highlightedItem
    }

    fun isCheckedFile(file: OCFile): Boolean = checkedFiles.contains(file)

    fun addCheckedFile(file: OCFile) {
        checkedFiles.add(file)
        highlightedItem = null
    }

    fun removeCheckedFile(file: OCFile) {
        checkedFiles.remove(file)
    }

    fun addToCheckedFiles(files: List<OCFile>?) {
        checkedFiles.addAll(files!!)
    }

    val checkedItems: Set<OCFile>
        get() = checkedFiles

    fun setCheckedItem(files: Set<OCFile>?) {
        checkedFiles.clear()
        checkedFiles.addAll(files!!)
    }

    fun clearCheckedItems() {
        checkedFiles.clear()
    }

    fun bindGalleryRow(
        imageView: ImageView,
        unsupported: GalleryUnsupportedCellBinding,
        file: OCFile,
        galleryRowHolder: GalleryRowHolder,
        placeholderInset: Int
    ) {
        bindGalleryRowListeners(imageView, file, galleryRowHolder)

        if (showsMediaThumbnailOf(imageView, file) && !file.isUpdateThumbnailNeeded) {
            imageView.tag = file.fileId
            unsupported.root.setVisibleIf(false)
            return
        }

        val showsUnsupportedOfFile = unsupported.root.isVisible && imageView.tag == file.fileId
        if (showsUnsupportedOfFile && !file.isUpdateThumbnailNeeded) {
            return
        }

        GalleryImageGenerationJob.cancelPreviousJob(imageView)

        imageView.tag = file.fileId
        ViewCompat.setTransitionName(imageView, NavigationAnimator.sharedElementName(file))

        unsupported.root.setVisibleIf(false)
        setMediaPlaceholder(imageView, file, placeholderInset)

        val job = ioScope.launch(start = CoroutineStart.LAZY) {
            try {
                galleryImageGenerationJob.run(
                    file,
                    imageView,
                    object : GalleryImageGenerationListener {
                        override fun onError() {
                            if (imageView.tag != file.fileId) {
                                return
                            }

                            showUnsupported(unsupported, file)
                        }
                    }
                )
            } finally {
                val currentJob = coroutineContext.job
                GalleryImageGenerationJob.removeActiveJob(imageView, currentJob)
            }
        }

        GalleryImageGenerationJob.storeJob(job, imageView)
        job.start()
    }

    private fun showsMediaThumbnailOf(imageView: ImageView, file: OCFile): Boolean =
        imageView.getTag(R.id.media_thumbnail_file_id) == file.fileId

    private fun setMediaPlaceholder(imageView: ImageView, file: OCFile, iconInset: Int) {
        imageView.scaleType = ImageView.ScaleType.FIT_CENTER
        imageView.setPadding(iconInset, iconInset, iconInset, iconInset)
        imageView.setBackgroundResource(R.color.media_placeholder_background)
        imageView.foreground = null
        imageView.setImageDrawable(if (file.blurHash == null) OCFileUtils.getMediaPlaceholder(file) else null)
        imageView.setTag(R.id.media_thumbnail_file_id, null)
    }

    private fun showUnsupported(unsupported: GalleryUnsupportedCellBinding, file: OCFile) {
        unsupported.icon.setImageDrawable(OCFileUtils.getMediaPlaceholder(file))
        unsupported.fileName.text = file.fileName
        unsupported.root.setVisibleIf(true)
    }

    fun cancelGalleryRow(imageView: ImageView) {
        GalleryImageGenerationJob.cancelPreviousJob(imageView)
    }

    private fun bindGalleryRowListeners(imageView: ImageView, file: OCFile, galleryRowHolder: GalleryRowHolder) {
        imageView.setOnClickListener {
            if (context is AlbumsPickerActivity) {
                listener.onLongItemClicked(
                    file
                )
            } else {
                listener.onItemClicked(file, imageView)
                AlbumItemsFragment.lastMediaItemPosition = galleryRowHolder.absoluteAdapterPosition
            }
        }

        if (!hideItemOptions) {
            imageView.apply {
                isLongClickable = true
                setOnLongClickListener {
                    listener.onLongItemClicked(
                        file
                    )
                }
            }
        }
    }

    @Suppress("MagicNumber", "CyclomaticComplexMethod")
    fun bindViewHolder(
        viewHolder: FileViewHolder,
        file: OCFile,
        currentDirectory: OCFile?,
        thumbnailGenerator: ThumbnailGenerator,
        isGrid: Boolean
    ) {
        // thumbnail
        viewHolder.thumbnail.tag = file.fileId
        if (isGrid) {
            if (file.matchesMimeType(MimeTypeUtil::isImage) || MimeTypeUtil.isVideo(file.mimeType)) {
                viewHolder.thumbnail.scaleType = ImageView.ScaleType.CENTER_CROP
                viewHolder.thumbnail.setPadding(0, 0, 0, 0)
            } else {
                viewHolder.thumbnail.scaleType = ImageView.ScaleType.FIT_CENTER
                val padding = context.resources.getDimensionPixelSize(R.dimen.standard_padding)
                viewHolder.thumbnail.setPadding(padding, padding, padding, padding)
            }
        }

        thumbnailGenerator.setThumbnail(
            file,
            viewHolder.thumbnail,
            ThumbnailArguments(isGrid = isGrid, hideVideoOverlay = false)
        )

        // item layout + click listeners
        bindGridItemLayout(file, viewHolder)

        // unread comments
        bindUnreadComments(file, viewHolder)

        // multiSelect (Checkbox)
        val isFolderPickerActivity = (context is FolderPickerActivity)
        viewHolder.checkbox.setVisibleIf(isMultiSelect && !isFolderPickerActivity)

        // download state
        viewHolder.localFileIndicator.visibility = View.GONE // default first

        // metadata (downloaded, favorite)
        bindGridMetadataViews(file, viewHolder)

        // shares
        val shouldHideShare = (
            (
                hideItemOptions ||
                    (
                        !file.isFolder &&
                            file.isEncrypted
                        ) ||
                    (
                        file.isEncrypted &&
                            !EncryptionUtils.supportsSecureFiledrop(file, user)
                        ) ||
                    (
                        file.isFolder &&
                            (currentDirectory?.isEncrypted ?: false)
                        )
                )
            ) // sharing an encrypted subfolder is not possible
        if (shouldHideShare) {
            viewHolder.shared.visibility = View.GONE
        } else {
            configureSharedIconView(viewHolder, file)
        }

        if (!file.isOfflineOperation && !file.isFolder) {
            viewHolder.thumbnail.makeRounded(context, 4f)
        }
    }

    private fun bindUnreadComments(file: OCFile, gridViewHolder: FileViewHolder) {
        if (file.unreadCommentsCount > 0) {
            gridViewHolder.unreadComments.visibility = View.VISIBLE
            gridViewHolder.unreadComments.setOnClickListener {
                listener
                    .showActivityDetailView(file)
            }
        } else {
            gridViewHolder.unreadComments.visibility = View.GONE
        }
    }

    private fun bindGridItemLayout(file: OCFile, gridViewHolder: FileViewHolder) {
        setItemLayoutBackgroundColor(file, gridViewHolder)
        setCheckBoxImage(file, gridViewHolder)

        gridViewHolder.itemLayout.setOnClickListener { listener.onItemClicked(file) }
    }

    fun bindLongClick(holder: FileViewHolder, file: OCFile) {
        if (hideItemOptions) {
            return
        }

        holder.itemLayout.apply {
            isLongClickable = true
            setOnLongClickListener { listener.onLongItemClicked(file) }
        }
    }

    private fun setItemLayoutBackgroundColor(file: OCFile, gridViewHolder: FileViewHolder) {
        val cornerRadius = context.resources.getDimension(R.dimen.selected_grid_container_radius)

        val isDarkModeActive = (syncFolderProvider?.preferences?.isDarkModeEnabled == true)
        val selectedItemBackgroundColorId: Int = if (isDarkModeActive) {
            R.color.action_mode_background
        } else {
            R.color.selected_item_background
        }

        val itemLayoutBackgroundColorId: Int = if (file.fileId == highlightedItem?.fileId || isCheckedFile(file)) {
            selectedItemBackgroundColorId
        } else {
            R.color.bg_default
        }

        gridViewHolder.itemLayout.run {
            makeRounded(context, cornerRadius)
            setBackgroundColor(ContextCompat.getColor(context, itemLayoutBackgroundColorId))
        }
    }

    private fun setCheckBoxImage(file: OCFile, gridViewHolder: FileViewHolder) {
        if (isCheckedFile(file)) {
            gridViewHolder.checkbox.setImageDrawable(
                viewThemeUtils.platform.tintDrawable(context, R.drawable.ic_checkbox_marked, ColorRole.PRIMARY)
            )
        } else {
            gridViewHolder.checkbox.setImageResource(R.drawable.ic_checkbox_blank_outline)
        }
    }

    private fun bindGridMetadataViews(file: OCFile, gridViewHolder: FileViewHolder) {
        if (showMetadata) {
            showLocalFileIndicator(file, gridViewHolder)
            gridViewHolder.favorite.visibility = if (file.isFavorite) View.VISIBLE else View.GONE
        } else {
            gridViewHolder.localFileIndicator.visibility = View.GONE
            gridViewHolder.favorite.visibility = View.GONE
        }
    }

    private fun isSynchronizing(file: OCFile): Boolean {
        val operationsServiceBinder = transferServiceGetter.operationsServiceBinder
        val fileDownloadHelper = FileDownloadHelper.instance()

        return operationsServiceBinder?.isSynchronizing(user, file) == true ||
            fileDownloadHelper.isDownloading(user, file) ||
            fileUploadHelper.isUploading(file.remotePath, user.accountName)
    }

    private fun OCFile.canCheckFolderDown(): Boolean = mimeType != null &&
        isFolder &&
        !isEncrypted &&
        fileLength != 0L &&
        !etag.isNullOrBlank()

    @Suppress("ComplexCondition")
    private fun showLocalFileIndicator(file: OCFile, holder: FileViewHolder) {
        var isFolderDown = false
        if (file.canCheckFolderDown()) {
            isFolderDown = storageManager.fileDao.areAllFilesHaveMediaPath(file.fileId, user.accountName)
        }

        val isSyncing = isSynchronizing(file)
        val hasConflict = (file.etagInConflict != null)
        val isDown = file.isDown

        val icon = when {
            isSyncing -> R.drawable.ic_synchronizing
            hasConflict -> R.drawable.ic_synchronizing_error
            isDown || isFolderDown -> R.drawable.ic_synced
            else -> null
        }

        holder.localFileIndicator.run {
            if (icon != null && showMetadata) {
                setImageResource(icon)
                visibility = View.VISIBLE
            } else {
                visibility = View.GONE
            }
        }
    }

    private fun configureSharedIconView(gridViewHolder: FileViewHolder, file: OCFile) {
        val result = getShareIconIdAndContentDescriptionId(file)

        gridViewHolder.shared.run {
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

    fun setShowShareAvatar(bool: Boolean) {
        showShareAvatar = bool
    }

    fun cleanup() {
        ioScope.coroutineContext.cancelChildren()

        try {
            GalleryImageGenerationJob.cancelAllActiveJobs()
        } catch (e: Exception) {
            Log_OC.e(TAG, "exception: ", e)
        }

        Log_OC.d(TAG, "background jobs cancelled")
    }

    companion object {
        private val TAG = FileListDelegate::class.java.simpleName
    }
}
