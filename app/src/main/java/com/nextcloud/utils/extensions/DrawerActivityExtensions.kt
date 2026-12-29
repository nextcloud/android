/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2025 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.extensions

import android.content.Intent
import android.os.Parcelable
import com.owncloud.android.R
import com.owncloud.android.ui.activity.drawer.DrawerActivity
import com.owncloud.android.ui.activity.FileDisplayActivity
import com.owncloud.android.ui.fragment.FileListScope
import com.owncloud.android.ui.navigation.model.ActionBarStyle

@JvmOverloads
fun DrawerActivity.navigateToAllFiles(scope: FileListScope = FileListScope.ALL) {
    highlightNavigationViewItem(R.id.nav_all_files)
    showActionBar(ActionBarStyle.Search)

    Intent(applicationContext, FileDisplayActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        action = FileDisplayActivity.ALL_FILES
        putExtra(FileDisplayActivity.EXTRA_FILE_LIST_SCOPE, scope as Parcelable)
    }.run {
        startActivity(this)
    }
}
