/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.client.di

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.client.preferences.AppPreferences
import com.nextcloud.client.preferences.AppPreferencesImpl
import com.owncloud.android.datamodel.ArbitraryDataProvider
import dagger.Module
import dagger.Provides
import kotlinx.coroutines.CoroutineScope
import javax.inject.Singleton

@Module
class PreferencesModule {

    @Provides
    @Singleton
    fun sharedPreferences(context: Context): SharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)

    @Provides
    @Singleton
    fun appPreferences(
        context: Context,
        sharedPreferences: SharedPreferences,
        userAccountManager: UserAccountManager,
        arbitraryDataProvider: ArbitraryDataProvider,
        @ApplicationScope applicationScope: CoroutineScope
    ): AppPreferences = AppPreferencesImpl(
        context,
        sharedPreferences,
        userAccountManager,
        arbitraryDataProvider,
        applicationScope
    )
}
