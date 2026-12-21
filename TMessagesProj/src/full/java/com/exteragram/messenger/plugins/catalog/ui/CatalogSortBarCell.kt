package com.exteragram.messenger.plugins.catalog.ui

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
class CatalogSortBarCell(
    context: Context,
    private val resourcesProvider: Theme.ResourcesProvider?,
) : LinearLayout(context), Theme.Colorable {

    private val countView: TextView
    private val sortPill: LinearLayout
    private val sortIcon: ImageView
    private val sortText: TextView

    private var onQuickToggle: (() -> Unit)? = null
    private var onShowSortMenu: ((View) -> Unit)? = null
    private var lastSortOrder = PluginsUiLogic.CATALOG_SORT_UPDATED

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
            gravity = if (LocaleController.isRTL) Gravity.RIGHT else Gravity.LEFT
        }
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
        sortText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f)
            typeface = AndroidUtilities.bold()
            setSingleLine(true)
        }
        if (LocaleController.isRTL) {
            sortPill.addView(sortText, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
            sortPill.addView(sortIcon, LayoutHelper.createLinear(16, 16, Gravity.CENTER_VERTICAL, 6, 0, 0, 0))
            addView(sortPill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
            addView(countView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 8, 0, 0, 0))
        } else {
            sortPill.addView(sortIcon, LayoutHelper.createLinear(16, 16, Gravity.CENTER_VERTICAL, 0, 0, 6, 0))
            sortPill.addView(sortText, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
            addView(countView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 0, 0, 8, 0))
            addView(sortPill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
        }
        updateColors()
    }

    fun bind(item: UItem) {
        val total = item.intValue
        val payload = item.`object` as? SortSpec
        val labelTitle = payload?.headerTitle ?: LocaleController.getString(R.string.PluginCatalogAllPlugins)
        val sortOrder = PluginsUiLogic.normalizeCatalogSortOrder(item.flags, payload?.isGit == true)
        lastSortOrder = sortOrder
        onQuickToggle = payload?.onQuickToggle
        onShowSortMenu = payload?.onShowMenu

        countView.text = LocaleController.formatString(R.string.MirrlyCatalogSortHeader, labelTitle, total)
        val labelRes = when (sortOrder) {
            PluginsUiLogic.CATALOG_SORT_POPULAR -> R.string.MirrlyCatalogShortPopular
            PluginsUiLogic.CATALOG_SORT_NEWEST -> R.string.MirrlyCatalogShortNewest
            PluginsUiLogic.CATALOG_SORT_NAME -> R.string.MirrlyCatalogShortName
            else -> R.string.MirrlyCatalogShortUpdated
        }
        sortText.text = LocaleController.getString(labelRes)
        updateColors()
    }

    override fun updateColors() {
        countView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider))
        val highlighted = lastSortOrder != PluginsUiLogic.CATALOG_SORT_UPDATED
        val accentColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider)
        val normalColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider)
        val fillColor = if (highlighted) {
            ColorUtils.setAlphaComponent(accentColor, 0x22)
        } else {
            MirrlyUiKit.resolveTranslucentSurfaceColor(resourcesProvider)
        }
        val borderColor = if (highlighted) {
            ColorUtils.setAlphaComponent(accentColor, 0x58)
        } else {
            MirrlyUiKit.resolveSurfaceHairlineColor(resourcesProvider)
        }
        val fgColor = if (highlighted) accentColor else normalColor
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

    data class SortSpec(
        val headerTitle: CharSequence,
        val isGit: Boolean,
        val onQuickToggle: () -> Unit,
        val onShowMenu: (View) -> Unit,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SortSpec) return false
            return isGit == other.isGit && headerTitle.toString() == other.headerTitle.toString()
        }

        override fun hashCode(): Int = 31 * headerTitle.toString().hashCode() + isGit.hashCode()
    }

    class Factory : UItem.UItemFactory<CatalogSortBarCell>() {
        override fun createView(
            context: Context,
            listView: RecyclerListView,
            currentAccount: Int,
            classGuid: Int,
            resourcesProvider: Theme.ResourcesProvider?,
        ): CatalogSortBarCell = CatalogSortBarCell(context, resourcesProvider)

        override fun bindView(
            view: View,
            item: UItem,
            divider: Boolean,
            adapter: UniversalAdapter,
            listView: UniversalRecyclerView,
        ) {
            (view as? CatalogSortBarCell)?.bind(item)
        }

        override fun equals(a: UItem, b: UItem): Boolean = a.id == b.id && a.viewType == b.viewType

        override fun contentsEquals(a: UItem, b: UItem): Boolean =
            a.id == b.id && a.intValue == b.intValue && a.flags == b.flags && a.`object` == b.`object`

        override fun isClickable(): Boolean = false

        override fun isShadow(): Boolean = true

        companion object {
            init {
                setup(Factory())
            }

            fun of(
                id: Int,
                headerTitle: CharSequence,
                totalCount: Int,
                sortOrder: Int,
                isGit: Boolean,
                onQuickToggle: () -> Unit,
                onShowMenu: (View) -> Unit,
            ): UItem = UItem.ofFactory(Factory::class.java).apply {
                this.id = id
                this.intValue = totalCount
                this.flags = sortOrder
                this.`object` = SortSpec(headerTitle, isGit, onQuickToggle, onShowMenu)
                this.transparent = true
            }
        }
    }
}
