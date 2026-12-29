/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2024 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.extensions

import android.os.Parcel

fun Parcel.readIntBoolean(): Boolean = readInt() == 1

fun Parcel.writeIntBoolean(value: Boolean) = writeInt(if (value) 1 else 0)

inline fun <reified T : Enum<T>> Parcel.readEnum(fallback: T): T = try {
    enumValueOf<T>(readString().orEmpty())
} catch (_: IllegalArgumentException) {
    fallback
}
