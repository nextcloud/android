/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.utils

import com.owncloud.android.ui.dialog.setupEncryption.EncryptionKeyGenerator
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.util.Base64
import java.util.Date

class TestServerCertificateAuthority {

    private val keyPair = EncryptionKeyGenerator.generateKeyPair()

    val publicKey: String = EncryptionUtils.encodeBytesToBase64String(keyPair.public.encoded)

    fun issue(certificate: String): String {
        val builder = JcaX509v3CertificateBuilder(
            X500Name(ISSUER),
            BigInteger.valueOf(SERIAL),
            Date(NOT_BEFORE_MILLIS),
            Date(NOT_AFTER_MILLIS),
            X500Name(SUBJECT),
            EncryptionUtils.convertPublicKeyFromString(certificate)
        )
        val signer = JcaContentSignerBuilder(SIGNATURE_ALGORITHM).build(keyPair.private)
        val issued = JcaX509CertificateConverter().getCertificate(builder.build(signer))
        val encoded = Base64.getMimeEncoder(PEM_LINE_LENGTH, LINE_SEPARATOR.toByteArray())
            .encodeToString(issued.encoded)

        return "$CERTIFICATE_HEADER\n$encoded\n$CERTIFICATE_FOOTER"
    }

    companion object {
        private const val ISSUER = "CN=server"
        private const val SUBJECT = "CN=user"
        private const val SERIAL = 1L
        private const val SIGNATURE_ALGORITHM = "SHA256withRSA"
        private const val NOT_BEFORE_MILLIS = 1_700_000_000_000L
        private const val NOT_AFTER_MILLIS = 4_100_000_000_000L
        private const val PEM_LINE_LENGTH = 64
        private const val LINE_SEPARATOR = "\n"
        private const val CERTIFICATE_HEADER = "-----BEGIN CERTIFICATE-----"
        private const val CERTIFICATE_FOOTER = "-----END CERTIFICATE-----"
    }
}
