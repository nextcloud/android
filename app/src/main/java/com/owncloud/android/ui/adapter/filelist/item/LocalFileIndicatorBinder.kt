/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.adapter.filelist.item

import android.widget.ImageView
import androidx.annotation.DrawableRes
import com.nextcloud.client.account.User
import com.nextcloud.client.jobs.download.FileDownloadHelper
import com.nextcloud.client.jobs.upload.FileUploadHelper
import com.nextcloud.utils.extensions.setVisibleIf
import com.owncloud.android.R
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.ui.activity.ComponentsGetter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.WeakHashMap

internal class LocalFileIndicatorBinder(
    private val fileUploadHelper: FileUploadHelper,
    private val transferServiceGetter: ComponentsGetter
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lookups = WeakHashMap<ImageView, Job>()

    fun bind(holder: FileViewHolder, file: OCFile, user: User, storageManager: FileDataStorageManager) {
        val indicator = holder.localFileIndicator
        val isSameFileRebound = indicator.tag == file.fileId
        indicator.tag = file.fileId

        if (isSyncingOrDownloading(file, user)) {
            show(holder, R.drawable.ic_synchronizing)
            return
        }

        val localStateIcon = getLocalStateIcon(file)
        if (isSameFileRebound) {
            cancelLookup(indicator)
        } else {
            show(holder, localStateIcon)
        }

        lookups[indicator] = scope.launch {
            val icon = withContext(Dispatchers.IO) { lookUpIcon(file, user, storageManager, localStateIcon) }

            setIcon(holder, icon)
        }
    }

    fun show(holder: FileViewHolder, @DrawableRes icon: Int?) {
        cancelLookup(holder.localFileIndicator)

        setIcon(holder, icon)
    }

    fun hide(holder: FileViewHolder) {
        holder.localFileIndicator.tag = null

        show(holder, null)
    }

    fun cleanup() {
        scope.coroutineContext.cancelChildren()
    }

    private fun cancelLookup(indicator: ImageView) {
        lookups.remove(indicator)?.cancel()
    }

    private fun setIcon(holder: FileViewHolder, @DrawableRes icon: Int?) {
        icon?.let(holder.localFileIndicator::setImageResource)
        holder.localFileIndicator.setVisibleIf(icon != null)

        holder.updateFeaturesVisibility()
    }

    private fun isSyncingOrDownloading(file: OCFile, user: User): Boolean =
        transferServiceGetter.operationsServiceBinder?.isSynchronizing(user, file) == true ||
            FileDownloadHelper.instance().isDownloading(user, file)

    @DrawableRes
    private fun getLocalStateIcon(file: OCFile): Int? = when {
        file.etagInConflict != null -> R.drawable.ic_synchronizing_error
        file.isDown -> R.drawable.ic_synced
        else -> null
    }

    @DrawableRes
    private fun lookUpIcon(
        file: OCFile,
        user: User,
        storageManager: FileDataStorageManager,
        @DrawableRes localStateIcon: Int?
    ): Int? = when {
        fileUploadHelper.isUploading(file.remotePath, user.accountName) -> R.drawable.ic_synchronizing
        localStateIcon != null -> localStateIcon
        isFolderDownloaded(file, user, storageManager) -> R.drawable.ic_synced
        else -> null
    }

    private fun isFolderDownloaded(file: OCFile, user: User, storageManager: FileDataStorageManager): Boolean =
        file.canCheckFolderDown() && storageManager.fileDao.isFolderDownloaded(file.remotePath, user.accountName)

    private fun OCFile.canCheckFolderDown(): Boolean = mimeType != null &&
        isFolder &&
        !isEncrypted &&
        fileLength != 0L &&
        !etag.isNullOrBlank()
}
