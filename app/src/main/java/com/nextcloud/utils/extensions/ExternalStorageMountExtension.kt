/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.extensions

import com.nextcloud.android.lib.resources.externalstorage.model.AuthMechanism
import com.nextcloud.android.lib.resources.externalstorage.model.ExternalStorageMount
import com.owncloud.android.datamodel.OCFile

private val USER_PROVIDED_AUTH_MECHANISMS = setOf(AuthMechanism.PasswordUserProvided, AuthMechanism.PasswordGlobalUser)

fun ExternalStorageMount.remotePath(): String {
    val segments = listOf(path.trim(OCFile.PATH_SEPARATOR[0]), name).filter { it.isNotEmpty() }
    return segments.joinToString(OCFile.PATH_SEPARATOR, OCFile.PATH_SEPARATOR, OCFile.PATH_SEPARATOR)
}

fun ExternalStorageMount.requiresUserProvidedCredentials(): Boolean =
    config?.authMechanism in USER_PROVIDED_AUTH_MECHANISMS
