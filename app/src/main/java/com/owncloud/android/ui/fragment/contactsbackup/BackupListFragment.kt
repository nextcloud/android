/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2020 Chris Narkiewicz <hello@ezaquarii.com>
 * SPDX-FileCopyrightText: 2017 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2017 Nextcloud GmbH
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.fragment.contactsbackup

import android.Manifest
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.ActivityResultCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.os.BundleCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import com.nextcloud.client.account.User
import com.nextcloud.client.account.UserAccountManager
import com.nextcloud.client.di.Injectable
import com.nextcloud.client.files.DownloadRequest
import com.nextcloud.client.jobs.BackgroundJobManager
import com.nextcloud.client.jobs.transfer.Transfer
import com.nextcloud.client.jobs.transfer.TransferManagerConnection
import com.nextcloud.client.jobs.transfer.TransferState
import com.nextcloud.client.network.ClientFactory
import com.nextcloud.utils.SnackbarUtil
import com.nextcloud.utils.extensions.getParcelableArgument
import com.nextcloud.utils.extensions.matchesMimeType
import com.nextcloud.utils.extensions.toByteArray
import com.owncloud.android.R
import com.owncloud.android.databinding.BackuplistFragmentBinding
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.ui.activity.ContactsPreferenceActivity
import com.owncloud.android.ui.asynctasks.LoadContactsTask
import com.owncloud.android.ui.events.VCardToggleEvent
import com.owncloud.android.ui.fragment.FileFragment
import com.owncloud.android.utils.MimeTypeUtil
import com.owncloud.android.utils.PermissionUtil
import com.owncloud.android.utils.theme.ViewThemeUtils
import ezvcard.VCard
import org.apache.commons.io.FileUtils
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode
import java.io.File
import javax.inject.Inject

class BackupListFragment :
    FileFragment(),
    Injectable {

    @Inject
    lateinit var accountManager: UserAccountManager

    @Inject
    lateinit var clientFactory: ClientFactory

    @Inject
    lateinit var backgroundJobManager: BackgroundJobManager

    @Inject
    lateinit var viewThemeUtils: ViewThemeUtils

    private var _binding: BackuplistFragmentBinding? = null
    private val binding get() = checkNotNull(_binding)

    private lateinit var listAdapter: BackupListAdapter
    private var fileDownloader: TransferManagerConnection? = null
    private var loadContactsTask: LoadContactsTask? = null
    private var selectedAccount: ContactsAccount? = null

    private val contactsPreferenceActivity: ContactsPreferenceActivity?
        get() = activity as ContactsPreferenceActivity?

    private val contactsWritePermissionLauncher = registerPermissionLauncher { isGranted ->
        if (isGranted) importContacts() else showPermissionErrorMessage()
    }

    private val calendarReadPermissionLauncher = registerPermissionLauncher { isGranted ->
        if (isGranted) listAdapter.reloadCalendars()
    }

    private val calendarWritePermissionLauncher = registerPermissionLauncher { isGranted ->
        if (isGranted) importCalendar() else showPermissionErrorMessage()
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.fragment_contact_list, menu)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = BackuplistFragmentBinding.inflate(inflater, container, false)
        setHasOptionsMenu(true)
        setupActionBar()
        setupList(savedInstanceState)

        val files = getFilesFromArguments() ?: return binding.root
        downloadAndLoadFiles(files)
        setupRestoreButton()

        return binding.root
    }

    override fun onDetach() {
        super.onDetach()
        fileDownloader?.unbind()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArray(CHECKED_CALENDAR_ITEMS_ARRAY_KEY, listAdapter.getCheckedCalendarStringArray())
        outState.putIntArray(CHECKED_CONTACTS_ITEMS_ARRAY_KEY, listAdapter.getCheckedContactsIntArray())
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun onMessageEvent(event: VCardToggleEvent) {
        showRestoreButton(event.showRestoreButton)
    }

    fun showRestoreButton(show: Boolean) {
        binding.contactlistRestoreSelectedContainer.isVisible = show
    }

    override fun onDestroy() {
        super.onDestroy()
        requireContactsPreferenceActivity().setDrawerIndicatorEnabled(true)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    override fun onResume() {
        super.onResume()
        requireContactsPreferenceActivity().setDrawerIndicatorEnabled(false)
    }

    override fun onStart() {
        super.onStart()
        EventBus.getDefault().register(this)
    }

    override fun onStop() {
        EventBus.getDefault().unregister(this)
        loadContactsTask?.cancel(true)
        super.onStop()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        android.R.id.home -> {
            closeFragment()
            true
        }

        R.id.action_select_all -> {
            toggleSelectAll(item)
            true
        }

        else -> super.onOptionsItemSelected(item)
    }

    fun showLoadingMessage(showIt: Boolean) {
        binding.loadingListContainer.isVisible = showIt
    }

    fun checkAndAskForCalendarReadPermission() {
        hasOrRequestPermission(Manifest.permission.READ_CALENDAR, calendarReadPermissionLauncher)
    }

    fun loadVCards(cards: List<VCard>) {
        showLoadingMessage(false)
        listAdapter.replaceVcards(cards)
    }

    fun hasCalendarEntry(): Boolean = listAdapter.hasCalendarEntry()

    fun setSelectedAccount(account: ContactsAccount?) {
        selectedAccount = account
    }

    private fun registerPermissionLauncher(onResult: ActivityResultCallback<Boolean>): ActivityResultLauncher<String> =
        registerForActivityResult(ActivityResultContracts.RequestPermission(), onResult)

    private fun requireContactsPreferenceActivity(): ContactsPreferenceActivity =
        requireActivity() as ContactsPreferenceActivity

    private fun setupActionBar() {
        val activity = contactsPreferenceActivity ?: return

        activity.supportActionBar?.let { actionBar ->
            viewThemeUtils.files.themeActionBar(
                requireContext(),
                actionBar,
                R.string.actionbar_calendar_contacts_restore
            )
            actionBar.setDisplayHomeAsUpEnabled(true)
        }

        activity.setDrawerIndicatorEnabled(false)
    }

    private fun setupList(savedInstanceState: Bundle?) {
        listAdapter = createListAdapter(savedInstanceState)
        binding.list.adapter = listAdapter
        binding.list.layoutManager = LinearLayoutManager(context)
    }

    private fun createListAdapter(savedInstanceState: Bundle?): BackupListAdapter {
        val checkedCalendarItems = savedInstanceState
            ?.getStringArray(CHECKED_CALENDAR_ITEMS_ARRAY_KEY)
            ?.associateWithTo(HashMap()) { NO_CALENDAR_SELECTED }
            ?: HashMap()
        val checkedContactsItems = savedInstanceState
            ?.getIntArray(CHECKED_CONTACTS_ITEMS_ARRAY_KEY)
            ?.toHashSet()
            ?: HashSet()

        if (checkedCalendarItems.isNotEmpty() || checkedContactsItems.isNotEmpty()) {
            showRestoreButton(true)
        }

        return BackupListAdapter(
            accountManager,
            clientFactory,
            checkedContactsItems,
            checkedCalendarItems,
            this,
            requireContext(),
            viewThemeUtils
        )
    }

    private fun getFilesFromArguments(): List<OCFile>? {
        val arguments = arguments ?: return null
        arguments.getParcelableArgument(FILE_NAME, OCFile::class.java)?.let { return listOf(it) }

        return BundleCompat.getParcelableArray(arguments, FILE_NAMES, OCFile::class.java)?.map { it as OCFile }
    }

    private fun downloadAndLoadFiles(files: List<OCFile>) {
        val user = requireNotNull(arguments.getParcelableArgument(USER, User::class.java))
        val downloader = TransferManagerConnection(requireActivity(), user).apply {
            registerTransferListener(::onDownloadUpdate)
            bind()
        }
        fileDownloader = downloader

        for (file in files) {
            if (!file.isDown) {
                downloader.enqueue(DownloadRequest(user, file))
            }

            if (file.isDown) {
                loadDownloadedFile(file)
            }
        }
    }

    private fun loadDownloadedFile(file: OCFile) {
        if (file.matchesMimeType(MimeTypeUtil::isVCard)) {
            loadContacts(file)
        }

        if (file.matchesMimeType(MimeTypeUtil::isCalendar)) {
            showLoadingMessage(false)
            listAdapter.addCalendar(file)
        }
    }

    private fun loadContacts(file: OCFile) {
        this.file = file
        loadContactsTask = LoadContactsTask(this, file).also { it.execute() }
    }

    private fun onDownloadUpdate(download: Transfer) {
        if (download.state != TransferState.COMPLETED || activity == null) return

        val file = download.file
        if (file.matchesMimeType(MimeTypeUtil::isVCard)) {
            loadContacts(file)
        }
    }

    private fun setupRestoreButton() {
        binding.restoreSelected.setOnClickListener { restoreSelected() }
        viewThemeUtils.material.colorMaterialButtonPrimaryBorderless(binding.restoreSelected)
    }

    private fun restoreSelected() {
        if (checkAndAskForCalendarWritePermission()) {
            importCalendar()
        }

        if (listAdapter.getCheckedContactsIntArray().isNotEmpty() && checkAndAskForContactsWritePermission()) {
            importContacts()
            return
        }

        SnackbarUtil.show(binding.list, R.string.contacts_preferences_import_scheduled)

        closeFragment()
    }

    private fun toggleSelectAll(item: MenuItem) {
        item.isChecked = !item.isChecked
        val checked = item.isChecked
        item.setIcon(if (checked) R.drawable.ic_select_none else R.drawable.ic_select_all)

        listAdapter.selectAll(checked)
    }

    private fun importContacts() {
        val selectedContactsFilePath = writeCheckedContactsInCacheDir()
        if (selectedContactsFilePath == null) {
            SnackbarUtil.show(binding.list, R.string.contacts_preferences_import_scheduled_fail)
            return
        }

        backgroundJobManager.startImmediateContactsImport(
            selectedAccount?.name,
            selectedAccount?.type,
            file.storagePath,
            selectedContactsFilePath
        )
        SnackbarUtil.show(binding.list, R.string.contacts_preferences_import_scheduled)

        closeFragment()
    }

    private fun writeCheckedContactsInCacheDir(): String? = try {
        val fileName = "$SELECTED_CONTACTS_FILE_PREFIX${System.currentTimeMillis()}$SELECTED_CONTACTS_FILE_EXTENSION"
        val file = File(requireContext().cacheDir, fileName)
        FileUtils.writeByteArrayToFile(file, listAdapter.getCheckedContactsIntArray().toByteArray())
        file.absolutePath
    } catch (e: Exception) {
        Log_OC.e(TAG, "Exception writeCheckedContactsInCacheDir: $e")
        null
    }

    private fun importCalendar() {
        backgroundJobManager.startImmediateCalendarImport(listAdapter.getCheckedCalendarPathsArray())
        SnackbarUtil.show(binding.list, R.string.contacts_preferences_import_scheduled)

        closeFragment()
    }

    private fun closeFragment() {
        contactsPreferenceActivity?.onBackPressedDispatcher?.onBackPressed()
    }

    private fun checkAndAskForContactsWritePermission(): Boolean =
        hasOrRequestPermission(Manifest.permission.WRITE_CONTACTS, contactsWritePermissionLauncher)

    private fun checkAndAskForCalendarWritePermission(): Boolean =
        hasOrRequestPermission(Manifest.permission.WRITE_CALENDAR, calendarWritePermissionLauncher)

    private fun hasOrRequestPermission(permission: String, launcher: ActivityResultLauncher<String>): Boolean {
        val context = context ?: return false
        if (PermissionUtil.checkSelfPermission(context, permission)) return true

        launcher.launch(permission)

        return false
    }

    private fun showPermissionErrorMessage() {
        SnackbarUtil.show(this, R.string.contactlist_no_permission)
    }

    companion object {
        @JvmField
        val TAG: String = BackupListFragment::class.java.simpleName

        const val FILE_NAMES = "FILE_NAMES"
        const val FILE_NAME = "FILE_NAME"
        const val USER = "USER"
        const val CHECKED_CALENDAR_ITEMS_ARRAY_KEY = "CALENDAR_CHECKED_ITEMS"
        const val CHECKED_CONTACTS_ITEMS_ARRAY_KEY = "CONTACTS_CHECKED_ITEMS"

        private const val NO_CALENDAR_SELECTED = -1
        private const val SELECTED_CONTACTS_FILE_PREFIX = "selectedContacts-"
        private const val SELECTED_CONTACTS_FILE_EXTENSION = ".txt"

        @JvmStatic
        fun newInstance(file: OCFile, user: User): BackupListFragment = BackupListFragment().apply {
            arguments = Bundle().apply {
                putParcelable(FILE_NAME, file)
                putParcelable(USER, user)
            }
        }

        @JvmStatic
        fun newInstance(files: Array<OCFile>, user: User): BackupListFragment = BackupListFragment().apply {
            arguments = Bundle().apply {
                putParcelableArray(FILE_NAMES, files)
                putParcelable(USER, user)
            }
        }

        @JvmStatic
        fun getDisplayName(vCard: VCard): String? {
            vCard.formattedName?.let { return it.value }

            val telephoneNumbers = vCard.telephoneNumbers
            if (!telephoneNumbers.isNullOrEmpty()) return telephoneNumbers[0].text

            val emails = vCard.emails
            if (!emails.isNullOrEmpty()) return emails[0].value

            return ""
        }
    }
}
