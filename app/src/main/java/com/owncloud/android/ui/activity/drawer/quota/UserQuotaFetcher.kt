/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.activity.drawer.quota

import com.nextcloud.android.lib.resources.users.UserRepository
import com.nextcloud.android.lib.resources.users.model.UserQuota
import com.nextcloud.client.account.UserAccountManager

class UserQuotaFetcher(
    private val userAccountManager: UserAccountManager,
    private val userRepository: suspend () -> UserRepository?
) {

    suspend fun fetch(): UserQuota? {
        if (userAccountManager.user.isAnonymous) return null
        val repository = userRepository() ?: return null
        val result = repository.getCurrentUser()
        return if (result.isSuccess) result.resultData?.quota else null
    }
}
