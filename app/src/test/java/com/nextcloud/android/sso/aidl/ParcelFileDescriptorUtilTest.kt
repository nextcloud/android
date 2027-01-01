/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.android.sso.aidl

import org.apache.commons.httpclient.HttpMethodBase
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.SequenceInputStream

class ParcelFileDescriptorUtilTest {

    @Test
    fun transferThreadCopiesStreamAndReleasesConnection() {
        val payload = "hello".toByteArray()
        val input = SequenceInputStream(ByteArrayInputStream(payload), ByteArrayInputStream(ByteArray(0)))
        val output = ByteArrayOutputStream()
        val listener: IThreadListener = mock()
        val method: HttpMethodBase = mock()

        val thread = ParcelFileDescriptorUtil.TransferThread(input, output, listener, method)
        thread.run()

        assertArrayEquals(payload, output.toByteArray())
        verify(listener).onThreadFinished(thread)
        verify(method).releaseConnection()
    }

    @Test
    fun transferThreadReleasesConnectionWhenInputThrowsRuntimeException() {
        val failingInput = object : InputStream() {
            override fun read(): Int = throw IllegalStateException("boom")
        }
        val output = ByteArrayOutputStream()
        val listener: IThreadListener = mock()
        val method: HttpMethodBase = mock()

        val thread = ParcelFileDescriptorUtil.TransferThread(failingInput, output, listener, method)
        try {
            thread.run()
        } catch (_: IllegalStateException) {
            // Expected from failing stream
        }

        verify(listener).onThreadFinished(thread)
        verify(method).releaseConnection()
    }

    @Test
    fun transferThreadReleasesConnectionOnIoException() {
        val failingInput = object : InputStream() {
            override fun read(): Int = throw IOException("broken pipe")
        }
        val output = ByteArrayOutputStream()
        val listener: IThreadListener = mock()
        val method: HttpMethodBase = mock()

        val thread = ParcelFileDescriptorUtil.TransferThread(failingInput, output, listener, method)
        thread.run()

        verify(listener).onThreadFinished(thread)
        verify(method).releaseConnection()
    }
}
