package com.exteragram.messenger.utils.ui

import android.graphics.drawable.GradientDrawable
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils

object UIUtil {
    @JvmStatic
    fun createBottomFade(@ColorInt color: Int): GradientDrawable =
        createFade(color, GradientDrawable.Orientation.TOP_BOTTOM)

    @JvmStatic
    fun createTopFade(@ColorInt color: Int): GradientDrawable =
        createFade(color, GradientDrawable.Orientation.BOTTOM_TOP)

    private fun createFade(
        @ColorInt color: Int,
        orientation: GradientDrawable.Orientation
    ): GradientDrawable = GradientDrawable(
        orientation,
        intArrayOf(
            ColorUtils.setAlphaComponent(color, 0),
            ColorUtils.setAlphaComponent(color, 60),
            color
        )
    )
}
