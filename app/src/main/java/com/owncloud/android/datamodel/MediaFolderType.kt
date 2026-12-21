/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2017 Andy Scherzinger <info@andy-scherzinger.de>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.datamodel

import android.net.Uri
import android.provider.MediaStore

enum class MediaFolderType(@JvmField val id: Int) {
    CUSTOM(0),
    IMAGE(1),
    VIDEO(2);

    val contentUris: List<Uri>
        get() = when (this) {
            CUSTOM -> emptyList()
            IMAGE -> listOf(MediaStore.Images.Media.INTERNAL_CONTENT_URI, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            VIDEO -> listOf(MediaStore.Video.Media.INTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
        }

    companion object {
        @JvmStatic
        fun getById(id: Int): MediaFolderType {
            return requireNotNull(entries.firstOrNull { it.id == id }) { "unknown media folder type id: $id" }
        }
    }
}
