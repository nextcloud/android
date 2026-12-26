/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.syncadapter

import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.utils.DataHolderUtil
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class FileSyncAdapterTest {

    @Test
    fun saveSyncResultStoresResultUnderReturnedItemId() {
        val result = RemoteOperationResult<Any>(ResultCode.OK)

        val itemId = FileSyncAdapter.saveSyncResult(result)

        assertSame(result, DataHolderUtil.getInstance().retrieve(itemId))
        DataHolderUtil.getInstance().delete(itemId)
        assertNull(DataHolderUtil.getInstance().retrieve(itemId))
    }
}
