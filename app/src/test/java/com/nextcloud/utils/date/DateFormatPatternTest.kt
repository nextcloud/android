/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 <Ruba Mogalli> <rubamogalli@gmail.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.utils.date

import org.junit.Assert.assertEquals
import org.junit.Test
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class DateFormatPatternTest {

    // Fixed date, so the result never depends on today's date or timezone
    private val date = LocalDateTime.of(2024, 8, 3, 14, 38)
    private val russian = Locale.forLanguageTag("ru-RU")
    private val utc = TimeZone.getTimeZone("UTC")

    private fun format(pattern: DateFormatPattern): String =
        DateTimeFormatter.ofPattern(pattern.pattern, Locale.ENGLISH).format(date)

    private fun simpleFormat(pattern: DateFormatPattern, locale: Locale, value: Date): String =
        SimpleDateFormat(pattern.pattern, locale).apply { timeZone = utc }.format(value)

    @Test
    fun `full date with hours formats`() {
        assertEquals("03.08.2024 - 14:38", format(DateFormatPattern.FullDateWithHours))
    }

    @Test
    fun `abbreviated month with day formats`() {
        assertEquals("Aug 3", format(DateFormatPattern.MonthWithDate))
    }

    @Test
    fun `full month with year and time formats`() {
        assertEquals("August 03, 2024 14:38", format(DateFormatPattern.MonthDayYearTime))
    }

    @Test
    fun `abbreviated month with year formats`() {
        assertEquals("Aug 2024", format(DateFormatPattern.MonthWithYear))
    }

    @Test
    fun `full month with year formats`() {
        assertEquals("August 2024", format(DateFormatPattern.FullMonthWithYear))
    }

    @Test
    fun `full month formats`() {
        assertEquals("August", format(DateFormatPattern.FullMonth))
    }

    @Test
    fun `year formats`() {
        assertEquals("2024", format(DateFormatPattern.Year))
    }

    @Test
    fun `russian standalone months use nominative case`() {
        val expectedNominative = listOf(
            "январь",
            "февраль",
            "март",
            "апрель",
            "май",
            "июнь",
            "июль",
            "август",
            "сентябрь",
            "октябрь",
            "ноябрь",
            "декабрь"
        )
        val monthFormatter = DateTimeFormatter.ofPattern(DateFormatPattern.FullMonth.pattern, russian)
        val monthYearFormatter = DateTimeFormatter.ofPattern(DateFormatPattern.FullMonthWithYear.pattern, russian)

        expectedNominative.forEachIndexed { index, expected ->
            val monthDate = LocalDateTime.of(2026, index + 1, 15, 12, 0)
            val legacyDate = Date.from(monthDate.toInstant(ZoneOffset.UTC))
            assertEquals(expected, monthFormatter.format(monthDate))
            assertEquals("$expected 2026", monthYearFormatter.format(monthDate))
            assertEquals(expected, simpleFormat(DateFormatPattern.FullMonth, russian, legacyDate))
            assertEquals("$expected 2026", simpleFormat(DateFormatPattern.FullMonthWithYear, russian, legacyDate))
        }
    }

    @Test
    fun `russian full date with day keeps genitive case`() {
        val octoberDate = LocalDateTime.of(2026, 10, 15, 14, 38)
        val legacyDate = Date.from(octoberDate.toInstant(ZoneOffset.UTC))
        assertEquals(
            "октября 15, 2026 14:38",
            DateTimeFormatter.ofPattern(DateFormatPattern.MonthDayYearTime.pattern, russian).format(octoberDate)
        )
        assertEquals(
            "октября 15, 2026 14:38",
            simpleFormat(DateFormatPattern.MonthDayYearTime, russian, legacyDate)
        )
    }
}
