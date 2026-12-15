/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2020 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2020 Nextcloud GmbH
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import androidx.annotation.DrawableRes
import androidx.core.content.res.ResourcesCompat
import com.owncloud.android.R
import com.owncloud.android.lib.resources.users.Status
import com.owncloud.android.lib.resources.users.StatusType

class StatusDrawable(status: Status, statusSize: Float, context: Context) : Drawable() {

    companion object {
        private const val TEXT_SIZE_FACTOR = 1.6f
    }

    private val radius = statusSize
    private val text: String? = status.icon?.takeIf { it.isNotEmpty() }
    private val textPaint: Paint? = text?.let { createTextPaint() }
    private val backgroundPaint: Paint?
    private val icon: Drawable?

    init {
        val iconRes = if (text == null) iconRes(status.status) else null
        backgroundPaint = iconRes?.let { createBackgroundPaint(context) }
        icon = iconRes?.let { loadIcon(context, it) }
    }

    @DrawableRes
    private fun iconRes(type: StatusType): Int? = when (type) {
        StatusType.DND -> R.drawable.ic_user_status_dnd
        StatusType.BUSY -> R.drawable.ic_user_status_busy
        StatusType.ONLINE -> R.drawable.ic_user_status_online
        StatusType.AWAY -> R.drawable.ic_user_status_away
        else -> null
    }

    private fun createTextPaint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = TEXT_SIZE_FACTOR * radius
    }

    private fun createBackgroundPaint(context: Context) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = context.getColor(R.color.bg_default)
    }

    private fun loadIcon(context: Context, @DrawableRes iconRes: Int): Drawable? {
        val diameter = (2 * radius).toInt()

        return ResourcesCompat.getDrawable(context.resources, iconRes, null)?.apply {
            setBounds(0, 0, diameter, diameter)
        }
    }

    override fun draw(canvas: Canvas) {
        backgroundPaint?.let { canvas.drawCircle(radius, radius, radius, it) }

        if (text != null && textPaint != null) {
            val baseline = radius - (textPaint.descent() + textPaint.ascent()) / 2
            canvas.drawText(text, radius, baseline, textPaint)
        }

        icon?.draw(canvas)
    }

    override fun setAlpha(alpha: Int) {
        textPaint?.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        textPaint?.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
