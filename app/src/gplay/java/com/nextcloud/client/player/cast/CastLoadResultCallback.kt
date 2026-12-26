/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-FileCopyrightText: 2026 Daniele Verducci <daniele.verducci@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.player.cast

import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.media.RemoteMediaClient

/**
 * The receiver accepts a load request before fetching the media, so whether it can actually fetch and decode it is
 * only reported through later status updates. Unregisters itself once the outcome for [contentId] is known.
 */
class CastLoadResultCallback(
    private val remoteMediaClient: RemoteMediaClient,
    private val contentId: String,
    private val onPlaying: () -> Unit,
    private val onLoadError: () -> Unit
) : RemoteMediaClient.Callback() {

    override fun onStatusUpdated() {
        val status = remoteMediaClient.mediaStatus ?: return

        if (status.mediaInfo?.contentId != contentId) {
            remoteMediaClient.unregisterCallback(this)
            return
        }

        if (status.playerState == MediaStatus.PLAYER_STATE_PLAYING) {
            remoteMediaClient.unregisterCallback(this)
            onPlaying()
            return
        }

        if (status.playerState == MediaStatus.PLAYER_STATE_IDLE && status.idleReason == MediaStatus.IDLE_REASON_ERROR) {
            remoteMediaClient.unregisterCallback(this)
            onLoadError()
        }
    }
}
