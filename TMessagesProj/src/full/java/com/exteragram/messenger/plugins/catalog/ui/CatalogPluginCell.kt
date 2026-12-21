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
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import com.exteragram.messenger.plugins.Plugin
import com.exteragram.messenger.plugins.catalog.CatalogPlugin
import com.exteragram.messenger.utils.text.LocaleUtils
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.R
import org.telegram.messenger.utils.ViewOutlineProviderImpl
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BackupImageView
import org.telegram.ui.Components.CubicBezierInterpolator
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.LinkSpanDrawable
import org.telegram.ui.Components.RadialProgressView
import org.telegram.ui.Components.RecyclerListView
import org.telegram.ui.Components.ScaleStateListAnimator
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.Components.UniversalRecyclerView
import org.telegram.ui.MirrlyUiKit
import kotlin.math.max

interface CatalogPluginCellDelegate {
    fun onToggleExpand(plugin: CatalogPlugin)
    fun onToggleDescription(plugin: CatalogPlugin)
    fun onInstallOrUpdate(plugin: CatalogPlugin)
    fun onOpenDetails(plugin: CatalogPlugin)
    fun onOpenSettings(plugin: Plugin)
    fun onOpenSource(plugin: CatalogPlugin)
    fun onLongPress(plugin: CatalogPlugin, anchorView: View)
    fun onDelete(plugin: Plugin)
}

@SuppressLint("ViewConstructor")
class CatalogPluginCell(
    context: Context,
    private val currentAccount: Int,
    private val resourcesProvider: Theme.ResourcesProvider?,
) : LinearLayout(context), Theme.Colorable {

    private var iconRadius = 0
    private var currentState = STATE_GET
    private var currentIsNew = false
    private var currentHasSettings = false
    private var currentIsGit = false
    private var cardExpanded = false
    private var descExpanded = false
    private var boundEntryId: Int? = null
    private var currentPlugin: CatalogPlugin? = null
    private var currentInstalled: Plugin? = null
    private var delegate: CatalogPluginCellDelegate? = null

    private val headerRow: LinearLayout
    private val iconBox: FrameLayout
    private val iconView: BackupImageView
    private val placeholderView: ImageView
    private val titleColumn: LinearLayout
    private val titleRow: LinearLayout
    private val titleView: TextView
    private val newBadge: TextView
    private val updateBadge: TextView
    private val subtitleView: TextView
    private val headerActionBox: FrameLayout
    private val headerActionBtn: ImageView
    private val progressView: RadialProgressView
    private val chevronView: ImageView

    private val detailsContainer: LinearLayout
    private val detailsDivider: View
    private val authorMetaView: LinksTextView
    private val descriptionView: LinksTextView
    private val descToggleView: TextView
    private val tagsView: CatalogCategoryTagsView
    private val requirementsView: TextView
    private val bottomActionsRow: LinearLayout
    private val primaryPillBtn: TextView
    private val sourceBtn: ImageView
    private val settingsBtn: ImageView
    private val deleteBtn: ImageView

    init {
        orientation = VERTICAL
        layoutParams = RecyclerView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )

        val isRtl = LocaleController.isRTL

        headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64f)
            setPadding(dp(HEADER_PADDING_H), dp(11f), dp(HEADER_PADDING_H), dp(11f))
            background = Theme.createSelectorDrawable(
                Theme.getColor(Theme.key_listSelector, resourcesProvider),
                Theme.RIPPLE_MASK_ALL
            )
            setOnClickListener {
                val p = currentPlugin ?: return@setOnClickListener
                delegate?.onToggleExpand(p)
            }
            setOnLongClickListener { v ->
                val p = currentPlugin ?: return@setOnLongClickListener false
                delegate?.onLongPress(p, v)
                true
            }
        }

        iconBox = FrameLayout(context)
        iconView = BackupImageView(context).apply {
            clipToOutline = true
            imageReceiver.setAutoRepeat(1)
        }
        placeholderView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(R.drawable.mirrly_plugin_placeholder)
            val pad = dp(8f)
            setPadding(pad, pad, pad, pad)
        }
        iconBox.addView(placeholderView, LayoutHelper.createFrame(ICON_SIZE.toInt(), ICON_SIZE))
        iconBox.addView(iconView, LayoutHelper.createFrame(ICON_SIZE.toInt(), ICON_SIZE))

        titleColumn = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleView = object : TextView(context) {
            private val edgeFader = MirrlyUiKit.FadingEdgeHelper()
            override fun onDraw(canvas: Canvas) {
                if (!MirrlyUiKit.isTextLineOverflowing(this)) {
                    super.onDraw(canvas)
                    return
                }
                val save = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
                super.onDraw(canvas)
                edgeFader.drawHorizontalEdges(
                    canvas, 0f, 0f, width.toFloat(), height.toFloat(),
                    dp(22f).toFloat(), if (isRtl) 1f else 0f,
                    dp(22f).toFloat(), if (isRtl) 0f else 1f
                )
                canvas.restoreToCount(save)
            }
        }.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f)
            typeface = AndroidUtilities.bold()
            isSingleLine = true
            maxLines = 1
            ellipsize = null
            includeFontPadding = false
            gravity = if (isRtl) Gravity.RIGHT else Gravity.LEFT
        }
        newBadge = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10.5f)
            typeface = AndroidUtilities.bold()
            isSingleLine = true
            gravity = Gravity.CENTER
            setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
            text = LocaleController.getString(R.string.PluginCatalogNew)
            visibility = GONE
        }
        updateBadge = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10.5f)
            typeface = AndroidUtilities.bold()
            isSingleLine = true
            gravity = Gravity.CENTER
            setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
            text = LocaleController.getString(R.string.MirrlyCatalogUpdateBadge)
            visibility = GONE
        }
        if (isRtl) {
            titleRow.addView(updateBadge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 5f, 0f))
            titleRow.addView(newBadge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 5f, 0f))
            titleRow.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        } else {
            titleRow.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
            titleRow.addView(newBadge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 6f, 0f, 0f, 0f))
            titleRow.addView(updateBadge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 6f, 0f, 0f, 0f))
        }

        subtitleView = object : TextView(context) {
            private val edgeFader = MirrlyUiKit.FadingEdgeHelper()
            override fun onDraw(canvas: Canvas) {
                if (!MirrlyUiKit.isTextLineOverflowing(this)) {
                    super.onDraw(canvas)
                    return
                }
                val save = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
                super.onDraw(canvas)
                edgeFader.drawHorizontalEdges(
                    canvas, 0f, 0f, width.toFloat(), height.toFloat(),
                    dp(24f).toFloat(), if (isRtl) 1f else 0f,
                    dp(24f).toFloat(), if (isRtl) 0f else 1f
                )
                canvas.restoreToCount(save)
            }
        }.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f)
            isSingleLine = true
            maxLines = 1
            ellipsize = null
            includeFontPadding = false
            gravity = if (isRtl) Gravity.RIGHT else Gravity.LEFT
        }
        titleColumn.addView(titleRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        titleColumn.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 2f, 0f, 0f))

        headerActionBox = FrameLayout(context)
        headerActionBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(7f), dp(7f), dp(7f), dp(7f))
            ScaleStateListAnimator.apply(this, 0.08f, 1.35f)
            setOnClickListener {
                val p = currentPlugin ?: return@setOnClickListener
                when (currentState) {
                    STATE_INSTALLED -> {
                        val installed = currentInstalled
                        if (installed != null && currentHasSettings) {
                            delegate?.onOpenSettings(installed)
                        } else {
                            delegate?.onOpenDetails(p)
                        }
                    }
                    else -> delegate?.onInstallOrUpdate(p)
                }
            }
        }
        progressView = RadialProgressView(context, resourcesProvider).apply {
            setSize(dp(18f))
            visibility = GONE
        }
        headerActionBox.addView(headerActionBtn, LayoutHelper.createFrame(32, 32, Gravity.CENTER))
        headerActionBox.addView(progressView, LayoutHelper.createFrame(24, 24, Gravity.CENTER))

        chevronView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(R.drawable.mirrly_chevron_down)
            alpha = 0.7f
        }

        if (isRtl) {
            headerRow.addView(chevronView, LayoutHelper.createLinear(18, 18, Gravity.CENTER_VERTICAL, 0, 0, 8, 0))
            headerRow.addView(headerActionBox, LayoutHelper.createLinear(34, 34, Gravity.CENTER_VERTICAL, 0, 0, 10, 0))
            headerRow.addView(titleColumn, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 12, 0))
            headerRow.addView(iconBox, LayoutHelper.createLinear(ICON_SIZE.toInt(), ICON_SIZE.toInt(), Gravity.CENTER_VERTICAL))
        } else {
            headerRow.addView(iconBox, LayoutHelper.createLinear(ICON_SIZE.toInt(), ICON_SIZE.toInt(), Gravity.CENTER_VERTICAL))
            headerRow.addView(titleColumn, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 12, 0, 10, 0))
            headerRow.addView(headerActionBox, LayoutHelper.createLinear(34, 34, Gravity.CENTER_VERTICAL, 0, 0, 8, 0))
            headerRow.addView(chevronView, LayoutHelper.createLinear(18, 18, Gravity.CENTER_VERTICAL))
        }
        addView(headerRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        detailsContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(HEADER_PADDING_H), 0, dp(HEADER_PADDING_H), dp(12f))
            visibility = GONE
        }

        detailsDivider = View(context)
        detailsContainer.addView(detailsDivider, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1, 0f, 0f, 0f, 10f))

        authorMetaView = object : LinksTextView(context) {
            private val edgeFader = MirrlyUiKit.FadingEdgeHelper()
            override fun onDraw(canvas: Canvas) {
                if (!MirrlyUiKit.isTextLineOverflowing(this)) {
                    super.onDraw(canvas)
                    return
                }
                val save = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
                super.onDraw(canvas)
                edgeFader.drawHorizontalEdges(
                    canvas, 0f, 0f, width.toFloat(), height.toFloat(),
                    dp(24f).toFloat(), if (isRtl) 1f else 0f,
                    dp(24f).toFloat(), if (isRtl) 0f else 1f
                )
                canvas.restoreToCount(save)
            }
        }.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f)
            typeface = AndroidUtilities.regular()
            includeFontPadding = false
            isSingleLine = true
            ellipsize = null
            gravity = if (isRtl) Gravity.RIGHT else Gravity.LEFT
        }
        detailsContainer.addView(authorMetaView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 6f))

        descriptionView = object : LinksTextView(context) {
            private val edgeFader = MirrlyUiKit.FadingEdgeHelper()
            override fun onDraw(canvas: Canvas) {
                val overflowing = !descExpanded && isDescriptionOverflowing()
                if (!overflowing || width <= 0 || height <= 0) {
                    super.onDraw(canvas)
                    return
                }
                val save = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
                super.onDraw(canvas)
                edgeFader.drawBottomEdge(
                    canvas, 0f, 0f, width.toFloat(), height.toFloat(),
                    dp(16f).toFloat(), 0x22
                )
                canvas.restoreToCount(save)
            }
        }.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f)
            typeface = AndroidUtilities.regular()
            setLineSpacing(dp(3f).toFloat(), 1f)
            includeFontPadding = false
            maxLines = COLLAPSED_DESC_LINES
            ellipsize = null
            setPadding(0, 0, 0, dp(2f))
            gravity = if (isRtl) Gravity.RIGHT else Gravity.LEFT
        }
        detailsContainer.addView(descriptionView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        descToggleView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            typeface = AndroidUtilities.bold()
            setPadding(0, dp(5f), 0, dp(2f))
            gravity = if (isRtl) Gravity.RIGHT else Gravity.LEFT
            ScaleStateListAnimator.apply(this, 0.04f, 1.3f)
            visibility = GONE
            setOnClickListener {
                val p = currentPlugin ?: return@setOnClickListener
                delegate?.onToggleDescription(p)
            }
        }
        detailsContainer.addView(descToggleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, if (isRtl) Gravity.RIGHT else Gravity.LEFT))

        tagsView = CatalogCategoryTagsView(context, resourcesProvider).apply {
            visibility = GONE
        }
        detailsContainer.addView(tagsView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, CatalogCategoryTagsView.HEIGHT.toInt(), 0f, 9f, 0f, 0f))

        requirementsView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            gravity = if (isRtl) Gravity.RIGHT else Gravity.LEFT
            visibility = GONE
        }
        detailsContainer.addView(requirementsView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 8f, 0f, 0f))

        bottomActionsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        primaryPillBtn = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            typeface = AndroidUtilities.bold()
            isSingleLine = true
            gravity = Gravity.CENTER
            setPadding(dp(14f), 0, dp(14f), 0)
            ScaleStateListAnimator.apply(this, 0.04f, 1.3f)
            setOnClickListener {
                val p = currentPlugin ?: return@setOnClickListener
                if (currentState == STATE_INSTALLED) {
                    delegate?.onOpenDetails(p)
                } else {
                    delegate?.onInstallOrUpdate(p)
                }
            }
        }
        sourceBtn = createRoundActionBtn(context, R.drawable.msg_message, false) {
            currentPlugin?.let { delegate?.onOpenSource(it) }
        }
        settingsBtn = createRoundActionBtn(context, R.drawable.msg_settings, false) {
            currentInstalled?.let { delegate?.onOpenSettings(it) }
        }.apply {
            contentDescription = LocaleController.getString(R.string.MirrlyPluginsActionSettings)
            visibility = GONE
        }
        deleteBtn = createRoundActionBtn(context, R.drawable.msg_delete, true) {
            currentInstalled?.let { delegate?.onDelete(it) }
        }.apply {
            contentDescription = LocaleController.getString(R.string.MirrlyPluginsActionDelete)
            visibility = GONE
        }

        val spacer = View(context)
        if (isRtl) {
            bottomActionsRow.addView(deleteBtn, LayoutHelper.createLinear(34, 34, 0f, 0f, 6f, 0f))
            bottomActionsRow.addView(settingsBtn, LayoutHelper.createLinear(34, 34, 0f, 0f, 6f, 0f))
            bottomActionsRow.addView(sourceBtn, LayoutHelper.createLinear(34, 34, 0f, 0f, 6f, 0f))
            bottomActionsRow.addView(spacer, LayoutHelper.createLinear(0, 1, 1f))
            bottomActionsRow.addView(primaryPillBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 34))
        } else {
            bottomActionsRow.addView(primaryPillBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 34))
            bottomActionsRow.addView(spacer, LayoutHelper.createLinear(0, 1, 1f))
            bottomActionsRow.addView(sourceBtn, LayoutHelper.createLinear(34, 34, 6f, 0f, 0f, 0f))
            bottomActionsRow.addView(settingsBtn, LayoutHelper.createLinear(34, 34, 6f, 0f, 0f, 0f))
            bottomActionsRow.addView(deleteBtn, LayoutHelper.createLinear(34, 34, 6f, 0f, 0f, 0f))
        }
        detailsContainer.addView(bottomActionsRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 11f, 0f, 0f))
        addView(detailsContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        updateIconRadius()
        updateColors()
    }

    private fun createRoundActionBtn(
        context: Context,
        @DrawableRes iconRes: Int,
        @Suppress("UNUSED_PARAMETER") isRed: Boolean,
        onClick: () -> Unit,
    ): ImageView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(7f), dp(7f), dp(7f), dp(7f))
        setImageResource(iconRes)
        ScaleStateListAnimator.apply(this, 0.08f, 1.35f)
        setOnClickListener { onClick() }
    }

    fun bind(
        plugin: CatalogPlugin,
        model: CatalogPluginUiModel,
        cellDelegate: CatalogPluginCellDelegate?,
    ) {
        val animated = boundEntryId == plugin.entryId
        boundEntryId = plugin.entryId
        currentPlugin = plugin
        currentInstalled = model.installedPlugin
        delegate = cellDelegate
        currentState = model.state
        currentIsNew = model.isNew
        currentHasSettings = model.hasSettings
        currentIsGit = model.isGit
        cardExpanded = model.cardExpanded
        descExpanded = model.descExpanded

        updateIconRadius()
        val metadata = plugin.metadata?.takeIf { it.error == null }
        val icon = metadata?.icon?.takeIf { ICON_PATTERN.matches(it) }
        if (icon != null) {
            loadIcon(icon)
        } else {
            showPlaceholder()
        }

        titleView.text = metadata?.name ?: plugin.fileName.substringBeforeLast('.')
        newBadge.visibility = if (model.isNew) VISIBLE else GONE
        updateBadge.visibility = if (model.state == STATE_UPDATE) VISIBLE else GONE

        val rawAuthor = metadata?.author?.takeIf { it.isNotBlank() }
        val authorText = rawAuthor ?: LocaleController.getString(R.string.PluginNoAuthor)
        subtitleView.text = when {
            model.state == STATE_UPDATE && !model.versionLabel.isNullOrEmpty() -> {
                "$authorText • ${model.versionLabel}"
            }
            metadata != null && !metadata.version.isNullOrBlank() -> {
                LocaleController.formatString(R.string.MirrlyPluginsAuthorVersion, metadata.version, authorText)
            }
            metadata != null -> authorText
            plugin.isFailed -> "${LocaleController.getString(R.string.PluginCatalogInfoFailed)} • ${AndroidUtilities.formatFileSize(plugin.size)}"
            !model.detailsAvailable -> "${LocaleController.getString(R.string.PluginCatalogInfoUnavailable)} • ${AndroidUtilities.formatFileSize(plugin.size)}"
            else -> "${LocaleController.getString(R.string.PluginCatalogInfoLoading)} • ${AndroidUtilities.formatFileSize(plugin.size)}"
        }

        val targetRotation = if (cardExpanded) 180f else 0f
        if (animated) {
            chevronView.animate()
                .rotation(targetRotation)
                .setDuration(260L)
                .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                .start()
        } else {
            chevronView.animate().cancel()
            chevronView.rotation = targetRotation
        }

        if (model.loading) {
            progressView.visibility = VISIBLE
            headerActionBtn.visibility = GONE
        } else {
            progressView.visibility = GONE
            headerActionBtn.visibility = VISIBLE
            val actionIcon = when {
                model.state == STATE_UPDATE -> R.drawable.mirrly_about_autoupdate
                model.state == STATE_INSTALLED && model.hasSettings -> R.drawable.msg_settings
                model.state == STATE_INSTALLED -> R.drawable.mini_checklist_done_outline
                else -> R.drawable.mirrly_plugin_download
            }
            headerActionBtn.setImageResource(actionIcon)
        }

        val wasExpanded = detailsContainer.visibility == VISIBLE
        detailsContainer.visibility = if (cardExpanded) VISIBLE else GONE
        if (animated && cardExpanded && !wasExpanded) {
            detailsContainer.animate().cancel()
            detailsContainer.alpha = 0f
            detailsContainer.translationY = -dp(6f).toFloat()
            detailsContainer.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(220L)
                .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                .start()
        } else if (!cardExpanded || !wasExpanded) {
            detailsContainer.animate().cancel()
            detailsContainer.alpha = 1f
            detailsContainer.translationY = 0f
        }
        if (cardExpanded) {
            val sizeStr = AndroidUtilities.formatFileSize(plugin.size)
            val metaText = if (rawAuthor != null) {
                LocaleUtils.formatWithUsernames("$rawAuthor • $sizeStr")
            } else {
                sizeStr
            }
            authorMetaView.text = metaText

            descriptionView.text = when {
                metadata != null -> LocaleUtils.fullyFormatText(
                    metadata.description?.take(MAX_DESCRIPTION_LENGTH)?.dropLastWhile { it.isHighSurrogate() }
                        ?: LocaleController.getString(R.string.PluginNoDescription)
                )
                plugin.isFailed -> LocaleController.getString(R.string.PluginCatalogInfoFailed)
                !model.detailsAvailable -> LocaleController.getString(R.string.PluginCatalogInfoUnavailable)
                else -> LocaleController.getString(R.string.PluginCatalogInfoLoading)
            }
            descriptionView.maxLines = if (descExpanded) Int.MAX_VALUE else COLLAPSED_DESC_LINES
            descriptionView.ellipsize = null
            descriptionView.invalidate()
            descToggleView.text = LocaleController.getString(
                if (descExpanded) R.string.MirrlyPluginsCollapseDesc else R.string.MirrlyPluginsExpandDesc
            )
            descToggleView.visibility = if (descExpanded) VISIBLE else GONE
            val capturedId = plugin.entryId
            descriptionView.post {
                if (boundEntryId == capturedId && cardExpanded) {
                    syncDescriptionToggle()
                }
            }

            val categories = plugin.categories
            tagsView.setCategories(categories)
            tagsView.visibility = if (categories.isEmpty()) GONE else VISIBLE

            val reqText = metadata?.requirements?.trim().orEmpty()
            if (reqText.isNotEmpty()) {
                requirementsView.text = "${LocaleController.getString(R.string.PluginRequirements)}: $reqText"
                requirementsView.visibility = VISIBLE
            } else {
                requirementsView.visibility = GONE
            }

            primaryPillBtn.text = when (model.state) {
                STATE_UPDATE -> LocaleController.getString(R.string.UpdatePlugin)
                STATE_INSTALLED -> LocaleController.getString(R.string.MirrlyCatalogDetailsAction)
                else -> LocaleController.getString(R.string.InstallPlugin)
            }
            sourceBtn.setImageResource(if (model.isGit) R.drawable.msg_openin else R.drawable.msg_message)
            sourceBtn.contentDescription = LocaleController.getString(
                if (model.isGit) R.string.PluginCatalogOpenRepository else R.string.ViewInChat
            )
            settingsBtn.visibility = if (model.installedPlugin != null && model.hasSettings) VISIBLE else GONE
            deleteBtn.visibility = if (model.installedPlugin != null) VISIBLE else GONE
        }

        updateColors()
        requestLayout()
    }

    private fun isDescriptionOverflowing(): Boolean {
        val layout = descriptionView.layout ?: return false
        val lines = layout.lineCount
        return lines > COLLAPSED_DESC_LINES || (lines > 0 && layout.getEllipsisCount(lines - 1) > 0)
    }

    private fun syncDescriptionToggle() {
        val truncated = descExpanded || isDescriptionOverflowing()
        descToggleView.visibility = if (truncated) VISIBLE else GONE
    }

    override fun updateColors() {
        val blackText = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider)
        val grayText = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider)
        val grayIcon = Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon, resourcesProvider)
        val linkText = Theme.getColor(Theme.key_windowBackgroundWhiteLinkText, resourcesProvider)
        val accent = Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider)
        val blueText = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider)
        val btnText = Theme.getColor(Theme.key_featuredStickers_buttonText, resourcesProvider)
        val green = Theme.getColor(Theme.key_avatar_nameInMessageGreen, resourcesProvider)
        val red = Theme.getColor(Theme.key_text_RedRegular, resourcesProvider)

        titleView.setTextColor(blackText)
        subtitleView.setTextColor(if (currentState == STATE_UPDATE) blueText else grayText)

        newBadge.setTextColor(btnText)
        newBadge.background = Theme.createRoundRectDrawable(dp(7f), accent)

        updateBadge.setTextColor(accent)
        updateBadge.background = MirrlyUiKit.createTintedSurfaceDrawable(
            7,
            ColorUtils.setAlphaComponent(accent, 0x22),
            ColorUtils.setAlphaComponent(accent, 0x52),
            resourcesProvider,
            false
        )

        placeholderView.colorFilter = PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN)
        placeholderView.background = MirrlyUiKit.createTintedSurfaceDrawable(
            11,
            ColorUtils.setAlphaComponent(accent, 0x20),
            ColorUtils.setAlphaComponent(accent, 0x42),
            resourcesProvider,
            false
        )

        chevronView.colorFilter = PorterDuffColorFilter(grayIcon, PorterDuff.Mode.SRC_IN)
        progressView.setProgressColor(accent)

        when {
            currentState == STATE_INSTALLED && currentHasSettings -> {
                headerActionBtn.colorFilter = PorterDuffColorFilter(grayIcon, PorterDuff.Mode.SRC_IN)
                headerActionBtn.background = Theme.createSelectorDrawable(
                    Theme.getColor(Theme.key_dialogButtonSelector, resourcesProvider),
                    1,
                    dp(16f)
                )
            }
            currentState == STATE_INSTALLED -> {
                headerActionBtn.colorFilter = PorterDuffColorFilter(green, PorterDuff.Mode.SRC_IN)
                headerActionBtn.background = Theme.createCircleDrawable(
                    dp(32f),
                    ColorUtils.setAlphaComponent(green, 0x1A)
                )
            }
            else -> {
                headerActionBtn.colorFilter = PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN)
                headerActionBtn.background = Theme.createCircleDrawable(
                    dp(32f),
                    ColorUtils.setAlphaComponent(accent, if (currentState == STATE_UPDATE) 0x26 else 0x1C)
                )
            }
        }

        detailsDivider.setBackgroundColor(Theme.multAlpha(Theme.getColor(Theme.key_divider, resourcesProvider), 0.7f))
        authorMetaView.setTextColor(grayText)
        authorMetaView.setLinkTextColor(linkText)
        descriptionView.setTextColor(blackText)
        descriptionView.setLinkTextColor(linkText)
        descToggleView.setTextColor(blueText)
        tagsView.updateColors()

        requirementsView.setTextColor(grayText)
        requirementsView.background = MirrlyUiKit.createTintedSurfaceDrawable(
            10,
            MirrlyUiKit.resolveTranslucentSurfaceColor(resourcesProvider),
            MirrlyUiKit.resolveSurfaceHairlineColor(resourcesProvider),
            resourcesProvider,
            false
        )

        val ctaHighlighted = currentState != STATE_INSTALLED
        val pillFg = if (ctaHighlighted) accent else blackText
        val pillFill = if (ctaHighlighted) {
            ColorUtils.setAlphaComponent(accent, 0x22)
        } else {
            MirrlyUiKit.resolveTranslucentSurfaceColor(resourcesProvider)
        }
        val pillBorder = if (ctaHighlighted) {
            ColorUtils.setAlphaComponent(accent, 0x58)
        } else {
            MirrlyUiKit.resolveSurfaceHairlineColor(resourcesProvider)
        }
        primaryPillBtn.setTextColor(pillFg)
        primaryPillBtn.background = MirrlyUiKit.createTintedSurfaceDrawable(12, pillFill, pillBorder, resourcesProvider, true)

        sourceBtn.colorFilter = PorterDuffColorFilter(grayIcon, PorterDuff.Mode.SRC_IN)
        sourceBtn.background = Theme.createSelectorDrawable(Theme.getColor(Theme.key_dialogButtonSelector, resourcesProvider), 1, dp(17f))
        settingsBtn.colorFilter = PorterDuffColorFilter(grayIcon, PorterDuff.Mode.SRC_IN)
        settingsBtn.background = Theme.createSelectorDrawable(Theme.getColor(Theme.key_dialogButtonSelector, resourcesProvider), 1, dp(17f))
        deleteBtn.colorFilter = PorterDuffColorFilter(red, PorterDuff.Mode.SRC_IN)
        deleteBtn.background = Theme.createSelectorDrawable(Theme.multAlpha(red, 0.14f), 1, dp(17f))
    }

    private fun updateIconRadius() {
        val radius = dp(11f)
        if (iconRadius == radius) {
            return
        }
        iconRadius = radius
        iconView.setRoundRadius(radius)
        iconView.outlineProvider = ViewOutlineProviderImpl.boundsWithRoundRect(radius.toFloat())
        iconView.invalidateOutline()
    }

    private fun loadIcon(icon: String) {
        iconView.visibility = VISIBLE
        placeholderView.visibility = GONE
        val separator = icon.lastIndexOf('/')
        val setName = icon.substring(0, separator)
        val index = icon.substring(separator + 1).toInt()
        val mediaDataController = MediaDataController.getInstance(currentAccount)
        mediaDataController.setPlaceholderImageByIndex(iconView, setName, index, "100_100", resourcesProvider)
        val tag = iconView.tag
        val inputStickerSet = TLRPC.TL_inputStickerSetShortName().apply { short_name = setName }
        mediaDataController.getStickerSet(inputStickerSet, 0, false) { set ->
            if (iconView.tag == tag && set?.documents?.getOrNull(index) == null) {
                showPlaceholder()
            }
        }
    }

    private fun showPlaceholder() {
        iconView.tag = null
        iconView.setImageDrawable(null)
        iconView.visibility = GONE
        placeholderView.visibility = VISIBLE
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
            heightMeasureSpec,
        )
    }

    private open inner class LinksTextView(context: Context) : LinkSpanDrawable.LinksTextView(context, resourcesProvider) {
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_DOWN && hit(event.x.toInt(), event.y.toInt()) != null) {
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            return super.onTouchEvent(event)
        }
    }

    data class CatalogPluginUiModel(
        val state: Int,
        val versionLabel: CharSequence?,
        val isNew: Boolean,
        val loading: Boolean,
        val detailsAvailable: Boolean,
        val cardExpanded: Boolean,
        val descExpanded: Boolean,
        val isGit: Boolean,
        val hasSettings: Boolean,
        val installedPlugin: Plugin?,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is CatalogPluginUiModel) return false
            return state == other.state &&
                TextUtils.equals(versionLabel, other.versionLabel) &&
                isNew == other.isNew &&
                loading == other.loading &&
                detailsAvailable == other.detailsAvailable &&
                cardExpanded == other.cardExpanded &&
                descExpanded == other.descExpanded &&
                isGit == other.isGit &&
                hasSettings == other.hasSettings &&
                installedPlugin?.getId() == other.installedPlugin?.getId() &&
                installedPlugin?.isEnabled() == other.installedPlugin?.isEnabled()
        }

        override fun hashCode(): Int {
            var res = state
            res = 31 * res + (versionLabel?.toString()?.hashCode() ?: 0)
            res = 31 * res + isNew.hashCode()
            res = 31 * res + loading.hashCode()
            res = 31 * res + detailsAvailable.hashCode()
            res = 31 * res + cardExpanded.hashCode()
            res = 31 * res + descExpanded.hashCode()
            res = 31 * res + isGit.hashCode()
            res = 31 * res + hasSettings.hashCode()
            res = 31 * res + (installedPlugin?.getId()?.hashCode() ?: 0)
            return res
        }
    }

    class Factory : UItem.UItemFactory<CatalogPluginCell>() {
        override fun createView(
            context: Context,
            listView: RecyclerListView,
            currentAccount: Int,
            classGuid: Int,
            resourcesProvider: Theme.ResourcesProvider?,
        ): CatalogPluginCell = CatalogPluginCell(context, currentAccount, resourcesProvider)

        override fun bindView(
            view: View,
            item: UItem,
            divider: Boolean,
            adapter: UniversalAdapter,
            listView: UniversalRecyclerView,
        ) {
            val plugin = item.`object` as? CatalogPlugin ?: return
            val model = item.object2 as? CatalogPluginUiModel ?: return
            (view as? CatalogPluginCell)?.bind(plugin, model, item.clickCallback as? CatalogPluginCellDelegateHolder)
        }

        override fun equals(a: UItem, b: UItem): Boolean = a.id == b.id && a.viewType == b.viewType

        override fun contentsEquals(a: UItem, b: UItem): Boolean {
            val pluginA = a.`object` as? CatalogPlugin ?: return false
            val pluginB = b.`object` as? CatalogPlugin ?: return false
            return pluginA.documentId == pluginB.documentId &&
                pluginA.metadata == pluginB.metadata &&
                pluginA.size == pluginB.size &&
                a.object2 == b.object2
        }

        override fun isClickable(): Boolean = false

        companion object {
            init {
                setup(Factory())
            }

            fun of(
                plugin: CatalogPlugin,
                model: CatalogPluginUiModel,
                delegate: CatalogPluginCellDelegate,
            ): UItem = UItem.ofFactory(Factory::class.java).apply {
                id = (plugin.repositoryId * 31L + plugin.entryId).hashCode()
                `object` = plugin
                object2 = model
                clickCallback = CatalogPluginCellDelegateHolder(delegate)
            }
        }
    }

    private class CatalogPluginCellDelegateHolder(
        private val delegate: CatalogPluginCellDelegate,
    ) : OnClickListener, CatalogPluginCellDelegate by delegate {
        override fun onClick(v: View?) {}
    }

    companion object {
        const val STATE_GET = 0
        const val STATE_UPDATE = 1
        const val STATE_INSTALLED = 2

        const val HEADER_PADDING_H = 14f
        const val ICON_SIZE = 38f
        private const val COLLAPSED_DESC_LINES = 3
        private const val MAX_DESCRIPTION_LENGTH = 2048
        private val ICON_PATTERN = Regex("^[a-zA-Z][a-zA-Z0-9_]*/\\d{1,9}$")
    }
}
