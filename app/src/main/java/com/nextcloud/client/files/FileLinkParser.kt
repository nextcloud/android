/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2020 Chris Narkiewicz <hello@ezaquarii.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.nextcloud.client.files

import android.net.Uri
import com.nextcloud.android.common.core.utils.AccountNameUtils
import com.nextcloud.client.account.User
import com.nextcloud.client.account.UserAccountManager

class FileLinkParser(private val userAccountManager: UserAccountManager) {

    companion object {
        val FILE_LINK_PATTERN = Regex("""(.*?)/f/([0-9]+)""")
        const val BASE_URL_GROUP_INDEX = 1
        const val FILE_ID_GROUP_INDEX = 2
    }

    fun parse(uri: Uri): FileLink? {
        val link = uri.buildUpon().clearQuery().fragment(null).build().toString()
        val match = FILE_LINK_PATTERN.matchEntire(link) ?: return null
        val baseServerUrl = match.groupValues[BASE_URL_GROUP_INDEX]

        return FileLink(users = getMatchingUsers(baseServerUrl), fileId = match.groupValues[FILE_ID_GROUP_INDEX])
    }

    private fun getMatchingUsers(serverBaseUrl: String): List<User> =
        userAccountManager.allUsers.filter { AccountNameUtils.isSameServer(it.server.uri.toString(), serverBaseUrl) }
}
