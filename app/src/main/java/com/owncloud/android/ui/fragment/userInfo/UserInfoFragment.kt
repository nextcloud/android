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
package com.owncloud.android.ui.fragment.userInfo

import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.webkit.URLUtil
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.MenuProvider
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.nextcloud.client.account.User
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.client.di.Injectable
import com.nextcloud.utils.GlideHelper
import com.nextcloud.utils.avatar.AvatarGenerator
import com.nextcloud.utils.extensions.getParcelableArgument
import com.nextcloud.utils.extensions.getTypedActivity
import com.owncloud.android.R
import com.owncloud.android.databinding.FragmentUserInfoBinding
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.lib.common.OwnCloudClientFactory
import com.owncloud.android.lib.common.UserInfo
import com.owncloud.android.lib.common.accounts.AccountUtils
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.users.GetUserInfoRemoteOperation
import com.owncloud.android.ui.activity.drawer.DrawerActivity
import com.owncloud.android.ui.adapter.UserInfoAdapter
import com.owncloud.android.ui.dialog.AccountRemovalDialog
import com.owncloud.android.ui.fragment.userInfo.util.hasNoContactDetails
import com.owncloud.android.ui.fragment.userInfo.util.toDetailSections
import com.owncloud.android.utils.theme.ViewThemeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

class UserInfoFragment :
    Fragment(),
    MenuProvider,
    Injectable {

    @Inject
    lateinit var viewThemeUtils: ViewThemeUtils

    @Inject
    lateinit var accountManager: UserAccountManager

    @Inject
    lateinit var storageManager: FileDataStorageManager

    @Inject
    lateinit var avatarGenerator: AvatarGenerator

    private var binding: FragmentUserInfoBinding? = null
    private lateinit var displayedUser: User
    private var userInfo: UserInfo? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val binding = FragmentUserInfoBinding.inflate(inflater, container, false)
        this.binding = binding

        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val extras = activity?.intent?.extras
        val user = extras?.getParcelableArgument(KEY_ACCOUNT, User::class.java)
        if (extras == null || user == null) {
            activity?.finish()
            return
        }

        displayedUser = user
        val initialUserInfo = userInfo
            ?: savedInstanceState?.getParcelableArgument(KEY_USER_DATA, UserInfo::class.java)
            ?: extras.getParcelableArgument(KEY_USER_DATA, UserInfo::class.java)
        userInfo = initialUserInfo

        requireActivity().addMenuProvider(this, viewLifecycleOwner, Lifecycle.State.RESUMED)

        showUserInfo(initialUserInfo)
        if (initialUserInfo == null) {
            showLoading()
            fetchUserInfo()
        }

        showHeaderBackground()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        userInfo?.let { outState.putParcelable(KEY_USER_DATA, it) }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        binding = null
    }

    override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
        menuInflater.inflate(R.menu.item_account, menu)
    }

    override fun onPrepareMenu(menu: Menu) {
        if (accountManager.user == displayedUser) {
            menu.findItem(R.id.action_open_account).isVisible = false
        }
    }

    override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
        when (menuItem.itemId) {
            R.id.action_open_account -> getTypedActivity(DrawerActivity::class.java)?.accountClicked(displayedUser)
            R.id.action_delete_account ->
                AccountRemovalDialog.newInstance(displayedUser).show(parentFragmentManager, AccountRemovalDialog.TAG)
            else -> return false
        }

        return true
    }

    private fun showLoading() {
        val binding = binding ?: return
        binding.userinfoList.isVisible = false
        binding.emptyList.emptyListView.isVisible = false
    }

    private fun showEmptyListMessage(
        @StringRes headline: Int,
        @StringRes message: Int,
        @DrawableRes icon: Int
    ) {
        val binding = binding ?: return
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
        val backgroundView = binding?.userinfoBackground ?: return
        val backgroundUrl = storageManager.getCapability(displayedUser.accountName).serverBackground ?: return

        if (!URLUtil.isValidUrl(backgroundUrl)) {
            backgroundView.setImageDrawable(viewThemeUtils.platform.getPrimaryColorDrawable(backgroundView.context))
            return
        }

        GlideHelper.loadIntoTarget(
            requireActivity(),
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
        val binding = binding ?: return
        showAccountHeader(binding, info)
        if (info == null) return

        if (info.hasNoContactDetails()) {
            showEmptyListMessage(
                R.string.userinfo_no_info_headline,
                R.string.userinfo_no_info_text,
                R.drawable.ic_user_outline
            )
            return
        }

        val context = requireContext()
        binding.emptyList.emptyListView.isVisible = false
        binding.userinfoList.adapter = UserInfoAdapter(context, info.toDetailSections(context), viewThemeUtils)
        binding.loadingContent.isVisible = false
        binding.userinfoList.isVisible = true
    }

    private fun showAccountHeader(binding: FragmentUserInfoBinding, info: UserInfo?) {
        binding.userinfoUsername.text = displayedUser.accountName
        binding.userinfoIcon.tag = displayedUser.accountName
        getTypedActivity(DrawerActivity::class.java)?.let { drawerActivity ->
            avatarGenerator.setAccountAvatar(
                displayedUser,
                drawerActivity,
                resources.getDimension(R.dimen.user_icon_radius),
                binding.userinfoIcon
            )
        }
        binding.userinfoFullName.text = info?.displayName?.takeIf { it.isNotEmpty() } ?: accountDisplayName()
    }

    @Suppress("DEPRECATION")
    private fun accountDisplayName(): String? = try {
        displayedUser.toOwnCloudAccount().displayName
    } catch (e: Exception) {
        Log_OC.w(TAG, "Account not found right after being read; using account name instead")
        UserAccountManager.getUsername(displayedUser)
    }

    private fun fetchUserInfo() {
        val viewLifecycle = viewLifecycleOwner.lifecycle
        viewLifecycleOwner.lifecycleScope.launch {
            val result = requestUserInfo() ?: return@launch
            if (!viewLifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch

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
            Log_OC.d(TAG, result.getLogMessage(requireContext()))
        }
    }

    private suspend fun requestUserInfo(): RemoteOperationResult<UserInfo>? {
        val context = requireContext().applicationContext

        return withContext(Dispatchers.IO) {
            val client = try {
                OwnCloudClientFactory.createNextcloudClient(displayedUser, context)
            } catch (e: AccountUtils.AccountNotFoundException) {
                Log_OC.e(TAG, "Account not found, cannot fetch user info", e)
                return@withContext null
            }

            GetUserInfoRemoteOperation().execute(client)
        }
    }

    companion object {
        const val KEY_ACCOUNT = "ACCOUNT"
        const val KEY_USER_DATA = "USER_DATA"

        private const val TAG = "UserInfoFragment"
    }
}
