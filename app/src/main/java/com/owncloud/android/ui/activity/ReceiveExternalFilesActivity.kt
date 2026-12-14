/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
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
import android.widget.EditText
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.widget.SearchView
import androidx.core.content.IntentCompat
import androidx.core.util.Function
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.nextcloud.android.common.ui.theme.utils.ColorRole
import com.nextcloud.client.account.User
import com.nextcloud.client.di.Injectable
import com.nextcloud.client.jobs.upload.FileUploadHelper
import com.nextcloud.client.jobs.upload.FileUploadWorker
import com.nextcloud.model.OCUploadLocalPathData
import com.nextcloud.ui.sort.SortOrderUi
import com.nextcloud.utils.SnackbarUtil
import com.nextcloud.utils.date.DateFormatPattern
import com.nextcloud.utils.extensions.getParcelableArgument
import com.nextcloud.utils.fileNameValidator.FileNameTextWatcher
import com.nextcloud.utils.fileNameValidator.FileNameValidator
import com.owncloud.android.MainApp
import com.owncloud.android.R
import com.owncloud.android.databinding.ReceiveExternalFilesBinding
import com.owncloud.android.datamodel.AutoUploadFolderProvider
import com.owncloud.android.datamodel.FileDataStorageManager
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
import com.owncloud.android.ui.dialog.ReceiveExternalFilesInputDialog
import com.owncloud.android.ui.dialog.ReceiveExternalFilesNoAccountDialog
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
    private val pathSegments = ArrayDeque<String?>()
    private var sharedStreams: List<Parcelable?>? = null
    private var uploadPath = ""
    private var targetFolder: OCFile? = null
    private var fileDisplayNameTransformer: Function<Uri, String?>? = null
    private val syncBroadcastReceiver = SyncBroadcastReceiver()
    private var fileListAdapter: ReceiveExternalFilesAdapter? = null
    private var fileNameValidator: FileNameTextWatcher? = null
    private var isFileNameValid = true
    private var createFolderMenuItem: MenuItem? = null
    private var isSharingText = false
    private var sharedTextTitle: String? = null
    private var sharedText: String? = null
    private lateinit var binding: ReceiveExternalFilesBinding
    private val folderSyncExecutor = Executors.newSingleThreadExecutor()

    private val accountSetupLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            onAccountSetupFinished(result.resultCode)
        }

    private val deviceAccounts: Array<Account>
        get() = platformAccountManager.getAccountsByType(MainApp.getAccountType(this))

    private val hasMultipleAccounts: Boolean
        get() = deviceAccounts.size > 1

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

        readSharedContent()
        registerSyncReceiver()
        addTaskRetainerFragmentIfMissing()

        registerBackPressHandler()
    }

    private fun restoreBrowsingState(savedInstanceState: Bundle) {
        savedInstanceState.getString(KEY_PARENTS)?.let { pathSegments.addAll(splitPath(it)) }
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
        if (deviceAccounts.isEmpty()) {
            Log_OC.i(TAG, "No account found on the device")
            showNoAccountDialog()
        }

        if (!hasContentToUpload()) {
            showErrorDialog(
                R.string.uploader_error_message_no_file_to_upload,
                R.string.uploader_error_title_no_file_to_upload
            )
        }

        super.setAccount(account)
        user.ifPresent { fileDataStorageManager = FileDataStorageManager(it, contentResolver) }
    }

    private fun showNoAccountDialog() {
        ReceiveExternalFilesNoAccountDialog().show(supportFragmentManager, null)
    }

    fun startAccountSetup() {
        val intent = Intent(Settings.ACTION_ADD_ACCOUNT)
            .putExtra(Settings.EXTRA_AUTHORITIES, arrayOf(MainApp.authTokenType))

        accountSetupLauncher.launch(intent)
    }

    private fun onAccountSetupFinished(resultCode: Int) {
        Log_OC.i(TAG, "Account setup finished with result code $resultCode")
        val newAccount = deviceAccounts.firstOrNull()
        if (newAccount != null) {
            setAccount(newAccount)
            restoreLastUploadFolder()
            displayFolder(null)
            return
        }

        if (resultCode == RESULT_CANCELED) {
            finish()
            return
        }

        showNoAccountDialog()
    }

    override fun onAccountChosen(user: User) {
        setAccount(user.toPlatformAccount())
        restoreLastUploadFolder()

        displayFolder(null)
    }

    override fun onStart() {
        super.onStart()

        if (deviceAccounts.isEmpty()) {
            SnackbarUtil.show(this, getString(R.string.uploader_wrn_no_account_text, getString(R.string.app_name)))
            return
        }

        restoreLastUploadFolder()

        openCurrentFolderOrRoot()
    }

    private fun openCurrentFolderOrRoot() {
        val folder = getStorageManager().getFileByPath(currentPath())
        if (folder == null) {
            openRootFolder()
            preferences.lastUploadPath = OCFile.ROOT_PATH
            return
        }

        startFolderSync(folder)

        displayFolder(null)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PARENTS, currentPath())
        outState.putParcelable(KEY_FILE, targetFolder)
        user.ifPresent { outState.putParcelable(EXTRA_USER, it) }

        Log_OC.d(TAG, "Browsing state saved")
    }

    override fun onDestroy() {
        localBroadcastManager.unregisterReceiver(syncBroadcastReceiver)
        folderSyncExecutor.shutdown()

        super.onDestroy()
    }

    override fun onSortingOrderChosen(selection: FileSortOrder?) {
        val sortOrder = selection ?: return
        preferences.setSortOrder(targetFolder, sortOrder)
        binding.toolbarLayout.sortButton.setText(SortOrderUi.labelRes(sortOrder))

        displayFolder(null)
    }

    override fun selectFile(file: OCFile) {
        if (!file.isFolder) return

        val capability = capabilities.getOrNull() ?: return
        val fileNameError = FileNameValidator.checkFileName(file.fileName, capability, this)
        if (fileNameError != null) {
            SnackbarUtil.show(this, fileNameError)
            return
        }

        if (file.isEncrypted &&
            !FileOperationsHelper.isEndToEndEncryptionSetup(this, user.orElseThrow { IllegalAccessError() })
        ) {
            SnackbarUtil.show(this, R.string.e2e_not_yet_setup)
            return
        }

        startFolderSync(file)
        pathSegments.addLast(fileDataStorageManager.getFileNameBasedOnEncryptionStatus(file))

        displayFolder(file)
    }

    private fun registerBackPressHandler() {
        onBackPressedDispatcher.addCallback(this) {
            if (pathSegments.size <= SINGLE_PARENT) {
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                return@addCallback
            }

            pathSegments.removeLast()

            openCurrentFolderOrRoot()
        }
    }

    override fun onClick(v: View) {
        when (v.id) {
            R.id.uploader_choose_folder -> onUploadClicked()
            R.id.uploader_cancel -> finish()
            else -> throw IllegalArgumentException("Unexpected view clicked")
        }
    }

    private fun onUploadClicked() {
        uploadPath = currentPath()

        if (isSharingText) {
            ReceiveExternalFilesInputDialog.newInstance(sharedTextTitle, sharedText).show(supportFragmentManager, null)
            return
        }

        Log_OC.d(TAG, "Uploading shared files to $uploadPath")

        uploadFiles()
    }

    private fun setupActionBarSubtitle() {
        val actionBar = supportActionBar ?: return

        if (hasMultipleAccounts) {
            viewThemeUtils.files.themeActionBar(this, actionBar, account.name)
        } else {
            actionBar.subtitle = null
        }
    }

    private fun displayFolder(file: OCFile?) {
        showActionBar(ActionBarStyle.Plain)
        setupActionBarSubtitle()
        binding.toolbarLayout.sortListButtonGroup.visibility = View.VISIBLE
        binding.toolbarLayout.switchGridViewButton.visibility = View.GONE
        updateActionBarTitle(file)

        val fullPath = currentPath()
        Log_OC.d(TAG, "Showing folder: $fullPath")

        val folder = file ?: getStorageManager().getFileByPath(fullPath)
        targetFolder = folder
        if (folder == null) return

        updateCreateFolderMenuItem()
        showFolderContent(folder)
        setupFileNameInputField()

        setupActionButtons(folder)
    }

    private fun updateActionBarTitle(file: OCFile?) {
        val currentFolderName = pathSegments.lastOrNull()
        val actionBar = supportActionBar ?: return

        if (currentFolderName.isNullOrEmpty()) {
            viewThemeUtils.files.themeActionBar(this, actionBar, R.string.uploader_top_message)
        } else {
            viewThemeUtils.files.themeActionBar(this, actionBar, file?.fileName ?: currentFolderName)
        }

        val isNotRoot = pathSegments.size > SINGLE_PARENT
        actionBar.setDisplayHomeAsUpEnabled(isNotRoot)
        actionBar.setHomeButtonEnabled(isNotRoot)
    }

    private fun showFolderContent(folder: OCFile) {
        val files = getStorageManager().getFolderContent(folder, false)
        val emptyListView = binding.emptyView.emptyListView

        if (files.isEmpty()) {
            fileListAdapter = null
            setMessageForEmptyList(R.string.file_list_empty_headline, R.string.empty, R.drawable.uploads)
            emptyListView.visibility = View.VISIBLE
            binding.list.visibility = View.GONE
            return
        }

        emptyListView.visibility = View.GONE

        setupFileListAdapter(sortFiles(files))
    }

    private fun setupActionButtons(folder: OCFile) {
        val uploadButton = binding.uploaderChooseFolder
        viewThemeUtils.material.colorMaterialButtonPrimaryFilled(uploadButton)
        uploadButton.setOnClickListener(this)
        updateUploadButtonState()

        viewThemeUtils.platform.themeStatusBar(this)

        viewThemeUtils.material.colorMaterialButtonPrimaryOutlined(binding.uploaderCancel)
        binding.uploaderCancel.setOnClickListener(this)

        val sortButton = binding.toolbarLayout.sortButton
        sortButton.setText(SortOrderUi.labelRes(preferences.getSortOrderByFolder(folder)))
        sortButton.setOnClickListener { SortOrderUi.showDialog(supportFragmentManager) }
    }

    private fun setupFileListAdapter(files: List<OCFile>) {
        val currentUser = user.getOrNull() ?: return

        fileListAdapter = ReceiveExternalFilesAdapter(
            files,
            this,
            currentUser,
            getStorageManager(),
            viewThemeUtils,
            syncedFolderProvider,
            this
        )

        binding.list.layoutManager = LinearLayoutManager(this)
        binding.list.adapter = fileListAdapter
        binding.list.visibility = View.VISIBLE
    }

    fun setMessageForEmptyList(@StringRes headline: Int, @StringRes message: Int, @DrawableRes icon: Int) {
        handler.post {
            val emptyView = binding.emptyView
            emptyView.emptyListViewHeadline.setText(headline)
            emptyView.emptyListViewText.setText(message)
            emptyView.emptyListIcon.setImageDrawable(
                viewThemeUtils.platform.tintDrawable(this, icon, ColorRole.PRIMARY)
            )
            emptyView.emptyListIcon.visibility = View.VISIBLE
            emptyView.emptyListViewText.visibility = View.VISIBLE
        }
    }

    private fun setupFileNameInputField() {
        val userInput = binding.userInput
        userInput.visibility = View.GONE
        fileDisplayNameTransformer = null

        val source = sharedStreams?.singleOrNull() as? Uri ?: return
        val fileName = UriUtils.getDisplayNameForUri(source, this) ?: return
        val userProvidedFileName = userInput.text?.toString().orEmpty()

        userInput.visibility = View.VISIBLE
        if (fileNameValidator == null) {
            fileNameValidator = capabilities.getOrNull()
                ?.let { createFileNameValidator(it, fileName) }
                ?.also(userInput::addTextChangedListener)
        }
        userInput.setText(userProvidedFileName.ifEmpty { fileName })

        fileDisplayNameTransformer = Function { userInput.text?.toString() ?: fileName }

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

    private fun createFileNameValidator(capability: OCCapability, fileName: String): FileNameTextWatcher =
        FileNameTextWatcher(
            fileName,
            this,
            { capabilities.getOrNull() ?: capability },
            { fileListAdapter?.getFileNames() ?: emptySet() },
            { validationError -> onFileNameValidated(validationError, isValid = false) },
            { validationWarning -> onFileNameValidated(validationWarning, isValid = true) },
            {
                onFileNameValidated(null, isValid = true)
                binding.userInputContainer.isErrorEnabled = false
            }
        )

    private fun onFileNameValidated(message: String?, isValid: Boolean) {
        binding.userInputContainer.error = message
        isFileNameValid = isValid

        updateUploadButtonState()
    }

    private fun updateUploadButtonState() {
        binding.uploaderChooseFolder.isEnabled = isFileNameValid && targetFolder?.canCreateFileAndFolder() == true
    }

    private fun updateCreateFolderMenuItem() {
        val folder = targetFolder ?: return
        createFolderMenuItem?.isEnabled = folder.canCreateFileAndFolder()
    }

    override fun onSavedCertificate() {
        startFolderSync(currentFolder)
    }

    private fun startFolderSync(folder: OCFile?) {
        if (folder == null) {
            SnackbarUtil.show(this, R.string.receive_external_files_activity_start_sync_folder_is_not_exists_message)
            return
        }

        folderSyncExecutor.execute { syncFolder(folder) }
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
            Log_OC.d(TAG, "Folder sync failed: $e")
        }
    }

    private fun sortFiles(files: List<OCFile>): List<OCFile> = preferences
        .getSortOrderByFolder(targetFolder)
        .sortCloudFiles(files, preferences.isSortFoldersBeforeFiles, preferences.isSortFavoritesFirst)

    private fun currentPath(): String = buildString {
        pathSegments.forEach { append(it).append(OCFile.PATH_SEPARATOR) }
    }

    private fun splitPath(path: String): Array<String> =
        if (path == OCFile.ROOT_PATH) arrayOf("") else PATH_SEPARATOR_PATTERN.split(path)

    private fun readSharedContent() {
        val hasStream = intent.hasExtra(Intent.EXTRA_STREAM)
        val action = intent.action

        when {
            hasStream && action == Intent.ACTION_SEND ->
                sharedStreams = listOf(intent.getParcelableArgument(Intent.EXTRA_STREAM, Parcelable::class.java))

            hasStream && action == Intent.ACTION_SEND_MULTIPLE ->
                sharedStreams =
                    IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Parcelable::class.java)

            intent.hasExtra(Intent.EXTRA_TEXT) && action == Intent.ACTION_SEND -> readSharedText(intent)

            else -> showErrorDialog(
                R.string.uploader_error_message_no_file_to_upload,
                R.string.uploader_error_title_file_cannot_be_uploaded
            )
        }
    }

    private fun readSharedText(intent: Intent) {
        if (intent.type != MimeType.TEXT_PLAIN) return

        isSharingText = true
        sharedTextTitle = intent.getStringExtra(Intent.EXTRA_SUBJECT)
            ?: intent.getStringExtra(Intent.EXTRA_TITLE)
            ?: DateFormat.format(DateFormatPattern.FileNameTimestamp.pattern, Calendar.getInstance()).toString()
        sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
    }

    private fun hasContentToUpload(): Boolean = sharedStreams?.firstOrNull() != null || isSharingText

    fun uploadFile(localPath: String, fileName: String) {
        val data = OCUploadLocalPathData(
            user = user.orElseThrow { RuntimeException() },
            localPaths = arrayOf(localPath),
            remotePaths = arrayOf(checkNotNull(targetFolder).remotePath + fileName),
            localBehavior = FileUploadWorker.LOCAL_BEHAVIOUR_COPY,
            createRemoteFolder = true,
            creationType = UploadFileOperation.CREATED_BY_USER,
            requiresWifi = false,
            requiresCharging = false,
            collisionPolicy = NameCollisionPolicy.ASK_USER
        )
        FileUploadHelper.instance().uploadNewFiles(data)
        preferences.lastUploadPath = uploadPath

        finish()
    }

    fun uploadFiles() {
        val streams = sharedStreams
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
            onCreateFolderFinished(operation, result)
        }
    }

    private fun onCreateFolderFinished(operation: CreateFolderOperation, result: RemoteOperationResult<*>) {
        if (!result.isSuccess) {
            try {
                SnackbarUtil.show(this, ErrorMessageAdapter.getErrorCauseMessage(result, operation, resources))
            } catch (e: Resources.NotFoundException) {
                Log_OC.e(TAG, "Could not show the folder creation error", e)
            }
            return
        }

        val newFolderName = operation.remotePath.dropLast(1).substringAfterLast(OCFile.PATH_SEPARATOR)
        pathSegments.addLast(newFolderName)

        displayFolder(null)
    }

    private fun restoreLastUploadFolder() {
        if (pathSegments.isEmpty()) {
            pathSegments.addAll(splitPath(preferences.lastUploadPath))
        }

        while (!getStorageManager().fileExists(currentPath()) && pathSegments.size > SINGLE_PARENT) {
            pathSegments.removeLast()
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.activity_receive_external_files, menu)
        val createFolderItem = menu.findItem(R.id.action_create_dir)
        createFolderMenuItem = createFolderItem

        if (!hasMultipleAccounts) {
            menu.findItem(R.id.action_switch_account).isVisible = false
            createFolderItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }

        setupSearchView(menu)
        updateCreateFolderMenuItem()

        return true
    }

    private fun setupSearchView(menu: Menu) {
        val searchView = menu.findItem(R.id.action_search).actionView as SearchView
        searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String): Boolean {
                fileListAdapter?.filter(query)
                return false
            }

            override fun onQueryTextChange(newText: String): Boolean {
                fileListAdapter?.filter(newText)
                return false
            }
        })

        viewThemeUtils.androidx.themeToolbarSearchView(searchView)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_create_dir ->
                CreateFolderDialogFragment
                    .newInstance(targetFolder)
                    .show(supportFragmentManager, CreateFolderDialogFragment.CREATE_FOLDER_FRAGMENT)

            android.R.id.home -> if (pathSegments.size > SINGLE_PARENT) onBackPressedDispatcher.onBackPressed()

            R.id.action_switch_account -> MultipleAccountsDialog().show(supportFragmentManager, null)

            else -> return super.onOptionsItemSelected(item)
        }

        return true
    }

    private fun openRootFolder() {
        val root = getStorageManager().getFileByPath(OCFile.ROOT_PATH)
        targetFolder = root
        pathSegments.clear()
        pathSegments.add("")

        startFolderSync(root)
    }

    private inner class SyncBroadcastReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            try {
                handleSyncBroadcast(intent)
            } catch (_: RuntimeException) {
                discardSyncResult(intent)
            }
        }

        private fun handleSyncBroadcast(intent: Intent) {
            val event = intent.action
            Log_OC.d(TAG, "Received sync event: $event")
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
            val latestFolder = storageManager.getFileByPath(folder.remotePath)
            if (latestFolder == null) {
                SnackbarUtil.show(
                    this@ReceiveExternalFilesActivity,
                    R.string.sync_current_folder_was_removed,
                    folder.fileName
                )
                openRootFolder()
                return
            }

            if (latestFolder.remotePath != syncFolderRemotePath) return

            val latestTarget = targetFolder?.let { storageManager.getFileByPath(it.remotePath) }
            val isTargetFileRemoved = latestTarget == null && targetFolder?.isFolder == false
            displayFolder(if (isTargetFileRemoved) latestFolder else latestTarget)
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
            messageArguments = arrayOf(getString(R.string.app_name)),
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

    companion object {
        private val TAG: String = ReceiveExternalFilesActivity::class.java.simpleName

        private const val FTAG_ERROR_FRAGMENT = "ERROR_FRAGMENT"
        const val SINGLE_PARENT: Int = 1

        private const val KEY_PARENTS = "PARENTS"
        private const val KEY_FILE = "FILE"

        private const val NO_BUTTON = -1
        private val PATH_SEPARATOR_PATTERN: Pattern = Pattern.compile(OCFile.PATH_SEPARATOR)
    }
}
