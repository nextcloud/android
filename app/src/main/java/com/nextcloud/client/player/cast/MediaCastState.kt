/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-FileCopyrightText: 2026 Daniele Verducci <daniele.verducci@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.player.cast

enum class MediaCastState {
    /** The cast device accepted the media and is fetching it. */
    LOADING,

    /** The cast device is playing the media. */
    PLAYING,

    /** The media is not on the cast device, because it failed to play it or the session ended. */
    STOPPED
}
