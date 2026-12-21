/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-FileCopyrightText: 2026 Daniele Verducci <daniele.verducci@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.player.cast

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.CastState
import com.google.android.gms.cast.framework.CastStateListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class CastConnectionObserver(
    private val castContext: CastContext,
    private val onDisconnected: () -> Unit,
    private val onConnected: suspend (CastSession) -> Unit
) : DefaultLifecycleObserver,
    CastStateListener {

    private var scope: CoroutineScope? = null
    private var connectedJob: Job? = null

    override fun onResume(owner: LifecycleOwner) {
        scope = owner.lifecycleScope
        castContext.addCastStateListener(this)
        onCastStateChanged(castContext.castState)
    }

    override fun onPause(owner: LifecycleOwner) {
        castContext.removeCastStateListener(this)
        cancelConnectedJob()
        scope = null
    }

    override fun onCastStateChanged(state: Int) {
        if (state != CastState.CONNECTED) {
            cancelConnectedJob()
            onDisconnected()
            return
        }

        if (connectedJob != null) return
        val session = castContext.sessionManager.currentCastSession ?: return
        connectedJob = scope?.launch { onConnected(session) }
    }

    private fun cancelConnectedJob() {
        connectedJob?.cancel()
        connectedJob = null
    }
}
