/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.extensions

import com.nextcloud.common.UserIdEncoder

/**
 * Whether a user ID stored in E2EE folder metadata belongs to [userId].
 *
 * Metadata written by other clients stores the plain user ID (for example
 * `Firstname Lastname`), while older Android versions stored the encoded form
 * (`Firstname%20Lastname`). Both forms must be recognised, otherwise users
 * whose ID contains a space (or another character that gets encoded) cannot
 * open their encrypted folders. The stored ID is compared against the plain
 * and encoded forms instead of being decoded, so distinct IDs that only
 * differ by a character decoding would fold (for example `a+b` and `a b`)
 * never match each other.
 */
fun UserIdEncoder.matchesStoredUserId(storedUserId: String, userId: String): Boolean =
    storedUserId == userId || storedUserId == encode(userId)
