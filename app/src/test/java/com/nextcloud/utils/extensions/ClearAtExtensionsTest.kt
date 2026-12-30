/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.utils.extensions

import android.content.Context
import android.content.res.Resources
import com.owncloud.android.R
import com.owncloud.android.lib.resources.users.ClearAt
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class ClearAtExtensionsTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        val resources: Resources = mock()
        whenever(resources.getQuantityString(any(), anyInt(), any())).thenAnswer {
            val count = it.getArgument<Int>(1)
            when (it.getArgument<Int>(0)) {
                R.plurals.hours -> if (count == 1) "1 hour" else "$count hours"
                R.plurals.minutes -> if (count == 1) "1 minute" else "$count minutes"
                else -> error("unexpected plural")
            }
        }
        context = mock()
        whenever(context.resources).thenReturn(resources)
        whenever(context.getString(R.string.dontClear)).thenReturn("Don't clear")
        whenever(context.getString(R.string.today)).thenReturn("Today")
        whenever(context.getString(R.string.thisWeek)).thenReturn("This week")
    }

    @Test
    fun `periods are shown as durations`() {
        assertEquals("15 minutes", ClearAt("period", "900").toDisplayText(context))
        assertEquals("30 minutes", ClearAt("period", "1800").toDisplayText(context))
        assertEquals("1 hour", ClearAt("period", "3600").toDisplayText(context))
        assertEquals("4 hours", ClearAt("period", "14400").toDisplayText(context))
        assertEquals("90 minutes", ClearAt("period", "5400").toDisplayText(context))
    }

    @Test
    fun `end of day and week are shown as today and this week`() {
        assertEquals("Today", ClearAt("end-of", "day").toDisplayText(context))
        assertEquals("This week", ClearAt("end-of", "week").toDisplayText(context))
    }

    @Test
    fun `no clear at is shown as don't clear`() {
        assertEquals("Don't clear", (null as ClearAt?).toDisplayText(context))
    }

    @Test
    fun `unknown values are shown as empty text`() {
        assertEquals("", ClearAt("end-of", "month").toDisplayText(context))
        assertEquals("", ClearAt("unknown", "day").toDisplayText(context))
    }
}
