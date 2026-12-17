/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.operations

import android.accounts.AccountManager
import com.nextcloud.android.lib.resources.users.model.User
import com.owncloud.android.AbstractOnServerIT
import com.owncloud.android.lib.common.accounts.AccountUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GetUserProfileOperationIT : AbstractOnServerIT() {

    @Test
    fun displayNameOfServerUserIsStored() {
        AccountManager.get(targetContext).setUserData(account, AccountUtils.Constants.KEY_DISPLAY_NAME, null)

        val result = GetUserProfileOperation(storageManager).execute(nextcloudClient)

        assertTrue(result.logMessage, result.isSuccess)
        val serverUser = result.resultData as User
        assertEquals(client.userId, serverUser.id)
        assertEquals(
            serverUser.displayName,
            AccountManager.get(targetContext).getUserData(account, AccountUtils.Constants.KEY_DISPLAY_NAME)
        )
    }
}
