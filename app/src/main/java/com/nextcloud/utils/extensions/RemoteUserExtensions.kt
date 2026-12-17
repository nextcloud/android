/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.extensions

import com.nextcloud.android.lib.resources.users.model.User
import kotlinx.serialization.json.Json

fun User.toJson(): String = Json.encodeToString(this)

fun String.toRemoteUserOrNull(): User? = try {
    Json.decodeFromString<User>(this)
} catch (_: IllegalArgumentException) {
    null
}
