/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2023 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2023 TSI-mc
 * SPDX-FileCopyrightText: 2019 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2019 Nextcloud GmbH
 * SPDX-License-Identifier: GPL-3.0-or-later AND AGPL-3.0-or-later
 */
package com.owncloud.android.ui.fragment

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Bundle
import android.os.Parcelable
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.nextcloud.android.common.ui.theme.utils.ColorRole
import com.nextcloud.utils.extensions.getParcelableArgument
import com.nextcloud.utils.extensions.getTypedActivity
import com.nextcloud.utils.extensions.isLandscape
import com.nextcloud.utils.extensions.setVisibleIf
import com.nextcloud.utils.extensions.toGalleryItems
import com.owncloud.android.R
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.datamodel.ThumbnailsCacheManager
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.ui.EmptyRecyclerView
import com.owncloud.android.ui.activity.AlbumsPickerActivity
import com.owncloud.android.ui.activity.FileDisplayActivity
import com.owncloud.android.ui.activity.FolderPickerActivity
import com.owncloud.android.ui.activity.ToolbarActivity
import com.owncloud.android.ui.adapter.filelist.CommonFileListAdapterInterface
import com.owncloud.android.ui.adapter.GalleryAdapter
import com.owncloud.android.ui.asynctasks.GallerySearchTask
import com.owncloud.android.ui.fragment.GalleryFragmentBottomSheetDialog.MediaState
import com.owncloud.android.ui.fragment.helper.ColumnCount
import com.owncloud.android.ui.fragment.helper.GalleryPaginationState
import com.owncloud.android.ui.fragment.helper.GalleryPinchListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.nextcloud.utils.AppConstants.MILLIS_PER_SECOND

@Suppress("ForbiddenComment", "MagicNumber", "MaxLineLength")
class GalleryFragment :
    OCFileListFragment(),
    GalleryFragmentBottomSheetActions {
    private var photoSearchTask: Job? = null
    private var showGalleryJob: Job? = null
    private var endDate: Long = 0
    private val limit = 150
    private var loadedItemCount = INITIAL_GALLERY_WINDOW
    private var restoreScrollPending = false
    private var scrollAnchorFile: OCFile? = null
    private var galleryAdapter: GalleryAdapter? = null

    private var bottomSheet: GalleryFragmentBottomSheetDialog? = null

    private val showPaginationLoader = Runnable { binding?.paginationLoader.setVisibleIf(true) }

    private var shownItemCount = 0

    private var paginationState = GalleryPaginationState.IDLE
        set(value) {
            if (field == value) {
                return
            }

            field = value
            updatePaginationLoader()
        }

    override var columnsCount: Int = 0
        private set

    private var isFromAlbum = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isSearchFragment = true
        arguments?.let {
            isFromAlbum = it.getBoolean(AlbumsPickerActivity.EXTRA_FROM_ALBUM, false)
        }
        bottomSheet = GalleryFragmentBottomSheetDialog()
        columnsCount = defaultColumnsCount(resources.isLandscape())
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        registerRefreshSearchEventReceiver()
        if (!isFromAlbum) {
            addMenuProvider()
        }
    }

    private fun addMenuProvider() {
        val menuHost: MenuHost = requireActivity()
        menuHost.addMenuProvider(
            object : MenuProvider {
                override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                    menuInflater.inflate(R.menu.fragment_gallery_three_dots, menu)
                    val menuItem = menu.findItem(R.id.action_three_dot_icon)
                    viewThemeUtils.platform.colorMenuItemText(requireContext(), menuItem)
                }

                override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                    val sheet = bottomSheet ?: return false
                    if (menuItem.itemId != R.id.action_three_dot_icon) {
                        return false
                    }

                    if (!sheet.isVisible) {
                        sheet.show(childFragmentManager, FRAGMENT_TAG_BOTTOM_SHEET)
                    }

                    return true
                }
            },
            viewLifecycleOwner,
            Lifecycle.State.RESUMED
        )
    }

    private fun registerRefreshSearchEventReceiver() {
        val filter = IntentFilter(REFRESH_SEARCH_EVENT_RECEIVER)
        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(refreshSearchEventReceiver, filter)
    }

    private val refreshSearchEventReceiver: BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            showAllGalleryItems()
        }
    }

    override fun onDestroyView() {
        showGalleryJob?.cancel()
        showGalleryJob = null

        photoSearchTask?.cancel()
        photoSearchTask = null

        LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(refreshSearchEventReceiver)

        binding?.paginationLoader?.removeCallbacks(showPaginationLoader)

        galleryAdapter = null

        super.onDestroyView()
    }

    override fun onPause() {
        super.onPause()
        cancelGallerySearchTask()
        savedScrollState = recyclerView?.layoutManager?.onSaveInstanceState()
        savedLoadedItemCount = loadedItemCount
        savedMediaState = bottomSheet?.currMediaState
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        val v = super.onCreateView(inflater, container, savedInstanceState)

        recyclerView?.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING &&
                    paginationState == GalleryPaginationState.FAILED
                ) {
                    paginationState = GalleryPaginationState.IDLE
                }
            }

            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                loadMoreWhenEndReached(recyclerView, dy)
            }
        })

        setupPinchToChangeColumns()

        Log_OC.i(this, "onCreateView() in GalleryFragment end")
        return v
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)

        currentSearchType = SearchType.GALLERY_SEARCH

        menuItemAddRemoveValue = MenuItemAddRemove.REMOVE_GRID_AND_SORT
        requireActivity().invalidateOptionsMenu()

        if (savedMediaState != null) {
            bottomSheet?.currMediaState = savedMediaState!!
        }
        updateSubtitle(bottomSheet?.currMediaState)

        // Restore the previously loaded window so a saved scroll position still resolves to a valid item.
        loadedItemCount = savedLoadedItemCount ?: INITIAL_GALLERY_WINDOW
        restoreScrollPending = savedScrollState != null

        handleSearchEvent()
    }

    override fun setAdapter(args: Bundle?) {
        (recyclerView as? EmptyRecyclerView)?.setHasFooter(false)

        galleryAdapter = GalleryAdapter(
            requireContext(),
            accountManager.user,
            this,
            requireContainerActivity(),
            viewThemeUtils,
            this.columnsCount,
            ThumbnailsCacheManager.getThumbnailDimension(),
            thumbnailGenerator
        )
        galleryAdapter?.setHasStableIds(true)
        setRecyclerViewAdapter(galleryAdapter)

        binding?.paginationProgress?.let {
            viewThemeUtils.platform.colorCircularProgressBar(it, ColorRole.PRIMARY)
        }

        val layoutManager = GridLayoutManager(context, 1)
        galleryAdapter?.setLayoutManager(layoutManager)
        recyclerView?.run {
            setLayoutManager(layoutManager)
            setItemViewCacheSize(ITEM_VIEW_CACHE_SIZE)
            itemAnimator = null
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        columnsCount = defaultColumnsCount(newConfig.isLandscape())
        galleryAdapter?.changeColumn(columnsCount)
        showAllGalleryItems()
    }

    override fun onRefresh() {
        super.onRefresh()
        restartPagination()
        handleSearchEvent()
    }

    override val commonAdapter: CommonFileListAdapterInterface?
        get() = galleryAdapter

    val currentMediaState: MediaState?
        get() = bottomSheet?.currMediaState

    override fun onResume() {
        super.onResume()

        val fda = getTypedActivity(FileDisplayActivity::class.java)
        fda?.setActionBarTitle(getString(R.string.drawer_item_gallery))
        fda?.setMainFabVisible(false)
    }

    private fun handleSearchEvent() {
        applySearchEvent(searchEvent)

        if (galleryAdapter?.isEmpty() != false) {
            setEmptyListMessage(EmptyListState.LOADING)
        }

        // always show first stored items
        showAllGalleryItems()

        setFabState(FabState.HIDDEN)

        searchAndDisplay()
    }

    private fun searchAndDisplay() {
        if (paginationState == GalleryPaginationState.LOADING || endDate > 0) {
            // fix an issue when the method is called after loading the gallery and pressing play on a movie
            // to avoid reloading, check if endDate has already a value which is not -1 or 0
            return
        }

        endDate = System.currentTimeMillis() / MILLIS_PER_SECOND
        runGallerySearchTask()
    }

    private fun updatePaginationLoader() {
        val loader = binding?.paginationLoader ?: return
        loader.removeCallbacks(showPaginationLoader)

        if (paginationState == GalleryPaginationState.LOADING && galleryAdapter?.isEmpty() == false) {
            loader.postDelayed(showPaginationLoader, PAGINATION_LOADER_DELAY_IN_MS)
        } else {
            loader.setVisibleIf(false)
        }
    }

    fun searchCompleted(result: GallerySearchTask.Result) {
        if (!isAdded) return

        photoSearchTask = null
        paginationState = result.toPaginationState()

        if (result.resultCode == RemoteOperationResult.ResultCode.OUT_OF_MEMORY) {
            setEmptyListMessage(EmptyListState.OUT_OF_MEMORY)
            return
        }

        if (result.nextEndDate > -1) {
            endDate = result.nextEndDate
        }

        showAllGalleryItems()

        Log_OC.d(this, "End gallery search")
    }

    private fun GallerySearchTask.Result.toPaginationState(): GalleryPaginationState = when {
        !isSuccess -> GalleryPaginationState.FAILED
        emptySearch || nextEndDate >= endDate -> GalleryPaginationState.END_REACHED
        else -> GalleryPaginationState.IDLE
    }

    override fun selectMediaFolder() {
        val intent = Intent(requireActivity(), FolderPickerActivity::class.java).apply {
            putExtra(FolderPickerActivity.EXTRA_ACTION, FolderPickerActivity.CHOOSE_LOCATION)
        }
        folderPickerLauncher.launch(intent)
    }

    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            val chosenFolder = data?.getParcelableArgument(FolderPickerActivity.EXTRA_FOLDER, OCFile::class.java)

            if (chosenFolder != null) {
                preferences.setLastSelectedMediaFolder(chosenFolder.remotePath)
                searchAndDisplayAfterChangingFolder()
            }
        }
    }

    private fun searchAndDisplayAfterChangingFolder() {
        // TODO: Fix folder change, it seems it doesn't work at all
        restartPagination()
        loadedItemCount = INITIAL_GALLERY_WINDOW
        restoreScrollPending = false
        clearSavedViewState()
        endDate = System.currentTimeMillis() / MILLIS_PER_SECOND
        runGallerySearchTask()
    }

    private fun runGallerySearchTask() {
        val containerActivity = containerActivity
        if (containerActivity == null) {
            Log_OC.w(TAG, "container activity is null, can't run search task")
            return
        }

        paginationState = GalleryPaginationState.LOADING

        photoSearchTask = GallerySearchTask(
            this,
            accountManager.user,
            containerActivity.storageManager,
            endDate,
            limit
        ).execute()
    }

    private fun cancelGallerySearchTask() {
        photoSearchTask?.cancel()
        photoSearchTask = null

        if (paginationState == GalleryPaginationState.LOADING) {
            paginationState = GalleryPaginationState.IDLE
        }
    }

    private fun restartPagination() {
        cancelGallerySearchTask()

        paginationState = GalleryPaginationState.IDLE
    }

    private fun loadMoreWhenEndReached(recyclerView: RecyclerView, dy: Int) {
        if (dy <= 0) return

        val layoutManager = recyclerView.layoutManager as? GridLayoutManager ?: return
        val lastVisibleItem = layoutManager.findLastVisibleItemPosition()
        if (lastVisibleItem == RecyclerView.NO_POSITION) return

        if (lastVisibleItem >= layoutManager.itemCount - LOAD_MORE_THRESHOLD_ROWS) {
            loadMore()
            return
        }

        if (isNotYetSynced(lastVisibleItem)) {
            loadNextPage()
        }
    }

    private fun isNotYetSynced(position: Int): Boolean {
        val file = galleryAdapter?.getItem(position) ?: return false

        return file.modificationTimestamp / MILLIS_PER_SECOND < endDate
    }

    private fun loadMoreIfListEndVisible() {
        val recyclerView = recyclerView ?: return
        if (recyclerView.canScrollVertically(SCROLL_DIRECTION_DOWN)) return

        loadMore()
    }

    private fun loadMore() {
        expandGalleryWindow()

        loadNextPage()
    }

    private fun expandGalleryWindow() {
        if (shownItemCount < loadedItemCount) return

        loadedItemCount += GALLERY_WINDOW_INCREMENT
        showAllGalleryItems()
    }

    private fun loadNextPage() {
        if (paginationState != GalleryPaginationState.IDLE) return

        runGallerySearchTask()
    }

    override fun updateMediaContent(mediaState: MediaState) {
        loadedItemCount = INITIAL_GALLERY_WINDOW
        restoreScrollPending = false
        clearSavedViewState()
        showAllGalleryItems()
    }

    fun showAllGalleryItems() {
        val mediaState = bottomSheet?.currMediaState ?: return
        val rowLayout = galleryAdapter?.rowLayout() ?: return

        val mimeFilter = when (mediaState) {
            MediaState.MEDIA_STATE_PHOTOS_ONLY -> IMAGE_MIME_FILTER
            MediaState.MEDIA_STATE_VIDEOS_ONLY -> VIDEO_MIME_FILTER
            else -> null
        }

        showGalleryJob?.cancel()
        showGalleryJob = lifecycleScope.launch(Dispatchers.Default) {
            val remotePath = preferences.getLastSelectedMediaFolder()
            val items = requireContainerActivity().storageManager.getGalleryItemsPageSuspended(
                remotePath,
                mimeFilter,
                loadedItemCount
            )

            val galleryItems = items.toGalleryItems(rowLayout)

            withContext(Dispatchers.Main) {
                if (galleryItems.isEmpty()) {
                    showEmptyGalleryMessage()
                }
                shownItemCount = items.size
                galleryAdapter?.updateList(galleryItems)
                updatePaginationLoader()
                updateSubtitle(mediaState)
                scrollToAnchorFile()

                if (restoreScrollPending && galleryItems.isNotEmpty()) {
                    restoreScrollPending = false
                    savedScrollState?.let { state ->
                        savedScrollState = null
                        recyclerView?.layoutManager?.onRestoreInstanceState(state)
                    }
                }

                recyclerView?.post { loadMoreIfListEndVisible() }
            }
        }
    }

    private fun showEmptyGalleryMessage() {
        if (paginationState == GalleryPaginationState.LOADING) {
            setEmptyListMessage(EmptyListState.LOADING)
        } else {
            setEmptyListMessage(SearchType.GALLERY_SEARCH)
        }
    }

    private fun updateSubtitle(mediaState: MediaState?) {
        val toolbarActivity = getTypedActivity(ToolbarActivity::class.java)
        if (!isAdded || toolbarActivity == null || isFromAlbum) {
            return
        }

        toolbarActivity.runOnUiThread {
            if (!isAdded) {
                return@runOnUiThread
            }

            val subTitle = when (mediaState) {
                MediaState.MEDIA_STATE_PHOTOS_ONLY -> {
                    resources.getString(R.string.subtitle_photos_only)
                }

                MediaState.MEDIA_STATE_VIDEOS_ONLY -> {
                    resources.getString(R.string.subtitle_videos_only)
                }

                else -> {
                    resources.getString(R.string.subtitle_photos_videos)
                }
            }

            toolbarActivity.updateToolbarSubtitle(subTitle)
        }
    }

    fun addImagesToAlbum(checkedFiles: Set<OCFile>) {
        if (!isFromAlbum) {
            return
        }

        getTypedActivity(AlbumsPickerActivity::class.java)?.addFilesToAlbum(checkedFiles)
        exitSelectionMode()
        requireActivity().finish()
    }

    override fun setGridViewColumns(scaleFactor: Float) = Unit

    private fun setupPinchToChangeColumns() {
        val detector = ScaleGestureDetector(requireContext(), GalleryPinchListener(::changeColumnsBy))
        recyclerView?.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                detector.onTouchEvent(e)
                if (e.actionMasked != MotionEvent.ACTION_POINTER_DOWN) {
                    return false
                }

                rv.parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {
                detector.onTouchEvent(e)
            }
        })
    }

    private fun defaultColumnsCount(isLandscape: Boolean): Int =
        if (isLandscape) ColumnCount.Wide.landscape else ColumnCount.Normal.portrait

    private fun changeColumnsBy(delta: Int) {
        val maxColumns = ColumnCount.Wide.get(resources.isLandscape())
        val updated = (columnsCount + delta).coerceIn(MIN_COLUMNS, maxColumns)
        if (updated == columnsCount) {
            return
        }

        columnsCount = updated
        galleryAdapter?.changeColumn(columnsCount)
        scrollAnchorFile = scrollAnchorFile ?: firstVisibleFile()
        showAllGalleryItems()
    }

    private fun firstVisibleFile(): OCFile? {
        val layoutManager = recyclerView?.layoutManager as? GridLayoutManager ?: return null
        val first = layoutManager.findFirstVisibleItemPosition()
        val last = layoutManager.findLastVisibleItemPosition()
        if (first == RecyclerView.NO_POSITION) {
            return null
        }

        return (first..last).firstNotNullOfOrNull { galleryAdapter?.getItem(it) }
    }

    private fun scrollToAnchorFile() {
        val file = scrollAnchorFile ?: return
        scrollAnchorFile = null

        val position = galleryAdapter?.getItemPosition(file) ?: return
        if (position < 0) {
            return
        }

        (recyclerView?.layoutManager as? GridLayoutManager)?.scrollToPositionWithOffset(position, 0)
    }

    fun markAsFavorite(remotePath: String, favorite: Boolean) {
        galleryAdapter?.markAsFavorite(remotePath, favorite)
    }

    companion object {
        private const val LOAD_MORE_THRESHOLD_ROWS = 20
        private const val SCROLL_DIRECTION_DOWN = 1
        private const val MIN_COLUMNS = 1
        private const val FRAGMENT_TAG_BOTTOM_SHEET = "data"
        private const val ITEM_VIEW_CACHE_SIZE = 8
        private const val PAGINATION_LOADER_DELAY_IN_MS = 500L

        private const val INITIAL_GALLERY_WINDOW = 500
        private const val GALLERY_WINDOW_INCREMENT = 500
        private const val IMAGE_MIME_FILTER = "image/%"
        private const val VIDEO_MIME_FILTER = "video/%"

        const val REFRESH_SEARCH_EVENT_RECEIVER: String = "refreshSearchEventReceiver"

        // Kept across the activity recreation that happens when returning from the media preview,
        // so the grid reopens at the same scroll position and with the same loaded window.
        private var savedScrollState: Parcelable? = null
        private var savedLoadedItemCount: Int? = null
        private var savedMediaState: MediaState? = null

        fun clearSavedViewState() {
            savedScrollState = null
            savedLoadedItemCount = null
            savedMediaState = null
        }
    }
}
