/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.datamodel

import com.nextcloud.utils.extensions.getDepth
import com.owncloud.android.R
import com.owncloud.android.lib.common.network.WebdavEntry.MountType
import com.owncloud.android.lib.resources.shares.ShareType
import com.owncloud.android.lib.resources.shares.ShareeUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OCFileTests {

    private lateinit var sut: OCFile

    @Before
    fun setUp() {
        sut = OCFile(PATH)
    }

    @Test
    fun `overlay icon is upload for auto upload folder`() {
        assertEquals(R.drawable.ic_folder_overlay_upload, sut.getFileOverlayIconId(true))
    }

    @Test
    fun `overlay icon is key for encrypted folder`() {
        sut.isEncrypted = true

        assertEquals(R.drawable.ic_folder_overlay_key, sut.getFileOverlayIconId(false))
    }

    @Test
    fun `overlay icon is account group for group folder`() {
        sut.mountType = MountType.GROUP

        assertEquals(R.drawable.ic_folder_overlay_account_group, sut.getFileOverlayIconId(false))
    }

    @Test
    fun `overlay icon is link for folder shared via link`() {
        sut.isSharedViaLink = true

        assertEquals(R.drawable.ic_folder_overlay_link, sut.getFileOverlayIconId(false))
    }

    @Test
    fun `overlay icon is share for folder shared with sharee`() {
        sut.isSharedWithSharee = true

        assertEquals(R.drawable.ic_folder_overlay_share, sut.getFileOverlayIconId(false))
    }

    @Test
    fun `overlay icon is external for external folder`() {
        sut.mountType = MountType.EXTERNAL

        assertEquals(R.drawable.ic_folder_overlay_external, sut.getFileOverlayIconId(false))
    }

    @Test
    fun `overlay icon is lock for locked folder`() {
        sut.isLocked = true

        assertEquals(R.drawable.ic_folder_overlay_lock, sut.getFileOverlayIconId(false))
    }

    @Test
    fun `overlay icon is null for plain folder`() {
        assertNull(sut.getFileOverlayIconId(false))
    }

    @Test
    fun `sharees default to empty mutable list`() {
        assertTrue(sut.sharees.isEmpty())

        sut.sharees.add(sharee(ALICE))

        assertEquals(1, sut.sharees.size)
    }

    @Test
    fun `sharees stay mutable when set from immutable list`() {
        sut.setSharees(listOf(sharee(ALICE)))

        sut.sharees.add(sharee(BOB))

        assertEquals(2, sut.sharees.size)
    }

    @Test
    fun `local id is parsed from remote id prefix`() {
        sut.setRemoteId(REMOTE_ID_WITH_LOCAL_ID)
        assertEquals(LOCAL_ID, sut.getLocalId())

        sut.setRemoteId(REMOTE_ID_WITH_ZERO_PADDED_LOCAL_ID)
        assertEquals(ZERO_PADDED_LOCAL_ID, sut.getLocalId())
    }

    @Test
    fun `local id is truncated when remote id prefix is too long`() {
        sut.setRemoteId(REMOTE_ID_WITH_LONG_LOCAL_ID)

        assertNotEquals(LONG_LOCAL_ID, sut.getLocalId())
    }

    @Test
    fun `explicit local id overrides remote id prefix`() {
        sut.setRemoteId(REMOTE_ID_WITH_LONG_LOCAL_ID)

        sut.setLocalId(LONG_LOCAL_ID)

        assertEquals(LONG_LOCAL_ID, sut.getLocalId())
    }

    @Test
    fun `depth is null for null file`() {
        val file: OCFile? = null

        assertNull(file.getDepth())
    }

    @Test
    fun `depth is root for root folder`() {
        assertEquals(OCFileDepth.Root, folder(OCFile.ROOT_PATH).getDepth())
    }

    @Test
    fun `depth is first level for child of root`() {
        assertEquals(OCFileDepth.FirstLevel, folder(FIRST_LEVEL_PATH).getDepth())
    }

    @Test
    fun `depth is deep level for nested folder`() {
        assertEquals(OCFileDepth.DeepLevel, folder(DEEP_LEVEL_PATH).getDepth())
    }

    private fun sharee(name: String): ShareeUser = ShareeUser(name.lowercase(), name, ShareType.USER)

    private fun folder(path: String): OCFile = OCFile(path).apply { decryptedRemotePath = path }

    companion object {
        private const val PATH = "/path/to/a/file.txt"
        private const val ALICE = "Alice"
        private const val BOB = "Bob"
        private const val REMOTE_ID_WITH_LOCAL_ID = "12345678ocjycgrudn78"
        private const val LOCAL_ID = 12345678L
        private const val REMOTE_ID_WITH_ZERO_PADDED_LOCAL_ID = "00000008ocjycgrudn78"
        private const val ZERO_PADDED_LOCAL_ID = 8L
        private const val REMOTE_ID_WITH_LONG_LOCAL_ID = "1234567891011ocjycgrudn78"
        private const val LONG_LOCAL_ID = 1234567891011L
        private const val FIRST_LEVEL_PATH = "/Abc/"
        private const val DEEP_LEVEL_PATH = "/Abc/Ba/"
    }
}
