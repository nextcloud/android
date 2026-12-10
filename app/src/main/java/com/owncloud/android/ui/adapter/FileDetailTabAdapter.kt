/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2018 Andy Scherzinger <info@andy-scherzinger.de>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.adapter

import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.viewpager2.adapter.FragmentStateAdapter
import com.nextcloud.client.account.User
import com.nextcloud.ui.fileInfo.FileInfoFragment
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.ui.fragment.FileDetailActivitiesFragment
import com.owncloud.android.ui.fragment.FileDetailSharingFragment

class FileDetailTabAdapter(
    fragmentActivity: FragmentActivity,
    private val file: OCFile,
    private val user: User,
    showSharingTab: Boolean
) : FragmentStateAdapter(fragmentActivity) {

    private enum class Tab {
        Activities,
        Sharing,
        Details
    }

    private val tabs = listOfNotNull(Tab.Activities, Tab.Sharing.takeIf { showSharingTab }, Tab.Details)

    var fileDetailSharingFragment: FileDetailSharingFragment? = null
        private set
    var fileDetailActivitiesFragment: FileDetailActivitiesFragment? = null
        private set
    var fileInfoFragment: FileInfoFragment? = null
        private set

    override fun createFragment(position: Int): Fragment = when (tabs[position]) {
        Tab.Activities -> FileDetailActivitiesFragment.newInstance(file, user)
            .also { fileDetailActivitiesFragment = it }

        Tab.Sharing -> FileDetailSharingFragment.newInstance(file, user)
            .also { fileDetailSharingFragment = it }

        Tab.Details -> FileInfoFragment.newInstance(file, user)
            .also { fileInfoFragment = it }
    }

    override fun getItemCount(): Int = tabs.size
}
