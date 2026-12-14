/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2025 Philipp Hasper <vcs@hasper.info>
 * SPDX-FileCopyrightText: 2023 TSI-mc
 * SPDX-FileCopyrightText: 2016-2023 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2019 Chris Narkiewicz <hello@ezaquarii.com>
 * SPDX-FileCopyrightText: 2016-2018 Andy Scherzinger <info@andy-scherzinger.de>
 * SPDX-FileCopyrightText: 2016 ownCloud Inc.
 * SPDX-FileCopyrightText: 2016 David A. Velasco <dvelasco@solidgear.es>
 * SPDX-FileCopyrightText: 2016 Juan Carlos González Cabrero <malkomich@gmail.com>
 * SPDX-FileCopyrightText: 2013 María Asensio Valverde <masensio@solidgear.es>
 * SPDX-FileCopyrightText: 2011-2012 Bartosz Przybylski <bart.p.pl@gmail.com>
 * SPDX-License-Identifier: GPL-2.0-only AND (AGPL-3.0-or-later OR GPL-2.0-only)
 */
package com.owncloud.android.ui.activity

import android.accounts.Account
import android.accounts.AccountManager
import android.accounts.AuthenticatorException
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Resources
import android.net.Uri
import android.os.Bundle
import android.os.Parcelable
import android.provider.Settings
import android.text.format.DateFormat
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import androidx.activity.addCallback
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SearchView
import androidx.core.content.IntentCompat
import androidx.core.util.Function
import androidx.fragment.app.DialogFragment
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.nextcloud.client.account.User
import com.nextcloud.client.di.Injectable
import com.nextcloud.client.jobs.upload.FileUploadHelper
import com.nextcloud.client.jobs.upload.FileUploadWorker
import com.nextcloud.client.preferences.AppPreferences
import com.nextcloud.model.OCUploadLocalPathData
import com.nextcloud.ui.sort.SortOrderUi
import com.nextcloud.utils.SnackbarUtil
import com.nextcloud.utils.extensions.getParcelableArgument
import com.nextcloud.utils.extensions.logFileSize
import com.nextcloud.utils.fileNameValidator.FileNameTextWatcher
import com.nextcloud.utils.fileNameValidator.FileNameValidator
import com.owncloud.android.MainApp
import com.owncloud.android.R
import com.owncloud.android.databinding.ReceiveExternalFilesBinding
import com.owncloud.android.databinding.UploadFileDialogBinding
import com.owncloud.android.datamodel.AutoUploadFolderProvider
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.files.services.NameCollisionPolicy
import com.owncloud.android.lib.common.operations.RemoteOperation
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.status.OCCapability
import com.owncloud.android.operations.CreateFolderOperation
import com.owncloud.android.operations.RefreshFolderOperation
import com.owncloud.android.operations.UploadFileOperation
import com.owncloud.android.syncadapter.FileSyncAdapter
import com.owncloud.android.ui.adapter.ReceiveExternalFilesAdapter
import com.owncloud.android.ui.asynctasks.CopyAndUploadContentUrisTask.OnCopyTmpFilesTaskListener
import com.owncloud.android.ui.dialog.AccountChooserInterface
import com.owncloud.android.ui.dialog.ConfirmationDialogFragment
import com.owncloud.android.ui.dialog.ConfirmationDialogFragment.ConfirmationDialogFragmentListener
import com.owncloud.android.ui.dialog.CreateFolderDialogFragment
import com.owncloud.android.ui.dialog.MultipleAccountsDialog
import com.owncloud.android.ui.dialog.SortingOrderDialogFragment.OnSortingOrderListener
import com.owncloud.android.ui.fragment.TaskRetainerFragment
import com.owncloud.android.ui.helpers.FileOperationsHelper
import com.owncloud.android.ui.helpers.uriuploader.UriUploader
import com.owncloud.android.ui.helpers.uriuploader.model.UriUploaderResultCode
import com.owncloud.android.ui.navigation.model.ActionBarStyle
import com.owncloud.android.utils.DataHolderUtil
import com.owncloud.android.utils.ErrorMessageAdapter
import com.owncloud.android.utils.FileSortOrder
import com.owncloud.android.utils.MimeType
import com.owncloud.android.utils.UriUtils
import com.owncloud.android.utils.theme.ViewThemeUtils
import java.io.File
import java.io.IOException
import java.util.Calendar
import java.util.concurrent.Executors
import java.util.regex.Pattern
import javax.inject.Inject
import kotlin.jvm.optionals.getOrNull

class ReceiveExternalFilesActivity :
    FileActivity(),
    View.OnClickListener,
    OnCopyTmpFilesTaskListener,
    OnSortingOrderListener,
    Injectable,
    AccountChooserInterface,
    ReceiveExternalFilesAdapter.OnItemClickListener {

    @Inject
    lateinit var localBroadcastManager: LocalBroadcastManager

    @Inject
    lateinit var syncedFolderProvider: AutoUploadFolderProvider

    private val platformAccountManager by lazy { AccountManager.get(this) }
    private val parents = ArrayDeque<String?>()
    private var streamsToUpload: List<Parcelable?>? = null
    private var uploadPath = ""
    private var targetFolder: OCFile? = null
    private var fileDisplayNameTransformer: Function<Uri, String?>? = null
    private val syncBroadcastReceiver = SyncBroadcastReceiver()
    private var receiveExternalFilesAdapter: ReceiveExternalFilesAdapter? = null
    private var uploadFromTmpFile = false
    private var subjectText: String? = null
    private var extraText: String? = null
    private lateinit var binding: ReceiveExternalFilesBinding
    private val executorService = Executors.newSingleThreadExecutor()

    private val accounts: Array<Account>
        get() = platformAccountManager.getAccountsByType(MainApp.getAccountType(this))

    private val hasMultipleAccounts: Boolean
        get() = accounts.size > 1

    private val currentFolder: OCFile?
        get() {
            val file = targetFolder ?: return null
            if (file.isFolder) return file

            return getStorageManager().getFileByPath(file.parentRemotePath)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        savedInstanceState?.let(::restoreBrowsingState)

        super.onCreate(savedInstanceState)
        binding = ReceiveExternalFilesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prepareStreamsToUpload()
        registerSyncReceiver()
        addTaskRetainerFragmentIfMissing()

        handleBackPress()
    }

    private fun restoreBrowsingState(savedInstanceState: Bundle) {
        savedInstanceState.getString(KEY_PARENTS)?.let { parents.addAll(PATH_SEPARATOR_PATTERN.split(it)) }
        targetFolder = savedInstanceState.getParcelableArgument(KEY_FILE, OCFile::class.java)
    }

    private fun registerSyncReceiver() {
        val syncIntentFilter = IntentFilter(RefreshFolderOperation.EVENT_SINGLE_FOLDER_CONTENTS_SYNCED).apply {
            addAction(RefreshFolderOperation.EVENT_SINGLE_FOLDER_SHARES_SYNCED)
        }

        localBroadcastManager.registerReceiver(syncBroadcastReceiver, syncIntentFilter)
    }

    private fun addTaskRetainerFragmentIfMissing() {
        val tag = TaskRetainerFragment.FTAG_TASK_RETAINER_FRAGMENT
        if (supportFragmentManager.findFragmentByTag(tag) != null) return

        supportFragmentManager.beginTransaction().add(TaskRetainerFragment(), tag).commit()
    }

    override fun setAccount(account: Account) {
        if (accounts.isEmpty()) {
            Log_OC.i(TAG, "No ownCloud account is available")
            showNoAccountDialog()
        }

        if (!somethingToUpload()) {
            showErrorDialog(
                R.string.uploader_error_message_no_file_to_upload,
                R.string.uploader_error_title_no_file_to_upload
            )
        }

        super.setAccount(account)
    }

    private fun showNoAccountDialog() {
        DialogNoAccount(viewThemeUtils).show(supportFragmentManager, null)
    }

    override fun onAccountChosen(user: User) {
        setAccount(user.toPlatformAccount())
        initTargetFolder()

        populateDirectoryList(null)
    }

    override fun onStart() {
        super.onStart()

        if (accounts.isEmpty()) {
            SnackbarUtil.show(this, getString(R.string.uploader_wrn_no_account_text, getString(R.string.app_name)))
            return
        }

        initTargetFolder()

        browseToFolderIfItExists()
    }

    private fun browseToFolderIfItExists() {
        val folder = getStorageManager().getFileByPath(currentPath())
        if (folder == null) {
            browseToRoot()
            preferences.lastUploadPath = OCFile.ROOT_PATH
            return
        }

        startSyncFolderOperation(folder)

        populateDirectoryList(null)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        targetFolder.logFileSize(TAG)
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PARENTS, currentPath())
        outState.putParcelable(KEY_FILE, targetFolder)
        user.ifPresent { outState.putParcelable(EXTRA_USER, it) }

        Log_OC.d(TAG, "onSaveInstanceState() end")
    }

    override fun onDestroy() {
        localBroadcastManager.unregisterReceiver(syncBroadcastReceiver)
        executorService.shutdown()

        super.onDestroy()
    }

    override fun onSortingOrderChosen(selection: FileSortOrder?) {
        val sortOrder = selection ?: return
        preferences.setSortOrder(targetFolder, sortOrder)
        binding.toolbarLayout.sortButton.setText(SortOrderUi.labelRes(sortOrder))

        populateDirectoryList(null)
    }

    override fun selectFile(file: OCFile) {
        if (!file.isFolder) return

        val capability = capabilities.getOrNull() ?: return
        val filenameErrorMessage = FileNameValidator.checkFileName(file.fileName, capability, this)
        if (filenameErrorMessage != null) {
            SnackbarUtil.show(this, filenameErrorMessage)
            return
        }

        if (file.isEncrypted &&
            !FileOperationsHelper.isEndToEndEncryptionSetup(this, user.orElseThrow { IllegalAccessError() })
        ) {
            SnackbarUtil.show(this, R.string.e2e_not_yet_setup)
            return
        }

        startSyncFolderOperation(file)
        parents.addLast(fileDataStorageManager.getFileNameBasedOnEncryptionStatus(file))

        populateDirectoryList(file)
    }

    private fun handleBackPress() {
        onBackPressedDispatcher.addCallback(this) {
            if (parents.size <= SINGLE_PARENT) {
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                return@addCallback
            }

            parents.removeLast()

            browseToFolderIfItExists()
        }
    }

    override fun onClick(v: View) {
        when (v.id) {
            R.id.uploader_choose_folder -> onChooseFolderClicked()
            R.id.uploader_cancel -> finish()
            else -> throw IllegalArgumentException("Wrong element clicked")
        }
    }

    private fun onChooseFolderClicked() {
        uploadPath = currentPath()

        if (uploadFromTmpFile) {
            DialogInputUploadFilename.newInstance(subjectText, extraText).show(supportFragmentManager, null)
            return
        }

        Log_OC.d(TAG, "Uploading file to dir $uploadPath")

        uploadFiles()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        Log_OC.i(TAG, "result received. req: $requestCode res: $resultCode")
        if (requestCode != REQUEST_CODE__SETUP_ACCOUNT) return

        if (resultCode == RESULT_CANCELED) {
            finish()
        }

        val newAccount = platformAccountManager.getAccountsByType(MainApp.authTokenType).firstOrNull()
        if (newAccount == null) {
            showNoAccountDialog()
            return
        }

        setAccount(newAccount)

        populateDirectoryList(null)
    }

    private fun setupActionBarSubtitle() {
        val actionBar = supportActionBar ?: return

        if (hasMultipleAccounts) {
            viewThemeUtils.files.themeActionBar(this, actionBar, account.name)
        } else {
            actionBar.subtitle = null
        }
    }

    private fun populateDirectoryList(file: OCFile?) {
        showActionBar(ActionBarStyle.Plain)
        setupActionBarSubtitle()
        binding.toolbarLayout.sortListButtonGroup.visibility = View.VISIBLE
        binding.toolbarLayout.switchGridViewButton.visibility = View.GONE
        updateActionBarTitle(file)

        val fullPath = currentPath()
        Log_OC.d(TAG, "Populating view with content of : $fullPath")

        val folder = file ?: getStorageManager().getFileByPath(fullPath)
        targetFolder = folder
        if (folder == null) return

        showFolderContent(folder)
        setupFileNameInputField()

        setupButtons(folder)
    }

    private fun updateActionBarTitle(file: OCFile?) {
        val currentDir = parents.last()
        val actionBar = supportActionBar ?: return

        if (currentDir.isNullOrEmpty()) {
            viewThemeUtils.files.themeActionBar(this, actionBar, R.string.uploader_top_message)
        } else {
            viewThemeUtils.files.themeActionBar(this, actionBar, file?.fileName ?: currentDir)
        }

        val isNotRoot = parents.size > SINGLE_PARENT
        actionBar.setDisplayHomeAsUpEnabled(isNotRoot)
        actionBar.setHomeButtonEnabled(isNotRoot)
    }

    private fun showFolderContent(folder: OCFile) {
        val files = getStorageManager().getFolderContent(folder, false)
        val emptyListView = binding.emptyView.emptyListView

        if (files.isEmpty()) {
            setMessageForEmptyList(R.string.file_list_empty_headline, R.string.empty, R.drawable.uploads)
            emptyListView.visibility = View.VISIBLE
            binding.list.visibility = View.GONE
            return
        }

        emptyListView.visibility = View.GONE

        setupReceiveExternalFilesAdapter(sortFileList(files))
    }

    private fun setupButtons(folder: OCFile) {
        val chooseFolderButton = binding.uploaderChooseFolder
        viewThemeUtils.material.colorMaterialButtonPrimaryFilled(chooseFolderButton)
        chooseFolderButton.setOnClickListener(this)
        chooseFolderButton.isEnabled = folder.canCreateFileAndFolder()

        viewThemeUtils.platform.themeStatusBar(this)

        viewThemeUtils.material.colorMaterialButtonPrimaryOutlined(binding.uploaderCancel)
        binding.uploaderCancel.setOnClickListener(this)

        val sortButton = binding.toolbarLayout.sortButton
        sortButton.setText(SortOrderUi.labelRes(preferences.getSortOrderByFolder(folder)))
        sortButton.setOnClickListener { SortOrderUi.showDialog(supportFragmentManager) }
    }

    private fun setupReceiveExternalFilesAdapter(files: List<OCFile>) {
        val currentUser = user.getOrNull() ?: return

        receiveExternalFilesAdapter = ReceiveExternalFilesAdapter(
            files,
            this,
            currentUser,
            getStorageManager(),
            viewThemeUtils,
            syncedFolderProvider,
            this
        )

        binding.list.layoutManager = LinearLayoutManager(this)
        binding.list.adapter = receiveExternalFilesAdapter
        binding.list.visibility = View.VISIBLE
    }

    fun setMessageForEmptyList(@StringRes headline: Int, @StringRes message: Int, @DrawableRes icon: Int) {
        handler.post {
            val emptyView = binding.emptyView
            emptyView.emptyListViewHeadline.setText(headline)
            emptyView.emptyListViewText.setText(message)
            emptyView.emptyListIcon.setImageDrawable(viewThemeUtils.platform.tintPrimaryDrawable(this, icon))
            emptyView.emptyListIcon.visibility = View.VISIBLE
            emptyView.emptyListViewText.visibility = View.VISIBLE
        }
    }

    private fun setupFileNameInputField() {
        val userInput = binding.userInput
        userInput.visibility = View.GONE
        fileDisplayNameTransformer = null

        val source = streamsToUpload?.singleOrNull() as? Uri ?: return
        val fileName = UriUtils.getDisplayNameForUri(source, this) ?: return
        val userProvidedFileName = userInput.text?.toString().orEmpty()

        userInput.visibility = View.VISIBLE
        userInput.setText(userProvidedFileName.ifEmpty { fileName })
        capabilities.getOrNull()?.let { userInput.addTextChangedListener(getFileNameTextWatcher(it, fileName)) }

        fileDisplayNameTransformer = Function<Uri, String?> { userInput.text?.toString() ?: fileName }

        userInput.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) selectFileNameWithoutExtension(userInput)
        }
    }

    private fun selectFileNameWithoutExtension(input: EditText) {
        val currentText = input.text?.toString().orEmpty()

        input.post {
            val extensionStart = currentText.lastIndexOf('.')
            if (extensionStart != -1) {
                input.setSelection(0, extensionStart)
            } else {
                input.selectAll()
            }
        }
    }

    private fun getFileNameTextWatcher(capability: OCCapability, fileName: String): FileNameTextWatcher =
        FileNameTextWatcher(
            fileName,
            this,
            { capability },
            { receiveExternalFilesAdapter?.getFileNames() ?: emptySet() },
            { validationError ->
                binding.userInputContainer.error = validationError
                binding.uploaderChooseFolder.isEnabled = false
            },
            { validationWarning ->
                binding.userInputContainer.error = validationWarning
                binding.uploaderChooseFolder.isEnabled = true
            },
            {
                binding.userInputContainer.error = null
                binding.userInputContainer.isErrorEnabled = false
                binding.uploaderChooseFolder.isEnabled = true
            }
        )

    override fun onSavedCertificate() {
        startSyncFolderOperation(getCurrentDir())
    }

    private fun startSyncFolderOperation(folder: OCFile?) {
        if (folder == null) {
            SnackbarUtil.show(this, R.string.receive_external_files_activity_start_sync_folder_is_not_exists_message)
            return
        }

        executorService.execute { syncFolder(folder) }
    }

    private fun syncFolder(folder: OCFile) {
        val currentSyncTime = System.currentTimeMillis()
        val currentUser = user.getOrNull()
        if (currentUser == null) {
            SnackbarUtil.show(this, R.string.user_information_retrieval_error)
            return
        }

        val operation = RefreshFolderOperation(
            folder = folder,
            currentSyncTime = currentSyncTime,
            syncFullAccount = false,
            ignoreETag = false,
            dataStorageManager = getStorageManager(),
            user = currentUser,
            context = this
        )

        try {
            operation.execute(account, this, null, null)
        } catch (e: Exception) {
            Log_OC.d(TAG, "Exception startSyncFolderOperation: $e")
        }
    }

    private fun sortFileList(files: List<OCFile>): List<OCFile> = preferences
        .getSortOrderByFolder(targetFolder)
        .sortCloudFiles(files, preferences.isSortFoldersBeforeFiles, preferences.isSortFavoritesFirst)

    private fun currentPath(): String = buildString {
        parents.forEach { append(it).append(OCFile.PATH_SEPARATOR) }
    }

    private fun prepareStreamsToUpload() {
        val hasStream = intent.hasExtra(Intent.EXTRA_STREAM)
        val action = intent.action

        when {
            hasStream && action == Intent.ACTION_SEND ->
                streamsToUpload = listOf(intent.getParcelableArgument(Intent.EXTRA_STREAM, Parcelable::class.java))

            hasStream && action == Intent.ACTION_SEND_MULTIPLE ->
                streamsToUpload =
                    IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Parcelable::class.java)

            intent.hasExtra(Intent.EXTRA_TEXT) && action == Intent.ACTION_SEND -> saveTextsFromIntent(intent)

            else -> showErrorDialog(
                R.string.uploader_error_message_no_file_to_upload,
                R.string.uploader_error_title_file_cannot_be_uploaded
            )
        }
    }

    private fun saveTextsFromIntent(intent: Intent) {
        if (intent.type != MimeType.TEXT_PLAIN) return

        uploadFromTmpFile = true
        subjectText = intent.getStringExtra(Intent.EXTRA_SUBJECT)
            ?: intent.getStringExtra(Intent.EXTRA_TITLE)
            ?: DateFormat.format(SUBJECT_TIMESTAMP_FORMAT, Calendar.getInstance()).toString()
        extraText = intent.getStringExtra(Intent.EXTRA_TEXT)
    }

    private fun somethingToUpload(): Boolean = streamsToUpload?.firstOrNull() != null || uploadFromTmpFile

    fun uploadFile(tmpName: String, filename: String) {
        val data = OCUploadLocalPathData(
            user = user.orElseThrow { RuntimeException() },
            localPaths = arrayOf(tmpName),
            remotePaths = arrayOf(checkNotNull(targetFolder).remotePath + filename),
            localBehavior = FileUploadWorker.LOCAL_BEHAVIOUR_COPY,
            createRemoteFolder = true,
            creationType = UploadFileOperation.CREATED_BY_USER,
            requiresWifi = false,
            requiresCharging = false,
            collisionPolicy = NameCollisionPolicy.ASK_USER
        )
        FileUploadHelper.instance().uploadNewFiles(data)

        finish()
    }

    fun uploadFiles() {
        val streams = streamsToUpload
        if (streams == null) {
            SnackbarUtil.show(this, R.string.receive_external_files_activity_unable_to_find_file_to_upload)
            return
        }

        if (streams.size > FileUploadHelper.MAX_FILE_COUNT) {
            FileUploadHelper.instance().showFileUploadLimitMessage(this)
            return
        }

        val uploader = UriUploader(
            activity = this,
            urisToUpload = streams,
            uploadPath = uploadPath,
            user = user.orElseThrow { RuntimeException() },
            behaviour = FileUploadWorker.LOCAL_BEHAVIOUR_DELETE,
            showWaitingDialog = true,
            copyTmpTaskListener = this,
            fileDisplayNameTransformer = fileDisplayNameTransformer
        )
        val resultCode = uploader.uploadUris()
        preferences.lastUploadPath = uploadPath

        if (resultCode != UriUploaderResultCode.OK) {
            showUploadError(resultCode)
            return
        }

        if (!uploader.isTmpCopyInProgress) {
            finish()
        }
    }

    private fun showUploadError(resultCode: UriUploaderResultCode) {
        when (resultCode) {
            UriUploaderResultCode.ERROR_NO_FILE_TO_UPLOAD -> showErrorDialog(
                R.string.uploader_error_message_no_file_to_upload,
                R.string.uploader_error_title_no_file_to_upload
            )

            UriUploaderResultCode.ERROR_READ_PERMISSION_NOT_GRANTED -> showErrorDialog(
                R.string.uploader_error_message_read_permission_not_granted,
                R.string.uploader_error_title_file_cannot_be_uploaded
            )

            else -> showErrorDialog(
                R.string.common_error_unknown,
                R.string.uploader_error_title_file_cannot_be_uploaded
            )
        }
    }

    override fun onRemoteOperationFinish(operation: RemoteOperation<*>?, result: RemoteOperationResult<*>) {
        super.onRemoteOperationFinish(operation, result)

        if (operation is CreateFolderOperation) {
            onCreateFolderOperationFinish(operation, result)
        }
    }

    private fun onCreateFolderOperationFinish(operation: CreateFolderOperation, result: RemoteOperationResult<*>) {
        if (!result.isSuccess) {
            try {
                SnackbarUtil.show(this, ErrorMessageAdapter.getErrorCauseMessage(result, operation, resources))
            } catch (e: Resources.NotFoundException) {
                Log_OC.e(TAG, "Error while trying to show fail message ", e)
            }
            return
        }

        val newFolder = operation.remotePath.dropLast(1).substringAfterLast(OCFile.PATH_SEPARATOR)
        parents.addLast(newFolder)

        populateDirectoryList(null)
    }

    private fun initTargetFolder() {
        if (parents.isEmpty()) {
            val lastPath = preferences.lastUploadPath
            if (lastPath == OCFile.ROOT_PATH) {
                parents.add("")
            } else {
                parents.addAll(PATH_SEPARATOR_PATTERN.split(lastPath))
            }
        }

        while (!getStorageManager().fileExists(currentPath()) && parents.size > SINGLE_PARENT) {
            parents.removeLast()
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.activity_receive_external_files, menu)
        val createFolderItem = menu.findItem(R.id.action_create_dir)

        if (!hasMultipleAccounts) {
            menu.findItem(R.id.action_switch_account).isVisible = false
            createFolderItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }

        setupSearchView(menu)
        targetFolder?.let { createFolderItem.isEnabled = it.canCreateFileAndFolder() }

        return true
    }

    private fun setupSearchView(menu: Menu) {
        val searchView = menu.findItem(R.id.action_search).actionView as SearchView
        searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String): Boolean {
                receiveExternalFilesAdapter?.filter(query)
                return false
            }

            override fun onQueryTextChange(newText: String): Boolean {
                receiveExternalFilesAdapter?.filter(newText)
                return false
            }
        })

        viewThemeUtils.androidx.themeToolbarSearchView(searchView)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_create_dir -> CreateFolderDialogFragment
                .newInstance(targetFolder)
                .show(supportFragmentManager, CreateFolderDialogFragment.CREATE_FOLDER_FRAGMENT)

            android.R.id.home -> if (parents.size > SINGLE_PARENT) onBackPressedDispatcher.onBackPressed()

            R.id.action_switch_account -> MultipleAccountsDialog().show(supportFragmentManager, null)

            else -> return super.onOptionsItemSelected(item)
        }

        return true
    }

    private fun browseToRoot() {
        val root = getStorageManager().getFileByPath(OCFile.ROOT_PATH)
        targetFolder = root
        parents.clear()
        parents.add("")

        startSyncFolderOperation(root)
    }

    private inner class SyncBroadcastReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            try {
                handleSyncBroadcast(intent)
            } catch (e: RuntimeException) {
                discardSyncResult(intent)
            }
        }

        private fun handleSyncBroadcast(intent: Intent) {
            val event = intent.action
            Log_OC.d(TAG, "Received broadcast $event")
            val accountName = intent.getStringExtra(FileSyncAdapter.EXTRA_ACCOUNT_NAME)
            val syncFolderRemotePath = intent.getStringExtra(FileSyncAdapter.EXTRA_FOLDER_PATH)
            val syncResult = DataHolderUtil.getInstance()
                .retrieve(intent.getStringExtra(FileSyncAdapter.EXTRA_RESULT)) as RemoteOperationResult<*>?

            if (accountName == null) {
                discardSyncResult(intent)
                return
            }

            if (accountName != account.name || event == FileSyncAdapter.EVENT_FULL_SYNC_START) return

            val folder = currentFolder
            if (folder == null) {
                discardSyncResult(intent)
                return
            }

            refreshCurrentFolder(folder, syncFolderRemotePath)

            if (event == RefreshFolderOperation.EVENT_SINGLE_FOLDER_CONTENTS_SYNCED) {
                handleFailedSync(syncResult)
            }
        }

        private fun refreshCurrentFolder(folder: OCFile, syncFolderRemotePath: String?) {
            val storageManager = getStorageManager()
            val currentDir = storageManager.getFileByPath(folder.remotePath)
            if (currentDir == null) {
                SnackbarUtil.show(
                    this@ReceiveExternalFilesActivity,
                    R.string.sync_current_folder_was_removed,
                    folder.fileName
                )
                browseToRoot()
                return
            }

            if (currentDir.remotePath != syncFolderRemotePath) return

            val selectedFile = targetFolder?.let { storageManager.getFileByPath(it.remotePath) }
            val isSelectedFileRemoved = selectedFile == null && targetFolder?.isFolder == false
            populateDirectoryList(if (isSelectedFileRemoved) currentDir else selectedFile)
        }

        private fun handleFailedSync(syncResult: RemoteOperationResult<*>?) {
            if (syncResult == null || syncResult.isSuccess) return

            val isUnauthorized = syncResult.code == ResultCode.UNAUTHORIZED ||
                (syncResult.isException && syncResult.exception is AuthenticatorException)

            when {
                isUnauthorized -> requestCredentialsUpdate()
                syncResult.code == ResultCode.SSL_RECOVERABLE_PEER_UNVERIFIED -> showUntrustedCertDialog(syncResult)
            }
        }

        private fun discardSyncResult(intent: Intent) {
            DataHolderUtil.getInstance().delete(intent.getStringExtra(FileSyncAdapter.EXTRA_RESULT))
        }
    }

    override fun onTmpFilesCopied(result: ResultCode) {
        dismissLoadingDialog()

        finish()
    }

    private fun showErrorDialog(@StringRes messageResId: Int, @StringRes titleResId: Int) {
        val errorDialog = ConfirmationDialogFragment.newInstance(
            messageResId = messageResId,
            messageArguments = arrayOf<String?>(getString(R.string.app_name)),
            titleResId = titleResId,
            positiveButtonTextId = R.string.common_back,
            negativeButtonTextId = NO_BUTTON,
            neutralButtonTextId = NO_BUTTON
        )
        errorDialog.isCancelable = false
        errorDialog.setOnConfirmationListener(object : ConfirmationDialogFragmentListener {
            override fun onConfirmation(callerTag: String?) = finish()

            override fun onNeutral(callerTag: String?) = Unit

            override fun onCancel(callerTag: String?) = Unit
        })

        errorDialog.show(supportFragmentManager, FTAG_ERROR_FRAGMENT)
    }

    class DialogNoAccount(private val viewThemeUtils: ViewThemeUtils) : DialogFragment() {
        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
            val builder = MaterialAlertDialogBuilder(requireContext())
                .setIcon(R.drawable.ic_warning)
                .setTitle(R.string.uploader_wrn_no_account_title)
                .setMessage(getString(R.string.uploader_wrn_no_account_text, getString(R.string.app_name)))
                .setCancelable(false)
                .setPositiveButton(R.string.uploader_wrn_no_account_setup_btn_text) { _, _ -> startAccountSetup() }
                .setNeutralButton(R.string.uploader_wrn_no_account_quit_btn_text) { _, _ ->
                    requireActivity().finish()
                }
            viewThemeUtils.dialog.colorMaterialAlertDialogBackground(requireContext(), builder)

            return builder.create()
        }

        @Suppress("DEPRECATION")
        private fun startAccountSetup() {
            val intent = Intent(Settings.ACTION_ADD_ACCOUNT)
                .putExtra(Settings.EXTRA_AUTHORITIES, arrayOf(MainApp.authTokenType))

            startActivityForResult(intent, REQUEST_CODE__SETUP_ACCOUNT)
        }
    }

    class DialogInputUploadFilename :
        DialogFragment(),
        Injectable {

        @Inject
        lateinit var preferences: AppPreferences

        @Inject
        lateinit var viewThemeUtils: ViewThemeUtils

        private val filenameBases = mutableListOf<String>()
        private val filenameSuffixes = mutableListOf<String>()
        private val texts = mutableListOf<String>()
        private var fileCategory = CATEGORY_TEXT
        private var spinner: Spinner? = null

        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
            filenameBases.clear()
            filenameSuffixes.clear()
            texts.clear()

            val subjectText = arguments?.getString(KEY_SUBJECT_TEXT) ?: ""
            val extraText = arguments?.getString(KEY_EXTRA_TEXT) ?: ""
            val binding = UploadFileDialogBinding.inflate(layoutInflater)
            val adapter = ArrayAdapter<String>(requireContext(), android.R.layout.simple_spinner_item)
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)

            val selectPos = addFileTypeOptions(adapter, subjectText, extraText)

            setFilename(binding.userInput, selectPos)
            binding.userInput.requestFocus()
            viewThemeUtils.material.colorTextInputLayout(binding.userInputContainer)

            setupSpinner(adapter, selectPos, binding.userInput, binding.fileType)
            if (adapter.count == SINGLE_SPINNER_ENTRY) {
                binding.labelFileType.visibility = View.GONE
                binding.fileType.visibility = View.GONE
            }
            spinner = binding.fileType

            return createFilenameDialog(binding.root, binding.userInput, binding.fileType).apply {
                window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            }
        }

        private fun addFileTypeOptions(adapter: ArrayAdapter<String>, subjectText: String, extraText: String): Int {
            val filename = renameSafeFilename(subjectText)
            addOption(
                adapter,
                getString(R.string.upload_file_dialog_filetype_snippet_text),
                extraText,
                filename,
                TEXT_FILE_SUFFIX
            )

            if (isIntentStartWithUrl(extraText)) {
                addShortcutOptions(adapter, R.string.upload_file_dialog_filetype_internet_shortcut, extraText, filename)
                fileCategory = CATEGORY_URL
                return preferences.uploadUrlFileExtensionUrlSelectedPos
            }

            val lines = NEWLINE_PATTERN.split(extraText)
            if (isIntentFromGoogleMap(subjectText, lines)) {
                addShortcutOptions(
                    adapter,
                    R.string.upload_file_dialog_filetype_googlemap_shortcut,
                    lines[GOOGLE_MAPS_URL_LINE],
                    lines[GOOGLE_MAPS_TITLE_LINE]
                )
                fileCategory = CATEGORY_MAPS_URL
                return preferences.uploadMapFileExtensionUrlSelectedPos
            }

            return DEFAULT_SELECTION
        }

        private fun addShortcutOptions(
            adapter: ArrayAdapter<String>,
            @StringRes labelRes: Int,
            url: String,
            filename: String
        ) {
            val label = getString(labelRes)
            addOption(adapter, label.format(URL_FILE_SUFFIX), internetShortcutUrlText(url), filename, URL_FILE_SUFFIX)
            addOption(
                adapter,
                label.format(WEBLOC_FILE_SUFFIX),
                internetShortcutWeblocText(url),
                filename,
                WEBLOC_FILE_SUFFIX
            )
            addOption(
                adapter,
                label.format(DESKTOP_FILE_SUFFIX),
                internetShortcutDesktopText(url, filename),
                filename,
                DESKTOP_FILE_SUFFIX
            )
        }

        private fun addOption(
            adapter: ArrayAdapter<String>,
            label: String,
            text: String,
            filenameBase: String,
            suffix: String
        ) {
            adapter.add(label)
            texts.add(text)
            filenameBases.add(filenameBase)
            filenameSuffixes.add(suffix)
        }

        private fun setupSpinner(adapter: ArrayAdapter<String>, selectPos: Int, userInput: EditText, spinner: Spinner) {
            spinner.adapter = adapter
            spinner.setSelection(selectPos, false)
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    val selectedPos = spinner.selectedItemPosition
                    setFilename(userInput, selectedPos)
                    saveSelection(selectedPos)
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }

        private fun createFilenameDialog(view: View, userInput: EditText, spinner: Spinner): Dialog =
            AlertDialog.Builder(requireActivity())
                .setView(view)
                .setTitle(R.string.upload_file_dialog_title)
                .setPositiveButton(R.string.common_ok) { _, _ -> onFilenameConfirmed(userInput, spinner) }
                .setNeutralButton(R.string.common_cancel) { dialog, _ -> dialog.cancel() }
                .create()

        private fun onFilenameConfirmed(userInput: EditText, spinner: Spinner) {
            val selectPos = spinner.selectedItemPosition
            val suffix = filenameSuffixes[selectPos]
            val filename = userInput.text.toString().let { if (it.endsWith(suffix)) it else it + suffix }

            val file = createTempFile(texts[selectPos])
            if (file == null) {
                requireActivity().finish()
                return
            }

            (requireActivity() as ReceiveExternalFilesActivity).uploadFile(file.absolutePath, filename)
        }

        override fun onPause() {
            hideSpinnerDropDown(spinner)
            super.onPause()
        }

        private fun saveSelection(selectPos: Int) {
            when (fileCategory) {
                CATEGORY_URL -> preferences.uploadUrlFileExtensionUrlSelectedPos = selectPos
                CATEGORY_MAPS_URL -> preferences.uploadMapFileExtensionUrlSelectedPos = selectPos
                else -> Log_OC.d(TAG, "Simple text snippet only: no selection to be persisted")
            }
        }

        private fun hideSpinnerDropDown(spinner: Spinner?) {
            try {
                Spinner::class.java.getDeclaredMethod("onDetachedFromWindow").run {
                    isAccessible = true
                    invoke(spinner)
                }
            } catch (e: Exception) {
                Log_OC.e(TAG, "onDetachedFromWindow", e)
            }
        }

        private fun setFilename(inputText: EditText, selectPos: Int) {
            val filename = filenameBases[selectPos] + filenameSuffixes[selectPos]
            inputText.setText(filename)
            val selectionEnd = filename.lastIndexOf('.').takeIf { it >= 0 } ?: filename.length

            inputText.setSelection(0, selectionEnd)
        }

        private fun isIntentFromGoogleMap(subjectText: String, lines: Array<String>): Boolean {
            if (lines.size != GOOGLE_MAPS_LINE_COUNT) return false

            val title = lines[GOOGLE_MAPS_TITLE_LINE]
            if (title.isEmpty() || subjectText != title) return false

            return lines[GOOGLE_MAPS_URL_LINE].startsWith(GOOGLE_MAPS_URL_PREFIX)
        }

        private fun isIntentStartWithUrl(extraText: String): Boolean =
            extraText.startsWith(HTTP_PREFIX) || extraText.startsWith(HTTPS_PREFIX)

        private fun renameSafeFilename(filename: String): String {
            val safeFilename = filename.replace(UNSAFE_FILENAME_CHARS, UNSAFE_CHAR_REPLACEMENT)
            val bytes = safeFilename.toByteArray(Charsets.UTF_8)
            if (bytes.size <= MAX_FILENAME_BYTES) return safeFilename

            return String(bytes, 0, MAX_FILENAME_BYTES, Charsets.UTF_8)
        }

        private fun internetShortcutUrlText(url: String): String = "[InternetShortcut]\r\nURL=$url\r\n"

        private fun internetShortcutWeblocText(url: String): String =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
                "<!DOCTYPE plist PUBLIC \"-//Apple Computer//DTD PLIST 1.0//EN\" " +
                "\"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n" +
                "<plist version=\"1.0\">\n" +
                "<dict>\n" +
                "<key>URL</key>\n" +
                "<string>$url</string>\n" +
                "</dict>\n" +
                "</plist>\n"

        private fun internetShortcutDesktopText(url: String, filename: String): String =
            "[Desktop Entry]\n" +
                "Encoding=UTF-8\n" +
                "Name=$filename\n" +
                "Type=Link\n" +
                "URL=$url\n" +
                "Icon=text-html"

        private fun createTempFile(text: String): File? {
            val cacheDir = activity?.cacheDir ?: return null
            val file = File(cacheDir, TEMP_FILE_NAME)

            try {
                file.writeText(text)
            } catch (e: IOException) {
                Log_OC.d(TAG, "Error ", e)
                return null
            }

            return file
        }

        companion object {
            private const val KEY_SUBJECT_TEXT = "SUBJECT_TEXT"
            private const val KEY_EXTRA_TEXT = "EXTRA_TEXT"

            private const val CATEGORY_TEXT = 0
            private const val CATEGORY_URL = 1
            private const val CATEGORY_MAPS_URL = 2
            private const val DEFAULT_SELECTION = 0
            private const val SINGLE_SPINNER_ENTRY = 1

            private const val GOOGLE_MAPS_LINE_COUNT = 3
            private const val GOOGLE_MAPS_TITLE_LINE = 0
            private const val GOOGLE_MAPS_URL_LINE = 2
            private const val GOOGLE_MAPS_URL_PREFIX = "https://goo.gl/maps/"
            private const val HTTP_PREFIX = "http://"
            private const val HTTPS_PREFIX = "https://"

            private const val MAX_FILENAME_BYTES = 128
            private const val UNSAFE_CHAR_REPLACEMENT = "_"
            private const val TEMP_FILE_NAME = "tmp.tmp"
            private val UNSAFE_FILENAME_CHARS = Regex("[?\"/<>*|;=,]")
            private val NEWLINE_PATTERN: Pattern = Pattern.compile("\n")

            @JvmStatic
            fun newInstance(subjectText: String?, extraText: String?): DialogInputUploadFilename =
                DialogInputUploadFilename().apply {
                    arguments = Bundle().apply {
                        putString(KEY_SUBJECT_TEXT, subjectText)
                        putString(KEY_EXTRA_TEXT, extraText)
                    }
                }
        }
    }

    companion object {
        private val TAG: String = ReceiveExternalFilesActivity::class.java.simpleName

        private const val FTAG_ERROR_FRAGMENT = "ERROR_FRAGMENT"
        const val TEXT_FILE_SUFFIX: String = ".txt"
        const val URL_FILE_SUFFIX: String = ".url"
        const val WEBLOC_FILE_SUFFIX: String = ".webloc"
        const val DESKTOP_FILE_SUFFIX: String = ".desktop"
        const val SINGLE_PARENT: Int = 1

        private const val REQUEST_CODE__SETUP_ACCOUNT = FileActivity.REQUEST_CODE__LAST_SHARED + 1

        private const val KEY_PARENTS = "PARENTS"
        private const val KEY_FILE = "FILE"

        private const val NO_BUTTON = -1
        private const val SUBJECT_TIMESTAMP_FORMAT = "yyyyMMdd_kkmmss"
        private val PATH_SEPARATOR_PATTERN: Pattern = Pattern.compile(OCFile.PATH_SEPARATOR)
    }
}
