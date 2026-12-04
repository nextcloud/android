/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2025 TSI-mc <surinder.kumar@t-systems.com>
 * SPDX-FileCopyrightText: 2022 Álvaro Brey <alvaro.brey@nextcloud.com>
 * SPDX-FileCopyrightText: 2018-2021 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2019 Chris Narkiewicz <hello@ezaquarii.com>
 * SPDX-FileCopyrightText: 2017 Andy Scherzinger <info@andy-scherzinger.de>
 * SPDX-FileCopyrightText: 2017 Mario Danic <mario@lovelyhq.com>
 * SPDX-FileCopyrightText: 2015 ownCloud Inc.
 * SPDX-FileCopyrightText: 2015 María Asensio Valverde <masensio@solidgear.es>
 * SPDX-FileCopyrightText: 2014 Luke Owncloud <owncloud@ohrt.org
 * SPDX-FileCopyrightText: 2014 David A. Velasco <dvelasco@solidgear.es>
 * SPDX-FileCopyrightText: 2012 Bartosz Przybylski <bart.p.pl@gmail.com>
 * SPDX-License-Identifier: GPL-2.0-only AND (AGPL-3.0-or-later OR GPL-2.0-only)
 */
package com.owncloud.android.ui.fragment

import android.animation.LayoutTransition
import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.annotation.IdRes
import androidx.appcompat.widget.SearchView
import androidx.core.content.getSystemService
import androidx.core.view.MenuProvider
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.button.MaterialButton
import com.nextcloud.android.common.ui.theme.utils.ColorRole
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.client.di.Injectable
import com.nextcloud.client.preferences.AppPreferences
import com.nextcloud.client.preferences.AppPreferencesImpl
import com.nextcloud.utils.extensions.getParcelableArgument
import com.nextcloud.utils.extensions.getTypedActivity
import com.nextcloud.utils.extensions.isLandscape
import com.nextcloud.utils.extensions.mainThread
import com.owncloud.android.R
import com.owncloud.android.databinding.EmptyListBinding
import com.owncloud.android.databinding.ListFragmentBinding
import com.owncloud.android.ui.activity.FileDisplayActivity
import com.owncloud.android.ui.activity.FolderPickerActivity
import com.owncloud.android.ui.activity.OnEnforceableRefreshListener
import com.owncloud.android.ui.adapter.filelist.FileListAdapter
import com.owncloud.android.utils.theme.ViewThemeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

open class ExtendedListFragment :
    Fragment(),
    OnEnforceableRefreshListener,
    SearchView.OnQueryTextListener,
    Injectable {

    @Inject
    lateinit var preferences: AppPreferences

    @Inject
    lateinit var accountManager: UserAccountManager

    @Inject
    lateinit var viewThemeUtils: ViewThemeUtils

    var binding: ListFragmentBinding? = null
        private set

    val recyclerView: RecyclerView?
        get() = binding?.listRoot

    protected val swipeRefreshLayout: SwipeRefreshLayout?
        get() = binding?.swipeContainingList

    var sortButton: MaterialButton? = null
        private set

    protected var switchGridViewButton: MaterialButton? = null
        private set

    private var searchView: SearchView? = null

    private val searchCloseButton: ImageView?
        get() = searchView?.findViewById(androidx.appcompat.R.id.search_close_btn)

    private var refreshListener: OnEnforceableRefreshListener? = null
    private var gridColumns = AppPreferencesImpl.DEFAULT_GRID_COLUMN
    private var shownEmptyListContent: EmptyListContent? = null
    private var folderScrollPositions = Bundle()

    val isGridEnabled: Boolean
        get() = recyclerView?.layoutManager is GridLayoutManager

    open val columnsCount: Int
        get() = gridColumns.roundToInt()

    private val maxGridColumns: Float
        get() = if (resources.isLandscape()) MAX_GRID_COLUMNS_LANDSCAPE else MAX_GRID_COLUMNS_PORTRAIT

    private val searchViewMaxWidth: Int
        get() {
            val screenWidth = resources.displayMetrics.widthPixels
            return when {
                resources.isLandscape() -> (screenWidth * SEARCH_WIDTH_RATIO_LANDSCAPE).toInt()
                activity is FolderPickerActivity -> (screenWidth * SEARCH_WIDTH_RATIO_FOLDER_PICKER).toInt()
                else -> screenWidth
            }
        }

    private val isCurrentFolderReadOnly: Boolean
        get() = getTypedActivity(FileDisplayActivity::class.java)?.getCurrentDir()?.canCreateFileAndFolder() == false

    private val searchMenuProvider = object : MenuProvider {
        override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
            val searchView = menu.findItem(R.id.action_search)?.actionView as? SearchView ?: return
            setupSearchView(searchView)
        }

        override fun onMenuItemSelected(menuItem: MenuItem): Boolean = false
    }

    //region Lifecycle
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getBundle(KEY_FOLDER_SCROLL_POSITIONS)?.let { folderScrollPositions = it }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        val binding = ListFragmentBinding.inflate(inflater, container, false)
        this.binding = binding

        gridColumns = limitToGridColumnRange(preferences.getGridColumns())
        setupRecyclerView(binding)
        setupSwipeRefreshLayout(binding.swipeContainingList)
        sortButton = findAndThemeActivityButton(R.id.sort_button)
        switchGridViewButton = findAndThemeActivityButton(R.id.switch_grid_view_button)

        return binding.root
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBundle(KEY_FOLDER_SCROLL_POSITIONS, folderScrollPositions)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        binding?.listRoot?.adapter = null
        binding = null
        sortButton = null
        switchGridViewButton = null
        searchView = null
        shownEmptyListContent = null
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        gridColumns = limitToGridColumnRange(gridColumns)
        setGridViewColumns(scaleFactor = 1f)
    }
    //endregion

    //region Setup
    private fun setupRecyclerView(binding: ListFragmentBinding) {
        binding.listRoot.run {
            setHasFooter(true)
            setEmptyView(binding.emptyList.emptyListView)
            setHasFixedSize(true)
            layoutManager = LinearLayoutManager(context)
            addPinchToResizeGrid(this)
        }
    }

    private fun addPinchToResizeGrid(recyclerView: RecyclerView) {
        val detector = ScaleGestureDetector(recyclerView.context, GridScaleListener())
        recyclerView.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                detector.onTouchEvent(e)
                return false
            }
        })
    }

    private fun setupSwipeRefreshLayout(layout: SwipeRefreshLayout) {
        viewThemeUtils.androidx.themeSwipeRefreshLayout(layout)
        layout.setOnRefreshListener(this)
    }

    private fun findAndThemeActivityButton(@IdRes id: Int): MaterialButton? =
        requireActivity().findViewById<MaterialButton>(id)?.also {
            viewThemeUtils.material.colorMaterialTextButton(it)
        }

    protected fun setRecyclerViewAdapter(adapter: RecyclerView.Adapter<*>?) {
        recyclerView?.adapter = adapter
    }

    protected fun isAccountManagerInitialized(): Boolean = ::accountManager.isInitialized
    //endregion

    //region Grid and list layout
    open fun switchToGridView() {
        if (isGridEnabled) return

        recyclerView?.layoutManager = GridLayoutManager(context, columnsCount)
    }

    open fun switchToListView() {
        if (!isGridEnabled) return

        recyclerView?.layoutManager = LinearLayoutManager(context)
    }

    fun setLayoutSwitchButton(isGrid: Boolean = isGridEnabled) {
        val button = switchGridViewButton ?: return

        if (isGrid) {
            button.contentDescription = getString(R.string.action_switch_list_view)
            button.setIconResource(R.drawable.ic_view_list)
        } else {
            button.contentDescription = getString(R.string.action_switch_grid_view)
            button.setIconResource(R.drawable.ic_view_module)
        }
    }

    protected open fun setGridViewColumns(scaleFactor: Float) {
        val layoutManager = recyclerView?.layoutManager as? GridLayoutManager ?: return
        gridColumns = limitToGridColumnRange(gridColumns * (2f - scaleFactor))

        layoutManager.spanCount = columnsCount
    }

    private fun limitToGridColumnRange(columns: Float): Float = columns.coerceIn(MIN_GRID_COLUMNS, maxGridColumns)

    private inner class GridScaleListener : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            setGridViewColumns(detector.scaleFactor)
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) {
            preferences.setGridColumns(gridColumns)
        }
    }
    //endregion

    //region Scroll position
    protected fun saveScrollPosition(folderKey: String) {
        val recyclerView = recyclerView ?: return
        val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
        val position = layoutManager.findFirstVisibleItemPosition()
        if (position == RecyclerView.NO_POSITION) return

        val offset = layoutManager.findViewByPosition(position)?.top?.minus(recyclerView.paddingTop) ?: 0
        folderScrollPositions.putParcelable(folderKey, ListScrollPosition(position, offset))
    }

    protected fun restoreScrollPosition(folderKey: String) {
        val scrollPosition = folderScrollPositions.getParcelableArgument(folderKey, ListScrollPosition::class.java)
            ?: return
        folderScrollPositions.remove(folderKey)

        val layoutManager = recyclerView?.layoutManager as? LinearLayoutManager ?: return
        layoutManager.scrollToPositionWithOffset(scrollPosition.position, scrollPosition.offset)
    }
    //endregion

    //region Search
    protected fun addSearchMenuProvider() {
        requireActivity().addMenuProvider(searchMenuProvider, viewLifecycleOwner)
    }

    private fun setupSearchView(searchView: SearchView) {
        this.searchView = searchView
        viewThemeUtils.androidx.themeToolbarSearchView(searchView)
        searchView.maxWidth = searchViewMaxWidth
        searchView.setOnQueryTextListener(this)
        searchView.setOnQueryTextFocusChangeListener { _, hasFocus ->
            lifecycleScope.launch(Dispatchers.Main) { onSearchFocusChanged(hasFocus) }
        }
        searchCloseButton?.setOnClickListener { clearSearchAndShowKeyboard() }
        searchView.findViewById<LinearLayout>(androidx.appcompat.R.id.search_bar)?.layoutTransition =
            LayoutTransition()
    }

    private fun onSearchFocusChanged(hasFocus: Boolean) {
        val activity = activity ?: return
        if (activity is FolderPickerActivity) return

        val fileListFragment = (activity as? FileDisplayActivity)?.leftFragment as? OCFileListFragment
        if (hasFocus) {
            fileListFragment?.setFabState(FabState.HIDDEN)
        } else {
            fileListFragment?.updateFabState()
        }

        if (searchView?.query.isNullOrEmpty()) {
            searchCloseButton?.isInvisible = true
        }
    }

    private fun clearSearchAndShowKeyboard() {
        val searchView = searchView ?: return
        searchView.setQuery("", true)
        searchView.requestFocus()
        searchView.onActionViewExpanded()

        context?.getSystemService<InputMethodManager>()?.showSoftInput(searchView, InputMethodManager.SHOW_IMPLICIT)
    }

    override fun onQueryTextChange(query: String): Boolean {
        searchCloseButton?.isInvisible = query.isEmpty()
        return false
    }

    override fun onQueryTextSubmit(query: String): Boolean {
        val adapter = recyclerView?.adapter as? FileListAdapter ?: return false
        performSearch(query, adapter.listOfHiddenFiles, false)
        return true
    }

    fun performSearch(query: String, listOfHiddenFiles: ArrayList<String>?, isBackPressed: Boolean) {
        when (val activity = activity) {
            is FileDisplayActivity -> performSearch(activity, query, listOfHiddenFiles, isBackPressed)
            is FolderPickerActivity -> activity.search(query)
        }
    }

    private fun performSearch(
        activity: FileDisplayActivity,
        query: String,
        listOfHiddenFiles: ArrayList<String>?,
        isBackPressed: Boolean
    ) {
        if (isBackPressed && query.isEmpty()) {
            activity.resetSearchView()
            activity.updateListOfFilesFragment()
            return
        }

        if (recyclerView?.adapter is FileListAdapter) {
            lifecycleScope.launch(Dispatchers.Main) { activity.performUnifiedSearch(query, listOfHiddenFiles) }
        }

        searchView?.clearFocus()
    }

    private fun collapseSearchView() {
        val searchView = searchView ?: return
        searchView.onActionViewCollapsed()

        val activity = activity as? FileDisplayActivity ?: return
        activity.setDrawerIndicatorEnabled(activity.isDrawerIndicatorAvailable)
        activity.hideSearchView(activity.getCurrentDir())
    }
    //endregion

    //region Refresh
    open fun setLoading(enabled: Boolean) {
        swipeRefreshLayout?.isRefreshing = enabled
    }

    fun setSwipeEnabled(enabled: Boolean) {
        swipeRefreshLayout?.isEnabled = enabled
    }

    fun setOnRefreshListener(listener: OnEnforceableRefreshListener?) {
        refreshListener = listener
    }

    override fun onRefresh() {
        collapseSearchView()
        refreshListener?.onRefresh()
    }

    override fun onRefresh(ignoreETag: Boolean) {
        refreshListener?.onRefresh(ignoreETag)
    }
    //endregion

    //region Empty list
    fun setEmptyListMessage(state: EmptyListContent) {
        setMessageForEmptyList(state)
        mainThread { swipeRefreshLayout?.isRefreshing = false }
    }

    private fun setMessageForEmptyList(state: EmptyListContent) {
        if (binding == null) return

        val content = state.forCurrentFolder()
        if (content == shownEmptyListContent) return

        shownEmptyListContent = content
        lifecycleScope.launch(Dispatchers.Main) { binding?.emptyList?.showEmptyListContent(content) }
    }

    private fun EmptyListContent.forCurrentFolder(): EmptyListContent {
        val isFolderListing = this == SearchType.NO_SEARCH || this == SearchType.GROUPFOLDER

        return if (isFolderListing && isCurrentFolderReadOnly) EmptyListState.READ_ONLY_FOLDER else this
    }

    private fun EmptyListBinding.showEmptyListContent(content: EmptyListContent) {
        val showSkeleton = content == EmptyListState.LOADING && !isGridEnabled
        emptyListSkeleton.isVisible = showSkeleton
        emptyLinearLayout.isVisible = !showSkeleton
        emptyListViewHeadline.setText(content.headline)
        emptyListViewText.setText(content.message)
        emptyListViewText.isVisible = true

        showEmptyListIcon(emptyListIcon, content)
    }

    private fun showEmptyListIcon(iconView: ImageView, content: EmptyListContent) {
        val icon = content.icon
        iconView.isVisible = icon != null
        if (icon == null) return

        if (content.tintIcon) {
            iconView.setImageDrawable(viewThemeUtils.platform.tintDrawable(iconView.context, icon, ColorRole.PRIMARY))
        } else {
            iconView.setImageResource(icon)
        }
    }
    //endregion

    companion object {
        protected val TAG: String = ExtendedListFragment::class.java.simpleName

        private const val KEY_FOLDER_SCROLL_POSITIONS = "FOLDER_SCROLL_POSITIONS"
        private const val MIN_GRID_COLUMNS = 2f
        private const val MAX_GRID_COLUMNS_PORTRAIT = 5f
        private const val MAX_GRID_COLUMNS_LANDSCAPE = 10f
        private const val SEARCH_WIDTH_RATIO_LANDSCAPE = 0.4
        private const val SEARCH_WIDTH_RATIO_FOLDER_PICKER = 0.8
    }
}
