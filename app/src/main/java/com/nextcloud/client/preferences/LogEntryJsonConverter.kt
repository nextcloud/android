/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.client.preferences

import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSerializer
import com.nextcloud.client.jobs.LogEntry
import com.owncloud.android.lib.common.utils.Log_OC
import java.text.DateFormat
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Date
import java.util.Locale

internal object LogEntryJsonConverter {
    private const val TAG = "LogEntryJsonConverter"
    private const val NARROW_NO_BREAK_SPACE = '\u202F'

    private val legacyPatterns = listOf(
        "MMM d, yyyy HH:mm:ss",
        "MMM d, yyyy h:mm:ss a",
        "MMM d, yyyy, HH:mm:ss",
        "MMM d, yyyy, h:mm:ss a"
    )

    private val gson = GsonBuilder()
        .registerTypeAdapter(
            Date::class.java,
            JsonSerializer<Date> { src, _, _ ->
                JsonPrimitive(DateTimeFormatter.ISO_INSTANT.format(src.toInstant()))
            }
        )
        .registerTypeAdapter(
            Date::class.java,
            JsonDeserializer { json, _, _ -> parseDate(json) }
        )
        .create()

    fun encode(entries: List<LogEntry>): String = gson.toJson(entries)

    fun decode(json: String?): List<LogEntry> {
        if (json.isNullOrBlank()) return emptyList()

        val root = try {
            JsonParser.parseString(json)
        } catch (e: JsonParseException) {
            Log_OC.w(TAG, "Ignoring unreadable background job log: ${e.message}")
            return emptyList()
        }

        if (!root.isJsonArray) {
            Log_OC.w(TAG, "Ignoring background job log that is not a JSON array")
            return emptyList()
        }

        return root.asJsonArray.mapNotNull { element -> decodeEntry(element) }
    }

    private fun decodeEntry(element: JsonElement): LogEntry? = try {
        gson.fromJson(element, LogEntry::class.java)
    } catch (e: JsonParseException) {
        Log_OC.w(TAG, "Skipping unreadable background job log entry: ${e.message}")
        null
    }

    private fun parseDate(json: JsonElement): Date {
        if (!json.isJsonPrimitive || !json.asJsonPrimitive.isString) {
            throw JsonParseException("Expected string date, got $json")
        }

        val raw = json.asString
        parseIsoInstant(raw)?.let { return it }

        val normalized = raw.replace(NARROW_NO_BREAK_SPACE, ' ')
        parseWithLegacyPatterns(normalized)?.let { return it }
        parseWithDefaultDateFormats(normalized)?.let { return it }

        throw JsonParseException("Failed parsing '$raw' as Date")
    }

    private fun parseIsoInstant(value: String): Date? = try {
        Date.from(Instant.parse(value))
    } catch (_: DateTimeParseException) {
        null
    }

    private fun parseWithLegacyPatterns(value: String): Date? {
        val locales = listOf(Locale.US, Locale.getDefault()).distinct()
        for (locale in locales) {
            for (pattern in legacyPatterns) {
                val formatter = SimpleDateFormat(pattern, locale).apply { isLenient = false }
                val position = ParsePosition(0)
                val parsed = formatter.parse(value, position)
                if (parsed != null && position.index == value.length) {
                    return parsed
                }
            }
        }
        return null
    }

    private fun parseWithDefaultDateFormats(value: String): Date? {
        val locales = listOf(Locale.getDefault(), Locale.US).distinct()
        for (locale in locales) {
            val formatter = DateFormat.getDateTimeInstance(DateFormat.DEFAULT, DateFormat.DEFAULT, locale)
            val position = ParsePosition(0)
            val parsed = formatter.parse(value, position)
            if (parsed != null && position.index == value.length) {
                return parsed
            }
        }
        return null
    }
}
