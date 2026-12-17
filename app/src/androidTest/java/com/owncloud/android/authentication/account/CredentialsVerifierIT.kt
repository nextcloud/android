/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.authentication.account

import com.owncloud.android.AbstractOnServerIT
import com.owncloud.android.lib.common.OwnCloudCredentialsFactory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CredentialsVerifierIT : AbstractOnServerIT() {

    @Test
    fun validCredentialsReturnLoggedInUser() = runBlocking {
        val result = CredentialsVerifier(targetContext).verify(client.baseUri.toString(), client.credentials)

        assertTrue(result.logMessage, result.isSuccess)
        assertEquals(client.userId, result.resultData.id)
    }

    @Test
    fun invalidCredentialsAreRejected() = runBlocking {
        val credentials = OwnCloudCredentialsFactory.newBasicCredentials(INVALID_LOGIN, INVALID_LOGIN)

        val result = CredentialsVerifier(targetContext).verify(client.baseUri.toString(), credentials)

        assertFalse(result.isSuccess)
    }

    companion object {
        private const val INVALID_LOGIN = "invalid"
    }
}
