/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.client.preferences

import com.nextcloud.client.jobs.LogEntry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.util.Date
import java.util.Locale

class LogEntryJsonConverterTest {

    private lateinit var originalLocale: Locale

    @Before
    fun setUp() {
        originalLocale = Locale.getDefault()
    }

    @After
    fun tearDown() {
        Locale.setDefault(originalLocale)
    }

    @Test
    fun `round trips entries across locale changes using ISO-8601 UTC`() {
        val started = Date.from(Instant.parse("2026-12-21T00:12:20.123Z"))
        val finished = Date.from(Instant.parse("2026-12-21T00:12:25.456Z"))
        val entries = listOf(
            LogEntry(started = started, finished = null, result = null, workerClass = "FileUploadWorker"),
            LogEntry(started = null, finished = finished, result = "Success", workerClass = "FileUploadWorker")
        )

        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val encoded = LogEntryJsonConverter.encode(entries)
        assertTrue(encoded.contains("2026-12-21T00:12:20.123Z"))

        Locale.setDefault(Locale.US)
        val decoded = LogEntryJsonConverter.decode(encoded)
        assertEquals(entries, decoded)
    }

    @Test
    fun `decodes legacy 24-hour and 12-hour Gson date formats`() {
        val json = """
            [
              {"started":"Dec 21, 2026 00:12:20","workerClass":"FileUploadWorker"},
              {"finished":"Dec 21, 2026 12:12:20 AM","result":"Success","workerClass":"FileUploadWorker"},
              {"finished":"Dec 21, 2026, 12:12:20\u202FAM","result":"Success","workerClass":"FileUploadWorker"}
            ]
        """.trimIndent()

        val decoded = LogEntryJsonConverter.decode(json)

        assertEquals(3, decoded.size)
        assertEquals(decoded[0].started, decoded[1].finished)
        assertEquals(decoded[1].finished, decoded[2].finished)
        assertNull(decoded[0].finished)
    }

    @Test
    fun `skips unreadable entries while keeping valid entries`() {
        val json = """
            [
              {"started":"not-a-date","workerClass":"BrokenWorker"},
              {"started":"2026-12-21T00:12:20Z","workerClass":"HealthyWorker"}
            ]
        """.trimIndent()

        val decoded = LogEntryJsonConverter.decode(json)

        assertEquals(1, decoded.size)
        assertEquals("HealthyWorker", decoded[0].workerClass)
        assertEquals(Date.from(Instant.parse("2026-12-21T00:12:20Z")), decoded[0].started)
    }

    @Test
    fun `returns empty list for blank malformed or non-array json`() {
        assertTrue(LogEntryJsonConverter.decode(null).isEmpty())
        assertTrue(LogEntryJsonConverter.decode("   ").isEmpty())
        assertTrue(LogEntryJsonConverter.decode("{not-json").isEmpty())
        assertTrue(LogEntryJsonConverter.decode("""{"started":"2026-12-21T00:12:20Z"}""").isEmpty())
    }
}
