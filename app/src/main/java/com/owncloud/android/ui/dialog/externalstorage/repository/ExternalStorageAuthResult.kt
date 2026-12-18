/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.ui.dialog.externalstorage.repository

sealed interface ExternalStorageAuthResult {
    data object Success : ExternalStorageAuthResult

    data object InvalidCredentials : ExternalStorageAuthResult

    data object PasswordConfirmationRequired : ExternalStorageAuthResult

    data object Failure : ExternalStorageAuthResult
}
