/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.ui.activity.drawer.quota

import com.nextcloud.android.lib.resources.users.UserMockRepository
import com.nextcloud.android.lib.resources.users.model.UserQuota
import com.nextcloud.client.account.User
import com.nextcloud.client.account.UserAccountManager
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class UserQuotaFetcherTest {

    private lateinit var user: User
    private lateinit var userAccountManager: UserAccountManager
    private lateinit var repository: UserMockRepository

    @Before
    fun setUp() {
        user = mock()
        userAccountManager = mock()
        whenever(userAccountManager.user).thenReturn(user)
        repository = UserMockRepository()
    }

    @Test
    fun `quota of the current user is returned`() = runTest {
        val quota = UserQuota(used = USED, total = TOTAL, quota = TOTAL)
        repository.user = UserMockRepository.DEFAULT_USER.copy(quota = quota)

        assertEquals(quota, UserQuotaFetcher(userAccountManager) { repository }.fetch())
    }

    @Test
    fun `no quota is returned for the anonymous user`() = runTest {
        whenever(user.isAnonymous).thenReturn(true)

        assertNull(UserQuotaFetcher(userAccountManager) { repository }.fetch())
    }

    @Test
    fun `no quota is returned without a repository`() = runTest {
        assertNull(UserQuotaFetcher(userAccountManager) { null }.fetch())
    }

    @Test
    fun `no quota is returned when the request fails`() = runTest {
        repository.failWith = ResultCode.UNAUTHORIZED

        assertNull(UserQuotaFetcher(userAccountManager) { repository }.fetch())
    }

    companion object {
        private const val USED = 512L
        private const val TOTAL = 1024L
    }
}
