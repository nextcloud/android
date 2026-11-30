/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.scan

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class ScanTarget(val accountName: String, val remoteFolderPath: String) : Parcelable
