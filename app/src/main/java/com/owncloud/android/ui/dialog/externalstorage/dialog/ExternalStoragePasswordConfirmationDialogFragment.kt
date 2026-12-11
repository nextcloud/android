/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.ui.dialog.externalstorage.dialog

import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.core.os.bundleOf
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.nextcloud.client.di.Injectable
import com.owncloud.android.R
import com.owncloud.android.databinding.ExternalStoragePasswordConfirmationDialogBinding
import com.owncloud.android.utils.theme.ViewThemeUtils
import javax.inject.Inject

class ExternalStoragePasswordConfirmationDialogFragment :
    DialogFragment(),
    Injectable {

    @Inject
    lateinit var viewThemeUtils: ViewThemeUtils

    private lateinit var binding: ExternalStoragePasswordConfirmationDialogBinding

    private var positiveButton: MaterialButton? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val inflater = requireActivity().layoutInflater
        binding = ExternalStoragePasswordConfirmationDialogBinding.inflate(inflater, null, false)
        viewThemeUtils.material.colorTextInputLayout(binding.passwordContainer)
        binding.password.doAfterTextChanged { updatePositiveButtonState() }

        val builder = MaterialAlertDialogBuilder(requireActivity())
            .setView(binding.root)
            .setTitle(R.string.external_storage_password_confirmation_title)
            .setMessage(R.string.external_storage_password_confirmation_message)
            .setPositiveButton(R.string.common_confirm) { _, _ -> sendPassword() }
            .setNegativeButton(R.string.common_cancel) { _, _ -> notifyCancelled() }

        viewThemeUtils.dialog.colorMaterialAlertDialogBackground(binding.root.context, builder)
        return builder.create()
    }

    override fun onCancel(dialog: DialogInterface) {
        super.onCancel(dialog)
        notifyCancelled()
    }

    override fun onStart() {
        super.onStart()
        themeButtons()
        updatePositiveButtonState()
    }

    private fun themeButtons() {
        val dialog = dialog as? AlertDialog ?: return

        positiveButton = (dialog.getButton(AlertDialog.BUTTON_POSITIVE) as? MaterialButton)?.also {
            viewThemeUtils.material.colorMaterialButtonPrimaryTonal(it)
        }
        (dialog.getButton(AlertDialog.BUTTON_NEGATIVE) as? MaterialButton)?.let {
            viewThemeUtils.material.colorMaterialButtonPrimaryBorderless(it)
        }
    }

    private fun updatePositiveButtonState() {
        positiveButton?.isEnabled = !binding.password.text.isNullOrEmpty()
    }

    private fun sendPassword() {
        parentFragmentManager.setFragmentResult(
            REQUEST_KEY,
            bundleOf(RESULT_PASSWORD to binding.password.text.toString())
        )
    }

    private fun notifyCancelled() {
        parentFragmentManager.setFragmentResult(CANCEL_REQUEST_KEY, bundleOf())
    }

    companion object {
        const val TAG = "ExternalStoragePasswordConfirmationDialogFragment"
        const val REQUEST_KEY = "EXTERNAL_STORAGE_PASSWORD_CONFIRMATION_REQUEST"
        const val CANCEL_REQUEST_KEY = "EXTERNAL_STORAGE_PASSWORD_CONFIRMATION_CANCEL_REQUEST"
        const val RESULT_PASSWORD = "PASSWORD"
    }
}
