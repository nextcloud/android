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

interface MediaCastHelper {

    fun addCastButton(context: Context, menu: Menu)

    fun castMedia(
        owner: LifecycleOwner,
        context: Context,
        file: OCFile,
        startPositionInMilliseconds: () -> Long,
        onStateChanged: (MediaCastState) -> Unit
    )

    /**
     * Ends the current cast session, stopping playback on the cast device.
     */
    fun stopCasting(context: Context)
}
