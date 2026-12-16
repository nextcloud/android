/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.e2ee

import android.util.Base64
import com.nextcloud.client.account.User
import com.nextcloud.client.account.UserAccountManager
import com.owncloud.android.datamodel.ArbitraryDataProvider
import com.owncloud.android.ui.dialog.setupEncryption.CertificateValidator
import com.owncloud.android.ui.dialog.setupEncryption.EncryptionKeyGenerator
import com.owncloud.android.utils.EncryptionUtils
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers
import org.mockito.MockedStatic
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.math.BigInteger
import java.security.KeyPair
import java.util.Date

class E2EEKeyInspectorTest {

    private val user: User = mock()
    private val arbitraryDataProvider: ArbitraryDataProvider = mock()
    private val accountManager: UserAccountManager = mock()
    private val keyPair = EncryptionKeyGenerator.generateKeyPair()
    private lateinit var base64Mock: MockedStatic<Base64>
    private lateinit var sut: E2EEKeyInspector

    @Before
    fun setUp() {
        base64Mock = Mockito.mockStatic(Base64::class.java)
        base64Mock.`when`<ByteArray> {
            Base64.decode(ArgumentMatchers.anyString(), ArgumentMatchers.anyInt())
        }.thenAnswer { invocation ->
            java.util.Base64.getDecoder().decode(invocation.getArgument<String>(0))
        }

        whenever(user.accountName).thenReturn(ACCOUNT_NAME)
        whenever(accountManager.user).thenReturn(user)
        sut = E2EEKeyInspector(mock(), mock(), CertificateValidator(), arbitraryDataProvider, accountManager)
    }

    @After
    fun tearDown() {
        base64Mock.close()
    }

    @Test
    fun certificateOfAnotherKeyIsDiscarded() {
        storeKeys(privateKey(keyPair), certificate(EncryptionKeyGenerator.generateKeyPair()))

        sut.discardCertificateNotMatchingPrivateKey()

        verify(arbitraryDataProvider).deleteKeyForAccount(ACCOUNT_NAME, EncryptionUtils.CERTIFICATE)
    }

    @Test
    fun certificateOfStoredKeyIsKept() {
        storeKeys(privateKey(keyPair), certificate(keyPair))

        sut.discardCertificateNotMatchingPrivateKey()

        verify(arbitraryDataProvider, never()).deleteKeyForAccount(any(), any())
    }

    @Test
    fun unreadablePrivateKeyKeepsCertificate() {
        storeKeys(UNREADABLE_PRIVATE_KEY, certificate(keyPair))

        sut.discardCertificateNotMatchingPrivateKey()

        verify(arbitraryDataProvider, never()).deleteKeyForAccount(any(), any())
    }

    private fun storeKeys(privateKey: String, certificate: String) {
        whenever(arbitraryDataProvider.getValue(user, EncryptionUtils.PRIVATE_KEY)).thenReturn(privateKey)
        whenever(arbitraryDataProvider.getValue(user, EncryptionUtils.CERTIFICATE)).thenReturn(certificate)
    }

    private fun privateKey(keyPair: KeyPair): String =
        java.util.Base64.getEncoder().encodeToString(keyPair.private.encoded)

    private fun certificate(keyPair: KeyPair): String {
        val name = X500Name(SUBJECT)
        val builder = JcaX509v3CertificateBuilder(
            name,
            BigInteger.ONE,
            Date(NOT_BEFORE_MILLIS),
            Date(NOT_AFTER_MILLIS),
            name,
            keyPair.public
        )
        val signer = JcaContentSignerBuilder(SIGNATURE_ALGORITHM).build(keyPair.private)
        val certificate = JcaX509CertificateConverter().getCertificate(builder.build(signer))
        val encoded = java.util.Base64.getMimeEncoder(PEM_LINE_LENGTH, LINE_SEPARATOR.toByteArray())
            .encodeToString(certificate.encoded)

        return "$CERTIFICATE_HEADER\n$encoded\n$CERTIFICATE_FOOTER\n"
    }

    companion object {
        private const val ACCOUNT_NAME = "user@example.com"
        private const val SUBJECT = "CN=user"
        private const val UNREADABLE_PRIVATE_KEY = "not-a-key"
        private const val SIGNATURE_ALGORITHM = "SHA256withRSA"
        private const val NOT_BEFORE_MILLIS = 1_700_000_000_000L
        private const val NOT_AFTER_MILLIS = 4_100_000_000_000L
        private const val PEM_LINE_LENGTH = 64
        private const val LINE_SEPARATOR = "\n"
        private const val CERTIFICATE_HEADER = "-----BEGIN CERTIFICATE-----"
        private const val CERTIFICATE_FOOTER = "-----END CERTIFICATE-----"
    }
}
