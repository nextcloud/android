/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.scan

import android.content.ContentResolver
import android.net.Uri
import java.io.File

sealed interface ScannedPdfUpload {
    data class Embedded(val localPath: String, val remoteFilePath: String) : ScannedPdfUpload

    data class External(val uri: Uri, val remoteFolderPath: String) : ScannedPdfUpload

    data object Invalid : ScannedPdfUpload

    companion object {
        /**
         * File URIs are uploaded from Nextcloud's private storage without UriUploader's checks, and any app answering
         * the scan intent can return one. Only files inside FairScan's [pdfDirectory] are accepted, which no other app
         * can write to.
         */
        fun from(pdfUri: Uri, pdfDirectory: File, remoteFolderPath: String, remoteFileName: String): ScannedPdfUpload {
            if (pdfUri.scheme != ContentResolver.SCHEME_FILE) {
                return External(pdfUri, remoteFolderPath)
            }

            val pdf = File(pdfUri.path ?: return Invalid).canonicalFile
            if (!pdf.toPath().startsWith(pdfDirectory.canonicalFile.toPath())) return Invalid

            return Embedded(pdf.path, remoteFolderPath + remoteFileName)
        }
    }
}
