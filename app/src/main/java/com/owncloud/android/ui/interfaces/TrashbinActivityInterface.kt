/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2024 TSI-mc <surinder.kumar@t-systems.com>
 * SPDX-FileCopyrightText: 2017 Mario Danic <mario@lovelyhq.com>
 * SPDX-FileCopyrightText: 2017 Nextcloud GmbH
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.interfaces

import android.view.View
import com.owncloud.android.lib.resources.trashbin.model.TrashbinFile

interface TrashbinActivityInterface {
    fun onOverflowIconClicked(file: TrashbinFile, view: View)

    fun onItemClicked(file: TrashbinFile)

    fun onLongItemClicked(file: TrashbinFile): Boolean

    fun onRestoreIconClicked(file: TrashbinFile)
}
