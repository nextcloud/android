/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.nextcloud.client.preferences

import com.nextcloud.appReview.AppReviewShownModel
import com.nextcloud.client.jobs.LogEntry
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.ui.fragment.FolderLayout
import com.owncloud.android.utils.FileSortOrder

interface AppPreferences {
    val isKeysReInitEnabled: Boolean
    var pushToken: String
    val isDarkModeEnabled: Boolean
    var isShowHiddenFilesEnabled: Boolean
    val isSortFoldersBeforeFiles: Boolean
    val isSortFavoritesFirst: Boolean
    var isShowEcosystemApps: Boolean

    /**
     * The selected file extension position the user selected to do the
     * last upload of a url file shared from other app.
     */
    var uploadUrlFileExtensionUrlSelectedPos: Int

    /**
     * The selected map file extension position the user selected to
     * do the last upload of a url file shared from other app.
     */
    var uploadMapFileExtensionUrlSelectedPos: Int

    /**
     * The last local path where the user selected to do an upload from.
     *
     * Absolute path to a folder, or empty String if never saved before.
     */
    var uploadFromLocalLastPath: String

    /**
     * The path where the user selected to do the last upload of a file shared from other app.
     *
     * Absolute path to a folder, or empty String if never saved before.
     */
    var lastUploadPath: String

    var lockPreference: AppLock


    val passCode: Array<String?>

    /**
     * Gets the auto upload paths flag last set.
     *
     * @return ascending order     the legacy cleaning flag, default is false
     */
    var isAutoUploadPathsUpdateEnabled: Boolean

    /**
     * Gets the auto upload split out flag last set.
     *
     * @return ascending order     the legacy cleaning flag, default is false
     */
    var isAutoUploadSplitEntriesEnabled: Boolean

    val isAutoUploadInitialized: Boolean

    /**
     * Gets the legacy cleaning flag last set.
     *
     * @return ascending order     the legacy cleaning flag, default is false
     */
    var isLegacyClean: Boolean

    var isKeysMigrationEnabled: Boolean
    var isStoragePathFixEnabled: Boolean
    var isShowDetailedTimestampEnabled: Boolean
    var isShowMediaScanNotifications: Boolean

    var uploaderBehaviour: Int
    var darkThemeMode: DarkMode
    var gridColumns: Float
    var lockTimestamp: Long
    var lastSeenVersionCode: Int
    val isStoragePathValid: Boolean
    var currentAccountName: String?

    /**
     * Gets status of migration to user id, default false
     *
     * @return true: migration done: every account has userId, false: pending accounts without userId
     */
    val isUserIdMigrated: Boolean

    var photoSearchTimestamp: Long
    var uidPid: String
    var calendarLastBackup: Long
    var isGlobalUploadPaused: Boolean
    var isStoragePermissionRequested: Boolean
    val inAppReviewData: AppReviewShownModel?
    var lastSelectedMediaFolder: String
    val isTwoWaySyncEnabled: Boolean
    var twoWaySyncInterval: Long
    var passCodeDelay: Int
    var lastDisplayedAccountName: String?

    fun setKeysReInitEnabled()

    fun instantPictureUploadEnabled(): Boolean

    fun instantVideoUploadEnabled(): Boolean

    fun setSortFoldersBeforeFiles(enabled: Boolean)

    fun setSortFavoritesFirst(enabled: Boolean)


    fun getFolderLayout(layout: FolderLayout): String
    fun setFolderLayout(layout: FolderLayout, layoutName: String)
    fun setPassCode(d1: String?, d2: String?, d3: String?, d4: String?)
    fun setAutoUploadInit(autoUploadInit: Boolean)

    fun getSortOrderByFolder(folder: OCFile?): FileSortOrder
    fun setSortOrder(folder: OCFile?, sortOrder: FileSortOrder)
    fun setSortOrder(type: FileSortOrder.Type, sortOrder: FileSortOrder)
    fun getSortOrderByType(type: FileSortOrder.Type, defaultOrder: FileSortOrder): FileSortOrder
    fun getSortOrderByType(type: FileSortOrder.Type): FileSortOrder
    fun saveLogEntry(logEntryList: List<LogEntry>)
    fun readLogEntry(): List<LogEntry>
    fun removeLegacyPreferences()

    /**
     * Clears all user preferences.
     *
     * @implNote this clears only shared preferences, not preferences kept in account manager
     */
    fun clear()

    fun getStoragePath(defaultPath: String): String
    fun setStoragePath(path: String?)
    fun setStoragePathValid()
    fun removeKeysMigrationPreference()
    fun setMigratedUserId(value: Boolean)
    fun increasePinWrongAttempts()
    fun resetPinWrongAttempts()
    fun pinBruteForceDelay(): Int
    fun setInAppReviewData(appReviewShownModel: AppReviewShownModel)
    fun setTwoWaySyncStatus(value: Boolean)
    fun shouldStopDownloadJobsOnStart(): Boolean
    fun setStopDownloadJobsOnStart(value: Boolean)
    fun startAutoUploadOnStart(): Boolean
    fun setLastAutoUploadOnStartTime(timeInMillisecond: Long)
}
