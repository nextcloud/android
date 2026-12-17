/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.extensions

import com.nextcloud.android.lib.resources.users.model.User
import com.nextcloud.android.lib.resources.users.model.UserQuota
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteUserExtensionsTest {

    @Test
    fun `user survives a json round trip`() {
        val user = User(
            id = "user1",
            enabled = true,
            displayName = "User One",
            email = "user1@example.com",
            phone = "+49 123 456",
            address = "Address 123, Berlin",
            website = "https://nextcloud.com",
            twitter = "nextclouders",
            quota = UserQuota(used = USED, total = TOTAL, quota = UserQuota.SPACE_UNLIMITED),
            groups = listOf("admin", "users")
        )

        assertEquals(user, user.toJson().toRemoteUserOrNull())
    }

    @Test
    fun `invalid json returns null`() {
        assertNull("not a user".toRemoteUserOrNull())
    }

    @Test
    fun `json without id returns null`() {
        assertNull("""{"email":"user1@example.com"}""".toRemoteUserOrNull())
    }

    companion object {
        private const val USED = 512L
        private const val TOTAL = 1024L
    }
}
