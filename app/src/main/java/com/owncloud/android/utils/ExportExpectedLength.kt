/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.utils

import com.owncloud.android.datamodel.OCFile
import java.io.File

internal object ExportExpectedLength {

    fun resolve(sourceFile: File?, ocFile: OCFile?, sourceKind: ExportSourceKind): Long? {
        val statLength = sourceFile?.takeIf { it.isFile }?.length()

        if (sourceKind == ExportSourceKind.EXTERNAL_FILE || ocFile == null) return statLength
        if (ocFile.isEncrypted) return statLength
        if (sourceKind == ExportSourceKind.LOCAL_COPY &&
            ocFile.localModificationTimestamp != ocFile.modificationTimestamp
        ) {
            return statLength
        }

        return ocFile.fileLength.takeIf { it >= KNOWN_LENGTH_FLOOR } ?: statLength
    }

    private const val KNOWN_LENGTH_FLOOR = 0L
}
