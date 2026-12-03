/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2025 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2023 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2022 Unpublished <unpublished@gmx.net>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.fragment

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.owncloud.android.R
import kotlinx.parcelize.Parcelize

@Parcelize
enum class SearchType(
    @StringRes override val headline: Int,
    @StringRes override val message: Int,
    @DrawableRes override val icon: Int?,
    override val tintIcon: Boolean = false
) : EmptyListContent {
    NO_SEARCH(
        R.string.file_list_empty_headline,
        R.string.file_list_empty,
        R.drawable.ic_list_empty_folder,
        true
    ),
    LOCAL_SEARCH(
        R.string.file_list_empty_headline_server_search,
        R.string.file_list_empty_local_search,
        R.drawable.ic_search_light_grey
    ),
    REGULAR_FILTER(
        R.string.file_list_empty_headline_search,
        R.string.file_list_empty_search,
        R.drawable.ic_search_light_grey
    ),
    FILE_SEARCH(
        R.string.file_list_empty_headline_server_search,
        R.string.file_list_empty,
        R.drawable.ic_search_light_grey
    ),
    FAVORITE_SEARCH(
        R.string.file_list_empty_favorite_headline,
        R.string.file_list_empty_favorites_filter_list,
        R.drawable.ic_star_light_yellow
    ),
    GALLERY_SEARCH(
        R.string.file_list_empty_headline_server_search,
        R.string.file_list_empty_gallery,
        R.drawable.file_image
    ),
    RECENT_FILES_SEARCH(
        R.string.file_list_empty_recent_files_headline,
        R.string.file_list_empty_recent_files_description,
        R.drawable.nav_recently_outline
    ),

    // not a real filter, but nevertheless
    SHARED_FILTER(
        R.string.file_list_empty_shared_headline,
        R.string.file_list_empty_shared,
        R.drawable.ic_list_empty_shared
    ),
    GROUPFOLDER(
        R.string.file_list_empty_headline,
        R.string.file_list_empty,
        R.drawable.ic_list_empty_folder,
        true
    );

    fun titleId(): Int? = when (this) {
        FAVORITE_SEARCH -> R.string.drawer_item_favorites
        GALLERY_SEARCH -> R.string.drawer_item_gallery
        RECENT_FILES_SEARCH -> R.string.drawer_item_recent_files
        SHARED_FILTER -> R.string.drawer_item_shared
        else -> null
    }
}

@Parcelize
enum class EmptyListState(
    @StringRes override val headline: Int,
    @StringRes override val message: Int,
    @DrawableRes override val icon: Int?,
    override val tintIcon: Boolean = false
) : EmptyListContent {
    OFFLINE_MODE(
        R.string.offline_mode_info_title,
        R.string.offline_mode_info_description,
        R.drawable.ic_cloud_sync,
        true
    ),
    LOADING(
        R.string.file_list_loading,
        R.string.empty,
        null
    ),
    ADD_FOLDER(
        R.string.folder_list_empty_headline,
        R.string.file_list_empty_moving,
        R.drawable.ic_list_empty_create_folder,
        true
    ),
    ONLY_ON_DEVICE(
        R.string.file_list_empty_headline,
        R.string.file_list_empty_on_device,
        R.drawable.ic_list_empty_folder,
        true
    ),
    LOCAL_FILE_LIST_EMPTY_FILE(
        R.string.file_list_empty_headline,
        R.string.local_file_list_empty,
        R.drawable.ic_list_empty_folder,
        true
    ),
    LOCAL_FILE_LIST_EMPTY_FOLDER(
        R.string.folder_list_empty_headline,
        R.string.local_folder_list_empty,
        R.drawable.ic_list_empty_folder,
        true
    ),
    READ_ONLY_FOLDER(
        R.string.file_list_empty_headline,
        R.string.extented_list_fragment_empty_list_message_no_write_permission,
        R.drawable.ic_list_empty_folder,
        true
    ),
    ERROR(
        R.string.file_list_error_headline,
        R.string.file_list_error_description,
        R.drawable.ic_no_internet
    ),
    OUT_OF_MEMORY(
        R.string.common_error_out_memory,
        R.string.file_list_out_of_memory_description,
        R.drawable.ic_list_empty_error
    )
}
