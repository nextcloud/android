/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.client.account

import android.accounts.Account
import android.accounts.AccountManager
import androidx.test.platform.app.InstrumentationRegistry
import com.owncloud.android.AbstractOnServerIT
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.OwnCloudAccount
import com.owncloud.android.lib.common.OwnCloudClientManagerFactory
import com.owncloud.android.lib.common.accounts.AccountUtils.Constants.KEY_USER_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UserAccountManagerImplTest : AbstractOnServerIT() {

    private lateinit var accountManager: AccountManager

    @Before
    fun setUp() {
        accountManager = AccountManager.get(targetContext)
    }

    @Test
    fun updateOneAccount() {
        val appPreferences = createAppPreferences()
        val sut = UserAccountManagerImpl(targetContext, accountManager)
        assertEquals(1, sut.accounts.size)
        assertFalse(appPreferences.isUserIdMigrated)

        val account = sut.accounts[0]
        OwnCloudClientManagerFactory.getDefaultSingleton()
            .getNextcloudClientFor(OwnCloudAccount(account, targetContext), targetContext)

        accountManager.setUserData(account, KEY_USER_ID, null)
        assertNull(accountManager.getUserData(account, KEY_USER_ID))

        assertTrue(sut.migrateUserId())

        val userId = InstrumentationRegistry.getArguments().getString(TEST_SERVER_USERNAME)
        assertEquals(userId, accountManager.getUserData(account, KEY_USER_ID))
    }

    @Test
    fun checkName() {
        val sut = UserAccountManagerImpl(targetContext, accountManager)
        val accounts = listOf(
            Account(OWNER_ACCOUNT_NAME, ACCOUNT_TYPE),
            Account(OWNER_ACCOUNT_NAME, ACCOUNT_TYPE),
            Account(LOWERCASE_OWNER_ACCOUNT_NAME, ACCOUNT_TYPE)
        )
        val file = OCFile(FILE_PATH)

        file.ownerId = OWNER_ID
        accounts.forEach { assertTrue(sut.accountOwnsFile(file, it)) }

        file.ownerId = LOWERCASE_OWNER_ID
        accounts.forEach { assertTrue(sut.accountOwnsFile(file, it)) }
    }

    companion object {
        private const val TEST_SERVER_USERNAME = "TEST_SERVER_USERNAME"
        private const val ACCOUNT_TYPE = "nextcloud"
        private const val OWNER_ACCOUNT_NAME = "John@nextcloud.local"
        private const val LOWERCASE_OWNER_ACCOUNT_NAME = "john@nextcloud.local"
        private const val OWNER_ID = "John"
        private const val LOWERCASE_OWNER_ID = "john"
        private const val FILE_PATH = "/test1.pdf"
    }
}
