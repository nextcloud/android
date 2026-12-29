/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.utils

import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.resources.files.model.ServerFileInterface
import com.owncloud.android.lib.resources.trashbin.model.TrashbinFile
import com.owncloud.android.utils.sort.AlphanumericComparator
import java.io.File

enum class FileSortOrder(val id: String) {
    SORT_A_TO_Z("sort_a_to_z"),
    SORT_Z_TO_A("sort_z_to_a"),
    SORT_OLD_TO_NEW("sort_old_to_new"),
    SORT_NEW_TO_OLD("sort_new_to_old"),
    SORT_SMALL_TO_BIG("sort_small_to_big"),
    SORT_BIG_TO_SMALL("sort_big_to_small");

    @Suppress("EnumNaming", "EnumEntryName")
    enum class Type {
        trashBinView,

        @Suppress("ktlint:standard:enum-entry-name-case")
        localFileListView,

        favoritesListView
    }

    fun sortCloudFiles(files: List<OCFile>, foldersBeforeFiles: Boolean, favoritesFirst: Boolean): MutableList<OCFile> {
        val comparator = compareByDescending<OCFile> { favoritesFirst && it.isFavorite }
            .thenByDescending { foldersBeforeFiles && it.isFolder }
            .then(comparator(serverFileNameComparator(), { it.fileLength }, { it.modificationTimestamp }))

        return files.toMutableList().apply { sortWith(comparator) }
    }

    fun sortTrashbinFiles(files: List<TrashbinFile>): MutableList<TrashbinFile> {
        val comparator = compareByDescending<TrashbinFile> { it.isFolder }
            .then(comparator(serverFileNameComparator(), { it.fileLength }, { it.deletionTimestamp }))

        return files.toMutableList().apply { sortWith(comparator) }
    }

    fun sortLocalFiles(files: List<File>): List<File> {
        val sizes by lazy { files.associateWith(::localFileSize) }
        val byName = Comparator<File> { o1, o2 -> AlphanumericComparator.compare(o1.name, o2.name) }
        val comparator = compareByDescending<File> { it.isDirectory }
            .then(comparator(byName, { sizes.getValue(it) }, { it.lastModified() }))

        return files.sortedWith(comparator)
    }

    fun <T> comparator(byName: Comparator<T>, size: (T) -> Long, date: (T) -> Long): Comparator<T> {
        val byOrder = when (this) {
            SORT_A_TO_Z -> byName
            SORT_Z_TO_A -> byName.reversed()
            SORT_OLD_TO_NEW -> compareBy(date)
            SORT_NEW_TO_OLD -> compareByDescending(date)
            SORT_SMALL_TO_BIG -> compareBy(size)
            SORT_BIG_TO_SMALL -> compareByDescending(size)
        }

        return byOrder.then(byName)
    }

    private fun <T : ServerFileInterface> serverFileNameComparator(): Comparator<T> =
        Comparator { o1, o2 -> AlphanumericComparator.compare(o1, o2) }

    private fun localFileSize(file: File): Long =
        if (file.isDirectory) FileStorageUtils.getFolderSize(file) else file.length()

    companion object {
        @JvmStatic
        fun fromId(id: String?, fallback: FileSortOrder): FileSortOrder =
            entries.firstOrNull { it.id == id } ?: fallback

        fun sortCloudFilesByFavourite(files: MutableList<OCFile>): MutableList<OCFile> {
            files.sortByDescending { it.isFavorite }

            return files
        }
    }
}
