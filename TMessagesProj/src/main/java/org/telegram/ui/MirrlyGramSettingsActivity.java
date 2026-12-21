package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.browser.Browser;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlyFeedbackHelper;
import org.telegram.messenger.mirrly.MirrlyFoldersConfig;
import org.telegram.messenger.mirrly.MirrlyGhostConfig;
import org.telegram.messenger.mirrly.MirrlyGhostController;
import org.telegram.messenger.mirrly.MirrlyInterfaceConfig;
import org.telegram.messenger.mirrly.MirrlyPhonePrivacyManager;
import org.telegram.messenger.mirrly.MirrlyVaultStorage;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.SimpleActionBarMenu;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.IconBackgroundColors;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Main Mirrlygram settings hub styled after Telegram's native SettingsActivity,
 * featuring an interactive hero emblem, centered live telemetry banner,
 * search across sub-screens, and modular category navigation.
 */
public class MirrlyGramSettingsActivity extends MirrlyBaseSettingsFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_HERO = 1;
    private static final int ID_TELEMETRY_BANNER = 2;
    private static final int ID_OPEN_SUPPORT = 3;
    private static final int ID_OPEN_ECOSYSTEM = 4;

    private static final int ID_CAT_NETWORK = 10;
    private static final int ID_CAT_VAULT = 11;
    private static final int ID_CAT_PROFILE = 12;
    private static final int ID_CAT_CHATS = 13;
    private static final int ID_OPEN_ABOUT = 14;
    private static final int ID_CAT_CUSTOMIZATION = 15;
    private static final int ID_CAT_INTERFACE = 16;
    private static final int ID_CAT_TRANSLATOR = 17;
    private static final int ID_CAT_POWER = 18;
    private static final int ID_CAT_NOTIFICATIONS = 19;
    private static final int ID_CAT_CALLS = 20;
    private static final int ID_CAT_GHOST = 21;
    private static final int ID_CAT_PLUGINS = 22;
    private static final int ID_CAT_MEDIA = 23;
    private static final int ID_CAT_FOLDERS = 25;
    private static final int ID_CAT_VPN = 26;
    private static final int ID_CAT_PRIVACY = 27;
    private static final int ID_CAT_NOTES = 28;
    private static final int ID_OPEN_FEEDBACK = 29;
    private static final int ID_OPEN_ONBOARDING = 30;

    private static final int MENU_SEARCH = 0;
    private static final int MENU_ONBOARDING = 1;

    private static final int ID_SEARCH_BASE = 100;

    private ActionBarMenuItem onboardingItem;
    private ActionBarMenuItem searchItem;
    private boolean searching = false;
    private String searchQuery = "";
    private boolean pollingStats = false;

    private final List<SearchTarget> searchTargets = new ArrayList<>();

    private final Runnable statsUpdateRunnable = new Runnable() {
        @Override
        public void run() {
            if (!pollingStats) {
                return;
            }
            refreshLiveTelemetry(true);
            AndroidUtilities.runOnUIThread(this, 1000);
        }
    };

    private static final class SearchTarget {
        final int id;
        final int actionType;
        final int iconTop;
        final int iconBottom;
        final int iconRes;
        final int titleRes;
        final int categoryRes;
        final int keywordsRes;
        final String extraKeywords;

        static final int ACTION_NETWORK = 1;
        static final int ACTION_VAULT = 2;
        static final int ACTION_CHATS = 3;
        static final int ACTION_DIAGNOSTICS = 4;
        static final int ACTION_SUPPORT = 5;
        static final int ACTION_ABOUT = 6;
        static final int ACTION_PROXY_LIST = 7;
        static final int ACTION_NOTES_CHAT = 8;
        static final int ACTION_PROFILE = 9;
        static final int ACTION_CUSTOMIZATION = 10;
        static final int ACTION_INTERFACE_HOME = 11;
        static final int ACTION_INTERFACE_BOTTOM_BAR = 12;
        static final int ACTION_INTERFACE_MORE_MENU = 13;
        static final int ACTION_INTERFACE_MSG_MENU = 14;
        static final int ACTION_TRANSLATOR = 15;
        static final int ACTION_DATACENTER_STATUS = 16;
        static final int ACTION_DELETED_CHAT = 17;
        static final int ACTION_DELETED_CHATS_LIST = 18;
        static final int ACTION_POWER = 19;
        static final int ACTION_NOTIFICATIONS = 20;
        static final int ACTION_CALLS = 21;
        static final int ACTION_GHOST = 22;
        static final int ACTION_PLUGINS = 23;
        static final int ACTION_MEDIA_RESCUE = 24;
        static final int ACTION_CUSTOMIZATION_PRESETS = 25;
        static final int ACTION_CUSTOMIZATION_CONTRAST = 26;
        static final int ACTION_CUSTOMIZATION_GLASS = 27;
        static final int ACTION_CUSTOMIZATION_APPEARANCE = 28;
        static final int ACTION_CALLS_MEDIA = 29;
        static final int ACTION_CALLS_BEHAVIOR = 30;
        static final int ACTION_ENGINE_BENCHMARK = 31;
        static final int ACTION_CHECK_UPDATES = 32;
        static final int ACTION_AUTOPILOT = 33;
        static final int ACTION_FOLDERS = 34;
        static final int ACTION_VPN = 35;
        static final int ACTION_PRIVACY = 36;
        static final int ACTION_NOTES = 37;
        static final int ACTION_POWER_CONTROL = 38;
        static final int ACTION_FEEDBACK = 39;
        static final int ACTION_ONBOARDING = 40;
        static final int ACTION_ECOSYSTEM = 41;

        SearchTarget(int id, int actionType, int iconTop, int iconBottom, int iconRes, int titleRes, int categoryRes, int keywordsRes, String extraKeywords) {
            this.id = id;
            this.actionType = actionType;
            this.iconTop = iconTop;
            this.iconBottom = iconBottom;
            this.iconRes = iconRes;
            this.titleRes = titleRes;
            this.categoryRes = categoryRes;
            this.keywordsRes = keywordsRes;
            this.extraKeywords = extraKeywords;
        }
    }

    @Override
    public boolean onFragmentCreate() {
        org.telegram.messenger.mirrly.MirrlyEngineController.ensureStarted();
        MirrlyConfig.load();
        MirrlyInterfaceConfig.load();
        MirrlyFoldersConfig.load();
        buildSearchIndex();
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyNotesDidUpdate);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyDeletedDidUpdate);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyDeletedChatsDidUpdate);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyTranslatorSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyPowerStatsUpdated);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyPowerPolicyChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyNotificationSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyMasqueStateChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyCallSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyGhostModeChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyFoldersSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyChatsSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyInterfaceSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyBlockedUsersUpdated);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.pluginsUpdated);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.pluginsPySdkInfoChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyPhonePrivacyChanged);
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.mirrlyPhonePrivacyChanged);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        pollingStats = false;
        AndroidUtilities.cancelRunOnUIThread(statsUpdateRunnable);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyNotesDidUpdate);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyDeletedDidUpdate);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyDeletedChatsDidUpdate);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyTranslatorSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyPowerStatsUpdated);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyPowerPolicyChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyNotificationSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyMasqueStateChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyCallSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyGhostModeChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyFoldersSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyChatsSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyInterfaceSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyBlockedUsersUpdated);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.pluginsUpdated);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.pluginsPySdkInfoChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyPhonePrivacyChanged);
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.mirrlyPhonePrivacyChanged);
        super.onFragmentDestroy();
    }

    private void buildSearchIndex() {
        searchTargets.clear();
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 1, SearchTarget.ACTION_NETWORK, IconBackgroundColors.CYAN.top, IconBackgroundColors.CYAN.bottom, R.drawable.mirrly_settings_engine, R.string.MirrlyHubNetworkTitle, R.string.MirrlyHubHeaderNetwork, R.string.MirrlySettingsSearchKwNetwork, "socks5 mtproto transport proxy connection bypass autopilot"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 111, SearchTarget.ACTION_AUTOPILOT, IconBackgroundColors.CYAN.top, IconBackgroundColors.CYAN.bottom, R.drawable.mirrly_settings_engine, R.string.MirrlyAutoPilotHeader, R.string.MirrlyHubNetworkTitle, R.string.MirrlySettingsSearchKwNetwork, "autopilot auto pilot calibration dc tls ip stack wifi cellular probe"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 44, SearchTarget.ACTION_NETWORK, IconBackgroundColors.CYAN.top, IconBackgroundColors.CYAN.bottom, R.drawable.mirrly_settings_engine, R.string.MirrlyNetworkFlowsealPerDcEnable, R.string.MirrlyHubNetworkTitle, R.string.MirrlySettingsSearchKwFlowsealPerDc, "cdn flowseal dc datacenter media isolated"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 64, SearchTarget.ACTION_MEDIA_RESCUE, IconBackgroundColors.BLUE_ALT.top, IconBackgroundColors.BLUE_ALT.bottom, R.drawable.settings_data, R.string.MirrlyHubMediaTitle, R.string.MirrlyHubHeaderNetwork, R.string.MirrlySettingsSearchKwMedia, "media rescue photo video 429 cdn worker sni port 80 gateway"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 65, SearchTarget.ACTION_MEDIA_RESCUE, IconBackgroundColors.BLUE_ALT.top, IconBackgroundColors.BLUE_ALT.bottom, R.drawable.settings_data, R.string.MirrlyMediaTlsSplitAll, R.string.MirrlyHubMediaTitle, R.string.MirrlySettingsSearchKwMedia, "sni split all domains tls clienthello"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 66, SearchTarget.ACTION_MEDIA_RESCUE, IconBackgroundColors.BLUE_ALT.top, IconBackgroundColors.BLUE_ALT.bottom, R.drawable.settings_data, R.string.MirrlyMediaHttpFallback, R.string.MirrlyHubMediaTitle, R.string.MirrlySettingsSearchKwMedia, "http port 80 fallback ws"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 67, SearchTarget.ACTION_MEDIA_RESCUE, IconBackgroundColors.BLUE_ALT.top, IconBackgroundColors.BLUE_ALT.bottom, R.drawable.settings_data, R.string.MirrlyMediaSafeSocks5, R.string.MirrlyHubMediaTitle, R.string.MirrlySettingsSearchKwMedia, "socks5 safe media handshake spinner"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 68, SearchTarget.ACTION_MEDIA_RESCUE, IconBackgroundColors.BLUE_ALT.top, IconBackgroundColors.BLUE_ALT.bottom, R.drawable.settings_data, R.string.MirrlyMediaCdnStripe, R.string.MirrlyHubMediaTitle, R.string.MirrlySettingsSearchKwMedia, "flowseal cdn stripe 429 rotation"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 69, SearchTarget.ACTION_MEDIA_RESCUE, IconBackgroundColors.BLUE_ALT.top, IconBackgroundColors.BLUE_ALT.bottom, R.drawable.settings_data, R.string.MirrlyMediaGroupWorkerHeader, R.string.MirrlyHubMediaTitle, R.string.MirrlySettingsSearchKwMedia, "cloudflare worker media gateway 220 93 passthrough"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 4, SearchTarget.ACTION_NETWORK, IconBackgroundColors.CYAN.top, IconBackgroundColors.CYAN.bottom, R.drawable.mirrly_settings_engine, R.string.MirrlyNetworkReconnect, R.string.MirrlyHubNetworkTitle, R.string.MirrlySettingsSearchKwReconnect, "socket reconnect"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 5, SearchTarget.ACTION_PROXY_LIST, IconBackgroundColors.CYAN.top, IconBackgroundColors.CYAN.bottom, R.drawable.mirrly_settings_engine, R.string.MirrlyNetworkProxyList, R.string.MirrlyHubNetworkTitle, R.string.MirrlySettingsSearchKwProxyList, "proxy list"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 38, SearchTarget.ACTION_DATACENTER_STATUS, IconBackgroundColors.CYAN.top, IconBackgroundColors.CYAN.bottom, R.drawable.mirrly_settings_engine, R.string.MirrlyDatacenterStatusTitle, R.string.MirrlyHubNetworkTitle, R.string.MirrlySettingsSearchKwDatacenter, "datacenter dc ping status"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 103, SearchTarget.ACTION_ENGINE_BENCHMARK, IconBackgroundColors.CYAN.top, IconBackgroundColors.CYAN.bottom, R.drawable.mirrly_settings_engine, R.string.MirrlyBenchTitle, R.string.MirrlyHubNetworkTitle, R.string.MirrlySettingsSearchKwBenchmark, "benchmark stress speed cpu battery energy throttling p99 socks5 mtproto faketls latency"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 6, SearchTarget.ACTION_DIAGNOSTICS, IconBackgroundColors.GREEN.top, IconBackgroundColors.GREEN.bottom, R.drawable.mirrly_settings_engine, R.string.MirrlyDiagTitle, R.string.MirrlyHubTitle, R.string.MirrlySettingsSearchKwDiag, "diagnostics uptime ws pool stats"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 118, SearchTarget.ACTION_VPN, 0xFF22B573, 0xFF148554, R.drawable.outline_shield_check, R.string.MirrlyHubVpnTitle, R.string.MirrlyHubHeaderNetwork, R.string.MirrlySettingsSearchKwVpn, "built-in vpn masque warp http3 http2 wireguard tls fingerprint bbr bbr3 cubic reno mtu sni socks5 prewarm idle grace miniapps calls always active network switch reconnect video trigger"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 92, SearchTarget.ACTION_VPN, 0xFF22B573, 0xFF148554, R.drawable.outline_shield_check, R.string.MirrlyMasqueMtuRow, R.string.MirrlyHubVpnTitle, R.string.MirrlySettingsSearchKwVpn, "mtu packet size 1280 1420 sni custom domain ports socks5 http loopback"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 7, SearchTarget.ACTION_VAULT, IconBackgroundColors.PURPLE.top, IconBackgroundColors.PURPLE.bottom, R.drawable.mirrly_settings_vault, R.string.MirrlyHubVaultTitle, R.string.MirrlyHubHeaderArchive, R.string.MirrlySettingsSearchKwVault, "vault deleted archive messages edit history"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 40, SearchTarget.ACTION_DELETED_CHAT, IconBackgroundColors.RED.top, IconBackgroundColors.RED.bottom, R.drawable.msg_delete, R.string.MirrlyVaultOpenDeletedChat, R.string.MirrlyHubVaultTitle, R.string.MirrlySettingsSearchKwDeletedChat, "deleted messages archive ghost"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 42, SearchTarget.ACTION_DELETED_CHATS_LIST, IconBackgroundColors.RED.top, IconBackgroundColors.RED.bottom, R.drawable.msg_list, R.string.MirrlyVaultOpenDeletedChatsList, R.string.MirrlyHubVaultTitle, R.string.MirrlySettingsSearchKwDeletedChatsList, "deleted chats list dialogs archive"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 43, SearchTarget.ACTION_VAULT, IconBackgroundColors.RED.top, IconBackgroundColors.RED.bottom, R.drawable.msg_message, R.string.MirrlyVaultSaveDeletedChats, R.string.MirrlyHubVaultTitle, R.string.MirrlySettingsSearchKwDeletedChatsList, "save deleted chats archive"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 41, SearchTarget.ACTION_VAULT, IconBackgroundColors.RED.top, IconBackgroundColors.RED.bottom, R.drawable.msg_delete, R.string.MirrlyVaultSaveDeleted, R.string.MirrlyHubVaultTitle, R.string.MirrlySettingsSearchKwDeletedChat, "save deleted opacity alpha trash icon color ephemeral"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 9, SearchTarget.ACTION_VAULT, IconBackgroundColors.PURPLE.top, IconBackgroundColors.PURPLE.bottom, R.drawable.mirrly_settings_vault, R.string.MirrlyVaultSaveHistory, R.string.MirrlyHubVaultTitle, R.string.MirrlySettingsSearchKwSaveHistory, "edit history"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 119, SearchTarget.ACTION_NOTES, 0xFF8E5AE2, 0xFF6337B5, R.drawable.outline_saved_24, R.string.MirrlyHubNotesTitle, R.string.MirrlyHubHeaderArchive, R.string.MirrlySettingsSearchKwNotes, "local notes chat notepad clear scratchpad device"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 8, SearchTarget.ACTION_NOTES_CHAT, 0xFF8E5AE2, 0xFF6337B5, R.drawable.outline_saved_24, R.string.MirrlyVaultOpenNotesChat, R.string.MirrlyHubNotesTitle, R.string.MirrlySettingsSearchKwNotesChat, "notes chat"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 89, SearchTarget.ACTION_CHATS, IconBackgroundColors.ORANGE.top, IconBackgroundColors.ORANGE.bottom, R.drawable.mirrly_settings_chats, R.string.MirrlyHubChatsTitle, R.string.MirrlyHubHeaderMessaging, R.string.MirrlySettingsSearchKwChats, "chats behavior confirm stickers round camera sound tags"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 10, SearchTarget.ACTION_CHATS, IconBackgroundColors.ORANGE.top, IconBackgroundColors.ORANGE.bottom, R.drawable.mirrly_settings_chats, R.string.MirrlyChatsConfirmMedia, R.string.MirrlyHubChatsTitle, R.string.MirrlySettingsSearchKwConfirmStickers, "stickers gif voice round attach confirm send"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 11, SearchTarget.ACTION_CHATS, IconBackgroundColors.ORANGE.top, IconBackgroundColors.ORANGE.bottom, R.drawable.mirrly_settings_chats, R.string.MirrlyRoundStartCameraRow, R.string.MirrlyHubChatsTitle, R.string.MirrlySettingsSearchKwBackCamera, "camera round video fps bitrate 480p 360p front back"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 98, SearchTarget.ACTION_CHATS, IconBackgroundColors.ORANGE.top, IconBackgroundColors.ORANGE.bottom, R.drawable.mirrly_settings_chats, R.string.MirrlyRoundZoomPillToggle, R.string.MirrlyHubChatsTitle, R.string.MirrlySettingsSearchKwBackCamera, "round video zoom bar pill 1x 1.5x 2x 3x pinch"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 15, SearchTarget.ACTION_CHATS, IconBackgroundColors.ORANGE.top, IconBackgroundColors.ORANGE.bottom, R.drawable.mirrly_settings_chats, R.string.MirrlyChatsSendSound, R.string.MirrlyHubChatsTitle, R.string.MirrlySettingsSearchKwChatSounds, "sound send message volume stream cooldown mute"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 16, SearchTarget.ACTION_CHATS, IconBackgroundColors.ORANGE.top, IconBackgroundColors.ORANGE.bottom, R.drawable.mirrly_settings_chats, R.string.MirrlyChatsReceiveSound, R.string.MirrlyHubChatsTitle, R.string.MirrlySettingsSearchKwChatSounds, "sound receive message private volume cooldown mute"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 22, SearchTarget.ACTION_CHATS, IconBackgroundColors.ORANGE.top, IconBackgroundColors.ORANGE.bottom, R.drawable.mirrly_settings_chats, R.string.MirrlyChatsShowOwnTag, R.string.MirrlyHubChatsTitle, R.string.MirrlySettingsSearchKwChatTags, "tag rank badge admin role own pill bubble color custom size"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 120, SearchTarget.ACTION_PRIVACY, 0xFF2A9D8F, 0xFF1B6D63, R.drawable.outline_shield_plain_24, R.string.MirrlyHubPrivacyTitle, R.string.MirrlyHubHeaderPrivacy, R.string.MirrlySettingsSearchKwPrivacy, "content privacy exif gps metadata bypass noforwards save copy screenshots adblock sponsored ads blocked users"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 75, SearchTarget.ACTION_PRIVACY, 0xFF2A9D8F, 0xFF1B6D63, R.drawable.outline_shield_plain_24, R.string.MirrlyCleanMediaFingerprints, R.string.MirrlyHubPrivacyTitle, R.string.MirrlyCleanMediaFingerprintsInfo, "exif gps metadata xmp thumbnail video mp4 filename sanitizer strip"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 99, SearchTarget.ACTION_PRIVACY, 0xFF2A9D8F, 0xFF1B6D63, R.drawable.outline_shield_plain_24, R.string.MirrlyGhostBypassNoForwards, R.string.MirrlyHubPrivacyTitle, R.string.MirrlySettingsSearchKwPrivacy, "noforwards forward save copy restricted channel protection bypass"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 100, SearchTarget.ACTION_PRIVACY, 0xFF2A9D8F, 0xFF1B6D63, R.drawable.outline_shield_plain_24, R.string.MirrlyGhostDisableScreenshots, R.string.MirrlyHubPrivacyTitle, R.string.MirrlySettingsSearchKwPrivacy, "screenshot screen record flag_secure protection disable secret"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 76, SearchTarget.ACTION_PRIVACY, 0xFF2A9D8F, 0xFF1B6D63, R.drawable.outline_shield_plain_24, R.string.MirrlyAdBlock, R.string.MirrlyHubPrivacyTitle, R.string.MirrlyHideSponsoredMessages, "adblock ads sponsored channels video search whitelist filter lists"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 62, SearchTarget.ACTION_PRIVACY, 0xFF2A9D8F, 0xFF1B6D63, R.drawable.outline_shield_plain_24, R.string.MirrlyChatsHideBlockedUsers, R.string.MirrlyHubPrivacyTitle, R.string.MirrlySettingsSearchKwBlocked, "blacklist block hide users ignore mask reveal typing search"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 12, SearchTarget.ACTION_SUPPORT, IconBackgroundColors.RED.top, IconBackgroundColors.RED.bottom, R.drawable.mirrly_settings_support, R.string.MirrlyHubSupportTitle, R.string.MirrlyHubHeaderProject, R.string.MirrlySettingsSearchKwSupport, "donate cloudtips yandex dalink support"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 124, SearchTarget.ACTION_ECOSYSTEM, 0xFF0EA5E9, 0xFF0284C7, R.drawable.msg_openin, R.string.MirrlyHubEcosystemTitle, R.string.MirrlyHubHeaderProject, R.string.MirrlySettingsSearchKwAbout, "zapret mirrly proxy pc windows apps ecosystem проекты приложения"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 122, SearchTarget.ACTION_FEEDBACK, 0xFFEF5350, 0xFFD32F2F, R.drawable.mirrly_settings_bug, R.string.MirrlyHubFeedbackTitle, R.string.MirrlyHubHeaderProject, R.string.MirrlySettingsSearchKwFeedback, "bug report issue github feature suggestion idea feedback beta crash"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 123, SearchTarget.ACTION_ONBOARDING, 0xFF22B573, 0xFF148554, R.drawable.outline_question_mark, R.string.MirrlyHubOnboardingTitle, R.string.MirrlyHubHeaderProject, R.string.MirrlySettingsSearchKwOnboarding, "onboarding guide welcome setup tour battery masque intro"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 13, SearchTarget.ACTION_ABOUT, 0xFF8A68F7, 0xFF5B4CE6, R.drawable.settings_mirrly, R.string.MirrlyHubAboutTitle, R.string.MirrlyHubHeaderProject, R.string.MirrlySettingsSearchKwAbout, "about github gpl license version"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 105, SearchTarget.ACTION_CHECK_UPDATES, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.msg_retry, R.string.MirrlyUpdateRowTitle, R.string.MirrlyHubHeaderProject, R.string.MirrlySettingsSearchKwUpdates, "update apk downloads virustotal github release"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 14, SearchTarget.ACTION_PROFILE, IconBackgroundColors.GREEN.top, IconBackgroundColors.GREEN.bottom, R.drawable.mirrly_settings_phone, R.string.MirrlyHubProfileTitle, R.string.MirrlyHubHeaderPrivacy, R.string.MirrlySettingsSearchKwProfile, "phone hide spoof spoiler number privacy registration date id"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 77, SearchTarget.ACTION_PROFILE, IconBackgroundColors.GREEN.top, IconBackgroundColors.GREEN.bottom, R.drawable.mirrly_settings_phone, R.string.MirrlyPhoneDisplayModeRow, R.string.MirrlyHubProfileTitle, R.string.MirrlySettingsSearchKwProfile, "mode visible hidden spoiler partial mask digit star dot x label custom placeholder"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 78, SearchTarget.ACTION_PROFILE, IconBackgroundColors.GREEN.top, IconBackgroundColors.GREEN.bottom, R.drawable.mirrly_settings_phone, R.string.MirrlyPhoneSpoofOwn, R.string.MirrlyHubProfileTitle, R.string.MirrlySettingsSearchKwProfile, "spoof fake replace collectible +888 fragment auto format overlay random"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 79, SearchTarget.ACTION_PROFILE, IconBackgroundColors.GREEN.top, IconBackgroundColors.GREEN.bottom, R.drawable.mirrly_settings_phone, R.string.MirrlyPhoneAutoRehideRow, R.string.MirrlyHubProfileTitle, R.string.MirrlySettingsSearchKwProfile, "auto hide rehide leave background minimize timer countdown 5s 15s 30s 60s eye peek block copy"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 80, SearchTarget.ACTION_PROFILE, IconBackgroundColors.GREEN.top, IconBackgroundColors.GREEN.bottom, R.drawable.mirrly_settings_phone, R.string.MirrlyPhoneScopeRow, R.string.MirrlyHubProfileTitle, R.string.MirrlySettingsSearchKwProfile, "scope settings header profile check banner contact card fallback"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 81, SearchTarget.ACTION_PROFILE, IconBackgroundColors.GREEN.top, IconBackgroundColors.GREEN.bottom, R.drawable.mirrly_settings_phone, R.string.MirrlyPhonePeersDefaultRow, R.string.MirrlyHubProfileTitle, R.string.MirrlySettingsSearchKwProfile, "contacts non contacts strangers default policy user rule force show exception search"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 101, SearchTarget.ACTION_PROFILE, IconBackgroundColors.GREEN.top, IconBackgroundColors.GREEN.bottom, R.drawable.mirrly_settings_phone, R.string.MirrlyInterfaceShowRegDate, R.string.MirrlyHubProfileTitle, R.string.MirrlySettingsSearchKwProfile, "registration date profile created"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 102, SearchTarget.ACTION_PROFILE, IconBackgroundColors.GREEN.top, IconBackgroundColors.GREEN.bottom, R.drawable.mirrly_settings_phone, R.string.MirrlyInterfaceShowProfileId, R.string.MirrlyHubProfileTitle, R.string.MirrlySettingsSearchKwProfile, "id peer user chat channel group dc datacenter"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 17, SearchTarget.ACTION_CUSTOMIZATION, IconBackgroundColors.BLUE_DEEP.top, IconBackgroundColors.BLUE_DEEP.bottom, R.drawable.mirrly_settings_customization, R.string.MirrlyHubStyleTitle, R.string.MirrlyHubHeaderAppearance, R.string.MirrlySettingsSearchKwCustomization, "style customization glass liquid blur refraction bubble corner icon adaptive contrast presets theme"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 71, SearchTarget.ACTION_CUSTOMIZATION_PRESETS, IconBackgroundColors.BLUE_DEEP.top, IconBackgroundColors.BLUE_DEEP.bottom, R.drawable.msg_palette, R.string.MirrlyCustomTabPresets, R.string.MirrlyHubStyleTitle, R.string.MirrlySettingsSearchKwCustomization, "presets json export import studio clear balanced frosted stock"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 72, SearchTarget.ACTION_CUSTOMIZATION_CONTRAST, IconBackgroundColors.BLUE_DEEP.top, IconBackgroundColors.BLUE_DEEP.bottom, R.drawable.msg_text_outlined, R.string.MirrlyCustomTabContrast, R.string.MirrlyHubStyleTitle, R.string.MirrlySettingsSearchKwCustomization, "adaptive contrast text wcag gradient halo hysteresis smooth accent zone"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 73, SearchTarget.ACTION_CUSTOMIZATION_GLASS, IconBackgroundColors.BLUE_DEEP.top, IconBackgroundColors.BLUE_DEEP.bottom, R.drawable.msg_blur_radial, R.string.MirrlyCustomTabGlass, R.string.MirrlyHubStyleTitle, R.string.MirrlySettingsSearchKwCustomization, "glass liquid blur opacity dark ior refraction rim shadow saturation"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 74, SearchTarget.ACTION_CUSTOMIZATION_APPEARANCE, IconBackgroundColors.BLUE_DEEP.top, IconBackgroundColors.BLUE_DEEP.bottom, R.drawable.msg_theme, R.string.MirrlyCustomTabAppearance, R.string.MirrlyHubStyleTitle, R.string.MirrlySettingsSearchKwCustomization, "font size bubble corner emoji compact theme app icon"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 117, SearchTarget.ACTION_CUSTOMIZATION_APPEARANCE, IconBackgroundColors.BLUE_DEEP.top, IconBackgroundColors.BLUE_DEEP.bottom, R.drawable.msg_speed_fast, R.string.MirrlyLaunchIntroHeader, R.string.MirrlyHubStyleTitle, R.string.MirrlySettingsSearchKwLaunchIntro, "launch intro splash animation startup screen preview"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 19, SearchTarget.ACTION_CUSTOMIZATION_GLASS, IconBackgroundColors.BLUE_DEEP.top, IconBackgroundColors.BLUE_DEEP.bottom, R.drawable.mirrly_settings_customization, R.string.MirrlyGlassHeader, R.string.MirrlyHubStyleTitle, R.string.MirrlySettingsSearchKwCustomization, "glass liquid blur opacity refraction rim saturation"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 21, SearchTarget.ACTION_CUSTOMIZATION_GLASS, IconBackgroundColors.BLUE_DEEP.top, IconBackgroundColors.BLUE_DEEP.bottom, R.drawable.mirrly_settings_customization, R.string.MirrlyGlassEverywhereToggle, R.string.MirrlyHubStyleTitle, R.string.MirrlySettingsSearchKwCustomization, "liquid glass everywhere adapt blur interface"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 63, SearchTarget.ACTION_CUSTOMIZATION_GLASS, IconBackgroundColors.BLUE_DEEP.top, IconBackgroundColors.BLUE_DEEP.bottom, R.drawable.mirrly_settings_customization, R.string.MirrlyGlassQualityTitle, R.string.MirrlyHubStyleTitle, R.string.MirrlySettingsSearchKwPower, "glass performance eco balanced maximum battery thermal fps downsample"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 23, SearchTarget.ACTION_INTERFACE_HOME, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_interface, R.string.MirrlyHubLayoutTitle, R.string.MirrlyHubHeaderAppearance, R.string.MirrlySettingsSearchKwInterface, "interface screens home bottom bar menu"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 110, SearchTarget.ACTION_INTERFACE_HOME, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_interface, R.string.MirrlyGlassDialogsHeader, R.string.MirrlyHubLayoutTitle, R.string.MirrlySettingsSearchKwInterfaceHome, "new top bar floating header home screen glass pill"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 24, SearchTarget.ACTION_INTERFACE_HOME, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_interface, R.string.MirrlyInterfaceHideStories, R.string.MirrlyHubLayoutTitle, R.string.MirrlySettingsSearchKwInterfaceHome, "stories hide top feed"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 26, SearchTarget.ACTION_INTERFACE_HOME, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_interface, R.string.MirrlyInterfaceTopThemeBtn, R.string.MirrlyHubLayoutTitle, R.string.MirrlySettingsSearchKwInterfaceHome, "theme day night sun moon toggle header"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 106, SearchTarget.ACTION_INTERFACE_HOME, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_interface, R.string.MirrlyInterfaceTopProxyBtn, R.string.MirrlyHubLayoutTitle, R.string.MirrlySettingsSearchKwInterfaceHome, "proxy server network header button"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 107, SearchTarget.ACTION_INTERFACE_HOME, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_interface, R.string.MirrlyInterfaceTopDonateBtn, R.string.MirrlyHubLayoutTitle, R.string.MirrlySettingsSearchKwInterfaceHome, "support donate project header button"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 108, SearchTarget.ACTION_INTERFACE_HOME, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_interface, R.string.MirrlyInterfaceTopMoreBtn, R.string.MirrlyHubLayoutTitle, R.string.MirrlySettingsSearchKwInterfaceHome, "more menu three dots header button"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 109, SearchTarget.ACTION_INTERFACE_HOME, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_interface, R.string.MirrlyInterfaceTopGhostBtn, R.string.MirrlyHubLayoutTitle, R.string.MirrlySettingsSearchKwInterfaceHome, "ghost stealth header button"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 124, SearchTarget.ACTION_INTERFACE_HOME, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_interface, R.string.MirrlyInterfaceTopDownloadsBtn, R.string.MirrlyHubLayoutTitle, R.string.MirrlySettingsSearchKwInterfaceHome, "downloads files progress header button always show"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 27, SearchTarget.ACTION_INTERFACE_HOME, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_interface, R.string.MirrlyInterfaceTopSettingsTitle, R.string.MirrlyHubLayoutTitle, R.string.MirrlySettingsSearchKwInterfaceHome, "settings circle right header"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 28, SearchTarget.ACTION_INTERFACE_BOTTOM_BAR, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_interface, R.string.MirrlyInterfaceTabBottomBar, R.string.MirrlyHubLayoutTitle, R.string.MirrlySettingsSearchKwInterfaceBottomBar, "bottom bar tabs hide replace quick action custom chat"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 29, SearchTarget.ACTION_INTERFACE_BOTTOM_BAR, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_interface, R.string.MirrlyInterfaceBarCollapseHeader, R.string.MirrlyInterfaceTabBottomBar, R.string.MirrlySettingsSearchKwInterfaceBottomBar, "collapse circle single compact mode"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 30, SearchTarget.ACTION_INTERFACE_MORE_MENU, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_interface, R.string.MirrlyInterfaceTabMoreMenu, R.string.MirrlyHubLayoutTitle, R.string.MirrlySettingsSearchKwInterfaceMoreMenu, "three dots menu drawer reorder archive profile"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 31, SearchTarget.ACTION_INTERFACE_MSG_MENU, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_interface, R.string.MirrlyInterfaceTabMsgMenu, R.string.MirrlyHubLayoutTitle, R.string.MirrlySettingsSearchKwInterfaceMsgMenu, "message hold context menu reorder save notes"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 32, SearchTarget.ACTION_INTERFACE_HOME, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_interface, R.string.MirrlyInterfaceHideFabStories, R.string.MirrlyHubLayoutTitle, R.string.MirrlySettingsSearchKwInterfaceHome, "fab floating button story create hide"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 33, SearchTarget.ACTION_INTERFACE_HOME, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_interface, R.string.MirrlyInterfaceHideFabNewChat, R.string.MirrlyHubLayoutTitle, R.string.MirrlySettingsSearchKwInterfaceHome, "fab floating button new chat message compose hide"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 34, SearchTarget.ACTION_INTERFACE_BOTTOM_BAR, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_interface, R.string.MirrlyInterfaceBarAlignHeader, R.string.MirrlyInterfaceTabBottomBar, R.string.MirrlySettingsSearchKwInterfaceBottomBar, "alignment horizontal left center right pill circle"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 35, SearchTarget.ACTION_TRANSLATOR, 0xFF20B4A6, 0xFF13899E, R.drawable.msg_translate, R.string.MirrlyHubTranslatorTitle, R.string.MirrlyHubHeaderMessaging, R.string.MirrlySettingsSearchKwTranslator, "translate translator aggregator google lingva mymemory libretranslate deepl yandex gemini key url cache test send voice"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 36, SearchTarget.ACTION_TRANSLATOR, 0xFF20B4A6, 0xFF13899E, R.drawable.msg_translate, R.string.MirrlySttEnableToggle, R.string.MirrlyHubTranslatorTitle, R.string.MirrlySettingsSearchKwTranslator, "stt voice transcription round video speechrecognizer local groq gemini whisper url bearer key offline"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 37, SearchTarget.ACTION_TRANSLATOR, 0xFF20B4A6, 0xFF13899E, R.drawable.msg_translate, R.string.MirrlyTranslatorMsgButtonToggle, R.string.MirrlyHubTranslatorTitle, R.string.MirrlySettingsSearchKwTranslator, "translate button message bubble corner toggle scope"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 97, SearchTarget.ACTION_TRANSLATOR, 0xFF20B4A6, 0xFF13899E, R.drawable.msg_translate, R.string.MirrlyTranslatorWholeChatToggle, R.string.MirrlyHubTranslatorTitle, R.string.MirrlySettingsSearchKwTranslator, "whole chat translate bar top panel free without premium"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 95, SearchTarget.ACTION_TRANSLATOR, 0xFF20B4A6, 0xFF13899E, R.drawable.msg_language, R.string.MirrlyTranslatorDefaultSourceLang, R.string.MirrlyHubTranslatorTitle, R.string.MirrlySettingsSearchKwTranslator, "source language auto detect translate from"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 96, SearchTarget.ACTION_TRANSLATOR, 0xFF20B4A6, 0xFF13899E, R.drawable.msg_language, R.string.MirrlyTranslatorDefaultTargetLang, R.string.MirrlyHubTranslatorTitle, R.string.MirrlySettingsSearchKwTranslator, "target language system app default custom translate to"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 45, SearchTarget.ACTION_POWER, IconBackgroundColors.ORANGE_DEEP.top, IconBackgroundColors.ORANGE_DEEP.bottom, R.drawable.settings_power, R.string.MirrlyHubPowerTitle, R.string.MirrlyHubHeaderSystem, R.string.MirrlySettingsSearchKwPower, "power battery energy eco mah mw push keepalive wakelock thermal doze vibration haptic"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 46, SearchTarget.ACTION_POWER_CONTROL, IconBackgroundColors.ORANGE_DEEP.top, IconBackgroundColors.ORANGE_DEEP.bottom, R.drawable.settings_power, R.string.MirrlyPowerAutoEcoTitle, R.string.MirrlyHubPowerTitle, R.string.MirrlySettingsSearchKwPower, "auto eco battery threshold saver"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 121, SearchTarget.ACTION_POWER_CONTROL, IconBackgroundColors.ORANGE_DEEP.top, IconBackgroundColors.ORANGE_DEEP.bottom, R.drawable.settings_power, R.string.MirrlyPowerEcoRulePush, R.string.MirrlyHubPowerTitle, R.string.MirrlySettingsSearchKwPower, "push interval 15 min eco flag"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 39, SearchTarget.ACTION_POWER_CONTROL, IconBackgroundColors.ORANGE_DEEP.top, IconBackgroundColors.ORANGE_DEEP.bottom, R.drawable.settings_power, R.string.MirrlyVibrationDisableAll, R.string.MirrlyHubPowerTitle, R.string.MirrlySettingsSearchKwVibration, "vibration haptic tactile categories calls stickers notifications mute off"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 86, SearchTarget.ACTION_POWER_CONTROL, IconBackgroundColors.ORANGE_DEEP.top, IconBackgroundColors.ORANGE_DEEP.bottom, R.drawable.settings_power, R.string.MirrlyPowerCalibrationRow, R.string.MirrlyHubPowerTitle, R.string.MirrlySettingsSearchKwPower, "calibration coulomb oem powerprofile capacity mah mwh scale exclude charge sampling"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 87, SearchTarget.ACTION_POWER_CONTROL, IconBackgroundColors.ORANGE_DEEP.top, IconBackgroundColors.ORANGE_DEEP.bottom, R.drawable.settings_power, R.string.MirrlyPowerProfileHeader, R.string.MirrlyHubPowerTitle, R.string.MirrlySettingsSearchKwPower, "profile balanced max battery performance custom thermal overheat trigger"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 47, SearchTarget.ACTION_NOTIFICATIONS, IconBackgroundColors.RED.top, IconBackgroundColors.RED.bottom, R.drawable.settings_sounds, R.string.MirrlyHubNotificationsTitle, R.string.MirrlyHubHeaderSystem, R.string.MirrlySettingsSearchKwNotifications, "notifications push service keepalive interval alarm wakelock stealth banner hide"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 48, SearchTarget.ACTION_NOTIFICATIONS, IconBackgroundColors.RED.top, IconBackgroundColors.RED.bottom, R.drawable.settings_sounds, R.string.MirrlyNotifBannerRow, R.string.MirrlyHubNotificationsTitle, R.string.MirrlySettingsSearchKwNotifications, "hide banner foreground notification channel silent disguise compact title"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 49, SearchTarget.ACTION_NOTIFICATIONS, IconBackgroundColors.RED.top, IconBackgroundColors.RED.bottom, R.drawable.settings_sounds, R.string.MirrlyNotifKeepDeleted, R.string.MirrlyHubNotificationsTitle, R.string.MirrlySettingsSearchKwNotifications, "deleted messages notification shade keep prefix badge scope clear"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 50, SearchTarget.ACTION_NOTIFICATIONS, IconBackgroundColors.RED.top, IconBackgroundColors.RED.bottom, R.drawable.settings_sounds, R.string.MirrlyNotifActionsHeader, R.string.MirrlyHubNotificationsTitle, R.string.MirrlySettingsSearchKwNotifications, "buttons reply mark read mute 15m 1h 8h 24h dismiss hide lockscreen passcode"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 82, SearchTarget.ACTION_NOTIFICATIONS, IconBackgroundColors.RED.top, IconBackgroundColors.RED.bottom, R.drawable.settings_sounds, R.string.MirrlyNotifWifiRow, R.string.MirrlyHubNotificationsTitle, R.string.MirrlySettingsSearchKwNotifications, "wifi mobile interval slider 1 60 30 min keepalive wakeup"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 83, SearchTarget.ACTION_NOTIFICATIONS, IconBackgroundColors.RED.top, IconBackgroundColors.RED.bottom, R.drawable.settings_sounds, R.string.MirrlyNotifNetworkTuneRow, R.string.MirrlyHubNotificationsTitle, R.string.MirrlySettingsSearchKwNotifications, "wakelock charge boost handover network reconnect pushconnection socket"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 84, SearchTarget.ACTION_NOTIFICATIONS, IconBackgroundColors.RED.top, IconBackgroundColors.RED.bottom, R.drawable.settings_sounds, R.string.MirrlyNotifBatteryOemRow, R.string.MirrlyHubNotificationsTitle, R.string.MirrlySettingsSearchKwNotifications, "battery optimization doze autostart oem xiaomi samsung post_notifications permission"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 85, SearchTarget.ACTION_NOTIFICATIONS, IconBackgroundColors.RED.top, IconBackgroundColors.RED.bottom, R.drawable.settings_sounds, R.string.MirrlyNotifChannelsInspectorRow, R.string.MirrlyHubNotificationsTitle, R.string.MirrlySettingsSearchKwNotifications, "channels sound inspector repair broken reset priority heads up"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 51, SearchTarget.ACTION_CALLS, IconBackgroundColors.GREEN.top, IconBackgroundColors.GREEN.bottom, R.drawable.settings_calls, R.string.MirrlyHubCallsTitle, R.string.MirrlyHubHeaderMessaging, R.string.MirrlySettingsSearchKwCalls, "calls voice audio opus bitrate dsp noise echo agc confirm stun"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 52, SearchTarget.ACTION_CALLS_MEDIA, IconBackgroundColors.GREEN.top, IconBackgroundColors.GREEN.bottom, R.drawable.settings_calls, R.string.MirrlyCallsAudioQualityHeader, R.string.MirrlyHubCallsTitle, R.string.MirrlySettingsSearchKwCalls, "opus voice bitrate hd 64 128 custom kbps video screen"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 53, SearchTarget.ACTION_CALLS_MEDIA, IconBackgroundColors.GREEN.top, IconBackgroundColors.GREEN.bottom, R.drawable.settings_calls, R.string.MirrlyCallsDspHeader, R.string.MirrlyHubCallsTitle, R.string.MirrlySettingsSearchKwCalls, "noise suppression echo cancellation agc microphone audio system effects"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 94, SearchTarget.ACTION_CALLS_BEHAVIOR, IconBackgroundColors.GREEN.top, IconBackgroundColors.GREEN.bottom, R.drawable.settings_calls, R.string.MirrlyCallsNetworkHeader, R.string.MirrlyHubCallsTitle, R.string.MirrlySettingsSearchKwCalls, "stun qos timeout boost vpn bypass"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 54, SearchTarget.ACTION_CALLS_BEHAVIOR, IconBackgroundColors.GREEN.top, IconBackgroundColors.GREEN.bottom, R.drawable.settings_calls, R.string.MirrlyCallsConfirmModeRow, R.string.MirrlyHubCallsTitle, R.string.MirrlySettingsSearchKwCalls, "confirm outgoing call group videochat muted"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 55, SearchTarget.ACTION_GHOST, 0xFF6373B8, 0xFF3B4982, R.drawable.mirrly_settings_ghost, R.string.MirrlyHubGhostTitle, R.string.MirrlyHubHeaderPrivacy, R.string.MirrlySettingsSearchKwGhost, "ghost stealth invisible offline read typing stories lock"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 56, SearchTarget.ACTION_GHOST, 0xFF6373B8, 0xFF3B4982, R.drawable.mirrly_settings_ghost, R.string.MirrlyGhostOptDontReadMessages, R.string.MirrlyHubGhostTitle, R.string.MirrlySettingsSearchKwGhost, "dont read messages receipt checkmark"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 57, SearchTarget.ACTION_GHOST, 0xFF6373B8, 0xFF3B4982, R.drawable.mirrly_settings_ghost, R.string.MirrlyGhostOptDontReadStories, R.string.MirrlyHubGhostTitle, R.string.MirrlySettingsSearchKwGhost, "dont read stories view stealth"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 58, SearchTarget.ACTION_GHOST, 0xFF6373B8, 0xFF3B4982, R.drawable.mirrly_settings_ghost, R.string.MirrlyGhostOptDontSendOnline, R.string.MirrlyHubGhostTitle, R.string.MirrlySettingsSearchKwGhost, "dont send online offline status presence"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 59, SearchTarget.ACTION_GHOST, 0xFF6373B8, 0xFF3B4982, R.drawable.mirrly_settings_ghost, R.string.MirrlyGhostOptDontSendTyping, R.string.MirrlyHubGhostTitle, R.string.MirrlySettingsSearchKwGhost, "dont send typing upload recording progress"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 60, SearchTarget.ACTION_GHOST, 0xFF6373B8, 0xFF3B4982, R.drawable.mirrly_settings_ghost, R.string.MirrlyGhostOptAutoOffline, R.string.MirrlyHubGhostTitle, R.string.MirrlySettingsSearchKwGhost, "auto offline packet status"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 112, SearchTarget.ACTION_FOLDERS, 0xFF3A9BFF, 0xFF2374E1, R.drawable.mirrly_settings_folders, R.string.MirrlyHubFoldersTitle, R.string.MirrlyHubHeaderMessaging, R.string.MirrlySettingsSearchKwFolders, "folders tabs icons emoji add to folder channel menu counter all chats unlimited pins archive"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 104, SearchTarget.ACTION_FOLDERS, 0xFF3A9BFF, 0xFF2374E1, R.drawable.mirrly_settings_folders, R.string.MirrlyChatsUnlimitedPins, R.string.MirrlyHubFoldersTitle, R.string.MirrlySettingsSearchKwUnlimitedPins, "unlimited pinned chats pin limit folders archive"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 25, SearchTarget.ACTION_FOLDERS, 0xFF3A9BFF, 0xFF2374E1, R.drawable.mirrly_settings_folders, R.string.MirrlyInterfaceHideArchive, R.string.MirrlyHubFoldersTitle, R.string.MirrlySettingsSearchKwFolders, "archive hide chats list"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 113, SearchTarget.ACTION_FOLDERS, 0xFF3A9BFF, 0xFF2374E1, R.drawable.mirrly_settings_folders, R.string.MirrlyFoldersChatMenuToggle, R.string.MirrlyHubFoldersTitle, R.string.MirrlySettingsSearchKwFolders, "add to folder channel chat three dots menu"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 114, SearchTarget.ACTION_FOLDERS, 0xFF3A9BFF, 0xFF2374E1, R.drawable.mirrly_settings_folders, R.string.MirrlyFoldersHeaderTabs, R.string.MirrlyHubFoldersTitle, R.string.MirrlySettingsSearchKwFolders, "tab style icons emoji text auto icon"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 115, SearchTarget.ACTION_FOLDERS, 0xFF3A9BFF, 0xFF2374E1, R.drawable.mirrly_settings_folders, R.string.MirrlyFoldersHideAllChatsToggle, R.string.MirrlyHubFoldersTitle, R.string.MirrlySettingsSearchKwFolders, "hide all chats tab"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 116, SearchTarget.ACTION_FOLDERS, 0xFF3A9BFF, 0xFF2374E1, R.drawable.mirrly_settings_folders, R.string.MirrlyFoldersCounterModeTitle, R.string.MirrlyHubFoldersTitle, R.string.MirrlySettingsSearchKwFolders, "unread counter unmuted hide badges"));
        searchTargets.add(new SearchTarget(ID_SEARCH_BASE + 61, SearchTarget.ACTION_PLUGINS, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.mirrly_settings_plugins, R.string.Plugins, R.string.MirrlyHubHeaderProject, R.string.PluginsInfo, "plugins catalog python sdk extensions scripts hooks"));
    }

    @Override
    public View createView(Context context) {
        View view = super.createView(context);
        refreshLiveTelemetry(false);
        return view;
    }

    @Override
    public void onResume() {
        super.onResume();
        pollingStats = true;
        AndroidUtilities.cancelRunOnUIThread(statsUpdateRunnable);
        AndroidUtilities.runOnUIThread(statsUpdateRunnable, 150);
    }

    @Override
    public void onPause() {
        super.onPause();
        pollingStats = false;
        AndroidUtilities.cancelRunOnUIThread(statsUpdateRunnable);
    }

    @Override
    protected void setupMenu(SimpleActionBarMenu menu) {
        onboardingItem = menu.addItem(MENU_ONBOARDING, R.drawable.outline_question_mark, getResourceProvider());
        onboardingItem.setContentDescription(LocaleController.getString(R.string.MirrlyHubOnboardingTitle));
        searchItem = menu.addItem(MENU_SEARCH, R.drawable.outline_header_search, getResourceProvider())
                .setIsSearchField(true)
                .setActionBarMenuItemSearchListener(new ActionBarMenuItem.ActionBarMenuItemSearchListener() {
                    @Override
                    public void onSearchCollapse() {
                        searching = false;
                        searchQuery = "";
                        if (onboardingItem != null) {
                            onboardingItem.setVisibility(View.VISIBLE);
                        }
                        if (listView != null && listView.adapter != null) {
                            listView.adapter.update(true);
                            listView.post(() -> updateActionBarVisible(true));
                        } else {
                            updateActionBarVisible(true);
                        }
                    }

                    @Override
                    public void onSearchExpand() {
                        searching = true;
                        searchQuery = "";
                        if (onboardingItem != null) {
                            onboardingItem.setVisibility(View.GONE);
                        }
                        updateActionBarVisible(true);
                        if (listView != null && listView.adapter != null) {
                            listView.adapter.update(true);
                        }
                    }

                    @Override
                    public void onTextChanged(EditText editText) {
                        searchQuery = editText != null ? editText.getText().toString() : "";
                        if (listView != null && listView.adapter != null) {
                            listView.adapter.update(true);
                        }
                    }
                });
        searchItem.setSearchFieldHint(LocaleController.getString(R.string.MirrlySettingsSearchHint));
    }

    @Override
    protected void onMenuItemClick(int id) {
        if (id == MENU_ONBOARDING) {
            presentFragment(new MirrlyOnboardingActivity(false));
        }
    }

    @Override
    public boolean isSwipeBackEnabled(MotionEvent event) {
        return !searching && super.isSwipeBackEnabled(event);
    }

    @Override
    protected boolean shouldForceActionBarTitle() {
        return searching;
    }

    @Override
    protected CharSequence getScreenTitle() {
        return LocaleController.getString(R.string.MirrlyHubTitle);
    }

    private CharSequence[] buildHeroSubtitles() {
        return new CharSequence[]{
                MirrlyUiKit.formatClientVersion() + " • " + LocaleController.getString(R.string.MirrlyHeroSubtitleOpenSource),
                "mirrlyengine • GNU GPLv3"
        };
    }

    private String formatVaultBadge() {
        int deleted = org.telegram.messenger.mirrly.MirrlyDeletedStorage.getInstance(currentAccount).getCount();
        int deletedChats = org.telegram.messenger.mirrly.MirrlyDeletedChatsStorage.getInstance(currentAccount).getChatCount();
        int total = deleted + deletedChats;
        return total > 0 ? String.valueOf(total) : "";
    }

    private String formatNotesBadge() {
        int notes = MirrlyVaultStorage.getInstance(currentAccount).getNotesCount();
        return notes > 0 ? String.valueOf(notes) : "";
    }

    private String formatProfileBadge() {
        switch (MirrlyPhonePrivacyManager.getOwnMode(currentAccount)) {
            case MirrlyPhonePrivacyManager.OWN_MODE_HIDE:
                return LocaleController.getString(R.string.MirrlyPhoneModeText);
            case MirrlyPhonePrivacyManager.OWN_MODE_SPOILER:
                return LocaleController.getString(R.string.MirrlyPhoneModeSpoiler);
            case MirrlyPhonePrivacyManager.OWN_MODE_PARTIAL_MASK:
                return LocaleController.getString(R.string.MirrlyPhoneModePartialMask);
            case MirrlyPhonePrivacyManager.OWN_MODE_SPOOF:
                return LocaleController.getString(R.string.MirrlyPhoneModeSpoof);
            case MirrlyPhonePrivacyManager.OWN_MODE_DEFAULT:
            default:
                return "";
        }
    }

    private void refreshLiveTelemetry(boolean animated) {
        if (listView == null) {
            return;
        }
        MirrlyUiKit.EngineSnapshot snapshot = MirrlyUiKit.EngineSnapshot.capture();
        for (int i = 0, count = listView.getChildCount(); i < count; i++) {
            View child = listView.getChildAt(i);
            if (child instanceof MirrlyUiKit.TelemetryBannerCell) {
                ((MirrlyUiKit.TelemetryBannerCell) child).updateSnapshot(snapshot, animated);
            }
        }
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        MirrlyConfig.load();
        MirrlyFoldersConfig.load();
        MirrlyUiKit.EngineSnapshot snapshot = MirrlyUiKit.EngineSnapshot.capture();

        if (searching) {
            items.add(UItem.asSpace(dp(4)));
            String normalized = searchQuery != null ? searchQuery.trim().toLowerCase(Locale.ROOT) : "";
            int matched = 0;
            for (SearchTarget target : searchTargets) {
                String title = LocaleController.getString(target.titleRes);
                String cat = LocaleController.getString(target.categoryRes);
                String locKeywords = target.keywordsRes != 0 ? LocaleController.getString(target.keywordsRes) : "";
                boolean hit = TextUtils.isEmpty(normalized)
                        || title.toLowerCase(Locale.ROOT).contains(normalized)
                        || cat.toLowerCase(Locale.ROOT).contains(normalized)
                        || locKeywords.toLowerCase(Locale.ROOT).contains(normalized)
                        || target.extraKeywords.contains(normalized);
                if (hit) {
                    matched++;
                    items.add(SettingsActivity.SettingCell.Factory.of(
                            target.id,
                            target.iconTop,
                            target.iconBottom,
                            target.iconRes,
                            title,
                            cat
                    ));
                }
            }
            if (matched == 0) {
                items.add(UItem.asCenterShadow(LocaleController.getString(R.string.MirrlySettingsSearchEmpty)));
            }
            return;
        }

        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_BRAND,
                        R.drawable.mirrly_settings_emblem,
                        true,
                        LocaleController.getString(R.string.MirrlyHubTitle),
                        buildHeroSubtitles(),
                        LocaleController.getString(R.string.MirrlySettingsHeroEasterEgg)
                )
        ));

        items.add(MirrlyUiKit.TelemetryBannerCell.Factory.of(ID_TELEMETRY_BANNER, snapshot));
        items.add(UItem.asShadow(null));

        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_OPEN_ECOSYSTEM,
                0xFF0EA5E9,
                0xFF0284C7,
                R.drawable.msg_openin,
                LocaleController.getString(R.string.MirrlyHubEcosystemTitle),
                LocaleController.getString(R.string.MirrlyHubEcosystemSub),
                "PC · Android"
        ));
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyHubHeaderNetwork)));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_CAT_NETWORK,
                IconBackgroundColors.CYAN.top,
                IconBackgroundColors.CYAN.bottom,
                R.drawable.mirrly_settings_engine,
                LocaleController.getString(R.string.MirrlyHubNetworkTitle),
                LocaleController.getString(R.string.MirrlyHubNetworkSub),
                snapshot.getShortBadge()
        ));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_CAT_VPN,
                0xFF22B573,
                0xFF148554,
                R.drawable.outline_shield_check,
                LocaleController.getString(R.string.MirrlyHubVpnTitle),
                LocaleController.getString(R.string.MirrlyHubVpnSub),
                MirrlyVpnSettingsActivity.getShortHubBadge()
        ));
        if (!org.telegram.messenger.mirrly.MirrlyConfig.isAutoPilotActive()) {
            items.add(SettingsActivity.SettingCell.Factory.of(
                    ID_CAT_MEDIA,
                    IconBackgroundColors.BLUE_ALT.top,
                    IconBackgroundColors.BLUE_ALT.bottom,
                    R.drawable.settings_data,
                    LocaleController.getString(R.string.MirrlyHubMediaTitle),
                    LocaleController.getString(R.string.MirrlyHubMediaSub),
                    MirrlyMediaRescueActivity.getShortHubBadge()
            ));
        }
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyHubHeaderPrivacy)));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_CAT_GHOST,
                0xFF6373B8,
                0xFF3B4982,
                R.drawable.mirrly_settings_ghost,
                LocaleController.getString(R.string.MirrlyHubGhostTitle),
                LocaleController.getString(R.string.MirrlyHubGhostSub),
                MirrlyGhostConfig.getHubShortBadge(currentAccount)
        ));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_CAT_PROFILE,
                IconBackgroundColors.GREEN.top,
                IconBackgroundColors.GREEN.bottom,
                R.drawable.mirrly_settings_phone,
                LocaleController.getString(R.string.MirrlyHubProfileTitle),
                LocaleController.getString(R.string.MirrlyHubProfileSub),
                formatProfileBadge()
        ));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_CAT_PRIVACY,
                0xFF2A9D8F,
                0xFF1B6D63,
                R.drawable.outline_shield_plain_24,
                LocaleController.getString(R.string.MirrlyHubPrivacyTitle),
                LocaleController.getString(R.string.MirrlyHubPrivacySub)
        ));
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyHubHeaderArchive)));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_CAT_VAULT,
                IconBackgroundColors.PURPLE.top,
                IconBackgroundColors.PURPLE.bottom,
                R.drawable.mirrly_settings_vault,
                LocaleController.getString(R.string.MirrlyHubVaultTitle),
                LocaleController.getString(R.string.MirrlyHubVaultSub),
                formatVaultBadge()
        ));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_CAT_NOTES,
                0xFF8E5AE2,
                0xFF6337B5,
                R.drawable.outline_saved_24,
                LocaleController.getString(R.string.MirrlyHubNotesTitle),
                LocaleController.getString(R.string.MirrlyHubNotesSub),
                formatNotesBadge()
        ));
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyHubHeaderMessaging)));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_CAT_CHATS,
                IconBackgroundColors.ORANGE.top,
                IconBackgroundColors.ORANGE.bottom,
                R.drawable.mirrly_settings_chats,
                LocaleController.getString(R.string.MirrlyHubChatsTitle),
                LocaleController.getString(R.string.MirrlyHubChatsSub)
        ));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_CAT_FOLDERS,
                0xFF3A9BFF,
                0xFF2374E1,
                R.drawable.mirrly_settings_folders,
                LocaleController.getString(R.string.MirrlyHubFoldersTitle),
                LocaleController.getString(R.string.MirrlyHubFoldersSub),
                MirrlyFoldersConfig.getShortHubBadge(currentAccount)
        ));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_CAT_CALLS,
                IconBackgroundColors.GREEN.top,
                IconBackgroundColors.GREEN.bottom,
                R.drawable.settings_calls,
                LocaleController.getString(R.string.MirrlyHubCallsTitle),
                LocaleController.getString(R.string.MirrlyHubCallsSub),
                MirrlyCallsSettingsActivity.getShortHubBadge()
        ));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_CAT_TRANSLATOR,
                0xFF20B4A6,
                0xFF13899E,
                R.drawable.msg_translate,
                LocaleController.getString(R.string.MirrlyHubTranslatorTitle),
                LocaleController.getString(R.string.MirrlyHubTranslatorSub),
                org.telegram.messenger.mirrly.MirrlyTranslatorEngine.getProviderShortName(MirrlyConfig.getTranslatorProvider())
        ));
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyHubHeaderAppearance)));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_CAT_CUSTOMIZATION,
                IconBackgroundColors.BLUE_DEEP.top,
                IconBackgroundColors.BLUE_DEEP.bottom,
                R.drawable.mirrly_settings_customization,
                LocaleController.getString(R.string.MirrlyHubStyleTitle),
                LocaleController.getString(R.string.MirrlyHubStyleSub)
        ));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_CAT_INTERFACE,
                IconBackgroundColors.BLUE.top,
                IconBackgroundColors.BLUE.bottom,
                R.drawable.mirrly_settings_interface,
                LocaleController.getString(R.string.MirrlyHubLayoutTitle),
                LocaleController.getString(R.string.MirrlyHubLayoutSub)
        ));
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyHubHeaderSystem)));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_CAT_NOTIFICATIONS,
                IconBackgroundColors.RED.top,
                IconBackgroundColors.RED.bottom,
                R.drawable.settings_sounds,
                LocaleController.getString(R.string.MirrlyHubNotificationsTitle),
                LocaleController.getString(R.string.MirrlyHubNotificationsSub),
                MirrlyNotificationsSettingsActivity.getShortHubBadge()
        ));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_CAT_POWER,
                IconBackgroundColors.ORANGE_DEEP.top,
                IconBackgroundColors.ORANGE_DEEP.bottom,
                R.drawable.settings_power,
                LocaleController.getString(R.string.MirrlyHubPowerTitle),
                LocaleController.getString(R.string.MirrlyHubPowerSub),
                org.telegram.messenger.mirrly.MirrlyPowerTelemetry.getHubShortBadge()
        ));
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyHubHeaderProject)));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_OPEN_FEEDBACK,
                0xFFEF5350,
                0xFFD32F2F,
                R.drawable.mirrly_settings_bug,
                LocaleController.getString(R.string.MirrlyHubFeedbackTitle),
                LocaleController.getString(R.string.MirrlyHubFeedbackSub),
                "GitHub"
        ));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_OPEN_ONBOARDING,
                0xFF22B573,
                0xFF148554,
                R.drawable.outline_question_mark,
                LocaleController.getString(R.string.MirrlyHubOnboardingTitle),
                LocaleController.getString(R.string.MirrlyHubOnboardingSub)
        ));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_CAT_PLUGINS,
                IconBackgroundColors.BLUE.top,
                IconBackgroundColors.BLUE.bottom,
                R.drawable.mirrly_settings_plugins,
                LocaleController.getString(R.string.Plugins),
                LocaleController.getString(R.string.MirrlyHubPluginsSub),
                formatPluginsBadge()
        ));
        items.add(MirrlyUiKit.SupportBannerCell.Factory.of(
                ID_OPEN_SUPPORT,
                IconBackgroundColors.RED.top,
                IconBackgroundColors.RED.bottom,
                R.drawable.mirrly_settings_support,
                LocaleController.getString(R.string.MirrlyHubSupportTitle),
                LocaleController.getString(R.string.MirrlyHubSupportSub)
        ));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_OPEN_ABOUT,
                0xFF8A68F7,
                0xFF5B4CE6,
                R.drawable.settings_mirrly,
                LocaleController.getString(R.string.MirrlyHubAboutTitle),
                LocaleController.getString(R.string.MirrlyHubAboutSub),
                BuildVars.BUILD_VERSION_STRING
        ));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        if (item.id >= ID_SEARCH_BASE) {
            for (SearchTarget target : searchTargets) {
                if (target.id == item.id) {
                    executeSearchAction(target.actionType);
                    return;
                }
            }
            return;
        }
        switch (item.id) {
            case ID_TELEMETRY_BANNER:
                MirrlyUiKit.showEngineDiagnosticsSheet(this, getResourceProvider(), this::refreshAllState);
                break;

            case ID_OPEN_SUPPORT:
                presentFragment(new MirrlyAboutActivity(MirrlyAboutActivity.TAB_SUPPORT));
                break;

            case ID_OPEN_FEEDBACK:
                MirrlyFeedbackSheet.show(this, MirrlyFeedbackHelper.TYPE_BUG);
                break;

            case ID_OPEN_ONBOARDING:
                presentFragment(new MirrlyOnboardingActivity(false));
                break;

            case ID_CAT_NETWORK:
                presentFragment(new MirrlyNetworkSettingsActivity());
                break;

            case ID_CAT_VPN:
                presentFragment(new MirrlyVpnSettingsActivity());
                break;

            case ID_CAT_PRIVACY:
                presentFragment(new MirrlyPrivacyProtectionActivity());
                break;

            case ID_CAT_NOTES:
                presentFragment(new MirrlyNotesSettingsActivity());
                break;

            case ID_CAT_MEDIA:
                presentFragment(new MirrlyMediaRescueActivity());
                break;

            case ID_CAT_CALLS:
                presentFragment(new MirrlyCallsSettingsActivity());
                break;

            case ID_CAT_POWER:
                presentFragment(new MirrlyPowerActivity());
                break;

            case ID_CAT_NOTIFICATIONS:
                presentFragment(new MirrlyNotificationsSettingsActivity());
                break;

            case ID_CAT_GHOST:
                presentFragment(new MirrlyGhostSettingsActivity());
                break;

            case ID_CAT_VAULT:
                presentFragment(new MirrlyVaultSettingsActivity());
                break;

            case ID_CAT_PROFILE:
                presentFragment(new MirrlyProfileSettingsActivity());
                break;

            case ID_CAT_CHATS:
                presentFragment(new MirrlyChatsSettingsActivity());
                break;

            case ID_CAT_FOLDERS:
                presentFragment(new MirrlyFoldersSettingsActivity());
                break;

            case ID_CAT_TRANSLATOR:
                presentFragment(new MirrlyTranslatorSettingsActivity());
                break;

            case ID_CAT_CUSTOMIZATION:
                presentFragment(new MirrlyCustomizationActivity());
                break;

            case ID_CAT_INTERFACE:
                presentFragment(new MirrlyInterfaceSettingsActivity());
                break;

            case ID_CAT_PLUGINS:
                presentFragment(new com.exteragram.messenger.plugins.ui.PluginsActivity());
                break;

            case ID_OPEN_ABOUT:
                presentFragment(new MirrlyAboutActivity(MirrlyAboutActivity.TAB_PROJECT));
                break;

            case ID_OPEN_ECOSYSTEM:
                presentFragment(new MirrlyAboutActivity(MirrlyAboutActivity.TAB_PROJECTS));
                break;
        }
    }

    private void executeSearchAction(int actionType) {
        AndroidUtilities.hideKeyboard(fragmentView);
        switch (actionType) {
            case SearchTarget.ACTION_NETWORK:
                presentFragment(new MirrlyNetworkSettingsActivity());
                break;
            case SearchTarget.ACTION_VAULT:
                presentFragment(new MirrlyVaultSettingsActivity());
                break;
            case SearchTarget.ACTION_CHATS:
                presentFragment(new MirrlyChatsSettingsActivity());
                break;
            case SearchTarget.ACTION_DIAGNOSTICS:
                MirrlyUiKit.showEngineDiagnosticsSheet(this, getResourceProvider(), this::refreshAllState);
                break;
            case SearchTarget.ACTION_SUPPORT:
                presentFragment(new MirrlyAboutActivity(MirrlyAboutActivity.TAB_SUPPORT));
                break;
            case SearchTarget.ACTION_ABOUT:
                presentFragment(new MirrlyAboutActivity(MirrlyAboutActivity.TAB_PROJECT));
                break;
            case SearchTarget.ACTION_ECOSYSTEM:
                presentFragment(new MirrlyAboutActivity(MirrlyAboutActivity.TAB_PROJECTS));
                break;
            case SearchTarget.ACTION_CHECK_UPDATES:
                presentFragment(new MirrlyAboutActivity(MirrlyAboutActivity.TAB_PROJECT, true));
                break;
            case SearchTarget.ACTION_PROXY_LIST:
                presentFragment(new ProxyListActivity());
                break;
            case SearchTarget.ACTION_NOTES_CHAT:
                presentFragment(new MirrlyNotesChatActivity());
                break;
            case SearchTarget.ACTION_PROFILE:
                presentFragment(new MirrlyProfileSettingsActivity());
                break;
            case SearchTarget.ACTION_CUSTOMIZATION:
            case SearchTarget.ACTION_CUSTOMIZATION_PRESETS:
                presentFragment(new MirrlyCustomizationActivity(MirrlyCustomizationActivity.TAB_PRESETS));
                break;
            case SearchTarget.ACTION_CUSTOMIZATION_CONTRAST:
                presentFragment(new MirrlyCustomizationActivity(MirrlyCustomizationActivity.TAB_CONTRAST));
                break;
            case SearchTarget.ACTION_CUSTOMIZATION_GLASS:
                presentFragment(new MirrlyCustomizationActivity(MirrlyCustomizationActivity.TAB_GLASS));
                break;
            case SearchTarget.ACTION_CUSTOMIZATION_APPEARANCE:
                presentFragment(new MirrlyCustomizationActivity(MirrlyCustomizationActivity.TAB_APPEARANCE));
                break;
            case SearchTarget.ACTION_INTERFACE_HOME:
                presentFragment(new MirrlyInterfaceSettingsActivity(MirrlyInterfaceSettingsActivity.TAB_HOME));
                break;
            case SearchTarget.ACTION_INTERFACE_BOTTOM_BAR:
                presentFragment(new MirrlyInterfaceSettingsActivity(MirrlyInterfaceSettingsActivity.TAB_BOTTOM_BAR));
                break;
            case SearchTarget.ACTION_INTERFACE_MORE_MENU:
                presentFragment(new MirrlyInterfaceSettingsActivity(MirrlyInterfaceSettingsActivity.TAB_MORE_MENU));
                break;
            case SearchTarget.ACTION_INTERFACE_MSG_MENU:
                presentFragment(new MirrlyInterfaceSettingsActivity(MirrlyInterfaceSettingsActivity.TAB_MESSAGE_MENU));
                break;
            case SearchTarget.ACTION_TRANSLATOR:
                presentFragment(new MirrlyTranslatorSettingsActivity());
                break;
            case SearchTarget.ACTION_DATACENTER_STATUS:
                presentFragment(new MirrlyDatacenterActivity());
                break;

            case SearchTarget.ACTION_ENGINE_BENCHMARK:
                presentFragment(new MirrlyEngineBenchmarkActivity());
                break;
            case SearchTarget.ACTION_DELETED_CHAT:
                presentFragment(new MirrlyDeletedChatActivity());
                break;
            case SearchTarget.ACTION_DELETED_CHATS_LIST:
                presentFragment(new MirrlyDeletedChatsListActivity());
                break;
            case SearchTarget.ACTION_POWER:
                presentFragment(new MirrlyPowerActivity());
                break;
            case SearchTarget.ACTION_POWER_CONTROL:
                presentFragment(new MirrlyPowerActivity(MirrlyPowerActivity.TAB_CONTROL));
                break;
            case SearchTarget.ACTION_NOTIFICATIONS:
                presentFragment(new MirrlyNotificationsSettingsActivity());
                break;
            case SearchTarget.ACTION_CALLS:
                presentFragment(new MirrlyCallsSettingsActivity());
                break;
            case SearchTarget.ACTION_VPN:
                presentFragment(new MirrlyVpnSettingsActivity());
                break;
            case SearchTarget.ACTION_PRIVACY:
                presentFragment(new MirrlyPrivacyProtectionActivity());
                break;
            case SearchTarget.ACTION_NOTES:
                presentFragment(new MirrlyNotesSettingsActivity());
                break;
            case SearchTarget.ACTION_FEEDBACK:
                MirrlyFeedbackSheet.show(this, MirrlyFeedbackHelper.TYPE_BUG);
                break;
            case SearchTarget.ACTION_ONBOARDING:
                presentFragment(new MirrlyOnboardingActivity(false));
                break;
            case SearchTarget.ACTION_CALLS_MEDIA:
                presentFragment(new MirrlyCallsSettingsActivity(MirrlyCallsSettingsActivity.TAB_MEDIA));
                break;
            case SearchTarget.ACTION_CALLS_BEHAVIOR:
                presentFragment(new MirrlyCallsSettingsActivity(MirrlyCallsSettingsActivity.TAB_BEHAVIOR));
                break;
            case SearchTarget.ACTION_GHOST:
                presentFragment(new MirrlyGhostSettingsActivity());
                break;
            case SearchTarget.ACTION_PLUGINS:
                presentFragment(new com.exteragram.messenger.plugins.ui.PluginsActivity());
                break;
            case SearchTarget.ACTION_MEDIA_RESCUE:
                if (org.telegram.messenger.mirrly.MirrlyConfig.isAutoPilotActive()) {
                    presentFragment(new MirrlyAutoPilotActivity());
                    BulletinFactory.of(this).createSimpleBulletin(
                            R.raw.info,
                            LocaleController.getString(R.string.MirrlyAutoPilotManualLockedToast)
                    ).show();
                } else {
                    presentFragment(new MirrlyMediaRescueActivity());
                }
                break;
            case SearchTarget.ACTION_AUTOPILOT:
                presentFragment(new MirrlyAutoPilotActivity());
                break;
            case SearchTarget.ACTION_FOLDERS:
                presentFragment(new MirrlyFoldersSettingsActivity());
                break;
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            if (item.id == ID_OPEN_FEEDBACK && view != null) {
            org.telegram.ui.Components.ItemOptions options = org.telegram.ui.Components.ItemOptions.makeOptions(this, view);
            if (listView != null) {
                options.setScrimViewBackground(listView.getClipBackground(view));
            }
            options.add(
                    R.drawable.mirrly_settings_bug,
                    LocaleController.getString(R.string.MirrlyHubFeedbackTitle),
                    () -> MirrlyFeedbackSheet.show(this, MirrlyFeedbackHelper.TYPE_BUG)
            );
            options.add(
                    R.drawable.mirrly_about_github,
                    LocaleController.getString(R.string.MirrlyFeedbackOpenGithubBtn),
                    () -> {
                        if (getParentActivity() != null) {
                            MirrlyFeedbackHelper.EnvironmentSnapshot snap = MirrlyFeedbackHelper.captureEnvironmentSnapshot(getParentActivity());
                            MirrlyFeedbackHelper.IssueLinkResult issue = MirrlyFeedbackHelper.buildGitHubIssue(
                                    MirrlyFeedbackHelper.TYPE_BUG, "", "", snap, true
                            );
                            Browser.openUrl(getParentActivity(), issue.url);
                        }
                    }
            );
            options.add(
                    R.drawable.mirrly_about_channel,
                    LocaleController.getString(R.string.MirrlyFeedbackOpenTelegramRow),
                    () -> {
                        if (getParentActivity() != null) {
                            Browser.openUrl(getParentActivity(), MirrlyFeedbackHelper.URL_TG_CHANNEL);
                        }
                    }
            );
            options.add(
                    R.drawable.msg_copy,
                    LocaleController.getString(R.string.MirrlyFeedbackCopyReportRow),
                    () -> {
                        MirrlyFeedbackHelper.EnvironmentSnapshot snap = MirrlyFeedbackHelper.captureEnvironmentSnapshot(getParentActivity());
                        String report = MirrlyFeedbackHelper.composePlainTextReport(
                                MirrlyFeedbackHelper.TYPE_BUG, "", "", snap, true
                        );
                        MirrlyUiKit.copyTextWithBulletin(
                                this,
                                report,
                                LocaleController.getString(R.string.MirrlyFeedbackCopiedToast),
                                null,
                                getResourceProvider()
                        );
                    }
            );
            options.show();
            return true;
        }
        return false;
        }
        if (item.id == ID_TELEMETRY_BANNER || item.id == ID_CAT_NETWORK) {
            MirrlyUiKit.showQuickEngineOptions(
                    this,
                    view,
                    listView != null ? listView.getClipBackground(view) : null,
                    getResourceProvider(),
                    this::refreshAllState
            );
            return true;
        }
        if (item.id == ID_CAT_VPN && view != null) {
            org.telegram.ui.Components.ItemOptions options = org.telegram.ui.Components.ItemOptions.makeOptions(this, view);
            if (listView != null) {
                options.setScrimViewBackground(listView.getClipBackground(view));
            }
            options.add(
                    R.drawable.msg_settings,
                    LocaleController.getString(R.string.Settings),
                    () -> presentFragment(new MirrlyVpnSettingsActivity())
            );
            options.add(
                    R.drawable.msg_retry,
                    LocaleController.getString(R.string.MirrlyMasqueRefreshAction),
                    () -> {
                        if (org.telegram.messenger.mirrly.masque.MasqueIdentityStore.hasIdentityNonBlocking(getParentActivity())) {
                            org.telegram.messenger.mirrly.masque.MasqueProxyController.reconnectAsync(getParentActivity(), this::refreshAllState);
                            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyMasqueReconnectedToast)).show();
                        } else {
                            MirrlyMasqueSetupSheet.show(getParentActivity(), this, false);
                        }
                    }
            );
            options.show();
            return true;
        }
        if (item.id == ID_CAT_CALLS && view != null) {
            org.telegram.ui.Components.ItemOptions options = org.telegram.ui.Components.ItemOptions.makeOptions(this, view);
            if (listView != null) {
                options.setScrimViewBackground(listView.getClipBackground(view));
            }
            options.add(
                    R.drawable.settings_calls,
                    LocaleController.getString(R.string.MirrlyCallsTabMedia),
                    () -> presentFragment(new MirrlyCallsSettingsActivity(MirrlyCallsSettingsActivity.TAB_MEDIA))
            );
            options.add(
                    R.drawable.msg_settings,
                    LocaleController.getString(R.string.MirrlyCallsTabBehavior),
                    () -> presentFragment(new MirrlyCallsSettingsActivity(MirrlyCallsSettingsActivity.TAB_BEHAVIOR))
            );
            options.show();
            return true;
        }
        if (item.id == ID_CAT_NOTES && view != null) {
            org.telegram.ui.Components.ItemOptions options = org.telegram.ui.Components.ItemOptions.makeOptions(this, view);
            if (listView != null) {
                options.setScrimViewBackground(listView.getClipBackground(view));
            }
            options.add(
                    R.drawable.outline_saved_24,
                    LocaleController.getString(R.string.MirrlyVaultOpenNotesChat),
                    () -> presentFragment(new MirrlyNotesChatActivity())
            );
            options.add(
                    R.drawable.msg_settings,
                    LocaleController.getString(R.string.Settings),
                    () -> presentFragment(new MirrlyNotesSettingsActivity())
            );
            options.show();
            return true;
        }
        if (item.id == ID_CAT_GHOST && view != null) {
            org.telegram.ui.Components.ItemOptions options = org.telegram.ui.Components.ItemOptions.makeOptions(this, view);
            if (listView != null) {
                options.setScrimViewBackground(listView.getClipBackground(view));
            }
            boolean active = MirrlyGhostConfig.isMasterGhostActive(currentAccount);
            options.add(
                    R.drawable.mirrly_settings_ghost,
                    LocaleController.getString(active ? R.string.MirrlyGhostHubMenuDisable : R.string.MirrlyGhostHubMenuEnable),
                    () -> {
                        int res = MirrlyGhostController.toggleMasterGhost(currentAccount);
                        if (res == MirrlyGhostController.TOGGLE_RESULT_ALL_LOCKED) {
                            org.telegram.messenger.BotWebViewVibrationEffect.APP_ERROR.vibrate();
                            org.telegram.ui.Components.BulletinFactory.of(this)
                                    .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.MirrlyGhostToastAllLocked))
                                    .show();
                        } else {
                            org.telegram.ui.Components.BulletinFactory.of(this)
                                    .createSimpleBulletin(
                                            res == MirrlyGhostController.TOGGLE_RESULT_ENABLED ? R.raw.done : R.raw.info,
                                            LocaleController.getString(res == MirrlyGhostController.TOGGLE_RESULT_ENABLED
                                                    ? R.string.MirrlyGhostToastEnabled
                                                    : R.string.MirrlyGhostToastDisabled)
                                    )
                                    .show();
                        }
                        refreshAllState();
                    }
            );
            options.add(
                    R.drawable.msg_settings,
                    LocaleController.getString(R.string.MirrlyGhostHubMenuOpen),
                    () -> presentFragment(new MirrlyGhostSettingsActivity())
            );
            options.show();
            return true;
        }
        if (item.id == ID_CAT_POWER && view != null) {
            org.telegram.ui.Components.ItemOptions options = org.telegram.ui.Components.ItemOptions.makeOptions(this, view);
            if (listView != null) {
                options.setScrimViewBackground(listView.getClipBackground(view));
            }
            options.add(
                    R.drawable.msg_settings,
                    LocaleController.getString(R.string.MirrlyHubPowerMenuControl),
                    () -> presentFragment(new MirrlyPowerActivity(MirrlyPowerActivity.TAB_CONTROL))
            );
            options.add(
                    R.drawable.msg_stats,
                    LocaleController.getString(R.string.MirrlyHubPowerMenuAnalytics),
                    () -> presentFragment(new MirrlyPowerActivity(MirrlyPowerActivity.TAB_ANALYTICS))
            );
            options.show();
            return true;
        }
        if (item.id == ID_CAT_PROFILE && view != null) {
            org.telegram.ui.Components.ItemOptions options = org.telegram.ui.Components.ItemOptions.makeOptions(this, view);
            if (listView != null) {
                options.setScrimViewBackground(listView.getClipBackground(view));
            }
            boolean hidden = MirrlyPhonePrivacyManager.getOwnMode(currentAccount) != MirrlyPhonePrivacyManager.OWN_MODE_DEFAULT;
            options.add(
                    R.drawable.mirrly_settings_phone,
                    LocaleController.getString(hidden ? R.string.MirrlyHubProfileMenuReveal : R.string.MirrlyHubProfileMenuSpoiler),
                    () -> {
                        MirrlyPhonePrivacyManager.setOwnMode(
                                currentAccount,
                                hidden ? MirrlyPhonePrivacyManager.OWN_MODE_DEFAULT : MirrlyPhonePrivacyManager.OWN_MODE_SPOILER
                        );
                        refreshAllState();
                    }
            );
            options.add(
                    R.drawable.msg_settings,
                    LocaleController.getString(R.string.MirrlyHubProfileMenuOpen),
                    () -> presentFragment(new MirrlyProfileSettingsActivity())
            );
            options.show();
            return true;
        }
        if (item.id == ID_OPEN_FEEDBACK && view != null) {
            org.telegram.ui.Components.ItemOptions options = org.telegram.ui.Components.ItemOptions.makeOptions(this, view);
            if (listView != null) {
                options.setScrimViewBackground(listView.getClipBackground(view));
            }
            options.add(
                    R.drawable.mirrly_settings_bug,
                    LocaleController.getString(R.string.MirrlyHubFeedbackTitle),
                    () -> MirrlyFeedbackSheet.show(this, MirrlyFeedbackHelper.TYPE_BUG)
            );
            options.add(
                    R.drawable.mirrly_about_github,
                    LocaleController.getString(R.string.MirrlyFeedbackOpenGithubBtn),
                    () -> {
                        if (getParentActivity() != null) {
                            MirrlyFeedbackHelper.EnvironmentSnapshot snap = MirrlyFeedbackHelper.captureEnvironmentSnapshot(getParentActivity());
                            MirrlyFeedbackHelper.IssueLinkResult issue = MirrlyFeedbackHelper.buildGitHubIssue(
                                    MirrlyFeedbackHelper.TYPE_BUG, "", "", snap, true
                            );
                            Browser.openUrl(getParentActivity(), issue.url);
                        }
                    }
            );
            options.add(
                    R.drawable.mirrly_about_channel,
                    LocaleController.getString(R.string.MirrlyFeedbackOpenTelegramRow),
                    () -> {
                        if (getParentActivity() != null) {
                            Browser.openUrl(getParentActivity(), MirrlyFeedbackHelper.URL_TG_CHANNEL);
                        }
                    }
            );
            options.add(
                    R.drawable.msg_copy,
                    LocaleController.getString(R.string.MirrlyFeedbackCopyReportRow),
                    () -> {
                        MirrlyFeedbackHelper.EnvironmentSnapshot snap = MirrlyFeedbackHelper.captureEnvironmentSnapshot(getParentActivity());
                        String report = MirrlyFeedbackHelper.composePlainTextReport(
                                MirrlyFeedbackHelper.TYPE_BUG, "", "", snap, true
                        );
                        MirrlyUiKit.copyTextWithBulletin(
                                this,
                                report,
                                LocaleController.getString(R.string.MirrlyFeedbackCopiedToast),
                                null,
                                getResourceProvider()
                        );
                    }
            );
            options.show();
            return true;
        }
        return false;
    }

    private void refreshAllState() {
        refreshLiveTelemetry(true);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    private String formatPluginsBadge() {
        if (!com.exteragram.messenger.plugins.PluginsController.isPluginEngineSupported()) {
            return null;
        }
        if (com.exteragram.messenger.ExteraConfig.INSTANCE.getPluginsSafeMode()) {
            return LocaleController.getString(R.string.PluginsSafeMode);
        }
        if (!com.exteragram.messenger.ExteraConfig.INSTANCE.getPluginsEngine()) {
            return LocaleController.getString(R.string.NotificationsOff);
        }
        int active = 0;
        for (com.exteragram.messenger.plugins.Plugin p : com.exteragram.messenger.plugins.PluginsController.getInstance().getPlugins().values()) {
            if (p != null && p.isEnabled()) {
                active++;
            }
        }
        return active > 0 ? String.valueOf(active) : null;
    }

    private long lastPowerStatsRefreshMs = 0L;

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.didSetNewTheme) {
            if (listView != null) {
                for (int i = 0; i < listView.getChildCount(); i++) {
                    android.view.View c = listView.getChildAt(i);
                    if (c instanceof org.telegram.ui.ActionBar.Theme.Colorable) {
                        ((org.telegram.ui.ActionBar.Theme.Colorable) c).updateColors();
                    }
                    c.invalidate();
                }
            }
            return;
        }
        if (id == NotificationCenter.mirrlyPowerStatsUpdated) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - lastPowerStatsRefreshMs < 3500L) {
                return;
            }
            lastPowerStatsRefreshMs = now;
            refreshAllState();
            return;
        }
        if (id == NotificationCenter.proxySettingsChanged
                || id == NotificationCenter.mirrlyNotesDidUpdate
                || id == NotificationCenter.mirrlyDeletedDidUpdate
                || id == NotificationCenter.mirrlyDeletedChatsDidUpdate
                || id == NotificationCenter.mirrlyTranslatorSettingsChanged
                || id == NotificationCenter.mirrlyPowerPolicyChanged
                || id == NotificationCenter.mirrlyNotificationSettingsChanged
                || id == NotificationCenter.mirrlyMasqueStateChanged
                || id == NotificationCenter.mirrlyCallSettingsChanged
                || id == NotificationCenter.mirrlyGhostModeChanged
                || id == NotificationCenter.mirrlyFoldersSettingsChanged
                || id == NotificationCenter.mirrlyChatsSettingsChanged
                || id == NotificationCenter.mirrlyInterfaceSettingsChanged
                || id == NotificationCenter.mirrlyBlockedUsersUpdated
                || id == NotificationCenter.mirrlyPhonePrivacyChanged
                || id == NotificationCenter.pluginsUpdated
                || id == NotificationCenter.pluginsPySdkInfoChanged) {
            refreshAllState();
        }
    }
}
