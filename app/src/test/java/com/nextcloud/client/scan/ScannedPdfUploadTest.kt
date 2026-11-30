/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.scan

import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ScannedPdfUploadTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var pdfDirectory: File

    @Before
    fun setUp() {
        pdfDirectory = temporaryFolder.newFolder("cache", "fairscan", "pdfs")
    }

    private fun uri(scheme: String?, path: String?): Uri = mockk {
        every { this@mockk.scheme } returns scheme
        every { this@mockk.path } returns path
    }

    private fun upload(uri: Uri, remoteFolderPath: String = "/Documents/") =
        ScannedPdfUpload.from(uri, pdfDirectory, remoteFolderPath, "scan.pdf")

    @Test
    fun fileUriInsidePdfDirectoryIsTreatedAsEmbeddedScan() {
        val pdf = File(pdfDirectory, "1767225600000.pdf")

        assertEquals(
            ScannedPdfUpload.Embedded(pdf.canonicalPath, "/Documents/scan.pdf"),
            upload(uri("file", pdf.path))
        )
    }

    @Test
    fun embeddedScanInRootFolderUsesRootPath() {
        val pdf = File(pdfDirectory, "1767225600000.pdf")

        assertEquals(
            ScannedPdfUpload.Embedded(pdf.canonicalPath, "/scan.pdf"),
            upload(uri("file", pdf.path), remoteFolderPath = "/")
        )
    }

    @Test
    fun fileUriOutsidePdfDirectoryIsInvalid() {
        val privateFile = File(temporaryFolder.root, "databases/nextcloud")

        assertEquals(ScannedPdfUpload.Invalid, upload(uri("file", privateFile.path)))
    }

    @Test
    fun fileUriTraversingOutOfPdfDirectoryIsInvalid() {
        val path = "${pdfDirectory.path}/../../databases/nextcloud"

        assertEquals(ScannedPdfUpload.Invalid, upload(uri("file", path)))
    }

    @Test
    fun fileUriInSiblingDirectoryWithSamePrefixIsInvalid() {
        val pdf = File(pdfDirectory.parentFile, "${pdfDirectory.name}-other/scan.pdf")

        assertEquals(ScannedPdfUpload.Invalid, upload(uri("file", pdf.path)))
    }

    @Test
    fun fileSchemeUriWithoutPathIsInvalid() {
        assertEquals(ScannedPdfUpload.Invalid, upload(uri("file", null)))
    }

    @Test
    fun contentSchemeUriIsTreatedAsExternalScan() {
        val uri = uri("content", "/scan.pdf")

        assertEquals(ScannedPdfUpload.External(uri, "/Documents/"), upload(uri))
    }

    @Test
    fun uriWithoutSchemeIsTreatedAsExternalScan() {
        val uri = uri(null, null)

        assertEquals(ScannedPdfUpload.External(uri, "/Documents/"), upload(uri))
    }
}
