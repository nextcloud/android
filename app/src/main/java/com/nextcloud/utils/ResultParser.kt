/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils

import com.owncloud.android.lib.common.operations.RemoteOperationResult

object ResultParser {
    @JvmStatic
    fun <T : Any> resultData(result: RemoteOperationResult<out T?>?): T? {
        if (result == null || !result.isSuccess) return null

        return result.resultData
    }

    @Suppress("DEPRECATION")
    @JvmStatic
    fun <T : Any> listOrNull(result: RemoteOperationResult<*>?, type: Class<T>): List<T>? {
        if (result == null || !result.isSuccess) return null
        val items = result.data ?: result.resultData as? List<*>

        return items?.filterIsInstance(type)
    }

    inline fun <reified T : Any> listOrNull(result: RemoteOperationResult<*>?): List<T>? =
        listOrNull(result, T::class.javaObjectType)

    @JvmStatic
    fun <T : Any> list(result: RemoteOperationResult<*>?, type: Class<T>): List<T> =
        listOrNull(result, type) ?: emptyList()

    inline fun <reified T : Any> list(result: RemoteOperationResult<*>?): List<T> =
        list(result, T::class.javaObjectType)

    @JvmStatic
    fun <T : Any> data(result: RemoteOperationResult<*>?, type: Class<T>): T? = list(result, type).firstOrNull()

    inline fun <reified T : Any> data(result: RemoteOperationResult<*>?): T? = data(result, T::class.javaObjectType)
}
