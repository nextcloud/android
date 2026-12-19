/*
 *
 * Nextcloud Android client application
 *
 * @author Tobias Kaminsky
 * @author TSI-mc
 * Copyright (C) 2022 Tobias Kaminsky
 * Copyright (C) 2022 Nextcloud GmbH
 * Copyright (C) 2023 TSI-mc
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */

package com.owncloud.android.ui.adapter

import android.annotation.SuppressLint
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.VisibleForTesting
import androidx.recyclerview.widget.RecyclerView
import com.afollestad.sectionedrecyclerview.SectionedRecyclerViewAdapter
import com.afollestad.sectionedrecyclerview.SectionedViewHolder
import com.nextcloud.client.account.User
import com.nextcloud.utils.date.DateFormatPattern
import com.nextcloud.utils.extensions.toGalleryItems
import com.nextcloud.utils.text.DisplayTextFormatter
import com.nextcloud.utils.thumbnail.ThumbnailGenerator
import com.owncloud.android.R
import com.owncloud.android.databinding.GalleryHeaderBinding
import com.owncloud.android.databinding.GalleryRowBinding
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.GalleryItems
import com.owncloud.android.datamodel.GalleryRow
import com.owncloud.android.datamodel.GalleryRowLayout
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.ui.activity.ComponentsGetter
import com.owncloud.android.ui.adapter.filelist.CommonFileListAdapterInterface
import com.owncloud.android.ui.adapter.filelist.item.FileListDelegate
import com.owncloud.android.ui.fragment.FileListScope
import com.owncloud.android.ui.interfaces.FileListAdapterListener
import com.owncloud.android.utils.FileSortOrder
import com.owncloud.android.utils.theme.ViewThemeUtils
import me.zhanghai.android.fastscroll.PopupTextProvider

class GalleryAdapter(
    val context: Context,
    user: User,
    listener: FileListAdapterListener,
    transferServiceGetter: ComponentsGetter,
    private val viewThemeUtils: ViewThemeUtils,
    var columns: Int,
    private val defaultThumbnailSize: Int,
    private val thumbnailGenerator: ThumbnailGenerator
) : SectionedRecyclerViewAdapter<SectionedViewHolder>(),
    CommonFileListAdapterInterface,
    PopupTextProvider {

    companion object {
        private const val TAG = "GalleryAdapter"
    }

    // fileId -> (section, row)
    private val filePositionMap = mutableMapOf<Long, Pair<Int, Int>>()

    // (section, row) -> unique stable ID for that row
    private val rowIdMap = mutableMapOf<Pair<Int, Int>, Long>()

    private var cachedAllFiles: List<OCFile>? = null
    private var cachedFilesCount: Int = 0

    private var _files: List<GalleryItems> = mutableListOf()
    var files: List<GalleryItems>
        get() = _files
        private set(value) {
            _files = value
            invalidateCaches()
        }

    private val fileListDelegate: FileListDelegate
    private var storageManager: FileDataStorageManager = transferServiceGetter.storageManager

    init {
        fileListDelegate = FileListDelegate(
            transferServiceGetter.fileUploaderHelper,
            context,
            listener,
            user,
            storageManager,
            false,
            transferServiceGetter,
            showMetadata = false,
            showShareAvatar = false,
            viewThemeUtils
        )
    }

    private fun invalidateCaches() {
        Log_OC.d(TAG, "invalidating caches")
        cachedAllFiles = null
        updateFilesCount()
        rebuildFilePositionMap()
    }

    private fun updateFilesCount() {
        cachedFilesCount = files.sumOf { it.rows.sumOf { it.files.size } }
    }

    private fun rebuildFilePositionMap() {
        filePositionMap.clear()
        rowIdMap.clear()

        files.forEachIndexed { sectionIndex, galleryItem ->
            galleryItem.rows.forEachIndexed { rowIndex, row ->
                val position = sectionIndex to rowIndex

                // since row can contain files two to five use first files id as adapter id
                row.files.firstOrNull()?.fileId?.let { firstFileId ->
                    rowIdMap[position] = firstFileId
                }

                // map all row files
                row.files.forEach { file ->
                    filePositionMap[file.fileId] = position
                }
            }
        }
    }

    override fun getItemId(section: Int, position: Int): Long = rowIdMap[section to position] ?: -1L

    override fun getHeaderId(section: Int): Long = files.getOrNull(section)?.date ?: RecyclerView.NO_ID

    override fun getItemCount(section: Int): Int = files.getOrNull(section)?.rows?.size ?: 0

    override fun getSectionCount(): Int = files.size

    override fun getFilesCount(): Int = cachedFilesCount

    override fun getItemPosition(file: OCFile): Int {
        val (section, row) = filePositionMap[file.fileId] ?: return -1
        return getAbsolutePosition(section, row)
    }

    override fun selectAll(value: Boolean) {
        if (value) {
            addAllFilesToCheckedFiles()
        } else {
            clearCheckedItems()
        }
    }

    override fun showFooters(): Boolean = false

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SectionedViewHolder =
        if (viewType == VIEW_TYPE_HEADER) {
            GalleryHeaderViewHolder(
                GalleryHeaderBinding.inflate(
                    LayoutInflater.from(parent.context),
                    parent,
                    false
                )
            )
        } else {
            GalleryRowHolder(
                GalleryRowBinding.inflate(LayoutInflater.from(parent.context), parent, false),
                fileListDelegate,
                this,
                viewThemeUtils
            )
        }

    override fun onViewRecycled(holder: SectionedViewHolder) {
        super.onViewRecycled(holder)
        (holder as? GalleryRowHolder)?.recycle()
    }

    override fun onBindViewHolder(
        holder: SectionedViewHolder?,
        section: Int,
        relativePosition: Int,
        absolutePosition: Int
    ) {
        if (holder is GalleryRowHolder) {
            val row = files.getOrNull(section)?.rows?.getOrNull(relativePosition)
            row?.let { holder.bind(it) }
        }
    }

    override fun getPopupText(p0: View, position: Int): CharSequence = DisplayTextFormatter.formatDate(
        files[getRelativePosition(position).section()].date,
        DateFormatPattern.FullMonthWithYear,
        context
    )

    override fun onBindHeaderViewHolder(holder: SectionedViewHolder?, section: Int, expanded: Boolean) {
        if (holder != null) {
            val headerViewHolder = holder as GalleryHeaderViewHolder
            val galleryItem = files[section]

            headerViewHolder.binding.month.text = DisplayTextFormatter.formatDate(
                galleryItem.date,
                DateFormatPattern.FullMonth,
                context
            )
            headerViewHolder.binding.year.text = DisplayTextFormatter.formatDate(
                galleryItem.date,
                DateFormatPattern.Year,
                context
            )
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun updateList(items: List<GalleryItems>) {
        val previous = files
        files = items

        if (!hasSameSectionLayout(previous, items)) {
            notifyDataSetChanged()
            return
        }

        items.forEachIndexed { section, galleryItems ->
            galleryItems.rows.forEachIndexed { row, galleryRow ->
                if (!galleryRow.contentEquals(previous[section].rows[row])) {
                    notifyItemChanged(getAbsolutePosition(section, row))
                }
            }
        }
    }

    private fun hasSameSectionLayout(previous: List<GalleryItems>, current: List<GalleryItems>): Boolean {
        if (previous.size != current.size) {
            return false
        }

        return previous.indices.all { section ->
            previous[section].date == current[section].date &&
                previous[section].rows.size == current[section].rows.size
        }
    }

    private fun GalleryRow.contentEquals(other: GalleryRow): Boolean {
        if (cellSizes != other.cellSizes || files.size != other.files.size) {
            return false
        }

        return files.indices.all { index ->
            val file = files[index]
            val otherFile = other.files[index]

            file.fileId == otherFile.fileId &&
                file.etag == otherFile.etag &&
                file.isFavorite == otherFile.isFavorite &&
                file.isUpdateThumbnailNeeded == otherFile.isUpdateThumbnailNeeded
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun clear() {
        files = emptyList()
        notifyDataSetChanged()
    }

    fun isEmpty(): Boolean = files.isEmpty()

    fun getItem(position: Int): OCFile? {
        val itemCoordinates = getRelativePosition(position)

        return files
            .getOrNull(itemCoordinates.section())
            ?.rows
            ?.getOrNull(itemCoordinates.relativePos())
            ?.files
            ?.getOrNull(0)
    }

    override fun isMultiSelect(): Boolean = fileListDelegate.isMultiSelect

    override fun cancelAllPendingTasks() {
        thumbnailGenerator.fileThumbnailGenerator.cancelPendingTasks()
    }

    override fun addCheckedFile(file: OCFile) {
        fileListDelegate.addCheckedFile(file)
    }

    override fun isCheckedFile(file: OCFile): Boolean = fileListDelegate.isCheckedFile(file)

    override fun getCheckedItems(): Set<OCFile> = fileListDelegate.checkedItems

    override fun removeCheckedFile(file: OCFile) {
        fileListDelegate.removeCheckedFile(file)
    }

    override fun notifyItemChanged(file: OCFile) {
        val position = getItemPosition(file)
        if (position >= 0) {
            notifyItemChanged(position)
        }
    }

    /**
     * Enables or disables multi-select mode in the gallery.
     *
     * When multi-select mode is enabled:
     * - Checkboxes are shown for all items.
     * - Users can select multiple files.
     *
     * When multi-select mode is disabled:
     * - Checkboxes are hidden.
     * - Selected files remain visually unselected.
     *
     * Note:
     * - This function is only called when the user explicitly enters or exits multi-select mode.
     *   It is **not** called for individual file selection or deselection.
     * - The entire adapter is refreshed using [notifyDataSetChanged] to properly show or hide
     *   checkboxes across all rows, as individual item updates are not sufficient in this case.
     *
     * @param isMultiSelect true to enable multi-select mode, false to disable it.
     */
    @SuppressLint("NotifyDataSetChanged")
    override fun setMultiSelect(isMultiSelect: Boolean) {
        fileListDelegate.isMultiSelect = isMultiSelect
        notifyDataSetChanged()
    }

    private fun getAllFiles(): List<OCFile> = cachedAllFiles ?: files.flatMap { galleryItem ->
        galleryItem.rows.flatMap { row -> row.files }
    }.also { cachedAllFiles = it }

    private fun addAllFilesToCheckedFiles() {
        val allFiles = getAllFiles()
        fileListDelegate.addToCheckedFiles(allFiles)
    }

    override fun clearCheckedItems() {
        fileListDelegate.clearCheckedItems()
    }

    @VisibleForTesting
    fun addFiles(items: List<GalleryItems>) {
        files = items
    }

    fun changeColumn(newColumn: Int) {
        columns = newColumn
    }

    fun rowLayout(): GalleryRowLayout = GalleryRowLayout(
        columns,
        context.resources.displayMetrics.widthPixels,
        context.resources.getDimensionPixelSize(R.dimen.gallery_cell_spacing),
        defaultThumbnailSize
    )

    @SuppressLint("NotifyDataSetChanged")
    fun showAlbumItems(albumItems: List<OCFile>) {
        files = albumItems.toGalleryItems(rowLayout())
        notifyDataSetChanged()
    }

    fun setCheckedItem(files: Set<OCFile>?) {
        fileListDelegate.setCheckedItem(files)
    }

    fun markAsFavorite(remotePath: String, favorite: Boolean) {
        val allFiles = getAllFiles()
        allFiles.firstOrNull { it.remotePath == remotePath }?.also { file ->
            file.isFavorite = favorite
            files = allFiles.toGalleryItems(rowLayout())
            notifyItemChanged(file)
        }
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        setLayoutManager(null)
        cleanup()
    }

    override fun onBindFooterViewHolder(holder: SectionedViewHolder?, section: Int) = Unit

    override fun swapDirectory(
        user: User,
        directory: OCFile,
        storageManager: FileDataStorageManager,
        scope: FileListScope,
        mLimitToMimeType: String,
        onSwapped: () -> Unit
    ) = Unit

    override fun setHighlightedItem(file: OCFile) = Unit

    override fun setSortOrder(mFile: OCFile?, sortOrder: FileSortOrder) = Unit

    fun cleanup() {
        fileListDelegate.cleanup()
    }
}
