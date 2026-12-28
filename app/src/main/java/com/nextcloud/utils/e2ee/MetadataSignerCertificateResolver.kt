/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.e2ee

import com.nextcloud.common.UserIdEncoder
import com.nextcloud.utils.extensions.matchesStoredUserId
import com.owncloud.android.datamodel.e2e.v2.decrypted.DecryptedUser
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.ui.dialog.setupEncryption.CertificateValidator
import com.owncloud.android.utils.EncryptionUtils
import java.security.cert.X509Certificate

class MetadataSignerCertificateResolver(
    private val certificateValidator: CertificateValidator = CertificateValidator()
) {
    companion object {
        private const val TAG = "MetadataSignerCertificateResolver"
    }

    fun resolve(
        users: List<DecryptedUser>,
        ownUserId: String,
        ownCertificate: String,
        serverPublicKey: String
    ): List<X509Certificate> {
        if (serverPublicKey.isEmpty()) {
            Log_OC.e(TAG, "no stored server public key, metadata signers cannot be trusted")
            return emptyList()
        }

        val ownUser = users.find { UserIdEncoder.matchesStoredUserId(it.userId, ownUserId) }
        if (ownUser == null || !certificateValidator.haveSamePublicKey(ownUser.certificate, ownCertificate)) {
            Log_OC.e(TAG, "own certificate in metadata does not match the stored certificate")
            return emptyList()
        }

        return users
            .map { it.certificate }
            .filter { certificateValidator.validate(serverPublicKey, it) }
            .map { EncryptionUtils.convertCertFromString(it) }
    }
}
