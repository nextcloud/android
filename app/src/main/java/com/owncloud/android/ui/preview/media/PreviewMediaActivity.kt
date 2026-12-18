/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Philipp Hasper <vcs@hasper.info>
 * SPDX-FileCopyrightText: 2024 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.preview.media

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.viewpager2.widget.ViewPager2
import androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback
import com.nextcloud.client.account.User
import com.nextcloud.client.database.entity.AutoUploadFolderEntity
import com.nextcloud.client.di.Injectable
import com.nextcloud.client.editimage.EditImageActivity
import com.nextcloud.client.jobs.download.FileDownloadEventBroadcaster
import com.nextcloud.client.jobs.download.FileDownloadHelper
import com.nextcloud.client.jobs.download.FileDownloadWorker
import com.nextcloud.client.jobs.download.SendShareDownloader
import com.nextcloud.client.player.model.file.PlaybackCollection
import com.nextcloud.client.player.model.file.toPlaybackCollection
import com.nextcloud.client.player.ui.MediaNavigator
import com.nextcloud.client.player.ui.VideoPictureInPicture
import com.nextcloud.utils.SnackbarUtil
import com.nextcloud.utils.extensions.getParcelableArgument
import com.nextcloud.utils.extensions.getSerializableArgument
import com.nextcloud.utils.extensions.matchesMimeType
import com.nextcloud.utils.extensions.toggle
import com.owncloud.android.R
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.datamodel.VirtualFolderType
import com.owncloud.android.lib.common.operations.OnRemoteOperationListener
import com.owncloud.android.lib.common.operations.RemoteOperation
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.operations.RemoveFileOperation
import com.owncloud.android.operations.SynchronizeFileOperation
import com.owncloud.android.ui.activity.FileActivity
import com.owncloud.android.ui.activity.FileDisplayActivity
import com.owncloud.android.ui.activity.OnFilesRemovedListener
import com.owncloud.android.ui.dialog.SendShareDialog
import com.owncloud.android.ui.fragment.FileFragment
import com.owncloud.android.ui.fragment.GalleryFragment
import com.owncloud.android.ui.fragment.GalleryFragmentBottomSheetDialog.MediaState
import com.owncloud.android.ui.navigation.animator.NavigationAnimator
import com.owncloud.android.ui.navigation.animator.SharedElementTransition
import com.owncloud.android.ui.preview.model.PreviewImageActivityState
import com.owncloud.android.utils.MimeTypeUtil
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.min

/**
 * Holds a swiping gallery where image and video files contained in a Nextcloud directory are shown.
 */
class PreviewMediaActivity :
    FileActivity(),
    FileFragment.ContainerActivity,
    OnRemoteOperationListener,
    OnFilesRemovedListener,
    SendShareDialog.SendShareDialogDownloader,
    MediaNavigator,
    Injectable {
    private var livePhotoFile: OCFile? = null
    private var viewPager: ViewPager2? = null
    private var previewMediaPagerAdapter: PreviewMediaPagerAdapter? = null
    private var savedPosition: Int? = null
    private var initViewPagerJob: Job? = null

    private val onPageChangeCallback = object : OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            selectPage(position)
        }
    }

    private val sendShareDownloader by lazy { SendShareDownloader(this, localBroadcastManager) }

    private val downloadStartReceiver = DownloadStartReceiver()
    private val downloadFinishReceiver = DownloadFinishReceiver()

    private val windowInsetsController: WindowInsetsControllerCompat by lazy {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private var isDownloadWorkStarted = false
    private var screenState = PreviewImageActivityState.Idle

    private val pictureInPicture by lazy { VideoPictureInPicture(this, playbackModel) }
    private var wasActionBarVisibleBeforePictureInPicture = true
    private var keepPlaybackOnFinish = false

    @Inject
    lateinit var localBroadcastManager: LocalBroadcastManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (savedInstanceState != null &&
            !savedInstanceState.getBoolean(
                KEY_ACTION_BAR_VISIBLE,
                true
            ) &&
            supportActionBar != null
        ) {
            supportActionBar?.hide()
        }

        setContentView(R.layout.preview_image_activity)

        setupDrawer(menuItemId)

        val chosenFile = intent.getParcelableArgument(EXTRA_FILE, OCFile::class.java)
        setupSharedElementTransition(savedInstanceState, chosenFile)

        supportActionBar?.let {
            updateActionBarTitleAndHomeButton(chosenFile)
            viewThemeUtils.files.setWhiteBackButton(this, it)
            it.setDisplayHomeAsUpEnabled(true)
            it.setBackgroundDrawable(ContextCompat.getColor(this, R.color.black).toDrawable())
        }

        setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED)

        val requestWaitingForBinder = savedInstanceState?.getBoolean(KEY_WAITING_FOR_BINDER) ?: false
        if (requestWaitingForBinder) {
            screenState = PreviewImageActivityState.WaitingForBinder
        }

        applyDisplayCutOutTopPadding()

        handleBackPress()

        lifecycle.addObserver(sendShareDownloader)
        sendShareDownloader.restoreState(savedInstanceState)
        applyDarkSystemBars()
    }

    private fun applyDarkSystemBars() {
        windowInsetsController.isAppearanceLightStatusBars = false
        windowInsetsController.isAppearanceLightNavigationBars = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)

        // every later read goes through getIntent(), so the selection of the new intent would be lost otherwise
        setIntent(intent)

        initializeContent()
    }

    override fun downloadFile(file: OCFile, packageName: String, activityName: String) {
        sendShareDownloader.downloadFile(file, packageName, activityName)
    }

    override val menuItemId: Int
        get() = R.id.nav_gallery

    private fun applyDisplayCutOutTopPadding() {
        window.decorView.setOnApplyWindowInsetsListener { view, insets ->
            updatePagerDisplayCutOutPadding(isInPictureInPictureMode, insets.displayCutout?.safeInsetTop ?: 0)
            view.onApplyWindowInsets(insets)
        }
    }

    private fun updatePagerDisplayCutOutPadding(inPictureInPictureMode: Boolean, safeInsetTop: Int) {
        val pager = viewPager ?: findViewById(R.id.fragmentPager) ?: return
        val topPadding = if (inPictureInPictureMode) 0 else safeInsetTop

        pager.setPadding(pager.paddingLeft, topPadding, pager.paddingRight, pager.paddingBottom)

        if (topPadding > 0) {
            pager.setBackgroundColor(ContextCompat.getColor(this, R.color.black))
        }
    }

    private fun displayCutOutSafeInsetTop(): Int =
        ViewCompat.getRootWindowInsets(window.decorView)?.displayCutout?.safeInsetTop ?: 0

    fun toggleActionBarVisibility(show: Boolean) {
        supportActionBar?.toggle(show)
    }

    private fun initViewPager(user: User) {
        initViewPagerJob?.cancel()
        initViewPagerJob = lifecycleScope.launch {
            showViewPager(user, loadMediaFiles())
        }
    }

    private suspend fun loadMediaFiles(): List<OCFile> {
        val loader = PreviewMediaFilesLoader(storageManager, preferences)
        val virtualFolderType = intent.getSerializableArgument(EXTRA_VIRTUAL_TYPE, VirtualFolderType::class.java)

        if (virtualFolderType != null && virtualFolderType !== VirtualFolderType.NONE) {
            val mediaState = intent.getSerializableArgument(EXTRA_MEDIA_STATE, MediaState::class.java)
            return loader.forVirtualFolder(virtualFolderType, mediaState)
        }

        return loader.forFolder(file?.parentId, isOnlyOnDevice)
    }

    private fun showViewPager(user: User, mediaFiles: List<OCFile>) {
        val adapter = PreviewMediaPagerAdapter(
            this,
            mediaFiles,
            playbackCollection(),
            user,
            livePhotoFile
        )
        previewMediaPagerAdapter = adapter

        val position = (savedPosition ?: file?.let { adapter.getFilePosition(it) })?.coerceAtLeast(0)

        if (savedPosition == null) {
            adapter.autoplayFileId = file?.fileId
        }

        val pager = findViewById<ViewPager2>(R.id.fragmentPager)
        viewPager = pager
        pager.adapter = adapter
        pager.unregisterOnPageChangeCallback(onPageChangeCallback)
        pager.registerOnPageChangeCallback(onPageChangeCallback)
        if (position != null) {
            pager.setCurrentItem(position, false)
        }

        if (position == 0 && file?.isDown == false) {
            // this is necessary because mViewPager.setCurrentItem(0) just after setting the
            // adapter does not result in a call to #onPageSelected(0)
            screenState = PreviewImageActivityState.WaitingForBinder
        }
    }

    private val isOnlyOnDevice: Boolean
        get() = intent.getBooleanExtra(EXTRA_ONLY_ON_DEVICE, false)

    private fun playbackCollection(): PlaybackCollection {
        val virtualFolderType = intent.getSerializableArgument(EXTRA_VIRTUAL_TYPE, VirtualFolderType::class.java)
        val folderCollection = if (isOnlyOnDevice) PlaybackCollection.ON_DEVICE else PlaybackCollection.FOLDER

        return virtualFolderType
            ?.takeIf { it !== VirtualFolderType.NONE }
            ?.toPlaybackCollection()
            ?: folderCollection
    }

    override fun onFilesRemoved() {
        initViewPager()
    }

    override fun onAutoUploadFolderRemoved(
        entities: List<AutoUploadFolderEntity>,
        filesToRemove: List<OCFile>,
        onlyLocalCopy: Boolean
    ) = Unit

    fun initViewPager() {
        if (user.isPresent) {
            initViewPager(user.get())
        }
    }

    fun updateViewPagerAfterDeletionAndAdvanceForward() {
        val deletePosition = viewPager?.currentItem ?: return
        previewMediaPagerAdapter?.let { adapter ->
            val nextPosition = min(deletePosition, adapter.itemCount - 1)
            viewPager?.setCurrentItem(nextPosition, true)
            adapter.delete(deletePosition)
            // Page needs to be reselected after the adapter has been updated. Otherwise, wrong title is shown
            selectPage(nextPosition)
        }
    }

    private fun handleBackPress() {
        onBackPressedDispatcher.addCallback(object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                sendRefreshSearchEventBroadcast()
                isEnabled = false
                NavigationAnimator(this@PreviewMediaActivity).finishWithScaleDown()
            }
        })
    }

    private fun setupSharedElementTransition(savedInstanceState: Bundle?, openedFile: OCFile?) {
        val sharedElementTransition = SharedElementTransition(this) { openedImageView() }
        sharedElementTransition.register()

        val isLaunchedWithSharedElement = intent.getBooleanExtra(NavigationAnimator.EXTRA_HAS_SHARED_ELEMENT, false)
        if (savedInstanceState == null && isLaunchedWithSharedElement &&
            PreviewMediaFragment.canBePreviewed(openedFile)
        ) {
            sharedElementTransition.postponeUntilSharedViewReady()
        }
    }

    private fun openedImageView(): View? {
        val openedFileId = intent.getParcelableArgument(EXTRA_FILE, OCFile::class.java)?.fileId
        val shownFileId = viewPager?.currentItem?.let { previewMediaPagerAdapter?.getFileAt(it) }?.fileId
        if (openedFileId == null || shownFileId != openedFileId) {
            return null
        }

        return shownImageView(openedFileId)
    }

    private fun shownImageView(fileId: Long): View? =
        viewPager?.findViewWithTag<View>(fileId)?.takeIf { it.isShown && it.isLaidOut }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId != android.R.id.home) {
            return super.onOptionsItemSelected(item)
        }

        sendRefreshSearchEventBroadcast()

        if (isDrawerOpen) {
            closeDrawer()
        } else {
            onBackPressedDispatcher.onBackPressed()
        }

        return true
    }

    private fun sendRefreshSearchEventBroadcast() {
        val intent = Intent(GalleryFragment.REFRESH_SEARCH_EVENT_RECEIVER)
        LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
    }

    public override fun onStart() {
        super.onStart()
        registerReceivers()

        val shownFile = viewPager?.currentItem?.let { previewMediaPagerAdapter?.getFileAt(it) }
        if (shownFile != null && !storageManager.fileExists(shownFile.fileId)) {
            if ((previewMediaPagerAdapter?.itemCount ?: 0) <= 1) {
                backToDisplayActivity()
            } else {
                updateViewPagerAfterDeletionAndAdvanceForward()
            }
            return
        }

        initializeContent()
    }

    private fun initializeContent() {
        val optionalUser = user
        if (!optionalUser.isPresent) {
            finish()
            return
        }

        livePhotoFile = intent.getParcelableArgument(EXTRA_LIVE_PHOTO_FILE, OCFile::class.java)

        val chosenFile = intent.getParcelableArgument(EXTRA_FILE, OCFile::class.java)
        val requestedFile = chosenFile ?: file ?: throw IllegalStateException("Instanced with a NULL OCFile")
        require(requestedFile.matchesMimeType(MimeTypeUtil::isImage) || MimeTypeUtil.isVideo(requestedFile.mimeType)) {
            "Non-image/video file passed as argument"
        }

        val currentFile = requestedFile.refreshedFromDatabase()
        if (currentFile == null) {
            // handled file not in the current Account
            finish()
            return
        }

        val isNewSelection = currentFile != file

        file = currentFile
        showFile(currentFile, optionalUser.get(), isNewSelection)
    }

    private fun OCFile.refreshedFromDatabase(): OCFile? = if (fileId > FileDataStorageManager.ROOT_PARENT_ID) {
        storageManager.getFileById(fileId)
    } else {
        this
    }

    private fun showFile(file: OCFile, user: User, isNewSelection: Boolean) {
        val position = previewMediaPagerAdapter?.getFilePosition(file) ?: NO_POSITION
        val pagerNeedsRebuild = position == NO_POSITION

        // a restart must not pull the user back to the file the activity was started with
        if (!pagerNeedsRebuild && !isNewSelection) {
            return
        }

        updateActionBarTitle(file.fileName)

        if (pagerNeedsRebuild) {
            savedPosition = null
            initViewPager(user)
            return
        }

        // a rebuilt pager restores the remembered position, so it has to follow the selection right away
        savedPosition = position
        viewPager?.setCurrentItem(position, false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_WAITING_FOR_BINDER, screenState == PreviewImageActivityState.WaitingForBinder)
        outState.putBoolean(KEY_ACTION_BAR_VISIBLE, isActionBarVisible)
        sendShareDownloader.saveState(outState)
    }

    override fun onRemoteOperationFinish(operation: RemoteOperation<*>?, result: RemoteOperationResult<*>) {
        super.onRemoteOperationFinish(operation, result)

        if (operation is RemoveFileOperation) {
            previewMediaPagerAdapter?.let {
                if (it.itemCount <= 1) {
                    backToDisplayActivity()
                    return
                }
            }

            if (result.isSuccess) {
                updateViewPagerAfterDeletionAndAdvanceForward()
            }
        } else if (operation is SynchronizeFileOperation) {
            onSynchronizeFileOperationFinish(result)
        }
    }

    private fun onSynchronizeFileOperationFinish(result: RemoteOperationResult<*>) {
        if (result.isSuccess) {
            supportInvalidateOptionsMenu()
        }
    }

    private fun setDownloadedItem(downloadedFile: OCFile?) {
        val adapter = previewMediaPagerAdapter ?: return
        val position = savedPosition ?: return

        if (downloadedFile != null && adapter.getFileAt(position)?.fileId == downloadedFile.fileId) {
            adapter.updateFile(position, downloadedFile)
            adapter.notifyItemChanged(position)
        }
    }

    private fun selectPageOnDownload() {
        screenState = PreviewImageActivityState.Idle
        Log_OC.d(
            TAG,
            "Simulating reselection of current page after connection " +
                "of download binder"
        )
        selectPage(viewPager?.currentItem)
    }

    private fun onImageDownloadComplete(downloadedFile: OCFile?) {
        dismissLoadingDialog()
        screenState = PreviewImageActivityState.Idle
        file = downloadedFile
        file?.let {
            startEditImageActivity(it)
        }
    }

    private fun registerReceivers() {
        localBroadcastManager.run {
            val downloadStartIntentFilter = IntentFilter(FileDownloadEventBroadcaster.ACTION_DOWNLOAD_ENQUEUED)
            registerReceiver(downloadStartReceiver, downloadStartIntentFilter)

            val downloadFinishIntentFilter = IntentFilter(FileDownloadEventBroadcaster.ACTION_DOWNLOAD_COMPLETED)
            registerReceiver(downloadFinishReceiver, downloadFinishIntentFilter)
        }
    }

    private fun unregisterReceivers() {
        localBroadcastManager.run {
            unregisterReceiver(downloadStartReceiver)
            unregisterReceiver(downloadFinishReceiver)
        }
    }

    public override fun onStop() {
        unregisterReceivers()
        super.onStop()
    }

    private fun backToDisplayActivity() {
        sendRefreshSearchEventBroadcast()
        finish()
    }

    @SuppressFBWarnings("DLS")
    override fun showDetails(file: OCFile) {
        val detailsIntent = Intent(this, FileDisplayActivity::class.java).apply {
            setAction(FileDisplayActivity.ACTION_DETAILS)
            putExtra(EXTRA_FILE, file)
            putExtra(FileDisplayActivity.EXTRA_RETURN_TO_PREVIEW, true)
        }

        val imageView = shownImageView(file.fileId)?.also {
            ViewCompat.setTransitionName(it, NavigationAnimator.sharedElementName(file))
        }

        val navigationAnimator = NavigationAnimator(this)
        navigationAnimator.slideUp(detailsIntent, imageView)
    }

    override fun showDetails(file: OCFile, activeTab: Int) {
        showDetails(file)
    }

    fun requestForDownload(file: OCFile?) {
        if (file == null) return
        val user = user.orElseThrow { RuntimeException() }
        FileDownloadHelper.instance().downloadFileIfNotStartedBefore(user, file)
    }

    fun showFilePage(localId: Long): Boolean {
        val position = previewMediaPagerAdapter?.getPositionByLocalId(localId) ?: NO_POSITION
        if (position < 0) return false
        if (viewPager?.currentItem != position) {
            viewPager?.setCurrentItem(position, true)
        }

        return true
    }

    fun finishKeepingPlayback() {
        keepPlaybackOnFinish = true
        finish()
    }

    override val hasNext: Boolean
        get() = currentPage() + 1 < (previewMediaPagerAdapter?.itemCount ?: 0)

    override val hasPrevious: Boolean
        get() = currentPage() > 0

    override fun showNext() = showPage(currentPage() + 1)

    override fun showPrevious() = showPage(currentPage() - 1)

    private fun currentPage(): Int = viewPager?.currentItem ?: 0

    private fun showPage(position: Int) {
        val itemCount = previewMediaPagerAdapter?.itemCount ?: return
        if (position < 0 || position >= itemCount) return

        viewPager?.setCurrentItem(position, true)
    }

    fun enterPictureInPicture(): Boolean = viewPager?.let { pictureInPicture.enter(it) } == true

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        updatePagerDisplayCutOutPadding(isInPictureInPictureMode, displayCutOutSafeInsetTop())

        if (isInPictureInPictureMode) {
            wasActionBarVisibleBeforePictureInPicture = isActionBarVisible
            toggleActionBarVisibility(false)
            return
        }

        toggleActionBarVisibility(wasActionBarVisibleBeforePictureInPicture)

        if (lifecycle.currentState != Lifecycle.State.CREATED) return

        if (!keepPlaybackOnFinish) {
            playbackModel.release()
        }
        finish()
    }

    /**
     * This method will be invoked when a new page becomes selected. Animation is not necessarily
     * complete.
     *
     * @param position        Position index of the new selected page
     */
    fun selectPage(position: Int?) {
        if (position == null) return
        savedPosition = position

        val currentFile = previewMediaPagerAdapter?.getFileAt(position)

        if (!isDownloadWorkStarted) {
            screenState = PreviewImageActivityState.WaitingForBinder
        } else {
            if (currentFile != null) {
                if (currentFile.isEncrypted &&
                    !currentFile.isDown &&
                    previewMediaPagerAdapter?.pendingErrorAt(position) == false
                ) {
                    requestForDownload(currentFile)
                }

                // Call to reset image zoom to initial state
                // ((PreviewImagePagerAdapter) mViewPager.getAdapter()).resetZoom();
            }
        }

        if (currentFile != null) {
            updateActionBarTitle(currentFile.fileName)
            setDrawerIndicatorEnabled(false)
        }
    }

    private fun updateActionBarTitle(title: String?) {
        supportActionBar?.title = title
    }

    /**
     * Class waiting for broadcast events from the [FileDownloadWorker] service.
     *
     *
     * Updates the UI when a download is started or finished, provided that it is relevant for the
     * folder displayed in the gallery.
     */
    private inner class DownloadFinishReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Log_OC.d(TAG, "Download worker stopped")
            isDownloadWorkStarted = false
            val accountName = intent.getStringExtra(FileDownloadEventBroadcaster.EXTRA_ACCOUNT_NAME)
            val downloadedRemotePath = intent.getStringExtra(FileDownloadEventBroadcaster.EXTRA_REMOTE_PATH)
            if (account.name != accountName || downloadedRemotePath == null) {
                return
            }
            val file = storageManager.getFileByEncryptedRemotePath(downloadedRemotePath)

            if (screenState == PreviewImageActivityState.Edit) {
                onImageDownloadComplete(file)
            } else {
                setDownloadedItem(file)
            }
        }
    }

    private inner class DownloadStartReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Log_OC.d(TAG, "Download worker started")
            isDownloadWorkStarted = true

            if (screenState == PreviewImageActivityState.WaitingForBinder) {
                selectPageOnDownload()
            }
        }
    }

    val isActionBarVisible: Boolean
        get() = supportActionBar == null || supportActionBar?.isShowing == true

    fun toggleFullScreen() {
        // the content is laid out edge to edge so that showing and hiding the bars does not move it
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val showBars = !isActionBarVisible
        toggleActionBarVisibility(showBars)
        if (showBars) {
            windowInsetsController.show(WindowInsetsCompat.Type.systemBars())
        } else {
            windowInsetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    fun startImageEditor(file: OCFile) {
        if (file.isDown) {
            startEditImageActivity(file)
        } else {
            showLoadingDialog(getString(R.string.preview_image_downloading_image_for_edit))
            screenState = PreviewImageActivityState.Edit
            requestForDownload(file)
        }
    }

    private fun startEditImageActivity(file: OCFile) {
        if (!file.isDown) {
            SnackbarUtil.show(this, R.string.preview_image_file_is_not_downloaded)
            return
        }

        val intent = Intent(this, EditImageActivity::class.java).apply {
            putExtra(EditImageActivity.EXTRA_FILE, file)
        }
        startActivity(intent)
    }

    override fun onBrowsedDownTo(folder: OCFile) = Unit
    override fun onTransferStateChanged(file: OCFile, downloading: Boolean, uploading: Boolean) = Unit

    companion object {
        val TAG: String = PreviewMediaActivity::class.java.simpleName
        const val EXTRA_VIRTUAL_TYPE: String = "EXTRA_VIRTUAL_TYPE"
        const val EXTRA_MEDIA_STATE: String = "EXTRA_MEDIA_STATE"
        const val EXTRA_ONLY_ON_DEVICE: String = "EXTRA_ONLY_ON_DEVICE"
        private const val KEY_WAITING_FOR_BINDER = "WAITING_FOR_BINDER"
        private const val KEY_ACTION_BAR_VISIBLE = "TRUE"
        private const val NO_POSITION = -1

        fun previewFileIntent(context: Context?, user: User?, file: OCFile?): Intent =
            Intent(context, PreviewMediaActivity::class.java).apply {
                putExtra(EXTRA_FILE, file)
                putExtra(EXTRA_USER, user)
            }
    }
}
