/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.client.network

import android.content.Context
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.nextcloud.common.PlainClient
import com.nextcloud.operations.GetMethod
import com.owncloud.android.lib.common.OwnCloudClientFactory
import com.owncloud.android.lib.common.network.CertificateCombinedException
import com.owncloud.android.lib.common.network.NetworkUtils
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import org.apache.commons.httpclient.methods.GetMethod as LegacyGetMethod

/**
 * Checks that every HTTP stack of the app negotiates the hybrid post-quantum key exchange X25519MLKEM768.
 *
 * Runs only when the `TEST_TLS_SERVER_URL` instrumentation argument points to a TLS proxy that accepts no other
 * group and echoes the negotiated one in the `X-TLS-Group` response header (see `.github/workflows/pqTlsProxy.conf`).
 */
class ConnectionEncryptionIT {
    private lateinit var context: Context
    private lateinit var baseUri: Uri
    private val statusUrl get() = "$baseUri$STATUS_PATH"

    @Before
    fun setUp() {
        val serverUrl = InstrumentationRegistry.getArguments().getString(TLS_SERVER_URL_ARGUMENT)
        assumeFalse("$TLS_SERVER_URL_ARGUMENT is not set", serverUrl.isNullOrBlank())

        context = InstrumentationRegistry.getInstrumentation().targetContext
        baseUri = Uri.parse(serverUrl)
        trustProxyCertificate()
    }

    @Test
    fun ownCloudClientNegotiatesX25519MLKEM768() = repeat(REQUESTS_PER_CLIENT) {
        val client = OwnCloudClientFactory.createOwnCloudClient(baseUri, context, true)
        val method = LegacyGetMethod(statusUrl)
        try {
            client.executeMethod(method)
            assertNegotiatedGroup(method.getResponseHeader(TLS_GROUP_HEADER)?.value)
        } finally {
            method.releaseConnection()
        }
    }

    @Test
    fun nextcloudClientNegotiatesX25519MLKEM768() = repeat(REQUESTS_PER_CLIENT) {
        val client = OwnCloudClientFactory.createNextcloudClient(baseUri, "", "", context, true)
        assertNegotiatedGroup(executeGet { client.execute(it) })
    }

    @Test
    fun plainClientNegotiatesX25519MLKEM768() = repeat(REQUESTS_PER_CLIENT) {
        val client = PlainClient(context)
        assertNegotiatedGroup(executeGet { client.execute(it) })
    }

    private fun executeGet(execute: (GetMethod) -> Int): String? {
        val method = GetMethod(statusUrl, false)
        return try {
            execute(method)
            method.getResponseHeader(TLS_GROUP_HEADER)
        } finally {
            method.releaseConnection()
        }
    }

    private fun assertNegotiatedGroup(negotiatedGroup: String?) {
        assertEquals(
            "TLS group negotiated with $baseUri (null: handshake refused because $EXPECTED_GROUP was not offered)",
            EXPECTED_GROUP,
            negotiatedGroup
        )
    }

    private fun trustProxyCertificate() {
        val client = OwnCloudClientFactory.createOwnCloudClient(baseUri, context, true)
        val method = LegacyGetMethod(statusUrl)
        val failure = runCatching { client.executeMethod(method) }
            .also { method.releaseConnection() }
            .exceptionOrNull() ?: return

        val untrustedCertificate = generateSequence(failure) { it.cause }
            .filterIsInstance<CertificateCombinedException>()
            .firstOrNull()
            ?: throw AssertionError(
                "TLS handshake with $baseUri failed: the proxy only accepts $EXPECTED_GROUP",
                failure
            )
        NetworkUtils.addCertToKnownServersStore(untrustedCertificate.serverCertificate, context)
    }

    companion object {
        private const val TLS_SERVER_URL_ARGUMENT = "TEST_TLS_SERVER_URL"
        private const val TLS_GROUP_HEADER = "X-TLS-Group"
        private const val EXPECTED_GROUP = "X25519MLKEM768"
        private const val STATUS_PATH = "/status.php"
        private const val REQUESTS_PER_CLIENT = 3
    }
}
