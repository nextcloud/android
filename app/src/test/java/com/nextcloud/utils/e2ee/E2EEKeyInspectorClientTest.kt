/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.utils.e2ee

import com.nextcloud.client.account.User
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.common.NextcloudClient
import com.nextcloud.repository.ClientRepository
import com.owncloud.android.datamodel.ArbitraryDataProvider
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.resources.users.GetCertificateRemoteOperation
import com.owncloud.android.operations.GetCapabilitiesOperation
import com.owncloud.android.ui.dialog.setupEncryption.CertificateValidator
import com.owncloud.android.ui.dialog.setupEncryption.model.DownloadKeyResult
import com.owncloud.android.utils.EncryptionUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mockConstruction
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class E2EEKeyInspectorClientTest {
    private val user: User = mock()
    private val accounts: UserAccountManager = mock { on { this.user } doReturn user }
    private val provider: ArbitraryDataProvider = mock()
    private val clients: ClientRepository = mock()
    private val validator: CertificateValidator = mock()
    private val inspector = E2EEKeyInspector(mock(), mock(), validator, provider, accounts, clients)

    @Test
    fun `capability check returns false without a client`() = runTest {
        assertFalse(inspector.fetchCapabilities())
        verify(clients).getOwncloudClient()
    }

    @Test
    fun `capability operation uses the repository client and propagates its result`() = runTest {
        withContext(Dispatchers.IO) {
            val client: OwnCloudClient = mock()
            whenever(clients.getOwncloudClient()).thenReturn(client)
            for (code in listOf(ResultCode.OK, ResultCode.UNKNOWN_ERROR)) {
                mockConstruction(GetCapabilitiesOperation::class.java) { operation, _ ->
                    whenever(operation.execute(client)).thenReturn(RemoteOperationResult<Any?>(code))
                }.use { operations ->
                    assertEquals(code == ResultCode.OK, inspector.fetchCapabilities())
                    verify(operations.constructed().single()).execute(client)
                }
            }
        }
    }

    @Test
    fun `certificate check returns an error without a client`() = runTest {
        assertTrue(inspector.compareWithServerCertificate("stored") is DownloadKeyResult.UnexpectedError)
        verify(clients).getNextcloudClient()
    }

    @Test
    fun `metadata check returns false without a client`() = runTest {
        assertFalse(inspector.canDecryptFolderMetadata(mock(), mock()))
        verify(clients).getOwncloudClient()
    }

    @Test
    fun `certificate verification still rejects an invalid signature using the repository client`() = runTest {
        withContext(Dispatchers.IO) {
            val client: NextcloudClient = mock()
            whenever(clients.getNextcloudClient()).thenReturn(client)
            whenever(provider.getValue(user, EncryptionUtils.SERVER_PUBLIC_KEY)).thenReturn("server-key")
            val result = RemoteOperationResult<String>(ResultCode.OK).apply { resultData = "certificate" }
            mockConstruction(GetCertificateRemoteOperation::class.java) { operation, _ ->
                whenever(operation.execute(client)).thenReturn(result)
            }.use { operations ->
                assertEquals(
                    DownloadKeyResult.CertificateNotSignedByStoredServerKey,
                    inspector.compareWithServerCertificate("stored")
                )
                verify(operations.constructed().single()).execute(client)
                verify(validator).validate("server-key", "certificate")
            }
        }
    }
}
