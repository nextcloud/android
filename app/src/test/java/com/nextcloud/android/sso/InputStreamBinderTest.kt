/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.android.sso

import android.content.Context
import android.content.pm.PackageManager
import com.nextcloud.android.sso.aidl.NextcloudRequest
import com.nextcloud.client.account.UserAccountManager
import org.junit.Assert.assertFalse
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class InputStreamBinderTest {

    @Test
    fun isValidReturnsFalseWhenPackagesForUidIsNull() {
        val context: Context = mock()
        val packageManager: PackageManager = mock()
        val accountManager: UserAccountManager = mock()
        val request: NextcloudRequest = mock()

        whenever(context.packageManager).thenReturn(packageManager)
        whenever(packageManager.getPackagesForUid(any())).thenReturn(null)

        val binder = InputStreamBinder(context, accountManager)

        assertFalse(binder.isValid(request))
    }
}
