/*

 This is the source code of exteraGram for Android.

 We do not and cannot prevent the use of our code,
 but be respectful and credit the original author.

 Copyright @exteraGram, 2022-2026

 Licensed under the GNU GPL v. 3 or later, with the additional terms
 in ADDITIONAL_TERMS.md at the root of the repository.

*/

package com.exteragram.messenger.plugins.catalog.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.FlickerLoadingView
import org.telegram.ui.Components.RecyclerListView
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.Components.UniversalRecyclerView
import kotlin.math.min

@SuppressLint("ViewConstructor")
class CatalogPluginSkeletonCell(
    context: Context,
    private val resourcesProvider: Theme.ResourcesProvider?,
) : FlickerLoadingView(context, resourcesProvider), Theme.Colorable {
    private val rect = RectF()
    private var variant = 0

    init {
        layoutParams = RecyclerView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        setIsSingleCell(true)
    }

    fun set(variant: Int) {
        this.variant = variant
        invalidate()
    }

    override fun updateColors() {
        super.updateColors()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            MeasureSpec.getSize(widthMeasureSpec),
            dp(HEIGHT)
        )
    }

    override fun onDraw(canvas: Canvas) {
        updateColors()
        updateGradient()
        val paint = getPaint()
        val pad = CatalogPluginCell.HEADER_PADDING_H
        val iconSize = CatalogPluginCell.ICON_SIZE
        val textStart = pad + iconSize + 12f
        val actionReserve = 66f
        val maxTextEnd = measuredWidth - dp(pad + actionReserve).toFloat()

        drawRect(canvas, pad, 13f, pad + iconSize, 13f + iconSize, 11f, paint)
        val titleWidth = TITLE_WIDTHS[variant % TITLE_WIDTHS.size]
        drawRect(canvas, textStart, 17f, min(dp(textStart + titleWidth).toFloat(), maxTextEnd), 26f, 4.5f, paint)
        drawRect(canvas, textStart, 36f, min(dp(textStart + 138f).toFloat(), maxTextEnd), 44f, 4f, paint)

        val btnRight = measuredWidth - dp(pad + 22f).toFloat()
        val btnLeft = btnRight - dp(32f)
        drawAbsoluteRect(canvas, btnLeft, dp(16f).toFloat(), btnRight, dp(48f).toFloat(), dp(16f).toFloat(), paint)
        invalidate()
    }

    private fun drawRect(canvas: Canvas, left: Float, top: Float, rightPx: Float, bottom: Float, radius: Float, paint: android.graphics.Paint) {
        drawAbsoluteRect(canvas, dp(left).toFloat(), dp(top).toFloat(), rightPx, dp(bottom).toFloat(), dp(radius).toFloat(), paint)
    }

    private fun drawAbsoluteRect(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, radius: Float, paint: android.graphics.Paint) {
        rect.set(left, top, right, bottom)
        if (LocaleController.isRTL) {
            rect.set(measuredWidth - rect.right, rect.top, measuredWidth - rect.left, rect.bottom)
        }
        canvas.drawRoundRect(rect, radius, radius, paint)
    }

    class Factory : UItem.UItemFactory<CatalogPluginSkeletonCell>() {
        override fun createView(
            context: Context,
            listView: RecyclerListView,
            currentAccount: Int,
            classGuid: Int,
            resourcesProvider: Theme.ResourcesProvider?,
        ): CatalogPluginSkeletonCell = CatalogPluginSkeletonCell(context, resourcesProvider)

        override fun bindView(
            view: View,
            item: UItem,
            divider: Boolean,
            adapter: UniversalAdapter,
            listView: UniversalRecyclerView,
        ) {
            (view as? CatalogPluginSkeletonCell)?.set(item.intValue)
        }

        override fun equals(a: UItem, b: UItem): Boolean = a.id == b.id && a.viewType == b.viewType

        override fun contentsEquals(a: UItem, b: UItem): Boolean = a.intValue == b.intValue

        override fun isClickable(): Boolean = false

        companion object {
            init {
                setup(Factory())
            }

            fun of(id: Int, variant: Int): UItem = UItem.ofFactory(Factory::class.java).apply {
                this.id = id
                intValue = variant
            }
        }
    }

    companion object {
        private const val HEIGHT = 64f
        private val TITLE_WIDTHS = floatArrayOf(124f, 96f, 148f)
    }
}
