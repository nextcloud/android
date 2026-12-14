/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.dialog

import android.app.Dialog
import android.os.Bundle
import androidx.fragment.app.DialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.nextcloud.client.di.Injectable
import com.owncloud.android.R
import com.owncloud.android.ui.activity.ReceiveExternalFilesActivity
import com.owncloud.android.utils.theme.ViewThemeUtils
import javax.inject.Inject

class ReceiveExternalFilesNoAccountDialog :
    DialogFragment(),
    Injectable {

    @Inject
    lateinit var viewThemeUtils: ViewThemeUtils

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = MaterialAlertDialogBuilder(requireContext())
            .setIcon(R.drawable.ic_warning)
            .setTitle(R.string.uploader_wrn_no_account_title)
            .setMessage(getString(R.string.uploader_wrn_no_account_text, getString(R.string.app_name)))
            .setCancelable(false)
            .setPositiveButton(R.string.uploader_wrn_no_account_setup_btn_text) { _, _ ->
                (requireActivity() as ReceiveExternalFilesActivity).startAccountSetup()
            }
            .setNeutralButton(R.string.uploader_wrn_no_account_quit_btn_text) { _, _ ->
                requireActivity().finish()
            }
        viewThemeUtils.dialog.colorMaterialAlertDialogBackground(requireContext(), builder)

        return builder.create()
    }
}
