package com.exteragram.messenger.plugins.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import com.exteragram.messenger.plugins.PluginsUiLogic
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.RecyclerListView
import org.telegram.ui.Components.ScaleStateListAnimator
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.Components.UniversalRecyclerView
import org.telegram.ui.MirrlyUiKit

@SuppressLint("ViewConstructor")
class PluginSortBarCell(
    context: Context,
    private val resourcesProvider: Theme.ResourcesProvider?,
) : LinearLayout(context) {

    private val countView: TextView
    private val sortPill: LinearLayout
    private val sortIcon: ImageView
    private val sortText: TextView

    private var onQuickToggle: (() -> Unit)? = null
    private var onShowSortMenu: ((View) -> Unit)? = null

    init {
        layoutParams = RecyclerView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        tag = RecyclerListView.TAG_NOT_SECTION
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(18f), dp(6f), dp(14f), dp(6f))

        countView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f)
            typeface = AndroidUtilities.bold()
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider))
        }
        addView(
            countView,
            LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 0, 0, 8, 0),
        )

        sortPill = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(6f), dp(11f), dp(6f))
            ScaleStateListAnimator.apply(this, 0.04f, 1.4f)
            setOnClickListener {
                AndroidUtilities.vibrateCursor(this)
                onQuickToggle?.invoke()
            }
            setOnLongClickListener {
                AndroidUtilities.vibrateCursor(this)
                onShowSortMenu?.invoke(this)
                true
            }
        }
        sortIcon = ImageView(context).apply {
            setImageResource(R.drawable.mirrly_plugin_sort)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        sortPill.addView(
            sortIcon,
            LayoutHelper.createLinear(16, 16, Gravity.CENTER_VERTICAL, 0, 0, 6, 0),
        )
        sortText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f)
            typeface = AndroidUtilities.bold()
            setSingleLine(true)
        }
        sortPill.addView(sortText, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
        addView(sortPill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
    }

    fun bind(item: UItem) {
        val total = item.intValue
        val sortOrder = PluginsUiLogic.normalizeSortOrder(item.flags)
        val callbacks = item.`object` as? SortCallbacks
        onQuickToggle = callbacks?.onQuickToggle
        onShowSortMenu = callbacks?.onShowMenu

        countView.text = LocaleController.formatString(R.string.MirrlyPluginsSortHeader, total)
        val labelRes = when (sortOrder) {
            PluginsUiLogic.SORT_ENABLED_FIRST -> R.string.MirrlyPluginsSortEnabledFirst
            PluginsUiLogic.SORT_ISSUES_FIRST -> R.string.MirrlyPluginsSortIssuesFirst
            else -> R.string.MirrlyPluginsSortByName
        }
        sortText.text = LocaleController.getString(labelRes)

        val isEnabledSortActive = sortOrder == PluginsUiLogic.SORT_ENABLED_FIRST
        val accentColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider)
        val normalIconColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider)
        val fillColor = if (isEnabledSortActive) {
            ColorUtils.setAlphaComponent(accentColor, 0x24)
        } else {
            MirrlyUiKit.resolveTranslucentSurfaceColor(resourcesProvider)
        }
        val borderColor = if (isEnabledSortActive) {
            ColorUtils.setAlphaComponent(accentColor, 0x60)
        } else {
            MirrlyUiKit.resolveSurfaceHairlineColor(resourcesProvider)
        }
        val fgColor = if (isEnabledSortActive) accentColor else normalIconColor

        sortPill.background = MirrlyUiKit.createTintedSurfaceDrawable(14, fillColor, borderColor, resourcesProvider, true)
        sortIcon.colorFilter = PorterDuffColorFilter(fgColor, PorterDuff.Mode.SRC_IN)
        sortText.setTextColor(fgColor)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
            heightMeasureSpec,
        )
    }

    data class SortCallbacks(
        val onQuickToggle: () -> Unit,
        val onShowMenu: (View) -> Unit,
    )

    class Factory : UItem.UItemFactory<PluginSortBarCell>() {
        override fun createView(
            context: Context,
            listView: RecyclerListView,
            currentAccount: Int,
            classGuid: Int,
            resourcesProvider: Theme.ResourcesProvider?,
        ): PluginSortBarCell = PluginSortBarCell(context, resourcesProvider)

        override fun bindView(
            view: View,
            item: UItem,
            divider: Boolean,
            adapter: UniversalAdapter,
            listView: UniversalRecyclerView,
        ) {
            (view as? PluginSortBarCell)?.bind(item)
        }

        override fun equals(a: UItem, b: UItem): Boolean = a.id == b.id

        override fun contentsEquals(a: UItem, b: UItem): Boolean =
            a.id == b.id && a.intValue == b.intValue && a.flags == b.flags

        override fun isClickable(): Boolean = false

        override fun isShadow(): Boolean = true

        companion object {
            init {
                setup(Factory())
            }

            fun of(
                id: Int,
                totalCount: Int,
                sortOrder: Int,
                onQuickToggle: () -> Unit,
                onShowMenu: (View) -> Unit,
            ): UItem = UItem.ofFactory(Factory::class.java).apply {
                this.id = id
                this.intValue = totalCount
                this.flags = sortOrder
                this.`object` = SortCallbacks(onQuickToggle, onShowMenu)
                this.transparent = true
            }
        }
    }
}
