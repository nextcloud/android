/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2024 TSI-mc <surinder.kumar@t-systems.com>
 * SPDX-FileCopyrightText: 2018 Tobias Kaminsky
 * SPDX-FileCopyrightText: 2018 Nextcloud GmbH
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.adapter

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import androidx.annotation.PluralsRes
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.nextcloud.android.common.ui.theme.utils.ColorRole
import com.nextcloud.client.account.User
import com.nextcloud.client.preferences.AppPreferences
import com.nextcloud.utils.AppConstants
import com.nextcloud.utils.HumanReadableFormatter
import com.nextcloud.utils.extensions.createRoundedOutline
import com.nextcloud.utils.extensions.getSmallThumbnail
import com.nextcloud.utils.extensions.matchesMimeType
import com.nextcloud.utils.extensions.setVisibleIf
import com.nextcloud.utils.text.DisplayTextFormatter
import com.nextcloud.utils.thumbnail.VideoOverlayGenerator
import com.nextcloud.utils.thumbnail.job.ServerFileThumbnailCreator
import com.nextcloud.utils.thumbnail.job.ThumbnailGenerationJob
import com.nextcloud.utils.thumbnail.job.ThumbnailJobDrawable
import com.owncloud.android.R
import com.owncloud.android.databinding.ListFooterBinding
import com.owncloud.android.databinding.TrashbinItemBinding
import com.owncloud.android.datamodel.AutoUploadFolderProvider
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.datamodel.ThumbnailsCacheManager
import com.owncloud.android.lib.resources.trashbin.model.TrashbinFile
import com.owncloud.android.ui.interfaces.TrashbinActivityInterface
import com.owncloud.android.utils.BitmapUtils
import com.owncloud.android.utils.FileSortOrder
import com.owncloud.android.utils.MimeType
import com.owncloud.android.utils.MimeTypeUtil
import com.owncloud.android.utils.theme.ViewThemeUtils

class TrashbinListAdapter(
    private val trashbinActivityInterface: TrashbinActivityInterface,
    private val storageManager: FileDataStorageManager,
    private val preferences: AppPreferences,
    private val syncedFolderProvider: AutoUploadFolderProvider,
    private val context: Context,
    private val user: User,
    private val viewThemeUtils: ViewThemeUtils
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var files: MutableList<TrashbinFile> = mutableListOf()
    private val checkedFiles = HashSet<TrashbinFile>()
    private val thumbnailScope = ThumbnailGenerationJob.newScope()

    val checkedItems: Set<TrashbinFile>
        get() = checkedFiles

    val filesCount: Int
        get() = files.size

    var isMultiSelect = false
        private set

    @SuppressLint("NotifyDataSetChanged")
    fun setTrashbinFiles(trashbinFiles: List<TrashbinFile>, clear: Boolean) {
        if (clear) {
            files.clear()
        }

        files.addAll(trashbinFiles)
        files = preferences
            .getSortOrderByType(FileSortOrder.Type.trashBinView, FileSortOrder.SORT_NEW_TO_OLD)
            .sortTrashbinFiles(files)

        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = files.size + 1

    override fun getItemViewType(position: Int): Int = if (position == files.size) TRASHBIN_FOOTER else TRASHBIN_ITEM

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        if (viewType != TRASHBIN_ITEM) {
            return TrashbinFooterViewHolder(ListFooterBinding.inflate(inflater, parent, false))
        }

        val binding = TrashbinItemBinding.inflate(inflater, parent, false)
        val cornerRadius = context.resources.getDimension(R.dimen.selected_grid_container_radius)
        binding.ListItemLayout.outlineProvider = createRoundedOutline(context, cornerRadius)
        binding.ListItemLayout.clipToOutline = true

        return TrashbinFileViewHolder(binding)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is TrashbinFileViewHolder -> bindFile(holder.binding, files[position])
            is TrashbinFooterViewHolder -> holder.binding.footerText.text = footerText()
        }
    }

    private fun bindFile(binding: TrashbinItemBinding, file: TrashbinFile) {
        binding.thumbnail.tag = file.remoteId
        setThumbnail(file, binding.thumbnail)

        binding.Filename.text = file.fileName
        binding.fileSize.text = HumanReadableFormatter.formatBytes(file.fileLength)
        binding.originalLocation.text = originalFolderPath(file)
        binding.deletionTimestamp.text = DisplayTextFormatter.formatRelativeTimestamp(
            context,
            file.deletionTimestamp * AppConstants.MILLIS_PER_SECOND
        )

        bindSelection(binding, isCheckedFile(file))
        bindClickListeners(binding, file)
    }

    private fun originalFolderPath(file: TrashbinFile): String {
        val location = file.originalLocation.orEmpty()

        return OCFile.ROOT_PATH + location.substring(0, location.lastIndexOf(OCFile.PATH_SEPARATOR) + 1)
    }

    private fun bindSelection(binding: TrashbinItemBinding, isChecked: Boolean) {
        if (isChecked) {
            binding.customCheckbox.setImageDrawable(
                viewThemeUtils.platform.tintDrawable(context, R.drawable.ic_checkbox_marked, ColorRole.PRIMARY)
            )
        } else {
            binding.customCheckbox.setImageResource(R.drawable.ic_checkbox_blank_outline)
        }

        binding.customCheckbox.setVisibleIf(isMultiSelect)
        binding.restore.setVisibleIf(!isMultiSelect)
        binding.overflowMenu.setVisibleIf(!isMultiSelect)

        val backgroundColorId = when {
            !isChecked -> R.color.bg_default
            syncedFolderProvider.preferences.isDarkModeEnabled -> R.color.action_mode_background
            else -> R.color.selected_item_background
        }
        binding.ListItemLayout.setBackgroundColor(ContextCompat.getColor(context, backgroundColorId))
    }

    private fun bindClickListeners(binding: TrashbinItemBinding, file: TrashbinFile) {
        binding.ListItemLayout.setOnClickListener { trashbinActivityInterface.onItemClicked(file) }
        binding.ListItemLayout.setOnLongClickListener { trashbinActivityInterface.onLongItemClicked(file) }
        binding.overflowMenu.setOnClickListener { trashbinActivityInterface.onOverflowIconClicked(file, it) }
        binding.restore.setOnClickListener { trashbinActivityInterface.onRestoreIconClicked(file) }
    }

    private fun setThumbnail(file: TrashbinFile, thumbnailView: ImageView) {
        ThumbnailsCacheManager.getBitmapWorkerTask(thumbnailView)?.cancel()
        thumbnailView.background = null

        if (file.isFolder) {
            thumbnailView.setImageDrawable(MimeTypeUtil.getDefaultFolderIcon(context, viewThemeUtils))
            return
        }

        val isVideo = MimeTypeUtil.isVideo(file.mimeType)
        if (!isVideo && !file.matchesMimeType(MimeTypeUtil::isImage)) {
            thumbnailView.setImageDrawable(fileTypeIcon(file))
            return
        }

        val thumbnail = file.getSmallThumbnail()
        if (thumbnail == null) {
            generateThumbnail(file, thumbnailView)
        } else {
            thumbnailView.setImageBitmap(
                if (isVideo) VideoOverlayGenerator.addOverlay(thumbnail, context) else thumbnail
            )
        }

        if (MimeType.PNG.equals(file.mimeType, ignoreCase = true)) {
            thumbnailView.setBackgroundColor(ContextCompat.getColor(context, R.color.bg_default))
        }
    }

    private fun fileTypeIcon(file: TrashbinFile): Drawable? =
        MimeTypeUtil.getFileTypeIcon(file.mimeType, file.fileName, context, viewThemeUtils)

    private fun generateThumbnail(file: TrashbinFile, thumbnailView: ImageView) {
        val iconSize = context.resources.getDimensionPixelSize(R.dimen.file_icon_size)
        val placeholder = fileTypeIcon(file)?.let { BitmapUtils.drawableToBitmap(it, iconSize, iconSize) }
        val creator = ServerFileThumbnailCreator(context, storageManager, user)
        val job = ThumbnailGenerationJob(context, creator, thumbnailView)
        thumbnailView.setImageDrawable(ThumbnailJobDrawable(context.resources, placeholder, job))

        job.execute(file, thumbnailScope)
    }

    private fun footerText(): String {
        val foldersCount = files.count { it.isFolder }
        val visibleFilesCount = files.count { !it.isFolder && !it.isHidden }

        return listOfNotNull(
            quantityText(R.plurals.file_list__footer__file, visibleFilesCount),
            quantityText(R.plurals.file_list__footer__folder, foldersCount)
        ).joinToString()
    }

    private fun quantityText(@PluralsRes pluralsId: Int, count: Int): String? =
        if (count > 0) context.resources.getQuantityString(pluralsId, count, count) else null

    @SuppressLint("NotifyDataSetChanged")
    fun removeFile(file: TrashbinFile) {
        if (files.remove(file)) {
            notifyDataSetChanged()
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun removeAllFiles() {
        files.clear()

        notifyDataSetChanged()
    }

    fun notifyItemChanged(file: TrashbinFile) {
        notifyItemChanged(getItemPosition(file))
    }

    fun getItemPosition(file: TrashbinFile): Int = files.indexOf(file)

    fun cancelAllPendingTasks() {
        ThumbnailGenerationJob.cancelAll(thumbnailScope)
    }

    @SuppressLint("NotifyDataSetChanged")
    fun setSortOrder(sortOrder: FileSortOrder) {
        preferences.setSortOrder(FileSortOrder.Type.trashBinView, sortOrder)
        files = sortOrder.sortTrashbinFiles(files)

        notifyDataSetChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    fun setMultiSelect(isEnabled: Boolean) {
        isMultiSelect = isEnabled

        notifyDataSetChanged()
    }

    fun isCheckedFile(file: TrashbinFile): Boolean = file in checkedFiles

    fun addCheckedFile(file: TrashbinFile) {
        checkedFiles.add(file)
    }

    fun removeCheckedFile(file: TrashbinFile) {
        checkedFiles.remove(file)
    }

    fun addToCheckedFiles(files: List<TrashbinFile>) {
        checkedFiles.addAll(files)
    }

    fun setCheckedItem(files: Set<TrashbinFile>) {
        checkedFiles.clear()

        checkedFiles.addAll(files)
    }

    fun clearCheckedItems() {
        checkedFiles.clear()
    }

    fun addAllFilesToCheckedFiles() {
        addToCheckedFiles(files)
    }

    class TrashbinFileViewHolder(val binding: TrashbinItemBinding) : RecyclerView.ViewHolder(binding.root)

    class TrashbinFooterViewHolder(val binding: ListFooterBinding) : RecyclerView.ViewHolder(binding.root)

    companion object {
        private const val TRASHBIN_ITEM = 100
        private const val TRASHBIN_FOOTER = 101
    }
}
