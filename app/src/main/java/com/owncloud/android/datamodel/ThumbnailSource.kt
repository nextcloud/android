/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.datamodel

import com.owncloud.android.lib.resources.files.model.ServerFileInterface
import java.io.File

sealed interface ThumbnailSource {
    fun isFor(file: Any): Boolean

    class ServerFile(val file: ServerFileInterface) : ThumbnailSource {
        override fun isFor(file: Any): Boolean = this.file == file

        override fun toString(): String = file.toString()
    }

    class LocalFile(val file: File) : ThumbnailSource {
        override fun isFor(file: Any): Boolean = this.file == file

        override fun toString(): String = file.toString()
    }
}
