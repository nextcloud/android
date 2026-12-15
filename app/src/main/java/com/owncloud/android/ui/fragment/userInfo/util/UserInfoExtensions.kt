/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.fragment.userInfo.util

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.nextcloud.utils.text.LinkFormatter
import com.owncloud.android.R
import com.owncloud.android.lib.common.UserInfo
import com.owncloud.android.ui.adapter.UserInfoAdapter
import com.owncloud.android.ui.adapter.UserInfoAdapter.UserInfoDetailsItem

private const val GROUP_SEPARATOR = ", "

fun UserInfo.hasNoContactDetails(): Boolean = listOf(phone, email, address, twitter, website).all { it.isNullOrEmpty() }

fun UserInfo.toDetailSections(context: Context): Map<Int, List<UserInfoDetailsItem>> = mapOf(
    UserInfoAdapter.SECTION_USERINFO to contactDetailItems(context),
    UserInfoAdapter.SECTION_GROUPS to groupItems(context)
)

private fun UserInfo.contactDetailItems(context: Context): List<UserInfoDetailsItem> = listOfNotNull(
    context.detailItem(R.drawable.ic_phone, phone, R.string.user_info_phone),
    context.detailItem(R.drawable.ic_email, email, R.string.user_info_email),
    context.detailItem(R.drawable.ic_map_marker, address, R.string.user_info_address),
    context.detailItem(R.drawable.ic_web, LinkFormatter.removeScheme(website), R.string.user_info_website),
    context.detailItem(R.drawable.ic_twitter, LinkFormatter.formatHandle(twitter), R.string.user_info_twitter)
)

private fun UserInfo.groupItems(context: Context): List<UserInfoDetailsItem> {
    val sortedGroups = groups?.sorted()?.joinToString(GROUP_SEPARATOR) ?: return emptyList()

    return listOfNotNull(context.detailItem(R.drawable.ic_group, sortedGroups, R.string.user_info_groups))
}

private fun Context.detailItem(
    @DrawableRes icon: Int,
    text: String?,
    @StringRes contentDescription: Int
): UserInfoDetailsItem? {
    if (text.isNullOrEmpty()) return null

    return UserInfoDetailsItem(icon, text, getString(contentDescription))
}
