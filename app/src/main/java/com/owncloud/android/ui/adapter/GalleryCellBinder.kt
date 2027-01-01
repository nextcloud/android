/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.adapter

import android.content.Context
import android.widget.ImageView
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.nextcloud.client.account.User
import com.nextcloud.client.jobs.gallery.GalleryImageGenerationJob
import com.nextcloud.client.jobs.gallery.GalleryImageGenerationListener
import com.nextcloud.utils.OCFileUtils
import com.nextcloud.utils.extensions.setVisibleIf
import com.owncloud.android.R
import com.owncloud.android.databinding.GalleryUnsupportedCellBinding
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.ui.activity.AlbumsPickerActivity
import com.owncloud.android.ui.fragment.albums.AlbumItemsFragment
import com.owncloud.android.ui.interfaces.FileListAdapterListener
import com.owncloud.android.ui.navigation.animator.NavigationAnimator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch

class GalleryCellBinder(
    private val context: Context,
    private val listener: FileListAdapterListener,
    user: User,
    storageManager: FileDataStorageManager
) {
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val galleryImageGenerationJob = GalleryImageGenerationJob(user, storageManager)

    fun bind(
        imageView: ImageView,
        unsupported: GalleryUnsupportedCellBinding,
        file: OCFile,
        galleryRowHolder: GalleryRowHolder,
        placeholderInset: Int
    ) {
        bindListeners(imageView, file, galleryRowHolder)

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

        loadImage(imageView, unsupported, file)
    }

    fun recycle(imageView: ImageView) {
        GalleryImageGenerationJob.cancelPreviousJob(imageView)

        imageView.tag = null
    }

    fun cleanup() {
        ioScope.coroutineContext.cancelChildren()
    }

    private fun loadImage(imageView: ImageView, unsupported: GalleryUnsupportedCellBinding, file: OCFile) {
        val errorListener = object : GalleryImageGenerationListener {
            override fun onError() {
                if (imageView.tag != file.fileId) {
                    return
                }

                showUnsupported(unsupported, file)
            }
        }

        val job = ioScope.launch(start = CoroutineStart.LAZY) {
            galleryImageGenerationJob.run(file, imageView, errorListener)
        }

        GalleryImageGenerationJob.storeJob(job, imageView)
        job.invokeOnCompletion { GalleryImageGenerationJob.removeActiveJob(imageView, job) }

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

    private fun bindListeners(imageView: ImageView, file: OCFile, galleryRowHolder: GalleryRowHolder) {
        imageView.setOnClickListener {
            if (context is AlbumsPickerActivity) {
                listener.onLongItemClicked(file)
                return@setOnClickListener
            }

            listener.onItemClicked(file, imageView)
            AlbumItemsFragment.lastMediaItemPosition = galleryRowHolder.absoluteAdapterPosition
        }

        imageView.setOnLongClickListener { listener.onLongItemClicked(file) }
    }
}
