/*

 This is the source code of exteraGram for Android.

 We do not and cannot prevent the use of our code,
 but be respectful and credit the original author.

 Copyright @exteraGram, 2022-2026

 Licensed under the GNU GPL v. 3 or later, with the additional terms
 in ADDITIONAL_TERMS.md at the root of the repository.

*/

package com.exteragram.messenger.plugins.ui

import android.content.Intent
import android.text.Html
import android.text.Spannable
import android.text.SpannableString
import android.view.View
import androidx.core.content.edit
import androidx.recyclerview.widget.LinearLayoutManager
import com.exteragram.messenger.plugins.PluginsController
import com.exteragram.messenger.plugins.PythonPluginsEngine
import com.exteragram.messenger.plugins.analyzer.AnalyzerUpdate
import com.exteragram.messenger.plugins.analyzer.AnalyzerUpdater
import com.exteragram.messenger.plugins.analyzer.PluginAnalyzer
import com.exteragram.messenger.plugins.catalog.PluginCatalogController
import com.exteragram.messenger.plugins.ui.components.UnknownSourcesBottomSheet
import com.exteragram.messenger.pluginsCompactView
import com.exteragram.messenger.pluginsDevMode
import com.exteragram.messenger.pluginsDisableArtOpts
import com.exteragram.messenger.pluginsEngine
import com.exteragram.messenger.pluginsPySdkAutoUpdate
import com.exteragram.messenger.pluginsPySdkBetaVersions
import com.exteragram.messenger.pluginsSafeMode
import com.exteragram.messenger.pluginsStaticAnalysis
import com.exteragram.messenger.pluginsUnknownSources
import com.exteragram.messenger.security.SensitiveRequestSwitch
import com.exteragram.messenger.utils.text.LocaleUtils
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.browser.Browser
import org.telegram.ui.Cells.TextCell
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.MirrlyBaseSettingsFragment
import org.telegram.ui.MirrlyUiKit

class PluginsInfoActivity @JvmOverloads constructor(
    private val targetItem: PreferenceItem? = null,
    private val onTargetResolved: (() -> Unit)? = null,
) : MirrlyBaseSettingsFragment(), NotificationCenter.NotificationCenterDelegate {

    enum class PreferenceItem {
        DEVELOPER_MODE,
        COMPACT_VIEW,
        SAFE_MODE,
        SDK_AUTO_UPDATE,
        SDK_BETA_VERSIONS,
        CHECK_SDK_UPDATES,
        RESTORE_SDK_FROM_APK,
        DOCUMENTATION,
        TRUSTED_PLUGINS,
        PLUGINS_DISABLE_ART_OPTS,
        SDK_HEADER,
        UNKNOWN_SOURCES,
        STATIC_ANALYSIS,
        SENSITIVE_REQUESTS,
        CHECK_ANALYZER_UPDATES,
        EXTERA_CHANNEL,
        EXTERA_CHAT,
        EXTERA_PLUGINS;

        fun getId(): Int = ordinal + 1
    }

    private var analyzerVersion: String? = null
    private var analyzerUpdatePending = false
    private var didScrollToTarget = false
    private var initialUnknownSources = false
    private var initialSafeMode = false
    private var didInvokeResolved = false

    override fun getScreenTitle(): CharSequence = getString(R.string.MirrlyPluginsSystemSettings)

    override fun onFragmentCreate(): Boolean {
        initialUnknownSources = pluginsUnknownSources
        initialSafeMode = pluginsSafeMode
        NotificationCenter.getGlobalInstance().apply {
            addObserver(this@PluginsInfoActivity, NotificationCenter.pluginsPySdkInfoChanged)
            addObserver(this@PluginsInfoActivity, NotificationCenter.pluginAnalyzerUpdateChanged)
        }
        PythonPluginsEngine.Updater.notifyWhenChangeStatus = true
        return super.onFragmentCreate()
    }

    override fun onResume() {
        super.onResume()
        refreshAnalyzerInfo()
        refreshHeroSubtitles(buildHeroSubtitles(), true)
        if (targetItem != null && !didScrollToTarget && listView != null) {
            didScrollToTarget = true
            listView.post {
                if (fragmentView == null || finishing || listView == null) return@post
                val targetId = targetItem.getId()
                val position = listView.findPositionByItemId(targetId)
                if (position >= 0) {
                    (listView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(
                        position,
                        AndroidUtilities.dp(116f),
                    )
                    listView.highlightRow { listView.findPositionByItemId(targetId) }
                }
            }
        }
    }

    override fun onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().apply {
            removeObserver(this@PluginsInfoActivity, NotificationCenter.pluginsPySdkInfoChanged)
            removeObserver(this@PluginsInfoActivity, NotificationCenter.pluginAnalyzerUpdateChanged)
        }
        PythonPluginsEngine.Updater.notifyWhenChangeStatus = false
        if (PythonPluginsEngine.Updater.status == 2 || PythonPluginsEngine.Updater.status == 5) {
            PythonPluginsEngine.Updater.status = 0
        }
        AnalyzerUpdater.clearResult()

        val resolved = when (targetItem) {
            PreferenceItem.UNKNOWN_SOURCES -> !initialUnknownSources && pluginsUnknownSources
            PreferenceItem.SAFE_MODE -> initialSafeMode && !pluginsSafeMode
            else -> false
        }
        if (resolved && !didInvokeResolved && onTargetResolved != null) {
            didInvokeResolved = true
            AndroidUtilities.runOnUIThread({ onTargetResolved.invoke() }, 200L)
        }
        super.onFragmentDestroy()
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        if (fragmentView == null || finishing) return
        when (id) {
            NotificationCenter.pluginsPySdkInfoChanged -> {
                refreshHeroSubtitles(buildHeroSubtitles(), true)
                listView?.adapter?.update(true)
            }
            NotificationCenter.pluginAnalyzerUpdateChanged -> {
                listView?.adapter?.update(true)
                if (AnalyzerUpdater.status != AnalyzerUpdater.Status.CHECKING &&
                    AnalyzerUpdater.status != AnalyzerUpdater.Status.LOADING
                ) {
                    refreshAnalyzerInfo()
                }
            }
        }
    }

    private fun buildHeroSubtitles(): Array<CharSequence> {
        val statusText = when {
            !pluginsEngine -> getString(R.string.MirrlyPluginsDisabledBanner)
            pluginsSafeMode -> getString(R.string.MirrlyPluginsSafeModeBanner)
            else -> "Python SDK: ${PythonPluginsEngine.Updater.getStateString()}"
        }
        return arrayOf(
            statusText,
            "Analyzer: ${analyzerSubtitle()}",
        )
    }

    private fun refreshAnalyzerInfo() {
        PluginAnalyzer.getUpdateInfo { version, pending ->
            if (fragmentView == null || finishing) return@getUpdateInfo
            if (analyzerVersion != version || analyzerUpdatePending != pending) {
                analyzerVersion = version
                analyzerUpdatePending = pending
                refreshHeroSubtitles(buildHeroSubtitles(), true)
                listView?.adapter?.update(true)
            }
        }
    }

    private fun analyzerSubtitle(): CharSequence {
        val version = analyzerVersion?.let { "v$it" }
        return when (AnalyzerUpdater.status) {
            AnalyzerUpdater.Status.CHECKING -> getString(R.string.CheckingForUpdates)
            AnalyzerUpdater.Status.LOADING -> getString(R.string.LoadingUpdate)
            AnalyzerUpdater.Status.FAILED -> getString(R.string.PluginComponentUpdateFailed)
            AnalyzerUpdater.Status.CURRENT, AnalyzerUpdater.Status.IDLE -> when {
                analyzerUpdatePending -> getString(R.string.PluginAnalyzerUpdatePending)
                AnalyzerUpdater.status == AnalyzerUpdater.Status.CURRENT ->
                    getString(R.string.LatestVersionInstalled) + (version?.let { " ($it)" } ?: "")
                else -> version ?: getString(R.string.PluginAnalyzerBundled)
            }
        }
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(
            MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                MirrlyUiKit.HeroSpec(
                    MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                    R.raw.utyan_gigagroup,
                    false,
                    getString(R.string.MirrlyPluginsSystemSettings),
                    buildHeroSubtitles(),
                    getString(R.string.MirrlyPluginsSystemSettingsSub),
                ),
            ),
        )

        items.add(UItem.asHeader(getString(R.string.MirrlyPluginsSettingsHeaderCore)))
        items.add(
            MirrlyUiKit.IconSwitchCell.Factory.of(
                PreferenceItem.DEVELOPER_MODE.getId(),
                R.drawable.mirrly_plugin_dev,
                getString(R.string.PluginsDevMode),
                pluginsDevMode,
            ).setEnabled(pluginsEngine && !pluginsSafeMode),
        )
        items.add(
            MirrlyUiKit.IconSwitchCell.Factory.of(
                PreferenceItem.COMPACT_VIEW.getId(),
                R.drawable.mirrly_plugin_sort,
                getString(R.string.MirrlyPluginsSingleExpand),
                pluginsCompactView,
            ).setEnabled(pluginsEngine),
        )
        items.add(
            MirrlyUiKit.IconSwitchCell.Factory.of(
                PreferenceItem.PLUGINS_DISABLE_ART_OPTS.getId(),
                R.drawable.mirrly_plugin_art,
                getString(R.string.PluginsDisableArt),
                pluginsDisableArtOpts,
            ).setEnabled(pluginsEngine),
        )
        items.add(
            UItem.asShadow(
                "${getString(R.string.MirrlyPluginsSingleExpandInfo)}\n${getString(R.string.PluginsDisableArtInfo)}"
            ),
        )

        items.add(UItem.asHeader(getString(R.string.MirrlyPluginsSettingsHeaderSecurity)))
        items.add(
            MirrlyUiKit.IconSwitchCell.Factory.of(
                PreferenceItem.UNKNOWN_SOURCES.getId(),
                R.drawable.mirrly_plugin_unknown_sources,
                getString(R.string.PluginsUnknownSources),
                pluginsUnknownSources,
            ).setEnabled(pluginsEngine),
        )
        items.add(
            MirrlyUiKit.IconSwitchCell.Factory.of(
                PreferenceItem.STATIC_ANALYSIS.getId(),
                R.drawable.mirrly_plugin_analyzer,
                getString(R.string.PluginsStaticAnalysis),
                pluginsStaticAnalysis,
            ).setEnabled(pluginsEngine),
        )
        val sensitiveRequestsState = SensitiveRequestSwitch.getState()
        items.add(
            MirrlyUiKit.IconSwitchCell.Factory.of(
                PreferenceItem.SENSITIVE_REQUESTS.getId(),
                R.drawable.mirrly_plugin_requests,
                getString(R.string.SensitiveRequestsConfirm),
                sensitiveRequestsState != SensitiveRequestSwitch.STATE_DISABLED,
            ),
        )
        items.add(
            MirrlyUiKit.IconSwitchCell.Factory.of(
                PreferenceItem.SAFE_MODE.getId(),
                R.drawable.mirrly_plugin_safe_mode,
                getString(R.string.PluginsSafeMode),
                pluginsSafeMode,
            ),
        )
        val securitySummary = buildString {
            append(getString(R.string.MirrlyPluginsSecuritySectionHint))
            if (sensitiveRequestsState == SensitiveRequestSwitch.STATE_PENDING) {
                append("\n")
                append(
                    LocaleController.formatString(
                        R.string.SensitiveRequestsConfirmPending,
                        SensitiveRequestSwitch.formatDisableAt(),
                    ),
                )
            }
        }
        items.add(UItem.asShadow(securitySummary))

        items.add(UItem.asHeader(PreferenceItem.SDK_HEADER.getId(), getString(R.string.PluginSdkComponents)))
        val sdkStatus = PythonPluginsEngine.Updater.status
        val checkingAnalyzer = AnalyzerUpdater.status == AnalyzerUpdater.Status.CHECKING
        items.add(
            MirrlyUiKit.ValueRowCell.Factory.of(
                PreferenceItem.CHECK_SDK_UPDATES.getId(),
                R.drawable.mirrly_plugin_sdk,
                "Python SDK",
                null,
                PythonPluginsEngine.Updater.getStateString(),
            ).setEnabled(!checkingAnalyzer && (sdkStatus == 0 || sdkStatus == 2 || sdkStatus == 5)),
        )
        if (AnalyzerUpdate.enabled) {
            items.add(
                MirrlyUiKit.ValueRowCell.Factory.of(
                    PreferenceItem.CHECK_ANALYZER_UPDATES.getId(),
                    R.drawable.mirrly_plugin_analyzer,
                    getString(R.string.PluginAnalyzerComponent),
                    null,
                    analyzerSubtitle(),
                ).setEnabled(sdkStatus != 1 && AnalyzerUpdater.canCheck),
            )
        }
        items.add(
            MirrlyUiKit.IconSwitchCell.Factory.of(
                PreferenceItem.SDK_AUTO_UPDATE.getId(),
                getString(R.string.PluginsPySdkAutoUpdate),
                pluginsPySdkAutoUpdate,
            ),
        )
        items.add(
            MirrlyUiKit.IconSwitchCell.Factory.of(
                PreferenceItem.SDK_BETA_VERSIONS.getId(),
                getString(R.string.PluginsPySdkEnableBetaVersion),
                pluginsPySdkBetaVersions,
            ),
        )
        if (pluginsDevMode && !pluginsEngine && !PythonPluginsEngine.Updater.isSdkFromApk()) {
            items.add(
                MirrlyUiKit.ValueRowCell.Factory.of(
                    PreferenceItem.RESTORE_SDK_FROM_APK.getId(),
                    R.drawable.msg_reset,
                    getString(R.string.RestoreSdkFromApk),
                    null,
                ).red(),
            )
        }
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(getString(R.string.Links)))
        items.add(
            MirrlyUiKit.ValueRowCell.Factory.of(
                PreferenceItem.DOCUMENTATION.getId(),
                R.drawable.menu_intro,
                getString(R.string.PluginsDocumentation),
                null,
            ),
        )
        items.add(
            MirrlyUiKit.ValueRowCell.Factory.of(
                PreferenceItem.TRUSTED_PLUGINS.getId(),
                R.drawable.mirrly_plugin_catalog,
                getString(R.string.PluginsTrusted),
                null,
            ).accent(),
        )
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(getString(R.string.PluginsAttributionHeader)))
        items.add(
            MirrlyUiKit.ValueRowCell.Factory.of(
                PreferenceItem.EXTERA_CHANNEL.getId(),
                R.drawable.msg_channel,
                getString(R.string.PluginsExteraChannel),
                null,
            ),
        )
        items.add(
            MirrlyUiKit.ValueRowCell.Factory.of(
                PreferenceItem.EXTERA_CHAT.getId(),
                R.drawable.msg_discuss,
                getString(R.string.PluginsExteraChat),
                null,
            ),
        )
        items.add(
            MirrlyUiKit.ValueRowCell.Factory.of(
                PreferenceItem.EXTERA_PLUGINS.getId(),
                R.drawable.mirrly_settings_plugins,
                getString(R.string.PluginsExteraCatalogChannel),
                null,
            ),
        )

        val attributionHtml: Spannable = SpannableString(
            Html.fromHtml(
                getString(R.string.PluginsExteraAttribution),
                Html.FROM_HTML_MODE_LEGACY,
            ),
        )
        items.add(UItem.asShadow(LocaleUtils.formatWithHtmlURLs(attributionHtml)))

        val poweredByHtml: Spannable = SpannableString(
            Html.fromHtml(
                getString(R.string.PluginsPoweredBy),
                Html.FROM_HTML_MODE_LEGACY,
            ),
        )
        items.add(UItem.asShadow(LocaleUtils.formatWithHtmlURLs(poweredByHtml)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (!item.enabled || item.id <= 0 || item.id > PreferenceItem.entries.size) return
        val clickedItem = PreferenceItem.entries[item.id - 1]

        when (clickedItem) {
            PreferenceItem.DEVELOPER_MODE -> {
                if (!pluginsEngine) return
                toggleSwitch(item, view) { value ->
                    pluginsDevMode = value
                    PluginsController.getInstance().checkDevServers()
                    BulletinFactory.of(this@PluginsInfoActivity)
                        .createSimpleBulletin(
                            if (pluginsDevMode) R.raw.contact_check else R.raw.error,
                            getString(if (pluginsDevMode) R.string.PluginsDevServerLaunched else R.string.PluginsDevServerStopped),
                        )
                        .show()
                }
            }

            PreferenceItem.COMPACT_VIEW -> {
                if (!pluginsEngine) return
                toggleSwitch(item, view) { value ->
                    pluginsCompactView = value
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface)
                }
            }

            PreferenceItem.PLUGINS_DISABLE_ART_OPTS -> {
                if (!pluginsEngine) return
                toggleSwitch(item, view) { value ->
                    pluginsDisableArtOpts = value
                    PluginsController.applyArtOpts()
                    showRestartBulletin()
                }
            }

            PreferenceItem.UNKNOWN_SOURCES -> {
                if (!pluginsEngine) return
                if (pluginsUnknownSources) {
                    toggleSwitch(item, view) { pluginsUnknownSources = it }
                } else {
                    UnknownSourcesBottomSheet(this) {
                        toggleSwitch(item, view) { pluginsUnknownSources = it }
                    }.show()
                }
            }

            PreferenceItem.STATIC_ANALYSIS -> {
                if (!pluginsEngine) return
                toggleSwitch(item, view) { pluginsStaticAnalysis = it }
            }

            PreferenceItem.SENSITIVE_REQUESTS -> {
                if (SensitiveRequestSwitch.getState() == SensitiveRequestSwitch.STATE_ENFORCED) {
                    SensitiveRequestSwitch.requestDisable(this) { listView?.adapter?.update(true) }
                } else {
                    SensitiveRequestSwitch.enforce()
                    (view as? TextCell)?.setChecked(true)
                    item.setChecked(true)
                    listView?.adapter?.update(true)
                }
            }

            PreferenceItem.SAFE_MODE -> {
                val prefs = PluginsController.getInstance().preferences
                toggleSwitch(item, view) { value ->
                    pluginsSafeMode = value
                    prefs.edit {
                        if (value) {
                            putString("crashed_plugin_id", "manual!")
                        } else {
                            remove("crashed_plugin_id")
                        }
                    }
                    PluginsController.getInstance().restart(value)
                }
            }

            PreferenceItem.SDK_AUTO_UPDATE -> toggleSwitch(item, view) { pluginsPySdkAutoUpdate = it }

            PreferenceItem.SDK_BETA_VERSIONS -> toggleSwitch(item, view) { pluginsPySdkBetaVersions = it }

            PreferenceItem.DOCUMENTATION -> Browser.openUrl(parentActivity, "https://plugins.exteragram.app/")
            PreferenceItem.TRUSTED_PLUGINS -> Browser.openUrl(parentActivity, "https://t.me/addlist/${PluginCatalogController.TRUSTED_FOLDER_SLUG}")
            PreferenceItem.EXTERA_CHANNEL -> Browser.openUrl(parentActivity, "https://t.me/exteraGram")
            PreferenceItem.EXTERA_CHAT -> Browser.openUrl(parentActivity, "https://t.me/exteraGram_chat")
            PreferenceItem.EXTERA_PLUGINS -> Browser.openUrl(parentActivity, "https://t.me/exteraPlugins")

            PreferenceItem.CHECK_SDK_UPDATES -> {
                if (AnalyzerUpdater.status != AnalyzerUpdater.Status.CHECKING) {
                    PythonPluginsEngine.Updater.checkUpdates(true, this)
                }
            }

            PreferenceItem.CHECK_ANALYZER_UPDATES -> {
                if (PythonPluginsEngine.Updater.status != 1) {
                    AnalyzerUpdater.check(force = true, source = this)
                }
            }

            PreferenceItem.RESTORE_SDK_FROM_APK -> {
                PythonPluginsEngine.Updater.restoreSdkFromApk()
                BulletinFactory.of(this@PluginsInfoActivity)
                    .createSimpleBulletin(R.raw.contact_check, getString(R.string.RestartRequired))
                    .show()
                listView?.adapter?.update(true)
            }

            PreferenceItem.SDK_HEADER -> Unit
        }
    }

    private fun toggleSwitch(item: UItem, view: View, setter: (Boolean) -> Unit) {
        val nextValue = !item.checked
        AndroidUtilities.vibrateCursor(view)
        setter(nextValue)
        item.setChecked(nextValue)
        (view as? TextCell)?.setChecked(nextValue)
        refreshHeroSubtitles(buildHeroSubtitles(), true)
        listView?.adapter?.update(true)
    }

    private fun showRestartBulletin() {
        val ctx = context ?: return
        BulletinFactory.of(this).createSimpleBulletin(
            R.raw.info,
            getString(R.string.RestartRequired),
            getString(R.string.BotUnblock),
        ) {
            val intent = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName) ?: return@createSimpleBulletin
            val mainIntent = Intent.makeRestartActivityTask(intent.component)
            mainIntent.setPackage(ctx.packageName)
            ctx.startActivity(mainIntent)
            Runtime.getRuntime().exit(0)
        }.show()
    }

    companion object {
        private const val ID_HERO = 1000
    }
}
