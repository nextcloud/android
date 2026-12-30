/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils.extensions

import android.net.Uri
import com.owncloud.android.datamodel.e2e.v2.decrypted.DecryptedUser
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers
import org.mockito.MockedStatic
import org.mockito.Mockito

class DecryptedUserExtensionsTest {

    private lateinit var uriMock: MockedStatic<Uri>

    @Before
    fun setUp() {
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
    fun findsMetadataKeyForEncodedStoredUserId() {
        val users = listOf(
            DecryptedUser("Firstname%20Lastname", "certificate", "metadataKey"),
            DecryptedUser("Other User", "certificate", "otherKey")
        )

        assertEquals("metadataKey", users.findMetadataKeyByUserId("Firstname Lastname"))
    }

    @Test
    fun findsMetadataKeyForPlainStoredUserId() {
        val users = listOf(DecryptedUser("Firstname Lastname", "certificate", "metadataKey"))

        assertEquals("metadataKey", users.findMetadataKeyByUserId("Firstname Lastname"))
    }

    @Test
    fun doesNotFindMetadataKeyForDifferentUserId() {
        val users = listOf(DecryptedUser("a+b", "certificate", "metadataKey"))

        assertNull(users.findMetadataKeyByUserId("a b"))
    }
}
