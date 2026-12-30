/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.extensions

import android.net.Uri
import com.nextcloud.common.UserIdEncoder
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers
import org.mockito.MockedStatic
import org.mockito.Mockito

class UserIdEncoderExtensionsTest {

    private lateinit var uriMock: MockedStatic<Uri>

    @Before
    fun setUp() {
        // Local unit tests run against the Android stub, so Uri.encode needs a
        // stand-in that percent-encodes like the real one (keeping the allowed
        // characters UserIdEncoder passes through).
        uriMock = Mockito.mockStatic(Uri::class.java)
        uriMock.`when`<String> {
            Uri.encode(ArgumentMatchers.anyString(), ArgumentMatchers.anyString())
        }.thenAnswer { invocation ->
            val value = invocation.getArgument<String>(0)
            val allowed = invocation.getArgument<String>(1)
            buildString {
                for (byte in value.toByteArray(Charsets.UTF_8)) {
                    val char = byte.toInt().toChar()
                    if (char.isLetterOrDigit() || char in "-_.!~*'()" || char in allowed) {
                        append(char)
                    } else {
                        append("%%%02X".format(byte))
                    }
                }
            }
        }
    }

    @After
    fun tearDown() {
        uriMock.close()
    }

    @Test
    fun plainStoredIdMatchesPlainUserId() {
        assertTrue(UserIdEncoder.matchesStoredUserId("Firstname Lastname", "Firstname Lastname"))
    }

    @Test
    fun encodedStoredIdMatchesPlainUserId() {
        assertTrue(UserIdEncoder.matchesStoredUserId("Firstname%20Lastname", "Firstname Lastname"))
    }

    @Test
    fun plusInUserIdDoesNotMatchSpace() {
        assertFalse(UserIdEncoder.matchesStoredUserId("a b", "a+b"))
        assertFalse(UserIdEncoder.matchesStoredUserId("a+b", "a b"))
        assertTrue(UserIdEncoder.matchesStoredUserId("a+b", "a+b"))
    }

    @Test
    fun differentUserIdsDoNotMatch() {
        assertFalse(UserIdEncoder.matchesStoredUserId("Firstname%20Lastname", "Other User"))
        assertFalse(UserIdEncoder.matchesStoredUserId("alice", "bob"))
    }
}
