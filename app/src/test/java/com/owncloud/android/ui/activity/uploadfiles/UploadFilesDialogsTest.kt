/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.activity.uploadfiles

import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import com.nextcloud.utils.extensions.isDialogFragmentReady
import com.owncloud.android.ui.dialog.ConfirmationDialogFragment.ConfirmationDialogFragmentListener
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class UploadFilesDialogsTest {

    @Test
    fun isDialogFragmentReadyReturnsFalseWhenFragmentManagerStateIsSaved() {
        val activity: AppCompatActivity = mock()
        val fragmentManager: FragmentManager = mock()
        val fragment: Fragment = mock()

        whenever(activity.isFinishing).thenReturn(false)
        whenever(activity.isDestroyed).thenReturn(false)
        whenever(activity.supportFragmentManager).thenReturn(fragmentManager)
        whenever(fragmentManager.isStateSaved).thenReturn(true)
        whenever(fragment.isStateSaved).thenReturn(false)

        assertFalse(activity.isDialogFragmentReady(fragment))
    }

    @Test
    fun isDialogFragmentReadyReturnsTrueWhenActiveAndStateNotSaved() {
        val activity: AppCompatActivity = mock()
        val fragmentManager: FragmentManager = mock()
        val fragment: Fragment = mock()

        whenever(activity.isFinishing).thenReturn(false)
        whenever(activity.isDestroyed).thenReturn(false)
        whenever(activity.supportFragmentManager).thenReturn(fragmentManager)
        whenever(fragmentManager.isStateSaved).thenReturn(false)
        whenever(fragment.isStateSaved).thenReturn(false)

        assertTrue(activity.isDialogFragmentReady(fragment))
    }

    @Test
    fun dismissWaitDialogSkipsDismissWhenDialogIsNotAdded() {
        val activity: AppCompatActivity = mock()
        val dialogs = UploadFilesDialogs(activity)
        val waitDialog: DialogFragment = mock()
        whenever(waitDialog.isAdded).thenReturn(false)

        setWaitDialog(dialogs, waitDialog)
        dialogs.dismissWaitDialog()

        verify(waitDialog, never()).dismiss()
        verify(waitDialog, never()).dismissAllowingStateLoss()
    }

    @Test
    fun dismissWaitDialogDismissesAllowingStateLossWhenAdded() {
        val activity: AppCompatActivity = mock()
        val dialogs = UploadFilesDialogs(activity)
        val waitDialog: DialogFragment = mock()
        whenever(waitDialog.isAdded).thenReturn(true)

        setWaitDialog(dialogs, waitDialog)
        dialogs.dismissWaitDialog()

        verify(waitDialog).dismissAllowingStateLoss()
    }

    @Test
    fun showQueryToMoveDialogSkipsShowWhenStateIsSaved() {
        val activity: AppCompatActivity = mock()
        val fragmentManager: FragmentManager = mock()
        val listener: ConfirmationDialogFragmentListener = mock()

        whenever(activity.isFinishing).thenReturn(false)
        whenever(activity.isDestroyed).thenReturn(false)
        whenever(activity.supportFragmentManager).thenReturn(fragmentManager)
        whenever(fragmentManager.isStateSaved).thenReturn(true)
        whenever(activity.getString(any())).thenReturn("Nextcloud")

        val dialogs = UploadFilesDialogs(activity)
        dialogs.showQueryToMoveDialog(listener)

        verify(fragmentManager, never()).beginTransaction()
    }

    private fun setWaitDialog(dialogs: UploadFilesDialogs, dialog: DialogFragment) {
        val field = UploadFilesDialogs::class.java.getDeclaredField("waitDialog")
        field.isAccessible = true
        field.set(dialogs, dialog)
    }
}
