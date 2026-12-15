/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2023 TSI-mc
 * SPDX-FileCopyrightText: 2022 Álvaro Brey <alvaro@alvarobrey.com>
 * SPDX-FileCopyrightText: 2019 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2019 Chris Narkiewicz <hello@ezaquarii.com>
 * SPDX-FileCopyrightText: 2016 Andy Scherzinger <info@andy-scherzinger.de>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.nextcloud.client.preferences

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.nextcloud.appReview.AppReviewShownModel
import com.nextcloud.client.account.User
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.client.account.UserAccountManagerImpl
import com.nextcloud.client.jobs.LogEntry
import com.owncloud.android.datamodel.ArbitraryDataProvider
import com.owncloud.android.datamodel.ArbitraryDataProviderImpl
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.ui.activity.PassCodeActivity
import com.owncloud.android.ui.activity.settings.AppLockSettings
import com.owncloud.android.ui.fragment.FolderLayout
import com.owncloud.android.ui.fragment.OCFileListFragment
import com.owncloud.android.utils.FileSortOrder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.minutes

class AppPreferencesImpl(
    private val context: Context,
    private val preferences: SharedPreferences,
    private val userAccountManager: UserAccountManager,
    private val arbitraryDataProvider: ArbitraryDataProvider
) : AppPreferences {

    override fun setKeysReInitEnabled() = preferences.edit { putBoolean(PREF__KEYS_REINIT, true) }

    override val isKeysReInitEnabled: Boolean
        get() = preferences.getBoolean(PREF__KEYS_REINIT, false)

    override var pushToken: String
        get() = getString(PREF__PUSH_TOKEN, "")
        set(value) = preferences.edit { putString(PREF__PUSH_TOKEN, value) }

    override fun instantPictureUploadEnabled(): Boolean = preferences.getBoolean(PREF__INSTANT_UPLOADING, false)

    override fun instantVideoUploadEnabled(): Boolean = preferences.getBoolean(PREF__INSTANT_VIDEO_UPLOADING, false)

    override var isShowHiddenFilesEnabled: Boolean
        get() = preferences.getBoolean(PREF__SHOW_HIDDEN_FILES, false)
        set(value) = preferences.edit { putBoolean(PREF__SHOW_HIDDEN_FILES, value) }

    override val isSortFoldersBeforeFiles: Boolean
        get() = preferences.getBoolean(PREF__SORT_FOLDERS_BEFORE_FILES, true)

    override fun setSortFoldersBeforeFiles(enabled: Boolean) =
        preferences.edit { putBoolean(PREF__SORT_FOLDERS_BEFORE_FILES, enabled) }

    override val isSortFavoritesFirst: Boolean
        get() = preferences.getBoolean(PREF__SORT_FAVORITES_FIRST, true)

    override fun setSortFavoritesFirst(enabled: Boolean) =
        preferences.edit { putBoolean(PREF__SORT_FAVORITES_FIRST, enabled) }

    override var isShowEcosystemApps: Boolean
        get() = preferences.getBoolean(PREF__SHOW_ECOSYSTEM_APPS, true)
        set(value) = preferences.edit { putBoolean(PREF__SHOW_ECOSYSTEM_APPS, value) }

    override var uploadUrlFileExtensionUrlSelectedPos: Int
        get() = preferences.getInt(AUTO_PREF__UPLOAD_FILE_EXTENSION_URL, 0)
        set(value) = preferences.edit { putInt(AUTO_PREF__UPLOAD_FILE_EXTENSION_URL, value) }

    override var uploadMapFileExtensionUrlSelectedPos: Int
        get() = preferences.getInt(AUTO_PREF__UPLOAD_FILE_EXTENSION_MAP_URL, 0)
        set(value) = preferences.edit { putInt(AUTO_PREF__UPLOAD_FILE_EXTENSION_MAP_URL, value) }

    override var uploadFromLocalLastPath: String
        get() = getString(AUTO_PREF__UPLOAD_FROM_LOCAL_LAST_PATH, "")
        set(value) = preferences.edit { putString(AUTO_PREF__UPLOAD_FROM_LOCAL_LAST_PATH, value) }

    override var lastUploadPath: String
        get() = getString(AUTO_PREF__LAST_UPLOAD_PATH, "")
        set(value) = preferences.edit { putString(AUTO_PREF__LAST_UPLOAD_PATH, value) }

    override var lockPreference: AppLock
        get() = AppLock.fromValue(getString(PREF__LOCK, AppLock.NONE.value))
        set(value) = preferences.edit { putString(PREF__LOCK, value.value) }

    override fun setPassCode(d1: String?, d2: String?, d3: String?, d4: String?) = preferences.edit {
        putString(PassCodeActivity.PREFERENCE_PASSCODE_D1, d1)
        putString(PassCodeActivity.PREFERENCE_PASSCODE_D2, d2)
        putString(PassCodeActivity.PREFERENCE_PASSCODE_D3, d3)
        putString(PassCodeActivity.PREFERENCE_PASSCODE_D4, d4)
    }

    override val passCode: Array<String?>
        get() = arrayOf(
            preferences.getString(PassCodeActivity.PREFERENCE_PASSCODE_D1, null),
            preferences.getString(PassCodeActivity.PREFERENCE_PASSCODE_D2, null),
            preferences.getString(PassCodeActivity.PREFERENCE_PASSCODE_D3, null),
            preferences.getString(PassCodeActivity.PREFERENCE_PASSCODE_D4, null)
        )

    override fun getFolderLayout(layout: FolderLayout): String {
        val user = userAccountManager.user

        // keep existing logic for child directories
        if (layout is FolderLayout.Child) {
            return getFolderPreference(user, layout.key, layout.folder, OCFileListFragment.FOLDER_LAYOUT_LIST)
        }

        if (user.isAnonymous) return OCFileListFragment.FOLDER_LAYOUT_LIST

        return getString(layout.getPrefKey(user), OCFileListFragment.FOLDER_LAYOUT_LIST)
    }

    override fun setFolderLayout(layout: FolderLayout, layoutName: String) {
        val user = userAccountManager.user

        if (layout is FolderLayout.Child) {
            storeValueInBackground(user.accountName, getKeyFromFolder(layout.key, layout.folder), layoutName)
            return
        }

        // only use new way for root shared, favorite and all files
        preferences.edit { putString(layout.getPrefKey(user), layoutName) }
    }

    override fun getSortOrderByFolder(folder: OCFile?): FileSortOrder {
        val value = getFolderPreference(
            userAccountManager.user,
            PREF__FOLDER_SORT_ORDER,
            folder,
            FileSortOrder.SORT_A_TO_Z.id
        )

        return FileSortOrder.fromId(value, FileSortOrder.SORT_A_TO_Z)
    }

    override fun setSortOrder(folder: OCFile?, sortOrder: FileSortOrder) = storeValueInBackground(
        userAccountManager.user.accountName,
        getKeyFromFolder(PREF__FOLDER_SORT_ORDER, folder),
        sortOrder.id
    )

    override fun getSortOrderByType(type: FileSortOrder.Type): FileSortOrder =
        getSortOrderByType(type, FileSortOrder.SORT_A_TO_Z)

    override fun getSortOrderByType(type: FileSortOrder.Type, defaultOrder: FileSortOrder): FileSortOrder {
        val user = userAccountManager.user
        if (user.isAnonymous) return defaultOrder

        val value = arbitraryDataProvider.getValue(user.accountName, getSortOrderKey(type))

        return FileSortOrder.fromId(value, defaultOrder)
    }

    override fun setSortOrder(type: FileSortOrder.Type, sortOrder: FileSortOrder) =
        storeValueInBackground(userAccountManager.user.accountName, getSortOrderKey(type), sortOrder.id)

    override var isLegacyClean: Boolean
        get() = preferences.getBoolean(PREF__LEGACY_CLEAN, false)
        set(value) = preferences.edit { putBoolean(PREF__LEGACY_CLEAN, value) }

    override var isKeysMigrationEnabled: Boolean
        get() = preferences.getBoolean(PREF__KEYS_MIGRATION, false)
        set(value) = preferences.edit { putBoolean(PREF__KEYS_MIGRATION, value) }

    override var isStoragePathFixEnabled: Boolean
        get() = preferences.getBoolean(PREF__FIX_STORAGE_PATH, false)
        set(value) = preferences.edit { putBoolean(PREF__FIX_STORAGE_PATH, value) }

    override var isAutoUploadPathsUpdateEnabled: Boolean
        get() = preferences.getBoolean(PREF__AUTO_UPLOAD_UPDATE_PATH, false)
        set(value) = preferences.edit { putBoolean(PREF__AUTO_UPLOAD_UPDATE_PATH, value) }

    override var isAutoUploadSplitEntriesEnabled: Boolean
        get() = preferences.getBoolean(PREF__AUTO_UPLOAD_SPLIT_OUT, false)
        set(value) = preferences.edit { putBoolean(PREF__AUTO_UPLOAD_SPLIT_OUT, value) }

    override val isAutoUploadInitialized: Boolean
        get() = preferences.getBoolean(PREF__AUTO_UPLOAD_INIT, false)

    override fun setAutoUploadInit(autoUploadInit: Boolean) =
        preferences.edit { putBoolean(PREF__AUTO_UPLOAD_INIT, autoUploadInit) }

    override var uploaderBehaviour: Int
        get() = preferences.getInt(AUTO_PREF__UPLOADER_BEHAVIOR, 1)
        set(value) = preferences.edit { putInt(AUTO_PREF__UPLOADER_BEHAVIOR, value) }

    override val isDarkModeEnabled: Boolean
        get() = when (darkThemeMode) {
            DarkMode.SYSTEM -> isSystemInNightMode()
            DarkMode.DARK -> true
            DarkMode.LIGHT -> false
        }

    override var darkThemeMode: DarkMode
        get() = try {
            DarkMode.valueOf(getString(PREF__DARK_THEME, DarkMode.SYSTEM.name))
        } catch (e: ClassCastException) {
            preferences.edit { putString(PREF__DARK_THEME, DarkMode.SYSTEM.name) }
            DarkMode.SYSTEM
        }
        set(value) = preferences.edit { putString(PREF__DARK_THEME, value.name) }

    override var gridColumns: Float
        get() {
            val columns = preferences.getFloat(AUTO_PREF__GRID_COLUMNS, DEFAULT_GRID_COLUMN)

            return if (columns < 0) DEFAULT_GRID_COLUMN else columns
        }
        set(value) = preferences.edit { putFloat(AUTO_PREF__GRID_COLUMNS, value) }

    override var lastSeenVersionCode: Int
        get() = preferences.getInt(AUTO_PREF__LAST_SEEN_VERSION_CODE, 0)
        set(value) = preferences.edit { putInt(AUTO_PREF__LAST_SEEN_VERSION_CODE, value) }

    override fun saveLogEntry(logEntryList: List<LogEntry>) =
        preferences.edit { putString(LOG_ENTRY, gson.toJson(logEntryList)) }

    override fun readLogEntry(): List<LogEntry> {
        val json = preferences.getString(LOG_ENTRY, null) ?: return emptyList()

        return gson.fromJson(json, logEntryListType)
    }

    override var lockTimestamp: Long
        get() = preferences.getLong(PREF__LOCK_TIMESTAMP, 0)
        set(value) = preferences.edit { putLong(PREF__LOCK_TIMESTAMP, value) }

    override var isShowDetailedTimestampEnabled: Boolean
        get() = preferences.getBoolean(AUTO_PREF__SHOW_DETAILED_TIMESTAMP, false)
        set(value) = preferences.edit { putBoolean(AUTO_PREF__SHOW_DETAILED_TIMESTAMP, value) }

    override var isShowMediaScanNotifications: Boolean
        get() = preferences.getBoolean(PREF__SHOW_MEDIA_SCAN_NOTIFICATIONS, true)
        set(value) = preferences.edit { putBoolean(PREF__SHOW_MEDIA_SCAN_NOTIFICATIONS, value) }

    override fun removeLegacyPreferences() = preferences.edit { LEGACY_PREFERENCE_KEYS.forEach { remove(it) } }

    override fun clear() = preferences.edit().clear().apply()

    override fun getStoragePath(defaultPath: String): String = getString(STORAGE_PATH, defaultPath)

    override fun setStoragePath(path: String?) =
        preferences.edit(commit = true) { putString(STORAGE_PATH, path) } // commit synchronously

    override fun setStoragePathValid() = preferences.edit(commit = true) { putBoolean(STORAGE_PATH_VALID, true) }

    override val isStoragePathValid: Boolean
        get() = preferences.getBoolean(STORAGE_PATH_VALID, false)

    override fun removeKeysMigrationPreference() =
        preferences.edit(commit = true) { remove(PREF__KEYS_MIGRATION) } // commit synchronously

    override var currentAccountName: String?
        get() = preferences.getString(PREF__SELECTED_ACCOUNT_NAME, null)
        set(value) = preferences.edit { putString(PREF__SELECTED_ACCOUNT_NAME, value) }

    override val isUserIdMigrated: Boolean
        get() = preferences.getBoolean(PREF__MIGRATED_USER_ID, false)

    override fun setMigratedUserId(value: Boolean) = preferences.edit { putBoolean(PREF__MIGRATED_USER_ID, value) }

    override var photoSearchTimestamp: Long
        get() = preferences.getLong(PREF__PHOTO_SEARCH_TIMESTAMP, 0)
        set(value) = preferences.edit { putLong(PREF__PHOTO_SEARCH_TIMESTAMP, value) }

    override fun increasePinWrongAttempts() {
        val count = preferences.getInt(PREF__PIN_BRUTE_FORCE_COUNT, 0)

        preferences.edit { putInt(PREF__PIN_BRUTE_FORCE_COUNT, count + 1) }
    }

    override fun resetPinWrongAttempts() = preferences.edit { putInt(PREF__PIN_BRUTE_FORCE_COUNT, 0) }

    override fun pinBruteForceDelay(): Int = computeBruteForceDelay(preferences.getInt(PREF__PIN_BRUTE_FORCE_COUNT, 0))

    override var uidPid: String
        get() = getString(PREF__UID_PID, "")
        set(value) = preferences.edit { putString(PREF__UID_PID, value) }

    override var calendarLastBackup: Long
        get() = preferences.getLong(PREF__CALENDAR_LAST_BACKUP, 0)
        set(value) = preferences.edit { putLong(PREF__CALENDAR_LAST_BACKUP, value) }

    override var isGlobalUploadPaused: Boolean
        get() = preferences.getBoolean(PREF__GLOBAL_PAUSE_STATE, false)
        set(value) = preferences.edit { putBoolean(PREF__GLOBAL_PAUSE_STATE, value) }

    override var isStoragePermissionRequested: Boolean
        get() = preferences.getBoolean(PREF__STORAGE_PERMISSION_REQUESTED, false)
        set(value) = preferences.edit { putBoolean(PREF__STORAGE_PERMISSION_REQUESTED, value) }

    @VisibleForTesting
    fun computeBruteForceDelay(count: Int): Int =
        (count / PIN_BRUTE_FORCE_ATTEMPTS_PER_DELAY_STEP).coerceAtMost(PIN_BRUTE_FORCE_MAX_DELAY)

    override fun setInAppReviewData(appReviewShownModel: AppReviewShownModel) =
        preferences.edit { putString(PREF__IN_APP_REVIEW_DATA, gson.toJson(appReviewShownModel)) }

    override val inAppReviewData: AppReviewShownModel?
        get() = gson.fromJson(getString(PREF__IN_APP_REVIEW_DATA, ""), AppReviewShownModel::class.java)

    override var lastSelectedMediaFolder: String
        get() = getString(PREF__MEDIA_FOLDER_LAST_PATH, OCFile.ROOT_PATH)
        set(value) = preferences.edit { putString(PREF__MEDIA_FOLDER_LAST_PATH, value) }

    override fun setTwoWaySyncStatus(value: Boolean) = preferences.edit { putBoolean(PREF__TWO_WAY_STATUS, value) }

    override val isTwoWaySyncEnabled: Boolean
        get() = preferences.getBoolean(PREF__TWO_WAY_STATUS, true)

    override var twoWaySyncInterval: Long
        get() = preferences.getLong(PREF__TWO_WAY_SYNC_INTERVAL, DEFAULT_TWO_WAY_SYNC_INTERVAL_MINUTES)
        set(value) = preferences.edit { putLong(PREF__TWO_WAY_SYNC_INTERVAL, value) }

    override fun shouldStopDownloadJobsOnStart(): Boolean =
        preferences.getBoolean(PREF__STOP_DOWNLOAD_JOBS_ON_START, true)

    override fun setStopDownloadJobsOnStart(value: Boolean) =
        preferences.edit { putBoolean(PREF__STOP_DOWNLOAD_JOBS_ON_START, value) }

    override var passCodeDelay: Int
        get() = preferences.getInt(PREF__PASSCODE_DELAY_IN_SECONDS, 0)
        set(value) = preferences.edit { putInt(PREF__PASSCODE_DELAY_IN_SECONDS, value) }

    override var lastDisplayedAccountName: String?
        get() = preferences.getString(PREF_LAST_DISPLAYED_ACCOUNT_NAME, null)
        set(value) = preferences.edit { putString(PREF_LAST_DISPLAYED_ACCOUNT_NAME, value) }

    override fun startAutoUploadOnStart(): Boolean {
        val lastRunTime = preferences.getLong(AUTO_PREF__LAST_AUTO_UPLOAD_ON_START, 0L)
        if (lastRunTime == 0L) return true

        return System.currentTimeMillis() - lastRunTime >= AUTO_UPLOAD_ON_START_DEBOUNCE.inWholeMilliseconds
    }

    override fun setLastAutoUploadOnStartTime(timeInMillisecond: Long) =
        preferences.edit { putLong(AUTO_PREF__LAST_AUTO_UPLOAD_ON_START, timeInMillisecond) }

    private fun getString(key: String, defaultValue: String): String =
        preferences.getString(key, defaultValue) ?: defaultValue

    private fun isSystemInNightMode(): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun getFolderPreference(
        user: User,
        preferenceName: String,
        folder: OCFile?,
        defaultValue: String
    ): String {
        if (user.isAnonymous || folder == null) return defaultValue

        val storageManager = FileDataStorageManager(user, context.contentResolver)
        var value = arbitraryDataProvider.getValue(user.accountName, getKeyFromFolder(preferenceName, folder))
        var prefFolder: OCFile? = folder
        while (prefFolder != null && value.isEmpty()) {
            prefFolder = storageManager.getFileById(prefFolder.parentId)
            value = arbitraryDataProvider.getValue(user.accountName, getKeyFromFolder(preferenceName, prefFolder))
        }

        return value.ifEmpty { defaultValue }
    }

    private fun storeValueInBackground(accountName: String, key: String, value: String) =
        arbitraryDataWriter.execute { arbitraryDataProvider.storeOrUpdateKeyValue(accountName, key, value) }

    companion object {
        const val STORAGE_PATH = "storage_path"
        const val DATA_STORAGE_LOCATION = "data_storage_location"
        const val DEFAULT_GRID_COLUMN = 3f

        private const val PREF__DARK_THEME = "dark_theme_mode"
        private const val STORAGE_PATH_VALID = "storage_path_valid"
        private const val AUTO_PREF__LAST_SEEN_VERSION_CODE = "lastSeenVersionCode"
        private const val AUTO_PREF__LAST_UPLOAD_PATH = "last_upload_path"
        private const val AUTO_PREF__UPLOAD_FROM_LOCAL_LAST_PATH = "upload_from_local_last_path"
        private const val AUTO_PREF__UPLOAD_FILE_EXTENSION_MAP_URL = "prefs_upload_file_extension_map_url"
        private const val AUTO_PREF__UPLOAD_FILE_EXTENSION_URL = "prefs_upload_file_extension_url"
        private const val AUTO_PREF__UPLOADER_BEHAVIOR = "prefs_uploader_behaviour"
        private const val AUTO_PREF__GRID_COLUMNS = "grid_columns"
        private const val AUTO_PREF__SHOW_DETAILED_TIMESTAMP = "detailed_timestamp"
        private const val PREF__INSTANT_UPLOADING = "instant_uploading"
        private const val PREF__INSTANT_VIDEO_UPLOADING = "instant_video_uploading"
        private const val PREF__SHOW_HIDDEN_FILES = "show_hidden_files_pref"
        private const val PREF__SORT_FOLDERS_BEFORE_FILES = "sort_folders_before_files"
        private const val PREF__SORT_FAVORITES_FIRST = "sort_favorites_first"
        private const val PREF__SHOW_ECOSYSTEM_APPS = "show_ecosystem_apps"
        private const val PREF__LEGACY_CLEAN = "legacyClean"
        private const val PREF__KEYS_MIGRATION = "keysMigration"
        private const val PREF__FIX_STORAGE_PATH = "storagePathFix"
        private const val PREF__KEYS_REINIT = "keysReinit"
        private const val PREF__AUTO_UPLOAD_UPDATE_PATH = "autoUploadPathUpdate"
        private const val PREF__PUSH_TOKEN = "pushToken"
        private const val PREF__AUTO_UPLOAD_SPLIT_OUT = "autoUploadEntriesSplitOut"
        private const val PREF__AUTO_UPLOAD_INIT = "autoUploadInit"
        private const val PREF__FOLDER_SORT_ORDER = "folder_sort_order"
        private const val PREF__LOCK_TIMESTAMP = "lock_timestamp"
        private const val PREF__SHOW_MEDIA_SCAN_NOTIFICATIONS = "show_media_scan_notifications"
        private const val PREF__LOCK = AppLockSettings.PREFERENCE_LOCK
        private const val PREF__SELECTED_ACCOUNT_NAME = "select_oc_account"
        private const val PREF__MIGRATED_USER_ID = "migrated_user_id"
        private const val PREF__PHOTO_SEARCH_TIMESTAMP = "photo_search_timestamp"
        private const val PREF__PIN_BRUTE_FORCE_COUNT = "pin_brute_force_count"
        private const val PREF__UID_PID = "uid_pid"
        private const val PREF__CALENDAR_LAST_BACKUP = "calendar_last_backup"
        private const val PREF__GLOBAL_PAUSE_STATE = "global_pause_state"
        private const val PREF__MEDIA_FOLDER_LAST_PATH = "media_folder_last_path"
        private const val PREF__STORAGE_PERMISSION_REQUESTED = "storage_permission_requested"
        private const val PREF__IN_APP_REVIEW_DATA = "in_app_review_data"
        private const val PREF__TWO_WAY_STATUS = "two_way_sync_status"
        private const val PREF__TWO_WAY_SYNC_INTERVAL = "two_way_sync_interval"
        private const val PREF__STOP_DOWNLOAD_JOBS_ON_START = "stop_download_jobs_on_start"
        private const val PREF__PASSCODE_DELAY_IN_SECONDS = "passcode_delay_in_seconds"
        private const val PREF_LAST_DISPLAYED_ACCOUNT_NAME = "last_displayed_user"
        private const val AUTO_PREF__LAST_AUTO_UPLOAD_ON_START = "last_auto_upload_on_start"
        private const val LOG_ENTRY = "log_entry"

        private val LEGACY_PREFERENCE_KEYS = listOf(
            "instant_uploading",
            "instant_video_uploading",
            "instant_upload_path",
            "instant_upload_path_use_subfolders",
            "instant_upload_on_wifi",
            "instant_upload_on_charging",
            "instant_video_upload_path",
            "instant_video_upload_path_use_subfolders",
            "instant_video_upload_on_wifi",
            "instant_video_uploading",
            "instant_video_upload_on_charging",
            "prefs_instant_behaviour"
        )

        private const val DEFAULT_TWO_WAY_SYNC_INTERVAL_MINUTES = 15L
        private const val PIN_BRUTE_FORCE_ATTEMPTS_PER_DELAY_STEP = 3
        private const val PIN_BRUTE_FORCE_MAX_DELAY = 10
        private val AUTO_UPLOAD_ON_START_DEBOUNCE = 10.minutes

        private val gson = Gson()
        private val logEntryListType = object : TypeToken<List<LogEntry>>() {}.type
        private val arbitraryDataWriter: ExecutorService = Executors.newSingleThreadExecutor()

        /**
         * This is a temporary workaround to access app preferences in places that cannot use dependency injection yet.
         * Use injected component via [AppPreferences] interface.
         *
         * WARNING: this creates new instance! it does not return app-wide singleton
         *
         * @param context Context used to create shared preferences
         * @return New instance of app preferences component
         */
        @JvmStatic
        @Deprecated("Inject AppPreferences instead")
        fun fromContext(context: Context): AppPreferences = AppPreferencesImpl(
            context,
            PreferenceManager.getDefaultSharedPreferences(context),
            UserAccountManagerImpl.fromContext(context),
            ArbitraryDataProviderImpl(context)
        )

        fun shutdown() = arbitraryDataWriter.shutdown()

        private fun getKeyFromFolder(preferenceName: String, folder: OCFile?): String =
            "${preferenceName}_${folder?.fileId ?: FileDataStorageManager.ROOT_PARENT_ID.toLong()}"

        private fun getSortOrderKey(type: FileSortOrder.Type): String = "${PREF__FOLDER_SORT_ORDER}_$type"
    }
}
