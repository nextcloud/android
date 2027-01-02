/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.extensions

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileExtensionsTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `only a grown file has content beyond its former length`() {
        val file = temporaryFolder.newFile().apply { writeText("first part") }
        val length = file.length()

        assertFalse(file.hasContentBeyond(length))

        file.appendText("second part")

        assertTrue(file.hasContentBeyond(length))
    }
}
