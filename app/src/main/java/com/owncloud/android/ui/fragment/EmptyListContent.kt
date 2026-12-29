/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.fragment

import android.os.Parcelable
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

interface EmptyListContent : Parcelable {
    @get:StringRes
    val headline: Int

    @get:StringRes
    val message: Int

    @get:DrawableRes
    val icon: Int?

    val tintIcon: Boolean
}
