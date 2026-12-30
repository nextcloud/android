/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-FileCopyrightText: 2026 Daniele Verducci <daniele.verducci@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.ui.component.cast

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.widget.FrameLayout
import androidx.core.view.isVisible
import com.nextcloud.client.player.cast.MediaCastHelper
import com.nextcloud.client.player.cast.MediaCastState
import com.owncloud.android.databinding.CastOverlayViewBinding
import com.owncloud.android.utils.theme.ViewThemeUtils

/**
 * Covers a media page while its file is playing on a cast device. Place it above the page content so that it
 * receives every tap, while a parent pager can still intercept swipes.
 */
class CastOverlayView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0) :
    FrameLayout(context, attrs, defStyleAttr) {

    private val binding = CastOverlayViewBinding.inflate(LayoutInflater.from(context), this, true)

    /**
     * The close button stops casting, then runs [onClose] so the host can leave the page.
     */
    fun bind(mediaCastHelper: MediaCastHelper, viewThemeUtils: ViewThemeUtils, onClose: () -> Unit) {
        viewThemeUtils.material.colorMaterialButtonPrimaryFilled(binding.castOverlayClose)
        binding.castOverlayClose.setOnClickListener {
            mediaCastHelper.stopCasting(context)
            onClose()
        }
    }

    fun setVisibilityBasedOnMediaCastState(state: MediaCastState) {
        binding.root.isVisible = state == MediaCastState.PLAYING
    }
}
