/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.extensions

import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadConditionResultCodeTest {

    @Test
    fun `conditions that affect every file stop the run`() {
        listOf(
            ResultCode.NO_NETWORK_CONNECTION,
            ResultCode.HOST_NOT_AVAILABLE,
            ResultCode.DELAYED_FOR_WIFI,
            ResultCode.DELAYED_FOR_CHARGING,
            ResultCode.DELAYED_IN_POWER_SAVE_MODE
        ).forEach { assertTrue(it.name, it.isUploadConditionNotMet()) }
    }

    @Test
    fun `errors a single file can cause do not block the remaining files`() {
        listOf(
            ResultCode.TIMEOUT,
            ResultCode.WRONG_CONNECTION,
            ResultCode.LOCAL_FILE_NOT_FOUND,
            ResultCode.SYNC_CONFLICT
        ).forEach { assertFalse(it.name, it.isUploadConditionNotMet()) }
    }
}
