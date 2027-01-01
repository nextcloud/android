/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.ui.fragment

import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import com.nextcloud.utils.SnackbarUtil
import com.nextcloud.utils.e2ee.model.E2EEAction
import com.nextcloud.utils.e2ee.model.E2EEDialog
import com.nextcloud.utils.e2ee.model.E2EEKeyCheck
import com.nextcloud.utils.extensions.showEncryptionDialog
import com.owncloud.android.R
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.ui.activity.FileActivity
import com.owncloud.android.ui.activity.FolderPickerActivity
import com.owncloud.android.ui.helpers.FileOperationsHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class EncryptedFolderClickHandler(private val fragment: OCFileListFragment) {

    companion object {
        private const val TAG = "EncryptedFolderClickHandler"
    }

    private var checkingKeysSnackbar: Snackbar? = null
    private var openFolderJob: Job? = null

    val isOpeningFolder: Boolean
        get() = openFolderJob?.isActive == true

    /**
     * Executed when user taps the 'New encrypted folder' action.
     */
    fun onNewEncryptedFolder() {
        checkingKeysSnackbar = SnackbarUtil.showIndefinite(
            fragment,
            R.string.encryption_key_checking_keys
        )

        fragment.lifecycleScope.launch {
            val state = fragment.e2eeActionResolver.checkKeys()
            dismissCheckingSnackbar()
            when (state) {
                E2EEKeyCheck.NO_NETWORK, E2EEKeyCheck.CHECK_FAILED, E2EEKeyCheck.E2EE_UNAVAILABLE -> {
                    state.getMessageId(E2EEAction.NEW_FOLDER)?.let { SnackbarUtil.show(fragment, it) }
                }

                E2EEKeyCheck.ONLY_ON_SERVER, E2EEKeyCheck.MISSING_EVERYWHERE, E2EEKeyCheck.UNTRUSTED_CERTIFICATE -> {
                    Log_OC.d(TAG, "$state, redirecting to encryption setup")
                    fragment.showEncryptionDialog(OCFile.ROOT_PATH, E2EEAction.NEW_FOLDER)
                }

                E2EEKeyCheck.SAME_AS_SERVER -> {
                    Log_OC.d(TAG, "keys valid, proceeding with new encrypted folder creation")
                    fragment.showCreateFolderDialog(true)
                }

                E2EEKeyCheck.ONLY_ON_DEVICE, E2EEKeyCheck.DIFFERS_FROM_SERVER -> {
                    fragment.e2eeDialogPresenter.show(E2EEDialog.KeysChangedOnServer)
                }
            }
        }
    }

    fun onEncryptedFolderClick(file: OCFile) {
        val fileActivity = fragment.activity as? FileActivity ?: run {
            Log_OC.e(TAG, "activity is not file activity, cannot handle encrypted folder")
            return
        }

        checkingKeysSnackbar = SnackbarUtil.showIndefinite(
            fragment,
            R.string.encryption_key_checking_keys
        )

        fragment.run {
            launchFolderOpening {
                folderEncryption.awaitPendingToggle(file)
                val state = e2eeActionResolver.checkKeys()

                dismissCheckingSnackbar()

                when (state) {
                    E2EEKeyCheck.NO_NETWORK, E2EEKeyCheck.CHECK_FAILED, E2EEKeyCheck.E2EE_UNAVAILABLE -> {
                        state.getMessageId(E2EEAction.OPEN)?.let { SnackbarUtil.show(fragment, it) }
                    }

                    E2EEKeyCheck.ONLY_ON_SERVER, E2EEKeyCheck.UNTRUSTED_CERTIFICATE -> {
                        fragment.showEncryptionDialog(file.remotePath, E2EEAction.OPEN)
                    }

                    E2EEKeyCheck.MISSING_EVERYWHERE -> {
                        e2eeActionResolver.markFolderReadOnly(file)
                        state.getMessageId(E2EEAction.OPEN)?.let { SnackbarUtil.show(fragment, it) }
                    }

                    E2EEKeyCheck.ONLY_ON_DEVICE, E2EEKeyCheck.DIFFERS_FROM_SERVER -> {
                        if (e2eeActionResolver.setReadOnlyAndCanDecrypt(file)) {
                            onFolderKeyVerified(file, fileActivity)
                        } else {
                            e2eeDialogPresenter.show(E2EEDialog.KeysUnusableWhenOpeningFolder)
                        }
                    }

                    E2EEKeyCheck.SAME_AS_SERVER -> {
                        if (e2eeActionResolver.checkFolderMetadataKey(file)) {
                            onFolderKeyVerified(file, fileActivity)
                        } else {
                            SnackbarUtil.show(
                                fragment,
                                R.string.encryption_open_key_mismatch
                            )
                        }
                    }
                }
            }
        }
    }

    fun openAfterKeySetup(file: OCFile) {
        launchFolderOpening {
            if (fragment.e2eeActionResolver.checkFolderMetadataKey(file)) {
                onEncryptionSetupComplete(file)
            } else {
                SnackbarUtil.show(fragment, R.string.encryption_open_key_mismatch)
            }
        }
    }

    private fun launchFolderOpening(open: suspend () -> Unit) {
        val job = fragment.lifecycleScope.launch { open() }
        openFolderJob = job
        fragment.updateFabState()

        job.invokeOnCompletion { cause ->
            if (cause == null) fragment.updateFabState()
        }
    }

    private fun dismissCheckingSnackbar() {
        SnackbarUtil.dismiss(checkingKeysSnackbar)
        checkingKeysSnackbar = null
    }

    private fun onFolderKeyVerified(file: OCFile, fileActivity: FileActivity) {
        val user = fileActivity.user.orElseThrow { RuntimeException() }
        val capability = fragment.requireContainerActivity().storageManager.getCapability(user.accountName)

        if (capability.endToEndEncryption.isFalse || capability.endToEndEncryption.isUnknown) {
            SnackbarUtil.show(fragment, R.string.end_to_end_encryption_not_enabled)
            return
        }

        if (FileOperationsHelper.isEndToEndEncryptionSetup(fragment.context, user)) {
            onEncryptionSetupComplete(file)
        } else {
            fragment.showEncryptionDialog(file.remotePath, E2EEAction.OPEN)
        }
    }

    private fun onEncryptionSetupComplete(file: OCFile?) {
        fragment.isSearchFragment = false
        fragment.hideFab = false

        val folderPickerActivity = fragment.containerActivity as? FolderPickerActivity
        if (folderPickerActivity?.isDoNotEnterEncryptedFolder == true) {
            SnackbarUtil.show(fragment, R.string.copy_move_to_encrypted_folder_not_supported)
        } else {
            fragment.browseToFolder(file)
        }
    }
}
