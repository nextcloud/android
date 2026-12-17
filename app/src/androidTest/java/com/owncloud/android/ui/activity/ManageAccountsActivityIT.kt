/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2025 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2020 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2020 Nextcloud GmbH
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.activity

import androidx.test.core.app.launchActivity
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.nextcloud.android.lib.resources.users.model.User as RemoteUser
import com.nextcloud.android.lib.resources.users.model.UserQuota
import com.owncloud.android.AbstractIT
import com.owncloud.android.utils.ScreenshotTest
import org.junit.Test

class ManageAccountsActivityIT : AbstractIT() {
    private val testClassName = "com.owncloud.android.ui.activity.ManageAccountsActivityIT"

    @Test
    @ScreenshotTest
    fun open() {
        launchActivity<ManageAccountsActivity>().use { scenario ->
            val screenShotName = createName(testClassName + "_" + "open", "")
            onView(isRoot()).check(matches(isDisplayed()))

            scenario.onActivity { sut ->
                screenshotViaName(sut, screenShotName)
            }
        }
    }

    @Test
    @ScreenshotTest
    fun userInfoDetail() {
        launchActivity<ManageAccountsActivity>().use { scenario ->
            scenario.onActivity { sut ->
                val user = sut.accountManager.user
                val userInfo = RemoteUser(
                    id = "test",
                    enabled = true,
                    displayName = "Test User",
                    email = "test@nextcloud.com",
                    phone = "+49 123 456",
                    address = "Address 123, Berlin",
                    website = "https://www.nextcloud.com",
                    twitter = "https://twitter.com/Nextclouders",
                    quota = UserQuota()
                )
                sut.showUser(user, userInfo)
            }

            val screenShotName = createName(testClassName + "_" + "open", "")
            onView(isRoot()).check(matches(isDisplayed()))

            scenario.onActivity {
                screenshotViaName(getCurrentActivity(), screenShotName)
            }
        }
    }
}
