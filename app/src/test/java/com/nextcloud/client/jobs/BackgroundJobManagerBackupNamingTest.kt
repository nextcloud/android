/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.client.jobs

import androidx.lifecycle.MutableLiveData
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import com.nextcloud.client.account.User
import com.nextcloud.client.core.Clock
import com.nextcloud.client.preferences.AppPreferences
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class BackgroundJobManagerBackupNamingTest {

    @Test
    fun backupJobsUseUserScopedUniqueWorkNames() {
        val workManager: WorkManager = mock()
        val clock: Clock = mock()
        val preferences: AppPreferences = mock()
        val userA: User = mock()
        val userB: User = mock()
        whenever(workManager.getWorkInfosForUniqueWorkFlow(any())).thenReturn(emptyFlow())
        whenever(workManager.getWorkInfoByIdLiveData(any())).thenReturn(MutableLiveData())
        whenever(userA.accountName).thenReturn("alice@example.com")
        whenever(userB.accountName).thenReturn("bob@example.com")

        val manager = BackgroundJobManagerImpl(workManager, clock, preferences)

        manager.schedulePeriodicContactsBackup(userA)
        manager.schedulePeriodicContactsBackup(userB)
        manager.schedulePeriodicCalendarBackup(userA)
        manager.schedulePeriodicCalendarBackup(userB)
        manager.startImmediateContactsBackup(userA)
        manager.startImmediateCalendarBackup(userB)

        verify(workManager).enqueueUniquePeriodicWork(
            eq("name:periodic_contacts_backup alice@example.com"),
            eq(ExistingPeriodicWorkPolicy.KEEP),
            any<PeriodicWorkRequest>()
        )
        verify(workManager).enqueueUniquePeriodicWork(
            eq("name:periodic_contacts_backup bob@example.com"),
            eq(ExistingPeriodicWorkPolicy.KEEP),
            any<PeriodicWorkRequest>()
        )
        verify(workManager).enqueueUniquePeriodicWork(
            eq("name:periodic_calendar_backup alice@example.com"),
            eq(ExistingPeriodicWorkPolicy.KEEP),
            any<PeriodicWorkRequest>()
        )
        verify(workManager).enqueueUniquePeriodicWork(
            eq("name:periodic_calendar_backup bob@example.com"),
            eq(ExistingPeriodicWorkPolicy.KEEP),
            any<PeriodicWorkRequest>()
        )
        verify(workManager).enqueueUniqueWork(
            eq("name:immediate_contacts_backup alice@example.com"),
            eq(ExistingWorkPolicy.KEEP),
            any<OneTimeWorkRequest>()
        )
        verify(workManager).enqueueUniqueWork(
            eq("name:immediate_calendar_backup bob@example.com"),
            eq(ExistingWorkPolicy.KEEP),
            any<OneTimeWorkRequest>()
        )
    }
}
