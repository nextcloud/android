/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.e2ee

import android.util.Base64
import com.owncloud.android.datamodel.e2e.v2.decrypted.DecryptedUser
import com.owncloud.android.ui.dialog.setupEncryption.EncryptionKeyGenerator
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers
import org.mockito.MockedStatic
import org.mockito.Mockito
import java.math.BigInteger
import java.security.KeyPair
import java.security.PrivateKey
import java.util.Date

class MetadataSignerCertificateResolverTest {

    private val sut = MetadataSignerCertificateResolver()
    private val serverKeyPair = EncryptionKeyGenerator.generateKeyPair()
    private val aliceKeyPair = EncryptionKeyGenerator.generateKeyPair()
    private val bobKeyPair = EncryptionKeyGenerator.generateKeyPair()
    private lateinit var base64Mock: MockedStatic<Base64>

    @Before
    fun setUp() {
        base64Mock = Mockito.mockStatic(Base64::class.java)
        base64Mock.`when`<ByteArray> {
            Base64.decode(ArgumentMatchers.anyString(), ArgumentMatchers.anyInt())
        }.thenAnswer { invocation ->
            java.util.Base64.getDecoder().decode(invocation.getArgument<String>(0))
        }
    }

    @After
    fun tearDown() {
        base64Mock.close()
    }

    @Test
    fun certificatesSignedByServerKeyAreTrusted() {
        val alice = serverSignedCertificate(ALICE, aliceKeyPair, FIRST_SERIAL)
        val bob = serverSignedCertificate(BOB, bobKeyPair, FIRST_SERIAL)

        val result = sut.resolve(listOf(user(ALICE, alice), user(BOB, bob)), ALICE, alice, serverPublicKey())

        assertEquals(2, result.size)
    }

    @Test
    fun certificateNotSignedByServerKeyIsNotTrusted() {
        val alice = serverSignedCertificate(ALICE, aliceKeyPair, FIRST_SERIAL)
        val carol = certificate(CAROL, CAROL, EncryptionKeyGenerator.generateKeyPair(), FIRST_SERIAL)

        val result = sut.resolve(
            listOf(user(ALICE, alice), user(CAROL, carol)),
            ALICE,
            alice,
            serverPublicKey()
        )

        assertArrayEquals(aliceKeyPair.public.encoded, result.single().publicKey.encoded)
    }

    @Test
    fun nothingIsTrustedWithoutStoredServerPublicKey() {
        val alice = serverSignedCertificate(ALICE, aliceKeyPair, FIRST_SERIAL)

        val result = sut.resolve(listOf(user(ALICE, alice)), ALICE, alice, "")

        assertTrue(result.isEmpty())
    }

    @Test
    fun nothingIsTrustedWhenOwnEntryHasAnotherKey() {
        val storedAlice = serverSignedCertificate(ALICE, aliceKeyPair, FIRST_SERIAL)
        val replacedAlice = serverSignedCertificate(ALICE, bobKeyPair, FIRST_SERIAL)

        val result = sut.resolve(listOf(user(ALICE, replacedAlice)), ALICE, storedAlice, serverPublicKey())

        assertTrue(result.isEmpty())
    }

    @Test
    fun nothingIsTrustedWhenOwnUserIsMissing() {
        val alice = serverSignedCertificate(ALICE, aliceKeyPair, FIRST_SERIAL)
        val bob = serverSignedCertificate(BOB, bobKeyPair, FIRST_SERIAL)

        val result = sut.resolve(listOf(user(BOB, bob)), ALICE, alice, serverPublicKey())

        assertTrue(result.isEmpty())
    }

    @Test
    fun renewedOwnCertificateWithSameKeyIsAccepted() {
        val oldAlice = serverSignedCertificate(ALICE, aliceKeyPair, FIRST_SERIAL)
        val renewedAlice = serverSignedCertificate(ALICE, aliceKeyPair, RENEWED_SERIAL)

        val result = sut.resolve(listOf(user(ALICE, oldAlice)), ALICE, renewedAlice, serverPublicKey())

        assertEquals(1, result.size)
    }

    private fun user(userId: String, certificate: String) = DecryptedUser(userId, certificate, null)

    private fun serverPublicKey(): String {
        val encoded = java.util.Base64.getEncoder().encodeToString(serverKeyPair.public.encoded)

        return "$PUBLIC_KEY_HEADER\n$encoded\n$PUBLIC_KEY_FOOTER"
    }

    private fun serverSignedCertificate(subject: String, keyPair: KeyPair, serial: Long): String =
        certificate(SERVER, subject, keyPair, serial, serverKeyPair.private)

    private fun certificate(
        issuer: String,
        subject: String,
        keyPair: KeyPair,
        serial: Long,
        issuerKey: PrivateKey = keyPair.private
    ): String {
        val builder = JcaX509v3CertificateBuilder(
            X500Name("CN=$issuer"),
            BigInteger.valueOf(serial),
            Date(NOT_BEFORE_MILLIS),
            Date(NOT_AFTER_MILLIS),
            X500Name("CN=$subject"),
            keyPair.public
        )
        val signer = JcaContentSignerBuilder(SIGNATURE_ALGORITHM).build(issuerKey)
        val certificate = JcaX509CertificateConverter().getCertificate(builder.build(signer))
        val encoded = java.util.Base64.getMimeEncoder(PEM_LINE_LENGTH, LINE_SEPARATOR.toByteArray())
            .encodeToString(certificate.encoded)

        return "$CERTIFICATE_HEADER\n$encoded\n$CERTIFICATE_FOOTER\n"
    }

    companion object {
        private const val SERVER = "server"
        private const val ALICE = "alice"
        private const val BOB = "bob"
        private const val CAROL = "carol"
        private const val FIRST_SERIAL = 1L
        private const val RENEWED_SERIAL = 2L
        private const val SIGNATURE_ALGORITHM = "SHA256withRSA"
        private const val NOT_BEFORE_MILLIS = 1_700_000_000_000L
        private const val NOT_AFTER_MILLIS = 4_100_000_000_000L
        private const val PEM_LINE_LENGTH = 64
        private const val LINE_SEPARATOR = "\n"
        private const val CERTIFICATE_HEADER = "-----BEGIN CERTIFICATE-----"
        private const val CERTIFICATE_FOOTER = "-----END CERTIFICATE-----"
        private const val PUBLIC_KEY_HEADER = "-----BEGIN PUBLIC KEY-----"
        private const val PUBLIC_KEY_FOOTER = "-----END PUBLIC KEY-----"
    }
}
