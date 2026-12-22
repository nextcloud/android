/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.ui.navigation

import android.view.View
import androidx.fragment.app.FragmentManager
import com.owncloud.android.lib.common.utils.Log_OC

class Navigator(private val fragmentManager: FragmentManager, private val fragmentContainer: View) {
    companion object {
        private const val TAG = "Navigator"
    }

    fun push(screen: NavigatorScreen) {
        if (fragmentManager.findFragmentByTag(screen.tag) != null) {
            Log_OC.d(TAG, "cannot push same fragment - ${screen.tag}")
            return
        }

        Log_OC.d(TAG, "pushing - ${screen.tag}")

        fragmentManager.beginTransaction()
            .replace(fragmentContainer.id, screen.toFragment())
            .addToBackStack(screen.tag)
            .commit()
    }

    fun pop(): NavigatorScreen? {
        val previousScreen = getScreenAt(topIndex - 1)
        fragmentManager.popBackStack()

        return previousScreen
    }

    fun getTopScreen(): NavigatorScreen? = getScreenAt(topIndex)

    private val topIndex: Int
        get() = fragmentManager.backStackEntryCount - 1

    private fun getScreenAt(index: Int): NavigatorScreen? {
        if (index < 0) return null

        return NavigatorScreen.fromTag(fragmentManager.getBackStackEntryAt(index).name)
    }
}
