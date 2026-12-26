/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2024 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.extensions

import com.nextcloud.utils.e2ee.E2EEUserIdMatcher
import com.owncloud.android.datamodel.e2e.v2.decrypted.DecryptedUser

fun List<DecryptedUser?>.findMetadataKeyByUserId(userId: String): String? {
    var result: String? = null

    for (decryptedUser in this) {
        if (decryptedUser != null && E2EEUserIdMatcher.matches(decryptedUser.userId, userId)) {
            result = decryptedUser.decryptedMetadataKey
        }
    }

    return result
}
