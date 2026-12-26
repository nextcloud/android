/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2025 STRATO GmbH.
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-FileCopyrightText: 2026 Daniele Verducci <daniele.verducci@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.player

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.nextcloud.client.player.cast.MediaCastHelper
import com.nextcloud.client.player.cast.MediaCastHelperImpl
import com.nextcloud.client.player.media3.PlaybackService
import com.nextcloud.client.player.ui.PlayerProgressIndicator
import com.nextcloud.client.player.ui.audio.AudioFileFragment
import com.nextcloud.client.player.ui.audio.AudioPlayerActivity
import com.nextcloud.client.player.ui.audio.AudioPlayerView
import com.nextcloud.client.player.ui.control.PlayerControlView
import dagger.Module
import dagger.Provides
import dagger.android.ContributesAndroidInjector
import java.io.File
import javax.inject.Singleton
import com.nextcloud.utils.AppConstants.BYTES_PER_MB

private const val PLAYER_CACHE_DIR_NAME = "player"
private const val PLAYER_CACHE_SIZE = 300L * BYTES_PER_MB

@Module(includes = [PlayerModule.AndroidInjector::class])
class PlayerModule {

    @Provides
    @Singleton
    @UnstableApi
    fun provideCache(context: Context): Cache = SimpleCache(
        File(context.cacheDir, PLAYER_CACHE_DIR_NAME),
        LeastRecentlyUsedCacheEvictor(PLAYER_CACHE_SIZE)
    )

    @Provides
    fun provideMediaCastHelper(helper: MediaCastHelperImpl): MediaCastHelper = helper

    @Module
    abstract class AndroidInjector {

        @UnstableApi
        @ContributesAndroidInjector
        abstract fun playbackService(): PlaybackService

        @ContributesAndroidInjector
        abstract fun audioPlayerActivity(): AudioPlayerActivity

        @ContributesAndroidInjector
        abstract fun audioPlayerView(): AudioPlayerView

        @ContributesAndroidInjector
        abstract fun playerControlView(): PlayerControlView

        @ContributesAndroidInjector
        abstract fun playerProgressIndicator(): PlayerProgressIndicator

        @ContributesAndroidInjector
        abstract fun audioFileFragment(): AudioFileFragment
    }
}
