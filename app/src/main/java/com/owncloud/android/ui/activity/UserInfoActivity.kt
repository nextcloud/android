/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2017-2020 Andy Scherzinger <info@andy-scherzinger>
 * SPDX-FileCopyrightText: 2020 Chris Narkiewicz <hello@ezaquarii.com>
 * SPDX-FileCopyrightText: 2020 Chawki Chouib <chouibc@gmail.com>
 * SPDX-FileCopyrightText: 2018 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2017 Mario Danic <mario@lovelyhq.com>
 * SPDX-FileCopyrightText: 2017 Nextcloud GmbH
 * SPDX-FileCopyrightText: 2025 TSI-mc <surinder.kumar@t-systems.com>
 * SPDX-FileCopyrightText: 2026 Daniele Verducci <daniele.verducci@ichibi.eu
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.activity

import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.webkit.URLUtil
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.nextcloud.client.account.User
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.client.di.Injectable
import com.nextcloud.utils.GlideHelper
import com.nextcloud.utils.extensions.getParcelableArgument
import com.nextcloud.utils.text.LinkFormatter
import com.owncloud.android.R
import com.owncloud.android.databinding.UserInfoLayoutBinding
import com.owncloud.android.lib.common.OwnCloudClientFactory
import com.owncloud.android.lib.common.UserInfo
import com.owncloud.android.lib.common.accounts.AccountUtils
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.users.GetUserInfoRemoteOperation
import com.owncloud.android.ui.activity.drawer.DrawerActivity
import com.owncloud.android.ui.adapter.UserInfoAdapter
import com.owncloud.android.ui.adapter.UserInfoAdapter.UserInfoDetailsItem
import com.owncloud.android.ui.dialog.AccountRemovalDialog
import com.owncloud.android.ui.events.TokenPushEvent
import com.owncloud.android.ui.navigation.model.ActionBarStyle
import com.owncloud.android.utils.PushUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode

class UserInfoActivity :
    DrawerActivity(),
    Injectable {

    private lateinit var binding: UserInfoLayoutBinding
    private lateinit var displayedUser: User
    private var userInfo: UserInfo? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        Log_OC.v(TAG, "onCreate() start")
        super.onCreate(savedInstanceState)

        val extras = intent.extras
        val user = extras?.getParcelableArgument(KEY_ACCOUNT, User::class.java)
        if (extras == null || user == null) {
            finish()
            return
        }

        displayedUser = user
        val initialUserInfo = savedInstanceState?.getParcelableArgument(KEY_USER_DATA, UserInfo::class.java)
            ?: extras.getParcelableArgument(KEY_USER_DATA, UserInfo::class.java)
        userInfo = initialUserInfo

        binding = UserInfoLayoutBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupActionBar()

        showUserInfo(initialUserInfo)
        if (initialUserInfo == null) {
            showLoading()
            fetchUserInfo()
        }

        showHeaderBackground()
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        if (accountManager.user == displayedUser) {
            menu.findItem(R.id.action_open_account).isVisible = false
        }

        return super.onPrepareOptionsMenu(menu)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.item_account, menu)

        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> onBackPressedDispatcher.onBackPressed()
            R.id.action_open_account -> accountClicked(displayedUser)
            R.id.action_delete_account -> openAccountRemovalDialog(displayedUser, supportFragmentManager)
            else -> return super.onOptionsItemSelected(item)
        }

        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        userInfo?.let { outState.putParcelable(KEY_USER_DATA, it) }
    }

    @Subscribe(threadMode = ThreadMode.BACKGROUND)
    fun onMessageEvent(event: TokenPushEvent) {
        PushUtils.pushRegistrationToServer(userAccountManager, preferences.pushToken)
    }

    private fun setupActionBar() {
        showActionBar(ActionBarStyle.Plain)

        val actionBar = supportActionBar ?: return
        actionBar.setDisplayHomeAsUpEnabled(true)
        actionBar.setDisplayShowHomeEnabled(true)
        viewThemeUtils.files.themeActionBar(this, actionBar)
    }

    private fun showLoading() {
        binding.userinfoList.isVisible = false
        binding.emptyList.emptyListView.isVisible = false
    }

    private fun showEmptyListMessage(
        @StringRes headline: Int,
        @StringRes message: Int,
        @DrawableRes icon: Int
    ) {
        with(binding.emptyList) {
            emptyListViewHeadline.setText(headline)
            emptyListViewText.setText(message)
            emptyListIcon.setImageResource(icon)

            emptyListView.isVisible = true
            emptyListIcon.isVisible = true
            emptyListViewText.isVisible = true
        }
        binding.userinfoList.isVisible = false
        binding.loadingContent.isVisible = false
    }

    private fun showHeaderBackground() {
        val backgroundUrl = getStorageManager().getCapability(displayedUser.accountName).serverBackground ?: return
        val backgroundView = binding.userinfoBackground

        if (!URLUtil.isValidUrl(backgroundUrl)) {
            backgroundView.setImageDrawable(viewThemeUtils.platform.getPrimaryColorDrawable(backgroundView.context))
            return
        }

        GlideHelper.loadIntoTarget(
            this,
            accountManager.currentOwnCloudAccount,
            backgroundUrl,
            createBackgroundTarget(backgroundView),
            R.drawable.background
        )
    }

    private fun createBackgroundTarget(backgroundView: ImageView) = object : CustomTarget<Drawable>() {
        override fun onResourceReady(resource: Drawable, transition: Transition<in Drawable>?) {
            showOverPrimaryColor(backgroundView, resource)
        }

        override fun onLoadFailed(errorDrawable: Drawable?) {
            val fallback = ResourcesCompat.getDrawable(backgroundView.resources, R.drawable.background, null) ?: return
            showOverPrimaryColor(backgroundView, fallback)
        }

        override fun onLoadCleared(placeholder: Drawable?) = Unit
    }

    private fun showOverPrimaryColor(imageView: ImageView, drawable: Drawable) {
        val primaryColor = viewThemeUtils.platform.getPrimaryColorDrawable(imageView.context)

        imageView.setImageDrawable(LayerDrawable(arrayOf(primaryColor, drawable)))
    }

    private fun showUserInfo(info: UserInfo?) {
        showAccountHeader(info)
        if (info == null) return

        if (info.hasNoContactDetails()) {
            showEmptyListMessage(
                R.string.userinfo_no_info_headline,
                R.string.userinfo_no_info_text,
                R.drawable.ic_user_outline
            )
            return
        }

        val sections = mapOf(
            UserInfoAdapter.SECTION_USERINFO to contactDetailItems(info),
            UserInfoAdapter.SECTION_GROUPS to groupItems(info)
        )
        binding.emptyList.emptyListView.isVisible = false
        binding.userinfoList.adapter = UserInfoAdapter(this, sections, viewThemeUtils)
        binding.loadingContent.isVisible = false
        binding.userinfoList.isVisible = true
    }

    private fun showAccountHeader(info: UserInfo?) {
        binding.userinfoUsername.text = displayedUser.accountName
        binding.userinfoIcon.tag = displayedUser.accountName
        avatarGenerator.setAccountAvatar(
            displayedUser,
            this,
            resources.getDimension(R.dimen.user_icon_radius),
            binding.userinfoIcon
        )
        binding.userinfoFullName.text = info?.displayName?.takeIf { it.isNotEmpty() } ?: accountDisplayName()
    }

    @Suppress("DEPRECATION")
    private fun accountDisplayName(): String? = try {
        displayedUser.toOwnCloudAccount().displayName
    } catch (e: Exception) {
        Log_OC.w(TAG, "Account not found right after being read; using account name instead")
        UserAccountManager.getUsername(displayedUser)
    }

    private fun UserInfo.hasNoContactDetails(): Boolean =
        listOf(phone, email, address, twitter, website).all { it.isNullOrEmpty() }

    private fun contactDetailItems(info: UserInfo): List<UserInfoDetailsItem> = listOfNotNull(
        detailItem(R.drawable.ic_phone, info.phone, R.string.user_info_phone),
        detailItem(R.drawable.ic_email, info.email, R.string.user_info_email),
        detailItem(R.drawable.ic_map_marker, info.address, R.string.user_info_address),
        detailItem(R.drawable.ic_web, LinkFormatter.removeScheme(info.website), R.string.user_info_website),
        detailItem(R.drawable.ic_twitter, LinkFormatter.formatHandle(info.twitter), R.string.user_info_twitter)
    )

    private fun groupItems(info: UserInfo): List<UserInfoDetailsItem> {
        val groups = info.groups ?: return emptyList()
        val sortedGroups = groups.sorted().joinToString(GROUP_SEPARATOR)

        return listOfNotNull(detailItem(R.drawable.ic_group, sortedGroups, R.string.user_info_groups))
    }

    private fun detailItem(
        @DrawableRes icon: Int,
        text: String?,
        @StringRes contentDescription: Int
    ): UserInfoDetailsItem? {
        if (text.isNullOrEmpty()) return null

        return UserInfoDetailsItem(icon, text, getString(contentDescription))
    }

    private fun fetchUserInfo() {
        lifecycleScope.launch {
            val result = requestUserInfo() ?: return@launch
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch

            val fetchedUserInfo = result.resultData
            if (result.isSuccess && fetchedUserInfo != null) {
                userInfo = fetchedUserInfo
                showUserInfo(fetchedUserInfo)
                return@launch
            }

            showEmptyListMessage(
                R.string.user_information_retrieval_error,
                R.string.user_information_retrieval_error_message,
                R.drawable.ic_list_empty_error
            )
            Log_OC.d(TAG, result.getLogMessage(this@UserInfoActivity))
        }
    }

    private suspend fun requestUserInfo(): RemoteOperationResult<UserInfo>? = withContext(Dispatchers.IO) {
        val client = try {
            OwnCloudClientFactory.createNextcloudClient(displayedUser, this@UserInfoActivity)
        } catch (e: AccountUtils.AccountNotFoundException) {
            Log_OC.e(TAG, "Account not found, cannot fetch user info", e)
            return@withContext null
        }

        GetUserInfoRemoteOperation().execute(client)
    }

    companion object {
        const val KEY_ACCOUNT = "ACCOUNT"
        const val KEY_USER_DATA = "USER_DATA"

        private val TAG = UserInfoActivity::class.java.simpleName
        private const val GROUP_SEPARATOR = ", "
        private const val ACCOUNT_REMOVAL_DIALOG_TAG = "dialog"

        fun openAccountRemovalDialog(user: User, fragmentManager: FragmentManager) {
            AccountRemovalDialog.newInstance(user).show(fragmentManager, ACCOUNT_REMOVAL_DIALOG_TAG)
        }
    }
}
