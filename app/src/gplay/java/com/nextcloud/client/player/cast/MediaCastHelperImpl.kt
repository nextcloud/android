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
import android.view.MenuItem
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.appcompat.view.ContextThemeWrapper
import androidx.appcompat.R as AppCompatR
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.mediarouter.app.MediaRouteButton
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastButtonFactory
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.api.PendingResult
import com.nextcloud.repository.ClientRepository
import com.owncloud.android.R
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.files.StreamMediaFileOperation
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.utils.MimeTypeUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import javax.inject.Inject

class MediaCastHelperImpl @Inject constructor(private val clientRepository: ClientRepository) : MediaCastHelper {

    companion object {
        private val TAG = MediaCastHelperImpl::class.java.simpleName
    }

    override fun addCastButton(context: Context, menu: Menu) {
        val themedContext = ContextThemeWrapper(context, AppCompatR.style.ThemeOverlay_AppCompat_Dark_ActionBar)
        val button = MediaRouteButton(themedContext)
        val item = menu.add(R.string.cast).apply {
            actionView = button
            isVisible = false
            setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        }

        CastButtonFactory.setUpMediaRouteButton(context, ContextCompat.getMainExecutor(context), button)
            .addOnSuccessListener { item.isVisible = true }
            .addOnFailureListener { Log_OC.w(TAG, "Cast is not available: ${it.message}") }
    }

    /**
     * Casts the provided OCFile
     * Respects fragment lifecycle to make sure to cast only the displayed one
     * Starts from the provided position
     */
    override fun castMedia(
        owner: LifecycleOwner,
        context: Context,
        file: OCFile,
        startPositionInMilliseconds: () -> Long,
        onStateChanged: (MediaCastState) -> Unit
    ) {
        CastContext.getSharedInstance(context, ContextCompat.getMainExecutor(context))
            .addOnSuccessListener { castContext ->
                if (owner.lifecycle.currentState == Lifecycle.State.DESTROYED) return@addOnSuccessListener
                owner.lifecycle.addObserver(
                    CastConnectionObserver(castContext, { onStateChanged(MediaCastState.STOPPED) }) { session ->
                        if (!cast(context, session, file, startPositionInMilliseconds, onStateChanged)) {
                            showMessage(context, R.string.cast_not_possible)
                            onStateChanged(MediaCastState.STOPPED)
                        }
                    }
                )
            }
            .addOnFailureListener {
                Log_OC.w(TAG, "Cast is not available: ${it.message}")
            }
    }

    override fun stopCasting(context: Context) {
        CastContext.getSharedInstance(context, ContextCompat.getMainExecutor(context))
            .addOnSuccessListener { it.sessionManager.endCurrentSession(true) }
            .addOnFailureListener { Log_OC.w(TAG, "Cast is not available: ${it.message}") }
    }

    private fun showMessage(context: Context, @StringRes messageId: Int) {
        Toast.makeText(context, messageId, Toast.LENGTH_LONG).show()
    }

    private suspend fun cast(
        context: Context,
        session: CastSession,
        file: OCFile,
        startPositionInMilliseconds: () -> Long,
        onStateChanged: (MediaCastState) -> Unit
    ): Boolean {
        val remoteMediaClient = session.remoteMediaClient ?: return false
        val contentId = file.localId.toString()

        // Re-entering the page must not restart what the receiver is already playing
        val activeStatus = remoteMediaClient.mediaStatus?.takeIf { it.playerState != MediaStatus.PLAYER_STATE_IDLE }
        if (activeStatus?.mediaInfo?.contentId == contentId) {
            onStateChanged(MediaCastState.PLAYING)
            return true
        }

        val streamUrl = fetchStreamUrl(context, file.localId) ?: return false
        val mediaInfo = MediaInfo.Builder(contentId)
            .setContentUrl(streamUrl)
            .setContentType(file.mimeType)
            .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
            .setMetadata(file.toCastMetadata())
            .build()
        val request = MediaLoadRequestData.Builder()
            .setMediaInfo(mediaInfo)
            .setAutoplay(true)
            .setCurrentTime(startPositionInMilliseconds())
            .build()

        val result = remoteMediaClient.load(request).awaitResult()
        if (!result.status.isSuccess) {
            Log_OC.e(TAG, "Cast receiver rejected the media: ${result.status}")
            return false
        }
        onStateChanged(MediaCastState.LOADING)

        val resultCallback = CastLoadResultCallback(
            remoteMediaClient,
            contentId,
            onPlaying = { onStateChanged(MediaCastState.PLAYING) },
            onLoadError = {
                Log_OC.e(TAG, "Cast receiver could not play the media, check that it can reach the server")
                showMessage(context, R.string.cast_not_possible)
                onStateChanged(MediaCastState.STOPPED)
            }
        )
        remoteMediaClient.registerCallback(resultCallback)
        resultCallback.onStatusUpdated()
        return true
    }

    private suspend fun PendingResult<RemoteMediaClient.MediaChannelResult>.awaitResult() =
        suspendCancellableCoroutine { continuation ->
            setResultCallback { continuation.resume(it) }
        }

    /**
     * The receiver cannot authenticate against the server, so it gets a temporary direct link instead.
     */
    private suspend fun fetchStreamUrl(context: Context, fileId: Long): String? {
        val client = clientRepository.getOwncloudClient() ?: return null
        val result = withContext(Dispatchers.IO) { StreamMediaFileOperation(fileId).execute(client) }
        if (!result.isSuccess) {
            Log_OC.e(TAG, "Failed to retrieve stream url for casting: ${result.getLogMessage(context)}")
            return null
        }
        return result.data?.firstOrNull() as? String
    }

    private fun OCFile.toCastMetadata(): MediaMetadata {
        val mediaType = if (MimeTypeUtil.isVideo(this.mimeType)) {
            MediaMetadata.MEDIA_TYPE_MOVIE
        } else {
            MediaMetadata.MEDIA_TYPE_MUSIC_TRACK
        }
        return MediaMetadata(mediaType).apply { putString(MediaMetadata.KEY_TITLE, fileName) }
    }
}
