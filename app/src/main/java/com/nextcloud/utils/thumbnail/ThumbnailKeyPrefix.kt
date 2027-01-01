/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.thumbnail

import com.nextcloud.utils.view.ScreenMetrics

enum class ThumbnailKeyPrefix(val value: String) {
    /** Cache key prefix `<prefix><remoteId>`; sized from [ScreenMetrics.size]. */
    RESIZED_IMAGE("r"),

    /** Cache key prefix `<prefix><remoteId>`; square, sized from [ScreenMetrics.getThumbnailDimension]. */
    THUMBNAIL("t"),

    /** Memory-only cache key prefix `<prefix><thumbnailKey>` for thumbnails with the video play overlay. */
    VIDEO_OVERLAY("o")
}
