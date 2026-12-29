/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils

import com.owncloud.android.ui.dialog.setupEncryption.EncryptionKeyGenerator
import com.owncloud.android.utils.EncryptionUtilsV2
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Date

class CmsSignatureVerifierIT {

    private val encryptionUtilsV2 = EncryptionUtilsV2()
    private val sut = CmsSignatureVerifier()

    @Test
    fun signatureFromDifferentKeyWithSameIssuerAndSerialIsRejected() {
        val storedCertificate = certificate(EncryptionKeyGenerator.generateKeyPair(), SERIAL)
        val otherKeyPair = EncryptionKeyGenerator.generateKeyPair()
        val otherCertificate = certificate(otherKeyPair, SERIAL)

        val signature = encryptionUtilsV2.getMessageSignature(otherCertificate, otherKeyPair.private, MESSAGE)

        assertFalse(verify(signature, storedCertificate))
    }

    @Test
    fun signatureFromRenewedCertificateWithSameKeyIsAccepted() {
        val keyPair = EncryptionKeyGenerator.generateKeyPair()
        val oldCertificate = certificate(keyPair, SERIAL)
        val renewedCertificate = certificate(keyPair, RENEWED_SERIAL)

        val signature = encryptionUtilsV2.getMessageSignature(renewedCertificate, keyPair.private, MESSAGE)

        assertTrue(verify(signature, oldCertificate))
    }

    private fun verify(signature: String, trustedCertificate: X509Certificate): Boolean {
        val signedData = encryptionUtilsV2.getSignedData(signature, MESSAGE)
        val message = ByteArrayOutputStream().also { signedData.signedContent.write(it) }.toByteArray()

        return sut.verifySignedData(signedData.toASN1Structure().encoded, message, arrayOf(toPem(trustedCertificate)))
    }

    private fun certificate(keyPair: KeyPair, serial: Long): X509Certificate {
        val issuer = X500Name(ISSUER)
        val builder = JcaX509v3CertificateBuilder(
            issuer,
            BigInteger.valueOf(serial),
            Date(NOT_BEFORE_MILLIS),
            Date(NOT_AFTER_MILLIS),
            issuer,
            keyPair.public
        )
        val signer = JcaContentSignerBuilder(SIGNATURE_ALGORITHM).build(keyPair.private)

        return JcaX509CertificateConverter().getCertificate(builder.build(signer))
    }

    private fun toPem(certificate: X509Certificate): String {
        val encoded = Base64.getMimeEncoder(PEM_LINE_LENGTH, LINE_SEPARATOR.toByteArray())
            .encodeToString(certificate.encoded)

        return "$CERTIFICATE_HEADER\n$encoded\n$CERTIFICATE_FOOTER\n"
    }

    companion object {
        private const val MESSAGE = "{\"metadata\":\"test\"}"
        private const val ISSUER = "CN=user"
        private const val SERIAL = 1L
        private const val RENEWED_SERIAL = 2L
        private const val SIGNATURE_ALGORITHM = "SHA256withRSA"
        private const val NOT_BEFORE_MILLIS = 1_700_000_000_000L
        private const val NOT_AFTER_MILLIS = 4_100_000_000_000L
        private const val PEM_LINE_LENGTH = 64
        private const val LINE_SEPARATOR = "\n"
        private const val CERTIFICATE_HEADER = "-----BEGIN CERTIFICATE-----"
        private const val CERTIFICATE_FOOTER = "-----END CERTIFICATE-----"
    }
}
