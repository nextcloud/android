/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.android.sso

import org.apache.commons.httpclient.HttpMethodBase
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.ByteArrayInputStream
import java.io.SequenceInputStream

class ResponseTest {

    @Test
    fun defaultResponseBodyReturnsEofImmediately() {
        val response = Response()

        assertEquals(-1, response.body.read())
        assertEquals("[]", response.plainHeadersString)
    }

    @Test
    fun methodResponseWithNullBodyReturnsEofAndWorksWithSequenceInputStream() {
        val method: HttpMethodBase = mock()
        whenever(method.responseBodyAsStream).thenReturn(null)
        whenever(method.responseHeaders).thenReturn(null)

        val response = Response(method)
        val prefix = byteArrayOf(1, 2, 3)
        val combined = SequenceInputStream(ByteArrayInputStream(prefix), response.body)

        assertArrayEquals(prefix, combined.readAllBytes())
        assertEquals("[]", response.plainHeadersString)
    }
}
