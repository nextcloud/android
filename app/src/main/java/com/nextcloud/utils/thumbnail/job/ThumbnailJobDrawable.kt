/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.thumbnail.job

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import java.lang.ref.WeakReference

class ThumbnailJobDrawable(resources: Resources, bitmap: Bitmap?, job: ThumbnailGenerationJob<*>) :
    BitmapDrawable(resources, bitmap) {

    private val jobReference = WeakReference(job)

    val job: ThumbnailGenerationJob<*>?
        get() = jobReference.get()
}
