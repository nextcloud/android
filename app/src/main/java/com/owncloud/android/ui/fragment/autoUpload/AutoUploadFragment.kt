/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.fragment.autoUpload

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.client.core.Clock
import com.nextcloud.client.device.PowerManagementService
import com.nextcloud.client.jobs.BackgroundJobManager
import com.nextcloud.client.network.ConnectivityService
import com.nextcloud.client.preferences.AppPreferences
import com.nextcloud.ui.component.powerSettings.PowerSettingsBanners
import com.nextcloud.utils.extensions.getTypedActivity
import com.nextcloud.utils.extensions.setVisibleIf
import com.owncloud.android.R
import com.owncloud.android.databinding.FragmentAutoUploadBinding
import com.owncloud.android.databinding.StoragePermissionWarningBannerBinding
import com.owncloud.android.datamodel.AutoUploadFolderProvider
import com.owncloud.android.ui.adapter.storagePermissionBanner.setup
import com.owncloud.android.ui.decoration.MediaGridItemDecoration
import com.owncloud.android.ui.dialog.AutoUploadFolderConfigurationListener
import com.owncloud.android.ui.dialog.AutoUploadPreferenceDialogFragment
import com.owncloud.android.ui.dialog.parcel.AutoUploadFolderParcelable
import com.owncloud.android.ui.fragment.autoUpload.adapter.AutoUploadFolderAdapter
import com.owncloud.android.ui.fragment.autoUpload.data.AutoUploadDisplayItemFactory
import com.owncloud.android.ui.fragment.autoUpload.data.AutoUploadItemsLoader
import com.owncloud.android.ui.fragment.autoUpload.data.AutoUploadPersistence
import com.owncloud.android.ui.fragment.autoUpload.handler.AutoUploadClickHandler
import com.owncloud.android.ui.fragment.autoUpload.handler.AutoUploadPickers
import com.owncloud.android.ui.fragment.autoUpload.handler.AutoUploadIntentHandler
import com.owncloud.android.ui.fragment.autoUpload.ui.AutoUploadDialogs
import com.owncloud.android.ui.fragment.autoUpload.ui.AutoUploadEmptyContent
import com.owncloud.android.ui.fragment.autoUpload.ui.AutoUploadMenuProvider
import com.owncloud.android.ui.navigation.NavigatorActivity
import com.owncloud.android.utils.PermissionUtil
import com.owncloud.android.utils.theme.ServerBranding
import com.owncloud.android.utils.theme.ViewThemeUtils
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds

class AutoUploadFragment :
    Fragment(),
    AutoUploadFolderConfigurationListener {

    @Inject lateinit var powerManagementService: PowerManagementService

    @Inject lateinit var clock: Clock

    @Inject lateinit var syncedFolderProvider: AutoUploadFolderProvider

    @Inject lateinit var userAccountManager: UserAccountManager

    @Inject lateinit var backgroundJobManager: BackgroundJobManager

    @Inject lateinit var connectivityService: ConnectivityService

    @Inject lateinit var viewThemeUtils: ViewThemeUtils

    @Inject lateinit var serverBranding: ServerBranding

    @Inject lateinit var preferences: AppPreferences

    lateinit var adapter: AutoUploadFolderAdapter

    private var binding: FragmentAutoUploadBinding? = null
    private var powerSettingsBanners: PowerSettingsBanners? = null
    private var emptyContent: AutoUploadEmptyContent? = null
    private lateinit var itemsLoader: AutoUploadItemsLoader
    private lateinit var dialogs: AutoUploadDialogs
    private lateinit var clickHandler: AutoUploadClickHandler

    private val maxSwipeRefreshInterval = 4.seconds
    private var swipeRefreshTimeoutJob: Job? = null

    private val intentHandler = AutoUploadIntentHandler()

    private val folderPickers = AutoUploadPickers(this) {
        childFragmentManager.findFragmentByTag(AutoUploadClickHandler.AUTO_UPLOAD_PREFERENCE_DIALOG_TAG)
            as? AutoUploadPreferenceDialogFragment
    }

    private val navigatorActivity: NavigatorActivity?
        get() = getTypedActivity(NavigatorActivity::class.java)

    // region Lifecycle
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intentHandler.readMediaFolder(activity?.intent)
        val activity = navigatorActivity ?: return
        if (savedInstanceState == null) {
            intentHandler.handleNotification(activity, userAccountManager)
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val binding = FragmentAutoUploadBinding.inflate(inflater, container, false)
        this.binding = binding
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val activity = navigatorActivity ?: return
        val binding = binding ?: return

        setupHelpers(activity)
        PermissionUtil.requestStoragePermissionIfNeeded(activity, preferences)
        setupList(activity, binding)
        if (serverBranding.themingEnabled()) {
            activity.theme.applyStyle(R.style.FallbackThemingTheme, true)
        }
        addMenuProvider(activity)
    }

    override fun onResume() {
        super.onResume()
        val activity = navigatorActivity ?: return
        val binding = binding ?: return

        setupStoragePermissionWarningBanner(activity, binding)
        PermissionUtil.dismissStoragePermissionDialogFragment(activity)
        if (PermissionUtil.checkStoragePermission(activity)) {
            loadIfEmpty(activity)
        }
        powerSettingsBanners?.bind(binding.powerSettingsBanners)
    }

    override fun onDestroyView() {
        powerSettingsBanners?.unregister(requireContext())
        powerSettingsBanners = null
        emptyContent = null
        super.onDestroyView()
        binding = null
    }
    // endregion

    // region AutoUploadFolderConfigurationListener
    override fun onSaveAutoUploadFolderConfiguration(syncedFolder: AutoUploadFolderParcelable) {
        clickHandler.onSaveAutoUploadFolderPreference(syncedFolder)
    }

    override fun onCancelAutoUploadFolderConfiguration() = Unit

    override fun onDeleteAutoUploadFolderConfiguration(syncedFolder: AutoUploadFolderParcelable) {
        clickHandler.onDeleteAutoUploadFolderPreference(syncedFolder)
    }

    override fun onRemoteFolderPickerRequested() {
        folderPickers.pickRemoteFolder()
    }

    override fun onLocalFolderPickerRequested() {
        folderPickers.pickLocalFolder()
    }
    // endregion

    @VisibleForTesting
    fun buildPowerCheckDialog(): AlertDialog = dialogs.buildPowerCheckDialog()

    @VisibleForTesting
    fun showPowerCheckDialog() {
        buildPowerCheckDialog().show()
    }

    // region Setup
    private fun setupHelpers(activity: NavigatorActivity) {
        val itemFactory = AutoUploadDisplayItemFactory(
            clock,
            getItemsDisplayedPerFolder(),
            getString(R.string.instant_upload_path)
        )
        val persistence = AutoUploadPersistence(syncedFolderProvider, backgroundJobManager)
        itemsLoader = AutoUploadItemsLoader(syncedFolderProvider, itemFactory, preferences)
        dialogs = AutoUploadDialogs(this, viewThemeUtils, syncedFolderProvider, backgroundJobManager)
        clickHandler = AutoUploadClickHandler(
            this,
            itemFactory,
            persistence,
            dialogs,
            preferences,
            getAdapter = { adapter },
            onItemVisibilityChanged = { emptyContent?.checkAndShowEmptyListContent() }
        )
        powerSettingsBanners = PowerSettingsBanners(
            activity,
            powerManagementService,
            syncedFolderProvider,
            backgroundJobManager,
            lifecycleScope,
            viewThemeUtils
        )
    }

    private fun setupList(activity: NavigatorActivity, binding: FragmentAutoUploadBinding) {
        val gridWidth = resources.getInteger(R.integer.media_grid_width)
        adapter = AutoUploadFolderAdapter(
            lifecycleScope,
            activity,
            clock,
            clickHandler,
            resources.getBoolean(R.bool.syncedFolder_light),
            viewThemeUtils,
            powerManagementService,
            connectivityService
        )
        powerSettingsBanners?.register(activity, binding.powerSettingsBanners)
        emptyContent = AutoUploadEmptyContent(binding, adapter, viewThemeUtils)

        val layoutManager = GridLayoutManager(activity, gridWidth)
        adapter.setLayoutManager(layoutManager)
        binding.list.run {
            addItemDecoration(MediaGridItemDecoration(resources.getDimensionPixelSize(R.dimen.media_grid_spacing)))
            this.layoutManager = layoutManager
            adapter = this@AutoUploadFragment.adapter
        }

        binding.swipeRefreshLayout.setOnRefreshListener {
            load(activity)
            stopSwipeRefreshAfterTimeout()
        }
    }

    private fun addMenuProvider(activity: NavigatorActivity) {
        val menuProvider = AutoUploadMenuProvider(
            onCreateCustomFolder = { onCreateCustomFolderClick() },
            onDeleteAllUploaded = { onDeleteAllUploadedClick() }
        )
        activity.addMenuProvider(menuProvider, viewLifecycleOwner, Lifecycle.State.RESUMED)
    }

    private fun setupStoragePermissionWarningBanner(activity: NavigatorActivity, binding: FragmentAutoUploadBinding) {
        val banner = binding.storagePermissionWarningBanner.root
        StoragePermissionWarningBannerBinding.bind(banner).setup(
            activity,
            R.string.storage_permission_banner_auto_upload_text
        )
        banner.setVisibleIf(!PermissionUtil.checkStoragePermission(activity))
    }
    // endregion

    // region Menu Actions
    private fun onCreateCustomFolderClick() {
        val activity = navigatorActivity ?: return
        clickHandler.onCreateCustomFolderClick(activity, activity.account.name)
    }

    private fun onDeleteAllUploadedClick() {
        val user = navigatorActivity?.user?.orElse(null) ?: return
        clickHandler.onDeleteAllUploadedClick(user)
    }
    // endregion

    // region Loading
    private fun getItemsDisplayedPerFolder(): Int = resources.getInteger(R.integer.media_grid_width) * 2

    private fun loadIfEmpty(activity: NavigatorActivity) {
        if (adapter.itemCount > 0) {
            return
        }

        emptyContent?.showLoadingContent()

        load(activity)
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun load(activity: NavigatorActivity) {
        val perFolderMediaItemLimit = getItemsDisplayedPerFolder()
        val newItemAccountName = activity.account.name

        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val currentAccountName = userAccountManager.user.accountName
            val items = itemsLoader.load(activity, perFolderMediaItemLimit, currentAccountName, newItemAccountName)

            withContext(Dispatchers.Main) {
                adapter.setItems(items)
                emptyContent?.showList()
                openMediaFolderSettingsFromIntent()
                binding?.swipeRefreshLayout?.isRefreshing = false
            }
        }
    }

    private fun stopSwipeRefreshAfterTimeout() {
        swipeRefreshTimeoutJob?.cancel()
        swipeRefreshTimeoutJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(maxSwipeRefreshInterval)

            binding?.swipeRefreshLayout?.isRefreshing = false
        }
    }

    private fun openMediaFolderSettingsFromIntent() {
        val section = intentHandler.findMediaFolderSection(adapter) ?: return
        adapter.getItem(section)?.let(clickHandler::onSyncFolderSettingsClick)
    }
    // endregion
}
