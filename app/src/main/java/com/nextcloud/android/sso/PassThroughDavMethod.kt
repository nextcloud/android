/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.android.sso

import org.apache.commons.httpclient.HttpConnection
import org.apache.commons.httpclient.HttpState
import org.apache.commons.httpclient.HttpStatus
import org.apache.jackrabbit.webdav.client.methods.DavMethodBase

/**
 * WebDAV method with an arbitrary name whose request body is supplied by the SSO client
 * and whose multistatus response is forwarded unparsed.
 */
class PassThroughDavMethod(private val methodName: String, uri: String) : DavMethodBase(uri) {

    override fun getName(): String = methodName

    override fun isSuccess(statusCode: Int): Boolean = statusCode == HttpStatus.SC_MULTI_STATUS

    // DavMethodBase would consume a 207 body; it has to stay readable for the client app.
    override fun processResponseBody(httpState: HttpState?, httpConnection: HttpConnection?) = Unit
}
