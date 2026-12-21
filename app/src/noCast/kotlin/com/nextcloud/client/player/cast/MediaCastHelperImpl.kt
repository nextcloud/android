/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-FileCopyrightText: 2026 Daniele Verducci <daniele.verducci@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.player.cast

import android.content.Context
import android.view.Menu
import androidx.lifecycle.LifecycleOwner
import com.owncloud.android.datamodel.OCFile
import javax.inject.Inject

class MediaCastHelperImpl @Inject constructor() : MediaCastHelper {

    override fun addCastButton(context: Context, menu: Menu) = Unit

    override fun castMedia(
        owner: LifecycleOwner,
        context: Context,
        file: OCFile,
        startPositionInMilliseconds: () -> Long,
        onStateChanged: (MediaCastState) -> Unit
    ) = Unit

    override fun stopCasting(context: Context) = Unit
}
