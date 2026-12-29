/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2021 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2021 Nextcloud GmbH
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package thirdparties.sufficientlysecure

import android.content.Context
import android.net.Uri
import org.apache.commons.codec.binary.Base64
import java.io.IOException
import java.io.InputStream
import java.net.MalformedURLException
import java.net.URL
import java.net.URLConnection

class CalendarSource
@Throws(MalformedURLException::class)
constructor(
    url: String?,
    uri: Uri?,
    private val username: String?,
    private val password: String?,
    private val context: Context
) {
    private val sourceUrl: URL? = url?.let { URL(it) }
    private val sourceUri: Uri? = if (url == null) requireNotNull(uri) else null

    @get:Throws(IOException::class)
    val connection: URLConnection
        get() {
            val url = checkNotNull(sourceUrl)
            if (username == null) return url.openConnection()

            val credentials = "$username:$password"

            return when (url.protocol.lowercase()) {
                in FTP_PROTOCOLS -> openFtpConnection(url, credentials)
                in HTTP_PROTOCOLS -> openHttpConnection(url, credentials)
                else -> url.openConnection()
            }
        }

    @get:Throws(IOException::class)
    val stream: InputStream
        get() = if (sourceUri != null) {
            checkNotNull(context.contentResolver.openInputStream(sourceUri))
        } else {
            connection.getInputStream()
        }

    override fun toString(): String = (sourceUrl ?: sourceUri).toString()

    private fun openFtpConnection(url: URL, credentials: String): URLConnection {
        val prefix = url.protocol + PROTOCOL_SEPARATOR
        val address = url.toExternalForm().substring(prefix.length)

        return URL("$prefix$credentials@$address").openConnection()
    }

    private fun openHttpConnection(url: URL, credentials: String): URLConnection {
        val encodedCredentials = String(Base64().encode(credentials.toByteArray()))

        return url.openConnection().apply {
            setRequestProperty(AUTHORIZATION_HEADER, BASIC_AUTH_PREFIX + encodedCredentials)
        }
    }

    companion object {
        private const val PROTOCOL_SEPARATOR = "://"
        private const val AUTHORIZATION_HEADER = "Authorization"
        private const val BASIC_AUTH_PREFIX = "Basic "

        private val FTP_PROTOCOLS = setOf("ftp", "ftps")
        private val HTTP_PROTOCOLS = setOf("http", "https")
    }
}
