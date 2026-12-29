/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.dialog

import android.app.Dialog
import android.os.Bundle
import androidx.fragment.app.DialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.nextcloud.client.di.Injectable
import com.owncloud.android.databinding.SortingOrderFragmentBinding
import com.owncloud.android.utils.FileSortOrder
import com.owncloud.android.utils.theme.ViewThemeUtils
import javax.inject.Inject

class SortingOrderDialogFragment :
    DialogFragment(),
    Injectable {

    @Inject
    lateinit var viewThemeUtils: ViewThemeUtils

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val binding = SortingOrderFragmentBinding.inflate(requireActivity().layoutInflater)
        setupSortOrderButtons(binding)
        setupCancelButton(binding)

        val builder = MaterialAlertDialogBuilder(requireContext()).setView(binding.root)
        viewThemeUtils.dialog.colorMaterialAlertDialogBackground(requireContext(), builder)

        return builder.create()
    }

    private fun setupSortOrderButtons(binding: SortingOrderFragmentBinding) {
        val buttons = listOf(
            binding.sortByNameAscending to FileSortOrder.SORT_A_TO_Z,
            binding.sortByNameDescending to FileSortOrder.SORT_Z_TO_A,
            binding.sortByModificationDateAscending to FileSortOrder.SORT_OLD_TO_NEW,
            binding.sortByModificationDateDescending to FileSortOrder.SORT_NEW_TO_OLD,
            binding.sortBySizeAscending to FileSortOrder.SORT_SMALL_TO_BIG,
            binding.sortBySizeDescending to FileSortOrder.SORT_BIG_TO_SMALL
        )

        buttons.forEach { (button, sortOrder) ->
            viewThemeUtils.material.colorMaterialButtonPrimaryBorderless(button)
            button.setOnClickListener { onSortOrderChosen(sortOrder) }
        }
    }

    private fun setupCancelButton(binding: SortingOrderFragmentBinding) {
        viewThemeUtils.material.colorMaterialButtonPrimaryTonal(binding.cancel)
        binding.cancel.setOnClickListener { dismiss() }
    }

    private fun onSortOrderChosen(sortOrder: FileSortOrder) {
        val listener = findListener()
        dismissAllowingStateLoss()

        listener?.onSortingOrderChosen(sortOrder)
    }

    private fun findListener(): OnSortingOrderListener? = parentFragment as? OnSortingOrderListener
        ?: activity as? OnSortingOrderListener
        ?: activity?.supportFragmentManager?.fragments?.firstNotNullOfOrNull { it as? OnSortingOrderListener }

    interface OnSortingOrderListener {
        fun onSortingOrderChosen(selection: FileSortOrder?)
    }

    companion object {
        const val SORTING_ORDER_FRAGMENT = "SORTING_ORDER_FRAGMENT"
    }
}
