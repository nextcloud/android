/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.datamodel

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import java.lang.ref.WeakReference

class AsyncThumbnailDrawable(res: Resources, bitmap: Bitmap?, bitmapWorkerTask: ThumbnailGenerationTask) :
    BitmapDrawable(res, bitmap) {
    private val bitmapWorkerTaskReference = WeakReference(bitmapWorkerTask)

    val bitmapWorkerTask: ThumbnailGenerationTask?
        get() = bitmapWorkerTaskReference.get()
}
