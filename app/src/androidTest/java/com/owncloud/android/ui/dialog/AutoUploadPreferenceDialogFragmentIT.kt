/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.dialog

import android.view.View
import androidx.test.core.app.launchActivity
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import com.nextcloud.client.jobs.upload.FileUploadWorker
import com.nextcloud.client.preferences.SubFolderRule
import com.nextcloud.test.TestActivity
import com.nextcloud.utils.extensions.dayPlural
import com.nextcloud.utils.extensions.minPlural
import com.owncloud.android.AbstractIT
import com.owncloud.android.R
import com.owncloud.android.datamodel.AutoUploadFolder
import com.owncloud.android.datamodel.MediaFolderType
import com.owncloud.android.files.services.NameCollisionPolicy
import org.hamcrest.Matcher
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

class AutoUploadPreferenceDialogFragmentIT : AbstractIT() {

    @Test
    fun selectedMinimumFileAgeIsSaved() {
        val label = targetContext.minPlural(30)

        withDialog(minFileAgeMs = 0) { host ->
            onDialogView(withId(R.id.setting_instant_upload_min_file_age_container)).perform(scrollTo(), click())
            onDialogView(withText(label)).perform(click())

            onDialogView(withId(R.id.setting_instant_upload_min_file_age_summary)).check(matches(withText(label)))
            onDialogView(withId(R.id.btnPositive)).perform(click())
            waitForIdleSync()

            assertEquals(30.minutes.inWholeMilliseconds, host.savedFolder?.uploadMinFileAgeMs)
        }
    }

    @Test
    fun storedMinimumFileAgeIsShown() {
        withDialog(minFileAgeMs = 7.days.inWholeMilliseconds) {
            onDialogView(withId(R.id.setting_instant_upload_min_file_age_summary))
                .check(matches(withText(targetContext.dayPlural(7))))
        }
    }

    private fun onDialogView(matcher: Matcher<View>) = onView(matcher).inRoot(isDialog())

    private fun withDialog(minFileAgeMs: Long, block: (AutoUploadConfigurationTestFragment) -> Unit) {
        launchActivity<TestActivity>().use { scenario ->
            val host = AutoUploadConfigurationTestFragment()
            scenario.onActivity { activity ->
                activity.supportFragmentManager.beginTransaction().add(host, null).commitNow()
                AutoUploadPreferenceDialogFragment.newInstance(createFolder(minFileAgeMs))
                    .showNow(host.childFragmentManager, null)
            }

            block(host)
        }
    }

    private fun createFolder(minFileAgeMs: Long) = AutoUploadFolder(
        1,
        "/sdcard/DCIM/",
        "/InstantUpload/",
        isWifiOnly = true,
        isChargingOnly = false,
        alsoUploadExistingFiles = false,
        isSubfolderByDate = false,
        account = user.accountName,
        uploadAction = FileUploadWorker.LOCAL_BEHAVIOUR_FORGET,
        nameCollisionPolicyInt = NameCollisionPolicy.ASK_USER.serialize(),
        uploadMinFileAgeMs = minFileAgeMs,
        enabled = true,
        timestampMs = 0,
        type = MediaFolderType.IMAGE,
        isHidden = false,
        subfolderRule = SubFolderRule.YEAR_MONTH,
        isExcludeHidden = false,
        lastScanTimestampMs = AutoUploadFolder.NOT_SCANNED_YET
    )
}
