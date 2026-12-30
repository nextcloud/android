/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.android.sso

import android.content.Context
import android.net.Uri
import com.nextcloud.android.sso.aidl.NextcloudRequest
import com.nextcloud.client.account.UserAccountManager
import org.apache.commons.httpclient.methods.EntityEnclosingMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import java.io.ByteArrayOutputStream

class InputStreamBinderBuildMethodTest {

    private val binder = InputStreamBinder(mock<Context>(), mock<UserAccountManager>())
    private val baseUri = mock<Uri> { on { toString() } doReturn BASE_URL }

    @Test
    fun `xml body methods keep name and forward body as xml`() {
        listOf("SEARCH", "REPORT", "PROPPATCH").forEach { name ->
            val request = NextcloudRequest.Builder()
                .setMethod(name)
                .setUrl(DAV_PATH)
                .setRequestBody(XML_BODY)
                .build()

            val method = binder.buildMethod(request, baseUri, null) as EntityEnclosingMethod

            assertEquals(name, method.name)
            assertEquals("text/xml; charset=UTF-8", method.requestEntity.contentType)
            val body = ByteArrayOutputStream().also { method.requestEntity.writeRequest(it) }
            assertEquals(XML_BODY, body.toString(Charsets.UTF_8.name()))
        }
    }

    @Test
    fun `xml body methods without body send no entity`() {
        val request = NextcloudRequest.Builder()
            .setMethod("REPORT")
            .setUrl(DAV_PATH)
            .build()

        val method = binder.buildMethod(request, baseUri, null) as EntityEnclosingMethod

        assertNull(method.requestEntity)
    }

    @Test
    fun `copy sets destination and overwrite headers`() {
        val request = NextcloudRequest.Builder()
            .setMethod("COPY")
            .setUrl(DAV_PATH)
            .setAdditionalParameter(NextcloudRequest.ADDITIONAL_PARAMETER_MOVE_DESTINATION, DESTINATION)
            .setAdditionalParameter(NextcloudRequest.ADDITIONAL_PARAMETER_MOVE_OVERWRITE, "false")
            .build()

        val method = binder.buildMethod(request, baseUri, null)

        assertEquals("COPY", method.name)
        assertEquals(DESTINATION, method.getRequestHeader("Destination").value)
        assertEquals("F", method.getRequestHeader("Overwrite").value)
    }

    @Test(expected = UnsupportedOperationException::class)
    fun `unknown method is rejected`() {
        val request = NextcloudRequest.Builder()
            .setMethod("LOCK")
            .setUrl(DAV_PATH)
            .build()

        binder.buildMethod(request, baseUri, null)
    }

    @Test
    fun `request url is built from base uri and path`() {
        val request = NextcloudRequest.Builder()
            .setMethod("SEARCH")
            .setUrl(DAV_PATH)
            .build()

        val method = binder.buildMethod(request, baseUri, null)

        assertTrue(method.uri.toString().endsWith(DAV_PATH))
    }

    private companion object {
        const val BASE_URL = "https://cloud.example.com"
        const val DAV_PATH = "/remote.php/dav/files/user/Photos"
        const val DESTINATION = "/remote.php/dav/photos/user/albums/Holiday/photo.jpg"
        const val XML_BODY = "<?xml version=\"1.0\"?><d:searchrequest xmlns:d=\"DAV:\"/>"
    }
}
