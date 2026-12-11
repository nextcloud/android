/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2021 Álvaro Brey <alvaro@alvarobrey.com>
 * SPDX-FileCopyrightText: 2021 Nextcloud GmbH
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.datamodel

import android.content.ContentResolver
import android.os.Build
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.argThat
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify

@RunWith(AndroidJUnit4::class)
class ContentResolverHelperIT {

    companion object {
        private val URI = "http://foo.bar".toUri()
        private val PROJECTION = arrayOf("Foo")
        private const val SELECTION = "selection"
        private const val SORT_COLUMN = "sortColumn"
        private const val SORT_DIRECTION = ContentResolverHelper.SORT_DIRECTION_ASCENDING
        private const val SORT_DIRECTION_INT = ContentResolver.QUERY_SORT_DIRECTION_ASCENDING
        private const val LIMIT = 10
    }

    private val resolver: ContentResolver = mock()

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.R)
    fun testQueryResolverUsesQueryArgsBundleOnAndroid11AndAbove() {
        ContentResolverHelper.queryResolver(
            resolver,
            URI,
            PROJECTION,
            selection = SELECTION,
            sortColumn = SORT_COLUMN,
            sortDirection = SORT_DIRECTION,
            limit = LIMIT
        )

        verify(resolver).query(
            eq(URI),
            eq(PROJECTION),
            argThat { bundle ->
                bundle.getString(ContentResolver.QUERY_ARG_SQL_SELECTION) == SELECTION &&
                    bundle.getInt(ContentResolver.QUERY_ARG_LIMIT) == LIMIT &&
                    bundle.getStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS)
                        ?.contentEquals(arrayOf(SORT_COLUMN)) == true &&
                    bundle.getInt(ContentResolver.QUERY_ARG_SORT_DIRECTION) == SORT_DIRECTION_INT
            },
            isNull()
        )
    }
}
