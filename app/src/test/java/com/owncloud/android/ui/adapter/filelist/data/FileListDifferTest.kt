/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.adapter.filelist.data

import androidx.recyclerview.widget.RecyclerView
import com.owncloud.android.datamodel.OCFile
import org.junit.Test
import org.mockito.kotlin.clearInvocations
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class FileListDifferTest {
    @Test
    fun sameDirectoryRefreshRebindsFooterInPlace() {
        val files = listOf(OCFile("/library/"))
        val adapter = mock<RecyclerView.Adapter<*>>()
        whenever(adapter.itemCount).thenReturn(files.size + 1)
        val differ = FileListDiffer(adapter, mock()) { false }
        differ.submit(files)
        clearInvocations(adapter)

        differ.submitAndRebind(files) {}

        verify(adapter).notifyItemChanged(files.size, FileListDiffer.REBIND_PAYLOAD)
    }
}
