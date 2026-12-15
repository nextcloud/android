/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.ui.whatsnew

import android.content.Context
import android.graphics.drawable.TransitionDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.res.ResourcesCompat
import com.nextcloud.android.common.ui.theme.utils.ColorRole
import com.owncloud.android.MainApp
import com.owncloud.android.R
import com.owncloud.android.utils.theme.ViewThemeUtils
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

class ProgressIndicator @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    companion object {
        private const val NO_STEP = -1
        private const val FIRST_STEP = 1
        private val TRANSITION_DURATION = 500.milliseconds
    }

    @Inject
    lateinit var viewThemeUtilsFactory: ViewThemeUtils.Factory

    private val viewThemeUtils: ViewThemeUtils
    private val dotsContainer = LinearLayout(context).apply { gravity = Gravity.CENTER }
    private var numberOfSteps = NO_STEP
    private var currentStep = NO_STEP

    init {
        MainApp.getAppComponent().inject(this)
        viewThemeUtils = viewThemeUtilsFactory.withPrimaryAsBackground()

        addView(dotsContainer, LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    fun hasNextStep(): Boolean = currentStep in FIRST_STEP until numberOfSteps

    fun setNumberOfSteps(steps: Int) {
        numberOfSteps = steps
        currentStep = NO_STEP
        dotsContainer.removeAllViews()
        repeat(steps) { dotsContainer.addView(createDot()) }

        animateToStep(FIRST_STEP)
    }

    fun animateToStep(step: Int) {
        if (step !in FIRST_STEP..numberOfSteps) return
        if (step == currentStep) return

        if (currentStep != NO_STEP) {
            dotTransition(currentStep).resetTransition()
        }

        currentStep = step
        dotTransition(step).startTransition(TRANSITION_DURATION.inWholeMilliseconds.toInt())
    }

    private fun createDot() = ImageView(context).apply {
        setImageDrawable(ResourcesCompat.getDrawable(context.resources, R.drawable.whats_new_progress_transition, null))
        viewThemeUtils.platform.colorImageView(this, ColorRole.ON_PRIMARY)
    }

    private fun dotTransition(step: Int): TransitionDrawable =
        (dotsContainer.getChildAt(step - 1) as ImageView).drawable as TransitionDrawable
}
