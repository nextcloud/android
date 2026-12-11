/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2023 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2023 Nextcloud GmbH
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.adapter

import android.annotation.SuppressLint
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView
import com.nextcloud.client.account.User
import com.nextcloud.utils.HumanReadableFormatter
import com.nextcloud.utils.extensions.matchesMimeType
import com.nextcloud.utils.text.DisplayTextFormatter
import com.nextcloud.utils.thumbnail.job.ServerFileThumbnailCreator
import com.nextcloud.utils.thumbnail.job.ThumbnailGenerationJob
import com.nextcloud.utils.thumbnail.job.ThumbnailJobDrawable
import com.owncloud.android.databinding.UploaderListItemLayoutBinding
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.datamodel.AutoUploadFolderObserver
import com.owncloud.android.datamodel.AutoUploadFolderProvider
import com.owncloud.android.datamodel.ThumbnailsCacheManager
import com.owncloud.android.utils.MimeTypeUtil
import com.owncloud.android.utils.theme.ViewThemeUtils

class ReceiveExternalFilesAdapter(
    private val files: List<OCFile>,
    private val context: Context,
    private val user: User,
    private val storageManager: FileDataStorageManager,
    private val viewThemeUtils: ViewThemeUtils,
    private val syncedFolderProvider: AutoUploadFolderProvider,
    private val onItemClickListener: OnItemClickListener
) : RecyclerView.Adapter<ReceiveExternalFilesAdapter.ReceiveExternalViewHolder>() {

    private var filteredFiles: List<OCFile> = files

    interface OnItemClickListener {
        fun selectFile(file: OCFile)
    }

    inner class ReceiveExternalViewHolder(val binding: UploaderListItemLayoutBinding) :
        RecyclerView.ViewHolder(binding.root) {
        init {
            binding.root.setOnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    onItemClickListener.selectFile(filteredFiles[position])
                }
            }
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun filter(query: String) {
        filteredFiles = if (query.isEmpty()) {
            files
        } else {
            files.filter { file ->
                file.fileName.contains(query, ignoreCase = true)
            }
        }
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(viewGroup: ViewGroup, viewType: Int): ReceiveExternalViewHolder {
        val binding = UploaderListItemLayoutBinding
            .inflate(LayoutInflater.from(viewGroup.context), viewGroup, false)
        return ReceiveExternalViewHolder(binding)
    }

    override fun onBindViewHolder(viewHolder: ReceiveExternalViewHolder, position: Int) {
        val file = filteredFiles[position]

        viewHolder.binding.filename.text = file.fileName
        viewHolder.binding.lastMod.text =
            DisplayTextFormatter.formatRelativeTimestamp(context, file.modificationTimestamp)

        if (!file.isFolder) {
            viewHolder.binding.fileSize.text = HumanReadableFormatter.formatBytes(file.fileLength)
        }

        viewHolder.binding.fileSize.visibility = if (file.isFolder) {
            View.GONE
        } else {
            View.VISIBLE
        }
        viewHolder.binding.fileSeparator.visibility = if (file.isFolder) {
            View.GONE
        } else {
            View.VISIBLE
        }

        val thumbnailImageView = viewHolder.binding.thumbnail
        setupThumbnail(thumbnailImageView, file)
    }

    private fun setupThumbnail(thumbnailImageView: ImageView, file: OCFile) {
        thumbnailImageView.tag = file.fileId

        if (file.isFolder) {
            setupThumbnailForFolder(thumbnailImageView, file)
        } else if (file.matchesMimeType(MimeTypeUtil::isImage) && file.remoteId != null) {
            setupThumbnailForImage(thumbnailImageView, file)
        } else {
            setupDefaultThumbnail(thumbnailImageView, file)
        }
    }

    private fun setupThumbnailForFolder(thumbnailImageView: ImageView, file: OCFile) {
        val isAutoUploadFolder = AutoUploadFolderObserver.isAutoUploadFolder(file, user)
        val isDarkModeActive = syncedFolderProvider.preferences.isDarkModeEnabled
        val overlayIconId = file.getFileOverlayIconId(isAutoUploadFolder)
        val icon = MimeTypeUtil.getFolderIcon(isDarkModeActive, overlayIconId, context, viewThemeUtils)
        thumbnailImageView.setImageDrawable(icon)
    }

    @Suppress("NestedBlockDepth")
    private fun setupThumbnailForImage(thumbnailImageView: ImageView, file: OCFile) {
        var thumbnail = ThumbnailsCacheManager.getBitmapFromDiskCache(file.remoteId.toString())
        if (thumbnail != null && !file.isUpdateThumbnailNeeded) {
            thumbnailImageView.setImageBitmap(thumbnail)
        } else {
            // generate new Thumbnail
            if (ThumbnailsCacheManager.cancelPotentialThumbnailWork(file, thumbnailImageView)) {
                val creator = ServerFileThumbnailCreator(context, storageManager, user)
                val job = ThumbnailGenerationJob(context, creator, thumbnailImageView)
                if (thumbnail == null) {
                    thumbnail = if (MimeTypeUtil.isVideo(file.mimeType)) {
                        ThumbnailsCacheManager.mDefaultVideo
                    } else {
                        ThumbnailsCacheManager.mDefaultImg
                    }
                }
                thumbnailImageView.setImageDrawable(ThumbnailJobDrawable(context.resources, thumbnail, job))
                job.execute(file)
            }
        }
    }

    private fun setupDefaultThumbnail(thumbnailImageView: ImageView, file: OCFile) {
        val icon = MimeTypeUtil.getFileTypeIcon(
            file.mimeType,
            file.fileName,
            context,
            viewThemeUtils
        )
        thumbnailImageView.setImageDrawable(icon)
    }

    override fun getItemCount() = filteredFiles.size

    fun getFileNames(): Set<String> = files.map { it.fileName }.toSet()
}
