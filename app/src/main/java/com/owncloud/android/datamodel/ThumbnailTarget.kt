/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.datamodel

import com.owncloud.android.lib.resources.files.model.ServerFileInterface
import java.io.File

class ThumbnailTarget private constructor(internal val source: ThumbnailSource, internal val cacheKey: String?) {
    constructor(file: ServerFileInterface, cacheKey: String?) : this(ThumbnailSource.ServerFile(file), cacheKey)

    constructor(file: File, cacheKey: String?) : this(ThumbnailSource.LocalFile(file), cacheKey)
}
