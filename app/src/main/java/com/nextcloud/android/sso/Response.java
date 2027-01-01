/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2019 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2019 Nextcloud GmbH
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.nextcloud.android.sso;

import com.google.gson.Gson;

import org.apache.commons.httpclient.Header;
import org.apache.commons.httpclient.HttpMethodBase;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import androidx.annotation.NonNull;

public class Response {
    private final InputStream body;
    private final Header[] headers;
    private final HttpMethodBase method;

    public Response() {
        method = null;
        headers = new Header[0];
        body = emptyStream();
    }

    public Response(HttpMethodBase methodBase) throws IOException {
        this.method = methodBase;
        final InputStream responseStream = methodBase.getResponseBodyAsStream();
        this.body = responseStream != null ? responseStream : emptyStream();
        final Header[] responseHeaders = methodBase.getResponseHeaders();
        this.headers = responseHeaders != null ? responseHeaders : new Header[0];
    }

    private static InputStream emptyStream() {
        return new ByteArrayInputStream(new byte[0]);
    }

    public String getPlainHeadersString() {
        List<PlainHeader> arrayList = new ArrayList<>(headers.length);

        for (Header header : headers) {
            arrayList.add(new PlainHeader(header.getName(), header.getValue()));
        }

        Gson gson = new Gson();
        return gson.toJson(arrayList);
    }

    @NonNull
    public InputStream getBody() {
        return this.body;
    }

    public HttpMethodBase getMethod() {
        return method;
    }
}
