/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.extensions

import androidx.annotation.WorkerThread
import com.nextcloud.android.lib.resources.users.UserRemoteRepository
import com.nextcloud.android.lib.resources.users.model.User
import com.nextcloud.common.NextcloudClient
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import kotlinx.coroutines.runBlocking

/**
 * Blocking variant of [UserRemoteRepository.getCurrentUser] for Java callers that cannot suspend.
 */
@WorkerThread
fun NextcloudClient.getCurrentUserBlocking(): RemoteOperationResult<User> =
    runBlocking { UserRemoteRepository(this@getCurrentUserBlocking).getCurrentUser() }
