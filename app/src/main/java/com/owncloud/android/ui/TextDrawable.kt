/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2022 Álvaro Brey <alvaro@alvarobrey.com>
 * SPDX-FileCopyrightText: 2019-2021 Chris Narkiewicz <hello@ezaquarii.com>
 * SPDX-FileCopyrightText: 2015-2020 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2016-2018 Andy Scherzinger <info@andy-scherzinger.de>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import androidx.annotation.VisibleForTesting
import com.nextcloud.client.account.User
import com.nextcloud.client.account.UserAccountManager
import com.owncloud.android.utils.BitmapUtils
import java.util.Locale

class TextDrawable(private val text: String, color: BitmapUtils.Color, private val radius: Float) : Drawable() {

    companion object {
        private const val MAX_INITIALS = 2
        private val WHITESPACE = Regex("\\s+")

        @JvmStatic
        fun createAvatar(user: User, radiusInDp: Float): TextDrawable {
            val displayName = requireNotNull(UserAccountManager.getDisplayName(user))

            return createNamedAvatar(displayName, radiusInDp)
        }

        @JvmStatic
        fun createAvatarByUserId(userId: String?, radiusInDp: Float): TextDrawable =
            createNamedAvatar(requireNotNull(userId), radiusInDp)

        @JvmStatic
        fun createNamedAvatar(name: String, radiusInDp: Float): TextDrawable =
            TextDrawable(extractCharsFromDisplayName(name), BitmapUtils.usernameToColor(name), radiusInDp)

        @VisibleForTesting
        @JvmStatic
        fun extractCharsFromDisplayName(displayName: String): String {
            val trimmed = displayName.trim { it <= ' ' }
            if (trimmed.isEmpty()) return ""

            return trimmed
                .split(WHITESPACE)
                .take(MAX_INITIALS)
                .joinToString("") { it.substring(0, it.offsetByCodePoints(0, 1)).uppercase(Locale.getDefault()) }
        }
    }

    private val background = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        this.color = Color.argb(color.a, color.r, color.g, color.b)
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = Color.WHITE
        textSize = radius
        textAlign = Paint.Align.CENTER
    }

    init {
        val diameter = radius.toInt() * 2
        setBounds(0, 0, diameter, diameter)
    }

    override fun draw(canvas: Canvas) {
        canvas.drawCircle(radius, radius, radius, background)

        val baseline = radius - (textPaint.descent() + textPaint.ascent()) / 2
        canvas.drawText(text, radius, baseline, textPaint)
    }

    override fun setAlpha(alpha: Int) {
        textPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        textPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
