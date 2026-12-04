/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.utils

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.annotation.StringRes
import com.owncloud.android.lib.common.utils.Log_OC

object ToastUtil {

    private val TAG = ToastUtil::class.java.simpleName
    private val mainThreadHandler = Handler(Looper.getMainLooper())

    @JvmStatic
    fun show(context: Context?, message: CharSequence?) {
        if (context == null || message == null) {
            Log_OC.e(TAG, "Toast cannot be shown, context or message is null")
            return
        }

        mainThreadHandler.post { Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
    }

    @JvmStatic
    @Suppress("SpreadOperator")
    fun show(context: Context?, @StringRes messageRes: Int, vararg formatArgs: Any?) {
        val message = when {
            context == null -> null
            formatArgs.isEmpty() -> context.getText(messageRes)
            else -> context.getString(messageRes, *formatArgs)
        }

        show(context, message)
    }
}
