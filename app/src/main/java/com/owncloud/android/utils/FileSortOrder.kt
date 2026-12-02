/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2022 Álvaro Brey <alvaro@alvarobrey.com>
 * SPDX-FileCopyrightText: 2017 Sven R. Kunze <srkunze@mail.de>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.utils

import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.resources.files.model.ServerFileInterface
import com.owncloud.android.lib.resources.trashbin.model.TrashbinFile
import com.owncloud.android.utils.sort.AlphanumericComparator
import java.io.File

enum class FileSortOrder(val id: String, val type: SortType, val isAscending: Boolean) {
    SORT_A_TO_Z("sort_a_to_z", SortType.ALPHABET, true),
    SORT_Z_TO_A("sort_z_to_a", SortType.ALPHABET, false),
    SORT_OLD_TO_NEW("sort_old_to_new", SortType.DATE, true),
    SORT_NEW_TO_OLD("sort_new_to_old", SortType.DATE, false),
    SORT_SMALL_TO_BIG("sort_small_to_big", SortType.SIZE, true),
    SORT_BIG_TO_SMALL("sort_big_to_small", SortType.SIZE, false);

    @Suppress("EnumNaming", "EnumEntryName") // already saved in user preferences -.-'
    enum class Type {
        trashBinView,

        @Suppress("ktlint:standard:enum-entry-name-case")
        localFileListView,

        favoritesListView
    }

    enum class SortType {
        SIZE,
        ALPHABET,
        DATE
    }

    fun sortCloudFiles(
        files: MutableList<OCFile>,
        foldersBeforeFiles: Boolean,
        favoritesFirst: Boolean
    ): MutableList<OCFile> {
        val comparator = compareByDescending<OCFile> { favoritesFirst && it.isFavorite }
            .thenByDescending { foldersBeforeFiles && it.isFolder }
            .then(byType(serverFileNameComparator(), { it.fileLength }, { it.modificationTimestamp }))
        files.sortWith(comparator)

        return files
    }

    fun sortTrashbinFiles(files: MutableList<TrashbinFile>): List<TrashbinFile> {
        val comparator = compareByDescending<TrashbinFile> { it.isFolder }
            .then(byType(serverFileNameComparator(), { it.fileLength }, { it.deletionTimestamp }))
        files.sortWith(comparator)

        return files
    }

    fun sortLocalFiles(files: MutableList<File>): List<File> {
        val sizes = if (type == SortType.SIZE) files.associateWith(::localFileSize) else emptyMap()
        val byName = Comparator<File> { o1, o2 -> AlphanumericComparator.compare(o1.name, o2.name) }
        val comparator = compareByDescending<File> { it.isDirectory }
            .then(byType(byName, { sizes.getValue(it) }, { it.lastModified() }))
        files.sortWith(comparator)

        return files
    }

    private fun <T> byType(byName: Comparator<T>, size: (T) -> Long, timestamp: (T) -> Long): Comparator<T> {
        val byType = when (type) {
            SortType.ALPHABET -> byName
            SortType.SIZE -> compareBy(size)
            SortType.DATE -> compareBy(timestamp)
        }
        val directed = if (isAscending) byType else byType.reversed()

        return directed.then(byName)
    }

    private fun <T : ServerFileInterface> serverFileNameComparator(): Comparator<T> =
        Comparator { o1, o2 -> AlphanumericComparator.compare(o1, o2) }

    private fun localFileSize(file: File): Long =
        if (file.isDirectory) FileStorageUtils.getFolderSize(file) else file.length()

    companion object {
        @JvmStatic
        fun fromId(id: String?, fallback: FileSortOrder): FileSortOrder =
            entries.firstOrNull { it.id == id } ?: fallback

        @JvmStatic
        fun sortCloudFilesByFavourite(files: MutableList<OCFile>): MutableList<OCFile> {
            files.sortByDescending { it.isFavorite }

            return files
        }
    }
}
