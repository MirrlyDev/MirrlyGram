/*

 This is the source code of exteraGram for Android.

 We do not and cannot prevent the use of our code,
 but be respectful and credit the original author.

 Copyright @exteraGram, 2022-2026

 Licensed under the GNU GPL v. 3 or later, with the additional terms
 in ADDITIONAL_TERMS.md at the root of the repository.

*/

package com.exteragram.messenger.plugins.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.graphics.ColorUtils
import com.exteragram.messenger.plugins.Plugin
import com.exteragram.messenger.plugins.PluginsController
import com.exteragram.messenger.pluginsSafeMode
import com.exteragram.messenger.utils.AppUtils
import com.exteragram.messenger.utils.text.LocaleUtils
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.utils.ViewOutlineProviderImpl
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BackupImageView
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.CubicBezierInterpolator
import org.telegram.ui.Components.EffectsTextView
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.RecyclerListView
import org.telegram.ui.Components.ScaleStateListAnimator
import org.telegram.ui.Components.Switch
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.Components.UniversalRecyclerView
import org.telegram.ui.LaunchActivity
import org.telegram.ui.MirrlyUiKit

@SuppressLint("ViewConstructor")
class PluginCell(
    context: Context,
    private val resourcesProvider: Theme.ResourcesProvider? = null,
) : FrameLayout(context), NotificationCenter.NotificationCenterDelegate {

    private val contentLayout: LinearLayout
    private val headerRow: LinearLayout
    private val iconHolder: FrameLayout
    private val fallbackBg: FrameLayout
    private val fallbackIcon: ImageView
    private val imageView: BackupImageView
    private val pluginNameView: TextView
    private val pinBadge: ImageView
    private val subtitleView: TextView
    private val headerSettingsBtn: ImageView
    private val headerSafeModeBtn: ImageView
    private val checkBox: Switch
    private val chevronView: ImageView

    private val detailsContainer: LinearLayout
    private val safeModeRedirectRow: LinearLayout
    private val safeModeRedirectIcon: ImageView
    private val safeModeRedirectText: TextView
    private val authorLinkView: EffectsTextView
    private val descriptionView: EffectsTextView
    private val descToggleView: TextView
    private val requirementsLayout: PluginRequirementsView
    private val shareButton: ImageView
    private val openInButton: ImageView
    private val pinButton: ImageView
    private val settingsButton: ImageView
    private val deleteButton: ImageView

    private var plugin: Plugin? = null
    private var pluginCellDelegate: PluginCellDelegate? = null
    private var boundPluginId: String? = null
    private var isCardExpanded = false
    private var isDescExpanded = false

    init {
        isClickable = false
        clipChildren = false
        clipToPadding = false

        contentLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        addView(
            contentLayout,
            LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat(), Gravity.FILL, 14f, 10f, 12f, 10f),
        )

        headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44f)
            background = Theme.createRadSelectorDrawable(Theme.getColor(Theme.key_listSelector, resourcesProvider), 12, 12)
            setPadding(dp(2f), dp(2f), dp(2f), dp(2f))
            setOnClickListener {
                AndroidUtilities.vibrateCursor(this)
                pluginCellDelegate?.toggleCardExpanded()
            }
        }
        contentLayout.addView(
            headerRow,
            LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT),
        )

        iconHolder = FrameLayout(context)
        fallbackBg = FrameLayout(context)
        fallbackIcon = ImageView(context).apply {
            setImageResource(R.drawable.mirrly_plugin_placeholder)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        fallbackBg.addView(fallbackIcon, LayoutHelper.createFrame(20, 20, Gravity.CENTER))
        iconHolder.addView(fallbackBg, LayoutHelper.createFrame(38, 38, Gravity.CENTER))

        imageView = BackupImageView(context).apply {
            visibility = GONE
            outlineProvider = ViewOutlineProviderImpl.boundsWithRoundRect(dp(10f).toFloat())
            clipToOutline = true
            imageReceiver.setAutoRepeat(1)
        }
        iconHolder.addView(imageView, LayoutHelper.createFrame(38, 38, Gravity.CENTER))
        headerRow.addView(
            iconHolder,
            LayoutHelper.createLinear(38, 38, Gravity.CENTER_VERTICAL, 0, 0, 12, 0),
        )

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        pluginNameView = TextView(context).apply {
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f)
            isSingleLine = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            typeface = AndroidUtilities.bold()
        }
        titleRow.addView(
            pluginNameView,
            LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL),
        )
        pinBadge = ImageView(context).apply {
            setImageResource(R.drawable.msg_pin)
            scaleType = ImageView.ScaleType.FIT_CENTER
            colorFilter = PorterDuffColorFilter(
                Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider),
                PorterDuff.Mode.SRC_IN,
            )
            visibility = GONE
        }
        titleRow.addView(
            pinBadge,
            LayoutHelper.createLinear(13, 13, Gravity.CENTER_VERTICAL, 5, 0, 0, 0),
        )
        textCol.addView(titleRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        subtitleView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f)
            isSingleLine = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            typeface = AndroidUtilities.regular()
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider))
        }
        textCol.addView(
            subtitleView,
            LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 1f, 0f, 0f),
        )
        headerRow.addView(
            textCol,
            LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 0, 0, 8, 0),
        )

        val rightControls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerSettingsBtn = createCompactIconButton(context, R.drawable.msg_settings) {
            pluginCellDelegate?.openPluginSettings()
        }.apply {
            contentDescription = LocaleController.getString(R.string.MirrlyPluginsActionSettings)
            visibility = GONE
        }
        rightControls.addView(
            headerSettingsBtn,
            LayoutHelper.createLinear(32, 32, Gravity.CENTER_VERTICAL, 0, 0, 4, 0),
        )

        headerSafeModeBtn = createCompactIconButton(context, R.drawable.mirrly_plugin_safe_mode, isRed = true) {
            pluginCellDelegate?.openSafeModeSettings()
        }.apply {
            contentDescription = LocaleController.getString(R.string.MirrlyPluginsSafeModeBlockedShort)
            visibility = GONE
        }
        rightControls.addView(
            headerSafeModeBtn,
            LayoutHelper.createLinear(32, 32, Gravity.CENTER_VERTICAL, 0, 0, 4, 0),
        )

        checkBox = Switch(context).apply {
            setColors(
                Theme.key_switchTrack,
                Theme.key_switchTrackChecked,
                Theme.key_windowBackgroundWhite,
                Theme.key_windowBackgroundWhite,
            )
            isFocusable = false
        }
        rightControls.addView(
            checkBox,
            LayoutHelper.createLinear(37, 36, Gravity.CENTER_VERTICAL, 2, 0, 4, 0),
        )

        chevronView = ImageView(context).apply {
            setImageResource(R.drawable.mirrly_chevron_down)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
            colorFilter = PorterDuffColorFilter(
                Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon, resourcesProvider),
                PorterDuff.Mode.SRC_IN,
            )
        }
        rightControls.addView(chevronView, LayoutHelper.createLinear(26, 26, Gravity.CENTER_VERTICAL))
        headerRow.addView(
            rightControls,
            LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL),
        )

        detailsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = GONE
        }
        contentLayout.addView(
            detailsContainer,
            LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT),
        )

        val topDivider = View(context).apply {
            setBackgroundColor(Theme.getDividerColor(resourcesProvider))
        }
        detailsContainer.addView(
            topDivider,
            LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1f / AndroidUtilities.density, 0, 0, 8, 0, 8),
        )

        safeModeRedirectRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            ScaleStateListAnimator.apply(this, 0.03f, 1.3f)
            setOnClickListener {
                AndroidUtilities.vibrateCursor(this)
                pluginCellDelegate?.openSafeModeSettings()
            }
            visibility = GONE
        }
        safeModeRedirectIcon = ImageView(context).apply {
            setImageResource(R.drawable.mirrly_plugin_safe_mode)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        safeModeRedirectRow.addView(
            safeModeRedirectIcon,
            LayoutHelper.createLinear(18, 18, Gravity.CENTER_VERTICAL, 0, 0, 8, 0),
        )
        safeModeRedirectText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            typeface = AndroidUtilities.bold()
            text = LocaleController.getString(R.string.MirrlyPluginsSafeModeBlockedRow)
        }
        safeModeRedirectRow.addView(safeModeRedirectText, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        detailsContainer.addView(
            safeModeRedirectRow,
            LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 8f),
        )

        authorLinkView = EffectsTextView(context).apply {
            typeface = AndroidUtilities.regular()
            movementMethod = AndroidUtilities.LinkMovementMethodMy()
            setLinkTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteLinkText, resourcesProvider))
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            visibility = GONE
        }
        detailsContainer.addView(
            authorLinkView,
            LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 6f),
        )

        descriptionView = EffectsTextView(context).apply {
            typeface = AndroidUtilities.regular()
            movementMethod = AndroidUtilities.LinkMovementMethodMy()
            setLinkTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteLinkText, resourcesProvider))
            setLineSpacing(dp(2f).toFloat(), 1f)
            maxLines = COLLAPSED_DESC_LINES
            ellipsize = TextUtils.TruncateAt.END
        }
        detailsContainer.addView(
            descriptionView,
            LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT),
        )

        descToggleView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            typeface = AndroidUtilities.bold()
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider))
            setPadding(0, dp(5f), dp(12f), dp(2f))
            background = Theme.createRadSelectorDrawable(Theme.getColor(Theme.key_listSelector, resourcesProvider), 8, 8)
            visibility = GONE
            setOnClickListener {
                AndroidUtilities.vibrateCursor(this)
                pluginCellDelegate?.toggleDescriptionExpanded()
            }
        }
        detailsContainer.addView(
            descToggleView,
            LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0f, 2f, 0f, 0f),
        )

        requirementsLayout = PluginRequirementsView(context).apply {
            visibility = GONE
        }
        detailsContainer.addView(
            requirementsLayout,
            LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 8f, 0f, 0f),
        )

        val bottomDivider = View(context).apply {
            setBackgroundColor(Theme.getDividerColor(resourcesProvider))
        }
        detailsContainer.addView(
            bottomDivider,
            LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1f / AndroidUtilities.density, 0, 0, 10, 0, 6),
        )

        val actionsBar = FrameLayout(context)
        val leftActions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        shareButton = createButton(context, R.drawable.msg_share, false) {
            pluginCellDelegate?.sharePlugin()
        }.apply {
            contentDescription = LocaleController.getString(R.string.MirrlyPluginsActionShare)
        }
        leftActions.addView(shareButton, LayoutHelper.createLinear(36, 36, 0f, 0f, 6f, 0f))

        openInButton = createButton(context, R.drawable.msg_openin, false) {
            pluginCellDelegate?.openInExternalApp()
        }.apply {
            contentDescription = LocaleController.getString(R.string.MirrlyPluginsActionFile)
        }
        leftActions.addView(openInButton, LayoutHelper.createLinear(36, 36, 0f, 0f, 6f, 0f))

        pinButton = createButton(context, R.drawable.msg_pin, false) {
            pluginCellDelegate?.pinPlugin(this)
        }
        leftActions.addView(pinButton, LayoutHelper.createLinear(36, 36, 0f, 0f, 6f, 0f))

        settingsButton = createButton(context, R.drawable.msg_settings, false) {
            pluginCellDelegate?.openPluginSettings()
        }.apply {
            contentDescription = LocaleController.getString(R.string.MirrlyPluginsActionSettings)
            visibility = GONE
        }
        leftActions.addView(settingsButton, LayoutHelper.createLinear(36, 36, 0f, 0f, 6f, 0f))

        actionsBar.addView(
            leftActions,
            LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 36, Gravity.START or Gravity.CENTER_VERTICAL),
        )

        deleteButton = createButton(context, R.drawable.msg_delete, true) {
            pluginCellDelegate?.deletePlugin()
        }.apply {
            contentDescription = LocaleController.getString(R.string.MirrlyPluginsActionDelete)
        }
        actionsBar.addView(
            deleteButton,
            LayoutHelper.createFrame(36, 36, Gravity.END or Gravity.CENTER_VERTICAL),
        )

        detailsContainer.addView(
            actionsBar,
            LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 36),
        )
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
            heightMeasureSpec,
        )
    }

    fun bind(
        plugin: Plugin?,
        pluginCellDelegate: PluginCellDelegate?,
        cardExpanded: Boolean,
        descExpanded: Boolean,
    ) {
        if (plugin == null || pluginCellDelegate == null) return

        val samePlugin = boundPluginId == plugin.getId()
        boundPluginId = plugin.getId()
        this.pluginCellDelegate = pluginCellDelegate
        this.plugin = plugin
        this.isCardExpanded = cardExpanded
        this.isDescExpanded = descExpanded

        val pinned = PluginsController.isPluginPinned(plugin.getId())
        setPinned(pinned)
        openInButton.visibility = if (pluginCellDelegate.canOpenInExternalApp()) VISIBLE else GONE

        val showImage = plugin.getPack() != null && plugin.getIndex() >= 0
        if (showImage) {
            imageView.visibility = VISIBLE
            fallbackBg.visibility = GONE
            MediaDataController.getInstance(UserConfig.selectedAccount)
                .setPlaceholderImageByIndex(imageView, plugin.getPack(), plugin.getIndex(), "100_100")
        } else {
            imageView.visibility = GONE
            imageView.setImageDrawable(null)
            fallbackBg.visibility = VISIBLE
            updateFallbackBoxColors(plugin)
        }

        pluginNameView.text = plugin.getName()
        pluginNameView.alpha = if (plugin.isEnabled() || plugin.hasError() || plugin.isNotResponding()) 1f else 0.72f

        val safeMode = pluginsSafeMode
        when {
            plugin.isNotResponding() -> {
                subtitleView.text = LocaleController.getString(R.string.MirrlyPluginsHasErrorShort)
                subtitleView.setTextColor(Theme.getColor(Theme.key_text_RedRegular, resourcesProvider))
            }
            plugin.hasError() -> {
                subtitleView.text = LocaleController.getString(R.string.MirrlyPluginsHasErrorShort)
                subtitleView.setTextColor(Theme.getColor(Theme.key_text_RedRegular, resourcesProvider))
            }
            safeMode -> {
                subtitleView.text = LocaleController.getString(R.string.MirrlyPluginsSafeModeBlockedShort)
                subtitleView.setTextColor(Theme.getColor(Theme.key_text_RedRegular, resourcesProvider))
            }
            else -> {
                val ver = plugin.getVersion().orEmpty().ifEmpty { "1.0" }
                val auth = plugin.getAuthor().orEmpty().ifEmpty { LocaleController.getString(R.string.PluginNoAuthor) }
                subtitleView.text = LocaleController.formatString(R.string.MirrlyPluginsAuthorVersion, ver, auth)
                subtitleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider))
            }
        }

        val hasSettings = !safeMode && plugin.isEnabled() && PluginsController.getInstance().hasPluginSettings(plugin.getId())
        headerSettingsBtn.visibility = if (hasSettings) VISIBLE else GONE
        settingsButton.visibility = if (hasSettings) VISIBLE else GONE
        headerSafeModeBtn.visibility = if (safeMode && !plugin.hasError() && !plugin.isNotResponding()) VISIBLE else GONE

        val showSwitch = !safeMode && !plugin.hasError() && !plugin.isNotResponding()
        checkBox.visibility = if (showSwitch) VISIBLE else GONE
        checkBox.setChecked(plugin.isEnabled(), samePlugin)
        checkBox.setOnClickListener { pluginCellDelegate.togglePlugin(this) }

        val targetRotation = if (cardExpanded) 180f else 0f
        if (samePlugin) {
            chevronView.animate()
                .rotation(targetRotation)
                .setDuration(240)
                .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                .start()
        } else {
            chevronView.animate().cancel()
            chevronView.rotation = targetRotation
        }

        detailsContainer.visibility = if (cardExpanded) VISIBLE else GONE
        if (cardExpanded) {
            bindExpandedDetails(plugin, safeMode, descExpanded)
        }
        requestLayout()
    }

    private fun updateFallbackBoxColors(plugin: Plugin) {
        val accentKey = when {
            plugin.hasError() || plugin.isNotResponding() || pluginsSafeMode -> Theme.key_text_RedRegular
            plugin.isEnabled() -> Theme.key_windowBackgroundWhiteBlueText4
            else -> Theme.key_windowBackgroundWhiteGrayIcon
        }
        val color = Theme.getColor(accentKey, resourcesProvider)
        fallbackBg.background = Theme.createRoundRectDrawable(
            dp(11f),
            ColorUtils.setAlphaComponent(color, if (plugin.isEnabled()) 0x22 else 0x16),
        )
        fallbackIcon.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
    }

    private fun bindExpandedDetails(plugin: Plugin, safeMode: Boolean, descExpanded: Boolean) {
        if (safeMode) {
            val redColor = Theme.getColor(Theme.key_text_RedRegular, resourcesProvider)
            safeModeRedirectRow.background = MirrlyUiKit.createTintedSurfaceDrawable(
                12,
                ColorUtils.setAlphaComponent(redColor, 0x1A),
                ColorUtils.setAlphaComponent(redColor, 0x45),
                resourcesProvider,
                true,
            )
            safeModeRedirectIcon.colorFilter = PorterDuffColorFilter(redColor, PorterDuff.Mode.SRC_IN)
            safeModeRedirectText.setTextColor(redColor)
            safeModeRedirectRow.visibility = VISIBLE
        } else {
            safeModeRedirectRow.visibility = GONE
        }

        val rawAuthor = plugin.getAuthor().orEmpty()
        if (rawAuthor.contains("@") || rawAuthor.contains("http")) {
            authorLinkView.text = LocaleUtils.formatWithUsernames(rawAuthor)
            authorLinkView.visibility = VISIBLE
        } else {
            authorLinkView.visibility = GONE
        }

        when {
            plugin.isNotResponding() -> {
                descriptionView.text = LocaleController.getString(R.string.PluginIsNotResponding)
                descriptionView.setTextColor(Theme.getColor(Theme.key_text_RedRegular, resourcesProvider))
                descriptionView.typeface = AndroidUtilities.getTypeface(AndroidUtilities.TYPEFACE_ROBOTO_MONO)
                descriptionView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
                descriptionView.setOnClickListener(null)
            }
            plugin.hasError() -> {
                descriptionView.text = plugin.getError()?.localizedMessage ?: ""
                descriptionView.setTextColor(Theme.getColor(Theme.key_text_RedRegular, resourcesProvider))
                descriptionView.typeface = AndroidUtilities.getTypeface(AndroidUtilities.TYPEFACE_ROBOTO_MONO)
                descriptionView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
                descriptionView.setOnClickListener {
                    val errorMessage = AppUtils.stackTraceToString(plugin.getError())
                    if (AndroidUtilities.addToClipboard(errorMessage)) {
                        BulletinFactory.of(LaunchActivity.getSafeLastFragment())
                            .createCopyBulletin(LocaleController.getString(R.string.TextCopied))
                            .show()
                    }
                }
            }
            else -> {
                descriptionView.text = LocaleUtils.fullyFormatText(plugin.getDescription())
                descriptionView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider))
                descriptionView.typeface = AndroidUtilities.regular()
                descriptionView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
                descriptionView.setOnClickListener {
                    if (descriptionView.selectionStart == -1 && descriptionView.selectionEnd == -1) {
                        val l = descriptionView.layout
                        val trunc = l != null && (l.lineCount > COLLAPSED_DESC_LINES || (l.lineCount > 0 && l.getEllipsisCount(l.lineCount - 1) > 0))
                        if (isDescExpanded || trunc) {
                            pluginCellDelegate?.toggleDescriptionExpanded()
                        }
                    }
                }
            }
        }

        if (descExpanded) {
            descriptionView.maxLines = Int.MAX_VALUE
            descriptionView.ellipsize = null
            descToggleView.text = LocaleController.getString(R.string.MirrlyPluginsCollapseDesc)
            descToggleView.visibility = VISIBLE
        } else {
            descriptionView.maxLines = COLLAPSED_DESC_LINES
            descriptionView.ellipsize = TextUtils.TruncateAt.END
            descToggleView.text = LocaleController.getString(R.string.MirrlyPluginsExpandDesc)
            descToggleView.visibility = GONE
            descriptionView.post {
                if (this.plugin?.getId() != plugin.getId() || this.isDescExpanded || !this.isCardExpanded) return@post
                val layout = descriptionView.layout ?: return@post
                val lines = layout.lineCount
                val truncated = lines > COLLAPSED_DESC_LINES || (lines > 0 && layout.getEllipsisCount(lines - 1) > 0)
                descToggleView.visibility = if (truncated) VISIBLE else GONE
            }
        }

        val reqs = plugin.getRequirements()
        requirementsLayout.setRequirements(reqs)
        updateDeleteButton()
    }

    private fun updateDeleteButton() {
        val plugin = plugin ?: return
        val notResponding = plugin.isNotResponding()
        deleteButton.colorFilter = PorterDuffColorFilter(
            Theme.getColor(
                if (!notResponding) Theme.key_text_RedRegular else Theme.key_windowBackgroundWhiteGrayIcon,
                resourcesProvider,
            ),
            PorterDuff.Mode.SRC_IN,
        )
        deleteButton.background = Theme.createSelectorDrawable(
            if (!notResponding) {
                Theme.multAlpha(Theme.getColor(Theme.key_text_RedRegular, resourcesProvider), 0.12f)
            } else {
                Theme.getColor(Theme.key_dialogButtonSelector, resourcesProvider)
            },
            1,
            dp(18f),
        )
        deleteButton.setImageResource(if (!notResponding) R.drawable.msg_delete else R.drawable.ic_ab_other)
    }

    fun setChecked(checked: Boolean, animated: Boolean) {
        checkBox.setChecked(checked, animated)
        plugin?.let { updateFallbackBoxColors(it) }
        pluginNameView.alpha = if (checked || plugin?.hasError() == true || plugin?.isNotResponding() == true) 1f else 0.72f
    }

    fun setPinned(pinned: Boolean) {
        pinBadge.visibility = if (pinned) VISIBLE else GONE
        pinButton.setImageResource(if (pinned) R.drawable.msg_unpin else R.drawable.msg_pin)
        pinButton.contentDescription = LocaleController.getString(
            if (pinned) R.string.MirrlyPluginsActionUnpin else R.string.MirrlyPluginsActionPin,
        )
    }

    private fun createCompactIconButton(
        context: Context,
        @DrawableRes iconResId: Int,
        isRed: Boolean = false,
        onClickListener: OnClickListener,
    ): ImageView {
        return ImageView(context).apply {
            applyClickAnimation(this)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(5f), dp(5f), dp(5f), dp(5f))
            setImageResource(iconResId)
            val tintKey = if (isRed) Theme.key_text_RedRegular else Theme.key_windowBackgroundWhiteGrayIcon
            colorFilter = PorterDuffColorFilter(Theme.getColor(tintKey, resourcesProvider), PorterDuff.Mode.SRC_IN)
            background = Theme.createSelectorDrawable(
                if (isRed) Theme.multAlpha(Theme.getColor(tintKey, resourcesProvider), 0.12f)
                else Theme.getColor(Theme.key_dialogButtonSelector, resourcesProvider),
                1,
                dp(16f),
            )
            setOnClickListener(onClickListener)
        }
    }

    private fun createButton(
        context: Context,
        @DrawableRes iconResId: Int,
        isRed: Boolean,
        onClickListener: OnClickListener,
    ): ImageView {
        return ImageView(context).apply {
            applyClickAnimation(this)
            scaleType = ImageView.ScaleType.CENTER
            setImageResource(iconResId)
            val tintKey = if (isRed) Theme.key_text_RedRegular else Theme.key_windowBackgroundWhiteGrayIcon
            colorFilter = PorterDuffColorFilter(Theme.getColor(tintKey, resourcesProvider), PorterDuff.Mode.SRC_IN)
            background = Theme.createSelectorDrawable(
                if (isRed) Theme.multAlpha(Theme.getColor(Theme.key_text_RedRegular, resourcesProvider), 0.12f)
                else Theme.getColor(Theme.key_dialogButtonSelector, resourcesProvider),
                1,
                dp(18f),
            )
            setOnClickListener(onClickListener)
        }
    }

    private fun applyClickAnimation(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    v.animate().scaleX(0.86f).scaleY(0.86f).setDuration(80).start()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    val isClick = event.x >= 0 && event.x <= v.width && event.y >= 0 && event.y <= v.height
                    if (isClick) {
                        v.performClick()
                    }
                    v.animate().scaleX(1f).scaleY(1f).setDuration(300).setInterpolator(OvershootInterpolator(1.5f)).start()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    v.animate().scaleX(1f).scaleY(1f).setDuration(300).setInterpolator(OvershootInterpolator(1.5f)).start()
                    true
                }
                else -> false
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.pluginSettingsRegistered)
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.pluginSettingsUnregistered)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.pluginSettingsRegistered)
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.pluginSettingsUnregistered)
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        val plugin = plugin ?: return
        if (id == NotificationCenter.pluginSettingsRegistered || id == NotificationCenter.pluginSettingsUnregistered) {
            val pluginId = args.firstOrNull() as? String ?: return
            if (pluginId == plugin.getId()) {
                val show = !pluginsSafeMode && id == NotificationCenter.pluginSettingsRegistered && plugin.isEnabled()
                AndroidUtilities.updateViewVisibilityAnimated(settingsButton, show, 0.5f, true, true)
                AndroidUtilities.updateViewVisibilityAnimated(headerSettingsBtn, show, 0.5f, true, true)
            }
        }
    }

    class Factory : UItem.UItemFactory<PluginCell>() {
        override fun createView(
            context: Context,
            listView: RecyclerListView,
            currentAccount: Int,
            classGuid: Int,
            resourcesProvider: Theme.ResourcesProvider?,
        ): PluginCell = PluginCell(context, resourcesProvider)

        override fun bindView(
            view: View,
            item: UItem,
            divider: Boolean,
            adapter: UniversalAdapter,
            listView: UniversalRecyclerView,
        ) {
            if (view is PluginCell) {
                val flags = item.intValue
                view.bind(
                    item.`object` as? Plugin,
                    item.object2 as? PluginCellDelegate,
                    cardExpanded = (flags and FLAG_CARD_EXPANDED) != 0,
                    descExpanded = (flags and FLAG_DESC_EXPANDED) != 0,
                )
            }
        }

        override fun equals(a: UItem, b: UItem): Boolean = a.id == b.id

        override fun contentsEquals(a: UItem, b: UItem): Boolean {
            if (a.id != b.id || a.intValue != b.intValue) return false
            val plugin1 = a.`object` as? Plugin ?: return false
            val plugin2 = b.`object` as? Plugin ?: return false
            return plugin1 == plugin2
        }

        override fun isClickable(): Boolean = false

        companion object {
            private const val FLAG_NOT_RESPONDING = 1
            private const val FLAG_ENABLED = 2
            private const val FLAG_ERROR = 4
            private const val FLAG_CARD_EXPANDED = 8
            private const val FLAG_DESC_EXPANDED = 16
            private const val FLAG_PINNED = 32
            private const val FLAG_SAFE_MODE = 64
            private const val FLAG_HAS_SETTINGS = 128

            init {
                setup(Factory())
            }

            @JvmStatic
            @JvmOverloads
            fun asPlugin(
                plugin: Plugin,
                pluginCellDelegate: PluginCellDelegate,
                cardExpanded: Boolean = false,
                descExpanded: Boolean = false,
                safeModeActive: Boolean = pluginsSafeMode,
            ): UItem {
                val pinned = PluginsController.isPluginPinned(plugin.getId())
                val hasSettings = !safeModeActive && plugin.isEnabled() &&
                    PluginsController.getInstance().hasPluginSettings(plugin.getId())
                return UItem.ofFactory(Factory::class.java).apply {
                    id = plugin.getId().hashCode()
                    `object` = plugin
                    object2 = pluginCellDelegate
                    intValue = (if (plugin.isNotResponding()) FLAG_NOT_RESPONDING else 0) or
                        (if (plugin.isEnabled()) FLAG_ENABLED else 0) or
                        (if (plugin.hasError()) FLAG_ERROR else 0) or
                        (if (cardExpanded) FLAG_CARD_EXPANDED else 0) or
                        (if (descExpanded) FLAG_DESC_EXPANDED else 0) or
                        (if (pinned) FLAG_PINNED else 0) or
                        (if (safeModeActive) FLAG_SAFE_MODE else 0) or
                        (if (hasSettings) FLAG_HAS_SETTINGS else 0)
                }
            }
        }
    }

    companion object {
        private const val COLLAPSED_DESC_LINES = 3
    }
}
