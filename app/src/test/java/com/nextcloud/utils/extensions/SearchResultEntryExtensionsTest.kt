/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.extensions

import com.nextcloud.model.SearchResultEntryType
import com.owncloud.android.lib.common.SearchResultEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchResultEntryExtensionsTest {

    private fun typeOf(icon: String) = SearchResultEntry(icon = icon).getType()

    @Test
    fun `legacy icon classes keep their type`() {
        assertEquals(SearchResultEntryType.Folder, typeOf("icon-folder"))
        assertEquals(SearchResultEntryType.Contact, typeOf("icon-contacts-dark"))
        assertEquals(SearchResultEntryType.CalendarEvent, typeOf("icon-calendar-dark"))
    }

    @Test
    fun `icon urls map to the same types as the legacy classes`() {
        assertEquals(
            SearchResultEntryType.Folder,
            typeOf("https://cloud.example.com/apps/theming/img/core/filetypes/folder.svg?v=1")
        )
        assertEquals(SearchResultEntryType.Folder, typeOf("/core/img/filetypes/folder-shared.svg"))
        assertEquals(SearchResultEntryType.Contact, typeOf("/core/img/places/contacts.svg"))
        assertEquals(SearchResultEntryType.CalendarEvent, typeOf("/core/img/places/calendar.svg"))
    }

    @Test
    fun `unknown icons stay unknown`() {
        assertEquals(SearchResultEntryType.Unknown, typeOf("/core/img/actions/checkmark.svg"))
    }
}
