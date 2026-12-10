/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.ui.fileInfo

import android.content.Context
import android.content.res.ColorStateList
import androidx.core.graphics.toColorInt
import androidx.core.view.isVisible
import com.google.android.material.chip.Chip
import com.owncloud.android.R
import com.owncloud.android.databinding.FileInfoFragmentBinding
import com.owncloud.android.lib.resources.tags.Tag
import com.owncloud.android.utils.theme.ViewThemeUtils

class TagsDetailInfo(private val binding: FileInfoFragmentBinding, private val viewThemeUtils: ViewThemeUtils) {

    fun init(tags: List<Tag>) {
        viewThemeUtils.material.themeCardView(binding.tagsLayout)

        show(tags)
    }

    fun show(tags: List<Tag>) {
        val context = binding.root.context
        binding.tagsGroup.removeAllViews()
        tags.forEach { binding.tagsGroup.addView(createTagChip(context, it)) }
        binding.tagsGroup.isVisible = tags.isNotEmpty()

        binding.noTagsText.isVisible = tags.isEmpty()
    }

    private fun createTagChip(context: Context, tag: Tag): Chip = Chip(context).apply {
        text = tag.name
        isClickable = false
        chipBackgroundColor = ColorStateList.valueOf(context.getColor(R.color.bg_default))
        shapeAppearanceModel = shapeAppearanceModel.toBuilder().setAllCornerSizes(CHIP_CORNER_SIZE).build()
        setEnsureMinTouchTargetSize(false)
        viewThemeUtils.material.themeChipSuggestion(this)
        tag.color?.toColorInt()?.let { color ->
            chipStrokeColor = ColorStateList.valueOf(color)
            setTextColor(color)
        }
    }

    companion object {
        private const val CHIP_CORNER_SIZE = 100f
    }
}
