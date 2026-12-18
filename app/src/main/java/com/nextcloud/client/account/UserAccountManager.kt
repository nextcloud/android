/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2019 Chris Narkiewicz <hello@ezaquarii.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.nextcloud.client.account

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import android.content.Context
import com.nextcloud.android.common.core.utils.AccountNameUtils
import com.owncloud.android.MainApp
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.OwnCloudAccount
import com.owncloud.android.lib.common.accounts.AccountUtils
import com.owncloud.android.lib.resources.status.OwnCloudVersion
import java.util.Optional

interface UserAccountManager : CurrentAccountProvider {
    val context: Context?

    val currentOwnCloudAccount: OwnCloudAccount?

    val accounts: Array<Account>

    val allUsers: List<User>

    val anonymousUser: User

    fun removeAllAccounts()

    fun removeUser(user: User): Boolean

    fun getUser(accountName: CharSequence?): Optional<User>

    fun exists(account: Account?): Boolean

    fun migrateUserId(): Boolean

    fun getAccountByName(name: String?): Account

    fun setCurrentOwnCloudAccount(accountName: String?): Boolean

    fun setCurrentOwnCloudAccount(user: User?): Boolean

    @Deprecated("Use User.server.version")
    fun getServerVersion(account: Account?): OwnCloudVersion

    fun resetOwnCloudAccount()

    @Deprecated("Use userOwnsFile(OCFile, User)")
    fun accountOwnsFile(file: OCFile, account: Account?): Boolean

    fun userOwnsFile(file: OCFile, user: User): Boolean

    fun startAccountCreation(activity: Activity?)

    companion object {
        const val ACCOUNT_VERSION: Int = 1
        const val ACCOUNT_VERSION_WITH_PROPER_ID: Int = 2
        const val ACCOUNT_USES_STANDARD_PASSWORD: String = "ACCOUNT_USES_STANDARD_PASSWORD"
        const val PENDING_FOR_REMOVAL: String = "PENDING_FOR_REMOVAL"

        @JvmStatic
        fun getUsername(user: User): String = AccountNameUtils.getUserPart(user.accountName)

        @JvmStatic
        fun getDisplayName(user: User): String? = AccountManager.get(MainApp.getAppContext())
            .getUserData(user.toPlatformAccount(), AccountUtils.Constants.KEY_DISPLAY_NAME)
    }
}
