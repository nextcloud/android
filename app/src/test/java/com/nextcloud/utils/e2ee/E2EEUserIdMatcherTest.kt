/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.e2ee

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class E2EEUserIdMatcherTest {

    @Test
    fun plainStoredIdMatchesPlainUserId() {
        assertTrue(E2EEUserIdMatcher.matches("Firstname Lastname", "Firstname Lastname"))
    }

    @Test
    fun urlEncodedStoredIdMatchesPlainUserId() {
        assertTrue(E2EEUserIdMatcher.matches("Firstname%20Lastname", "Firstname Lastname"))
    }

    @Test
    fun plainStoredIdMatchesUrlEncodedUserId() {
        assertTrue(E2EEUserIdMatcher.matches("Firstname Lastname", "Firstname%20Lastname"))
    }

    @Test
    fun differentUserIdsDoNotMatch() {
        assertFalse(E2EEUserIdMatcher.matches("Firstname%20Lastname", "Other User"))
        assertFalse(E2EEUserIdMatcher.matches("alice", "bob"))
    }

    @Test
    fun malformedEncodingDoesNotThrow() {
        assertFalse(E2EEUserIdMatcher.matches("100%zz", "alice"))
        assertTrue(E2EEUserIdMatcher.matches("100%zz", "100%zz"))
    }
}
