/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2025 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2020 Andy Scherzinger <info@andy-scherzinger.de>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.activity

import android.content.Intent
import androidx.test.core.app.launchActivity
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.nextcloud.android.lib.resources.users.model.User
import com.nextcloud.utils.extensions.toJson
import com.owncloud.android.AbstractIT
import com.owncloud.android.utils.ScreenshotTest
import org.junit.Test

class UserInfoActivityIT : AbstractIT() {
    private val testClassName = "com.owncloud.android.ui.activity.UserInfoActivityIT"

    @Test
    @ScreenshotTest
    fun fullUserInfoDetail() {
        val intent = Intent(targetContext, UserInfoActivity::class.java).apply {
            putExtra(UserInfoActivity.KEY_ACCOUNT, user)

            val userInfo = User(
                id = "test",
                enabled = true,
                displayName = "Firstname Familyname",
                email = "oss@rocks.com",
                phone = "+49 7613 672 255",
                address = "Awesome Place Av.",
                website = "https://www.nextcloud.com",
                twitter = "nextclouders"
            )
            putExtra(UserInfoActivity.KEY_USER_DATA, userInfo.toJson())
        }

        launchActivity<UserInfoActivity>(intent).use { scenario ->
            val screenShotName = createName(testClassName + "_" + "fullUserInfoDetail", "")
            onView(isRoot()).check(matches(isDisplayed()))

            scenario.onActivity { sut ->
                screenshotViaName(sut, screenShotName)
            }
        }
    }
}
