/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.nextcloud.android.sso

import org.apache.commons.httpclient.methods.HeadMethod
import org.junit.Assert.assertEquals
import org.junit.Test

class ResponseTest {

    @Test
    fun `a response without body has an empty body`() {
        // Like a HEAD or 204 No Content response: no response body stream
        val response = Response(HeadMethod("https://cloud.example.com/remote.php/webdav/file.txt"))

        assertEquals(-1, response.body.read())
    }
}
