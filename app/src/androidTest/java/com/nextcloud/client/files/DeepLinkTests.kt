/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2020 Chris Narkiewicz <hello@ezaquarii.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.nextcloud.client.files

import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.net.toUri
import androidx.test.platform.app.InstrumentationRegistry
import com.nextcloud.client.account.Server
import com.nextcloud.client.account.User
import com.nextcloud.client.account.UserAccountManager
import com.owncloud.android.lib.resources.status.OwnCloudVersion
import com.owncloud.android.ui.activity.FileDisplayActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.net.URI

class DeepLinkTests {

    companion object {
        private const val FILE_ID = "1234567890"
        private const val SERVER_BASE_URL = "https://server.net"
        private const val OTHER_SERVER_BASE_URL = "https://someotherserver.net"
        private const val LINK_HOST = "examplecloud.com"

        private val SERVER_BASE_URLS = listOf(
            "http://hostname.net",
            "https://hostname.net",
            "http://hostname.net/subdir1",
            "https://hostname.net/subdir1",
            "http://hostname.net/subdir1/subdir2",
            "https://hostname.net/subdir1/subdir2",
            "http://hostname.net/subdir1/subdir2/subdir3",
            "https://hostname.net/subdir1/subdir2/subdir3"
        )
        private val INDEX_PHP_PATHS = listOf("", "/index.php")

        private val APP_LINKS = listOf(
            "https://$LINK_HOST/f/$FILE_ID",
            "http://$LINK_HOST/f/$FILE_ID",
            "https://$LINK_HOST/index.php/f/$FILE_ID",
            "https://$LINK_HOST/nextcloud/index.php/f/$FILE_ID",
            "https://$LINK_HOST/a/b/index.php/f/$FILE_ID",
            "https://$LINK_HOST/app/openFiles",
            "https://$LINK_HOST/nextcloud/app/openFiles"
        )
        private val WEB_ONLY_LINKS = listOf(
            "https://$LINK_HOST/s/AbCdEf",
            "https://$LINK_HOST/apps/files/",
            "https://$LINK_HOST/index.php/apps/files/",
            "https://$LINK_HOST/login"
        )
    }

    private val userAccountManager: UserAccountManager = mock()
    private var allUsers: List<User> = emptyList()
    private lateinit var parser: FileLinkParser

    @Before
    fun setUp() {
        whenever(userAccountManager.allUsers).thenAnswer { allUsers }
        parser = FileLinkParser(userAccountManager)
    }

    private fun createMockUser(serverBaseUrl: String): User {
        val user = mock<User>()
        val server = Server(uri = URI.create(serverBaseUrl), version = OwnCloudVersion.nextcloud_20)
        whenever(user.server).thenReturn(server)

        return user
    }

    private fun resolveActivities(url: String): List<String> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(Intent.ACTION_VIEW, url.toUri())
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .setPackage(context.packageName)

        return context.packageManager
            .queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.name }
    }

    @Test
    fun fileLinkPattern_extractsBaseUrlAndFileId() {
        SERVER_BASE_URLS.forEach { baseUrl ->
            INDEX_PHP_PATHS.forEach { indexPath ->
                val url = "$baseUrl$indexPath/f/$FILE_ID"
                val match = FileLinkParser.FILE_LINK_PATTERN.matchEntire(url)

                assertNotNull("Url [$url] does not match pattern", match)
                assertEquals("$baseUrl$indexPath", match?.groupValues?.get(FileLinkParser.BASE_URL_GROUP_INDEX))
                assertEquals(FILE_ID, match?.groupValues?.get(FileLinkParser.FILE_ID_GROUP_INDEX))
            }
        }
    }

    @Test
    fun fileLinkPattern_rejectsTrailingPathAfterFileId() {
        SERVER_BASE_URLS.forEach { baseUrl ->
            INDEX_PHP_PATHS.forEach { indexPath ->
                val url = "$baseUrl$indexPath/f/$FILE_ID/"

                assertNull("Url [$url] matches pattern", FileLinkParser.FILE_LINK_PATTERN.matchEntire(url))
            }
        }
    }

    @Test
    fun parse_noUserOnServer_returnsMatchWithoutUsers() {
        allUsers = listOf(createMockUser(OTHER_SERVER_BASE_URL), createMockUser(OTHER_SERVER_BASE_URL))

        val match = parser.parse("$SERVER_BASE_URL/index.php/f/$FILE_ID".toUri())

        assertNotNull(match)
        assertEquals(0, match?.users?.size)
    }

    @Test
    fun parse_singleUserOnServer_returnsThatUser() {
        val matchingUser = createMockUser(SERVER_BASE_URL)
        allUsers = listOf(createMockUser(OTHER_SERVER_BASE_URL), matchingUser, createMockUser(OTHER_SERVER_BASE_URL))

        val match = parser.parse("$SERVER_BASE_URL/index.php/f/$FILE_ID".toUri())

        assertNotNull(match)
        assertSame(matchingUser, match?.users?.get(0))
    }

    @Test
    fun parse_multipleUsersOnServer_returnsAllOfThem() {
        val matchingUsers = setOf(createMockUser(SERVER_BASE_URL), createMockUser(SERVER_BASE_URL))
        val otherUsers = setOf(createMockUser(OTHER_SERVER_BASE_URL), createMockUser(OTHER_SERVER_BASE_URL))
        allUsers = (matchingUsers + otherUsers).toList()

        val match = parser.parse("$SERVER_BASE_URL/index.php/f/$FILE_ID".toUri())

        assertNotNull(match)
        assertEquals(matchingUsers, match?.users?.toSet())
    }

    @Test
    fun parse_fileLink_returnsFileId() {
        val match = parser.parse("$SERVER_BASE_URL/index.php/f/$FILE_ID".toUri())

        assertEquals(FILE_ID, match?.fileId)
    }

    @Test
    fun parse_linkWithQueryAndFragment_returnsFileId() {
        val match = parser.parse("$SERVER_BASE_URL/index.php/f/$FILE_ID?openfile=false#details".toUri())

        assertEquals(FILE_ID, match?.fileId)
    }

    @Test
    fun parse_linkWithoutFileId_returnsNull() {
        assertNull(parser.parse("http://www.dodgylink.com/index.php".toUri()))
    }

    @Test
    fun manifest_appLinks_openFileDisplayActivity() {
        APP_LINKS.forEach { url ->
            assertTrue(
                "Url [$url] does not open FileDisplayActivity",
                resolveActivities(url).contains(FileDisplayActivity::class.java.name)
            )
        }
    }

    @Test
    fun manifest_webOnlyLinks_openNothing() {
        WEB_ONLY_LINKS.forEach { url ->
            assertTrue("Url [$url] opens the app", resolveActivities(url).isEmpty())
        }
    }
}
