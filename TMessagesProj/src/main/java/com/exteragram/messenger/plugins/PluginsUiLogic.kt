package com.exteragram.messenger.plugins

import java.util.Locale

/**
 * Pure JVM sorting, accordion expansion, and blocker-redirect logic for the MirrlyGram plugins UI.
 */
object PluginsUiLogic {
    const val SORT_BY_NAME = 0
    const val SORT_ENABLED_FIRST = 1
    const val SORT_ISSUES_FIRST = 2

    const val CATALOG_SORT_UPDATED = 0
    const val CATALOG_SORT_POPULAR = 1
    const val CATALOG_SORT_NEWEST = 2
    const val CATALOG_SORT_NAME = 3

    @JvmStatic
    fun normalizeCatalogSortOrder(sortOrder: Int, isGitRepository: Boolean): Int {
        val order = when (sortOrder) {
            CATALOG_SORT_POPULAR -> if (isGitRepository) CATALOG_SORT_UPDATED else CATALOG_SORT_POPULAR
            CATALOG_SORT_NEWEST -> CATALOG_SORT_NEWEST
            CATALOG_SORT_NAME -> CATALOG_SORT_NAME
            else -> CATALOG_SORT_UPDATED
        }
        return order
    }

    /**
     * Cycles the catalog sort pill smoothly cleanly across modes supported by the repository type.
     */
    @JvmStatic
    fun nextCatalogQuickSortOrder(currentOrder: Int, isGitRepository: Boolean): Int =
        when (normalizeCatalogSortOrder(currentOrder, isGitRepository)) {
            CATALOG_SORT_UPDATED -> if (isGitRepository) CATALOG_SORT_NEWEST else CATALOG_SORT_POPULAR
            CATALOG_SORT_POPULAR -> CATALOG_SORT_NEWEST
            CATALOG_SORT_NEWEST -> CATALOG_SORT_NAME
            else -> CATALOG_SORT_UPDATED
        }

    enum class BlockerRedirectTarget {
        NONE,
        ENABLE_ENGINE,
        UNKNOWN_SOURCES,
        SAFE_MODE
    }

    data class SortablePluginEntry<T>(
        val value: T,
        val id: String,
        val name: String,
        val enabled: Boolean,
        val hasIssue: Boolean
    )

    @JvmStatic
    fun normalizeSortOrder(sortOrder: Int): Int = when (sortOrder) {
        SORT_ENABLED_FIRST -> SORT_ENABLED_FIRST
        SORT_ISSUES_FIRST -> SORT_ISSUES_FIRST
        else -> SORT_BY_NAME
    }

    /**
     * One-tap cycle for the quick sort pill: switches to "Enabled first" from any other mode,
     * or returns to "By name" when already in "Enabled first".
     */
    @JvmStatic
    fun nextQuickSortOrder(currentOrder: Int): Int = when (normalizeSortOrder(currentOrder)) {
        SORT_ENABLED_FIRST -> SORT_BY_NAME
        else -> SORT_ENABLED_FIRST
    }

    /**
     * Orders pinned entries before unpinned entries, applying [sortOrder] deterministically inside each partition.
     */
    @JvmStatic
    fun <T> sortPlugins(
        entries: List<SortablePluginEntry<T>>,
        pinnedIds: Set<String>,
        sortOrder: Int
    ): List<T> {
        if (entries.isEmpty()) return emptyList()
        val mode = normalizeSortOrder(sortOrder)
        val comparator = Comparator<SortablePluginEntry<T>> { a, b ->
            val aPinned = pinnedIds.contains(a.id)
            val bPinned = pinnedIds.contains(b.id)
            if (aPinned != bPinned) {
                return@Comparator if (aPinned) -1 else 1
            }
            when (mode) {
                SORT_ENABLED_FIRST -> {
                    if (a.enabled != b.enabled) {
                        return@Comparator if (a.enabled) -1 else 1
                    }
                    if (a.hasIssue != b.hasIssue) {
                        return@Comparator if (a.hasIssue) 1 else -1
                    }
                }
                SORT_ISSUES_FIRST -> {
                    if (a.hasIssue != b.hasIssue) {
                        return@Comparator if (a.hasIssue) -1 else 1
                    }
                    if (a.enabled != b.enabled) {
                        return@Comparator if (a.enabled) -1 else 1
                    }
                }
            }
            val nameCmp = a.name.lowercase(Locale.ROOT).compareTo(b.name.lowercase(Locale.ROOT))
            if (nameCmp != 0) nameCmp else a.id.compareTo(b.id)
        }
        return entries.sortedWith(comparator).map { it.value }
    }

    /**
     * Computes updated expanded-card IDs respecting single-open accordion preference.
     */
    @JvmStatic
    fun toggleCardExpanded(
        currentExpanded: Set<String>,
        pluginId: String,
        singleExpandMode: Boolean
    ): Set<String> {
        if (currentExpanded.contains(pluginId)) {
            return currentExpanded - pluginId
        }
        return if (singleExpandMode) {
            setOf(pluginId)
        } else {
            currentExpanded + pluginId
        }
    }

    @JvmStatic
    fun toggleDescriptionExpanded(
        currentExpandedDesc: Set<String>,
        pluginId: String
    ): Set<String> {
        return if (currentExpandedDesc.contains(pluginId)) {
            currentExpandedDesc - pluginId
        } else {
            currentExpandedDesc + pluginId
        }
    }

    /**
     * Resolves the highest-priority blocking setting that prevents installing or running a plugin.
     */
    @JvmStatic
    fun resolveInstallBlocker(
        pluginsEngine: Boolean,
        trustedSource: Boolean,
        pluginsUnknownSources: Boolean,
        pluginsSafeMode: Boolean,
        hasCustomBlock: Boolean
    ): BlockerRedirectTarget {
        if (!pluginsEngine) {
            return BlockerRedirectTarget.ENABLE_ENGINE
        }
        if (!trustedSource && !pluginsUnknownSources) {
            return BlockerRedirectTarget.UNKNOWN_SOURCES
        }
        if (pluginsSafeMode && !hasCustomBlock) {
            return BlockerRedirectTarget.SAFE_MODE
        }
        return BlockerRedirectTarget.NONE
    }
}
