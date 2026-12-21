/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-FileCopyrightText: 2026 Daniele Verducci <daniele.verducci@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.ui.preview.media

import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.activity.addCallback
import androidx.annotation.IdRes
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.core.view.MenuProvider
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.client.player.cast.MediaCastHelper
import com.nextcloud.client.player.cast.MediaCastState
import com.nextcloud.client.player.media3.PlaybackModel
import com.nextcloud.client.player.media3.PlaybackQueueLoader
import com.nextcloud.client.player.model.PlayerThumbnailLoader
import com.nextcloud.client.player.model.file.PlaybackCollection
import com.nextcloud.client.player.model.file.PlaybackFile
import com.nextcloud.client.player.model.state.PlaybackState
import com.nextcloud.client.player.model.state.PlayerState
import com.nextcloud.client.player.model.state.VideoSize
import com.nextcloud.client.player.ui.MediaNavigator
import com.nextcloud.client.player.util.PlayerUtil.applyVideoSize
import com.nextcloud.client.player.util.PlayerUtil.isPictureInPictureAllowed
import com.nextcloud.client.player.util.PlayerUtil.ownsPlayback
import com.nextcloud.client.player.util.PlayerUtil.toPlaybackFile
import com.nextcloud.ui.fileactions.FileAction
import com.nextcloud.ui.fileactions.FileActionHandler
import com.nextcloud.ui.fileactions.FileActionHost
import com.nextcloud.ui.fileactions.FileActionsBottomSheet
import com.nextcloud.utils.SnackbarUtil
import com.nextcloud.utils.extensions.addPaddingForNavBar
import com.nextcloud.utils.extensions.getParcelableArgument
import com.nextcloud.utils.extensions.getSerializableArgument
import com.nextcloud.utils.extensions.setVisibilityWithAnimation
import com.owncloud.android.R
import com.owncloud.android.databinding.PreviewPlaybackFragmentBinding
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.operations.FetchRemoteFileOperation
import com.owncloud.android.utils.MimeTypeUtil
import com.owncloud.android.utils.theme.ViewThemeUtils
import dagger.android.support.AndroidSupportInjection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

class PreviewPlaybackFragment :
    Fragment(),
    PlaybackModel.Listener {

    companion object {
        private val TAG = PreviewPlaybackFragment::class.java.simpleName
        private const val ARGUMENT_FILE = "ARGUMENT_FILE"
        private const val ARGUMENT_COLLECTION = "ARGUMENT_COLLECTION"
        private const val ARGUMENT_AUTOPLAY = "ARGUMENT_AUTOPLAY"
        private const val SURFACE_ALPHA_VISIBLE = 1f
        private const val SURFACE_ALPHA_HIDDEN = 0f
        private val PLAYBACK_PAUSING_ACTIONS = setOf(R.id.action_stream_media, R.id.action_remove_file)

        fun newInstance(file: OCFile, collection: PlaybackCollection, autoplay: Boolean = false) =
            PreviewPlaybackFragment().apply {
                arguments = bundleOf(
                    ARGUMENT_FILE to file,
                    ARGUMENT_COLLECTION to collection,
                    ARGUMENT_AUTOPLAY to autoplay
                )
            }
    }

    @Inject
    lateinit var playbackModel: PlaybackModel

    @Inject
    lateinit var playbackQueueLoader: PlaybackQueueLoader

    @Inject
    lateinit var playerThumbnailLoader: PlayerThumbnailLoader

    @Inject
    lateinit var accountManager: UserAccountManager

    @Inject
    lateinit var viewThemeUtils: ViewThemeUtils

    @Inject
    lateinit var fileActionHandler: FileActionHandler

    @Inject
    lateinit var mediaCastHelper: MediaCastHelper

    private lateinit var binding: PreviewPlaybackFragmentBinding
    private lateinit var file: OCFile
    private lateinit var playbackFile: PlaybackFile
    private var playbackCollection = PlaybackCollection.FOLDER
    private var autoplay: Boolean = false
    private var wasCurrentItem = false
    private var renderedVideoSize: VideoSize? = null

    private var pictureInPictureCallback: OnBackPressedCallback? = null

    private val previewActivity: PreviewMediaActivity?
        get() = activity as? PreviewMediaActivity

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AndroidSupportInjection.inject(this)
        file = arguments.getParcelableArgument(ARGUMENT_FILE, OCFile::class.java)
            ?: throw IllegalArgumentException("bundle is not containing a file")
        playbackFile = file.toPlaybackFile()
        playbackCollection = arguments.getSerializableArgument(ARGUMENT_COLLECTION, PlaybackCollection::class.java)
            ?: PlaybackCollection.FOLDER
        autoplay = arguments?.getBoolean(ARGUMENT_AUTOPLAY) == true
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        binding = PreviewPlaybackFragmentBinding.inflate(inflater, container, false)
        loadThumbnail()
        registerPictureInPictureOnBack()
        binding.playerControlView.navigator = activity as? MediaNavigator
        binding.playerControlView.addPaddingForNavBar()
        binding.playerControlView.isVisible = previewActivity?.isActionBarVisible != false
        binding.surfaceView.setOnClickListener { toggleFullScreen() }
        updatePlayerControlsVisibility()
        binding.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (ownsPlayback(binding.surfaceView)) render(playbackModel.state)
        }
        if (MimeTypeUtil.isVideo(file.mimeType)) {
            toggleToFullScreenAutomatically()
        }
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        mediaCastHelper.castMedia(
            viewLifecycleOwner,
            requireContext(),
            file,
            ::castStartPosition,
            ::onCastStateChanged
        )
        viewThemeUtils.material.colorMaterialButtonPrimaryFilled(binding.castOverlayClose)
        binding.castOverlayClose.setOnClickListener {
            mediaCastHelper.stopCasting(requireContext())
            requireActivity().finish()
        }
        requireActivity().addMenuProvider(
            object : MenuProvider {
                override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                    mediaCastHelper.addCastButton(requireContext(), menu)
                    menuInflater.inflate(R.menu.custom_menu_placeholder, menu)
                    val item = menu.findItem(R.id.custom_menu_placeholder_item)
                    item.icon?.let {
                        item.setIcon(
                            viewThemeUtils.platform.colorDrawable(
                                it,
                                ContextCompat.getColor(requireContext(), R.color.white)
                            )
                        )
                    }
                }

                override fun onMenuItemSelected(menuItem: MenuItem): Boolean = when (menuItem.itemId) {
                    R.id.custom_menu_placeholder_item -> {
                        onOverflowClick()
                        true
                    }

                    else -> false
                }
            },
            viewLifecycleOwner,
            Lifecycle.State.RESUMED
        )
    }

    private fun toggleToFullScreenAutomatically() {
        lifecycleScope.launch {
            delay(5.seconds)
            if (previewActivity?.isActionBarVisible == true) {
                toggleFullScreen()
            }
        }
    }

    private fun onOverflowClick(isManualClick: Boolean = false) {
        val storageManager = previewActivity?.storageManager ?: return
        val updatedFile = storageManager.getFileById(file.fileId)

        // check for albums file for album file both local and remoteId will be same configured at operation level
        if (!isManualClick && updatedFile != null && updatedFile.localId.toString() == updatedFile.remoteId) {
            fetchFileMetaDataIfAbsent(updatedFile)
            return
        }

        updatedFile?.let { actionsFile ->
            val additionalFilter = FileAction.getFilePreviewActions(actionsFile)
            FileActionsBottomSheet.newInstance(actionsFile, false, additionalFilter)
                .setResultListener(childFragmentManager, viewLifecycleOwner) { itemId: Int ->
                    onFileActionChosen(itemId)
                }
                .show(childFragmentManager, "actions")
        }
    }

    private fun fetchFileMetaDataIfAbsent(ocFile: OCFile) {
        val previewActivity = previewActivity ?: return
        val context = context ?: return

        previewActivity.showLoadingDialog(getString(R.string.wait_a_moment))
        lifecycleScope.launch(Dispatchers.IO) {
            val operation = FetchRemoteFileOperation(
                context,
                accountManager.user,
                ocFile,
                removeFileFromDb = true,
                storageManager = previewActivity.storageManager
            )
            val result = operation.execute(context)

            withContext(Dispatchers.Main) {
                previewActivity.dismissLoadingDialog()

                if (result?.isSuccess == true && result.resultData != null) {
                    file = result.resultData as OCFile
                    onOverflowClick(isManualClick = true)
                } else {
                    Log_OC.d(TAG, result?.logMessage)
                    SnackbarUtil.show(binding.root, result.getLogMessage(context))
                }
            }
        }
    }

    private fun onFileActionChosen(@IdRes itemId: Int) {
        val previewActivity = previewActivity ?: return
        if (itemId in PLAYBACK_PAUSING_ACTIONS) {
            playbackModel.pause()
        }

        val host = FileActionHost(previewActivity, parentFragmentManager, view, null)
        fileActionHandler.handle(itemId, listOf(file), host)
    }

    private fun registerPictureInPictureOnBack() {
        if (!MimeTypeUtil.isVideo(file.mimeType)) {
            return
        }

        if (!requireContext().isPictureInPictureAllowed()) {
            return
        }

        pictureInPictureCallback = requireActivity().onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            enabled = false
        ) {
            if (previewActivity?.enterPictureInPicture() == true) {
                return@addCallback
            }

            isEnabled = false
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
    }

    override fun onStart() {
        super.onStart()
        playbackModel.addListener(this)
        render(playbackModel.state)
    }

    override fun onResume() {
        super.onResume()
        pictureInPictureCallback?.isEnabled = true
        preparePlayback()
        binding.playerControlView.onStart()
        render(playbackModel.state)
    }

    override fun onPause() {
        pictureInPictureCallback?.isEnabled = false
        binding.playerControlView.onStop()
        if (!isInPictureInPictureMode() && isCurrentItem(playbackModel.state)) {
            playbackModel.pause()
            playbackModel.setVideoSurfaceView(null)
        }
        super.onPause()
    }

    override fun onStop() {
        playbackModel.removeListener(this)
        super.onStop()
    }

    override fun onDestroyView() {
        playbackModel.clearVideoSurfaceView(binding.surfaceView)
        binding.playerControlView.navigator = null
        pictureInPictureCallback?.remove()
        pictureInPictureCallback = null
        super.onDestroyView()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode)
        render(playbackModel.state)
    }

    override fun onPlaybackUpdate(state: PlaybackState) {
        render(state)
    }

    /**
     * Reuses the queue the player already holds when it contains this page, so that swiping between media pages
     * does not rebuild it.
     */
    private fun preparePlayback() {
        val state = playbackModel.state
        if (state != null && state.currentFiles.any { it.id == playbackFile.id }) {
            playbackModel.switchToFile(playbackFile)
            if (autoplay) {
                playbackModel.play()
            }
        } else {
            playbackQueueLoader.load(this, file, playbackCollection) {
                if (autoplay) {
                    playbackModel.play()
                }
            }
        }
    }

    private fun isCurrentItem(state: PlaybackState?): Boolean = state?.currentItemState?.file?.id == playbackFile.id

    private fun castStartPosition(): Long = playbackModel.state
        ?.takeIf(::isCurrentItem)
        ?.currentItemState
        ?.currentTimeInMilliseconds
        ?: 0L

    private fun onCastStateChanged(state: MediaCastState) {
        if (state != MediaCastState.STOPPED) {
            playbackModel.pause()
        }
        binding.castOverlay.isVisible = state == MediaCastState.PLAYING
    }

    private fun loadThumbnail() {
        viewLifecycleOwner.lifecycleScope.launch {
            val context = context ?: return@launch
            val size = context.resources.getDimension(R.dimen.player_album_cover_size).toInt()
            playerThumbnailLoader.await(playbackFile, size, size)?.let(binding.thumbnail::setImageBitmap)
        }
    }

    private fun render(state: PlaybackState?) {
        updatePlayerControlsVisibility()

        if (isCurrentItem(state)) {
            wasCurrentItem = true
            showVideo(state?.currentItemState?.videoSize)

            // Keep the screen on while playing. This works because it's called at every playback update and when
            // the surfaceview is not visible (scrolled away, app in background...)
            binding.surfaceView.keepScreenOn = state?.currentItemState?.playerState == PlayerState.PLAYING

            return
        }

        val playbackMovedOn = wasCurrentItem && ownsPlayback(binding.surfaceView)
        wasCurrentItem = false
        renderedVideoSize = null
        binding.surfaceView.visibility = View.GONE
        if (playbackMovedOn) {
            showPageOfCurrentItem(state)
        }
    }

    private fun showPageOfCurrentItem(state: PlaybackState?) {
        val previewActivity = previewActivity ?: return
        val localId = state?.currentItemState?.file?.id?.toLongOrNull()
        if (localId != null && previewActivity.showFilePage(localId)) return

        if (isInPictureInPictureMode()) {
            previewActivity.finishKeepingPlayback()
        }
    }

    private fun isInPictureInPictureMode(): Boolean = activity?.isInPictureInPictureMode == true

    private fun toggleFullScreen() {
        val previewActivity = previewActivity ?: return
        binding.playerControlView.setVisibilityWithAnimation(!previewActivity.isActionBarVisible)
        previewActivity.toggleFullScreen()
    }

    private fun updatePlayerControlsVisibility() {
        if (isInPictureInPictureMode()) {
            binding.playerControlView.isVisible = false
            return
        }

        if (previewActivity?.isActionBarVisible == true) {
            binding.playerControlView.isVisible = true
        }
    }

    private fun showVideo(videoSize: VideoSize?) {
        if (ownsPlayback(binding.surfaceView)) {
            playbackModel.setVideoSurfaceView(binding.surfaceView)
        }

        val size = videoSize ?: renderedVideoSize
        renderedVideoSize = size

        binding.surfaceView.visibility = View.VISIBLE
        binding.surfaceView.alpha = if (size != null) SURFACE_ALPHA_VISIBLE else SURFACE_ALPHA_HIDDEN

        if (size != null) {
            binding.surfaceView.applyVideoSize(size)
        }
    }
}
