/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2019 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2019 Nextcloud GmbH
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.nextcloud.utils.extensions

import com.nextcloud.client.jobs.upload.FileUploadWorker
import com.nextcloud.client.preferences.SubFolderRule
import com.owncloud.android.datamodel.MediaFolderType
import com.owncloud.android.datamodel.AutoUploadFolder
import com.owncloud.android.files.services.NameCollisionPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AutoUploadFolderExtensionsTest {

    @Test
    fun regular() {
        assertSortedAfterShuffle(
            create("Folder1", true),
            create("Folder2", true)
        )
    }

    @Test
    fun withNull() {
        assertSortedAfterShuffle(
            null,
            null,
            create("Folder1", true),
            create("Folder2", true)
        )
    }

    @Test
    fun withNullAndEnableStatus() {
        assertSortedAfterShuffle(
            null,
            null,
            create("Folder1", true),
            create("Folder2", true),
            create("Folder3", true),
            create("Folder4", true),
            create("Folder5", false),
            create("Folder6", false),
            create("Folder7", false),
            create("Folder8", false)
        )
    }

    @Test
    fun withNullFolderName() {
        assertSortedAfterShuffle(
            null,
            null,
            create("Folder1", true),
            create(null, false),
            create("Folder2", false),
            create("Folder3", false),
            create("Folder4", false),
            create("Folder5", false)
        )
    }

    @Test
    fun withNullFolderNameAllEnabled() {
        assertSortedAfterShuffle(
            null,
            null,
            create(null, true),
            create("Folder1", true),
            create("Folder2", true),
            create("Folder3", true),
            create("Folder4", true)
        )
    }

    @Test
    fun `shouldSkipFile skips older files when alsoUploadExistingFiles is false`() {
        val enabledAt = 1_798_382_400_000L
        val folder = create("Camera", true).apply {
            alsoUploadExistingFiles = false
            setEnabled(true, enabledAt)
        }
        val dummyFile = File("photo.jpg")

        assertTrue(folder.shouldSkipFile(dummyFile, enabledAt - 1_000L, enabledAt - 2_000L, false))
        assertTrue(folder.shouldSkipFile(dummyFile, enabledAt - 1_000L, null, false))
        assertFalse(folder.shouldSkipFile(dummyFile, enabledAt + 1_000L, null, false))
        assertFalse(folder.shouldSkipFile(dummyFile, enabledAt + 1_000L, enabledAt + 500L, false))
    }

    private fun assertSortedAfterShuffle(vararg expectedOrder: AutoUploadFolder?) {
        val expected = expectedOrder.toList()
        val actual = expected.shuffled().sortAutoUploadFolderItems()

        val isSameOrder = expected.size == actual.size && expected.zip(actual).all { (e, a) -> e === a }
        assertTrue("expected:\n${expected.describe()}\nactual:\n${actual.describe()}", isSameOrder)
    }

    private fun List<AutoUploadFolder?>.describe(): String =
        joinToString("\n") { item -> item?.let { "${it.folderName} ${it.isEnabled}" } ?: "null" }

    private fun create(folderName: String?, enabled: Boolean): AutoUploadFolder = AutoUploadFolder(
        1,
        "localPath",
        "remotePath",
        true,
        true,
        true,
        true,
        "test@nextcloud.com",
        FileUploadWorker.LOCAL_BEHAVIOUR_MOVE,
        NameCollisionPolicy.ASK_USER.serialize(),
        enabled,
        System.currentTimeMillis(),
        MediaFolderType.IMAGE,
        false,
        SubFolderRule.YEAR_MONTH,
        true,
        AutoUploadFolder.NOT_SCANNED_YET,
        filePaths = ArrayList(),
        folderName = folderName,
        numberOfFiles = 2
    )
}
