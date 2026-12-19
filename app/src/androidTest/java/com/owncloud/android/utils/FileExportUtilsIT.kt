/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2022 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2022 Nextcloud GmbH
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.utils

import android.os.Environment
import android.provider.MediaStore
import com.owncloud.android.AbstractIT
import com.owncloud.android.datamodel.OCFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class FileExportUtilsIT : AbstractIT() {
    @Before
    fun clearExistingDownload() {
        val fileName = "export.txt"
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            targetContext.contentResolver.delete(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
                arrayOf(fileName)
            )
        } else {
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), fileName).delete()
        }
    }

    @Test
    fun exportFile() {
        val file = createFile("export.txt", 10)

        val sut = FileExportUtils()

        val expectedFile = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            File("/sdcard/Download/export.txt")
        } else {
            File("/storage/emulated/0/Download/export.txt")
        }

        assertFalse(expectedFile.exists())

        sut.exportFile(
            "export.txt",
            "/text/plain",
            targetContext.contentResolver,
            null,
            file,
            ExportSourceKind.EXTERNAL_FILE
        )

        assertTrue(expectedFile.exists())
        assertEquals(file.length(), expectedFile.length())
        assertTrue(expectedFile.delete())
    }

    @Test
    fun exportOCFile() {
        val file = createFile("export.txt", 10)
        val ocFile = OCFile("/export.txt").apply {
            storagePath = file.absolutePath
        }

        val sut = FileExportUtils()

        val expectedFile = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            File("/sdcard/Download/export.txt")
        } else {
            File("/storage/emulated/0/Download/export.txt")
        }

        assertFalse(expectedFile.exists())

        sut.exportFile(
            "export.txt",
            "/text/plain",
            targetContext.contentResolver,
            ocFile,
            null,
            ExportSourceKind.EXTERNAL_FILE
        )

        assertTrue(expectedFile.exists())
        assertEquals(file.length(), expectedFile.length())
        assertTrue(expectedFile.delete())
    }
}
