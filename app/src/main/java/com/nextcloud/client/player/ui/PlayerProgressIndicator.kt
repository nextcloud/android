/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2025 STRATO GmbH.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.player.ui

import android.content.Context
import android.util.AttributeSet
import androidx.annotation.AttrRes
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.nextcloud.client.player.media3.PlaybackModel
import com.nextcloud.client.player.model.file.PlaybackFile
import com.nextcloud.client.player.model.state.PlaybackItemState
import com.nextcloud.client.player.model.state.PlaybackState
import com.nextcloud.client.player.model.state.PlayerState
import com.nextcloud.client.player.util.PlayerUtil.toPlaybackFile
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.utils.theme.ViewThemeUtils
import dagger.android.HasAndroidInjector
import javax.inject.Inject

class PlayerProgressIndicator @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    @AttrRes defStyleAttr: Int = 0
) : LinearProgressIndicator(context, attrs, defStyleAttr),
    PlaybackModel.Listener {

    @Inject
    lateinit var playbackModel: PlaybackModel

    @Inject
    lateinit var viewThemeUtils: ViewThemeUtils

    private var playbackFile: PlaybackFile? = null

    init {
        if (!isInEditMode) {
            (context.applicationContext as HasAndroidInjector).androidInjector().inject(this)
        }

        viewThemeUtils.material.colorProgressBar(this)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!isInEditMode) {
            renderCurrentState()
            playbackModel.addListener(this)
        }
    }

    override fun onDetachedFromWindow() {
        if (!isInEditMode) {
            playbackModel.removeListener(this)
        }
        visibility = GONE
        super.onDetachedFromWindow()
    }

    override fun onPlaybackUpdate(state: PlaybackState) {
        render(state.currentItemState)
    }

    fun setFile(file: OCFile) {
        playbackFile = file.toPlaybackFile()
        renderCurrentState()
    }

    fun clearFile() {
        playbackFile = null
        renderCurrentState()
    }

    private fun renderCurrentState() {
        if (playbackFile == null) {
            visibility = GONE
            return
        }

        render(playbackModel.state?.currentItemState)
    }

    private fun render(itemState: PlaybackItemState?) {
        if (itemState != null &&
            itemState.playerState != PlayerState.COMPLETED &&
            itemState.file.id == playbackFile?.id
        ) {
            max = itemState.maxTimeInMilliseconds.toInt()
            progress = itemState.currentTimeInMilliseconds.toInt()
            visibility = VISIBLE
        } else {
            visibility = GONE
        }
    }
}
