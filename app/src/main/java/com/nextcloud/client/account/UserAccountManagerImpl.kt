/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2023-2024 TSI-mc <surinder.kumar@t-systems.com>
 * SPDX-FileCopyrightText: 2019 Chris Narkiewicz <hello@ezaquarii.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.nextcloud.client.account

import android.accounts.Account
import android.accounts.AccountManager
import android.accounts.AuthenticatorException
import android.accounts.OperationCanceledException
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.nextcloud.android.common.core.utils.AccountNameUtils
import com.nextcloud.client.onboarding.FirstRunActivity
import com.nextcloud.utils.ResultParser
import com.nextcloud.utils.extensions.isAnonymous
import com.nmc.android.ui.LauncherActivity
import com.owncloud.android.MainApp
import com.owncloud.android.R
import com.owncloud.android.authentication.AuthenticatorActivity
import com.owncloud.android.datamodel.ArbitraryDataProviderImpl
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.OwnCloudAccount
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.OwnCloudClientFactory
import com.owncloud.android.lib.common.OwnCloudClientManagerFactory
import com.owncloud.android.lib.common.accounts.AccountUtils
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.status.OwnCloudVersion
import com.owncloud.android.lib.resources.users.GetUserInfoRemoteOperation
import java.io.IOException
import java.net.URI
import java.util.Optional
import javax.inject.Inject

@Suppress("TooManyFunctions")
class UserAccountManagerImpl @Inject constructor(
    private val context: Context,
    private val accountManager: AccountManager
) : UserAccountManager {

    private val preferences: SharedPreferences
        get() = PreferenceManager.getDefaultSharedPreferences(context)

    private val anonymousAccount: Account
        get() = Account(ANONYMOUS_ACCOUNT_NAME, context.getString(R.string.anonymous_account_type))

    override val accounts: Array<Account>
        get() = accountManager.getAccountsByType(MainApp.getAccountType(context))

    override val allUsers: List<User>
        get() = accounts.mapNotNull(::createUserFromAccount)

    override val anonymousUser: User
        get() = AnonymousUser.fromContext(context)

    override val currentOwnCloudAccount: OwnCloudAccount?
        get() = try {
            OwnCloudAccount(currentAccount, context)
        } catch (_: AccountUtils.AccountNotFoundException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    override fun removeAllAccounts() {
        accounts.forEach { accountManager.removeAccount(it, null, null, null) }
    }

    override fun removeUser(user: User): Boolean = try {
        accountManager.removeAccount(user.toPlatformAccount(), null, null, null)
            .result
            .getBoolean(AccountManager.KEY_BOOLEAN_RESULT)
    } catch (_: OperationCanceledException) {
        false
    } catch (_: AuthenticatorException) {
        false
    } catch (_: IOException) {
        false
    }

    override fun exists(account: Account?): Boolean = try {
        isRegistered(account)
    } catch (e: Exception) {
        Log_OC.d(TAG, "Exception caught at UserAccountManagerImpl.exists(): $e")
        false
    }

    private fun isRegistered(account: Account?): Boolean {
        if (account == null) {
            Log_OC.d(TAG, "account is null")
            return false
        }

        val nextcloudAccounts = accounts
        if (nextcloudAccounts.isEmpty()) {
            Log_OC.d(TAG, "nextcloudAccounts are empty")
            return false
        }

        if (account.name.isEmpty()) {
            Log_OC.d(TAG, "account name is empty")
            return false
        }

        val username = AccountNameUtils.getUserPart(account.name)
        val hostAndPort = AccountNameUtils.getServerPart(account.name)
        if (hostAndPort.isEmpty() || username.isEmpty()) {
            Log_OC.d(TAG, "hostAndPort or username is empty")
            return false
        }

        return nextcloudAccounts.any {
            it.name.isNotEmpty() &&
                hostAndPort == AccountNameUtils.getServerPart(it.name) &&
                username.equals(AccountNameUtils.getUserPart(it.name), ignoreCase = true)
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getCurrentAccount(): Account {
        val ocAccounts = accounts
        val selectedAccountName = preferences.getString(PREF_SELECT_OC_ACCOUNT, null)

        return ocAccounts.firstOrNull { it.name == selectedAccountName }
            ?: firstAccountNotPendingForRemoval(ocAccounts)
            ?: ocAccounts.firstOrNull()
            ?: anonymousAccount
    }

    private fun firstAccountNotPendingForRemoval(accounts: Array<Account>): Account? {
        if (accounts.isEmpty()) return null

        val arbitraryDataProvider = ArbitraryDataProviderImpl(context)

        return accounts.firstOrNull {
            !arbitraryDataProvider.getBooleanValue(it.name, UserAccountManager.PENDING_FOR_REMOVAL)
        }
    }

    private fun createUserFromAccount(account: Account): User? {
        if (account.isAnonymous(context)) return null

        val ownCloudAccount = try {
            OwnCloudAccount(account, context)
        } catch (_: Exception) {
            return null
        }

        val serverVersion = accountManager.readServerVersion(account)
        val serverAddress = accountManager.getUserData(account, AccountUtils.Constants.KEY_OC_BASE_URL)
        if (serverAddress.isNullOrEmpty()) return AnonymousUser.fromContext(context)

        return RegisteredUser(account, ownCloudAccount, Server(URI.create(serverAddress), serverVersion))
    }

    override fun getUser(): User = createUserFromAccount(currentAccount) ?: anonymousUser

    override fun getUser(accountName: CharSequence?): Optional<User> {
        if (accountName == null) return Optional.empty()

        return Optional.ofNullable(createUserFromAccount(getAccountByName(accountName.toString())))
    }

    override fun createOwncloudClient(): OwnCloudClient? = createOwncloudClient(currentAccount.name)

    @Suppress("DEPRECATION")
    override fun createOwncloudClient(accountName: String): OwnCloudClient? {
        val user = getUser(accountName).orElse(null)
        if (user == null || user.isAnonymous) {
            Log_OC.e(TAG, "account is not registered, cannot create client for: $accountName")
            return null
        }

        return try {
            val result = OwnCloudClientFactory.createOwnCloudClient(user.toPlatformAccount(), context)
            Log_OC.i(TAG, "client created")
            result
        } catch (e: AccountUtils.AccountNotFoundException) {
            Log_OC.e(TAG, "account removed while creating client for: $accountName", e)
            null
        } catch (e: Exception) {
            Log_OC.e(TAG, "cannot create client: ", e)
            null
        }
    }

    override fun getAccountByName(name: String?): Account = accounts.firstOrNull { it.name == name } ?: anonymousAccount

    override fun setCurrentOwnCloudAccount(accountName: String?): Boolean {
        if (accountName == null || accounts.none { it.name == accountName }) return false

        saveSelectedAccountName(accountName)

        return true
    }

    override fun setCurrentOwnCloudAccount(user: User?): Boolean {
        val selectedUser = user?.let { chosenUser -> allUsers.firstOrNull { chosenUser.nameEquals(it) } }
            ?: return false

        saveSelectedAccountName(selectedUser.accountName)

        return true
    }

    override fun resetOwnCloudAccount() {
        saveSelectedAccountName(null)
    }

    private fun saveSelectedAccountName(accountName: String?) {
        preferences.edit { putString(PREF_SELECT_OC_ACCOUNT, accountName) }
    }

    private fun AccountManager.readServerVersion(account: Account): OwnCloudVersion =
        getUserData(account, AccountUtils.Constants.KEY_OC_VERSION)?.let { OwnCloudVersion(it) }
            ?: MainApp.MINIMUM_SUPPORTED_SERVER_VERSION

    override fun userOwnsFile(file: OCFile, user: User): Boolean {
        val ownerId = file.ownerId
        if (ownerId.isNullOrEmpty()) return true

        val userId = accountManager.getUserData(user.toPlatformAccount(), AccountUtils.Constants.KEY_USER_ID)
        if (userId.isNullOrEmpty()) return !file.isSharedWithMe

        return ownerId.equals(userId, ignoreCase = true)
    }

    override fun migrateUserId(): Boolean {
        val operation = GetUserInfoRemoteOperation()
        val failedCount = accounts.count { isUserIdMissing(it) && !storeRemoteUserId(it, operation) }

        return failedCount == 0
    }

    private fun isUserIdMissing(account: Account): Boolean =
        accountManager.getUserData(account, AccountUtils.Constants.KEY_USER_ID).isNullOrEmpty()

    private fun storeRemoteUserId(account: Account, operation: GetUserInfoRemoteOperation): Boolean {
        val (userId, displayName) = try {
            val client = OwnCloudClientManagerFactory.getDefaultSingleton()
                .getNextcloudClientFor(OwnCloudAccount(account, context), context)
            val result = operation.execute(client)
            val userInfo = ResultParser.resultData(result)
            if (userInfo == null) {
                Log_OC.e(TAG, "Error while getting username for account: ${account.name}")
                return false
            }

            userInfo.id to userInfo.displayName
        } catch (e: Exception) {
            Log_OC.e(TAG, "Error while getting username: ${e.message}")
            return false
        }

        accountManager.setUserData(account, AccountUtils.Constants.KEY_DISPLAY_NAME, displayName)
        accountManager.setUserData(account, AccountUtils.Constants.KEY_USER_ID, userId)

        return true
    }

    override fun startAccountCreation(activity: Activity) {
        if (activity is LauncherActivity || activity is FirstRunActivity) return

        val intent = Intent(context, AuthenticatorActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }

        context.startActivity(intent)
    }

    companion object {
        private val TAG = UserAccountManagerImpl::class.java.simpleName
        private const val PREF_SELECT_OC_ACCOUNT = "select_oc_account"
        private const val ANONYMOUS_ACCOUNT_NAME = "Anonymous"

        @JvmStatic
        fun fromContext(context: Context): UserAccountManagerImpl =
            UserAccountManagerImpl(context, AccountManager.get(context))
    }
}
