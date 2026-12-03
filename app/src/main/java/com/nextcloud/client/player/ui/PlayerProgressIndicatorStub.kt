/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.client.player.ui

import android.view.ViewStub
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.utils.MimeTypeUtil

class PlayerProgressIndicatorStub(private val stub: ViewStub) {

    private var indicator: PlayerProgressIndicator? = null

    fun bind(file: OCFile) {
        if (!MimeTypeUtil.isAudio(file.mimeType) && !MimeTypeUtil.isVideo(file.mimeType)) {
            indicator?.clearFile()
            return
        }

        val indicator = indicator ?: (stub.inflate() as PlayerProgressIndicator).also { indicator = it }

        indicator.setFile(file)
    }
}
