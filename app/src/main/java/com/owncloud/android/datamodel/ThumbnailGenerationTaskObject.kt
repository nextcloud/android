/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.datamodel

import com.owncloud.android.lib.resources.files.model.ServerFileInterface
import java.io.File

class ThumbnailGenerationTaskObject private constructor(
    internal val source: ThumbnailSource,
    internal val imageKey: String?
) {
    constructor(file: ServerFileInterface, imageKey: String?) : this(ThumbnailSource.ServerFile(file), imageKey)

    constructor(file: File, imageKey: String?) : this(ThumbnailSource.LocalFile(file), imageKey)
}
