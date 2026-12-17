/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.notifications.action

import com.nextcloud.client.preferences.AppPreferences
import javax.inject.Inject

class NotificationActionDependencies @Inject constructor(val preferences: AppPreferences)
