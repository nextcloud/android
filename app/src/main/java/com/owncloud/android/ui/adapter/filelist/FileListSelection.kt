/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.adapter.filelist

import com.owncloud.android.datamodel.OCFile

class FileListSelection {
    private val checkedFiles = HashSet<OCFile>()
    private var highlightedFile: OCFile? = null

    var isMultiSelect = false

    val checkedItems: Set<OCFile>
        get() = checkedFiles.toSet()

    fun isChecked(file: OCFile): Boolean = file in checkedFiles

    fun isHighlighted(file: OCFile): Boolean = file.fileId == highlightedFile?.fileId

    fun highlight(file: OCFile) {
        highlightedFile = file
    }

    fun check(file: OCFile) {
        checkedFiles.add(file)
        highlightedFile = null
    }

    fun uncheck(file: OCFile) {
        checkedFiles.remove(file)
    }

    fun checkAll(files: Collection<OCFile>) {
        checkedFiles.addAll(files)
    }

    fun replaceWith(files: Set<OCFile>) {
        checkedFiles.clear()
        checkedFiles.addAll(files)
    }

    fun clear() {
        checkedFiles.clear()
    }
}
