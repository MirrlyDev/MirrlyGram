/*
 * This is the source code of exteraGram for Android, adapted for MirrlyGram V2.
 * Copyright @exteraGram, 2022-2026.
 */

package com.exteragram.messenger

import android.content.Context
import android.content.SharedPreferences
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.mirrly.MirrlyConfig

const val PLACEHOLDERS = "exteraGramPlaceholders"
const val CONFIG_NAME = "exteraconfig"

val preferences: SharedPreferences by lazy {
    ApplicationLoader.applicationContext.getSharedPreferences(CONFIG_NAME, Context.MODE_PRIVATE)
}

val editor: SharedPreferences.Editor
    get() = preferences.edit()

var pluginsEngine: Boolean
    get() = preferences.getBoolean("pluginsEngine", true)
    set(value) { preferences.edit().putBoolean("pluginsEngine", value).apply() }

var pluginsDevMode: Boolean
    get() = preferences.getBoolean("pluginsDevMode", false)
    set(value) { preferences.edit().putBoolean("pluginsDevMode", value).apply() }

var pluginsSafeMode: Boolean
    get() = preferences.getBoolean("pluginsSafeMode", false)
    set(value) { preferences.edit().putBoolean("pluginsSafeMode", value).apply() }

var pluginsCompactView: Boolean
    get() = preferences.getBoolean("pluginsCompactView", false)
    set(value) { preferences.edit().putBoolean("pluginsCompactView", value).apply() }

var pluginsPySdkAutoUpdate: Boolean
    get() = preferences.getBoolean("pluginsPySdkAutoUpdate", false)
    set(value) { preferences.edit().putBoolean("pluginsPySdkAutoUpdate", value).apply() }

var pluginsPySdkBetaVersions: Boolean
    get() = preferences.getBoolean("pluginsPySdkBetaVersions", false)
    set(value) { preferences.edit().putBoolean("pluginsPySdkBetaVersions", value).apply() }

var pluginsDisableArtOpts: Boolean
    get() = preferences.getBoolean("pluginsDisableArtOpts", false)
    set(value) { preferences.edit().putBoolean("pluginsDisableArtOpts", value).apply() }

var pluginsUnknownSources: Boolean
    get() = preferences.getBoolean("pluginsUnknownSources", false)
    set(value) { preferences.edit().putBoolean("pluginsUnknownSources", value).apply() }

var pluginsStaticAnalysis: Boolean
    get() = preferences.getBoolean("pluginsStaticAnalysis", true)
    set(value) { preferences.edit().putBoolean("pluginsStaticAnalysis", value).apply() }

var pluginsSortOrder: Int
    get() = preferences.getInt("pluginsSortOrder", 0)
    set(value) { preferences.edit().putInt("pluginsSortOrder", value).apply() }

var pinnedPlugins: Set<String>
    get() = preferences.getStringSet("pinnedPlugins", null)?.toSet() ?: emptySet()
    set(value) { preferences.edit().putStringSet("pinnedPlugins", HashSet(value)).apply() }

var sdkUpdateScheduleTimestamp: Long
    get() = preferences.getLong("sdkUpdateScheduleTimestamp", 0L)
    set(value) { preferences.edit().putLong("sdkUpdateScheduleTimestamp", value).apply() }

var sectionsSeparatedHeaders: Boolean = true

fun getAvatarCorners(size: Float, px: Boolean = false, forum: Boolean = false): Int = (size / 2f).toInt()

fun getSectionRadiusDp(): Int = 16

object ExteraConfig {
    const val PLACEHOLDERS = com.exteragram.messenger.PLACEHOLDERS

    val preferences: SharedPreferences get() = com.exteragram.messenger.preferences
    val editor: SharedPreferences.Editor get() = com.exteragram.messenger.editor

    @JvmStatic
    var pluginsEngine: Boolean
        get() = com.exteragram.messenger.pluginsEngine
        set(value) { com.exteragram.messenger.pluginsEngine = value }

    @JvmStatic
    var pluginsDevMode: Boolean
        get() = com.exteragram.messenger.pluginsDevMode
        set(value) { com.exteragram.messenger.pluginsDevMode = value }

    @JvmStatic
    var pluginsSafeMode: Boolean
        get() = com.exteragram.messenger.pluginsSafeMode
        set(value) { com.exteragram.messenger.pluginsSafeMode = value }

    @JvmStatic
    var pluginsCompactView: Boolean
        get() = com.exteragram.messenger.pluginsCompactView
        set(value) { com.exteragram.messenger.pluginsCompactView = value }

    @JvmStatic
    var pluginsPySdkAutoUpdate: Boolean
        get() = com.exteragram.messenger.pluginsPySdkAutoUpdate
        set(value) { com.exteragram.messenger.pluginsPySdkAutoUpdate = value }

    @JvmStatic
    var pluginsPySdkBetaVersions: Boolean
        get() = com.exteragram.messenger.pluginsPySdkBetaVersions
        set(value) { com.exteragram.messenger.pluginsPySdkBetaVersions = value }

    @JvmStatic
    var pluginsDisableArtOpts: Boolean
        get() = com.exteragram.messenger.pluginsDisableArtOpts
        set(value) { com.exteragram.messenger.pluginsDisableArtOpts = value }

    @JvmStatic
    var pluginsUnknownSources: Boolean
        get() = com.exteragram.messenger.pluginsUnknownSources
        set(value) { com.exteragram.messenger.pluginsUnknownSources = value }

    @JvmStatic
    var pluginsStaticAnalysis: Boolean
        get() = com.exteragram.messenger.pluginsStaticAnalysis
        set(value) { com.exteragram.messenger.pluginsStaticAnalysis = value }

    @JvmStatic
    var pinnedPlugins: Set<String>
        get() = com.exteragram.messenger.pinnedPlugins
        set(value) { com.exteragram.messenger.pinnedPlugins = value }

    @JvmStatic
    var pluginsSortOrder: Int
        get() = com.exteragram.messenger.pluginsSortOrder
        set(value) { com.exteragram.messenger.pluginsSortOrder = value }

    @JvmStatic
    fun getEnableAdBlock(): Boolean = MirrlyConfig.isAdBlockEnabled()

    @JvmStatic
    fun setEnableAdBlock(value: Boolean) { MirrlyConfig.setAdBlockEnabled(value) }

    @JvmStatic
    fun getMessageExportWatermark(): Boolean = MirrlyConfig.isMessageExportWatermarkEnabled()

    @JvmStatic
    fun setMessageExportWatermark(value: Boolean) { MirrlyConfig.setMessageExportWatermarkEnabled(value) }

    @JvmStatic
    fun getMessageExportAuthors(): Boolean = MirrlyConfig.isMessageExportAuthorsEnabled()

    @JvmStatic
    fun setMessageExportAuthors(value: Boolean) { MirrlyConfig.setMessageExportAuthorsEnabled(value) }

    @JvmStatic
    fun getMessageExportTime(): Boolean = MirrlyConfig.isMessageExportTimeEnabled()

    @JvmStatic
    fun setMessageExportTime(value: Boolean) { MirrlyConfig.setMessageExportTimeEnabled(value) }

    @JvmStatic
    fun getMessageExportSource(): Boolean = MirrlyConfig.isMessageExportSourceEnabled()

    @JvmStatic
    fun setMessageExportSource(value: Boolean) { MirrlyConfig.setMessageExportSourceEnabled(value) }

    @JvmStatic
    fun setUpdateScheduleTimestamp(value: Long) {
        editor.putLong("updateScheduleTimestamp", value).apply()
    }

    @JvmStatic
    fun getUpdateScheduleTimestamp(): Long = preferences.getLong("updateScheduleTimestamp", 0L)

    @JvmStatic
    fun init() {
        startServices()
    }
}
