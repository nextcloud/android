/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.activity.filedisplayactivity.externalstorage

import android.os.Bundle
import android.os.SystemClock
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import com.nextcloud.android.lib.resources.externalstorage.model.AuthMechanism
import com.nextcloud.android.lib.resources.externalstorage.model.ExternalStorageCredentials
import com.nextcloud.android.lib.resources.externalstorage.model.ExternalStorageMount
import com.nextcloud.utils.SnackbarUtil
import com.nextcloud.utils.extensions.getParcelableArgument
import com.owncloud.android.R
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.network.WebdavEntry
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.status.NextcloudVersion
import com.owncloud.android.ui.activity.FileDisplayActivity
import com.owncloud.android.ui.activity.filedisplayactivity.FileDisplayActivityViewModel
import com.owncloud.android.ui.activity.filedisplayactivity.model.ExternalStorageAuthRequest
import com.owncloud.android.ui.dialog.externalstorage.dialog.ExternalStorageAuthDialogFragment
import com.owncloud.android.ui.dialog.externalstorage.dialog.ExternalStoragePasswordConfirmationDialogFragment
import com.owncloud.android.ui.dialog.externalstorage.model.ExternalStorageMountsResult
import com.owncloud.android.ui.dialog.externalstorage.repository.ExternalStorageAuthResult
import com.owncloud.android.ui.dialog.externalstorage.repository.ExternalStorageRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class ExternalStorageAuthHandler(
    private val activity: FileDisplayActivity,
    private val repository: ExternalStorageRepository,
    private val viewModel: FileDisplayActivityViewModel
) {

    private val fragmentManager: FragmentManager
        get() = activity.supportFragmentManager

    private var authJob: Job? = null
    private var authenticatedAt = 0L

    fun registerResultListeners(onAuthCancelled: () -> Unit) {
        fragmentManager.setFragmentResultListener(
            ExternalStorageAuthDialogFragment.REQUEST_KEY,
            activity
        ) { _, result -> onCredentialsEntered(result) }
        fragmentManager.setFragmentResultListener(
            ExternalStorageAuthDialogFragment.CANCEL_REQUEST_KEY,
            activity
        ) { _, _ -> onAuthCancelled() }
        fragmentManager.setFragmentResultListener(
            ExternalStoragePasswordConfirmationDialogFragment.REQUEST_KEY,
            activity
        ) { _, result -> onPasswordConfirmed(result) }
        fragmentManager.setFragmentResultListener(
            ExternalStoragePasswordConfirmationDialogFragment.CANCEL_REQUEST_KEY,
            activity
        ) { _, _ ->
            viewModel.pendingExternalStorageAuth = null
            onAuthCancelled()
        }
    }

    fun mayRequireCredentials(folder: OCFile, result: RemoteOperationResult<*>): Boolean = !result.isSuccess &&
        WebdavEntry.MountType.EXTERNAL == folder.mountType &&
        activity.storageManager.fileExists(folder.remotePath)

    /**
     * Asks for the credentials of the external storage [folder] is in when it requires them. Otherwise, or when the
     * credentials were saved after the sync started at [syncStartedAt], calls [onSyncFinished] instead.
     */
    fun requestCredentials(folder: OCFile, syncStartedAt: Long, onSyncFinished: () -> Unit) {
        if (!isCredentialsUpdateSupported()) {
            Log_OC.e(TAG, "External storage credentials update not supported on Nextcloud < 30")
            onSyncFinished()
            return
        }

        activity.lifecycleScope.launch {
            val mount = folder.findMountRequiringCredentials()
            if (mount == null || isOutdatedByAuth(syncStartedAt)) {
                onSyncFinished()
                return@launch
            }

            showAuthDialog(folder, mount.id)
        }
    }

    // Servers before 30 reject the credentials of app password clients with a failed CSRF check, as the endpoint
    // isn't an OCS route
    private fun isCredentialsUpdateSupported(): Boolean =
        activity.user.orElse(null)?.server?.version?.isNewerOrEqual(NextcloudVersion.nextcloud_30) == true

    private suspend fun OCFile.findMountRequiringCredentials(): ExternalStorageMount? {
        val result = repository.fetchMounts()
        if (result !is ExternalStorageMountsResult.Success) {
            Log_OC.w(
                TAG,
                "Could not fetch external storage mounts to determine if ${this.fileName} requires" +
                    " user provided credentials."
            )
            return null
        }
        val containingMount = result.mounts
            .filter { remotePath.startsWith(it.remotePath()) }
            .maxByOrNull { it.remotePath().length }
            ?: return null
        return if (containingMount.requiresUserProvidedCredentials()) containingMount else null
    }

    private fun ExternalStorageMount.remotePath(): String {
        val segments = listOf(path.trim(OCFile.PATH_SEPARATOR[0]), name).filter { it.isNotEmpty() }
        return segments.joinToString(OCFile.PATH_SEPARATOR, OCFile.PATH_SEPARATOR, OCFile.PATH_SEPARATOR)
    }

    private fun ExternalStorageMount.requiresUserProvidedCredentials(): Boolean =
        config?.authMechanism in USER_PROVIDED_AUTH_MECHANISMS

    // A sync that overlaps the credentials being saved fails without them, so its failure must not ask for them again
    private fun isOutdatedByAuth(syncStartedAt: Long): Boolean =
        authJob?.isActive == true || syncStartedAt < authenticatedAt

    private fun onCredentialsEntered(result: Bundle) {
        val folder = result.getParcelableArgument(ExternalStorageAuthDialogFragment.RESULT_FOLDER, OCFile::class.java)
            ?: return
        val mountId = result.getLong(ExternalStorageAuthDialogFragment.RESULT_MOUNT_ID)
        val credentials = ExternalStorageCredentials(
            user = result.getString(ExternalStorageAuthDialogFragment.RESULT_USERNAME).orEmpty(),
            password = result.getString(ExternalStorageAuthDialogFragment.RESULT_PASSWORD).orEmpty()
        )

        authenticate(ExternalStorageAuthRequest(folder, mountId, credentials))
    }

    private fun onPasswordConfirmed(result: Bundle) {
        val request = viewModel.pendingExternalStorageAuth ?: return
        val password = result.getString(ExternalStoragePasswordConfirmationDialogFragment.RESULT_PASSWORD) ?: return
        authenticate(request, password)
    }

    private fun authenticate(request: ExternalStorageAuthRequest, nextcloudPassword: String? = null) {
        viewModel.pendingExternalStorageAuth = null

        authJob = activity.lifecycleScope.launch {
            val result = repository.authenticateMount(request.mountId, request.credentials, nextcloudPassword)
            when (result) {
                ExternalStorageAuthResult.Success -> {
                    authenticatedAt = SystemClock.elapsedRealtime()
                    if (isShowingFolder(request.folder)) {
                        activity.startSyncFolderOperation(request.folder, ignoreETag = true, ignoreFocus = true)
                    }
                }

                ExternalStorageAuthResult.PasswordConfirmationRequired -> {
                    if (!isShowingFolder(request.folder)) return@launch
                    if (nextcloudPassword != null) {
                        SnackbarUtil.show(activity, R.string.external_storage_password_confirmation_failed)
                    }
                    viewModel.pendingExternalStorageAuth = request
                    showPasswordConfirmationDialog()
                }

                ExternalStorageAuthResult.InvalidCredentials, ExternalStorageAuthResult.Failure ->
                    SnackbarUtil.show(activity, R.string.external_storage_auth_failed)
            }
        }
    }

    private fun isShowingFolder(folder: OCFile): Boolean =
        activity.listOfFilesFragment?.currentFile?.remotePath == folder.remotePath

    private fun showAuthDialog(folder: OCFile, mountId: Long) {
        if (!isShowingFolder(folder)) return
        if (fragmentManager.isStateSaved) return
        if (fragmentManager.findFragmentByTag(ExternalStorageAuthDialogFragment.TAG) != null) return
        if (fragmentManager.findFragmentByTag(ExternalStoragePasswordConfirmationDialogFragment.TAG) != null) return

        ExternalStorageAuthDialogFragment.newInstance(folder, mountId)
            .show(fragmentManager, ExternalStorageAuthDialogFragment.TAG)
    }

    private fun showPasswordConfirmationDialog() {
        if (fragmentManager.isStateSaved) return
        if (fragmentManager.findFragmentByTag(ExternalStoragePasswordConfirmationDialogFragment.TAG) != null) return

        ExternalStoragePasswordConfirmationDialogFragment()
            .show(fragmentManager, ExternalStoragePasswordConfirmationDialogFragment.TAG)
    }

    companion object {
        private const val TAG = "ExternalStorageAuthHandler"

        private val USER_PROVIDED_AUTH_MECHANISMS =
            setOf(AuthMechanism.PasswordUserProvided, AuthMechanism.PasswordGlobalUser)
    }
}
