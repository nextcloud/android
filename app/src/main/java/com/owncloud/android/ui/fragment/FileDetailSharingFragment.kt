/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.fragment

import android.Manifest
import android.accounts.AccountManager
import android.app.Activity
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import android.widget.ImageView
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.VisibleForTesting
import androidx.appcompat.widget.SearchView
import androidx.core.view.size
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.button.MaterialButton
import com.nextcloud.android.common.ui.network.auth.ServerCredentials
import com.nextcloud.android.common.ui.share.initShareScreen
import com.nextcloud.android.common.ui.theme.utils.ColorRole
import com.nextcloud.client.account.User
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.client.di.Injectable
import com.nextcloud.client.network.ClientFactory
import com.nextcloud.client.utils.IntentUtil
import com.nextcloud.utils.SnackbarUtil
import com.nextcloud.utils.avatar.AvatarGenerationListener
import com.nextcloud.utils.avatar.AvatarGenerator
import com.nextcloud.utils.extensions.getParcelableArgument
import com.nextcloud.utils.extensions.mergeDistinctByToken
import com.nextcloud.utils.extensions.setVisibleIf
import com.nextcloud.utils.extensions.supportsUnifiedShare
import com.nextcloud.utils.extensions.toServerCredentials
import com.nextcloud.utils.mdm.MDMConfig.shareViaUser
import com.owncloud.android.R
import com.owncloud.android.databinding.FileDetailsSharingFragmentBinding
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.datamodel.SharesType
import com.owncloud.android.datamodel.e2e.v2.decrypted.DecryptedFolderMetadataFile
import com.owncloud.android.lib.common.accounts.AccountUtils
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.shares.OCShare
import com.owncloud.android.lib.resources.shares.ShareType
import com.owncloud.android.lib.resources.status.OCCapability
import com.owncloud.android.operations.RefreshFolderOperation
import com.owncloud.android.providers.UsersAndGroupsSearchConfig
import com.owncloud.android.ui.activity.FileActivity
import com.owncloud.android.ui.activity.fileactivity.ShareLinkHelper
import com.owncloud.android.ui.adapter.ShareeListAdapter
import com.owncloud.android.ui.adapter.ShareeListAdapterListener
import com.owncloud.android.ui.asynctasks.RetrieveHoverCardAsyncTask
import com.owncloud.android.ui.dialog.SendShareDialog
import com.owncloud.android.ui.dialog.SharePasswordDialogFragment
import com.owncloud.android.ui.dialog.SharePasswordDialogFragment.Companion.newInstance
import com.owncloud.android.ui.fragment.QuickSharingPermissionsBottomSheetDialog.QuickPermissionSharingBottomSheetActions
import com.owncloud.android.ui.fragment.share.RemoteShareRepository
import com.owncloud.android.ui.fragment.util.FileDetailSharingFragmentHelper
import com.owncloud.android.ui.helpers.FileOperationsHelper
import com.owncloud.android.utils.ClipboardUtil.copyToClipboard
import com.owncloud.android.utils.PermissionUtil.checkSelfPermission
import com.owncloud.android.utils.theme.ViewThemeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@Suppress("LargeClass")
class FileDetailSharingFragment :
    Fragment(),
    ShareeListAdapterListener,
    AvatarGenerationListener,
    Injectable,
    FileDetailsSharingMenuBottomSheetActions,
    QuickPermissionSharingBottomSheetActions {
    private var file: OCFile? = null
    private var user: User? = null
    private var capabilities: OCCapability? = null

    private var fileOperationsHelper: FileOperationsHelper? = null
    private var fileActivity: FileActivity? = null
    private var fileDataStorageManager: FileDataStorageManager? = null

    private var binding: FileDetailsSharingFragmentBinding? = null

    private var onEditShareListener: OnEditShareListener? = null

    private var internalShareeListAdapter: ShareeListAdapter? = null

    private var externalShareeListAdapter: ShareeListAdapter? = null

    @Inject
    lateinit var accountManager: UserAccountManager

    @Inject
    lateinit var clientFactory: ClientFactory

    @Inject
    lateinit var viewThemeUtils: ViewThemeUtils

    @Inject
    lateinit var searchConfig: UsersAndGroupsSearchConfig

    @Inject
    lateinit var avatarGenerator: AvatarGenerator

    // region lifecycle methods
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        initArguments(savedInstanceState)
        fileActivity = (activity as FileActivity?)

        requireNotNull(file) { "File may not be null" }
        requireNotNull(user) { "Account may not be null" }
        requireNotNull(fileActivity) { "FileActivity may not be null" }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        fileActivity ?: return
        fileDataStorageManager = fileActivity?.storageManager
        fileOperationsHelper = fileActivity?.fileOperationsHelper
        initializeSharingMode()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        binding = FileDetailsSharingFragmentBinding.inflate(inflater, container, false)
        return binding!!.getRoot()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        binding = null
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        require(activity is FileActivity) { "Calling activity must be of type FileActivity" }

        try {
            onEditShareListener = context as OnEditShareListener
        } catch (e: Exception) {
            throw IllegalArgumentException("Calling activity must implement the interface$e")
        }
    }

    override fun onStart() {
        super.onStart()
        searchConfig.searchOnlyUsers = (file?.isEncrypted == true)
    }

    override fun onStop() {
        super.onStop()
        searchConfig.reset()
    }
    // endregion

    // region private methods
    private fun initializeSharingMode() {
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                user?.toServerCredentials()?.takeIf { it.supportsUnifiedShare() }
            }?.let(::showUnifiedShare) ?: showLegacyShare()
        }
    }

    private fun showLegacyShare() {
        binding?.sharingModeProgress?.visibility = View.GONE

        val userId = getUserId()
        setupInternalShares(userId)
        setupExternalShares(userId)

        startShimmerAnimation()
        setupLegacyShareUi()
        fetchSharees()
    }

    private fun showUnifiedShare(credentials: ServerCredentials) {
        val binding = binding ?: return
        val user = user ?: return
        val file = file ?: return
        val sourceId = file.localId.toString() ?: return

        binding.sharingModeProgress.visibility = View.GONE
        binding.shareContainer.visibility = View.GONE
        binding.unifiedShare.visibility = View.VISIBLE

        val shimmerLayout = binding.shimmerLayout.root
        shimmerLayout.clearAnimation()
        shimmerLayout.visibility = View.GONE

        binding.unifiedShare.initShareScreen(
            viewModelStoreOwner = this,
            sourceId = sourceId,
            internalLink = createInternalLink(user, file, capabilities),
            credentials = credentials,
            colorScheme = viewThemeUtils.files.getColorScheme(requireContext())
        )
    }

    private fun initArguments(savedInstanceState: Bundle?) {
        val args = (savedInstanceState ?: arguments) ?: return
        file = args.getParcelableArgument(ARG_FILE, OCFile::class.java)
        user = args.getParcelableArgument(ARG_USER, User::class.java)
    }

    private fun getUserId(): String {
        val accountManager = AccountManager.get(requireContext())
        return accountManager.getUserData(
            user?.toPlatformAccount(),
            AccountUtils.Constants.KEY_USER_ID
        )
    }

    private fun setupInternalShares(userId: String) {
        internalShareeListAdapter = createShareListAdapter(userId, SharesType.INTERNAL)
        binding?.sharesListInternal?.run {
            adapter = internalShareeListAdapter
            layoutManager = createShareListLayoutManager()
        }
    }

    private fun setupExternalShares(userId: String) {
        externalShareeListAdapter = createShareListAdapter(userId, SharesType.EXTERNAL)
        binding?.sharesListExternal?.run {
            adapter = externalShareeListAdapter
            layoutManager = createShareListLayoutManager()
        }
    }

    private fun createShareListAdapter(userId: String, type: SharesType): ShareeListAdapter = ShareeListAdapter(
        fileActivity!!,
        ArrayList(),
        this,
        userId,
        user,
        viewThemeUtils,
        (file?.isEncrypted == true),
        type,
        avatarGenerator
    ).apply {
        setHasStableIds(true)
    }

    private fun createShareListLayoutManager(): LinearLayoutManager = LinearLayoutManager(requireContext())

    private fun startShimmerAnimation() {
        val shimmerLayout = binding?.shimmerLayout?.root ?: return
        shimmerLayout.visibility = View.VISIBLE
        val blinkAnimation = AnimationUtils.loadAnimation(requireContext(), R.anim.blink)
        shimmerLayout.startAnimation(blinkAnimation)
    }

    private fun fetchSharees() {
        val activity = fileActivity ?: return
        val clientRepository = activity.clientRepository ?: return
        val storageManager = fileDataStorageManager ?: return
        val remotePath = file?.remotePath ?: return

        val shareRepository = RemoteShareRepository(clientRepository, storageManager)
        lifecycleScope.launch {
            val result = shareRepository.fetchSharees(remotePath)
            if (binding == null) {
                return@launch
            }

            if (result) {
                refreshCapabilitiesFromDB()
                refreshSharesFromDB()
                hideShimmerAndShowShareContainer()
                return@launch
            }

            hideShimmerAndShowShareContainer()
            SnackbarUtil.show(this@FileDetailSharingFragment, R.string.error_fetching_sharees)
        }
    }

    private fun hideShimmerAndShowShareContainer() {
        binding?.run {
            shimmerLayout.root.run {
                clearAnimation()
                visibility = View.GONE
            }
            shareContainer.visibility = View.VISIBLE
        }
    }

    private fun resetSearchView() {
        binding?.run {
            toggleSearchViewEnable(searchView, true)
            searchView.inputType = InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            searchView.setQueryHint(null)
            searchView.setQuery("", false)
            pickContactEmailBtn.setVisibility(View.VISIBLE)
        }
    }

    private fun setupLegacyShareUi() {
        resetSearchView()
        setShareWithYou()

        binding?.run {
            pickContactEmailBtn.setOnClickListener { checkContactPermission() }

            FileDetailSharingFragmentHelper.setupSearchView(
                fileActivity?.getSystemService(Context.SEARCH_SERVICE) as SearchManager?,
                searchView,
                fileActivity?.componentName
            )

            applyLegacyShareTheme(this)
            setupShowAllButtons(this)

            if (file?.canReshare() == true && !FileDetailSharingFragmentHelper.isPublicShareDisabled(capabilities)) {
                val parentFile = file?.parentId?.let { fileDataStorageManager?.getFileById(it) }
                configureCreateLinkSection(this, parentFile)
            } else {
                disableResharingUi(this)
            }

            checkShareViaUser()

            if (file?.isFolder == true) {
                sendCopyBtn.visibility = View.GONE
            }

            sendCopyBtn.setOnClickListener {
                val file = file ?: return@setOnClickListener
                if (!file.isDown && activity is SendShareDialog.SendShareDialogDownloader) {
                    fileOperationsHelper?.sendShareFile(file, true)
                    return@setOnClickListener
                }

                startActivity(
                    Intent.createChooser(
                        IntentUtil.createSendIntent(requireContext(), file),
                        requireContext().getString(R.string.activity_chooser_send_file_title)
                    )
                )
            }
        }
    }

    private fun applyLegacyShareTheme(binding: FileDetailsSharingFragmentBinding) {
        binding.run {
            viewThemeUtils.material.run {
                themeSearchCardView(searchCardWrapper)
                colorMaterialButtonPrimaryOutlined(sendCopyBtn)
                colorMaterialButtonPrimaryBorderless(sharesListInternalShowAll)
                colorMaterialTextButton(sharesListInternalShowAll)
                colorMaterialButtonPrimaryOutlined(createLink)
                colorMaterialButtonPrimaryBorderless(sharesListExternalShowAll)
            }

            viewThemeUtils.platform.run {
                colorImageView(searchViewIcon, ColorRole.ON_SURFACE_VARIANT)
                colorImageView(pickContactEmailBtn, ColorRole.ON_SURFACE_VARIANT)
            }

            viewThemeUtils.files.run {
                themeContentSearchView(searchView)
            }
        }
    }

    private fun setupShowAllButtons(binding: FileDetailsSharingFragmentBinding) {
        binding.run {
            sharesListInternalShowAll.setOnClickListener {
                expandOrCollapseAdapter(internalShareeListAdapter, sharesListInternalShowAll)
            }

            sharesListExternalShowAll.setOnClickListener {
                expandOrCollapseAdapter(externalShareeListAdapter, sharesListExternalShowAll)
            }
            viewThemeUtils.material.colorMaterialTextButton(sharesListExternalShowAll)
        }
    }

    private fun expandOrCollapseAdapter(adapter: ShareeListAdapter?, button: MaterialButton) {
        adapter ?: return
        adapter.toggleShowAll()
        val actionTextId = adapter.getExpandOrCollapseActionTextId()
        button.setText(actionTextId)
    }

    private fun configureEncryptedShareUi(binding: FileDetailsSharingFragmentBinding) {
        binding.run {
            internalShareHeadline.text = resources.getString(R.string.internal_share_headline_end_to_end_encrypted)
            internalShareDescription.visibility = View.VISIBLE
            externalSharesHeadline.text = resources.getString(R.string.create_end_to_end_encrypted_share_title)

            lifecycleScope.launch {
                val result = fetchE2EECounter()
                if (!result) {
                    return@launch
                }

                withContext(Dispatchers.Main) {
                    if (file?.e2eCounter == -1L) {
                        disableE2EEShareForV1(binding)
                        return@withContext
                    }

                    createLink.setText(R.string.add_new_secure_file_drop)
                    searchView.setQueryHint(resources.getString(R.string.secure_share_search))

                    if (file?.isSharedViaLink == true) {
                        disableSearchViewForFileDrop(searchView)
                    }
                }
            }
        }
    }

    private fun disableE2EEShareForV1(binding: FileDetailsSharingFragmentBinding) {
        binding.searchContainer.visibility = View.GONE
        binding.createLink.visibility = View.GONE
    }

    private fun disableSearchViewForFileDrop(searchView: SearchView) {
        searchView.setQueryHint(resources.getString(R.string.share_not_allowed_when_file_drop))
        searchView.inputType = InputType.TYPE_NULL
        toggleSearchViewEnable(searchView, false)
    }

    private fun configureCreateLinkSection(binding: FileDetailsSharingFragmentBinding, parentFile: OCFile?) {
        binding.run {
            if (file?.isEncrypted == true || (parentFile != null && parentFile.isEncrypted)) {
                configureEncryptedShareUi(this)
            } else {
                createLink.setText(R.string.create_link)
                searchView.setQueryHint(getResources().getString(R.string.share_search_internal))
            }

            createLink.setOnClickListener { createPublicShareLink() }
        }
    }

    private fun disableResharingUi(binding: FileDetailsSharingFragmentBinding) {
        binding.run {
            searchView.setQueryHint(getResources().getString(R.string.resharing_is_not_allowed))
            createLink.visibility = View.GONE
            externalSharesHeadline.visibility = View.GONE
            searchView.inputType = InputType.TYPE_NULL
            pickContactEmailBtn.setVisibility(View.GONE)
            toggleSearchViewEnable(searchView, false)
            createLink.setOnClickListener(null)
        }
    }

    private suspend fun fetchE2EECounter(): Boolean = withContext(Dispatchers.IO) {
        val currentFile = file ?: return@withContext false

        return@withContext try {
            val context = requireContext()
            val client = clientFactory.create(user)
            val metadata = RefreshFolderOperation.getDecryptedFolderMetadata(true, currentFile, client, user, context)
            if (metadata is DecryptedFolderMetadataFile) {
                fileDataStorageManager?.updateE2EECounter(currentFile, metadata)
            }
            true
        } catch (e: Exception) {
            Log_OC.e(TAG, "Error refreshing E2E counter: " + e.message)
            false
        }
    }

    private fun checkShareViaUser() {
        if (shareViaUser(requireContext())) {
            return
        }

        binding?.searchContainer?.visibility = View.GONE
    }

    private fun toggleSearchViewEnable(view: View, enable: Boolean) {
        view.setEnabled(enable)
        if (view is ViewGroup) {
            for (i in 0..<view.size) {
                toggleSearchViewEnable(view.getChildAt(i), enable)
            }
        }
    }

    private fun setShareWithYou() {
        val file = file ?: return
        val user = user ?: return

        binding?.run {
            if (accountManager.userOwnsFile(file, user)) {
                sharedWithYouContainer.visibility = View.GONE
                return
            }

            sharedWithYouUsername.text = String.format(getString(R.string.shared_with_you_by), file.ownerDisplayName)
            setupUserAvatar(sharedWithYouAvatar)
            setupNote(this)
        }
    }

    private fun setupUserAvatar(sharedWithYouAvatar: ImageView) {
        val user = user ?: return
        val userId = file?.ownerId ?: return

        avatarGenerator.setUserAvatar(
            userId,
            this@FileDetailSharingFragment,
            resources.getDimension(R.dimen.file_list_item_avatar_icon_radius),
            sharedWithYouAvatar,
            user = user
        )

        sharedWithYouAvatar.setVisibility(View.VISIBLE)
    }

    private fun setupNote(binding: FileDetailsSharingFragmentBinding) {
        val note = file?.note

        if (!note.isNullOrEmpty()) {
            binding.sharedWithYouNote.text = file?.note
            binding.sharedWithYouNoteContainer.visibility = View.VISIBLE
            return
        }

        binding.sharedWithYouNoteContainer.visibility = View.GONE
    }

    @VisibleForTesting
    internal fun createInternalLink(user: User, file: OCFile, capabilities: OCCapability?): String {
        val linkPath = if (capabilities?.modRewriteWorking?.isTrue == true) {
            INTERNAL_LINK_PATH_PRETTY
        } else {
            INTERNAL_LINK_PATH_DEFAULT
        }
        return user.server.uri.toString() + linkPath + file.localId
    }

    private fun showSendLinkTo(publicShare: OCShare) {
        val file = file ?: return

        if (!file.isSharedViaLink) {
            return
        }

        if (publicShare.shareLink.isNullOrEmpty()) {
            fileOperationsHelper?.getFileWithLink(file)
            return
        }

        val activity = fileActivity ?: return
        ShareLinkHelper.showShareLinkDialog(activity, file, publicShare.shareLink)
    }

    private fun refreshLegacyShareUiFromDb() {
        refreshSharesFromDB()
        setupLegacyShareUi()
    }

    private fun unShareWith(share: OCShare) {
        fileOperationsHelper?.unShareShare(file, share.id)
    }

    private fun addExternalAndPublicShares(externalShares: List<OCShare>) {
        val publicShares =
            fileDataStorageManager?.getSharesByPathAndType(file?.remotePath, ShareType.PUBLIC_LINK, "") ?: emptyList()
        externalShareeListAdapter?.removeAll()
        val shares = externalShares.mergeDistinctByToken(publicShares)
        externalShareeListAdapter?.addShares(shares)
    }

    private fun checkContactPermission() {
        val canReadContacts = (checkSelfPermission(requireActivity(), Manifest.permission.READ_CONTACTS))
        if (canReadContacts) {
            pickContactEmail()
            return
        }

        requestContactPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
    }

    private fun pickContactEmail() {
        val intent = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Email.CONTENT_URI)

        if (intent.resolveActivity(requireContext().packageManager) != null) {
            onContactSelectionResultLauncher.launch(intent)
            return
        }

        SnackbarUtil.show(this, R.string.file_detail_sharing_fragment_no_contact_app_message)
    }

    private fun handleContactResult(contactUri: Uri) {
        // Define the projection to get all email addresses.
        val projection = arrayOf<String?>(ContactsContract.CommonDataKinds.Email.ADDRESS)

        val cursor = fileActivity?.contentResolver?.query(contactUri, projection, null, null, null)
        if (cursor == null) {
            SnackbarUtil.show(this, R.string.email_pick_failed)
            Log_OC.e(
                TAG,
                "Failed to pick email address as Cursor is null."
            )
            return
        }

        if (!cursor.moveToFirst()) {
            SnackbarUtil.show(this, R.string.email_pick_failed)
            Log_OC.e(
                TAG,
                "Failed to pick email address as no Email found."
            )
            return
        }

        // The contact has only one email address, use it.
        val columnIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Email.ADDRESS)
        if (columnIndex == -1) {
            SnackbarUtil.show(this, R.string.email_pick_failed)
            Log_OC.e(TAG, "Failed to pick email address.")
            cursor.close()
            return
        }

        // Use the email address as needed.
        // email variable contains the selected contact's email address.
        val email = cursor.getString(columnIndex)
        binding?.searchView?.post(
            Runnable {
                if (binding == null) {
                    return@Runnable
                }
                binding?.searchView?.setQuery(email, false)
                binding?.searchView?.requestFocus()
            }
        )
        cursor.close()
    }

    private fun isReshareForbidden(share: OCShare): Boolean = (
        ShareType.FEDERATED == share.shareType ||
            capabilities?.filesSharingResharing?.isFalse == true
        )

    private fun modifyExistingShare(share: OCShare, screenTypePermission: Int) {
        onEditShareListener?.editExistingShare(share, screenTypePermission, !isReshareForbidden(share))
    }

    private val externalShareTypes = setOf(
        ShareType.PUBLIC_LINK,
        ShareType.FEDERATED_GROUP,
        ShareType.FEDERATED,
        ShareType.EMAIL
    )

    private suspend fun loadAndPartitionShares(): Pair<List<OCShare>, List<OCShare>> = withContext(Dispatchers.IO) {
        val shares = fileDataStorageManager
            ?.getSharesWithForAFile(file?.remotePath, user?.accountName)
            ?: emptyList()

        val (external, internal) = shares
            .filter { it.shareType != null }
            .partition { it.shareType in externalShareTypes }

        return@withContext internal to external
    }
    // endregion

    // region overridden methods
    override fun onQuickPermissionChanged(share: OCShare, permission: Int) {
        fileOperationsHelper?.setPermissionsToShare(share, permission)
    }

    override fun openShareDetailWithCustomPermissions(share: OCShare) {
        modifyExistingShare(share, FileDetailsSharingProcessFragment.SCREEN_TYPE_PERMISSION_WITH_CUSTOM_PERMISSION)
    }

    override fun advancedPermissions(share: OCShare) {
        modifyExistingShare(share, FileDetailsSharingProcessFragment.SCREEN_TYPE_PERMISSION)
    }

    override fun sendNewEmail(share: OCShare) {
        modifyExistingShare(share, FileDetailsSharingProcessFragment.SCREEN_TYPE_NOTE)
    }

    override fun unShare(share: OCShare) {
        if (binding == null) {
            return
        }

        unShareWith(share)

        val entity = fileDataStorageManager?.getFileEntity(file)

        if (binding?.sharesListInternal?.adapter is ShareeListAdapter) {
            val adapter = binding?.sharesListInternal?.adapter as ShareeListAdapter
            adapter.remove(share)
            if (entity != null && adapter.isAdapterEmpty()) {
                entity.sharedWithSharee = 0
                fileDataStorageManager?.updateFileEntity(entity)
            }
        } else if (binding?.sharesListExternal?.adapter is ShareeListAdapter) {
            val adapter = binding?.sharesListExternal?.adapter as ShareeListAdapter
            adapter.remove(share)
            if (entity != null && adapter.isAdapterEmpty()) {
                entity.sharedViaLink = 0
                fileDataStorageManager?.updateFileEntity(entity)
            }
        } else {
            SnackbarUtil.show(this, R.string.failed_update_ui)
        }
    }

    override fun sendLink(share: OCShare) {
        val currentFile = file
        val activity = fileActivity
        if (currentFile?.isSharedViaLink == true && !share.shareLink.isNullOrEmpty() && activity != null) {
            ShareLinkHelper.showShareLinkDialog(activity, currentFile, share.shareLink)
        } else {
            showSendLinkTo(share)
        }
    }

    override fun addAnotherLink(share: OCShare?) {
        createPublicShareLink()
    }

    override fun copyInternalLink() {
        val user = user

        if (user == null) {
            SnackbarUtil.show(this, R.string.could_not_retrieve_url)
            return
        }

        val currentFile = file ?: return
        val activity = fileActivity ?: return
        ShareLinkHelper.showShareLinkDialog(activity, currentFile, createInternalLink(user, currentFile, capabilities))
    }

    private fun OCCapability?.shouldAskForPublicLinkPassword(): Boolean =
        this?.filesSharingPublicPasswordEnforced?.isTrue == true ||
            this?.filesSharingPublicAskForOptionalPassword?.isTrue == true

    override fun createPublicShareLink() {
        if (capabilities.shouldAskForPublicLinkPassword()) {
            requestPasswordForShareViaLink(
                true,
                (capabilities?.filesSharingPublicAskForOptionalPassword?.isTrue == true)
            )
            return
        }

        // create without password
        fileOperationsHelper?.shareFileViaPublicShare(file, null)
    }

    override fun createSecureFileDrop() {
        fileOperationsHelper?.shareFolderViaSecureFileDrop(file!!)
    }

    override fun copyLink(share: OCShare) {
        val file = file ?: return
        if (!file.isSharedViaLink) {
            return
        }

        if (share.shareLink.isNullOrEmpty()) {
            fileOperationsHelper?.getFileWithLink(file)
            return
        }

        copyToClipboard(requireActivity(), share.shareLink)
    }

    @VisibleForTesting
    override fun showSharingMenuActionSheet(share: OCShare?) {
        if (fileActivity == null || fileActivity?.isFinishing == true) {
            return
        }

        FileDetailSharingMenuBottomSheetDialog(
            fileActivity,
            this,
            share,
            viewThemeUtils,
            file?.isEncrypted == true
        ).show()
    }

    override fun showPermissionsDialog(share: OCShare?) {
        QuickSharingPermissionsBottomSheetDialog(
            fileActivity,
            this,
            share,
            viewThemeUtils,
            file?.isEncrypted == true
        ).show()
    }
    override fun requestPasswordForShare(share: OCShare?, askForPassword: Boolean) {
        val dialog = newInstance(share, askForPassword)
        dialog.show(getChildFragmentManager(), SharePasswordDialogFragment.PASSWORD_FRAGMENT)
    }

    override fun showProfileBottomSheet(user: User, shareWith: String?) {
        val userId = shareWith ?: return
        val activity = fileActivity ?: return

        RetrieveHoverCardAsyncTask(
            user,
            userId,
            activity,
            clientFactory,
            viewThemeUtils,
            avatarGenerator
        ).execute()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.run {
            putParcelable(ARG_FILE, file)
            putParcelable(ARG_USER, user)
        }
    }

    override fun avatarGenerated(avatarDrawable: Drawable?, callContext: Any?) {
        binding?.sharedWithYouAvatar?.setImageDrawable(avatarDrawable)
    }

    override fun shouldCallGeneratedCallback(tag: String?, callContext: Any?): Boolean = false
    // endregion

    // region public methods
    fun search(query: String?) {
        binding?.searchView?.setQuery(query, true)
    }

    fun onUpdateShareInformation(result: RemoteOperationResult<*>, file: OCFile?) {
        this.file = file
        onUpdateShareInformation(result)
    }

    fun onUpdateShareInformation(result: RemoteOperationResult<*>) {
        if (binding == null) {
            return
        }

        if (result.isSuccess) {
            refreshLegacyShareUiFromDb()
        } else {
            setupLegacyShareUi()
        }
    }

    fun requestPasswordForShareViaLink(createShare: Boolean, askForPassword: Boolean) {
        val dialog = newInstance(
            file,
            createShare,
            askForPassword
        )
        dialog.show(getChildFragmentManager(), SharePasswordDialogFragment.PASSWORD_FRAGMENT)
    }

    fun refreshCapabilitiesFromDB() {
        val accountName = user?.accountName ?: return
        capabilities = fileDataStorageManager?.getCapability(accountName)
    }

    fun refreshSharesFromDB() {
        val binding = binding ?: return

        file = file?.fileId?.let { fileDataStorageManager?.getFileById(it) } ?: file

        internalShareeListAdapter?.removeAll() ?: run {
            SnackbarUtil.show(this, R.string.could_not_retrieve_shares)
            return
        }

        lifecycleScope.launch {
            val (internalShares, externalShares) = loadAndPartitionShares()

            withContext(Dispatchers.Main) {
                internalShareeListAdapter?.addShares(internalShares)
                binding.sharesListInternalShowAll.setVisibleIf(internalShares.size > MIN_SHOW_ALL_VISIBLE_ITEM_COUNT)

                addExternalAndPublicShares(externalShares)
                val externalCount = externalShareeListAdapter?.shares?.size ?: 0
                binding.sharesListExternalShowAll.setVisibleIf(externalCount > MIN_SHOW_ALL_VISIBLE_ITEM_COUNT)
            }
        }
    }
    // endregion

    // region private values
    private val requestContactPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        if (isGranted) {
            pickContactEmail()
        } else {
            SnackbarUtil.show(this, R.string.contact_no_permission)
        }
    }

    private val onContactSelectionResultLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result: ActivityResult ->
        if (result.resultCode == Activity.RESULT_OK) {
            val intent = result.data
            if (intent == null) {
                SnackbarUtil.show(this, R.string.email_pick_failed)
                return@registerForActivityResult
            }

            val contactUri = intent.data
            if (contactUri == null) {
                SnackbarUtil.show(this, R.string.email_pick_failed)
                return@registerForActivityResult
            }

            handleContactResult(contactUri)
        }
    }
    // endregion

    interface OnEditShareListener {
        fun editExistingShare(share: OCShare, screenTypePermission: Int, isReshareShown: Boolean)

        fun onShareProcessClosed()
    }

    companion object {
        private const val TAG = "FileDetailSharingFragment"
        private const val ARG_FILE = "FILE"
        private const val ARG_USER = "USER"
        private const val MIN_SHOW_ALL_VISIBLE_ITEM_COUNT = 3
        private const val INTERNAL_LINK_PATH_PRETTY = "/f/"
        private const val INTERNAL_LINK_PATH_DEFAULT = "/index.php/f/"

        @JvmStatic
        fun newInstance(file: OCFile?, user: User?): FileDetailSharingFragment = FileDetailSharingFragment().apply {
            arguments = Bundle().apply {
                putParcelable(ARG_FILE, file)
                putParcelable(ARG_USER, user)
            }
        }
    }
}
