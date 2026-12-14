/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.dialog

import android.app.Dialog
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import androidx.annotation.StringRes
import androidx.fragment.app.DialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.nextcloud.client.di.Injectable
import com.nextcloud.client.preferences.AppPreferences
import com.owncloud.android.R
import com.owncloud.android.databinding.UploadFileDialogBinding
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.ui.activity.ReceiveExternalFilesActivity
import com.owncloud.android.ui.dialog.extensions.themeButtons
import com.owncloud.android.utils.theme.ViewThemeUtils
import java.io.File
import java.io.IOException
import java.util.regex.Pattern
import javax.inject.Inject

class ReceiveExternalFilesInputDialog :
    DialogFragment(),
    Injectable {

    @Inject
    lateinit var preferences: AppPreferences

    @Inject
    lateinit var viewThemeUtils: ViewThemeUtils

    private val fileNames = mutableListOf<String>()
    private val fileExtensions = mutableListOf<String>()
    private val fileContents = mutableListOf<String>()
    private var fileCategory = CATEGORY_TEXT
    private var fileTypeSpinner: Spinner? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        fileNames.clear()
        fileExtensions.clear()
        fileContents.clear()

        val sharedTextTitle = arguments?.getString(KEY_SHARED_TEXT_TITLE) ?: ""
        val sharedText = arguments?.getString(KEY_SHARED_TEXT) ?: ""
        val binding = UploadFileDialogBinding.inflate(layoutInflater)
        val adapter = ArrayAdapter<String>(requireContext(), android.R.layout.simple_spinner_item)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)

        val selectedPosition = addFileTypeOptions(adapter, sharedTextTitle, sharedText)

        fillFileName(binding.userInput, selectedPosition)
        binding.userInput.requestFocus()
        viewThemeUtils.material.colorTextInputLayout(binding.userInputContainer)

        setupFileTypeSpinner(adapter, selectedPosition, binding.userInput, binding.fileType)
        if (adapter.count == SINGLE_FILE_TYPE) {
            binding.labelFileType.visibility = View.GONE
            binding.fileType.visibility = View.GONE
        }
        fileTypeSpinner = binding.fileType

        return createDialog(binding.root, binding.userInput, binding.fileType).apply {
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
    }

    private fun addFileTypeOptions(adapter: ArrayAdapter<String>, sharedTextTitle: String, sharedText: String): Int {
        val fileName = toSafeFileName(sharedTextTitle)
        addOption(
            adapter,
            getString(R.string.upload_file_dialog_filetype_snippet_text),
            sharedText,
            fileName,
            TEXT_FILE_EXTENSION
        )

        if (isUrl(sharedText)) {
            addShortcutOptions(adapter, R.string.upload_file_dialog_filetype_internet_shortcut, sharedText, fileName)
            fileCategory = CATEGORY_URL
            return preferences.uploadUrlFileExtensionUrlSelectedPos
        }

        val lines = NEWLINE_PATTERN.split(sharedText)
        if (isGoogleMapsShare(sharedTextTitle, lines)) {
            addShortcutOptions(
                adapter,
                R.string.upload_file_dialog_filetype_googlemap_shortcut,
                lines[GOOGLE_MAPS_URL_LINE],
                lines[GOOGLE_MAPS_TITLE_LINE]
            )
            fileCategory = CATEGORY_MAPS_URL
            return preferences.uploadMapFileExtensionUrlSelectedPos
        }

        return DEFAULT_POSITION
    }

    private fun addShortcutOptions(
        adapter: ArrayAdapter<String>,
        @StringRes labelRes: Int,
        url: String,
        fileName: String
    ) {
        val label = getString(labelRes)

        InternetShortcutType.entries.forEach { type ->
            addOption(adapter, label.format(type.extension), type.content(url, fileName), fileName, type.extension)
        }
    }

    private fun addOption(
        adapter: ArrayAdapter<String>,
        label: String,
        content: String,
        fileName: String,
        extension: String
    ) {
        adapter.add(label)
        fileContents.add(content)
        fileNames.add(fileName)
        fileExtensions.add(extension)
    }

    private fun setupFileTypeSpinner(
        adapter: ArrayAdapter<String>,
        selectedPosition: Int,
        userInput: EditText,
        spinner: Spinner
    ) {
        spinner.adapter = adapter
        spinner.setSelection(selectedPosition, false)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val newPosition = spinner.selectedItemPosition
                fillFileName(userInput, newPosition)
                saveSelectedFileType(newPosition)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun createDialog(view: View, userInput: EditText, spinner: Spinner): Dialog {
        val builder = MaterialAlertDialogBuilder(requireActivity())
            .setView(view)
            .setTitle(R.string.upload_file_dialog_title)
            .setPositiveButton(R.string.common_ok) { _, _ -> onFileNameConfirmed(userInput, spinner) }
            .setNegativeButton(R.string.common_cancel) { dialog, _ -> dialog.cancel() }
        viewThemeUtils.dialog.colorMaterialAlertDialogBackground(view.context, builder)

        return builder.create()
    }

    override fun onStart() {
        super.onStart()
        dialog.themeButtons(viewThemeUtils)
    }

    private fun onFileNameConfirmed(userInput: EditText, spinner: Spinner) {
        val selectedPosition = spinner.selectedItemPosition
        val extension = fileExtensions[selectedPosition]
        val fileName = userInput.text.toString().let { if (it.endsWith(extension)) it else it + extension }

        val file = writeToTempFile(fileContents[selectedPosition])
        if (file == null) {
            requireActivity().finish()
            return
        }

        (requireActivity() as ReceiveExternalFilesActivity).uploadFile(file.absolutePath, fileName)
    }

    override fun onPause() {
        closeFileTypeDropDown(fileTypeSpinner)
        super.onPause()
    }

    private fun saveSelectedFileType(position: Int) {
        when (fileCategory) {
            CATEGORY_URL -> preferences.uploadUrlFileExtensionUrlSelectedPos = position
            CATEGORY_MAPS_URL -> preferences.uploadMapFileExtensionUrlSelectedPos = position
            else -> Log_OC.d(TAG, "Plain text has a single file type, nothing to save")
        }
    }

    private fun closeFileTypeDropDown(spinner: Spinner?) {
        try {
            Spinner::class.java.getDeclaredMethod("onDetachedFromWindow").apply { isAccessible = true }.invoke(spinner)
        } catch (e: Exception) {
            Log_OC.e(TAG, "Could not close the file type drop-down", e)
        }
    }

    private fun fillFileName(input: EditText, position: Int) {
        val fileName = fileNames[position] + fileExtensions[position]
        input.setText(fileName)
        val nameEnd = fileName.lastIndexOf('.').takeIf { it >= 0 } ?: fileName.length

        input.setSelection(0, nameEnd)
    }

    private fun isGoogleMapsShare(sharedTextTitle: String, lines: Array<String>): Boolean {
        if (lines.size != GOOGLE_MAPS_LINE_COUNT) return false

        val title = lines[GOOGLE_MAPS_TITLE_LINE]
        if (title.isEmpty() || sharedTextTitle != title) return false

        return lines[GOOGLE_MAPS_URL_LINE].startsWith(GOOGLE_MAPS_URL_PREFIX)
    }

    private fun isUrl(text: String): Boolean = text.startsWith(HTTP_PREFIX) || text.startsWith(HTTPS_PREFIX)

    private fun toSafeFileName(name: String): String {
        val safeName = name.replace(UNSAFE_FILE_NAME_CHARS, UNSAFE_CHAR_REPLACEMENT)
        val bytes = safeName.toByteArray(Charsets.UTF_8)
        if (bytes.size <= MAX_FILE_NAME_BYTES) return safeName

        return String(bytes, 0, MAX_FILE_NAME_BYTES, Charsets.UTF_8)
    }

    private fun writeToTempFile(content: String): File? {
        val cacheDir = activity?.cacheDir ?: return null

        return try {
            File.createTempFile(TEMP_FILE_PREFIX, TEMP_FILE_SUFFIX, cacheDir).apply { writeText(content) }
        } catch (e: IOException) {
            Log_OC.d(TAG, "Could not write the shared text to a temporary file", e)
            null
        }
    }

    companion object {
        private val TAG = ReceiveExternalFilesInputDialog::class.java.simpleName

        private const val KEY_SHARED_TEXT_TITLE = "SUBJECT_TEXT"
        private const val KEY_SHARED_TEXT = "EXTRA_TEXT"

        private const val TEXT_FILE_EXTENSION = ".txt"

        private const val CATEGORY_TEXT = 0
        private const val CATEGORY_URL = 1
        private const val CATEGORY_MAPS_URL = 2
        private const val DEFAULT_POSITION = 0
        private const val SINGLE_FILE_TYPE = 1
        private const val GOOGLE_MAPS_LINE_COUNT = 3
        private const val GOOGLE_MAPS_TITLE_LINE = 0
        private const val GOOGLE_MAPS_URL_LINE = 2
        private const val GOOGLE_MAPS_URL_PREFIX = "https://goo.gl/maps/"
        private const val HTTP_PREFIX = "http://"
        private const val HTTPS_PREFIX = "https://"
        private const val MAX_FILE_NAME_BYTES = 128
        private const val UNSAFE_CHAR_REPLACEMENT = "_"
        private const val TEMP_FILE_PREFIX = "shared_text_"
        private const val TEMP_FILE_SUFFIX = ".tmp"
        private val UNSAFE_FILE_NAME_CHARS = Regex("[?\"/<>*|;=,]")
        private val NEWLINE_PATTERN: Pattern = Pattern.compile("\n")

        @JvmStatic
        fun newInstance(sharedTextTitle: String?, sharedText: String?): ReceiveExternalFilesInputDialog =
            ReceiveExternalFilesInputDialog().apply {
                arguments = Bundle().apply {
                    putString(KEY_SHARED_TEXT_TITLE, sharedTextTitle)
                    putString(KEY_SHARED_TEXT, sharedText)
                }
            }
    }
}
