/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.e2ee

import java.io.UnsupportedEncodingException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Matches a user ID stored in E2EE folder metadata against the current user's ID.
 *
 * Metadata written by other clients stores the plain user ID (for example
 * `Firstname Lastname`), while older Android versions stored the URL-encoded
 * form (`Firstname%20Lastname`) because [com.owncloud.android.lib.common.OwnCloudClient.getUserId]
 * returns the encoded ID. Both forms must be recognised, otherwise users whose
 * ID contains a space (or another character that gets encoded) cannot open
 * their encrypted folders.
 */
object E2EEUserIdMatcher {

    fun matches(storedUserId: String, userId: String): Boolean =
        storedUserId == userId || decode(storedUserId) == userId || storedUserId == decode(userId)

    private fun decode(value: String): String = try {
        URLDecoder.decode(value, StandardCharsets.UTF_8.name())
    } catch (e: UnsupportedEncodingException) {
        value
    } catch (e: IllegalArgumentException) {
        value
    }
}
