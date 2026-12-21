/*

 This is the source code of exteraGram for Android.

 We do not and cannot prevent the use of our code,
 but be respectful and credit the original author.

 Copyright @exteraGram, 2022-2026

 Licensed under the GNU GPL v. 3 or later, with the additional terms
 in ADDITIONAL_TERMS.md at the root of the repository.

*/

package com.exteragram.messenger.plugins.ui

import android.content.Context
import android.content.DialogInterface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.exteragram.messenger.editor
import com.exteragram.messenger.pinnedPlugins
import com.exteragram.messenger.plugins.Plugin
import com.exteragram.messenger.plugins.PluginsController
import com.exteragram.messenger.plugins.PluginsUiLogic
import com.exteragram.messenger.plugins.catalog.ui.PluginRepositoriesActivity
import com.exteragram.messenger.plugins.ui.components.EmptyPluginsView
import com.exteragram.messenger.plugins.ui.components.PluginCell
import com.exteragram.messenger.plugins.ui.components.PluginCellDelegate
import com.exteragram.messenger.plugins.ui.components.PluginSortBarCell
import com.exteragram.messenger.plugins.utils.PluginsWatchdog
import com.exteragram.messenger.pluginsCompactView
import com.exteragram.messenger.pluginsEngine
import com.exteragram.messenger.pluginsSafeMode
import com.exteragram.messenger.pluginsSortOrder
import com.exteragram.messenger.utils.text.LocaleUtils
import me.vkryl.android.animator.BoolAnimator
import me.vkryl.android.animator.FactorAnimator
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBarMenuItem
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.SimpleActionBarMenu
import org.telegram.ui.ActionBar.SimpleActionBarMenuItem
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.TextCell
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ColoredImageSpan
import org.telegram.ui.Components.CubicBezierInterpolator
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.ScaleStateListAnimator
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory
import org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundColorProviderThemed
import org.telegram.ui.MirrlyBaseSettingsFragment
import org.telegram.ui.MirrlyUiKit
import org.telegram.ui.ProfileActivity
import org.telegram.ui.Stories.recorder.ButtonWithCounterView
import org.telegram.utils.glass.source.GlassSourceColor

class PluginsActivity @JvmOverloads constructor(
    private val highlightEngine: Boolean = false,
) : MirrlyBaseSettingsFragment(), NotificationCenter.NotificationCenterDelegate {

    private var searching = false
    private var query: String? = null
    private var searchItem: SimpleActionBarMenuItem? = null
    private var sortItem: SimpleActionBarMenuItem? = null
    private var settingsItem: SimpleActionBarMenuItem? = null
    private var emptyView: EmptyPluginsView? = null
    private var isSwitchingEngineState = false
    private var didHighlightEngine = false

    private val expandedPluginIds = HashSet<String>()
    private val expandedDescIds = HashSet<String>()

    private var catalogButton: ProfileActivity.Button2? = null
    private var catalogButtonScrollShown = true
    private var catalogButtonInset = 0
    private val catalogButtonVisibility = BoolAnimator(
        0,
        FactorAnimator.Target { _, _, _, _ -> updateCatalogButtonPosition() },
        CubicBezierInterpolator.EASE_OUT_QUINT,
        340,
        true,
    )

    override fun getScreenTitle(): CharSequence = LocaleController.getString(R.string.Plugins)

    override fun setupMenu(menu: SimpleActionBarMenu) {
        sortItem = menu.addItemWithWidth(MENU_SORT, R.drawable.mirrly_plugin_sort, dp(44f)).apply {
            contentDescription = LocaleController.getString(R.string.MirrlyPluginsSortMenuTitle)
        }
        settingsItem = menu.addItemWithWidth(MENU_SETTINGS, R.drawable.msg_settings, dp(44f)).apply {
            contentDescription = LocaleController.getString(R.string.MirrlyPluginsSystemSettings)
        }
        searchItem = menu.addItem(MENU_SEARCH, R.drawable.outline_header_search)
            .setIsSearchField(true)
            .setActionBarMenuItemSearchListener(object : ActionBarMenuItem.ActionBarMenuItemSearchListener() {
                override fun onSearchExpand() {
                    searching = true
                    sortItem?.visibility = View.GONE
                    settingsItem?.visibility = View.GONE
                    updateCatalogButton(true)
                    listView?.adapter?.update(true)
                    listView?.scrollToPosition(0)
                    updateActionBarVisible(false)
                }

                override fun onSearchCollapse() {
                    searching = false
                    query = null
                    settingsItem?.visibility = View.VISIBLE
                    syncMenuVisibility()
                    catalogButtonScrollShown = true
                    updateCatalogButton(true)
                    listView?.adapter?.update(true)
                    listView?.post { updateActionBarVisible(true) }
                }

                override fun onTextChanged(editText: EditText) {
                    query = editText.text?.toString()
                    listView?.adapter?.update(true)
                    listView?.scrollToPosition(0)
                }
            }) as? SimpleActionBarMenuItem
        searchItem?.setSearchPaddingStart(7)
        searchItem?.setSearchFieldHint(LocaleController.getString(R.string.Search))
        syncMenuVisibility()
    }

    override fun onMenuItemClick(id: Int) {
        when (id) {
            MENU_SETTINGS -> presentFragment(PluginsInfoActivity())
            MENU_SORT -> sortItem?.let { showSortOptionsPopup(it) }
        }
    }

    override fun createView(context: Context): View {
        val root = super.createView(context)
        catalogButtonInset = mSystemInsets.bottom

        val catalogText = SpannableStringBuilder("C " + LocaleController.getString(R.string.PluginCatalog)).apply {
            setSpan(ColoredImageSpan(R.drawable.mirrly_plugin_catalog), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val blurSource = GlassSourceColor().apply {
            color = getThemedColor(Theme.key_windowBackgroundWhite)
        }
        catalogButton = ProfileActivity.Button2(context).apply {
            background = BlurredBackgroundDrawableViewFactory(blurSource)
                .create(this, BlurredBackgroundColorProviderThemed(resourceProvider, Theme.key_windowBackgroundWhite))
                .setPadding(dp(8f))
                .setRadius(dp(22f).toFloat())
            ScaleStateListAnimator.apply(this, 0.02f, 1.2f)
            addView(
                ButtonWithCounterView(context, resourceProvider).apply {
                    setUseWrapContent(true)
                    setPadding(dp(16f), 0, dp(16f), 0)
                    setRoundRadius(19)
                    setText(catalogText, false)
                    stateListAnimator = null
                },
                LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.MATCH_PARENT, Gravity.CENTER),
            )
            setOnClickListener { openCatalog() }
        }
        (root as? FrameLayout)?.addView(
            catalogButton,
            LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, CATALOG_BUTTON_HEIGHT.toInt(), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL),
        )
        updateCatalogButton(false)
        updateCatalogButtonPosition()

        listView?.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    AndroidUtilities.hideKeyboard(parentActivity?.currentFocus)
                }
            }

            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy != 0) {
                    catalogButtonScrollShown = dy < 0
                }
                updateCatalogButton(true)
            }
        })

        return root
    }

    override fun onResume() {
        super.onResume()
        syncMenuVisibility()
        refreshHeroSubtitles(buildHeroSubtitles(), true)
        updateCatalogButton(false)
        if (highlightEngine && !didHighlightEngine && listView != null) {
            didHighlightEngine = true
            listView.post {
                if (fragmentView == null || finishing || listView == null) return@post
                val position = listView.findPositionByItemId(ID_ENGINE_SWITCH)
                if (position >= 0) {
                    (listView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(position, dp(116f))
                    listView.highlightRow { listView.findPositionByItemId(ID_ENGINE_SWITCH) }
                }
            }
        }
    }

    private fun buildHeroSubtitles(): Array<CharSequence> {
        val all = PluginsController.getInstance().plugins.values
        val total = all.size
        val active = if (pluginsEngine && !pluginsSafeMode) all.count { it.isEnabled() } else 0
        val line1 = when {
            !pluginsEngine -> LocaleController.getString(R.string.MirrlyPluginsDisabledBanner)
            pluginsSafeMode -> LocaleController.getString(R.string.MirrlyPluginsSafeModeBanner)
            else -> LocaleController.formatString(R.string.MirrlyPluginsStatsFormat, active, total)
        }
        val line2 = if (pluginsEngine && pluginsSafeMode) {
            LocaleController.formatString(R.string.MirrlyPluginsStatsFormat, active, total)
        } else {
            LocaleController.getString(R.string.MirrlyPluginsSystemSettingsSub)
        }
        return arrayOf(line1, line2)
    }

    private fun syncMenuVisibility() {
        val hasPlugins = pluginsEngine && PluginsController.getInstance().plugins.isNotEmpty()
        searchItem?.visibility = if (hasPlugins) View.VISIBLE else View.GONE
        sortItem?.visibility = if (hasPlugins && !searching) View.VISIBLE else View.GONE
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        if (!searching) {
            items.add(
                MirrlyUiKit.HeroCardView.Factory.of(
                    ID_HERO,
                    MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                        R.raw.utyan_gallery,
                        false,
                        LocaleController.getString(R.string.Plugins),
                        buildHeroSubtitles(),
                        LocaleController.getString(R.string.MirrlySettingsPluginsSub),
                    ),
                ),
            )
            items.add(
                MirrlyUiKit.IconSwitchCell.Factory.of(
                    ID_ENGINE_SWITCH,
                    R.drawable.mirrly_settings_plugins,
                    LocaleController.getString(R.string.EnablePluginsEngine),
                    pluginsEngine,
                ),
            )
            if (pluginsEngine && pluginsSafeMode) {
                items.add(
                    MirrlyUiKit.ValueRowCell.Factory.of(
                        ID_SAFE_MODE_BANNER,
                        R.drawable.mirrly_plugin_safe_mode,
                        LocaleController.getString(R.string.MirrlyPluginsSafeModeBlockedRow),
                        LocaleController.getString(R.string.MirrlyPluginsOpenSettingsAction),
                    ).red(),
                )
            }
            items.add(
                MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_SYSTEM_SETTINGS,
                    R.drawable.msg_settings,
                    LocaleController.getString(R.string.MirrlyPluginsSystemSettings),
                    null,
                    LocaleController.getString(R.string.MirrlyPluginsSystemSettingsSub),
                ),
            )
            items.add(
                UItem.asShadow(
                    AndroidUtilities.replaceTags(
                        LocaleController.getString(R.string.PluginsEngineNotice),
                    ),
                ),
            )
        }

        if (!pluginsEngine) {
            return
        }

        val allPlugins = HashMap(PluginsController.getInstance().plugins)
        val filteredPlugins = ArrayList<Plugin>()
        val cleanQuery = query?.trim()?.lowercase().orEmpty()
        for (plugin in allPlugins.values) {
            if (cleanQuery.isEmpty() ||
                plugin.getName().lowercase().contains(cleanQuery) ||
                plugin.getId().lowercase().contains(cleanQuery) ||
                (plugin.getAuthor()?.lowercase()?.contains(cleanQuery) == true) ||
                (plugin.getDescription()?.lowercase()?.contains(cleanQuery) == true)
            ) {
                filteredPlugins.add(plugin)
            }
        }

        if (!searching && allPlugins.isNotEmpty()) {
            items.add(
                PluginSortBarCell.Factory.of(
                    ID_SORT_BAR,
                    allPlugins.size,
                    pluginsSortOrder,
                    onQuickToggle = {
                        applySortOrder(PluginsUiLogic.nextQuickSortOrder(pluginsSortOrder))
                    },
                    onShowMenu = { anchor -> showSortOptionsPopup(anchor) },
                ),
            )
        }

        if (filteredPlugins.isEmpty()) {
            val localEmptyView = emptyView ?: EmptyPluginsView(context, resourceProvider).apply {
                setPadding(0, dp(20f), 0, dp(20f))
            }.also { emptyView = it }
            if (searching) {
                if (localEmptyView.tag as? Int != 1) {
                    localEmptyView.setLottie(R.raw.utyan_empty)
                    localEmptyView.setTitle(null)
                    localEmptyView.setText(LocaleController.getString(R.string.PluginsNotFound))
                    localEmptyView.setButton(null, null)
                    localEmptyView.tag = 1
                }
            } else {
                if (localEmptyView.tag as? Int != 2) {
                    localEmptyView.setLottie(R.raw.utyan_empty)
                    localEmptyView.setTitle(LocaleController.getString(R.string.PluginsEmptyTitle))
                    localEmptyView.setText(LocaleUtils.formatWithUsernames(LocaleController.getString(R.string.PluginsEmptyInfo)))
                    localEmptyView.setButton(LocaleController.getString(R.string.PluginCatalogOpen), ::openCatalog)
                    localEmptyView.tag = 2
                }
            }
            items.add(
                UItem.asCustomShadow(ID_EMPTY, localEmptyView).apply {
                    intValue = LayoutHelper.WRAP_CONTENT
                },
            )
        } else {
            val entries = filteredPlugins.map { plugin ->
                PluginsUiLogic.SortablePluginEntry(
                    value = plugin,
                    id = plugin.getId(),
                    name = plugin.getName(),
                    enabled = !pluginsSafeMode && plugin.isEnabled(),
                    hasIssue = plugin.hasError() || plugin.isNotResponding(),
                )
            }
            val sorted = PluginsUiLogic.sortPlugins(entries, pinnedPlugins, pluginsSortOrder)
            val safeMode = pluginsSafeMode
            for (plugin in sorted) {
                val id = plugin.getId()
                items.add(
                    PluginCell.Factory.asPlugin(
                        plugin = plugin,
                        pluginCellDelegate = createPluginDelegate(plugin),
                        cardExpanded = expandedPluginIds.contains(id),
                        descExpanded = expandedDescIds.contains(id),
                        safeModeActive = safeMode,
                    ),
                )
                items.add(UItem.asSpace(dp(6f)).setTransparent(true))
            }
        }

        val bottomBufferDp = if (searching || filteredPlugins.isEmpty()) 8f else (CATALOG_BUTTON_HEIGHT + 12f)
        items.add(UItem.asSpace(dp(bottomBufferDp)).setTransparent(true))
    }

    private fun applySortOrder(order: Int) {
        val normalized = PluginsUiLogic.normalizeSortOrder(order)
        if (pluginsSortOrder == normalized) return
        pluginsSortOrder = normalized
        listView?.adapter?.update(true)
    }

    private fun showSortOptionsPopup(anchor: View) {
        val current = PluginsUiLogic.normalizeSortOrder(pluginsSortOrder)
        ItemOptions.makeOptions(this, anchor).apply {
            addChecked(
                current == PluginsUiLogic.SORT_ENABLED_FIRST,
                LocaleController.getString(R.string.MirrlyPluginsSortEnabledFirst),
            ) { applySortOrder(PluginsUiLogic.SORT_ENABLED_FIRST) }
            addChecked(
                current == PluginsUiLogic.SORT_BY_NAME,
                LocaleController.getString(R.string.MirrlyPluginsSortByName),
            ) { applySortOrder(PluginsUiLogic.SORT_BY_NAME) }
            addChecked(
                current == PluginsUiLogic.SORT_ISSUES_FIRST,
                LocaleController.getString(R.string.MirrlyPluginsSortIssuesFirst),
            ) { applySortOrder(PluginsUiLogic.SORT_ISSUES_FIRST) }
            show()
        }
    }

    private fun createPluginDelegate(plugin: Plugin): PluginCellDelegate = object : PluginCellDelegate {
        override fun sharePlugin() {
            PluginsController.getInstance().getPluginEngine(plugin.getId())?.sharePlugin(plugin.getId())
        }

        override fun openInExternalApp() {
            PluginsController.getInstance().getPluginEngine(plugin.getId())?.openInExternalApp(plugin.getId())
        }

        override fun deletePlugin() {
            if (plugin.isNotResponding()) {
                PluginsWatchdog.showNotRespondingAlert(plugin)
                return
            }
            val activity = parentActivity ?: return
            val builder = AlertDialog.Builder(activity, resourceProvider)
                .setTitle(LocaleController.getString(R.string.PluginDelete))
                .setMessage(
                    AndroidUtilities.replaceTags(
                        LocaleController.formatString(R.string.PluginDeleteInfo, plugin.getName()),
                    ),
                )
                .setPositiveButton(LocaleController.getString(R.string.Delete)) { _: DialogInterface?, _: Int ->
                    PluginsController.getInstance().deletePlugin(plugin.getId()) { error ->
                        AndroidUtilities.runOnUIThread {
                            if (fragmentView == null || parentActivity == null) return@runOnUIThread
                            expandedPluginIds.remove(plugin.getId())
                            expandedDescIds.remove(plugin.getId())
                            refreshHeroSubtitles(buildHeroSubtitles(), true)
                            syncMenuVisibility()
                            updateCatalogButton(true)
                            listView?.adapter?.update(true)
                            if (error != null) {
                                BulletinFactory.of(this@PluginsActivity)
                                    .createSimpleBulletin(R.raw.error, error).show()
                            }
                        }
                    }
                }
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)

            val dialog = builder.create()
            dialog.show()
            (dialog.getButton(DialogInterface.BUTTON_POSITIVE) as? TextView)
                ?.setTextColor(Theme.getColor(Theme.key_text_RedBold, resourceProvider))
        }

        override fun togglePlugin(view: View) {
            if (plugin.isNotResponding()) {
                PluginsWatchdog.showNotRespondingAlert(plugin)
                return
            }
            val cell = view as PluginCell
            val targetValue = !plugin.isEnabled()
            PluginsController.getInstance().setPluginEnabled(plugin.getId(), targetValue) { error ->
                AndroidUtilities.runOnUIThread {
                    if (fragmentView == null || parentActivity == null) return@runOnUIThread
                    if (error != null) {
                        BulletinFactory.of(this@PluginsActivity)
                            .createSimpleBulletin(
                                R.raw.error,
                                LocaleController.formatString(
                                    if (targetValue) R.string.PluginEnableError else R.string.PluginDisableError,
                                    plugin.getName(),
                                ),
                                LocaleUtils.createCopySpan(this@PluginsActivity),
                            ) {
                                if (AndroidUtilities.addToClipboard(error)) {
                                    BulletinFactory.of(this@PluginsActivity)
                                        .createCopyBulletin(LocaleController.getString(R.string.TextCopied))
                                        .show()
                                }
                            }
                            .show()
                    } else {
                        cell.setChecked(targetValue, true)
                        refreshHeroSubtitles(buildHeroSubtitles(), true)
                        if (PluginsUiLogic.normalizeSortOrder(pluginsSortOrder) == PluginsUiLogic.SORT_ENABLED_FIRST) {
                            listView?.adapter?.update(true)
                        }
                    }
                }
            }
        }

        override fun openPluginSettings() {
            PluginsController.openPluginSettings(plugin.getId())
        }

        override fun pinPlugin(view: View) {
            val isPinned = PluginsController.isPluginPinned(plugin.getId())
            PluginsController.setPluginPinned(plugin.getId(), !isPinned)
            (view as? PluginCell)?.setPinned(!isPinned)
            listView?.adapter?.update(true)
            listView?.smoothScrollToPosition(0)
        }

        override fun canOpenInExternalApp(): Boolean {
            val engine = PluginsController.getInstance().getPluginEngine(plugin.getId())
            return engine != null && engine.canOpenInExternalApp()
        }

        override fun toggleCardExpanded() {
            val id = plugin.getId()
            val updated = PluginsUiLogic.toggleCardExpanded(expandedPluginIds, id, pluginsCompactView)
            val collapsedIds = expandedPluginIds - updated
            expandedPluginIds.clear()
            expandedPluginIds.addAll(updated)
            expandedDescIds.removeAll(collapsedIds)
            listView?.adapter?.update(true)
        }

        override fun toggleDescriptionExpanded() {
            val id = plugin.getId()
            val updated = PluginsUiLogic.toggleDescriptionExpanded(expandedDescIds, id)
            expandedDescIds.clear()
            expandedDescIds.addAll(updated)
            listView?.adapter?.update(true)
        }

        override fun openSafeModeSettings() {
            presentFragment(PluginsInfoActivity(PluginsInfoActivity.PreferenceItem.SAFE_MODE))
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            ID_ENGINE_SWITCH -> togglePluginsEngine(view, item)
            ID_SAFE_MODE_BANNER -> presentFragment(PluginsInfoActivity(PluginsInfoActivity.PreferenceItem.SAFE_MODE))
            ID_SYSTEM_SETTINGS -> presentFragment(PluginsInfoActivity())
        }
    }

    private fun togglePluginsEngine(view: View, item: UItem) {
        if (isSwitchingEngineState) return
        isSwitchingEngineState = true

        AndroidUtilities.vibrateCursor(view)
        pluginsEngine = !pluginsEngine
        editor.putBoolean("pluginsEngine", pluginsEngine).apply()

        item.setChecked(pluginsEngine)
        (view as? TextCell)?.setChecked(pluginsEngine)
        refreshHeroSubtitles(buildHeroSubtitles(), true)

        val onDone = Runnable {
            AndroidUtilities.runOnUIThread {
                isSwitchingEngineState = false
                if (fragmentView == null || parentActivity == null) return@runOnUIThread
                if (searching) {
                    simpleActionBar?.closeSearchField()
                }
                syncMenuVisibility()
                refreshHeroSubtitles(buildHeroSubtitles(), true)
                updateCatalogButton(true)
                listView?.adapter?.update(true)
            }
        }

        if (pluginsEngine) {
            PluginsController.getInstance().init(onDone)
        } else {
            PluginsController.getInstance().shutdown(onDone)
        }
    }

    private fun hasCatalogButton(): Boolean =
        pluginsEngine && !searching && PluginsController.getInstance().plugins.isNotEmpty()

    private fun updateCatalogButton(animated: Boolean) {
        val canScrollDown = listView?.canScrollVertically(1) ?: false
        catalogButtonVisibility.setValue(
            hasCatalogButton() && (catalogButtonScrollShown || !canScrollDown),
            animated,
        )
    }

    private fun updateCatalogButtonPosition() {
        val button = catalogButton ?: return
        val factor = catalogButtonVisibility.floatValue
        button.translationY = -catalogButtonInset + dp(CATALOG_BUTTON_HEIGHT) * (1f - factor)
        button.alpha = factor
        button.visibility = if (factor > 0f) View.VISIBLE else View.INVISIBLE
    }

    override fun onInsets(left: Int, top: Int, right: Int, bottom: Int) {
        catalogButtonInset = bottom
        updateCatalogButtonPosition()
        super.onInsets(left, top, right, bottom)
    }

    private fun openCatalog() {
        presentFragment(PluginRepositoriesActivity())
    }

    override fun onFragmentCreate(): Boolean {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.pluginsUpdated)
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.reloadInterface)
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.pluginIsNotResponding)
        return super.onFragmentCreate()
    }

    override fun onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.pluginsUpdated)
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.reloadInterface)
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.pluginIsNotResponding)
        super.onFragmentDestroy()
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        if (fragmentView == null || finishing) return
        when (id) {
            NotificationCenter.pluginsUpdated -> {
                syncMenuVisibility()
                refreshHeroSubtitles(buildHeroSubtitles(), true)
                updateCatalogButton(true)
                listView?.adapter?.update(true)
            }
            NotificationCenter.reloadInterface -> listView?.adapter?.update(true)
            NotificationCenter.pluginIsNotResponding -> {
                refreshHeroSubtitles(buildHeroSubtitles(), true)
                listView?.adapter?.update(true)
            }
        }
    }

    override fun onBackPressed(invoked: Boolean): Boolean {
        if (searching) {
            if (invoked) {
                simpleActionBar?.closeSearchField()
            }
            return false
        }
        return super.onBackPressed(invoked)
    }

    companion object {
        private const val CATALOG_BUTTON_HEIGHT = 60f

        private const val MENU_SORT = 1
        private const val MENU_SETTINGS = 2
        private const val MENU_SEARCH = 3

        private const val ID_HERO = 1
        private const val ID_ENGINE_SWITCH = 2
        private const val ID_SAFE_MODE_BANNER = 3
        private const val ID_SYSTEM_SETTINGS = 4
        private const val ID_SORT_BAR = 5
        private const val ID_EMPTY = 6
    }
}
