/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadFileNameTest {

    @Test
    fun `decodes a percent encoded file name`() {
        assertEquals("New sheet.pdf", DownloadFileName.resolve("New%20sheet.pdf", null))
    }

    @Test
    fun `keeps a plus sign`() {
        assertEquals("a+b.pdf", DownloadFileName.resolve("a+b.pdf", null))
    }

    @Test
    fun `keeps a name with a lone percent sign`() {
        assertEquals("100% done.pdf", DownloadFileName.resolve("100% done.pdf", null))
    }

    @Test
    fun `drops directories from the name`() {
        assertEquals("secret.pdf", DownloadFileName.resolve("..%2F..%2Fsecret.pdf", null))
        assertEquals("secret.pdf", DownloadFileName.resolve("""..\..\secret.pdf""", null))
    }

    @Test
    fun `keeps semicolons inside quoted header names`() {
        assertEquals("a;b.pdf", DownloadFileName.resolve(null, """attachment; filename="a;b.pdf""""))
    }

    @Test
    fun `rejects empty and relative directory names`() {
        assertNull(DownloadFileName.resolve("foo/", null))
        assertNull(DownloadFileName.resolve("/", null))
        assertNull(DownloadFileName.resolve(".", null))
        assertNull(DownloadFileName.resolve("..", null))
        assertEquals("fallback.pdf", DownloadFileName.resolve("foo/", """attachment; filename="fallback.pdf""""))
    }

    @Test
    fun `prefers the given name over the header`() {
        assertEquals("a.pdf", DownloadFileName.resolve("a.pdf", "attachment; filename=\"b.pdf\""))
    }

    @Test
    fun `reads the plain name from the header`() {
        assertEquals("b c.pdf", DownloadFileName.resolve(null, "attachment; filename=\"b%20c.pdf\""))
        assertEquals("plain.pdf", DownloadFileName.resolve(null, "attachment; filename=plain.pdf"))
        assertEquals("100% done.pdf", DownloadFileName.resolve(null, "attachment; filename=\"100% done.pdf\""))
    }

    @Test
    fun `prefers the extended name from the header and decodes it once`() {
        val header = "attachment; filename=\"plain.pdf\"; filename*=UTF-8''za%C5%BC%2520.pdf"
        assertEquals("za\u017c%20.pdf", DownloadFileName.resolve(null, header))
    }

    @Test
    fun `falls back to plain header name when extended name is invalid`() {
        val header = "attachment; filename=\"plain.pdf\"; filename*=UTF-8''%ZZ"
        assertEquals("plain.pdf", DownloadFileName.resolve(null, header))
    }

    @Test
    fun `returns null when there is no name`() {
        assertNull(DownloadFileName.resolve(null, null))
        assertNull(DownloadFileName.resolve(null, ""))
        assertNull(DownloadFileName.resolve(" ", "attachment"))
    }
}
