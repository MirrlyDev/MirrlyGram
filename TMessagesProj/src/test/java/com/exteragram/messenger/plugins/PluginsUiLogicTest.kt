package com.exteragram.messenger.plugins

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginsUiLogicTest {

    private fun entry(
        id: String,
        name: String,
        enabled: Boolean = false,
        hasIssue: Boolean = false
    ) = PluginsUiLogic.SortablePluginEntry(id, id, name, enabled, hasIssue)

    @Test
    fun sortByNamePlacesPinnedFirstThenAlphabeticalIgnoringCase() {
        val items = listOf(
            entry("b", "beta", enabled = true),
            entry("a", "Alpha", enabled = false),
            entry("c", "charlie", enabled = false),
            entry("z", "Zulu", enabled = true)
        )
        val sorted = PluginsUiLogic.sortPlugins(items, setOf("c"), PluginsUiLogic.SORT_BY_NAME)
        assertEquals(listOf("c", "a", "b", "z"), sorted)
    }

    @Test
    fun sortEnabledFirstMovesActivePluginsToTopInPinnedAndUnpinned() {
        val items = listOf(
            entry("p_off", "PinOff", enabled = false),
            entry("p_on", "PinOn", enabled = true),
            entry("a_off", "Alpha", enabled = false),
            entry("z_on", "Zulu", enabled = true),
            entry("b_on", "Beta", enabled = true),
            entry("m_off", "Mid", enabled = false)
        )
        val sorted = PluginsUiLogic.sortPlugins(
            items,
            setOf("p_off", "p_on"),
            PluginsUiLogic.SORT_ENABLED_FIRST
        )
        assertEquals(listOf("p_on", "p_off", "b_on", "z_on", "a_off", "m_off"), sorted)
    }

    @Test
    fun sortIssuesFirstPlacesBrokenThenEnabledThenRest() {
        val items = listOf(
            entry("ok_off", "Alpha", enabled = false, hasIssue = false),
            entry("err_a", "Zebra", enabled = false, hasIssue = true),
            entry("ok_on", "Beta", enabled = true, hasIssue = false),
            entry("err_b", "Delta", enabled = false, hasIssue = true)
        )
        val sorted = PluginsUiLogic.sortPlugins(items, emptySet(), PluginsUiLogic.SORT_ISSUES_FIRST)
        assertEquals(listOf("err_b", "err_a", "ok_on", "ok_off"), sorted)
    }

    @Test
    fun quickSortToggleAlwaysReachesEnabledFirstInOneTap() {
        assertEquals(PluginsUiLogic.SORT_ENABLED_FIRST, PluginsUiLogic.nextQuickSortOrder(PluginsUiLogic.SORT_BY_NAME))
        assertEquals(PluginsUiLogic.SORT_BY_NAME, PluginsUiLogic.nextQuickSortOrder(PluginsUiLogic.SORT_ENABLED_FIRST))
        assertEquals(PluginsUiLogic.SORT_ENABLED_FIRST, PluginsUiLogic.nextQuickSortOrder(PluginsUiLogic.SORT_ISSUES_FIRST))
    }

    @Test
    fun accordionExpansionRespectsSingleExpandMode() {
        val multi = PluginsUiLogic.toggleCardExpanded(setOf("p1"), "p2", singleExpandMode = false)
        assertEquals(setOf("p1", "p2"), multi)

        val single = PluginsUiLogic.toggleCardExpanded(setOf("p1"), "p2", singleExpandMode = true)
        assertEquals(setOf("p2"), single)

        val collapsed = PluginsUiLogic.toggleCardExpanded(single, "p2", singleExpandMode = true)
        assertTrue(collapsed.isEmpty())
    }

    @Test
    fun descriptionExpansionTogglesPerPluginIndependently() {
        val opened = PluginsUiLogic.toggleDescriptionExpanded(emptySet(), "p1")
        assertTrue(opened.contains("p1"))
        val closed = PluginsUiLogic.toggleDescriptionExpanded(opened, "p1")
        assertFalse(closed.contains("p1"))
    }

    @Test
    fun resolveInstallBlockerPrioritizesBlockingSettingsAccurately() {
        assertEquals(
            PluginsUiLogic.BlockerRedirectTarget.ENABLE_ENGINE,
            PluginsUiLogic.resolveInstallBlocker(false, trustedSource = true, pluginsUnknownSources = true, pluginsSafeMode = true, hasCustomBlock = false)
        )
        assertEquals(
            PluginsUiLogic.BlockerRedirectTarget.UNKNOWN_SOURCES,
            PluginsUiLogic.resolveInstallBlocker(true, trustedSource = false, pluginsUnknownSources = false, pluginsSafeMode = true, hasCustomBlock = false)
        )
        assertEquals(
            PluginsUiLogic.BlockerRedirectTarget.SAFE_MODE,
            PluginsUiLogic.resolveInstallBlocker(true, trustedSource = true, pluginsUnknownSources = false, pluginsSafeMode = true, hasCustomBlock = false)
        )
        assertEquals(
            PluginsUiLogic.BlockerRedirectTarget.NONE,
            PluginsUiLogic.resolveInstallBlocker(true, trustedSource = false, pluginsUnknownSources = true, pluginsSafeMode = false, hasCustomBlock = false)
        )
    }

    @Test
    fun catalogSortCyclesRespectGitPopularExclusion() {
        assertEquals(PluginsUiLogic.CATALOG_SORT_POPULAR, PluginsUiLogic.nextCatalogQuickSortOrder(PluginsUiLogic.CATALOG_SORT_UPDATED, isGitRepository = false))
        assertEquals(PluginsUiLogic.CATALOG_SORT_NEWEST, PluginsUiLogic.nextCatalogQuickSortOrder(PluginsUiLogic.CATALOG_SORT_POPULAR, isGitRepository = false))
        assertEquals(PluginsUiLogic.CATALOG_SORT_NAME, PluginsUiLogic.nextCatalogQuickSortOrder(PluginsUiLogic.CATALOG_SORT_NEWEST, isGitRepository = false))
        assertEquals(PluginsUiLogic.CATALOG_SORT_UPDATED, PluginsUiLogic.nextCatalogQuickSortOrder(PluginsUiLogic.CATALOG_SORT_NAME, isGitRepository = false))

        assertEquals(PluginsUiLogic.CATALOG_SORT_UPDATED, PluginsUiLogic.normalizeCatalogSortOrder(PluginsUiLogic.CATALOG_SORT_POPULAR, isGitRepository = true))
        assertEquals(PluginsUiLogic.CATALOG_SORT_NEWEST, PluginsUiLogic.nextCatalogQuickSortOrder(PluginsUiLogic.CATALOG_SORT_UPDATED, isGitRepository = true))
        assertEquals(PluginsUiLogic.CATALOG_SORT_NAME, PluginsUiLogic.nextCatalogQuickSortOrder(PluginsUiLogic.CATALOG_SORT_NEWEST, isGitRepository = true))
        assertEquals(PluginsUiLogic.CATALOG_SORT_UPDATED, PluginsUiLogic.nextCatalogQuickSortOrder(PluginsUiLogic.CATALOG_SORT_NAME, isGitRepository = true))
    }
}
