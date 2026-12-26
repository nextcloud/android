/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils

import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("DEPRECATION")
class ResultParserTest {

    @Test
    fun `failed result yields no data`() {
        val result = RemoteOperationResult<List<String>>(ResultCode.FILE_NOT_FOUND).apply {
            resultData = arrayListOf(TEXT)
            setData(arrayListOf(TEXT))
        }

        assertNoData(result)
    }

    @Test
    fun `null result yields no data`() {
        assertNoData(null)
    }

    @Test
    fun `successful result without payload yields no data`() {
        assertNoData(RemoteOperationResult(ResultCode.OK))
    }

    @Test
    fun `resultData returns the typed payload`() {
        val result = RemoteOperationResult<String>(ResultCode.OK).apply { resultData = TEXT }

        assertEquals(TEXT, ResultParser.resultData(result))
    }

    @Test
    fun `data returns the first item of the requested type`() {
        val result = RemoteOperationResult<Any>(ResultCode.OK).apply { setData(arrayListOf(TEXT, NUMBER, true)) }

        assertEquals(TEXT, ResultParser.data<String>(result))
        assertEquals(NUMBER, ResultParser.data<Long>(result))
        assertEquals(true, ResultParser.data(result, Boolean::class.javaObjectType))
        assertNull(ResultParser.data<Double>(result))
    }

    @Test
    fun `list keeps only items of the requested type in order`() {
        val result = RemoteOperationResult<Any>(ResultCode.OK).apply { setData(arrayListOf(TEXT, NUMBER, OTHER_TEXT)) }

        assertEquals(listOf(TEXT, OTHER_TEXT), ResultParser.list<String>(result))
    }

    @Test
    fun `list reads resultData that is not an ArrayList`() {
        val result = RemoteOperationResult<List<String>>(ResultCode.OK).apply {
            resultData = listOf(TEXT, OTHER_TEXT).asReversed()
        }

        assertEquals(listOf(OTHER_TEXT, TEXT), ResultParser.list<String>(result))
    }

    @Test
    fun `listOrNull returns an empty list for an empty successful payload`() {
        val result = RemoteOperationResult<Any>(ResultCode.OK).apply { setData(arrayListOf()) }

        assertEquals(emptyList<String>(), ResultParser.listOrNull<String>(result))
    }

    private fun assertNoData(result: RemoteOperationResult<List<String>>?) {
        assertNull(ResultParser.resultData(result))
        assertNull(ResultParser.data<String>(result))
        assertNull(ResultParser.listOrNull<String>(result))
        assertTrue(ResultParser.list<String>(result).isEmpty())
    }

    companion object {
        private const val TEXT = "text"
        private const val OTHER_TEXT = "other text"
        private const val NUMBER = 42L
    }
}
