/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.utils

import java.net.URLDecoder

object DownloadFileName {
    private const val ENCODING = "UTF-8"
    private val EXTENDED_REGEX = Regex("""(?:^|;\s*)filename\*\s*=\s*[^']*''([^;]+)""", RegexOption.IGNORE_CASE)
    private val PLAIN_REGEX = Regex("""(?:^|;\s*)filename\s*=\s*(?:"([^"]+)"|([^;]+))""", RegexOption.IGNORE_CASE)

    fun resolve(filename: String?, contentDisposition: String?): String? =
        sanitize(filename?.takeIf { it.isNotBlank() }?.let { decode(it) ?: it })
            ?: sanitize(fromContentDisposition(contentDisposition))

    private fun fromContentDisposition(disposition: String?): String? {
        if (disposition.isNullOrBlank()) return null
        return find(EXTENDED_REGEX, disposition)?.let(::decode)
            ?: find(PLAIN_REGEX, disposition)?.let { decode(it) ?: it }
    }

    private fun find(regex: Regex, input: String): String? {
        val match = regex.find(input) ?: return null
        return match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.trim()
    }

    private fun sanitize(name: String?): String? {
        val baseName = name?.substringAfterLast('/')?.substringAfterLast('\\')?.trim()
        return baseName?.takeIf { it.isNotEmpty() && it != "." && it != ".." }
    }

    // URLDecoder reads "+" as a space, which is wrong for file names
    private fun decode(value: String): String? =
        runCatching { URLDecoder.decode(value.replace("+", "%2B"), ENCODING) }.getOrNull()
}
