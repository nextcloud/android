/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Daniele Verducci <daniele.verducci@nextcloud.com>
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.utils

import com.owncloud.android.lib.common.utils.Log_OC
import org.conscrypt.Conscrypt
import java.security.NoSuchAlgorithmException
import java.security.Security
import javax.net.ssl.SSLContext

object ConscryptInstaller {
    private const val TAG = "ConscryptInstaller"
    private const val HIGHEST_SECURITY_PROVIDER_POSITION = 1

    @JvmStatic
    fun insertConscrypt() {
        if (!Conscrypt.isAvailable()) {
            Log_OC.e(TAG, "Conscrypt is not available: using Android's cypher protocols")
            return
        }

        Security.insertProviderAt(Conscrypt.newProvider(), HIGHEST_SECURITY_PROVIDER_POSITION)

        try {
            val version = Conscrypt.version()
            Log_OC.i(TAG, "Using Conscrypt/${version.major()}.${version.minor()}.${version.patch()} for TLS")
            val engine = SSLContext.getDefault().createSSLEngine()
            Log_OC.i(TAG, "Enabled protocols: ${engine.enabledProtocols.contentToString()}")
            Log_OC.i(TAG, "Enabled ciphers: ${engine.enabledCipherSuites.contentToString()}")
        } catch (e: NoSuchAlgorithmException) {
            Log_OC.e(TAG, e.message)
        }
    }
}
