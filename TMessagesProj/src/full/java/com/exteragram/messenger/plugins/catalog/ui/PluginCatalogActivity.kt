/*

 This is the source code of exteraGram for Android.

 We do not and cannot prevent the use of our code,
 but be respectful and credit the original author.

 Copyright @exteraGram, 2022-2026

 Licensed under the GNU GPL v. 3 or later, with the additional terms
 in ADDITIONAL_TERMS.md at the root of the repository.

*/

package com.exteragram.messenger.plugins.catalog.ui

import android.content.Context
import android.content.DialogInterface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.RecyclerView
import com.exteragram.messenger.plugins.Plugin
import com.exteragram.messenger.plugins.PluginsController
import com.exteragram.messenger.plugins.PluginsUiLogic
import com.exteragram.messenger.plugins.catalog.CatalogPlugin
import com.exteragram.messenger.plugins.catalog.GitPluginRepository
import com.exteragram.messenger.plugins.catalog.PluginCatalogController
import com.exteragram.messenger.plugins.catalog.PluginCategory
import com.exteragram.messenger.plugins.catalog.PluginRepositoryLinks
import com.exteragram.messenger.plugins.catalog.db.PluginRepositoryEntity
import com.exteragram.messenger.plugins.ui.PluginSettingsActivity
import com.exteragram.messenger.plugins.ui.components.EmptyPluginsView
import com.exteragram.messenger.plugins.utils.PluginsWatchdog
import com.exteragram.messenger.utils.AppUtils
import com.exteragram.messenger.utils.text.LocaleUtils
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.browser.Browser
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.ActionBarMenuItem
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.SimpleActionBarMenuItem
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ActionBar.ThemeBind
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.CubicBezierInterpolator
import org.telegram.ui.Components.FilterTabsView
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.RecyclerListView
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.Components.UniversalRecyclerView
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl
import org.telegram.ui.MirrlyUiKit
import org.telegram.utils.glass.BaseFragmentSimpleGlass
import org.telegram.utils.glass.fade.GlassFadeBlurredDrawable
import kotlin.math.min

class PluginCatalogActivity(private val repositoryId: Long) : BaseFragment(),
    NotificationCenter.NotificationCenterDelegate {

    private var plugins: List<CatalogPlugin> = emptyList()
    private var sortedPlugins: List<CatalogPlugin> = emptyList()
    private var loaded = false
    private var searching = false
    private var query: String? = null
    private var emptyView: EmptyPluginsView? = null
    private val requested = HashSet<Int>()
    private val installing = HashSet<Int>()
    private val expandedEntryIds = HashSet<Int>()
    private val expandedDescEntryIds = HashSet<Int>()
    private var repository: PluginRepositoryEntity? = null
    private var otherItem: SimpleActionBarMenuItem? = null
    private var searchItem: ActionBarMenuItem? = null
    private var filterTabsView: FilterTabsView? = null
    private var listTopOverlay: View? = null
    private var contentView: FrameLayout? = null
    private var listView: UniversalRecyclerView? = null
    private val universalAdapter: UniversalAdapter?
        get() = listView?.adapter as? UniversalAdapter
    private var tabCategories: List<PluginCategory?> = emptyList()
    private var selectedCategory: PluginCategory? = null
    private var sortOrder = PluginCatalogController.sortOrder
    private var refreshing = false
    private var insetTop = 0
    private var insetBottom = 0
    private var tabsVisible = false

    private val controller: PluginCatalogController
        get() = PluginCatalogController.getInstance(currentAccount)

    private val isGitRepository: Boolean
        get() = PluginRepositoryEntity.isGitId(repositoryId)

    override fun useSimpleActionBar(): Boolean = true

    override fun useFadeDrawableForActionBar(): Boolean = false

    override fun isSupportEdgeToEdge(): Boolean = true

    override fun hasOwnBackground(): Boolean = true

    override fun getListViewForSimpleGlass(): RecyclerListView? = listView

    fun getCatalogTitle(): String =
        messagesController.getChat(repositoryId)?.title ?: repository?.title ?: getString(R.string.PluginCatalog)

    override fun createView(context: Context): View {
        setHasOwnBackground(true)

        val bar = simpleActionBar!!
        bar.setBackButtonImage(R.drawable.ic_ab_back)
        bar.setTitle(getCatalogTitle())
        bar.setTitlesAlpha(1f)
        bar.setTitleMinSideInset(dp(96f))

        val menu = bar.createMenu()
        searchItem = menu.addItem(SEARCH_ITEM_ID, R.drawable.outline_header_search)
            .setIsSearchField(true)
            .setActionBarMenuItemSearchListener(object : ActionBarMenuItem.ActionBarMenuItemSearchListener() {
                override fun onSearchExpand() {
                    searching = true
                    otherItem?.visibility = View.GONE
                    updateTabs(true)
                    universalAdapter?.update(true)
                    listView?.scrollToPosition(0)
                }

                override fun onSearchCollapse() {
                    searching = false
                    query = null
                    otherItem?.visibility = View.VISIBLE
                    updateTabs(true)
                    universalAdapter?.update(true)
                    listView?.scrollToPosition(0)
                }

                override fun onTextChanged(editText: EditText) {
                    query = editText.text.toString()
                    universalAdapter?.update(true)
                    listView?.scrollToPosition(0)
                }
            }).apply {
                setSearchFieldHint(getString(R.string.Search))
            }
        otherItem = menu.addItem(OTHER_ITEM_ID, R.drawable.ic_ab_other).apply {
            contentDescription = getString(R.string.AccDescrMoreOptions)
        }
        bar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                when (id) {
                    -1 -> finishFragment()
                    OTHER_ITEM_ID -> showMenu()
                }
            }
        })

        val frameLayout = object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(heightMeasureSpec), MeasureSpec.EXACTLY),
                )
            }
        }
        ThemeBind.backgroundColor(frameLayout, Theme.key_windowBackgroundGray, resourceProvider)
        contentView = frameLayout

        val recyclerView = object : UniversalRecyclerView(
            this,
            ::fillItems,
            ::onClick,
            ::onLongClick,
        ) {
            override fun onScrollStateChanged(state: Int) {
                super.onScrollStateChanged(state)
                if (state == SCROLL_STATE_DRAGGING) {
                    parentActivity?.currentFocus?.let { AndroidUtilities.hideKeyboard(it) }
                }
            }
        }.apply {
            setCaptureSectionsDecoratorAllowed(true)
            adapter.setApplyBackground(false)
            setSections()
            setSectionsDrawBackground(true)
            setClipToPadding(false)
            if (itemAnimator is DefaultItemAnimator) {
                (itemAnimator as DefaultItemAnimator).apply {
                    setDurations(320L)
                    setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                    setDelayAnimations(false)
                    supportsChangeAnimations = false
                }
            }
        }
        listView = recyclerView
        frameLayout.addView(recyclerView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.FILL))

        filterTabsView = object : FilterTabsView(context, resourceProvider) {
            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                parent?.requestDisallowInterceptTouchEvent(true)
                return super.onInterceptTouchEvent(ev)
            }
        }.apply {
            setDelegate(object : FilterTabsView.FilterTabsViewDelegate {
                override fun onPageSelected(tab: FilterTabsView.Tab, forward: Boolean) {
                    selectedCategory = tabCategories.getOrNull(tab.id)
                    updateHeader(animated = true)
                    universalAdapter?.update(true)
                    listView?.scrollToPosition(0)
                }

                override fun onPageScrolled(progress: Float) {}

                override fun onSamePageSelected() {
                    listView?.smoothScrollToPosition(0)
                }

                override fun getTabCounter(tabId: Int): Int = 0

                override fun didSelectTab(tabView: FilterTabsView.TabView, selected: Boolean): Boolean = false

                override fun isTabMenuVisible(): Boolean = false

                override fun onDeletePressed(id: Int) {}

                override fun onPageReorder(fromId: Int, toId: Int) {}

                override fun canPerformActions(): Boolean = !searching
            })
            setMirrlyHorizontalFadeEdges(true)
            visibility = View.GONE
            alpha = 0f
        }

        updateHeader(animated = false)
        return frameLayout.also { fragmentView = it }
    }

    override fun onViewCreated(view: View) {
        super.onViewCreated(view)
        val root = contentView ?: return

        listTopOverlay = View(root.context).also { overlay ->
            val topFade = baseSimpleGlass.createActionBarFadeDrawable(overlay)
            if (topFade is GlassFadeBlurredDrawable) {
                topFade.setOverlayAlpha(135)
            }
            overlay.background = topFade
            root.addView(overlay, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, computeOverlayHeight(), Gravity.TOP))
        }

        filterTabsView?.let { tabs ->
            val bg = baseSimpleGlass.factory.create(
                tabs,
                BlurredBackgroundProviderImpl.topPanelTabs(resourceProvider)
            )
            bg.setRadius(dp(18f).toFloat())
            bg.setPadding(dp(6.666f))
            tabs.setPadding(0, dp(7f), 0, dp(7f))
            tabs.setBlurredBackground(bg)
            root.addView(
                tabs,
                LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat(), Gravity.TOP, 4f, 0f, 4f, 0f)
            )
        }

        navigationBarFadeView?.bringToFront()
        simpleActionBar?.bringToFront()
        filterTabsView?.bringToFront()
        updateTabs(false)
        updateChromeLayout(animated = false)
    }

    override fun onInsets(left: Int, top: Int, right: Int, bottom: Int) {
        insetTop = top
        insetBottom = bottom
        updateChromeLayout(animated = false)
    }

    private fun computeOverlayHeight(): Int {
        val barH = ActionBar.getCurrentActionBarHeight()
        return insetTop + barH + if (tabsVisible) dp(52f) else dp(8f)
    }

    private fun updateChromeLayout(animated: Boolean) {
        val tabs = filterTabsView
        val pillTop = BaseFragmentSimpleGlass.getPillGlassTop(insetTop) - dp(6.666f)
        if (tabs != null) {
            if (!animated || !SharedConfig.animationsEnabled()) {
                tabs.animate().cancel()
                tabs.translationY = pillTop.toFloat()
                tabs.alpha = if (tabsVisible) 1f else 0f
                tabs.visibility = if (tabsVisible) View.VISIBLE else View.GONE
            } else {
                tabs.animate().cancel()
                if (tabsVisible) {
                    if (tabs.visibility != View.VISIBLE) {
                        tabs.alpha = 0f
                        tabs.translationY = pillTop - dp(8f).toFloat()
                        tabs.visibility = View.VISIBLE
                    }
                    tabs.animate()
                        .alpha(1f)
                        .translationY(pillTop.toFloat())
                        .setDuration(240L)
                        .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                        .withEndAction(null)
                        .start()
                } else if (tabs.visibility == View.VISIBLE) {
                    tabs.animate()
                        .alpha(0f)
                        .translationY(pillTop - dp(8f).toFloat())
                        .setDuration(200L)
                        .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                        .withEndAction {
                            if (!tabsVisible) {
                                tabs.visibility = View.GONE
                            }
                        }
                        .start()
                }
            }
        }

        listTopOverlay?.let { overlay ->
            val lp = overlay.layoutParams
            val targetH = computeOverlayHeight()
            if (lp != null && lp.height != targetH) {
                lp.height = targetH
                overlay.requestLayout()
            }
        }

        listView?.let { rv ->
            val topPadInset = if (insetTop > 0) insetTop else AndroidUtilities.statusBarHeight
            val extraTop = if (tabsVisible) dp(48f) else dp(4f)
            BaseFragmentSimpleGlass.setListViewParams(
                rv,
                topPadInset,
                insetBottom,
                ActionBar.getCurrentActionBarHeight() + extraTop,
                dp(12f)
            )
        }
        glassEngine.invalidate()
    }

    private fun showMenu(anchorView: View? = null) {
        val anchor = anchorView ?: simpleActionBar?.menu ?: otherItem ?: return
        val o = ItemOptions.makeOptions(this, anchor, true)

        val sort = o.makeSwipeback()
        sort.add(R.drawable.ic_ab_back, getString(R.string.Back), o::closeSwipeback)
        sort.addGap()
        val currentOrder = effectiveSortOrder
        SORT_TITLES.forEachIndexed { order, titleRes ->
            if (order == PluginsUiLogic.CATALOG_SORT_POPULAR && isGitRepository) {
                return@forEachIndexed
            }
            sort.addChecked(currentOrder == order, getString(titleRes)) {
                o.dismiss()
                setSortOrder(order)
            }
        }

        o.add(R.drawable.mirrly_plugin_sort, getString(R.string.SortBy), getString(SORT_TITLES.getOrElse(currentOrder) { SORT_TITLES[0] })) {
            o.openSwipeback(sort)
        }
        o.last?.setRightIcon(R.drawable.msg_arrowright)
        o.addGap()
        o.add(R.drawable.msg_retry, getString(R.string.Refresh)) { refresh() }
        if (!isGitRepository) {
            o.add(R.drawable.msg_channel, getString(R.string.OpenChannel2)) {
                presentFragment(ChatActivity.of(-repositoryId))
            }
        } else {
            repository?.url?.let { GitPluginRepository.getWebUrl(it, repository?.homepage) }?.let { webUrl ->
                o.add(R.drawable.msg_openin, getString(R.string.PluginCatalogOpenRepository)) {
                    Browser.openUrl(parentActivity, webUrl)
                }
            }
        }
        repositoryLink()?.let { link ->
            o.add(R.drawable.msg_share, getString(R.string.ShareLink)) {
                MirrlyUiKit.showShareLinkAlert(
                    this,
                    link,
                    R.string.PluginRepositoryLinkToSavedMessages,
                    R.string.PluginRepositoryLinkToUser,
                    R.string.PluginRepositoryLinkToChats
                )
            }
            o.add(R.drawable.msg_copy, getString(R.string.CopyLink)) {
                if (AndroidUtilities.addToClipboard(link)) {
                    BulletinFactory.of(this).createCopyBulletin(getString(R.string.LinkCopied)).show()
                }
            }
        }

        o.setBlur(true)
        o.setGravity(if (LocaleController.isRTL) Gravity.LEFT else Gravity.RIGHT)
        o.show()
    }

    private val effectiveSortOrder: Int
        get() = PluginsUiLogic.normalizeCatalogSortOrder(sortOrder, isGitRepository)

    private fun setSortOrder(order: Int) {
        val normalized = PluginsUiLogic.normalizeCatalogSortOrder(order, isGitRepository)
        if (effectiveSortOrder == normalized) {
            return
        }
        sortOrder = normalized
        PluginCatalogController.sortOrder = normalized
        sortedPlugins = sortPlugins(plugins)
        universalAdapter?.update(true)
        listView?.scrollToPosition(0)
    }

    private fun sortPlugins(source: List<CatalogPlugin>): List<CatalogPlugin> = when (effectiveSortOrder) {
        PluginsUiLogic.CATALOG_SORT_POPULAR -> source.sortedByDescending { it.views }
        PluginsUiLogic.CATALOG_SORT_NEWEST -> source.sortedByDescending { it.publishedAt }
        PluginsUiLogic.CATALOG_SORT_NAME -> source.sortedBy { (it.metadata?.name ?: it.fileName).lowercase() }
        else -> source
    }

    private fun updateTabs(animated: Boolean) {
        val view = filterTabsView ?: return
        val present = PluginCategory.entries.filter { category -> plugins.any { category in it.categories } }
        if (selectedCategory !in present) {
            selectedCategory = null
        }
        val categories = if (present.isEmpty()) emptyList() else listOf(null) + present
        if (categories != tabCategories) {
            tabCategories = categories
            view.removeTabs()
            categories.forEachIndexed { index, category ->
                if (category == null) {
                    view.addTab(index, 0, getString(R.string.FilterAllChatsShort), false, false, false)
                } else {
                    view.addTab(index, category.ordinal + 1, getString(category.titleRes), false, false, false)
                }
            }
            view.selectTabWithStableId(selectedCategory?.let { it.ordinal + 1 } ?: 0)
            view.finishAddingTabs(animated)
        }
        val shouldShowTabs = categories.isNotEmpty() && !searching
        if (tabsVisible != shouldShowTabs) {
            tabsVisible = shouldShowTabs
            updateChromeLayout(animated)
        }
    }

    override fun onFragmentCreate(): Boolean {
        notificationCenter.addObserver(this, NotificationCenter.pluginCatalogUpdated)
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.pluginsUpdated)
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.pluginSettingsRegistered)
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.pluginSettingsUnregistered)
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme)
        reloadCatalog()
        controller.loadRepositories { repositories ->
            repository = repositories.firstOrNull { it.repositoryId == repositoryId }
            updateList(false)
        }
        controller.syncRepository(repositoryId, force = false, loadMetadata = true)
        return super.onFragmentCreate()
    }

    override fun onFragmentDestroy() {
        notificationCenter.removeObserver(this, NotificationCenter.pluginCatalogUpdated)
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.pluginsUpdated)
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.pluginSettingsRegistered)
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.pluginSettingsUnregistered)
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme)
        super.onFragmentDestroy()
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        when (id) {
            NotificationCenter.pluginCatalogUpdated -> {
                if (args.getOrNull(0) == repositoryId) {
                    reloadCatalog()
                }
            }
            NotificationCenter.pluginsUpdated,
            NotificationCenter.pluginSettingsRegistered,
            NotificationCenter.pluginSettingsUnregistered -> updateList(true)
            NotificationCenter.didSetNewTheme -> {
                filterTabsView?.updateColors()
                listView?.let { rv ->
                    universalAdapter?.updateWithoutNotify()
                    for (i in 0 until rv.childCount) {
                        val child = rv.getChildAt(i)
                        if (child is Theme.Colorable) {
                            child.updateColors()
                        }
                    }
                    rv.invalidate()
                }
                glassEngine.invalidate()
            }
        }
    }

    private fun reloadCatalog() {
        controller.loadCatalog(repositoryId) { result ->
            plugins = result
            sortedPlugins = sortPlugins(result)
            val firstLoad = !loaded
            loaded = true
            updateList(!firstLoad)
            if (firstLoad) {
                resumeDelayedFragmentAnimation()
            }
        }
    }

    override fun needDelayOpenAnimation(): Boolean = true

    private fun refresh() {
        if (refreshing) {
            return
        }
        refreshing = true
        updateHeader(animated = true)
        controller.syncRepository(repositoryId, force = true, loadMetadata = true) { changed ->
            refreshing = false
            if (fragmentView == null) {
                return@syncRepository
            }
            updateHeader(animated = true)
            val bulletin = when {
                changed == null -> BulletinFactory.of(this).createSimpleBulletin(R.raw.error, getString(R.string.PluginCatalogRefreshFailed))
                changed == 0 -> BulletinFactory.of(this).createSimpleBulletin(R.raw.done, getString(R.string.PluginCatalogUpToDate))
                else -> BulletinFactory.of(this).createSimpleBulletin(R.raw.done, LocaleController.formatPluralString("PluginCatalogNewVersions", changed))
            }
            bulletin.show()
        }
    }

    private fun repositoryLink(): String? {
        val repository = repository ?: return null
        val username = messagesController.getChat(repositoryId)?.let(ChatObject::getPublicUsername) ?: repository.username
        return PluginRepositoryLinks.build(repository, username)
    }

    private fun updateHeader(animated: Boolean) {
        val bar = simpleActionBar ?: return
        bar.setTitle(getCatalogTitle())
        val category = selectedCategory
        val count = if (category == null) plugins.size else plugins.count { category in it.categories }
        val subtitle = if (loaded && !refreshing) {
            LocaleController.formatPluralString("PluginCatalogPlugins", count)
        } else {
            getString(R.string.PluginCatalogUpdating)
        }
        if (animated) {
            bar.setSubtitleAnimated(subtitle)
        } else {
            bar.setSubtitle(subtitle)
        }
    }

    private fun updateList(animated: Boolean = true) {
        if (fragmentView != null) {
            updateTabs(animated)
            updateHeader(animated)
            universalAdapter?.update(animated)
        }
    }

    private val cardDelegate = object : CatalogPluginCellDelegate {
        override fun onToggleExpand(plugin: CatalogPlugin) {
            if (expandedEntryIds.contains(plugin.entryId)) {
                expandedEntryIds.remove(plugin.entryId)
            } else {
                expandedEntryIds.add(plugin.entryId)
            }
            universalAdapter?.update(true)
        }

        override fun onToggleDescription(plugin: CatalogPlugin) {
            if (expandedDescEntryIds.contains(plugin.entryId)) {
                expandedDescEntryIds.remove(plugin.entryId)
            } else {
                expandedDescEntryIds.add(plugin.entryId)
            }
            universalAdapter?.update(true)
        }

        override fun onInstallOrUpdate(plugin: CatalogPlugin) {
            downloadAndOpenInstallSheet(plugin)
        }

        override fun onOpenDetails(plugin: CatalogPlugin) {
            downloadAndOpenInstallSheet(plugin)
        }

        override fun onOpenSettings(plugin: Plugin) {
            presentFragment(PluginSettingsActivity(plugin))
        }

        override fun onOpenSource(plugin: CatalogPlugin) {
            openPluginSource(plugin)
        }

        override fun onLongPress(plugin: CatalogPlugin, anchorView: View) {
            showPluginOptions(plugin, anchorView)
        }

        override fun onDelete(plugin: Plugin) {
            confirmDelete(plugin)
        }
    }

    private fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val detailsAvailable = controller.isMetadataAvailable()
        val category = selectedCategory?.takeIf { !searching }
        val filtered = filterByQuery(sortedPlugins).filter { category == null || category in it.categories }
        val visible = if (detailsAvailable) filtered.filter { !it.isPending } else filtered
        val skeletons = if (detailsAvailable && !searching && category == null) min(filtered.count { it.isPending }, MAX_SKELETONS) else 0

        if (visible.isEmpty() && skeletons == 0) {
            if (!searching && (!loaded || controller.isSyncing(repositoryId))) {
                items.add(
                    CatalogSortBarCell.Factory.of(
                        SORT_BAR_ID,
                        getString(R.string.PluginCatalogAllPlugins),
                        0,
                        effectiveSortOrder,
                        isGitRepository,
                        { setSortOrder(PluginsUiLogic.nextCatalogQuickSortOrder(effectiveSortOrder, isGitRepository)) },
                        { anchor -> showMenu(anchor) }
                    )
                )
                addSkeletons(items, MAX_SKELETONS)
            } else {
                val topOffset = dp(if (searching) 74f else 118f)
                items.add(UItem.asFullscreenCustom(getEmptyView(), topOffset, true).setTransparent(true))
            }
            return
        }

        val barTitle = category?.let { getString(it.titleRes) } ?: getString(R.string.PluginCatalogAllPlugins)
        items.add(
            CatalogSortBarCell.Factory.of(
                SORT_BAR_ID,
                barTitle,
                visible.size,
                effectiveSortOrder,
                isGitRepository,
                { setSortOrder(PluginsUiLogic.nextCatalogQuickSortOrder(effectiveSortOrder, isGitRepository)) },
                { anchor -> showMenu(anchor) }
            )
        )

        val states = visible.associateWith(::getState)
        val updates = if (searching) emptyList() else visible.filter { states[it] == CatalogPluginCell.STATE_UPDATE }
        if (updates.isNotEmpty()) {
            items.add(UItem.asHeader(getString(R.string.PluginCatalogUpdates)))
            updates.forEach { plugin ->
                items.add(createItem(plugin, CatalogPluginCell.STATE_UPDATE, detailsAvailable))
                items.add(UItem.asSpace(dp(6f)).setTransparent(true))
            }
        }
        val installed = if (searching) emptyList() else visible.filter { states[it] == CatalogPluginCell.STATE_INSTALLED }
        if (installed.isNotEmpty()) {
            items.add(UItem.asHeader(getString(R.string.PluginCatalogInstalled)))
            installed.forEach { plugin ->
                items.add(createItem(plugin, CatalogPluginCell.STATE_INSTALLED, detailsAvailable))
                items.add(UItem.asSpace(dp(6f)).setTransparent(true))
            }
        }
        val others = visible.filter { it !in updates && it !in installed }
        if (others.isNotEmpty() || skeletons > 0) {
            if (updates.isNotEmpty() || installed.isNotEmpty()) {
                items.add(UItem.asHeader(barTitle))
            }
            for (plugin in others) {
                items.add(createItem(plugin, states[plugin] ?: CatalogPluginCell.STATE_GET, detailsAvailable))
                items.add(UItem.asSpace(dp(6f)).setTransparent(true))
            }
            addSkeletons(items, skeletons)
        }
        if (!detailsAvailable && others.any { it.isPending }) {
            items.add(UItem.asShadow(getString(R.string.PluginCatalogEngineUnavailable)))
        }
    }

    private fun addSkeletons(items: ArrayList<UItem>, count: Int) {
        for (i in 0 until count) {
            items.add(CatalogPluginSkeletonCell.Factory.of(SKELETON_ID_START + i, i))
            items.add(UItem.asSpace(dp(6f)).setTransparent(true))
        }
    }

    private fun createItem(plugin: CatalogPlugin, state: Int, detailsAvailable: Boolean): UItem {
        val version = plugin.metadata?.takeIf { it.error == null }?.version
        val installed = plugin.pluginId?.let { PluginsController.getInstance().plugins[it] }
        val versionLabel = if (state == CatalogPluginCell.STATE_UPDATE && installed?.getVersion() != null && version != null) {
            LocaleUtils.replaceArrows(context, "${installed.getVersion()} -> $version", R.drawable.msg_mini_arrow_mediathin)
        } else {
            version
        }
        val isNew = state == CatalogPluginCell.STATE_GET && plugin.publishedAt >= connectionsManager.currentTime - NEW_PERIOD
        val hasSettings = installed != null && PluginsController.getInstance().hasPluginSettings(installed.getId())
        val model = CatalogPluginCell.CatalogPluginUiModel(
            state = state,
            versionLabel = versionLabel,
            isNew = isNew,
            loading = installing.contains(plugin.entryId),
            detailsAvailable = detailsAvailable,
            cardExpanded = expandedEntryIds.contains(plugin.entryId),
            descExpanded = expandedDescEntryIds.contains(plugin.entryId),
            isGit = isGitRepository,
            hasSettings = hasSettings,
            installedPlugin = installed,
        )
        return CatalogPluginCell.Factory.of(plugin, model, cardDelegate)
    }

    private fun confirmDelete(plugin: Plugin) {
        if (plugin.isNotResponding()) {
            PluginsWatchdog.showNotRespondingAlert(plugin)
            return
        }
        val dialog = AlertDialog.Builder(parentActivity, resourceProvider)
            .setTitle(getString(R.string.PluginDelete))
            .setMessage(AndroidUtilities.replaceTags(LocaleController.formatString(R.string.PluginDeleteInfo, plugin.getName())))
            .setPositiveButton(getString(R.string.Delete)) { _, _ ->
                PluginsController.getInstance().deletePlugin(plugin.getId()) { error ->
                    AndroidUtilities.runOnUIThread {
                        if (fragmentView == null || error == null) {
                            return@runOnUIThread
                        }
                        BulletinFactory.of(this).createSimpleBulletin(R.raw.error, error).show()
                    }
                }
            }
            .setNegativeButton(getString(R.string.Cancel), null)
            .create()
        showDialog(dialog)
        (dialog.getButton(DialogInterface.BUTTON_POSITIVE) as? TextView)?.setTextColor(Theme.getColor(Theme.key_text_RedBold, resourceProvider))
    }

    private fun filterByQuery(source: List<CatalogPlugin>): List<CatalogPlugin> {
        val text = query?.trim()?.lowercase()
        if (!searching || text.isNullOrEmpty()) {
            return source
        }
        return source.filter { plugin ->
            val metadata = plugin.metadata
            listOfNotNull(metadata?.name, metadata?.author, metadata?.description, plugin.fileName)
                .any { it.lowercase().contains(text) }
        }
    }

    private fun getState(plugin: CatalogPlugin): Int {
        val pluginId = plugin.pluginId ?: return CatalogPluginCell.STATE_GET
        val installed = PluginsController.getInstance().plugins[pluginId] ?: return CatalogPluginCell.STATE_GET
        val catalogVersion = plugin.metadata?.version?.let { VERSION_NUMBER.find(it)?.value } ?: return CatalogPluginCell.STATE_INSTALLED
        val installedVersion = installed.getVersion()?.let { VERSION_NUMBER.find(it)?.value } ?: return CatalogPluginCell.STATE_INSTALLED
        val newer = try {
            AppUtils.compareVersionValues(catalogVersion, installedVersion) > 0
        } catch (_: NumberFormatException) {
            false
        }
        return if (newer) CatalogPluginCell.STATE_UPDATE else CatalogPluginCell.STATE_INSTALLED
    }

    private fun getEmptyView(): EmptyPluginsView {
        val view = emptyView ?: EmptyPluginsView(context, resourceProvider).also { emptyView = it }
        val hasFilter = searching || selectedCategory != null
        view.setLottie(if (hasFilter) R.raw.utyan_empty else R.raw.utyan_private)
        view.setText(getString(if (hasFilter) R.string.PluginsNotFound else R.string.PluginCatalogEmpty))
        if (hasFilter) {
            view.setButton(getString(R.string.MirrlyCatalogResetFilter)) {
                selectedCategory = null
                if (searching) {
                    simpleActionBar?.closeSearchField()
                } else {
                    filterTabsView?.selectTabWithStableId(0)
                    updateHeader(animated = true)
                    universalAdapter?.update(true)
                }
            }
        } else {
            view.setButton(null, null)
        }
        return view
    }

    private fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        val plugin = item.`object` as? CatalogPlugin ?: return
        downloadAndOpenInstallSheet(plugin)
    }

    private fun onLongClick(item: UItem, view: View, position: Int, x: Float, y: Float): Boolean {
        val plugin = item.`object` as? CatalogPlugin ?: return false
        return showPluginOptions(plugin, view)
    }

    private fun showPluginOptions(plugin: CatalogPlugin, anchorView: View): Boolean {
        val installed = plugin.pluginId?.let { PluginsController.getInstance().plugins[it] }
        ItemOptions.makeOptions(this, anchorView).apply {
            add(R.drawable.mirrly_plugin_download, getString(R.string.MirrlyCatalogDetailsAction)) {
                downloadAndOpenInstallSheet(plugin)
            }
            if (!isGitRepository) {
                add(R.drawable.msg_message, getString(R.string.ViewInChat)) {
                    presentFragment(ChatActivity.of(-repositoryId, plugin.entryId))
                }
            } else {
                repository?.url?.let { GitPluginRepository.getWebUrl(it, repository?.homepage) }?.let { webUrl ->
                    add(R.drawable.msg_openin, getString(R.string.PluginCatalogOpenRepository)) {
                        Browser.openUrl(parentActivity, webUrl)
                    }
                }
            }
            if (installed != null && PluginsController.getInstance().hasPluginSettings(installed.getId())) {
                add(R.drawable.msg_settings, getString(R.string.MirrlyPluginsActionSettings)) {
                    presentFragment(PluginSettingsActivity(installed))
                }
            }
            if (installed != null) {
                add(R.drawable.msg_delete, getString(R.string.PluginDelete), true) {
                    confirmDelete(installed)
                }
            }
            listView?.let { setScrimViewBackground(it.getClipBackground(anchorView)) }
            setGravity(if (LocaleController.isRTL) Gravity.LEFT else Gravity.RIGHT)
            setBlur(true)
            show()
        }
        return true
    }

    private fun openPluginSource(plugin: CatalogPlugin) {
        if (!isGitRepository) {
            presentFragment(ChatActivity.of(-repositoryId, plugin.entryId))
        } else {
            repository?.url?.let { GitPluginRepository.getWebUrl(it, repository?.homepage) }?.let { webUrl ->
                Browser.openUrl(parentActivity, webUrl)
            }
        }
    }

    private fun downloadAndOpenInstallSheet(plugin: CatalogPlugin) {
        if (!requested.add(plugin.entryId)) {
            return
        }
        val showProgress = Runnable {
            installing.add(plugin.entryId)
            updateList(true)
        }
        AndroidUtilities.runOnUIThread(showProgress, PROGRESS_DELAY)
        controller.downloadPlugin(plugin) { file, messageObject ->
            AndroidUtilities.cancelRunOnUIThread(showProgress)
            requested.remove(plugin.entryId)
            if (fragmentView == null) {
                return@downloadPlugin
            }
            if (installing.remove(plugin.entryId)) {
                updateList(true)
            }
            if (file == null) {
                BulletinFactory.of(this).createSimpleBulletin(
                    R.raw.error,
                    LocaleController.formatString(R.string.PluginCatalogDownloadFailed, plugin.fileName),
                ).show()
                return@downloadPlugin
            }
            if (messageObject != null) {
                PluginsController.getInstance().showInstallDialog(this, messageObject, file.absolutePath)
            } else {
                PluginsController.getInstance().showInstallDialog(this, file.absolutePath)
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
        private const val SEARCH_ITEM_ID = 0
        private const val OTHER_ITEM_ID = 3
        private const val SORT_BAR_ID = 50
        private const val SKELETON_ID_START = 100
        private const val MAX_SKELETONS = 4
        private const val PROGRESS_DELAY = 300L
        private val SORT_TITLES = intArrayOf(
            R.string.PluginCatalogSortUpdated,
            R.string.PluginCatalogSortPopular,
            R.string.PluginCatalogSortNewest,
            R.string.PluginCatalogSortName,
        )
        private val VERSION_NUMBER = Regex("\\d+(?:\\.\\d+)*")
        private const val NEW_PERIOD = 24 * 60 * 60
    }
}
