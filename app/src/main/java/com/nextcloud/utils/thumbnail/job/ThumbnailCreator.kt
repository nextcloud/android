/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.thumbnail.job

import android.graphics.Bitmap

interface ThumbnailCreator<T : Any> {
    fun create(file: T, px: Int): Bitmap?

    fun mimeType(file: T): String?

    fun tagId(file: T): String

    fun cancel() = Unit
}
