package org.telegram.messenger.mirrly;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.utils.glass.GlassEngine;
import org.telegram.utils.recorder.round.RoundVideoSession;
import org.telegram.utils.settings.SharedSettings;
import org.telegram.messenger.BuildConfig;

import android.os.Build;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

public final class MirrlyConfig {

    private static final String PREFS_NAME = "mirrly_config";
    private static final String KEY_TLS_DEFAULT_MIGRATED_V1 = "tls_default_disabled_migrated_v1";
    private static final String KEY_TLS_DEFAULT_MIGRATED_V2 = "tls_default_enabled_migrated_v2";
    private static final String KEY_TLS_ALL_DISABLED_MIGRATED_V3 = "tls_all_disabled_migrated_v3";
    private static final String KEY_TLS_ALL_DISABLED_MIGRATED_V4 = "tls_all_disabled_migrated_v4";
    private static final String KEY_TLS_USER_OVERRIDE = "tls_user_override";
    private static final String KEY_PORTS_DEFAULT_MIGRATED_V1 = "ports_default_10889_1444_migrated_v1";
    private static final String KEY_ALL_BYPASS_DEFAULT_ON_V2 = "all_bypass_default_on_migrated_v2";
    private static final String KEY_CALLS_CONFLICT_CLEANUP_V2 = "calls_conflict_cleanup_v2";
    private static final String KEY_CALLS_MASQUE_STRICT_MAX_V2 = "calls_masque_strict_max_v2";
    private static final String KEY_CALLS_MASQUE_STRICT_MAX_V3 = "calls_masque_strict_max_v3";
    private static final String KEY_DIALOGS_HEADER_DEFAULT_V1 = "dialogs_glass_header_default_on_v1";
    private static final String KEY_NETWORK_MEDIA_DEFAULTS_MIGRATED_V3 = "network_media_defaults_migrated_v4";
    private static final String KEY_NETWORK_DEFAULTS_NOTICE_STATE_V1 = "network_defaults_notice_state_v2";
    private static final String KEY_NETWORK_DEFAULTS_BACKUP_V1 = "network_defaults_backup_v2";
    private static final String KEY_NETWORK_DEFAULTS_USER_DECLINED_V1 = "network_defaults_user_declined_v1";
    private static final String KEY_FORCE_CELLULAR_CLEANUP_V1 = "mirrly_force_cellular_cleanup_v1";
    private static final String KEY_FORCE_CELLULAR_CLEANUP_V2 = "mirrly_force_cellular_cleanup_v2";
    private static final String KEY_MASQUE_ALWAYS_ACTIVE_V1 = "mirrly_masque_always_active_v1";

    public static final int MAP_PROVIDER_GOOGLE = 0;
    public static final int MAP_PROVIDER_YANDEX = 1;

    public static final int OWN_CHAT_TAG_PILL_ABOVE = 0;
    public static final int OWN_CHAT_TAG_INSIDE_BUBBLE = 1;

    public static final int OWN_TAG_COLOR_AUTO = 0;
    public static final int OWN_TAG_COLOR_ACCENT = 1;
    public static final int OWN_TAG_COLOR_NEUTRAL = 2;
    public static final int OWN_TAG_COLOR_GLASS = 3;

    public static final int CONFIRM_TYPE_STICKERS = 1;
    public static final int CONFIRM_TYPE_GIFS = 1 << 1;
    public static final int CONFIRM_TYPE_VOICE = 1 << 2;
    public static final int CONFIRM_TYPE_ROUND_VIDEO = 1 << 3;
    public static final int CONFIRM_TYPE_MEDIA_ATTACH = 1 << 4;
    public static final int CONFIRM_TYPES_DEFAULT = CONFIRM_TYPE_STICKERS | CONFIRM_TYPE_GIFS;
    public static final int CONFIRM_TYPES_ALL =
            CONFIRM_TYPE_STICKERS | CONFIRM_TYPE_GIFS | CONFIRM_TYPE_VOICE | CONFIRM_TYPE_ROUND_VIDEO | CONFIRM_TYPE_MEDIA_ATTACH;
    public static final int CONFIRM_MODE_FROSTED_SHEET = 0;
    public static final int CONFIRM_MODE_DIALOG = 1;

    public static final int ROUND_CAMERA_FRONT = 0;
    public static final int ROUND_CAMERA_BACK = 1;
    public static final int ROUND_CAMERA_LAST = 2;

    public static final int CLEAN_META_GPS = 1;
    public static final int CLEAN_META_DEVICE = 1 << 1;
    public static final int CLEAN_META_TIMESTAMPS = 1 << 2;
    public static final int CLEAN_META_XMP_THUMB = 1 << 3;
    public static final int CLEAN_META_VIDEO = 1 << 4;
    public static final int CLEAN_META_FILENAME = 1 << 5;
    public static final int CLEAN_META_ALL =
            CLEAN_META_GPS | CLEAN_META_DEVICE | CLEAN_META_TIMESTAMPS | CLEAN_META_XMP_THUMB | CLEAN_META_VIDEO | CLEAN_META_FILENAME;

    public static final int CHAT_SOUND_STREAM_SYSTEM = 0;
    public static final int CHAT_SOUND_STREAM_MUSIC = 1;
    public static final int CHAT_SOUND_STREAM_NOTIFICATION = 2;

    public static final int VIB_CAT_UI = 1;
    public static final int VIB_CAT_STICKERS = 1 << 1;
    public static final int VIB_CAT_NOTIFICATIONS = 1 << 2;
    public static final int VIB_CAT_CALLS = 1 << 3;
    public static final int VIB_CAT_MINI_APPS = 1 << 4;
    public static final int VIB_CAT_ALL =
            VIB_CAT_UI | VIB_CAT_STICKERS | VIB_CAT_NOTIFICATIONS | VIB_CAT_CALLS | VIB_CAT_MINI_APPS;

    public static final int BLOCKED_REPLIES_SHOW = 0;
    public static final int BLOCKED_REPLIES_MASK = 1;
    public static final int BLOCKED_REPLIES_HIDE_WHOLE = 2;

    public static final int DEFAULT_SOCKS5_PORT = 10889;
    public static final int DEFAULT_MTPROTO_PORT = 1444;
    public static final String LOCALHOST = "127.0.0.1";

    public static volatile int effectiveSocks5Port = DEFAULT_SOCKS5_PORT;
    public static volatile int effectiveMtprotoPort = DEFAULT_MTPROTO_PORT;

    public static volatile boolean saveEditHistory = false;
    public static volatile boolean saveDeletedMessages = false;
    private static final Set<Long> deletedMessagesExcludedDialogs = new HashSet<>();
    private static final Object deletedMessagesExcludedLock = new Object();
    public static volatile boolean saveDeletedChats = false;
    public static volatile int deletedMessageAlphaPercent = 30;
    public static volatile boolean deletedTrashIconEnabled = true;
    public static volatile int deletedTrashIconColor = 0;
    public static volatile int deletedLocalDeletePolicy = 0;
    public static final int DELETED_LOCAL_POLICY_ASK = 0;
    public static final int DELETED_LOCAL_POLICY_ALWAYS_KEEP = 1;
    public static final int DEFAULT_DELETED_TRASH_COLOR = 0xFFE53935;
    public static final int MIN_DELETED_ALPHA_PERCENT = 15;
    public static final int MAX_DELETED_ALPHA_PERCENT = 100;
    public static volatile boolean confirmMediaSend = false;
    public static volatile boolean forwardWithoutAuthor = false;
    public static volatile boolean forwardHideCaption = false;
    public static volatile boolean forwardOpenInMultiSelect = false;
    public static volatile int confirmMediaTypesMask = CONFIRM_TYPES_DEFAULT;
    public static volatile int confirmMediaMode = CONFIRM_MODE_FROSTED_SHEET;
    public static volatile boolean confirmSkipSavedMessages = true;
    public static volatile boolean cleanMediaFingerprints = true;
    public static volatile int cleanMediaMask = CLEAN_META_ALL;
    public static volatile boolean cleanMediaBypassSentCache = true;
    private static final java.util.concurrent.atomic.AtomicInteger cleanMediaSessionCount = new java.util.concurrent.atomic.AtomicInteger(0);
    public static volatile boolean hideSponsoredMessages = true;
    public static volatile boolean hideVideoAds = true;
    public static volatile boolean hideSearchSponsored = true;
    public static volatile boolean enableAdBlock = true;
    private static final CopyOnWriteArraySet<String> adBlockWhitelist = new CopyOnWriteArraySet<>();
    public static volatile boolean messageExportWatermark = true;
    public static volatile boolean messageExportAuthors = true;
    public static volatile boolean messageExportTime = true;
    public static volatile boolean messageExportSource = true;
    public static volatile boolean roundVideoBackCamera = false;
    public static volatile int roundVideoCameraPolicy = ROUND_CAMERA_FRONT;
    public static volatile boolean roundVideoZoomPillEnabled = true;
    public static volatile boolean roundVideoZoomTutorialPending = true;
    public static volatile boolean roundVideoZoomTutorialDismissedForever = false;
    private static final int ROUND_VIDEO_ZOOM_TUTORIAL_VERSION = 2;
    public static volatile boolean inChatSendSound = true;
    public static volatile boolean inChatReceiveSound = true;
    public static volatile int inChatSoundVolumePercent = 100;
    public static volatile boolean inChatReceiveOnlyPrivate = false;
    public static volatile int inChatSoundCooldownMs = 500;
    public static volatile int inChatSoundStream = CHAT_SOUND_STREAM_SYSTEM;
    public static volatile boolean disableAllVibrations = false;
    public static volatile int vibrationDisabledCategoriesMask = 0;
    public static volatile boolean showOwnChatTag = false;
    public static volatile int ownChatTagStyle = OWN_CHAT_TAG_PILL_ABOVE;
    public static volatile boolean ownChatTagAllMessages = false;
    public static volatile int ownChatTagColorMode = OWN_TAG_COLOR_AUTO;
    public static volatile float ownChatTagTextSizeSp = 11.5f;
    public static volatile boolean ownChatTagPillBorder = true;
    public static volatile boolean ownChatTagShowOnBubbleless = true;
    public static volatile String ownChatTagCustomLabel = "";
    public static volatile boolean ownChatTagOverrideRank = false;
    public static volatile boolean hideBlockedUsers = false;
    public static volatile boolean hideBlockedDialogs = true;
    public static volatile boolean hideBlockedRepliesForwards = true;
    public static volatile int hideBlockedRepliesMode = BLOCKED_REPLIES_MASK;
    public static volatile boolean hideBlockedInSearch = true;
    public static volatile boolean hideBlockedTyping = true;
    public static volatile boolean hideBlockedServiceActions = true;
    public static volatile boolean tlsEnabled = false;
    public static volatile boolean dualTransportEnabled = false;
    public static volatile boolean preferMtprotoTransport = false;
    public static volatile boolean voipProxyEnabled = true;
    public static volatile boolean miniAppsProxyEnabled = true;

    public static final String MASQUE_TRANSPORT_AUTO = "auto";
    public static final String MASQUE_TRANSPORT_WIREGUARD = "wireguard";
    public static final String MASQUE_TRANSPORT_HTTP3 = "http3";
    public static final String MASQUE_TRANSPORT_HTTP2 = "http2";

    public static final String MASQUE_CC_BBR3 = "bbr3";
    public static final String MASQUE_CC_BBR = "bbr";
    public static final String MASQUE_CC_CUBIC = "cubic";
    public static final String MASQUE_CC_RENO = "reno";

    public static final String MASQUE_IP_AUTO = "auto";
    public static final String MASQUE_IP_PREFER_IPV4 = "prefer_ipv4";
    public static final String MASQUE_IP_PREFER_IPV6 = "prefer_ipv6";
    public static final String MASQUE_IP_IPV4_ONLY = "ipv4_only";
    public static final String MASQUE_IP_IPV6_ONLY = "ipv6_only";

    public static final int CALL_PRESET_CUSTOM = 0;
    public static final int CALL_PRESET_BALANCED = 1;
    public static final int CALL_PRESET_STRICT_DPI = 2;
    public static final int CALL_PRESET_MAX_QUALITY = 3;
    public static final int CALL_PRESET_ECO = 4;

    public static final int CALL_STUN_AUTO = 0;
    public static final int CALL_STUN_ON = 1;
    public static final int CALL_STUN_OFF = 2;

    public static final int CALL_CONFIRM_OFF = 0;
    public static final int CALL_CONFIRM_ALL = 1;
    public static final int CALL_CONFIRM_VIDEO_ONLY = 2;

    public static final int MASQUE_MTU_MIN = 1280;
    public static final int MASQUE_MTU_DEFAULT = 1280;
    public static final int MASQUE_MTU_MAX = 9000;

    public static final int CALL_AUDIO_CUSTOM_MIN_KBPS = 8;
    public static final int CALL_AUDIO_CUSTOM_MAX_KBPS = 160;
    public static final int CALL_VIDEO_CUSTOM_MIN_KBPS = 300;
    public static final int CALL_VIDEO_CUSTOM_MAX_KBPS = 5000;

    public static volatile String masqueTransportPolicy = MASQUE_TRANSPORT_AUTO;
    public static volatile boolean masqueChromeFingerprint = true;
    public static volatile String masqueCongestionControl = MASQUE_CC_CUBIC;
    public static volatile String masqueIpPolicy = MASQUE_IP_AUTO;
    public static volatile boolean masqueAlwaysActive = false;
    public static volatile boolean masqueKeepWarm = false;
    public static volatile boolean masquePrewarmOnCall = true;
    public static volatile boolean masqueAutoReconnectNetwork = true;
    public static volatile int masqueIdleGraceSeconds = 25;
    public static volatile int masqueMtu = MASQUE_MTU_DEFAULT;
    public static volatile String masqueCustomSni = "";
    public static volatile int masqueSocksPort = 0;
    public static volatile int masqueHttpPort = 0;
    public static volatile boolean masqueSetupDismissed = false;

    public static final int CALL_AUDIO_QUALITY_ECO = 0;
    public static final int CALL_AUDIO_QUALITY_STANDARD = 1;
    public static final int CALL_AUDIO_QUALITY_HD = 2;
    public static final int CALL_AUDIO_QUALITY_STUDIO = 3;

    public static final int CALL_VIDEO_QUALITY_ECO = 0;
    public static final int CALL_VIDEO_QUALITY_STANDARD = 1;
    public static final int CALL_VIDEO_QUALITY_HD = 2;

    public static volatile int callAudioQuality = CALL_AUDIO_QUALITY_STUDIO;
    public static volatile int callAudioCustomKbps = 0;
    public static volatile int callVideoQuality = CALL_VIDEO_QUALITY_HD;
    public static volatile int callVideoCustomKbps = 4000;
    public static volatile boolean callNoiseSuppression = true;
    public static volatile boolean callEchoCancellation = true;
    public static volatile boolean callAutoGainControl = true;
    public static volatile int callStunMarkingMode = CALL_STUN_AUTO;
    public static volatile int callTimeoutBoostSec = 10;
    public static volatile int callConfirmMode = CALL_CONFIRM_OFF;
    public static volatile boolean callConfirmOutgoing = false;
    public static volatile boolean callConfirmGroup = false;
    public static volatile boolean callGroupStartMuted = false;
    public static volatile boolean tlsClientHelloSplit = true;
    public static volatile boolean flowsealPerDcEnabled = true;
    public static volatile boolean forceCellularProfile = false;
    public static volatile String ipFamilyPreference = "DUAL_STACK";
    public static volatile int happyEyeballsDelayMs = 0;
    public static final int MEDIA_GATEWAY_DEFAULT = 0;
    public static final int MEDIA_GATEWAY_FLOWSEAL_220 = 1;
    public static final int MEDIA_GATEWAY_PASSTHROUGH = 2;
    public static volatile boolean tlsSplitAllDomains = true;
    public static volatile boolean wsHttpFallback = true;
    public static volatile int mediaGatewayMode = MEDIA_GATEWAY_DEFAULT;
    public static volatile boolean socks5SafeMediaHandshake = true;
    public static volatile boolean mediaCdnStripe = true;
    public static volatile boolean cfProxyEnabled = true;
    public static volatile String workerDomain = "";
    public static volatile String mtprotoSecret = "";
    // Auto-Pilot v2 extended engine parameters (also hidden in manual UI when Auto-Pilot ON)
    public static volatile String tlsFingerprint = "chrome";
    public static volatile String tlsSplitMode = "sni_mid";
    public static volatile int tlsSplitDelayMs = 5;
    public static volatile boolean tlsRecordFragment = false;
    public static volatile boolean tlsRecordPadding = false;
    public static volatile int tcpMssBytes = 0;
    public static volatile boolean tcpNodelay = true;
    public static volatile boolean socks5Optimistic = true;
    public static volatile int socketRecvBuf = 0;
    public static volatile int socketSendBuf = 0;
    public static volatile int socketBufferCeiling = 1048576;
    public static volatile int mtprotoPoolSize = 2;
    public static volatile String dohMode = "auto";
    public static volatile String dohProviderUsed = "system";
    public static volatile int zombiePoolMaxAgeSecs = 180;
    public static volatile boolean dialThrottling = true;
    public static volatile boolean adaptiveQos = true;
    public static volatile int qosLevel = 0;
    public static volatile String adaptiveQosTriggerReason = "thermal_ok";
    public static volatile int deviceTempTenthsC = 0;
    public static volatile int currentDrawMa = 0;
    public static volatile int heatRateTenthsPerMin = 0;
    public static volatile boolean deviceIsCharging = false;
    public static volatile int websocketKeepAliveSeconds = 60;
    public static volatile String autoPilotDiagnosisCode = "OK";
    public static volatile String autoPilotDiagnosisDetail = "";
    public static volatile boolean tspu16kbDetected = false;
    public static volatile long goodputKbps = 0L;
    public static volatile boolean ruWhitelistProbesOk = true;
    public static volatile int mapProvider = MAP_PROVIDER_YANDEX;
    private static final ConcurrentHashMap<Long, String> CHAT_TRANSLATE_LANG_CACHE = new ConcurrentHashMap<>();
    public static final int GLASS_QUALITY_ECO = 0;
    public static final int GLASS_QUALITY_BALANCED = 1;
    public static final int GLASS_QUALITY_MAX = 2;

    public static final int LAUNCH_INTRO_STYLE_SIGNATURE = 0;
    public static final int LAUNCH_INTRO_STYLE_MINIMAL = 1;

    public static volatile boolean launchIntroEnabled = true;
    public static volatile int launchIntroStyle = LAUNCH_INTRO_STYLE_SIGNATURE;

    public static final int ONBOARDING_VERSION_CURRENT = 1;
    private static final String KEY_ONBOARDING_COMPLETED_VERSION = "mirrly_onboarding_completed_version";
    public static volatile int onboardingCompletedVersion = 0;

    public static volatile float glassBlurScale = 1.0f;
    public static volatile float glassOpacityScale = 1.0f;
    public static volatile float glassDarkOpacityBoost = 0.0f;
    public static volatile float glassSaturationScale = 1.0f;
    public static volatile float glassRefractScale = 1.0f;
    public static volatile float glassRefractIndexScale = 1.0f;
    public static volatile int glassThicknessDp = 11;
    public static volatile float glassRimScale = 1.0f;
    public static volatile float glassShadowScale = 1.0f;
    public static volatile boolean dialogsGlassHeader = true;
    public static volatile boolean glassLiquidEverywhere = true;
    public static volatile int glassQualityProfile = GLASS_QUALITY_BALANCED;

    public static final int POWER_PUSH_INTERVAL_3_MIN = 3;
    public static final int POWER_PUSH_INTERVAL_10_MIN = 10;
    public static final int POWER_PUSH_INTERVAL_20_MIN = 20;

    public static final int POWER_PUSH_WIFI_5_MIN = 5;
    public static final int POWER_PUSH_WIFI_10_MIN = 10;
    public static final int POWER_PUSH_WIFI_20_MIN = 20;
    public static final int PUSH_WIFI_MIN_INTERVAL = 1;
    public static final int PUSH_WIFI_MAX_INTERVAL = 60;

    public static final int POWER_PUSH_MOBILE_2_MIN = 2;
    public static final int POWER_PUSH_MOBILE_3_MIN = 3;
    public static final int POWER_PUSH_MOBILE_10_MIN = 10;
    public static final int PUSH_MOBILE_MIN_INTERVAL = 1;
    public static final int PUSH_MOBILE_MAX_INTERVAL = 30;

    public static final int PUSH_MODE_FOREGROUND = 0;
    public static final int PUSH_MODE_BACKGROUND_STEALTH = 1;

    public static final int PUSH_BANNER_STYLE_DEFAULT = 0;
    public static final int PUSH_BANNER_STYLE_COMPACT = 1;
    public static final int PUSH_BANNER_STYLE_DISGUISED = 2;

    public static final int NOTIF_DELETED_SCOPE_ALL = 0;
    public static final int NOTIF_DELETED_SCOPE_NO_CHANNELS = 1;
    public static final int NOTIF_DELETED_SCOPE_PRIVATE = 2;

    public static final int NOTIF_DELETED_PREFIX_DEFAULT = 0;
    public static final int NOTIF_DELETED_PREFIX_COMPACT = 1;
    public static final int NOTIF_DELETED_PREFIX_CUSTOM = 2;

    public static final int POWER_ECO_FLAG_PUSH_INTERVAL = 1;
    public static final int POWER_ECO_FLAG_LIQUID_EVERYWHERE = 1 << 1;
    public static final int POWER_ECO_FLAG_GLASS_BLUR = 1 << 2;
    public static final int POWER_ECO_FLAG_VIBRATIONS = 1 << 3;
    public static final int POWER_ECO_FLAG_DUAL_TRANSPORT = 1 << 4;
    public static final int POWER_ECO_FLAG_FLOWSEAL = 1 << 5;
    public static final int POWER_ECO_FLAG_GLASS_QUALITY = 1 << 6;
    public static final int POWER_ECO_FLAG_LITEMODE = 1 << 7;
    public static final int POWER_ECO_MASK_ALL =
            POWER_ECO_FLAG_PUSH_INTERVAL
                    | POWER_ECO_FLAG_LIQUID_EVERYWHERE
                    | POWER_ECO_FLAG_GLASS_BLUR
                    | POWER_ECO_FLAG_VIBRATIONS
                    | POWER_ECO_FLAG_DUAL_TRANSPORT
                    | POWER_ECO_FLAG_FLOWSEAL
                    | POWER_ECO_FLAG_GLASS_QUALITY
                    | POWER_ECO_FLAG_LITEMODE;
    public static final int POWER_ECO_MASK_DEFAULT =
            POWER_ECO_FLAG_PUSH_INTERVAL
                    | POWER_ECO_FLAG_LIQUID_EVERYWHERE
                    | POWER_ECO_FLAG_GLASS_BLUR
                    | POWER_ECO_FLAG_GLASS_QUALITY;

    public static final int POWER_PROFILE_BALANCED = 0;
    public static final int POWER_PROFILE_MAX_BATTERY = 1;
    public static final int POWER_PROFILE_PERFORMANCE = 2;
    public static final int POWER_PROFILE_CUSTOM = 3;

    public static final int POWER_THERMAL_ECO_OFF = 0;
    public static final int POWER_THERMAL_ECO_LIGHT = 1;
    public static final int POWER_THERMAL_ECO_MODERATE = 2;
    public static final int POWER_THERMAL_ECO_SEVERE = 3;

    public static final int POWER_UNIT_PERCENT = 0;
    public static final int POWER_UNIT_MAH = 1;
    public static final int POWER_UNIT_MWH = 2;

    public static final int POWER_CALIBRATION_OEM_COULOMB = 0;
    public static final int POWER_CALIBRATION_RAW_MODEL = 1;

    public static final int POWER_SAMPLE_RATE_LOW_OVERHEAD = 0;
    public static final int POWER_SAMPLE_RATE_BALANCED = 1;
    public static final int POWER_SAMPLE_RATE_DETAILED = 2;

    public static final int POWER_RETENTION_24H = 1;
    public static final int POWER_RETENTION_7D = 7;

    public static volatile int powerProfile = POWER_PROFILE_BALANCED;
    public static volatile int powerAutoEcoLevel = 0;
    public static volatile boolean powerFollowSystemSaver = false;
    public static volatile int powerEcoThermalLevel = POWER_THERMAL_ECO_MODERATE;
    public static volatile boolean powerEcoPauseOnCharge = true;
    public static volatile int powerDisplayUnit = POWER_UNIT_PERCENT;
    public static volatile int powerCalibrationMode = POWER_CALIBRATION_OEM_COULOMB;
    public static volatile int powerManualCapacityMah = 0;
    public static volatile float powerCalibrationScale = 1.0f;
    public static volatile boolean powerExcludeChargingSamples = true;
    public static volatile int powerSampleRateMode = POWER_SAMPLE_RATE_BALANCED;
    public static volatile int powerRetentionDays = POWER_RETENTION_7D;
    public static volatile int powerPushIntervalMinutes = POWER_PUSH_INTERVAL_3_MIN;
    public static volatile int powerPushWifiIntervalMinutes = POWER_PUSH_WIFI_20_MIN;
    public static volatile int powerPushMobileIntervalMinutes = POWER_PUSH_MOBILE_3_MIN;
    public static volatile int pushServiceMode = PUSH_MODE_FOREGROUND;
    public static volatile int pushBannerStyle = PUSH_BANNER_STYLE_COMPACT;
    public static volatile String pushBannerCustomText = "";
    public static volatile int pushWakeLockTimeoutMs = 0;
    public static volatile boolean pushChargeBoost = true;
    public static volatile boolean pushReconnectOnHandover = true;
    public static volatile boolean pushRespectEcoInterval = true;
    public static volatile boolean keepDeletedInNotifications = true;
    public static volatile int notifKeepDeletedScope = NOTIF_DELETED_SCOPE_ALL;
    public static volatile int notifDeletedPrefixMode = NOTIF_DELETED_PREFIX_DEFAULT;
    public static volatile String notifDeletedCustomPrefix = "";
    public static volatile boolean notifKeepDeletedSilentUpdate = true;
    public static volatile boolean notifCountDeletedInBadge = true;
    public static volatile boolean notifActionReply = true;
    public static volatile boolean notifActionMarkRead = true;
    public static volatile boolean notifActionMute1h = true;
    public static volatile int notifActionMuteMinutes = 60;
    public static volatile boolean notifActionDismiss = false;
    public static volatile boolean notifLockscreenSafeActions = false;
    public static volatile int powerEcoMask = POWER_ECO_MASK_DEFAULT;
    public static volatile boolean autoCheckUpdates = true;
    public static volatile boolean networkDefaultsNoticePending = false;
    public static volatile boolean networkDefaultsUserDeclined = false;
    public static volatile boolean autoPilotEnabled = true;
    public static volatile int autoPilotMode = 1; // 0=OFF, 1=FULL_AUTO, 2=EMERGENCY_RESCUE

    private static volatile boolean loaded = false;

    private MirrlyConfig() {
    }

    public static void load() {
        if (!loaded) {
            loadInternal();
        }
        MirrlyInterfaceConfig.load();
        MirrlyGhostConfig.load();
        GlassContrastConfig.ensureLoaded();
    }

    private static synchronized void loadInternal() {
        if (loaded) {
            return;
        }
        Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            return;
        }
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Activity.MODE_PRIVATE);
        SharedPreferences mainPrefs = context.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
        final boolean hadPriorInstallation = !prefs.getAll().isEmpty()
                || mainPrefs.getBoolean("mirrly_default_proxy_v1", false)
                || mainPrefs.contains("proxy_ip");
        if (!prefs.getBoolean(KEY_TLS_DEFAULT_MIGRATED_V1, false)) {
            prefs.edit()
                    .putBoolean(KEY_TLS_DEFAULT_MIGRATED_V1, true)
                    .apply();
        }
        if (!prefs.getBoolean(KEY_TLS_ALL_DISABLED_MIGRATED_V3, false)
                || !prefs.getBoolean(KEY_TLS_ALL_DISABLED_MIGRATED_V4, false)) {
            prefs.edit()
                    .putBoolean("tls_enabled", false)
                    .putBoolean("tls_client_hello_split", true)
                    .putBoolean("media_tls_split_all_domains", true)
                    .remove(KEY_TLS_USER_OVERRIDE)
                    .putBoolean(KEY_TLS_DEFAULT_MIGRATED_V2, true)
                    .putBoolean(KEY_TLS_ALL_DISABLED_MIGRATED_V3, true)
                    .putBoolean(KEY_TLS_ALL_DISABLED_MIGRATED_V4, true)
                    .commit();
        }
        if (!prefs.getBoolean(KEY_PORTS_DEFAULT_MIGRATED_V1, false)) {
            SharedPreferences.Editor editor = prefs.edit();
            if (prefs.getInt("effective_socks5_port", DEFAULT_SOCKS5_PORT) == 10888) {
                editor.putInt("effective_socks5_port", DEFAULT_SOCKS5_PORT);
            }
            if (prefs.getInt("effective_mtproto_port", DEFAULT_MTPROTO_PORT) == 1443) {
                editor.putInt("effective_mtproto_port", DEFAULT_MTPROTO_PORT);
            }
            editor.putBoolean(KEY_PORTS_DEFAULT_MIGRATED_V1, true);
            editor.apply();
        }
        if (!prefs.getBoolean(KEY_ALL_BYPASS_DEFAULT_ON_V2, false)) {
            prefs.edit()
                    .putBoolean("voip_proxy_enabled", true)
                    .putBoolean("mini_apps_proxy_enabled", true)
                    .putBoolean("cf_proxy_enabled", true)
                    .putBoolean(KEY_ALL_BYPASS_DEFAULT_ON_V2, true)
                    .commit();
        }
        if (!prefs.getBoolean(KEY_CALLS_CONFLICT_CLEANUP_V2, false)) {
            prefs.edit()
                    .remove("call_opus_dred_mode")
                    .remove("call_opus_dred_loss_pct")
                    .remove("call_p2p_policy")
                    .remove("call_force_tcp_mode")
                    .remove("call_force_tcp")
                    .remove("call_masque_scope")
                    .remove("call_force_software_dsp")
                    .remove("calls_masque_max_quality_v1")
                    .putBoolean("voip_proxy_enabled", true)
                    .putBoolean(KEY_CALLS_CONFLICT_CLEANUP_V2, true)
                    .commit();
            try {
                org.telegram.messenger.voip.CallAudioDevice.setDebugOverride("");
                org.telegram.messenger.voip.GroupCallEngine.setDebugOverride("");
            } catch (Throwable ignore) {
            }
        }
        if (!prefs.getBoolean(KEY_CALLS_MASQUE_STRICT_MAX_V2, false)) {
            prefs.edit()
                    .remove("call_opus_dred_mode")
                    .remove("call_opus_dred_loss_pct")
                    .remove("call_p2p_policy")
                    .remove("call_force_tcp_mode")
                    .remove("call_force_tcp")
                    .remove("call_masque_scope")
                    .remove("call_force_software_dsp")
                    .putBoolean("voip_proxy_enabled", true)
                    .putBoolean("mini_apps_proxy_enabled", true)
                    .putString("masque_transport_policy", MASQUE_TRANSPORT_AUTO)
                    .putBoolean("masque_chrome_fingerprint", true)
                    .putString("masque_congestion_control", MASQUE_CC_CUBIC)
                    .putString("masque_ip_policy", MASQUE_IP_AUTO)
                    .putInt("masque_mtu", MASQUE_MTU_DEFAULT)
                    .putBoolean("masque_keep_warm", false)
                    .putBoolean("masque_prewarm_on_call", true)
                    .putInt("call_audio_quality", CALL_AUDIO_QUALITY_STUDIO)
                    .putInt("call_audio_custom_kbps", 0)
                    .putInt("call_video_quality", CALL_VIDEO_QUALITY_HD)
                    .putInt("call_video_custom_kbps", 4000)
                    .putBoolean("call_noise_suppression", true)
                    .putBoolean("call_echo_cancellation", true)
                    .putBoolean("call_auto_gain_control", true)
                    .putInt("call_stun_marking_mode", CALL_STUN_AUTO)
                    .putInt("call_timeout_boost_sec", 10)
                    .putBoolean(KEY_CALLS_MASQUE_STRICT_MAX_V2, true)
                    .commit();
            try {
                org.telegram.messenger.MessagesController.getGlobalMainSettings()
                        .edit()
                        .remove("VoipDataSaving")
                        .remove("dbg_force_tcp_in_calls")
                        .apply();
            } catch (Throwable ignore) {
            }
            try {
                org.telegram.messenger.voip.CallAudioDevice.setDebugOverride("");
                org.telegram.messenger.voip.GroupCallEngine.setDebugOverride("");
            } catch (Throwable ignore) {
            }
        }
        if (!prefs.getBoolean(KEY_CALLS_MASQUE_STRICT_MAX_V3, false)) {
            String storedTransport = prefs.getString("masque_transport_policy", MASQUE_TRANSPORT_AUTO);
            SharedPreferences.Editor ed = prefs.edit().putBoolean(KEY_CALLS_MASQUE_STRICT_MAX_V3, true);
            if (MASQUE_TRANSPORT_HTTP3.equals(storedTransport)) {
                ed.putString("masque_transport_policy", MASQUE_TRANSPORT_AUTO);
            }
            ed.apply();
        }
        if (!prefs.getBoolean(KEY_MASQUE_ALWAYS_ACTIVE_V1, false)) {
            prefs.edit()
                    .putBoolean("masque_always_active", false)
                    .putBoolean("masque_keep_warm", false)
                    .putBoolean(KEY_MASQUE_ALWAYS_ACTIVE_V1, true)
                    .apply();
        }
        if (!prefs.getBoolean(KEY_DIALOGS_HEADER_DEFAULT_V1, false)) {
            prefs.edit()
                    .putBoolean("dialogs_glass_header", true)
                    .putBoolean(KEY_DIALOGS_HEADER_DEFAULT_V1, true)
                    .apply();
        }
        String existingNoticeState = prefs.getString(KEY_NETWORK_DEFAULTS_NOTICE_STATE_V1, "");
        boolean v3Migrated = prefs.getBoolean(KEY_NETWORK_MEDIA_DEFAULTS_MIGRATED_V3, false);
        boolean hasBackup = !TextUtils.isEmpty(prefs.getString(KEY_NETWORK_DEFAULTS_BACKUP_V1, ""));
        MirrlyNetworkDefaultsPolicy.Snapshot preResetSnapshot = new MirrlyNetworkDefaultsPolicy.Snapshot(
                prefs.getBoolean("flowseal_per_dc_enabled", false),
                prefs.getBoolean("force_cellular_profile", false),
                prefs.getBoolean("media_tls_split_all_domains", false),
                prefs.getBoolean("media_ws_http_fallback", false),
                prefs.getBoolean("media_socks5_safe_handshake", false),
                prefs.getBoolean("media_cdn_stripe", false)
        );
        MirrlyNetworkDefaultsPolicy.StartupEvaluation eval = MirrlyNetworkDefaultsPolicy.evaluateStartup(
                hadPriorInstallation,
                existingNoticeState,
                v3Migrated,
                hasBackup,
                preResetSnapshot
        );
        SharedPreferences.Editor migrationEditor = prefs.edit();
        boolean hasMigrationEdit = false;
        if (eval.saveBackupSnapshot != null) {
            migrationEditor.putString(KEY_NETWORK_DEFAULTS_BACKUP_V1, eval.saveBackupSnapshot.serialize());
            hasMigrationEdit = true;
        }
        if (eval.applyOptimalDefaults) {
            MirrlyNetworkDefaultsPolicy.Snapshot optimal = MirrlyNetworkDefaultsPolicy.Snapshot.optimalDefaults();
            migrationEditor
                    .putBoolean("flowseal_per_dc_enabled", optimal.flowsealPerDcEnabled)
                    .putBoolean("force_cellular_profile", optimal.forceCellularProfile)
                    .putBoolean("media_tls_split_all_domains", optimal.tlsSplitAllDomains)
                    .putBoolean("media_ws_http_fallback", optimal.wsHttpFallback)
                    .putBoolean("media_socks5_safe_handshake", optimal.socks5SafeMediaHandshake)
                    .putBoolean("media_cdn_stripe", optimal.mediaCdnStripe)
                    .putBoolean(KEY_NETWORK_MEDIA_DEFAULTS_MIGRATED_V3, true);
            hasMigrationEdit = true;
        }
        if (!eval.nextNoticeState.equals(existingNoticeState) && !eval.nextNoticeState.isEmpty()) {
            migrationEditor.putString(KEY_NETWORK_DEFAULTS_NOTICE_STATE_V1, eval.nextNoticeState);
            hasMigrationEdit = true;
        }
        if (hasMigrationEdit) {
            migrationEditor.commit();
        }
        if (!prefs.getBoolean(KEY_FORCE_CELLULAR_CLEANUP_V1, false)) {
            prefs.edit()
                    .putBoolean("force_cellular_profile", false)
                    .putBoolean(KEY_FORCE_CELLULAR_CLEANUP_V1, true)
                    .commit();
        }
        if (!prefs.getBoolean(KEY_FORCE_CELLULAR_CLEANUP_V2, false)) {
            // One-time reset of force_cellular_profile previously poisoned by Auto-Pilot jitter heuristic.
            prefs.edit()
                    .putBoolean("force_cellular_profile", false)
                    .putBoolean(KEY_FORCE_CELLULAR_CLEANUP_V2, true)
                    .commit();
        }
        networkDefaultsNoticePending = MirrlyNetworkDefaultsPolicy.STATE_PENDING.equals(
                prefs.getString(KEY_NETWORK_DEFAULTS_NOTICE_STATE_V1, "")
        );
        networkDefaultsUserDeclined = prefs.getBoolean(KEY_NETWORK_DEFAULTS_USER_DECLINED_V1, false);
        if (prefs.contains("mirrly_auto_pilot_mode")) {
            autoPilotMode = Math.max(0, Math.min(2, prefs.getInt("mirrly_auto_pilot_mode", 1)));
            autoPilotEnabled = (autoPilotMode == 1);
        } else if (prefs.contains("mirrly_auto_pilot_enabled")) {
            autoPilotEnabled = prefs.getBoolean("mirrly_auto_pilot_enabled", true);
            autoPilotMode = autoPilotEnabled ? 1 : 0;
        } else {
            autoPilotEnabled = !networkDefaultsUserDeclined;
            autoPilotMode = autoPilotEnabled ? 1 : 0;
        }
        saveEditHistory = prefs.getBoolean("save_edit_history", false);
        saveDeletedMessages = prefs.getBoolean("save_deleted_messages", false);
        String excludedStr = prefs.getString("deleted_messages_excluded_chats", "");
        synchronized (deletedMessagesExcludedLock) {
            deletedMessagesExcludedDialogs.clear();
            if (!TextUtils.isEmpty(excludedStr)) {
                String[] parts = excludedStr.split(",");
                for (String p : parts) {
                    try {
                        long did = Long.parseLong(p.trim());
                        if (did != 0) {
                            deletedMessagesExcludedDialogs.add(did);
                        }
                    } catch (Throwable ignore) {
                    }
                }
            }
        }
        saveDeletedChats = prefs.getBoolean("save_deleted_chats", false);
        deletedMessageAlphaPercent = normalizeDeletedAlphaPercent(prefs.getInt("deleted_message_alpha_percent", 30));
        deletedTrashIconEnabled = prefs.getBoolean("deleted_trash_icon_enabled", true);
        deletedTrashIconColor = prefs.getInt("deleted_trash_icon_color", 0);
        deletedLocalDeletePolicy = normalizeDeletedLocalPolicy(prefs.getInt("deleted_local_delete_policy", DELETED_LOCAL_POLICY_ASK));
        confirmMediaSend = prefs.getBoolean("confirm_media_send", false);
        forwardWithoutAuthor = prefs.getBoolean("forward_without_author", false);
        forwardHideCaption = forwardWithoutAuthor && prefs.getBoolean("forward_hide_caption", false);
        forwardOpenInMultiSelect = prefs.getBoolean("forward_open_in_multi_select", false);
        confirmMediaTypesMask = prefs.getInt("confirm_media_types_mask", CONFIRM_TYPES_DEFAULT);
        confirmMediaMode = normalizeConfirmMediaMode(prefs.getInt("confirm_media_mode", CONFIRM_MODE_FROSTED_SHEET));
        confirmSkipSavedMessages = prefs.getBoolean("confirm_skip_saved_messages", true);
        cleanMediaFingerprints = prefs.getBoolean("clean_media_fingerprints", true);
        cleanMediaMask = prefs.getInt("clean_media_mask", CLEAN_META_ALL);
        cleanMediaBypassSentCache = prefs.getBoolean("clean_media_bypass_sent_cache", true);
        hideSponsoredMessages = prefs.getBoolean("hide_sponsored_messages", true);
        hideVideoAds = prefs.getBoolean("hide_video_ads", true);
        hideSearchSponsored = prefs.getBoolean("hide_search_sponsored", true);
        enableAdBlock = prefs.getBoolean("enable_adblock", true);
        adBlockWhitelist.clear();
        Set<String> storedWl = prefs.getStringSet("adblock_whitelist_domains", null);
        if (storedWl != null) {
            for (String domain : storedWl) {
                String clean = sanitizeWhitelistHost(domain);
                if (!clean.isEmpty()) {
                    adBlockWhitelist.add(clean);
                }
            }
        }
        messageExportWatermark = prefs.getBoolean("message_export_watermark", true);
        messageExportAuthors = prefs.getBoolean("message_export_authors", true);
        messageExportTime = prefs.getBoolean("message_export_time", true);
        messageExportSource = prefs.getBoolean("message_export_source", true);
        roundVideoBackCamera = prefs.getBoolean("round_video_back_camera", false);
        if (prefs.contains("round_video_camera_policy")) {
            roundVideoCameraPolicy = normalizeRoundCameraPolicy(prefs.getInt("round_video_camera_policy", ROUND_CAMERA_FRONT));
        } else {
            roundVideoCameraPolicy = roundVideoBackCamera ? ROUND_CAMERA_BACK : ROUND_CAMERA_FRONT;
        }
        roundVideoZoomPillEnabled = prefs.getBoolean("round_video_zoom_pill_enabled", true);
        roundVideoZoomTutorialPending = prefs.getBoolean("round_video_zoom_tutorial_pending", true);
        roundVideoZoomTutorialDismissedForever = prefs.getBoolean("round_video_zoom_tutorial_dismissed_forever", false);
        int savedTutorialVersion = prefs.getInt("round_video_zoom_tutorial_version", 1);
        if (savedTutorialVersion < ROUND_VIDEO_ZOOM_TUTORIAL_VERSION && !roundVideoZoomTutorialDismissedForever) {
            roundVideoZoomTutorialPending = true;
            prefs.edit()
                    .putInt("round_video_zoom_tutorial_version", ROUND_VIDEO_ZOOM_TUTORIAL_VERSION)
                    .putBoolean("round_video_zoom_tutorial_pending", true)
                    .apply();
        }
        inChatSendSound = prefs.getBoolean("in_chat_send_sound", true);
        inChatReceiveSound = prefs.getBoolean("in_chat_receive_sound", true);
        inChatSoundVolumePercent = Math.max(10, Math.min(100, prefs.getInt("in_chat_sound_volume_pct", 100)));
        inChatReceiveOnlyPrivate = prefs.getBoolean("in_chat_receive_only_private", false);
        inChatSoundCooldownMs = normalizeChatSoundCooldown(prefs.getInt("in_chat_sound_cooldown_ms", 500));
        inChatSoundStream = normalizeChatSoundStream(prefs.getInt("in_chat_sound_stream", CHAT_SOUND_STREAM_SYSTEM));
        disableAllVibrations = prefs.getBoolean("disable_all_vibrations", false);
        vibrationDisabledCategoriesMask = prefs.getInt("vibration_disabled_categories_mask", 0) & VIB_CAT_ALL;
        showOwnChatTag = prefs.getBoolean("show_own_chat_tag", false);
        ownChatTagStyle = normalizeOwnChatTagStyle(prefs.getInt("own_chat_tag_style", OWN_CHAT_TAG_PILL_ABOVE));
        ownChatTagAllMessages = prefs.getBoolean("own_chat_tag_all_messages", false);
        ownChatTagColorMode = normalizeOwnTagColorMode(prefs.getInt("own_chat_tag_color_mode", OWN_TAG_COLOR_AUTO));
        ownChatTagTextSizeSp = Utilities.clamp(prefs.getFloat("own_chat_tag_text_size_sp", 11.5f), 13.5f, 10.5f);
        ownChatTagPillBorder = prefs.getBoolean("own_chat_tag_pill_border", true);
        ownChatTagShowOnBubbleless = prefs.getBoolean("own_chat_tag_show_bubbleless", true);
        ownChatTagCustomLabel = sanitizeCustomTagLabel(prefs.getString("own_chat_tag_custom_label", ""));
        ownChatTagOverrideRank = prefs.getBoolean("own_chat_tag_override_rank", false);
        hideBlockedUsers = prefs.getBoolean("hide_blocked_users", false);
        hideBlockedDialogs = prefs.getBoolean("hide_blocked_dialogs", true);
        hideBlockedRepliesForwards = prefs.getBoolean("hide_blocked_replies_forwards", true);
        if (prefs.contains("hide_blocked_replies_mode")) {
            hideBlockedRepliesMode = normalizeBlockedRepliesMode(prefs.getInt("hide_blocked_replies_mode", BLOCKED_REPLIES_MASK));
        } else {
            hideBlockedRepliesMode = hideBlockedRepliesForwards ? BLOCKED_REPLIES_MASK : BLOCKED_REPLIES_SHOW;
        }
        hideBlockedRepliesForwards = hideBlockedRepliesMode != BLOCKED_REPLIES_SHOW;
        hideBlockedInSearch = prefs.getBoolean("hide_blocked_in_search", true);
        hideBlockedTyping = prefs.getBoolean("hide_blocked_typing", true);
        hideBlockedServiceActions = prefs.getBoolean("hide_blocked_service_actions", true);
        tlsEnabled = prefs.getBoolean("tls_enabled", false);
        dualTransportEnabled = prefs.getBoolean("dual_transport_enabled", false);
        preferMtprotoTransport = prefs.getBoolean("prefer_mtproto_transport", false);
        voipProxyEnabled = true;
        if (!prefs.getBoolean("voip_proxy_enabled", true)) {
            prefs.edit().putBoolean("voip_proxy_enabled", true).apply();
        }
        miniAppsProxyEnabled = prefs.getBoolean("mini_apps_proxy_enabled", true);
        masqueTransportPolicy = normalizeMasqueTransportPolicy(prefs.getString("masque_transport_policy", MASQUE_TRANSPORT_AUTO));
        masqueChromeFingerprint = prefs.getBoolean("masque_chrome_fingerprint", true);
        masqueCongestionControl = normalizeMasqueCongestionControl(prefs.getString("masque_congestion_control", MASQUE_CC_CUBIC));
        masqueIpPolicy = normalizeMasqueIpPolicy(prefs.getString("masque_ip_policy", MASQUE_IP_AUTO));
        masqueAlwaysActive = prefs.getBoolean("masque_always_active", false);
        masqueKeepWarm = masqueAlwaysActive;
        masquePrewarmOnCall = prefs.getBoolean("masque_prewarm_on_call", true);
        masqueAutoReconnectNetwork = prefs.getBoolean("masque_auto_reconnect_network", true);
        masqueIdleGraceSeconds = normalizeMasqueIdleGraceSeconds(prefs.getInt("masque_idle_grace_sec", 25));
        masqueMtu = normalizeMasqueMtu(prefs.getInt("masque_mtu", MASQUE_MTU_DEFAULT));
        masqueCustomSni = sanitizeMasqueSni(prefs.getString("masque_custom_sni", ""));
        masqueSocksPort = normalizeMasquePort(prefs.getInt("masque_socks_port", 0));
        masqueHttpPort = normalizeMasquePort(prefs.getInt("masque_http_port", 0));
        if (masqueSocksPort > 0 && masqueHttpPort == masqueSocksPort) {
            masqueHttpPort = masqueSocksPort == 65535 ? 1024 : masqueSocksPort + 1;
        }
        masqueSetupDismissed = prefs.getBoolean("masque_setup_dismissed", false);
        callAudioQuality = normalizeCallAudioQuality(prefs.getInt("call_audio_quality", CALL_AUDIO_QUALITY_STUDIO));
        callAudioCustomKbps = normalizeCallAudioCustomKbps(prefs.getInt("call_audio_custom_kbps", 0));
        callVideoQuality = normalizeCallVideoQuality(prefs.getInt("call_video_quality", CALL_VIDEO_QUALITY_HD));
        callVideoCustomKbps = normalizeCallVideoCustomKbps(prefs.getInt("call_video_custom_kbps", 4000));
        callNoiseSuppression = prefs.getBoolean("call_noise_suppression", true);
        callEchoCancellation = prefs.getBoolean("call_echo_cancellation", true);
        callAutoGainControl = prefs.getBoolean("call_auto_gain_control", true);
        callStunMarkingMode = normalizeCallStunMarkingMode(prefs.getInt("call_stun_marking_mode", CALL_STUN_AUTO));
        callTimeoutBoostSec = normalizeCallTimeoutBoostSec(prefs.getInt("call_timeout_boost_sec", 10));
        callConfirmOutgoing = prefs.getBoolean("call_confirm_outgoing", false);
        if (prefs.contains("call_confirm_mode")) {
            callConfirmMode = normalizeCallConfirmMode(prefs.getInt("call_confirm_mode", CALL_CONFIRM_OFF));
        } else {
            callConfirmMode = callConfirmOutgoing ? CALL_CONFIRM_ALL : CALL_CONFIRM_OFF;
        }
        callConfirmOutgoing = callConfirmMode != CALL_CONFIRM_OFF;
        callConfirmGroup = prefs.getBoolean("call_confirm_group", false);
        callGroupStartMuted = prefs.getBoolean("call_group_start_muted", false);
        tlsClientHelloSplit = prefs.getBoolean("tls_client_hello_split", true);
        flowsealPerDcEnabled = prefs.getBoolean("flowseal_per_dc_enabled", true);
        forceCellularProfile = prefs.getBoolean("force_cellular_profile", false);
        ipFamilyPreference = prefs.getString("ip_family_preference", "DUAL_STACK");
        happyEyeballsDelayMs = Math.max(0, Math.min(2000, prefs.getInt("happy_eyeballs_delay_ms", 0)));
        tlsSplitAllDomains = prefs.getBoolean("media_tls_split_all_domains", true);
        wsHttpFallback = prefs.getBoolean("media_ws_http_fallback", true);
        mediaGatewayMode = normalizeMediaGatewayMode(prefs.getInt("media_gateway_mode", MEDIA_GATEWAY_DEFAULT));
        socks5SafeMediaHandshake = prefs.getBoolean("media_socks5_safe_handshake", true);
        mediaCdnStripe = prefs.getBoolean("media_cdn_stripe", true);
        cfProxyEnabled = prefs.getBoolean("cf_proxy_enabled", true);
        workerDomain = sanitizeWorkerDomain(prefs.getString("worker_domain", ""));
        mtprotoSecret = prefs.getString("mtproto_secret", "");
        tlsFingerprint = prefs.getString("tls_fingerprint", "chrome");
        tlsSplitMode = prefs.getString("tls_split_mode", "sni_mid");
        tlsSplitDelayMs = Math.max(0, Math.min(100, prefs.getInt("tls_split_delay_ms", 5)));
        tlsRecordFragment = prefs.getBoolean("tls_record_fragment", false);
        tlsRecordPadding = prefs.getBoolean("tls_record_padding", false);
        tcpMssBytes = prefs.getInt("tcp_mss_bytes", 0);
        tcpNodelay = prefs.getBoolean("tcp_nodelay", true);
        socks5Optimistic = prefs.getBoolean("socks5_optimistic", true);
        socketRecvBuf = Math.max(0, prefs.getInt("socket_recv_buf", 0));
        socketSendBuf = Math.max(0, prefs.getInt("socket_send_buf", 0));
        socketBufferCeiling = Math.max(65536, prefs.getInt("socket_buffer_ceiling", 1048576));
        mtprotoPoolSize = Math.max(2, Math.min(16, prefs.getInt("mtproto_pool_size", 2)));
        dohMode = prefs.getString("doh_mode", "auto");
        dohProviderUsed = prefs.getString("doh_provider_used", "system");
        zombiePoolMaxAgeSecs = Math.max(10, Math.min(300, prefs.getInt("zombie_pool_max_age_secs", 180)));
        dialThrottling = prefs.getBoolean("dial_throttling", true);
        adaptiveQos = prefs.getBoolean("adaptive_qos", true);
        qosLevel = Math.max(0, Math.min(2, prefs.getInt("autopilot_qos_level", 0)));
        adaptiveQosTriggerReason = prefs.getString("autopilot_qos_reason", "thermal_ok");
        deviceTempTenthsC = prefs.getInt("autopilot_device_temp_tenths_c", 0);
        currentDrawMa = Math.max(0, prefs.getInt("autopilot_current_draw_ma", 0));
        heatRateTenthsPerMin = prefs.getInt("autopilot_heat_rate_tenths_per_min", 0);
        websocketKeepAliveSeconds = Math.max(15, Math.min(120, prefs.getInt("websocket_keep_alive_seconds", 60)));
        autoPilotDiagnosisCode = prefs.getString("autopilot_diagnosis_code", "OK");
        autoPilotDiagnosisDetail = prefs.getString("autopilot_diagnosis_detail", "");
        tspu16kbDetected = prefs.getBoolean("autopilot_tspu_16kb", false);
        goodputKbps = Math.max(0L, prefs.getLong("autopilot_goodput_kbps", 0L));
        ruWhitelistProbesOk = prefs.getBoolean("autopilot_ru_whitelist_ok", true);
        mapProvider = MAP_PROVIDER_YANDEX;
        effectiveSocks5Port = prefs.getInt("effective_socks5_port", DEFAULT_SOCKS5_PORT);
        effectiveMtprotoPort = prefs.getInt("effective_mtproto_port", DEFAULT_MTPROTO_PORT);
        glassBlurScale = Utilities.clamp(prefs.getFloat("glass_blur_scale", 1.0f), 2.0f, 0.25f);
        glassOpacityScale = Utilities.clamp(prefs.getFloat("glass_opacity_scale", 1.0f), 1.40f, 0.10f);
        glassDarkOpacityBoost = Utilities.clamp(prefs.getFloat("glass_dark_opacity_boost", 0.0f), 0.40f, -0.30f);
        glassSaturationScale = Utilities.clamp(prefs.getFloat("glass_saturation_scale", 1.0f), 2.00f, 0.00f);
        glassRefractScale = Utilities.clamp(prefs.getFloat("glass_refract_scale", 1.0f), 2.0f, 0.0f);
        glassRefractIndexScale = Utilities.clamp(prefs.getFloat("glass_refract_index_scale", 1.0f), 1.50f, 0.70f);
        glassThicknessDp = Math.max(2, Math.min(24, prefs.getInt("glass_thickness_dp", 11)));
        glassRimScale = Utilities.clamp(prefs.getFloat("glass_rim_scale", 1.0f), 2.0f, 0.0f);
        glassShadowScale = Utilities.clamp(prefs.getFloat("glass_shadow_scale", 1.0f), 2.0f, 0.0f);
        dialogsGlassHeader = prefs.getBoolean("dialogs_glass_header", true);
        glassLiquidEverywhere = prefs.getBoolean("glass_liquid_everywhere", true);
        glassQualityProfile = normalizeGlassQualityProfile(prefs.getInt("glass_quality_profile", GLASS_QUALITY_BALANCED));
        launchIntroEnabled = prefs.getBoolean("launch_intro_enabled", true);
        launchIntroStyle = normalizeLaunchIntroStyle(prefs.getInt("launch_intro_style", LAUNCH_INTRO_STYLE_SIGNATURE));
        onboardingCompletedVersion = prefs.getInt(KEY_ONBOARDING_COMPLETED_VERSION, 0);
        powerProfile = normalizePowerProfile(prefs.getInt("power_profile", POWER_PROFILE_BALANCED));
        powerAutoEcoLevel = Math.max(0, Math.min(100, prefs.getInt("power_auto_eco_level", 0)));
        powerFollowSystemSaver = prefs.getBoolean("power_follow_system_saver", false);
        powerEcoThermalLevel = normalizePowerThermalEco(prefs.getInt("power_eco_thermal_level", POWER_THERMAL_ECO_MODERATE));
        powerEcoPauseOnCharge = prefs.getBoolean("power_eco_pause_charge", true);
        powerDisplayUnit = normalizePowerDisplayUnit(prefs.getInt("power_display_unit", POWER_UNIT_PERCENT));
        powerCalibrationMode = normalizePowerCalibrationMode(prefs.getInt("power_calibration_mode", POWER_CALIBRATION_OEM_COULOMB));
        powerManualCapacityMah = normalizeManualCapacityMah(prefs.getInt("power_manual_cap_mah", 0));
        powerCalibrationScale = Utilities.clamp(prefs.getFloat("power_calibration_scale", 1.0f), 1.50f, 0.50f);
        powerExcludeChargingSamples = prefs.getBoolean("power_exclude_charging", true);
        powerSampleRateMode = normalizePowerSampleRateMode(prefs.getInt("power_sample_rate_mode", POWER_SAMPLE_RATE_BALANCED));
        powerRetentionDays = prefs.getInt("power_retention_days", POWER_RETENTION_7D) == POWER_RETENTION_24H ? POWER_RETENTION_24H : POWER_RETENTION_7D;
        int legacyPushMin = normalizePowerPushInterval(prefs.getInt("power_push_interval_min", POWER_PUSH_INTERVAL_3_MIN));
        powerPushIntervalMinutes = legacyPushMin;
        powerPushWifiIntervalMinutes = normalizePowerPushWifiInterval(
                prefs.getInt("power_push_wifi_interval_min", POWER_PUSH_WIFI_20_MIN)
        );
        int defaultMobileMin = prefs.contains("power_push_interval_min") && legacyPushMin >= POWER_PUSH_MOBILE_10_MIN
                ? POWER_PUSH_MOBILE_10_MIN
                : POWER_PUSH_MOBILE_3_MIN;
        powerPushMobileIntervalMinutes = normalizePowerPushMobileInterval(
                prefs.getInt("power_push_mobile_interval_min", defaultMobileMin)
        );
        pushServiceMode = normalizePushServiceMode(prefs.getInt("push_service_mode", PUSH_MODE_FOREGROUND));
        pushBannerStyle = normalizePushBannerStyle(prefs.getInt("push_banner_style", PUSH_BANNER_STYLE_COMPACT));
        String rawBannerText = prefs.getString("push_banner_custom_text", "");
        pushBannerCustomText = rawBannerText != null ? rawBannerText.trim() : "";
        pushWakeLockTimeoutMs = normalizeWakeLockTimeoutMs(prefs.getInt("push_wakelock_timeout_ms", 0));
        pushChargeBoost = prefs.getBoolean("push_charge_boost", true);
        pushReconnectOnHandover = prefs.getBoolean("push_reconnect_handover", true);
        pushRespectEcoInterval = prefs.getBoolean("push_respect_eco_interval", true);
        keepDeletedInNotifications = prefs.getBoolean("notif_keep_deleted", true);
        notifKeepDeletedScope = normalizeNotifDeletedScope(prefs.getInt("notif_keep_deleted_scope", NOTIF_DELETED_SCOPE_ALL));
        notifDeletedPrefixMode = normalizeNotifDeletedPrefixMode(prefs.getInt("notif_deleted_prefix_mode", NOTIF_DELETED_PREFIX_DEFAULT));
        String rawDelPrefix = prefs.getString("notif_deleted_custom_prefix", "");
        notifDeletedCustomPrefix = rawDelPrefix != null ? rawDelPrefix : "";
        notifKeepDeletedSilentUpdate = prefs.getBoolean("notif_keep_deleted_silent", true);
        notifCountDeletedInBadge = prefs.getBoolean("notif_count_deleted_badge", true);
        if (prefs.contains("notif_quiet_screen_on")) {
            prefs.edit().remove("notif_quiet_screen_on").apply();
        }
        notifActionReply = prefs.getBoolean("notif_action_reply", true);
        notifActionMarkRead = prefs.getBoolean("notif_action_mark_read", true);
        notifActionMute1h = prefs.getBoolean("notif_action_mute_1h", true);
        notifActionMuteMinutes = normalizeNotifMuteMinutes(prefs.getInt("notif_action_mute_min", 60));
        notifActionDismiss = prefs.getBoolean("notif_action_dismiss", false);
        notifLockscreenSafeActions = prefs.getBoolean("notif_lockscreen_safe_actions", false);
        powerEcoMask = prefs.getInt("power_eco_mask", POWER_ECO_MASK_DEFAULT) & POWER_ECO_MASK_ALL;
        if (!pushRespectEcoInterval && (powerEcoMask & POWER_ECO_FLAG_PUSH_INTERVAL) != 0) {
            powerEcoMask &= ~POWER_ECO_FLAG_PUSH_INTERVAL;
        }
        autoCheckUpdates = prefs.getBoolean("auto_check_updates", true);
        loaded = true;
        MirrlyVaultStorage.warmupAllAccountsAsync();
        org.telegram.messenger.Utilities.globalQueue.postRunnable(MirrlyDeletedStorage::warmupAllAccountsAsync);
        org.telegram.messenger.Utilities.globalQueue.postRunnable(MirrlyBlockedUsersController::warmupAllAccountsAsync);
    }

    public static float getGlassBlurScale() {
        load();
        return glassBlurScale;
    }

    public static void setGlassBlurScale(float scale, boolean save) {
        load();
        glassBlurScale = Utilities.clamp(scale, 2.0f, 0.25f);
        if (save && ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putFloat("glass_blur_scale", glassBlurScale).apply();
        }
        GlassEngine.notifyGlassSettingsChanged();
    }

    public static void setGlassBlurScale(float scale) {
        setGlassBlurScale(scale, true);
    }

    public static float getGlassOpacityScale() {
        load();
        return glassOpacityScale;
    }

    public static void setGlassOpacityScale(float scale, boolean save) {
        load();
        glassOpacityScale = Utilities.clamp(scale, 1.40f, 0.10f);
        if (save && ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putFloat("glass_opacity_scale", glassOpacityScale).apply();
        }
        GlassEngine.notifyGlassSettingsChanged();
    }

    public static void setGlassOpacityScale(float scale) {
        setGlassOpacityScale(scale, true);
    }

    public static float getGlassDarkOpacityBoost() {
        load();
        return glassDarkOpacityBoost;
    }

    public static void setGlassDarkOpacityBoost(float boost, boolean save) {
        load();
        glassDarkOpacityBoost = Utilities.clamp(boost, 0.40f, -0.30f);
        if (save && ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putFloat("glass_dark_opacity_boost", glassDarkOpacityBoost).apply();
        }
        GlassEngine.notifyGlassSettingsChanged();
    }

    public static float getEffectiveGlassAlpha(float baseAlpha) {
        if (baseAlpha <= 0f) {
            return 0f;
        }
        float scale = getGlassOpacityScale();
        float darkBoost = Theme.isCurrentThemeDark() ? getGlassDarkOpacityBoost() : 0f;
        float combinedScale = Utilities.clamp(scale + darkBoost, 1.80f, 0.06f);
        if (Math.abs(combinedScale - 1.0f) < 0.001f) {
            return baseAlpha;
        }
        float minAlpha = Math.min(0.04f, baseAlpha * 0.15f);
        return Utilities.clamp(baseAlpha * combinedScale, 0.96f, minAlpha);
    }

    public static float getGlassSaturationScale() {
        load();
        return glassSaturationScale;
    }

    public static void setGlassSaturationScale(float scale, boolean save) {
        load();
        glassSaturationScale = Utilities.clamp(scale, 2.00f, 0.00f);
        if (save && ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putFloat("glass_saturation_scale", glassSaturationScale).apply();
        }
        GlassEngine.notifyGlassSettingsChanged();
    }

    public static void setGlassSaturationScale(float scale) {
        setGlassSaturationScale(scale, true);
    }

    public static float getEffectiveGlassSaturation() {
        return 3.0f * getGlassSaturationScale();
    }

    public static float getGlassRefractScale() {
        load();
        return glassRefractScale;
    }

    public static void setGlassRefractScale(float scale, boolean save) {
        load();
        glassRefractScale = Utilities.clamp(scale, 2.0f, 0.0f);
        if (save && ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putFloat("glass_refract_scale", glassRefractScale).apply();
        }
        GlassEngine.notifyGlassSettingsChanged();
    }

    public static void setGlassRefractScale(float scale) {
        setGlassRefractScale(scale, true);
    }

    public static float getGlassRefractIndexScale() {
        load();
        return glassRefractIndexScale;
    }

    public static void setGlassRefractIndexScale(float scale, boolean save) {
        load();
        glassRefractIndexScale = Utilities.clamp(scale, 1.50f, 0.70f);
        if (save && ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putFloat("glass_refract_index_scale", glassRefractIndexScale).apply();
        }
        GlassEngine.notifyGlassSettingsChanged();
    }

    public static int getGlassThicknessDp() {
        load();
        return glassThicknessDp;
    }

    public static void setGlassThicknessDp(int dpValue, boolean save) {
        load();
        glassThicknessDp = Math.max(2, Math.min(24, dpValue));
        if (save && ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("glass_thickness_dp", glassThicknessDp).apply();
        }
        GlassEngine.notifyGlassSettingsChanged();
    }

    public static void setGlassThicknessDp(int dpValue) {
        setGlassThicknessDp(dpValue, true);
    }

    public static float getGlassRimScale() {
        load();
        return glassRimScale;
    }

    public static void setGlassRimScale(float scale, boolean save) {
        load();
        glassRimScale = Utilities.clamp(scale, 2.0f, 0.0f);
        if (save && ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putFloat("glass_rim_scale", glassRimScale).apply();
        }
        GlassEngine.notifyGlassSettingsChanged();
    }

    public static void setGlassRimScale(float scale) {
        setGlassRimScale(scale, true);
    }

    public static float getGlassShadowScale() {
        load();
        return glassShadowScale;
    }

    public static void setGlassShadowScale(float scale, boolean save) {
        load();
        glassShadowScale = Utilities.clamp(scale, 2.0f, 0.0f);
        if (save && ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putFloat("glass_shadow_scale", glassShadowScale).apply();
        }
        GlassEngine.notifyGlassSettingsChanged();
    }

    public static void saveGlassSettings() {
        saveGlassSettings(true);
    }

    public static void saveGlassSettings(boolean notifyGlobal) {
        load();
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putFloat("glass_blur_scale", glassBlurScale)
                    .putFloat("glass_opacity_scale", glassOpacityScale)
                    .putFloat("glass_dark_opacity_boost", glassDarkOpacityBoost)
                    .putFloat("glass_saturation_scale", glassSaturationScale)
                    .putFloat("glass_refract_scale", glassRefractScale)
                    .putFloat("glass_refract_index_scale", glassRefractIndexScale)
                    .putInt("glass_thickness_dp", glassThicknessDp)
                    .putFloat("glass_rim_scale", glassRimScale)
                    .putFloat("glass_shadow_scale", glassShadowScale)
                    .apply();
        }
        GlassEngine.notifyGlassSettingsChanged();
        if (notifyGlobal) {
            notifyGlassSettingsChangedGlobal();
        }
    }

    public static void notifyGlassSettingsChangedGlobal() {
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyGlassSettingsDidChange)
        );
    }

    public static void applyStudioGlassBatch(
            boolean blurEnabled,
            boolean liquidEnabled,
            boolean dialogsHeader,
            boolean liquidEverywhere,
            float blurScale,
            float opacityScale,
            float darkOpacityBoost,
            float saturationScale,
            float refractScale,
            float refractIndexScale,
            int thicknessDp,
            float rimScale,
            float shadowScale,
            int qualityProfile
    ) {
        load();
        if (LiteMode.isEnabled(LiteMode.FLAG_CHAT_BLUR) != blurEnabled) {
            LiteMode.toggleFlag(LiteMode.FLAG_CHAT_BLUR, blurEnabled);
        }
        final boolean actualLiquid = Build.VERSION.SDK_INT >= 33 && liquidEnabled;
        if (LiteMode.isEnabled(LiteMode.FLAG_LIQUID_GLASS) != actualLiquid) {
            LiteMode.toggleFlag(LiteMode.FLAG_LIQUID_GLASS, actualLiquid);
        }
        dialogsGlassHeader = dialogsHeader;
        glassLiquidEverywhere = liquidEverywhere;
        glassBlurScale = Utilities.clamp(blurScale, 2.0f, 0.25f);
        glassOpacityScale = Utilities.clamp(opacityScale, 1.40f, 0.10f);
        glassDarkOpacityBoost = Utilities.clamp(darkOpacityBoost, 0.40f, -0.30f);
        glassSaturationScale = Utilities.clamp(saturationScale, 2.00f, 0.00f);
        glassRefractScale = Utilities.clamp(refractScale, 2.0f, 0.0f);
        glassRefractIndexScale = Utilities.clamp(refractIndexScale, 1.50f, 0.70f);
        glassThicknessDp = Math.max(2, Math.min(24, thicknessDp));
        glassRimScale = Utilities.clamp(rimScale, 2.0f, 0.0f);
        glassShadowScale = Utilities.clamp(shadowScale, 2.0f, 0.0f);
        glassQualityProfile = normalizeGlassQualityProfile(qualityProfile);
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putBoolean("dialogs_glass_header", dialogsGlassHeader)
                    .putBoolean("glass_liquid_everywhere", glassLiquidEverywhere)
                    .putFloat("glass_blur_scale", glassBlurScale)
                    .putFloat("glass_opacity_scale", glassOpacityScale)
                    .putFloat("glass_dark_opacity_boost", glassDarkOpacityBoost)
                    .putFloat("glass_saturation_scale", glassSaturationScale)
                    .putFloat("glass_refract_scale", glassRefractScale)
                    .putFloat("glass_refract_index_scale", glassRefractIndexScale)
                    .putInt("glass_thickness_dp", glassThicknessDp)
                    .putFloat("glass_rim_scale", glassRimScale)
                    .putFloat("glass_shadow_scale", glassShadowScale)
                    .putInt("glass_quality_profile", glassQualityProfile)
                    .apply();
        }
        GlassEngine.notifyGlassSettingsChanged();
    }

    public static boolean isGlassBlurEnabled() {
        return LiteMode.isEnabled(LiteMode.FLAG_CHAT_BLUR);
    }

    public static void setGlassBlurEnabled(boolean enabled) {
        if (LiteMode.isEnabled(LiteMode.FLAG_CHAT_BLUR) != enabled) {
            LiteMode.toggleFlag(LiteMode.FLAG_CHAT_BLUR, enabled);
        }
        GlassEngine.notifyGlassSettingsChanged();
        AndroidUtilities.runOnUIThread(() -> NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyGlassSettingsDidChange));
    }

    public static boolean isGlassLiquidSupported() {
        return Build.VERSION.SDK_INT >= 33;
    }

    public static boolean isGlassLiquidEnabled() {
        return Build.VERSION.SDK_INT >= 33 && LiteMode.isEnabled(LiteMode.FLAG_LIQUID_GLASS);
    }

    public static void setGlassLiquidEnabled(boolean enabled) {
        if (enabled && !LiteMode.isEnabled(LiteMode.FLAG_CHAT_BLUR)) {
            LiteMode.toggleFlag(LiteMode.FLAG_CHAT_BLUR, true);
        }
        if (LiteMode.isEnabled(LiteMode.FLAG_LIQUID_GLASS) != enabled) {
            LiteMode.toggleFlag(LiteMode.FLAG_LIQUID_GLASS, enabled);
        }
        GlassEngine.notifyGlassSettingsChanged();
        AndroidUtilities.runOnUIThread(() -> NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyGlassSettingsDidChange));
    }

    public static boolean isDialogsGlassHeader() {
        load();
        return dialogsGlassHeader;
    }

    public static void setDialogsGlassHeader(boolean enabled) {
        load();
        dialogsGlassHeader = enabled;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("dialogs_glass_header", enabled).apply();
        }
        GlassEngine.notifyGlassSettingsChanged();
        AndroidUtilities.runOnUIThread(() -> NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyGlassSettingsDidChange));
    }

    public static boolean isLiquidGlassEverywhere() {
        load();
        return glassLiquidEverywhere;
    }

    public static void setLiquidGlassEverywhere(boolean enabled) {
        load();
        glassLiquidEverywhere = enabled;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("glass_liquid_everywhere", enabled).apply();
        }
        if (enabled) {
            if (!LiteMode.isEnabled(LiteMode.FLAG_CHAT_BLUR)) {
                LiteMode.toggleFlag(LiteMode.FLAG_CHAT_BLUR, true);
            }
            if (isGlassLiquidSupported() && !LiteMode.isEnabled(LiteMode.FLAG_LIQUID_GLASS)) {
                LiteMode.toggleFlag(LiteMode.FLAG_LIQUID_GLASS, true);
            }
        }
        GlassEngine.notifyGlassSettingsChanged();
        AndroidUtilities.runOnUIThread(() -> NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyGlassSettingsDidChange));
    }

    public static int normalizeGlassQualityProfile(int profile) {
        if (profile <= GLASS_QUALITY_ECO) {
            return GLASS_QUALITY_ECO;
        }
        if (profile >= GLASS_QUALITY_MAX) {
            return GLASS_QUALITY_MAX;
        }
        return GLASS_QUALITY_BALANCED;
    }

    public static int getGlassQualityProfile() {
        load();
        return glassQualityProfile;
    }

    public static void setGlassQualityProfile(int profile) {
        load();
        int normalized = normalizeGlassQualityProfile(profile);
        if (glassQualityProfile == normalized) {
            return;
        }
        glassQualityProfile = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("glass_quality_profile", normalized).apply();
        }
        GlassEngine.notifyGlassSettingsChanged();
        AndroidUtilities.runOnUIThread(() -> NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyGlassSettingsDidChange));
    }

    public static int normalizeLaunchIntroStyle(int style) {
        return style == LAUNCH_INTRO_STYLE_MINIMAL ? LAUNCH_INTRO_STYLE_MINIMAL : LAUNCH_INTRO_STYLE_SIGNATURE;
    }

    public static boolean isLaunchIntroEnabled() {
        load();
        return launchIntroEnabled;
    }

    public static void setLaunchIntroEnabled(boolean enabled) {
        load();
        if (launchIntroEnabled == enabled) {
            return;
        }
        launchIntroEnabled = enabled;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("launch_intro_enabled", enabled).apply();
        }
    }

    public static int getLaunchIntroStyle() {
        load();
        return launchIntroStyle;
    }

    public static void setLaunchIntroStyle(int style) {
        load();
        int normalized = normalizeLaunchIntroStyle(style);
        if (launchIntroStyle == normalized) {
            return;
        }
        launchIntroStyle = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("launch_intro_style", normalized).apply();
        }
    }

    public static boolean shouldShowOnboarding() {
        load();
        return onboardingCompletedVersion < ONBOARDING_VERSION_CURRENT;
    }

    public static void markOnboardingCompleted() {
        load();
        if (onboardingCompletedVersion >= ONBOARDING_VERSION_CURRENT) {
            return;
        }
        onboardingCompletedVersion = ONBOARDING_VERSION_CURRENT;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt(KEY_ONBOARDING_COMPLETED_VERSION, ONBOARDING_VERSION_CURRENT).apply();
        }
    }

    public static void resetGlassDefaults() {
        applyStudioGlassBatch(
                true,
                Build.VERSION.SDK_INT >= 33,
                true,
                true,
                1.0f,
                1.0f,
                0.0f,
                1.0f,
                1.0f,
                1.0f,
                11,
                1.0f,
                1.0f,
                GLASS_QUALITY_BALANCED
        );
        notifyGlassSettingsChangedGlobal();
    }

    public static void setMapProvider(int provider) {
        mapProvider = MAP_PROVIDER_YANDEX;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("map_provider", MAP_PROVIDER_YANDEX).apply();
        }
    }

    public static String getEffectiveYandexMapKitApiKey() {
        return BuildConfig.YANDEX_MAPKIT_API_KEY != null ? BuildConfig.YANDEX_MAPKIT_API_KEY.trim() : "";
    }

    public static void setEffectiveSocks5Port(int port) {
        effectiveSocks5Port = port;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("effective_socks5_port", port).apply();
        }
    }

    public static void setEffectiveMtprotoPort(int port) {
        effectiveMtprotoPort = port;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("effective_mtproto_port", port).apply();
        }
    }

    public static final int TRANSLATOR_PROVIDER_AUTO = 0;
    public static final int TRANSLATOR_PROVIDER_GOOGLE = 1;
    public static final int TRANSLATOR_PROVIDER_LINGVA = 2;
    public static final int TRANSLATOR_PROVIDER_MYMEMORY = 3;
    public static final int TRANSLATOR_PROVIDER_LIBRE = 4;
    public static final int TRANSLATOR_PROVIDER_DEEPL = 5;
    public static final int TRANSLATOR_PROVIDER_YANDEX = 6;
    public static final int TRANSLATOR_PROVIDER_GEMINI = 7;

    public static final int TRANSLATE_SCOPE_ALL = 0;
    public static final int TRANSLATE_SCOPE_INCOMING = 1;

    public static final int TRANSLATOR_TARGET_MODE_SYSTEM = 0;
    public static final int TRANSLATOR_TARGET_MODE_APP = 1;
    public static final int TRANSLATOR_TARGET_MODE_CUSTOM = 2;

    public static final int STT_MODE_TRIAL_EXHAUSTED = 0;
    public static final int STT_MODE_ALWAYS = 1;

    public static final int STT_PROVIDER_AUTO = 0;
    public static final int STT_PROVIDER_SYSTEM = 1;
    public static final int STT_PROVIDER_GROQ = 2;
    public static final int STT_PROVIDER_GEMINI = 3;
    public static final int STT_PROVIDER_CUSTOM = 4;

    private static volatile boolean translatorPrefsLoaded = false;
    private static boolean chatTranslateEnabled = true;
    private static boolean msgTranslateButtonEnabled = false;
    private static int msgTranslateButtonScope = TRANSLATE_SCOPE_ALL;
    private static int translatorProvider = TRANSLATOR_PROVIDER_AUTO;
    private static String translatorSourceLang = "auto";
    private static int translatorTargetMode = TRANSLATOR_TARGET_MODE_APP;
    private static String translatorTargetLang = "";
    private static String translatorCustomUrl = "";
    private static String translatorDeepLApiKey = "";
    private static String translatorYandexApiKey = "";
    private static String translatorYandexFolderId = "";
    private static String geminiApiKey = "";
    private static boolean translatorShowProviderToast = false;
    private static boolean freeSttEnabled = false;
    private static int freeSttMode = STT_MODE_TRIAL_EXHAUSTED;
    private static int freeSttProvider = STT_PROVIDER_AUTO;
    private static String freeSttLanguage = "auto";
    private static boolean freeSttPreferOffline = false;
    private static String freeSttGroqApiKey = "";
    private static String freeSttCustomUrl = "";
    private static String freeSttCustomApiKey = "";

    private static void ensureTranslatorPrefsLoaded() {
        if (translatorPrefsLoaded || ApplicationLoader.applicationContext == null) {
            return;
        }
        synchronized (MirrlyConfig.class) {
            if (translatorPrefsLoaded) {
                return;
            }
            SharedPreferences prefs = getPrefs();
            chatTranslateEnabled = prefs.getBoolean("mirrly_chat_translate_enabled", true);
            msgTranslateButtonEnabled = prefs.getBoolean("mirrly_msg_translate_btn", false);
            msgTranslateButtonScope = Math.max(0, Math.min(1, prefs.getInt("mirrly_msg_translate_scope", TRANSLATE_SCOPE_ALL)));
            translatorProvider = Math.max(0, Math.min(7, prefs.getInt("mirrly_translator_provider", TRANSLATOR_PROVIDER_AUTO)));
            String srcLang = safeTrim(prefs.getString("mirrly_translator_source_lang", "auto"));
            translatorSourceLang = srcLang.isEmpty() ? "auto" : srcLang;
            translatorTargetLang = safeTrim(prefs.getString("mirrly_translator_target_lang", ""));
            if (prefs.contains("mirrly_translator_target_mode")) {
                translatorTargetMode = Math.max(TRANSLATOR_TARGET_MODE_SYSTEM, Math.min(TRANSLATOR_TARGET_MODE_CUSTOM, prefs.getInt("mirrly_translator_target_mode", TRANSLATOR_TARGET_MODE_APP)));
            } else {
                translatorTargetMode = translatorTargetLang.isEmpty() ? TRANSLATOR_TARGET_MODE_APP : TRANSLATOR_TARGET_MODE_CUSTOM;
            }
            translatorCustomUrl = safeTrim(prefs.getString("mirrly_translator_custom_url", ""));
            translatorDeepLApiKey = safeTrim(prefs.getString("mirrly_translator_deepl_key", ""));
            translatorYandexApiKey = safeTrim(prefs.getString("mirrly_translator_yandex_key", ""));
            translatorYandexFolderId = safeTrim(prefs.getString("mirrly_translator_yandex_folder", ""));
            geminiApiKey = safeTrim(prefs.getString("mirrly_gemini_api_key", ""));
            translatorShowProviderToast = prefs.getBoolean("mirrly_translator_show_provider", false);
            freeSttEnabled = prefs.getBoolean("mirrly_free_stt_enabled", false);
            freeSttMode = Math.max(0, Math.min(1, prefs.getInt("mirrly_free_stt_mode", STT_MODE_TRIAL_EXHAUSTED)));
            freeSttProvider = Math.max(0, Math.min(4, prefs.getInt("mirrly_free_stt_provider", STT_PROVIDER_AUTO)));
            String sttLang = safeTrim(prefs.getString("mirrly_free_stt_lang", "auto"));
            freeSttLanguage = sttLang.isEmpty() ? "auto" : sttLang;
            freeSttPreferOffline = prefs.getBoolean("mirrly_free_stt_prefer_offline", false);
            freeSttGroqApiKey = safeTrim(prefs.getString("mirrly_free_stt_groq_key", ""));
            freeSttCustomUrl = safeTrim(prefs.getString("mirrly_free_stt_custom_url", ""));
            freeSttCustomApiKey = safeTrim(prefs.getString("mirrly_free_stt_custom_key", ""));
            translatorPrefsLoaded = true;
        }
    }

    private static String safeTrim(String value) {
        return value == null ? "" : value.trim();
    }

    private static void notifyTranslatorSettingsChanged() {
        AndroidUtilities.runOnUIThread(() ->
                org.telegram.messenger.NotificationCenter.getGlobalInstance().postNotificationName(
                        org.telegram.messenger.NotificationCenter.mirrlyTranslatorSettingsChanged
                )
        );
    }

    public static boolean isChatTranslateEnabled() {
        ensureTranslatorPrefsLoaded();
        return chatTranslateEnabled;
    }

    public static void setChatTranslateEnabled(boolean enabled) {
        ensureTranslatorPrefsLoaded();
        chatTranslateEnabled = enabled;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("mirrly_chat_translate_enabled", enabled).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static boolean isMsgTranslateButtonEnabled() {
        ensureTranslatorPrefsLoaded();
        return msgTranslateButtonEnabled;
    }

    public static void setMsgTranslateButtonEnabled(boolean enabled) {
        ensureTranslatorPrefsLoaded();
        msgTranslateButtonEnabled = enabled;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("mirrly_msg_translate_btn", enabled).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static int getMsgTranslateButtonScope() {
        ensureTranslatorPrefsLoaded();
        return msgTranslateButtonScope;
    }

    public static void setMsgTranslateButtonScope(int scope) {
        ensureTranslatorPrefsLoaded();
        msgTranslateButtonScope = scope == TRANSLATE_SCOPE_INCOMING ? TRANSLATE_SCOPE_INCOMING : TRANSLATE_SCOPE_ALL;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("mirrly_msg_translate_scope", msgTranslateButtonScope).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static boolean isTranslatorProviderConfigured(int provider) {
        ensureTranslatorPrefsLoaded();
        switch (provider) {
            case TRANSLATOR_PROVIDER_LIBRE:
                return !TextUtils.isEmpty(translatorCustomUrl);
            case TRANSLATOR_PROVIDER_DEEPL:
                return !TextUtils.isEmpty(translatorDeepLApiKey);
            case TRANSLATOR_PROVIDER_YANDEX:
                return !TextUtils.isEmpty(translatorYandexApiKey);
            case TRANSLATOR_PROVIDER_GEMINI:
                return !TextUtils.isEmpty(geminiApiKey);
            case TRANSLATOR_PROVIDER_AUTO:
            case TRANSLATOR_PROVIDER_GOOGLE:
            case TRANSLATOR_PROVIDER_LINGVA:
            case TRANSLATOR_PROVIDER_MYMEMORY:
                return true;
            default:
                return false;
        }
    }

    public static int getTranslatorProviderRaw() {
        ensureTranslatorPrefsLoaded();
        return translatorProvider;
    }

    public static int getTranslatorProvider() {
        ensureTranslatorPrefsLoaded();
        switch (translatorProvider) {
            case TRANSLATOR_PROVIDER_LIBRE:
                return TextUtils.isEmpty(translatorCustomUrl) ? TRANSLATOR_PROVIDER_AUTO : TRANSLATOR_PROVIDER_LIBRE;
            case TRANSLATOR_PROVIDER_DEEPL:
                return TextUtils.isEmpty(translatorDeepLApiKey) ? TRANSLATOR_PROVIDER_AUTO : TRANSLATOR_PROVIDER_DEEPL;
            case TRANSLATOR_PROVIDER_YANDEX:
                return TextUtils.isEmpty(translatorYandexApiKey) ? TRANSLATOR_PROVIDER_AUTO : TRANSLATOR_PROVIDER_YANDEX;
            case TRANSLATOR_PROVIDER_GEMINI:
                return TextUtils.isEmpty(geminiApiKey) ? TRANSLATOR_PROVIDER_AUTO : TRANSLATOR_PROVIDER_GEMINI;
            default:
                return translatorProvider;
        }
    }

    public static void setTranslatorProvider(int provider) {
        ensureTranslatorPrefsLoaded();
        translatorProvider = Math.max(TRANSLATOR_PROVIDER_AUTO, Math.min(TRANSLATOR_PROVIDER_GEMINI, provider));
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("mirrly_translator_provider", translatorProvider).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static String getTranslatorSourceLang() {
        ensureTranslatorPrefsLoaded();
        return translatorSourceLang;
    }

    public static void setTranslatorSourceLang(String lang) {
        ensureTranslatorPrefsLoaded();
        String trimmed = safeTrim(lang);
        translatorSourceLang = trimmed.isEmpty() ? "auto" : trimmed;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("mirrly_translator_source_lang", translatorSourceLang).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static int getTranslatorTargetMode() {
        ensureTranslatorPrefsLoaded();
        return translatorTargetMode;
    }

    public static void setTranslatorTargetMode(int mode) {
        ensureTranslatorPrefsLoaded();
        translatorTargetMode = Math.max(TRANSLATOR_TARGET_MODE_SYSTEM, Math.min(TRANSLATOR_TARGET_MODE_CUSTOM, mode));
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("mirrly_translator_target_mode", translatorTargetMode).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static String getTranslatorTargetLang() {
        ensureTranslatorPrefsLoaded();
        return translatorTargetLang;
    }

    public static void setTranslatorTargetLang(String lang) {
        ensureTranslatorPrefsLoaded();
        translatorTargetLang = safeTrim(lang);
        if (!translatorTargetLang.isEmpty()) {
            translatorTargetMode = TRANSLATOR_TARGET_MODE_CUSTOM;
        } else if (translatorTargetMode == TRANSLATOR_TARGET_MODE_CUSTOM) {
            translatorTargetMode = TRANSLATOR_TARGET_MODE_APP;
        }
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putString("mirrly_translator_target_lang", translatorTargetLang)
                    .putInt("mirrly_translator_target_mode", translatorTargetMode)
                    .apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static String getTranslatorCustomUrl() {
        ensureTranslatorPrefsLoaded();
        return translatorCustomUrl;
    }

    public static void setTranslatorCustomUrl(String url) {
        ensureTranslatorPrefsLoaded();
        translatorCustomUrl = safeTrim(url);
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("mirrly_translator_custom_url", translatorCustomUrl).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static String getTranslatorDeepLApiKey() {
        ensureTranslatorPrefsLoaded();
        return translatorDeepLApiKey;
    }

    public static void setTranslatorDeepLApiKey(String key) {
        ensureTranslatorPrefsLoaded();
        translatorDeepLApiKey = safeTrim(key);
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("mirrly_translator_deepl_key", translatorDeepLApiKey).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static String getTranslatorYandexApiKey() {
        ensureTranslatorPrefsLoaded();
        return translatorYandexApiKey;
    }

    public static void setTranslatorYandexApiKey(String key) {
        ensureTranslatorPrefsLoaded();
        translatorYandexApiKey = safeTrim(key);
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("mirrly_translator_yandex_key", translatorYandexApiKey).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static String getTranslatorYandexFolderId() {
        ensureTranslatorPrefsLoaded();
        return translatorYandexFolderId;
    }

    public static void setTranslatorYandexFolderId(String folderId) {
        ensureTranslatorPrefsLoaded();
        translatorYandexFolderId = safeTrim(folderId);
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("mirrly_translator_yandex_folder", translatorYandexFolderId).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static String getGeminiApiKey() {
        ensureTranslatorPrefsLoaded();
        return geminiApiKey;
    }

    public static void setGeminiApiKey(String key) {
        ensureTranslatorPrefsLoaded();
        geminiApiKey = safeTrim(key);
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("mirrly_gemini_api_key", geminiApiKey).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static boolean isTranslatorShowProviderToast() {
        ensureTranslatorPrefsLoaded();
        return translatorShowProviderToast;
    }

    public static void setTranslatorShowProviderToast(boolean show) {
        ensureTranslatorPrefsLoaded();
        translatorShowProviderToast = show;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("mirrly_translator_show_provider", show).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static boolean isFreeSttEnabled() {
        ensureTranslatorPrefsLoaded();
        return freeSttEnabled;
    }

    public static void setFreeSttEnabled(boolean enabled) {
        ensureTranslatorPrefsLoaded();
        freeSttEnabled = enabled;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("mirrly_free_stt_enabled", enabled).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static int getFreeSttMode() {
        ensureTranslatorPrefsLoaded();
        return freeSttMode;
    }

    public static void setFreeSttMode(int mode) {
        ensureTranslatorPrefsLoaded();
        freeSttMode = mode == STT_MODE_ALWAYS ? STT_MODE_ALWAYS : STT_MODE_TRIAL_EXHAUSTED;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("mirrly_free_stt_mode", freeSttMode).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static boolean isSttProviderConfigured(int provider) {
        ensureTranslatorPrefsLoaded();
        switch (provider) {
            case STT_PROVIDER_GROQ:
                return !TextUtils.isEmpty(freeSttGroqApiKey);
            case STT_PROVIDER_GEMINI:
                return !TextUtils.isEmpty(geminiApiKey);
            case STT_PROVIDER_CUSTOM:
                return !TextUtils.isEmpty(freeSttCustomUrl);
            case STT_PROVIDER_SYSTEM:
                return MirrlySttEngine.isSystemSpeechFileInjectionSupported();
            case STT_PROVIDER_AUTO:
                return MirrlySttEngine.isSystemSpeechFileInjectionSupported()
                        || !TextUtils.isEmpty(freeSttGroqApiKey)
                        || !TextUtils.isEmpty(geminiApiKey)
                        || !TextUtils.isEmpty(freeSttCustomUrl);
            default:
                return false;
        }
    }

    public static int getFreeSttProvider() {
        ensureTranslatorPrefsLoaded();
        switch (freeSttProvider) {
            case STT_PROVIDER_GROQ:
                return TextUtils.isEmpty(freeSttGroqApiKey) ? STT_PROVIDER_AUTO : STT_PROVIDER_GROQ;
            case STT_PROVIDER_GEMINI:
                return TextUtils.isEmpty(geminiApiKey) ? STT_PROVIDER_AUTO : STT_PROVIDER_GEMINI;
            case STT_PROVIDER_CUSTOM:
                return TextUtils.isEmpty(freeSttCustomUrl) ? STT_PROVIDER_AUTO : STT_PROVIDER_CUSTOM;
            default:
                return freeSttProvider;
        }
    }

    public static void setFreeSttProvider(int provider) {
        ensureTranslatorPrefsLoaded();
        freeSttProvider = Math.max(STT_PROVIDER_AUTO, Math.min(STT_PROVIDER_CUSTOM, provider));
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("mirrly_free_stt_provider", freeSttProvider).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static String getFreeSttLanguage() {
        ensureTranslatorPrefsLoaded();
        return freeSttLanguage;
    }

    public static void setFreeSttLanguage(String lang) {
        ensureTranslatorPrefsLoaded();
        String trimmed = safeTrim(lang);
        freeSttLanguage = trimmed.isEmpty() ? "auto" : trimmed;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("mirrly_free_stt_lang", freeSttLanguage).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static boolean isFreeSttPreferOffline() {
        ensureTranslatorPrefsLoaded();
        return freeSttPreferOffline;
    }

    public static void setFreeSttPreferOffline(boolean preferOffline) {
        ensureTranslatorPrefsLoaded();
        freeSttPreferOffline = preferOffline;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("mirrly_free_stt_prefer_offline", preferOffline).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static String getFreeSttGroqApiKey() {
        ensureTranslatorPrefsLoaded();
        return freeSttGroqApiKey;
    }

    public static void setFreeSttGroqApiKey(String key) {
        ensureTranslatorPrefsLoaded();
        freeSttGroqApiKey = safeTrim(key);
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("mirrly_free_stt_groq_key", freeSttGroqApiKey).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static String getFreeSttCustomUrl() {
        ensureTranslatorPrefsLoaded();
        return freeSttCustomUrl;
    }

    public static void setFreeSttCustomUrl(String url) {
        ensureTranslatorPrefsLoaded();
        freeSttCustomUrl = safeTrim(url);
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("mirrly_free_stt_custom_url", freeSttCustomUrl).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static String getFreeSttCustomApiKey() {
        ensureTranslatorPrefsLoaded();
        return freeSttCustomApiKey;
    }

    public static void setFreeSttCustomApiKey(String key) {
        ensureTranslatorPrefsLoaded();
        freeSttCustomApiKey = safeTrim(key);
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("mirrly_free_stt_custom_key", freeSttCustomApiKey).apply();
        }
        notifyTranslatorSettingsChanged();
    }

    public static String getChatTranslateToLang(long dialogId) {
        if (ApplicationLoader.applicationContext == null || dialogId == 0) {
            return "";
        }
        String cached = CHAT_TRANSLATE_LANG_CACHE.get(dialogId);
        if (cached != null) {
            return cached;
        }
        String value = safeTrim(getPrefs().getString("mirrly_chat_translate_lang_" + dialogId, ""));
        if (CHAT_TRANSLATE_LANG_CACHE.size() > 512) {
            CHAT_TRANSLATE_LANG_CACHE.clear();
        }
        CHAT_TRANSLATE_LANG_CACHE.put(dialogId, value);
        return value;
    }

    public static void setChatTranslateToLang(long dialogId, String lang) {
        if (ApplicationLoader.applicationContext == null || dialogId == 0) {
            return;
        }
        String trimmed = safeTrim(lang);
        if (CHAT_TRANSLATE_LANG_CACHE.size() > 512) {
            CHAT_TRANSLATE_LANG_CACHE.clear();
        }
        CHAT_TRANSLATE_LANG_CACHE.put(dialogId, trimmed);
        SharedPreferences.Editor editor = getPrefs().edit();
        if (trimmed.isEmpty()) {
            editor.remove("mirrly_chat_translate_lang_" + dialogId);
        } else {
            editor.putString("mirrly_chat_translate_lang_" + dialogId, trimmed);
        }
        editor.apply();
    }

    public static String maskSecretKey(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        if (trimmed.length() <= 6) {
            return "••••••";
        }
        return "••••" + trimmed.substring(trimmed.length() - 4);
    }

    static SharedPreferences getPrefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFS_NAME, Activity.MODE_PRIVATE);
    }

    public static void setSaveEditHistory(boolean value) {
        saveEditHistory = value;
        getPrefs().edit().putBoolean("save_edit_history", value).apply();
    }

    private static void postChatsSettingsChanged() {
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyChatsSettingsChanged)
        );
    }

    private static int normalizeConfirmMediaMode(int mode) {
        return mode == CONFIRM_MODE_DIALOG ? CONFIRM_MODE_DIALOG : CONFIRM_MODE_FROSTED_SHEET;
    }

    public static void setConfirmMediaSend(boolean value) {
        load();
        confirmMediaSend = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("confirm_media_send", value).apply();
        }
        postChatsSettingsChanged();
    }

    public static void setForwardWithoutAuthor(boolean value) {
        load();
        forwardWithoutAuthor = value;
        if (!value) {
            forwardHideCaption = false;
        }
        if (ApplicationLoader.applicationContext != null) {
            SharedPreferences.Editor editor = getPrefs().edit()
                    .putBoolean("forward_without_author", value);
            if (!value) {
                editor.putBoolean("forward_hide_caption", false);
            }
            editor.apply();
        }
        postChatsSettingsChanged();
    }

    public static void setForwardHideCaption(boolean value) {
        load();
        MirrlyForwardOptionsPolicy.ForwardFlags norm = MirrlyForwardOptionsPolicy.normalize(forwardWithoutAuthor, value);
        forwardWithoutAuthor = norm.hideAuthor;
        forwardHideCaption = norm.hideCaption;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putBoolean("forward_without_author", norm.hideAuthor)
                    .putBoolean("forward_hide_caption", norm.hideCaption)
                    .apply();
        }
        postChatsSettingsChanged();
    }

    public static void setForwardOpenInMultiSelect(boolean value) {
        load();
        forwardOpenInMultiSelect = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("forward_open_in_multi_select", value).apply();
        }
        postChatsSettingsChanged();
    }

    public static boolean shouldConfirmMediaType(int typeFlag, long dialogId, long selfUserId) {
        load();
        if (!confirmMediaSend || (confirmMediaTypesMask & typeFlag) == 0) {
            return false;
        }
        if (confirmSkipSavedMessages && selfUserId != 0 && dialogId == selfUserId) {
            return false;
        }
        return true;
    }

    public static int getConfirmMediaTypesMask() {
        load();
        return confirmMediaTypesMask;
    }

    public static boolean isConfirmMediaTypeEnabled(int typeFlag) {
        load();
        return (confirmMediaTypesMask & typeFlag) != 0;
    }

    public static void setConfirmMediaTypesMask(int mask) {
        load();
        int next = mask & CONFIRM_TYPES_ALL;
        if (confirmMediaTypesMask == next) {
            return;
        }
        confirmMediaTypesMask = next;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("confirm_media_types_mask", next).apply();
        }
        postChatsSettingsChanged();
    }

    public static void setConfirmMediaTypeEnabled(int typeFlag, boolean enabled) {
        load();
        int next = enabled ? (confirmMediaTypesMask | typeFlag) : (confirmMediaTypesMask & ~typeFlag);
        setConfirmMediaTypesMask(next);
    }

    public static int getConfirmMediaMode() {
        load();
        return normalizeConfirmMediaMode(confirmMediaMode);
    }

    public static void setConfirmMediaMode(int mode) {
        load();
        int next = normalizeConfirmMediaMode(mode);
        if (confirmMediaMode == next) {
            return;
        }
        confirmMediaMode = next;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("confirm_media_mode", next).apply();
        }
        postChatsSettingsChanged();
    }

    public static boolean isConfirmSkipSavedMessages() {
        load();
        return confirmSkipSavedMessages;
    }

    public static void setConfirmSkipSavedMessages(boolean value) {
        load();
        if (confirmSkipSavedMessages == value) {
            return;
        }
        confirmSkipSavedMessages = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("confirm_skip_saved_messages", value).apply();
        }
        postChatsSettingsChanged();
    }

    public static boolean isCleanMediaFingerprintsEnabled() {
        load();
        return cleanMediaFingerprints;
    }

    public static void setCleanMediaFingerprintsEnabled(boolean value) {
        load();
        cleanMediaFingerprints = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("clean_media_fingerprints", value).apply();
        }
        postChatsSettingsChanged();
    }

    public static int getCleanMediaMask() {
        load();
        return cleanMediaMask;
    }

    public static boolean isCleanMediaRuleEnabled(int ruleFlag) {
        load();
        return cleanMediaFingerprints && (cleanMediaMask & ruleFlag) != 0;
    }

    public static boolean isCleanMediaFlagChecked(int ruleFlag) {
        load();
        return (cleanMediaMask & ruleFlag) != 0;
    }

    public static void setCleanMediaMask(int mask) {
        load();
        int next = mask & CLEAN_META_ALL;
        if (cleanMediaMask == next) {
            return;
        }
        cleanMediaMask = next;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("clean_media_mask", next).apply();
        }
        postChatsSettingsChanged();
    }

    public static void setCleanMediaRuleEnabled(int ruleFlag, boolean enabled) {
        load();
        int next = enabled ? (cleanMediaMask | ruleFlag) : (cleanMediaMask & ~ruleFlag);
        setCleanMediaMask(next);
    }

    public static boolean isCleanMediaBypassSentCache() {
        load();
        return cleanMediaBypassSentCache;
    }

    public static void setCleanMediaBypassSentCache(boolean value) {
        load();
        if (cleanMediaBypassSentCache == value) {
            return;
        }
        cleanMediaBypassSentCache = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("clean_media_bypass_sent_cache", value).apply();
        }
        postChatsSettingsChanged();
    }

    public static void recordMediaSanitized() {
        cleanMediaSessionCount.incrementAndGet();
        postChatsSettingsChanged();
    }

    public static int getCleanMediaSessionCount() {
        return cleanMediaSessionCount.get();
    }

    public static boolean isHideSponsoredMessagesEnabled() {
        load();
        return hideSponsoredMessages;
    }

    public static void setHideSponsoredMessagesEnabled(boolean value) {
        load();
        hideSponsoredMessages = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("hide_sponsored_messages", value).apply();
        }
        postChatsSettingsChanged();
    }

    public static boolean isHideVideoAdsEnabled() {
        load();
        return hideVideoAds;
    }

    public static void setHideVideoAdsEnabled(boolean value) {
        load();
        if (hideVideoAds == value) {
            return;
        }
        hideVideoAds = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("hide_video_ads", value).apply();
        }
        postChatsSettingsChanged();
    }

    public static boolean isHideSearchSponsoredEnabled() {
        load();
        return hideSearchSponsored;
    }

    public static void setHideSearchSponsoredEnabled(boolean value) {
        load();
        if (hideSearchSponsored == value) {
            return;
        }
        hideSearchSponsored = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("hide_search_sponsored", value).apply();
        }
        postChatsSettingsChanged();
    }

    public static boolean isAdBlockEnabled() {
        load();
        return enableAdBlock;
    }

    public static void setAdBlockEnabled(boolean value) {
        load();
        enableAdBlock = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("enable_adblock", value).apply();
        }
        postChatsSettingsChanged();
    }

    public static String sanitizeWhitelistHost(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) {
            return "";
        }
        int schemeIdx = s.indexOf("://");
        if (schemeIdx >= 0) {
            s = s.substring(schemeIdx + 3);
        }
        int atIdx = s.indexOf('@');
        if (atIdx >= 0 && atIdx < s.length() - 1) {
            int slashBefore = s.indexOf('/');
            if (slashBefore < 0 || atIdx < slashBefore) {
                s = s.substring(atIdx + 1);
            }
        }
        int slashIdx = s.indexOf('/');
        if (slashIdx >= 0) {
            s = s.substring(0, slashIdx);
        }
        int qIdx = s.indexOf('?');
        if (qIdx >= 0) {
            s = s.substring(0, qIdx);
        }
        int hashIdx = s.indexOf('#');
        if (hashIdx >= 0) {
            s = s.substring(0, hashIdx);
        }
        int portIdx = s.indexOf(':');
        if (portIdx >= 0) {
            s = s.substring(0, portIdx);
        }
        while (s.startsWith("*.")) {
            s = s.substring(2);
        }
        while (s.startsWith(".")) {
            s = s.substring(1);
        }
        while (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.length() < 3 || !s.contains(".")) {
            return "";
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '.' || c == '-')) {
                return "";
            }
        }
        return s;
    }

    public static ArrayList<String> getAdBlockWhitelist() {
        load();
        ArrayList<String> list = new ArrayList<>(adBlockWhitelist);
        java.util.Collections.sort(list);
        return list;
    }

    public static boolean addAdBlockWhitelistDomain(String raw) {
        load();
        String host = sanitizeWhitelistHost(raw);
        if (host.isEmpty()) {
            return false;
        }
        boolean added = adBlockWhitelist.add(host);
        if (added && ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putStringSet("adblock_whitelist_domains", new HashSet<>(adBlockWhitelist)).apply();
            postChatsSettingsChanged();
        }
        return added;
    }

    public static void removeAdBlockWhitelistDomain(String domain) {
        load();
        String host = sanitizeWhitelistHost(domain);
        if (!host.isEmpty() && adBlockWhitelist.remove(host)) {
            if (ApplicationLoader.applicationContext != null) {
                getPrefs().edit().putStringSet("adblock_whitelist_domains", new HashSet<>(adBlockWhitelist)).apply();
            }
            postChatsSettingsChanged();
        }
    }

    public static boolean isAdBlockDomainWhitelisted(String urlOrHost) {
        load();
        if (adBlockWhitelist.isEmpty() || TextUtils.isEmpty(urlOrHost)) {
            return false;
        }
        String host = sanitizeWhitelistHost(urlOrHost);
        if (host.isEmpty()) {
            return false;
        }
        if (adBlockWhitelist.contains(host)) {
            return true;
        }
        for (String whitelisted : adBlockWhitelist) {
            if (host.endsWith("." + whitelisted)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isMessageExportWatermarkEnabled() {
        load();
        return messageExportWatermark;
    }

    public static void setMessageExportWatermarkEnabled(boolean value) {
        messageExportWatermark = value;
        getPrefs().edit().putBoolean("message_export_watermark", value).apply();
    }

    public static boolean isMessageExportAuthorsEnabled() {
        load();
        return messageExportAuthors;
    }

    public static void setMessageExportAuthorsEnabled(boolean value) {
        messageExportAuthors = value;
        getPrefs().edit().putBoolean("message_export_authors", value).apply();
    }

    public static boolean isMessageExportTimeEnabled() {
        load();
        return messageExportTime;
    }

    public static void setMessageExportTimeEnabled(boolean value) {
        messageExportTime = value;
        getPrefs().edit().putBoolean("message_export_time", value).apply();
    }

    public static boolean isMessageExportSourceEnabled() {
        load();
        return messageExportSource;
    }

    public static void setMessageExportSourceEnabled(boolean value) {
        messageExportSource = value;
        getPrefs().edit().putBoolean("message_export_source", value).apply();
    }

    private static int normalizeRoundCameraPolicy(int policy) {
        if (policy == ROUND_CAMERA_BACK || policy == ROUND_CAMERA_LAST) {
            return policy;
        }
        return ROUND_CAMERA_FRONT;
    }

    public static int getRoundVideoCameraPolicy() {
        load();
        return normalizeRoundCameraPolicy(roundVideoCameraPolicy);
    }

    public static void setRoundVideoCameraPolicy(int policy) {
        load();
        int next = normalizeRoundCameraPolicy(policy);
        roundVideoCameraPolicy = next;
        roundVideoBackCamera = (next == ROUND_CAMERA_BACK);
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putInt("round_video_camera_policy", next)
                    .putBoolean("round_video_back_camera", roundVideoBackCamera)
                    .apply();
        }
        if (next == ROUND_CAMERA_BACK) {
            SharedSettings.roundVideoLastCamera.set(RoundVideoSession.CameraFacing.BACK);
        } else if (next == ROUND_CAMERA_FRONT) {
            SharedSettings.roundVideoLastCamera.set(RoundVideoSession.CameraFacing.FRONT);
        }
        postChatsSettingsChanged();
    }

    public static boolean isRoundVideoBackCamera() {
        load();
        return roundVideoCameraPolicy == ROUND_CAMERA_BACK;
    }

    public static void setRoundVideoBackCamera(boolean value) {
        setRoundVideoCameraPolicy(value ? ROUND_CAMERA_BACK : ROUND_CAMERA_FRONT);
    }

    public static boolean isRoundVideoZoomPillEnabled() {
        load();
        return roundVideoZoomPillEnabled;
    }

    public static void setRoundVideoZoomPillEnabled(boolean enabled) {
        load();
        boolean wasEnabled = roundVideoZoomPillEnabled;
        roundVideoZoomPillEnabled = enabled;
        if (enabled && !wasEnabled && !roundVideoZoomTutorialDismissedForever) {
            roundVideoZoomTutorialPending = true;
        }
        if (ApplicationLoader.applicationContext != null) {
            SharedPreferences.Editor editor = getPrefs().edit()
                    .putBoolean("round_video_zoom_pill_enabled", enabled);
            if (enabled && !wasEnabled && !roundVideoZoomTutorialDismissedForever) {
                editor.putBoolean("round_video_zoom_tutorial_pending", true);
            }
            editor.apply();
        }
        postChatsSettingsChanged();
    }

    public static boolean shouldShowRoundVideoZoomTutorial() {
        load();
        return roundVideoZoomPillEnabled
                && roundVideoZoomTutorialPending
                && !roundVideoZoomTutorialDismissedForever;
    }

    public static void consumeRoundVideoZoomTutorial() {
        load();
        if (!roundVideoZoomTutorialPending) {
            return;
        }
        roundVideoZoomTutorialPending = false;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("round_video_zoom_tutorial_pending", false).apply();
        }
    }

    public static void dismissRoundVideoZoomTutorialForever() {
        load();
        roundVideoZoomTutorialPending = false;
        roundVideoZoomTutorialDismissedForever = true;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putBoolean("round_video_zoom_tutorial_pending", false)
                    .putBoolean("round_video_zoom_tutorial_dismissed_forever", true)
                    .putInt("round_video_zoom_tutorial_version", ROUND_VIDEO_ZOOM_TUTORIAL_VERSION)
                    .apply();
        }
    }

    public static void resetRoundVideoZoomTutorial() {
        load();
        roundVideoZoomTutorialPending = true;
        roundVideoZoomTutorialDismissedForever = false;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putBoolean("round_video_zoom_tutorial_pending", true)
                    .putBoolean("round_video_zoom_tutorial_dismissed_forever", false)
                    .putInt("round_video_zoom_tutorial_version", ROUND_VIDEO_ZOOM_TUTORIAL_VERSION)
                    .apply();
        }
    }

    public static boolean isInChatSendSoundEnabled() {
        load();
        return inChatSendSound;
    }

    public static void setInChatSendSound(boolean value) {
        load();
        inChatSendSound = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("in_chat_send_sound", value).apply();
        }
        postChatsSettingsChanged();
    }

    public static boolean isInChatReceiveSoundEnabled() {
        load();
        return inChatReceiveSound;
    }

    public static void setInChatReceiveSound(boolean value) {
        load();
        inChatReceiveSound = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("in_chat_receive_sound", value).apply();
        }
        postChatsSettingsChanged();
    }

    private static int normalizeChatSoundCooldown(int ms) {
        return Math.max(100, Math.min(3000, ms));
    }

    private static int normalizeChatSoundStream(int stream) {
        if (stream == CHAT_SOUND_STREAM_MUSIC || stream == CHAT_SOUND_STREAM_NOTIFICATION) {
            return stream;
        }
        return CHAT_SOUND_STREAM_SYSTEM;
    }

    public static int getInChatSoundVolumePercent() {
        load();
        return inChatSoundVolumePercent;
    }

    public static float getInChatSoundVolumeFactor() {
        return getInChatSoundVolumePercent() / 100f;
    }

    public static void setInChatSoundVolumePercent(int percent) {
        load();
        int next = Math.max(10, Math.min(100, percent));
        if (inChatSoundVolumePercent == next) {
            return;
        }
        inChatSoundVolumePercent = next;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("in_chat_sound_volume_pct", next).apply();
        }
        postChatsSettingsChanged();
    }

    public static boolean isInChatReceiveOnlyPrivate() {
        load();
        return inChatReceiveOnlyPrivate;
    }

    public static void setInChatReceiveOnlyPrivate(boolean value) {
        load();
        if (inChatReceiveOnlyPrivate == value) {
            return;
        }
        inChatReceiveOnlyPrivate = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("in_chat_receive_only_private", value).apply();
        }
        postChatsSettingsChanged();
    }

    public static int getInChatSoundCooldownMs() {
        load();
        return normalizeChatSoundCooldown(inChatSoundCooldownMs);
    }

    public static void setInChatSoundCooldownMs(int ms) {
        load();
        int next = normalizeChatSoundCooldown(ms);
        if (inChatSoundCooldownMs == next) {
            return;
        }
        inChatSoundCooldownMs = next;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("in_chat_sound_cooldown_ms", next).apply();
        }
        postChatsSettingsChanged();
    }

    public static int getInChatSoundStream() {
        load();
        return normalizeChatSoundStream(inChatSoundStream);
    }

    public static void setInChatSoundStream(int stream) {
        load();
        int next = normalizeChatSoundStream(stream);
        if (inChatSoundStream == next) {
            return;
        }
        inChatSoundStream = next;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("in_chat_sound_stream", next).apply();
        }
        postChatsSettingsChanged();
    }

    public static boolean isDisableAllVibrations() {
        load();
        return disableAllVibrations || (vibrationDisabledCategoriesMask & VIB_CAT_ALL) == VIB_CAT_ALL;
    }

    public static int getVibrationDisabledCategoriesMask() {
        load();
        return disableAllVibrations ? VIB_CAT_ALL : (vibrationDisabledCategoriesMask & VIB_CAT_ALL);
    }

    public static boolean isVibrationCategoryDisabled(int category) {
        load();
        return disableAllVibrations || (vibrationDisabledCategoriesMask & category) != 0;
    }

    public static void setVibrationProfile(boolean allDisabled, int disabledMask) {
        load();
        int nextMask = disabledMask & VIB_CAT_ALL;
        boolean nextAll = allDisabled || nextMask == VIB_CAT_ALL;
        if (disableAllVibrations == nextAll && vibrationDisabledCategoriesMask == nextMask) {
            return;
        }
        disableAllVibrations = nextAll;
        vibrationDisabledCategoriesMask = nextMask;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putBoolean("disable_all_vibrations", nextAll)
                    .putInt("vibration_disabled_categories_mask", nextMask)
                    .apply();
        }
        MirrlyHaptics.onDisableAllVibrationsChanged(nextAll);
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyVibrationSettingsChanged)
        );
    }

    public static void setVibrationCategoryDisabled(int category, boolean disabled) {
        load();
        int baseMask = disableAllVibrations ? VIB_CAT_ALL : (vibrationDisabledCategoriesMask & VIB_CAT_ALL);
        int nextMask = disabled ? (baseMask | category) : (baseMask & ~category);
        setVibrationProfile(nextMask == VIB_CAT_ALL, nextMask);
    }

    public static void setDisableAllVibrations(boolean value) {
        load();
        int nextMask = value ? VIB_CAT_ALL : (vibrationDisabledCategoriesMask == VIB_CAT_ALL ? 0 : vibrationDisabledCategoriesMask);
        setVibrationProfile(value, nextMask);
    }

    private static int normalizeOwnChatTagStyle(int style) {
        return style == OWN_CHAT_TAG_INSIDE_BUBBLE ? OWN_CHAT_TAG_INSIDE_BUBBLE : OWN_CHAT_TAG_PILL_ABOVE;
    }

    private static int normalizeOwnTagColorMode(int mode) {
        if (mode >= OWN_TAG_COLOR_AUTO && mode <= OWN_TAG_COLOR_GLASS) {
            return mode;
        }
        return OWN_TAG_COLOR_AUTO;
    }

    private static String sanitizeCustomTagLabel(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.replace('\n', ' ').replace('\r', ' ').trim();
        if (trimmed.length() > 24) {
            trimmed = trimmed.substring(0, 24).trim();
        }
        return trimmed;
    }

    private static void postChatTagChanged() {
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyChatTagSettingsChanged)
        );
    }

    public static boolean isShowOwnChatTagEnabled() {
        load();
        return showOwnChatTag;
    }

    public static void setShowOwnChatTag(boolean value) {
        load();
        if (showOwnChatTag == value) {
            return;
        }
        showOwnChatTag = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("show_own_chat_tag", value).apply();
        }
        postChatTagChanged();
    }

    public static int getOwnChatTagStyle() {
        load();
        return normalizeOwnChatTagStyle(ownChatTagStyle);
    }

    public static void setOwnChatTagStyle(int style) {
        load();
        int normalized = normalizeOwnChatTagStyle(style);
        if (ownChatTagStyle == normalized) {
            return;
        }
        ownChatTagStyle = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("own_chat_tag_style", normalized).apply();
        }
        postChatTagChanged();
    }

    public static boolean isOwnChatTagAllMessages() {
        load();
        return ownChatTagAllMessages;
    }

    public static void setOwnChatTagAllMessages(boolean value) {
        load();
        if (ownChatTagAllMessages == value) {
            return;
        }
        ownChatTagAllMessages = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("own_chat_tag_all_messages", value).apply();
        }
        postChatTagChanged();
    }

    public static int getOwnChatTagColorMode() {
        load();
        return normalizeOwnTagColorMode(ownChatTagColorMode);
    }

    public static void setOwnChatTagColorMode(int mode) {
        load();
        int next = normalizeOwnTagColorMode(mode);
        if (ownChatTagColorMode == next) {
            return;
        }
        ownChatTagColorMode = next;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("own_chat_tag_color_mode", next).apply();
        }
        postChatTagChanged();
    }

    public static float getOwnChatTagTextSizeSp() {
        load();
        return ownChatTagTextSizeSp;
    }

    public static void setOwnChatTagTextSizeSp(float sp) {
        load();
        float next = Utilities.clamp(sp, 13.5f, 10.5f);
        if (Math.abs(ownChatTagTextSizeSp - next) < 0.05f) {
            return;
        }
        ownChatTagTextSizeSp = next;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putFloat("own_chat_tag_text_size_sp", next).apply();
        }
        postChatTagChanged();
    }

    public static boolean isOwnChatTagPillBorder() {
        load();
        return ownChatTagPillBorder;
    }

    public static void setOwnChatTagPillBorder(boolean value) {
        load();
        if (ownChatTagPillBorder == value) {
            return;
        }
        ownChatTagPillBorder = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("own_chat_tag_pill_border", value).apply();
        }
        postChatTagChanged();
    }

    public static boolean isOwnChatTagShowOnBubbleless() {
        load();
        return ownChatTagShowOnBubbleless;
    }

    public static void setOwnChatTagShowOnBubbleless(boolean value) {
        load();
        if (ownChatTagShowOnBubbleless == value) {
            return;
        }
        ownChatTagShowOnBubbleless = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("own_chat_tag_show_bubbleless", value).apply();
        }
        postChatTagChanged();
    }

    public static String getOwnChatTagCustomLabel() {
        load();
        return ownChatTagCustomLabel;
    }

    public static void setOwnChatTagCustomLabel(String label) {
        load();
        String next = sanitizeCustomTagLabel(label);
        if (TextUtils.equals(ownChatTagCustomLabel, next)) {
            return;
        }
        ownChatTagCustomLabel = next;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("own_chat_tag_custom_label", next).apply();
        }
        postChatTagChanged();
    }

    public static boolean isOwnChatTagOverrideRank() {
        load();
        return ownChatTagOverrideRank;
    }

    public static void setOwnChatTagOverrideRank(boolean value) {
        load();
        if (ownChatTagOverrideRank == value) {
            return;
        }
        ownChatTagOverrideRank = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("own_chat_tag_override_rank", value).apply();
        }
        postChatTagChanged();
    }

    private static int normalizeBlockedRepliesMode(int mode) {
        if (mode == BLOCKED_REPLIES_SHOW || mode == BLOCKED_REPLIES_HIDE_WHOLE) {
            return mode;
        }
        return BLOCKED_REPLIES_MASK;
    }

    private static void postBlockedUsersUpdated() {
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyBlockedUsersUpdated, -1)
        );
    }

    public static boolean isHideBlockedUsers() {
        load();
        return hideBlockedUsers;
    }

    public static void setHideBlockedUsers(boolean value) {
        load();
        if (hideBlockedUsers == value) {
            return;
        }
        hideBlockedUsers = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("hide_blocked_users", value).apply();
        }
        if (value) {
            MirrlyBlockedUsersController.syncAllActiveAccounts(false);
        }
        postBlockedUsersUpdated();
    }

    public static boolean isHideBlockedDialogs() {
        load();
        return hideBlockedDialogs;
    }

    public static void setHideBlockedDialogs(boolean value) {
        load();
        if (hideBlockedDialogs == value) {
            return;
        }
        hideBlockedDialogs = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("hide_blocked_dialogs", value).apply();
        }
        postBlockedUsersUpdated();
    }

    public static int getHideBlockedRepliesMode() {
        load();
        return normalizeBlockedRepliesMode(hideBlockedRepliesMode);
    }

    public static void setHideBlockedRepliesMode(int mode) {
        load();
        int next = normalizeBlockedRepliesMode(mode);
        boolean nextLegacy = next != BLOCKED_REPLIES_SHOW;
        if (hideBlockedRepliesMode == next && hideBlockedRepliesForwards == nextLegacy) {
            return;
        }
        hideBlockedRepliesMode = next;
        hideBlockedRepliesForwards = nextLegacy;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putInt("hide_blocked_replies_mode", next)
                    .putBoolean("hide_blocked_replies_forwards", nextLegacy)
                    .apply();
        }
        postBlockedUsersUpdated();
    }

    public static boolean isHideBlockedRepliesForwards() {
        load();
        return hideBlockedRepliesMode != BLOCKED_REPLIES_SHOW;
    }

    public static void setHideBlockedRepliesForwards(boolean value) {
        setHideBlockedRepliesMode(value ? BLOCKED_REPLIES_MASK : BLOCKED_REPLIES_SHOW);
    }

    public static boolean isHideBlockedInSearch() {
        load();
        return hideBlockedInSearch;
    }

    public static void setHideBlockedInSearch(boolean value) {
        load();
        if (hideBlockedInSearch == value) {
            return;
        }
        hideBlockedInSearch = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("hide_blocked_in_search", value).apply();
        }
        postBlockedUsersUpdated();
    }

    public static boolean isHideBlockedTyping() {
        load();
        return hideBlockedTyping;
    }

    public static void setHideBlockedTyping(boolean value) {
        load();
        if (hideBlockedTyping == value) {
            return;
        }
        hideBlockedTyping = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("hide_blocked_typing", value).apply();
        }
        postBlockedUsersUpdated();
    }

    public static boolean isHideBlockedServiceActions() {
        load();
        return hideBlockedServiceActions;
    }

    public static void setHideBlockedServiceActions(boolean value) {
        load();
        if (hideBlockedServiceActions == value) {
            return;
        }
        hideBlockedServiceActions = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("hide_blocked_service_actions", value).apply();
        }
        postBlockedUsersUpdated();
    }

    public static void setTlsEnabled(boolean value) {
        tlsEnabled = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putBoolean("tls_enabled", value)
                    .apply();
        }
        MirrlyEngineController.applyTlsEnabled(value);
    }

    public static boolean isDualTransportEnabled() {
        load();
        return dualTransportEnabled;
    }

    public static void setDualTransportEnabled(boolean value) {
        load();
        if (dualTransportEnabled == value) {
            return;
        }
        dualTransportEnabled = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("dual_transport_enabled", value).apply();
        }
        MirrlyEngineController.applyDualTransportEnabled(value);
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        );
    }

    public static boolean isPreferMtprotoTransport() {
        load();
        return preferMtprotoTransport;
    }

    public static void setPreferMtprotoTransport(boolean value) {
        load();
        if (preferMtprotoTransport == value) {
            return;
        }
        preferMtprotoTransport = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("prefer_mtproto_transport", value).apply();
        }
    }

    public static boolean isMasqueBypassedBySystemVpn() {
        return org.telegram.messenger.mirrly.masque.MasquePhysicalNetworkMonitor.isSystemVpnActive(ApplicationLoader.applicationContext);
    }

    public static boolean isVoipProxyEnabled() {
        load();
        return true;
    }

    public static boolean isVoipProxyEffective() {
        return !isMasqueBypassedBySystemVpn();
    }

    public static boolean isVoipProxyEnabledForCall(boolean isGroupCall) {
        return isVoipProxyEffective();
    }

    public static void setVoipProxyEnabled(boolean value) {
        load();
        if (!voipProxyEnabled) {
            voipProxyEnabled = true;
            if (ApplicationLoader.applicationContext != null) {
                getPrefs().edit().putBoolean("voip_proxy_enabled", true).apply();
            }
        }
        org.telegram.messenger.mirrly.masque.MasqueProxyController.reconcileAsync(ApplicationLoader.applicationContext);
        postCallSettingsChanged();
    }

    public static boolean isMiniAppsProxyEnabled() {
        load();
        return miniAppsProxyEnabled;
    }

    public static boolean isMiniAppsProxyEffective() {
        return isMiniAppsProxyEnabled() && !isMasqueBypassedBySystemVpn();
    }

    public static void setMiniAppsProxyEnabled(boolean value) {
        load();
        miniAppsProxyEnabled = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("mini_apps_proxy_enabled", value).apply();
        }
        org.telegram.messenger.mirrly.voip.MiniAppsProxyController.reconcile(ApplicationLoader.applicationContext);
        postCallSettingsChanged();
    }

    public static int normalizeCallAudioQuality(int value) {
        if (value <= CALL_AUDIO_QUALITY_ECO) {
            return CALL_AUDIO_QUALITY_ECO;
        }
        if (value >= CALL_AUDIO_QUALITY_STUDIO) {
            return CALL_AUDIO_QUALITY_STUDIO;
        }
        return value;
    }

    public static int normalizeCallAudioCustomKbps(int kbps) {
        if (kbps <= 0) {
            return 0;
        }
        return Math.max(CALL_AUDIO_CUSTOM_MIN_KBPS, Math.min(CALL_AUDIO_CUSTOM_MAX_KBPS, kbps));
    }

    public static int normalizeCallVideoQuality(int value) {
        if (value <= CALL_VIDEO_QUALITY_ECO) {
            return CALL_VIDEO_QUALITY_ECO;
        }
        if (value >= CALL_VIDEO_QUALITY_HD) {
            return CALL_VIDEO_QUALITY_HD;
        }
        return value;
    }

    public static int normalizeCallVideoCustomKbps(int kbps) {
        if (kbps <= 0) {
            return 0;
        }
        return Math.max(CALL_VIDEO_CUSTOM_MIN_KBPS, Math.min(CALL_VIDEO_CUSTOM_MAX_KBPS, kbps));
    }

    public static String normalizeMasqueTransportPolicy(String value) {
        if (MASQUE_TRANSPORT_WIREGUARD.equals(value)
                || MASQUE_TRANSPORT_HTTP3.equals(value)
                || MASQUE_TRANSPORT_HTTP2.equals(value)) {
            return value;
        }
        return MASQUE_TRANSPORT_AUTO;
    }

    public static String getMasqueTransportPolicy() {
        load();
        return masqueTransportPolicy;
    }

    public static void setMasqueTransportPolicy(String policy) {
        load();
        String normalized = normalizeMasqueTransportPolicy(policy);
        if (normalized.equals(masqueTransportPolicy)) {
            return;
        }
        masqueTransportPolicy = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("masque_transport_policy", normalized).apply();
        }
        org.telegram.messenger.mirrly.masque.MasqueProxyController.applyConfigAndRestartIfRunningAsync(ApplicationLoader.applicationContext);
        postCallSettingsChanged();
    }

    public static boolean isMasqueChromeFingerprint() {
        load();
        return masqueChromeFingerprint;
    }

    public static void setMasqueChromeFingerprint(boolean enabled) {
        load();
        if (masqueChromeFingerprint == enabled) {
            return;
        }
        masqueChromeFingerprint = enabled;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("masque_chrome_fingerprint", enabled).apply();
        }
        org.telegram.messenger.mirrly.masque.MasqueProxyController.applyConfigAndRestartIfRunningAsync(ApplicationLoader.applicationContext);
        postCallSettingsChanged();
    }

    public static String normalizeMasqueCongestionControl(String value) {
        if (MASQUE_CC_CUBIC.equals(value)
                || MASQUE_CC_BBR3.equals(value)
                || MASQUE_CC_BBR.equals(value)
                || MASQUE_CC_RENO.equals(value)) {
            return value;
        }
        return MASQUE_CC_CUBIC;
    }

    public static String getMasqueCongestionControl() {
        load();
        return masqueCongestionControl;
    }

    public static void setMasqueCongestionControl(String cc) {
        load();
        String normalized = normalizeMasqueCongestionControl(cc);
        if (normalized.equals(masqueCongestionControl)) {
            return;
        }
        masqueCongestionControl = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("masque_congestion_control", normalized).apply();
        }
        org.telegram.messenger.mirrly.masque.MasqueProxyController.applyConfigAndRestartIfRunningAsync(ApplicationLoader.applicationContext);
        postCallSettingsChanged();
    }

    public static String normalizeMasqueIpPolicy(String value) {
        if (MASQUE_IP_PREFER_IPV4.equals(value)
                || MASQUE_IP_PREFER_IPV6.equals(value)
                || MASQUE_IP_IPV4_ONLY.equals(value)
                || MASQUE_IP_IPV6_ONLY.equals(value)) {
            return value;
        }
        return MASQUE_IP_AUTO;
    }

    public static String getMasqueIpPolicy() {
        load();
        return masqueIpPolicy;
    }

    public static void setMasqueIpPolicy(String ipPolicy) {
        load();
        String normalized = normalizeMasqueIpPolicy(ipPolicy);
        if (normalized.equals(masqueIpPolicy)) {
            return;
        }
        masqueIpPolicy = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("masque_ip_policy", normalized).apply();
        }
        org.telegram.messenger.mirrly.masque.MasqueProxyController.applyConfigAndRestartIfRunningAsync(ApplicationLoader.applicationContext);
        postCallSettingsChanged();
    }

    public static boolean isMasqueAlwaysActive() {
        load();
        return masqueAlwaysActive;
    }

    public static void setMasqueAlwaysActive(boolean enabled) {
        load();
        if (masqueAlwaysActive == enabled && masqueKeepWarm == enabled) {
            return;
        }
        masqueAlwaysActive = enabled;
        masqueKeepWarm = enabled;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putBoolean("masque_always_active", enabled)
                    .putBoolean("masque_keep_warm", enabled)
                    .apply();
        }
        org.telegram.messenger.mirrly.masque.MasqueProxyController.reconcileAsync(ApplicationLoader.applicationContext);
        org.telegram.messenger.mirrly.voip.MiniAppsProxyController.reconcile(ApplicationLoader.applicationContext);
        postCallSettingsChanged();
    }

    public static boolean isMasqueKeepWarm() {
        return isMasqueAlwaysActive();
    }

    public static void setMasqueKeepWarm(boolean enabled) {
        setMasqueAlwaysActive(enabled);
    }

    public static boolean isMasquePrewarmOnCall() {
        load();
        return masquePrewarmOnCall;
    }

    public static void setMasquePrewarmOnCall(boolean enabled) {
        load();
        if (masquePrewarmOnCall == enabled) {
            return;
        }
        masquePrewarmOnCall = enabled;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("masque_prewarm_on_call", enabled).apply();
        }
        postCallSettingsChanged();
    }

    public static boolean isMasqueAutoReconnectNetwork() {
        load();
        return masqueAutoReconnectNetwork;
    }

    public static void setMasqueAutoReconnectNetwork(boolean enabled) {
        load();
        if (masqueAutoReconnectNetwork == enabled) {
            return;
        }
        masqueAutoReconnectNetwork = enabled;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("masque_auto_reconnect_network", enabled).apply();
        }
        org.telegram.messenger.mirrly.masque.MasqueProxyController.reconcileAsync(ApplicationLoader.applicationContext);
        postCallSettingsChanged();
    }

    public static int normalizeMasqueIdleGraceSeconds(int seconds) {
        return Math.max(5, Math.min(120, seconds));
    }

    public static int getMasqueIdleGraceSeconds() {
        load();
        return normalizeMasqueIdleGraceSeconds(masqueIdleGraceSeconds);
    }

    public static void setMasqueIdleGraceSeconds(int seconds) {
        load();
        int normalized = normalizeMasqueIdleGraceSeconds(seconds);
        if (masqueIdleGraceSeconds == normalized) {
            return;
        }
        masqueIdleGraceSeconds = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("masque_idle_grace_sec", normalized).apply();
        }
        postCallSettingsChanged();
    }

    public static int normalizeMasqueMtu(int mtu) {
        return Math.max(MASQUE_MTU_MIN, Math.min(MASQUE_MTU_MAX, mtu));
    }

    public static int getMasqueMtu() {
        load();
        return normalizeMasqueMtu(masqueMtu);
    }

    public static void setMasqueMtu(int mtu) {
        load();
        int normalized = normalizeMasqueMtu(mtu);
        if (masqueMtu == normalized) {
            return;
        }
        masqueMtu = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("masque_mtu", normalized).apply();
        }
        org.telegram.messenger.mirrly.masque.MasqueProxyController.applyConfigAndRestartIfRunningAsync(ApplicationLoader.applicationContext);
        postCallSettingsChanged();
    }

    public static boolean isValidMasqueSniInput(String raw) {
        if (raw == null) {
            return true;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return true;
        }
        return !sanitizeMasqueSni(trimmed).isEmpty() && !trimmed.contains("/") && !trimmed.contains(":") && !trimmed.contains(" ");
    }

    public static String sanitizeMasqueSni(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim().toLowerCase(Locale.US);
        if (s.startsWith("https://")) {
            s = s.substring(8);
        } else if (s.startsWith("http://")) {
            s = s.substring(7);
        }
        int slash = s.indexOf('/');
        if (slash >= 0) {
            s = s.substring(0, slash);
        }
        int colon = s.indexOf(':');
        if (colon >= 0) {
            s = s.substring(0, colon);
        }
        if (s.isEmpty() || s.length() > 253 || s.startsWith(".") || s.endsWith(".") || s.contains("..")) {
            return "";
        }
        String[] labels = s.split("\\.");
        if (labels.length < 2) {
            return "";
        }
        for (String label : labels) {
            if (label.isEmpty() || label.length() > 63 || label.startsWith("-") || label.endsWith("-")) {
                return "";
            }
            for (int i = 0; i < label.length(); i++) {
                char c = label.charAt(i);
                boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-';
                if (!ok) {
                    return "";
                }
            }
        }
        return s;
    }

    public static String getMasqueCustomSni() {
        load();
        return masqueCustomSni != null ? masqueCustomSni : "";
    }

    public static void setMasqueCustomSni(String sni) {
        load();
        String sanitized = sanitizeMasqueSni(sni);
        if (sanitized.equals(masqueCustomSni)) {
            return;
        }
        masqueCustomSni = sanitized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("masque_custom_sni", sanitized).apply();
        }
        org.telegram.messenger.mirrly.masque.MasqueProxyController.applyConfigAndRestartIfRunningAsync(ApplicationLoader.applicationContext);
        postCallSettingsChanged();
    }

    public static int normalizeMasquePort(int port) {
        if (port <= 0) {
            return 0;
        }
        return Math.max(1024, Math.min(65535, port));
    }

    public static int getMasqueSocksPort() {
        load();
        return normalizeMasquePort(masqueSocksPort);
    }

    public static int getMasqueHttpPort() {
        load();
        return normalizeMasquePort(masqueHttpPort);
    }

    public static void setMasqueLocalPorts(int socksPort, int httpPort) {
        load();
        int normSocks = normalizeMasquePort(socksPort);
        int normHttp = normalizeMasquePort(httpPort);
        if (normSocks > 0 && normHttp == normSocks) {
            normHttp = normSocks == 65535 ? 1024 : normSocks + 1;
        }
        if (masqueSocksPort == normSocks && masqueHttpPort == normHttp) {
            return;
        }
        masqueSocksPort = normSocks;
        masqueHttpPort = normHttp;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putInt("masque_socks_port", normSocks)
                    .putInt("masque_http_port", normHttp)
                    .apply();
        }
        org.telegram.messenger.mirrly.masque.MasqueProxyController.applyConfigAndRestartIfRunningAsync(ApplicationLoader.applicationContext);
        postCallSettingsChanged();
    }

    public static boolean isMasqueSetupDismissed() {
        load();
        return masqueSetupDismissed;
    }

    public static void setMasqueSetupDismissed(boolean dismissed) {
        load();
        if (masqueSetupDismissed == dismissed) {
            return;
        }
        masqueSetupDismissed = dismissed;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("masque_setup_dismissed", dismissed).apply();
        }
        postCallSettingsChanged();
    }

    public static int getCallAudioQuality() {
        load();
        return callAudioQuality;
    }

    public static void setCallAudioQuality(int quality) {
        load();
        int normalized = normalizeCallAudioQuality(quality);
        if (callAudioQuality == normalized && callAudioCustomKbps == 0) {
            return;
        }
        callAudioQuality = normalized;
        callAudioCustomKbps = 0;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putInt("call_audio_quality", normalized)
                    .putInt("call_audio_custom_kbps", 0)
                    .apply();
        }
        postCallSettingsChanged();
    }

    public static int getCallAudioCustomKbps() {
        load();
        return normalizeCallAudioCustomKbps(callAudioCustomKbps);
    }

    public static void setCallAudioCustomKbps(int kbps) {
        load();
        int normalized = normalizeCallAudioCustomKbps(kbps);
        if (callAudioCustomKbps == normalized) {
            return;
        }
        callAudioCustomKbps = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("call_audio_custom_kbps", normalized).apply();
        }
        postCallSettingsChanged();
    }

    public static int getCallAudioBitrateKbps() {
        int custom = getCallAudioCustomKbps();
        if (custom > 0) {
            return custom;
        }
        switch (getCallAudioQuality()) {
            case CALL_AUDIO_QUALITY_ECO:
                return 16;
            case CALL_AUDIO_QUALITY_HD:
                return 64;
            case CALL_AUDIO_QUALITY_STUDIO:
                return 128;
            case CALL_AUDIO_QUALITY_STANDARD:
            default:
                return 32;
        }
    }

    public static int getCallVideoQuality() {
        load();
        return callVideoQuality;
    }

    public static void setCallVideoQuality(int quality) {
        load();
        int normalized = normalizeCallVideoQuality(quality);
        if (callVideoQuality == normalized && callVideoCustomKbps == 0) {
            return;
        }
        callVideoQuality = normalized;
        callVideoCustomKbps = 0;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putInt("call_video_quality", normalized)
                    .putInt("call_video_custom_kbps", 0)
                    .apply();
        }
        postCallSettingsChanged();
    }

    public static int getCallVideoCustomKbps() {
        load();
        return normalizeCallVideoCustomKbps(callVideoCustomKbps);
    }

    public static void setCallVideoCustomKbps(int kbps) {
        load();
        int normalized = normalizeCallVideoCustomKbps(kbps);
        if (callVideoCustomKbps == normalized) {
            return;
        }
        callVideoCustomKbps = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("call_video_custom_kbps", normalized).apply();
        }
        postCallSettingsChanged();
    }

    public static int getCallVideoBitrateKbps() {
        int custom = getCallVideoCustomKbps();
        if (custom > 0) {
            return custom;
        }
        switch (getCallVideoQuality()) {
            case CALL_VIDEO_QUALITY_ECO:
                return 600;
            case CALL_VIDEO_QUALITY_HD:
                return 2500;
            case CALL_VIDEO_QUALITY_STANDARD:
            default:
                return 1200;
        }
    }

    public static boolean isCallNoiseSuppressionEnabled() {
        load();
        return callNoiseSuppression;
    }

    public static void setCallNoiseSuppressionEnabled(boolean value) {
        load();
        callNoiseSuppression = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("call_noise_suppression", value).apply();
        }
        org.telegram.messenger.SharedConfig.noiseSupression = value;
        org.telegram.messenger.MessagesController.getGlobalMainSettings().edit().putBoolean("noise_supression", value).apply();
        postCallSettingsChanged();
    }

    public static boolean isCallEchoCancellationEnabled() {
        load();
        return callEchoCancellation;
    }

    public static void setCallEchoCancellationEnabled(boolean value) {
        load();
        callEchoCancellation = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("call_echo_cancellation", value).apply();
        }
        postCallSettingsChanged();
    }

    public static boolean isCallAutoGainControlEnabled() {
        load();
        return callAutoGainControl;
    }

    public static void setCallAutoGainControlEnabled(boolean value) {
        load();
        callAutoGainControl = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("call_auto_gain_control", value).apply();
        }
        postCallSettingsChanged();
    }

    public static int normalizeCallStunMarkingMode(int mode) {
        if (mode == CALL_STUN_ON || mode == CALL_STUN_OFF) {
            return mode;
        }
        return CALL_STUN_AUTO;
    }

    public static int getCallStunMarkingMode() {
        load();
        return normalizeCallStunMarkingMode(callStunMarkingMode);
    }

    public static void setCallStunMarkingMode(int mode) {
        load();
        int normalized = normalizeCallStunMarkingMode(mode);
        if (callStunMarkingMode == normalized) {
            return;
        }
        callStunMarkingMode = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("call_stun_marking_mode", normalized).apply();
        }
        postCallSettingsChanged();
    }

    public static boolean resolveCallEnableStunMarking(boolean serverDefault) {
        int mode = getCallStunMarkingMode();
        if (mode == CALL_STUN_ON) {
            return true;
        }
        if (mode == CALL_STUN_OFF) {
            return false;
        }
        return serverDefault;
    }

    public static int normalizeCallTimeoutBoostSec(int seconds) {
        if (seconds <= 0) {
            return 0;
        }
        return Math.min(30, seconds);
    }

    public static int getCallTimeoutBoostSec() {
        load();
        return normalizeCallTimeoutBoostSec(callTimeoutBoostSec);
    }

    public static void setCallTimeoutBoostSec(int seconds) {
        load();
        int normalized = normalizeCallTimeoutBoostSec(seconds);
        if (callTimeoutBoostSec == normalized) {
            return;
        }
        callTimeoutBoostSec = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("call_timeout_boost_sec", normalized).apply();
        }
        postCallSettingsChanged();
    }

    public static int normalizeCallConfirmMode(int mode) {
        if (mode == CALL_CONFIRM_ALL || mode == CALL_CONFIRM_VIDEO_ONLY) {
            return mode;
        }
        return CALL_CONFIRM_OFF;
    }

    public static int getCallConfirmMode() {
        load();
        return normalizeCallConfirmMode(callConfirmMode);
    }

    public static void setCallConfirmMode(int mode) {
        load();
        int normalized = normalizeCallConfirmMode(mode);
        boolean legacy = normalized != CALL_CONFIRM_OFF;
        if (callConfirmMode == normalized && callConfirmOutgoing == legacy) {
            return;
        }
        callConfirmMode = normalized;
        callConfirmOutgoing = legacy;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putInt("call_confirm_mode", normalized)
                    .putBoolean("call_confirm_outgoing", legacy)
                    .apply();
        }
        postCallSettingsChanged();
    }

    public static boolean isCallConfirmOutgoingEnabled() {
        load();
        return callConfirmMode != CALL_CONFIRM_OFF || callConfirmOutgoing;
    }

    public static boolean shouldConfirmOutgoingCall(boolean isVideoCall) {
        int mode = getCallConfirmMode();
        if (mode == CALL_CONFIRM_ALL) {
            return true;
        }
        if (mode == CALL_CONFIRM_VIDEO_ONLY) {
            return isVideoCall;
        }
        return false;
    }

    public static void setCallConfirmOutgoingEnabled(boolean value) {
        setCallConfirmMode(value ? CALL_CONFIRM_ALL : CALL_CONFIRM_OFF);
    }

    public static boolean isCallConfirmGroupEnabled() {
        load();
        return callConfirmGroup;
    }

    public static void setCallConfirmGroupEnabled(boolean value) {
        load();
        if (callConfirmGroup == value) {
            return;
        }
        callConfirmGroup = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("call_confirm_group", value).apply();
        }
        postCallSettingsChanged();
    }

    public static boolean isCallGroupStartMutedEnabled() {
        load();
        return callGroupStartMuted;
    }

    public static void setCallGroupStartMutedEnabled(boolean value) {
        load();
        callGroupStartMuted = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("call_group_start_muted", value).apply();
        }
        postCallSettingsChanged();
    }

    public static int detectActiveCallPreset() {
        load();
        if (voipProxyEnabled
                && miniAppsProxyEnabled
                && MASQUE_TRANSPORT_AUTO.equals(masqueTransportPolicy)
                && masqueChromeFingerprint
                && MASQUE_CC_CUBIC.equals(masqueCongestionControl)
                && MASQUE_IP_AUTO.equals(masqueIpPolicy)
                && masqueMtu == MASQUE_MTU_DEFAULT
                && masquePrewarmOnCall
                && callAudioQuality == CALL_AUDIO_QUALITY_HD
                && callAudioCustomKbps == 0
                && callVideoQuality == CALL_VIDEO_QUALITY_HD
                && callVideoCustomKbps == 0
                && callStunMarkingMode == CALL_STUN_AUTO
                && callTimeoutBoostSec == 10) {
            return CALL_PRESET_BALANCED;
        }
        if (voipProxyEnabled
                && miniAppsProxyEnabled
                && MASQUE_TRANSPORT_HTTP2.equals(masqueTransportPolicy)
                && masqueChromeFingerprint
                && MASQUE_CC_CUBIC.equals(masqueCongestionControl)
                && MASQUE_IP_PREFER_IPV4.equals(masqueIpPolicy)
                && masqueMtu == MASQUE_MTU_DEFAULT
                && masquePrewarmOnCall
                && callAudioQuality == CALL_AUDIO_QUALITY_HD
                && callAudioCustomKbps == 0
                && callVideoQuality == CALL_VIDEO_QUALITY_STANDARD
                && callVideoCustomKbps == 0
                && callStunMarkingMode == CALL_STUN_OFF
                && callTimeoutBoostSec == 10) {
            return CALL_PRESET_STRICT_DPI;
        }
        if (voipProxyEnabled
                && MASQUE_TRANSPORT_AUTO.equals(masqueTransportPolicy)
                && masqueChromeFingerprint
                && MASQUE_CC_CUBIC.equals(masqueCongestionControl)
                && MASQUE_IP_AUTO.equals(masqueIpPolicy)
                && masqueMtu == MASQUE_MTU_DEFAULT
                && masquePrewarmOnCall
                && callAudioQuality == CALL_AUDIO_QUALITY_STUDIO
                && callAudioCustomKbps == 0
                && callVideoQuality == CALL_VIDEO_QUALITY_HD
                && callVideoCustomKbps == 4000
                && callNoiseSuppression
                && callEchoCancellation
                && callAutoGainControl
                && callTimeoutBoostSec == 10) {
            return CALL_PRESET_MAX_QUALITY;
        }
        if (voipProxyEnabled
                && MASQUE_TRANSPORT_AUTO.equals(masqueTransportPolicy)
                && MASQUE_CC_CUBIC.equals(masqueCongestionControl)
                && masqueMtu == MASQUE_MTU_DEFAULT
                && !masquePrewarmOnCall
                && callAudioQuality == CALL_AUDIO_QUALITY_ECO
                && callAudioCustomKbps == 0
                && callVideoQuality == CALL_VIDEO_QUALITY_ECO
                && callVideoCustomKbps == 0) {
            return CALL_PRESET_ECO;
        }
        return CALL_PRESET_CUSTOM;
    }

    public static void applyCallPreset(int preset) {
        load();
        boolean prevNeedsEngineRestart;
        String prevTransport = masqueTransportPolicy;
        boolean prevFp = masqueChromeFingerprint;
        String prevCc = masqueCongestionControl;
        String prevIp = masqueIpPolicy;
        int prevMtu = masqueMtu;
        boolean prevMiniApps = miniAppsProxyEnabled;
        boolean prevVoipProxy = voipProxyEnabled;

        if (preset == CALL_PRESET_STRICT_DPI) {
            voipProxyEnabled = true;
            miniAppsProxyEnabled = true;
            masqueTransportPolicy = MASQUE_TRANSPORT_HTTP2;
            masqueChromeFingerprint = true;
            masqueCongestionControl = MASQUE_CC_CUBIC;
            masqueIpPolicy = MASQUE_IP_PREFER_IPV4;
            masqueMtu = MASQUE_MTU_DEFAULT;
            masquePrewarmOnCall = true;
            callAudioQuality = CALL_AUDIO_QUALITY_HD;
            callAudioCustomKbps = 0;
            callVideoQuality = CALL_VIDEO_QUALITY_STANDARD;
            callVideoCustomKbps = 0;
            callStunMarkingMode = CALL_STUN_OFF;
            callTimeoutBoostSec = 10;
        } else if (preset == CALL_PRESET_MAX_QUALITY) {
            voipProxyEnabled = true;
            miniAppsProxyEnabled = true;
            masqueTransportPolicy = MASQUE_TRANSPORT_AUTO;
            masqueChromeFingerprint = true;
            masqueCongestionControl = MASQUE_CC_CUBIC;
            masqueIpPolicy = MASQUE_IP_AUTO;
            masqueMtu = MASQUE_MTU_DEFAULT;
            masquePrewarmOnCall = true;
            callAudioQuality = CALL_AUDIO_QUALITY_STUDIO;
            callAudioCustomKbps = 0;
            callVideoQuality = CALL_VIDEO_QUALITY_HD;
            callVideoCustomKbps = 4000;
            callNoiseSuppression = true;
            callEchoCancellation = true;
            callAutoGainControl = true;
            callStunMarkingMode = CALL_STUN_AUTO;
            callTimeoutBoostSec = 10;
        } else if (preset == CALL_PRESET_ECO) {
            voipProxyEnabled = true;
            miniAppsProxyEnabled = true;
            masqueTransportPolicy = MASQUE_TRANSPORT_AUTO;
            masqueChromeFingerprint = true;
            masqueCongestionControl = MASQUE_CC_CUBIC;
            masqueIpPolicy = MASQUE_IP_AUTO;
            masqueMtu = MASQUE_MTU_DEFAULT;
            masquePrewarmOnCall = false;
            callAudioQuality = CALL_AUDIO_QUALITY_ECO;
            callAudioCustomKbps = 0;
            callVideoQuality = CALL_VIDEO_QUALITY_ECO;
            callVideoCustomKbps = 0;
            callStunMarkingMode = CALL_STUN_AUTO;
            callTimeoutBoostSec = 0;
        } else {
            voipProxyEnabled = true;
            miniAppsProxyEnabled = true;
            masqueTransportPolicy = MASQUE_TRANSPORT_AUTO;
            masqueChromeFingerprint = true;
            masqueCongestionControl = MASQUE_CC_CUBIC;
            masqueIpPolicy = MASQUE_IP_AUTO;
            masqueMtu = MASQUE_MTU_DEFAULT;
            masquePrewarmOnCall = true;
            callAudioQuality = CALL_AUDIO_QUALITY_HD;
            callAudioCustomKbps = 0;
            callVideoQuality = CALL_VIDEO_QUALITY_HD;
            callVideoCustomKbps = 0;
            callNoiseSuppression = true;
            callEchoCancellation = true;
            callAutoGainControl = true;
            callStunMarkingMode = CALL_STUN_AUTO;
            callTimeoutBoostSec = 10;
        }

        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putBoolean("voip_proxy_enabled", voipProxyEnabled)
                    .putBoolean("mini_apps_proxy_enabled", miniAppsProxyEnabled)
                    .putString("masque_transport_policy", masqueTransportPolicy)
                    .putBoolean("masque_chrome_fingerprint", masqueChromeFingerprint)
                    .putString("masque_congestion_control", masqueCongestionControl)
                    .putString("masque_ip_policy", masqueIpPolicy)
                    .putInt("masque_mtu", masqueMtu)
                    .putBoolean("masque_prewarm_on_call", masquePrewarmOnCall)
                    .putInt("call_audio_quality", callAudioQuality)
                    .putInt("call_audio_custom_kbps", callAudioCustomKbps)
                    .putInt("call_video_quality", callVideoQuality)
                    .putInt("call_video_custom_kbps", callVideoCustomKbps)
                    .putBoolean("call_noise_suppression", callNoiseSuppression)
                    .putBoolean("call_echo_cancellation", callEchoCancellation)
                    .putBoolean("call_auto_gain_control", callAutoGainControl)
                    .putInt("call_stun_marking_mode", callStunMarkingMode)
                    .putInt("call_timeout_boost_sec", callTimeoutBoostSec)
                    .apply();
        }
        prevNeedsEngineRestart = !prevTransport.equals(masqueTransportPolicy)
                || prevFp != masqueChromeFingerprint
                || !prevCc.equals(masqueCongestionControl)
                || !prevIp.equals(masqueIpPolicy)
                || prevMtu != masqueMtu;
        if (prevNeedsEngineRestart) {
            org.telegram.messenger.mirrly.masque.MasqueProxyController.applyConfigAndRestartIfRunningAsync(ApplicationLoader.applicationContext);
        } else if (prevVoipProxy != voipProxyEnabled) {
            org.telegram.messenger.mirrly.masque.MasqueProxyController.reconcileAsync(ApplicationLoader.applicationContext);
        }
        if (prevMiniApps != miniAppsProxyEnabled) {
            org.telegram.messenger.mirrly.voip.MiniAppsProxyController.reconcile(ApplicationLoader.applicationContext);
        }
        postCallSettingsChanged();
    }

    public static void resetCallsToDefaults() {
        load();
        masqueCustomSni = "";
        masqueSocksPort = 0;
        masqueHttpPort = 0;
        masqueAlwaysActive = false;
        masqueKeepWarm = false;
        masqueAutoReconnectNetwork = true;
        masqueIdleGraceSeconds = 25;
        masqueSetupDismissed = false;
        callConfirmMode = CALL_CONFIRM_OFF;
        callConfirmOutgoing = false;
        callConfirmGroup = false;
        callGroupStartMuted = false;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putString("masque_custom_sni", "")
                    .putInt("masque_socks_port", 0)
                    .putInt("masque_http_port", 0)
                    .putBoolean("masque_always_active", false)
                    .putBoolean("masque_keep_warm", false)
                    .putBoolean("masque_auto_reconnect_network", true)
                    .putInt("masque_idle_grace_sec", 25)
                    .putBoolean("masque_setup_dismissed", false)
                    .putInt("call_confirm_mode", CALL_CONFIRM_OFF)
                    .putBoolean("call_confirm_outgoing", false)
                    .putBoolean("call_confirm_group", false)
                    .putBoolean("call_group_start_muted", false)
                    .apply();
            org.telegram.messenger.voip.CallAudioDevice.setDebugOverride("");
            org.telegram.messenger.voip.GroupCallEngine.setDebugOverride("");
            SharedPreferences mainPrefs = org.telegram.messenger.MessagesController.getGlobalMainSettings();
            if (org.telegram.messenger.SharedConfig.disableVoiceAudioEffects) {
                org.telegram.messenger.SharedConfig.toggleDisableVoiceAudioEffects();
            }
            mainPrefs.edit().remove("VoipDataSaving").putBoolean("noise_supression", true).apply();
            org.telegram.messenger.SharedConfig.noiseSupression = true;
        }
        applyCallPreset(CALL_PRESET_MAX_QUALITY);
    }

    public static String buildVoipCustomParametersJson(String serverCustomParameters) {
        return buildVoipCustomParametersJson(serverCustomParameters, isVoipProxyEffective());
    }

    public static String buildVoipCustomParametersJson(String serverCustomParameters, boolean masqueAttached) {
        load();
        org.json.JSONObject obj = null;
        if (serverCustomParameters != null && !serverCustomParameters.trim().isEmpty()) {
            try {
                obj = new org.json.JSONObject(serverCustomParameters);
            } catch (Throwable ignore) {
            }
        }
        if (obj == null) {
            obj = new org.json.JSONObject();
        }
        try {
            if (masqueAttached) {
                obj.put("network_use_mtproto", false);
            }
            int audioKbps = getCallAudioBitrateKbps();
            obj.put("mirrly_audio_bitrate_kbps", audioKbps);
            obj.put("mirrly_video_bitrate_kbps", getCallVideoBitrateKbps());
            obj.put("mirrly_enable_ns", callNoiseSuppression);
            obj.put("mirrly_enable_aec", callEchoCancellation);
            obj.put("mirrly_enable_agc", callAutoGainControl);
            if (audioKbps >= 96) {
                obj.put("audio_dred", false);
            }
        } catch (Throwable ignore) {
        }
        return obj.toString();
    }

    public static void postCallSettingsChanged() {
        AndroidUtilities.runOnUIThread(() -> {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyCallSettingsChanged);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
        });
    }

    public static void setAutoPilotMode(int mode) {
        load();
        int clamped = Math.max(0, Math.min(2, mode));
        boolean fullAuto = (clamped == 1);
        autoPilotMode = clamped;
        autoPilotEnabled = fullAuto;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putInt("mirrly_auto_pilot_mode", clamped)
                    .putBoolean("mirrly_auto_pilot_enabled", fullAuto)
                    .apply();
        }
        MirrlyEngineController.setAutoPilotMode(clamped);
        if (!fullAuto) {
            MirrlyEngineController.cancelAutoCalibration();
            MirrlyEngineController.applyManualSettingsToEngineAsync();
        } else if (dualTransportEnabled) {
            setDualTransportEnabled(false);
        }
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        );
    }

    public static boolean isAutoPilotActive() {
        load();
        return autoPilotMode != 0;
    }

    public static boolean isFullAutoPilot() {
        load();
        return autoPilotMode == 1;
    }

    public static void setAutoPilotEnabled(boolean value) {
        setAutoPilotMode(value ? 1 : 0);
    }

    public static void applyCalibratedProfileJson(String statusJson) {
        applyCalibratedProfileJson(statusJson, true);
    }

    public static boolean areManualSettingsModifiedFromDefaults() {
        load();
        return tlsEnabled
                || !tlsClientHelloSplit
                || !tlsSplitAllDomains
                || !"sni_mid".equals(tlsSplitMode)
                || tlsSplitDelayMs != 5
                || tlsRecordFragment
                || tlsRecordPadding
                || (tlsFingerprint != null && !tlsFingerprint.isEmpty() && !"chrome".equals(tlsFingerprint))
                || !flowsealPerDcEnabled
                || !wsHttpFallback
                || !socks5SafeMediaHandshake
                || !mediaCdnStripe
                || mediaGatewayMode != MEDIA_GATEWAY_DEFAULT
                || (dohMode != null && !dohMode.isEmpty() && !"auto".equals(dohMode))
                || tcpMssBytes != 0
                || !tcpNodelay
                || !socks5Optimistic
                || socketRecvBuf != 0
                || socketSendBuf != 0
                || socketBufferCeiling != 1048576
                || mtprotoPoolSize != 2
                || zombiePoolMaxAgeSecs != 180
                || !dialThrottling
                || !adaptiveQos
                || websocketKeepAliveSeconds != 60
                || (ipFamilyPreference != null && !ipFamilyPreference.isEmpty() && !"DUAL_STACK".equals(ipFamilyPreference))
                || happyEyeballsDelayMs != 0
                || forceCellularProfile;
    }

    public static void applyDeveloperNetworkDefaultsFields() {
        tlsEnabled = false;
        tlsClientHelloSplit = true;
        tlsSplitAllDomains = true;
        tlsSplitMode = "sni_mid";
        tlsSplitDelayMs = 5;
        tlsRecordFragment = false;
        tlsRecordPadding = false;
        tlsFingerprint = "chrome";
        flowsealPerDcEnabled = true;
        wsHttpFallback = true;
        socks5SafeMediaHandshake = true;
        mediaCdnStripe = true;
        mediaGatewayMode = MEDIA_GATEWAY_DEFAULT;
        dohMode = "auto";
        tcpMssBytes = 0;
        tcpNodelay = true;
        socks5Optimistic = true;
        socketRecvBuf = 0;
        socketSendBuf = 0;
        socketBufferCeiling = 1048576;
        mtprotoPoolSize = 2;
        zombiePoolMaxAgeSecs = 180;
        dialThrottling = true;
        adaptiveQos = true;
        websocketKeepAliveSeconds = 60;
        ipFamilyPreference = "DUAL_STACK";
        happyEyeballsDelayMs = 0;
        forceCellularProfile = false;
    }

    public static void applyDeveloperNetworkDefaultsAndRestart() {
        load();
        applyDeveloperNetworkDefaultsFields();
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putBoolean("tls_enabled", false)
                    .putBoolean("tls_client_hello_split", true)
                    .putBoolean("media_tls_split_all_domains", true)
                    .putString("tls_split_mode", "sni_mid")
                    .putInt("tls_split_delay_ms", 5)
                    .putBoolean("tls_record_fragment", false)
                    .putBoolean("tls_record_padding", false)
                    .putString("tls_fingerprint", "chrome")
                    .putBoolean("flowseal_per_dc_enabled", true)
                    .putBoolean("media_ws_http_fallback", true)
                    .putBoolean("media_socks5_safe_handshake", true)
                    .putBoolean("media_cdn_stripe", true)
                    .putInt("media_gateway_mode", MEDIA_GATEWAY_DEFAULT)
                    .putString("doh_mode", "auto")
                    .putInt("tcp_mss_bytes", 0)
                    .putBoolean("tcp_nodelay", true)
                    .putBoolean("socks5_optimistic", true)
                    .putInt("socket_recv_buf", 0)
                    .putInt("socket_send_buf", 0)
                    .putInt("socket_buffer_ceiling", 1048576)
                    .putInt("mtproto_pool_size", 2)
                    .putInt("zombie_pool_max_age_secs", 180)
                    .putBoolean("dial_throttling", true)
                    .putBoolean("adaptive_qos", true)
                    .putInt("websocket_keep_alive_seconds", 60)
                    .putString("ip_family_preference", "DUAL_STACK")
                    .putInt("happy_eyeballs_delay_ms", 0)
                    .putBoolean("force_cellular_profile", false)
                    .apply();
        }
        MirrlyEngineController.hardRestartCurrentProxyAsync("developer_defaults_fallback");
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        );
    }

    public static void applyCalibratedProfileJson(String statusJson, boolean syncToEngine) {
        if (TextUtils.isEmpty(statusJson)) {
            return;
        }
        load();
        try {
            org.json.JSONObject root = new org.json.JSONObject(statusJson);
            String state = root.optString("state", "");
            if (!"completed".equals(state)
                    && !"cached_ready".equals(state)
                    && !"timed_out_partial_started".equals(state)) {
                return;
            }
            org.json.JSONObject profile = root.optJSONObject("applied_profile");
            if (profile == null) {
                return;
            }
            // Keep manual user parameters cleanly separated from calibrated Auto-Pilot profiles:
            // update telemetry/diagnosis readback only; engine applies calibrated knobs atomically
            // via hardRestartWithStagedProfileAsync when appropriate.
            String nextDohProv = profile.optString("doh_provider_used", dohProviderUsed);
            int nextQosLevel = Math.max(0, Math.min(2, profile.optInt("qos_level", qosLevel)));
            String nextQosReason = profile.optString("adaptive_qos_trigger_reason", adaptiveQosTriggerReason);
            int nextTempTenths = profile.optInt("device_temp_tenths_c", deviceTempTenthsC);
            int nextCurrentMa = Math.max(0, profile.optInt("current_draw_ma", currentDrawMa));
            int nextHeatRate = profile.optInt("heat_rate_tenths_per_min", heatRateTenthsPerMin);
            String nextDiagCode = profile.optString("diagnosis_code", "OK");
            String nextDiagDetail = profile.optString("diagnosis_detail", "");
            boolean nextTspu16kb = profile.optBoolean("tspu_16kb_detected", false);
            long nextGoodputKbps = Math.max(0L, profile.optLong("goodput_kbps", 0L));
            boolean nextRuOk = profile.optBoolean("ru_whitelist_probes_ok", true);

            dohProviderUsed = nextDohProv;
            qosLevel = nextQosLevel;
            adaptiveQosTriggerReason = nextQosReason;
            deviceTempTenthsC = nextTempTenths;
            currentDrawMa = nextCurrentMa;
            heatRateTenthsPerMin = nextHeatRate;
            autoPilotDiagnosisCode = nextDiagCode;
            autoPilotDiagnosisDetail = nextDiagDetail;
            tspu16kbDetected = nextTspu16kb;
            goodputKbps = nextGoodputKbps;
            ruWhitelistProbesOk = nextRuOk;

            if (ApplicationLoader.applicationContext != null) {
                getPrefs().edit()
                        .putString("doh_provider_used", nextDohProv)
                        .putInt("autopilot_qos_level", nextQosLevel)
                        .putString("autopilot_qos_reason", nextQosReason)
                        .putInt("autopilot_device_temp_tenths_c", nextTempTenths)
                        .putInt("autopilot_current_draw_ma", nextCurrentMa)
                        .putInt("autopilot_heat_rate_tenths_per_min", nextHeatRate)
                        .putString("autopilot_diagnosis_code", nextDiagCode)
                        .putString("autopilot_diagnosis_detail", nextDiagDetail)
                        .putBoolean("autopilot_tspu_16kb", nextTspu16kb)
                        .putLong("autopilot_goodput_kbps", nextGoodputKbps)
                        .putBoolean("autopilot_ru_whitelist_ok", nextRuOk)
                        .apply();
            }
            AndroidUtilities.runOnUIThread(() -> {
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyProxyDiagnosticsChanged);
            });
        } catch (Throwable ignore) {
        }
    }

    /**
     * Adaptive download concurrency cap for {@link org.telegram.messenger.FileLoadOperation}.
     * Returns &gt; 0 when Auto-Pilot detects TSPU 16 KB throttling or degraded/rate-limited route,
     * or 0 when default client concurrency should be used.
     */
    public static int getAdaptiveMediaConcurrencyLimit() {
        return getAdaptiveMediaConcurrencyLimit(org.telegram.messenger.SharedConfig.isProxyEnabled());
    }

    public static int getAdaptiveMediaConcurrencyLimit(boolean proxyActive) {
        load();
        if ((!autoPilotEnabled && autoPilotMode != 2) || !proxyActive) {
            return 0;
        }
        if (tspu16kbDetected
                || "TSPU_CDN_THROTTLED".equals(autoPilotDiagnosisCode)
                || "DEGRADED_OR_RATE_LIMITED".equals(autoPilotDiagnosisCode)
                || "REGIONAL_WHITELIST".equals(autoPilotDiagnosisCode)
                || (adaptiveQos && qosLevel >= 2)) {
            return 1;
        }
        if (adaptiveQos && qosLevel == 1) {
            return 2;
        }
        return 0;
    }

    public static void setTlsClientHelloSplit(boolean value) {
        tlsClientHelloSplit = value;
        getPrefs().edit().putBoolean("tls_client_hello_split", value).apply();
        MirrlyEngineController.applyTlsSplit(value);
    }

    public static boolean isNetworkDefaultsNoticePending() {
        load();
        return networkDefaultsNoticePending;
    }

    public static boolean isNetworkDefaultsUserDeclined() {
        load();
        return networkDefaultsUserDeclined;
    }

    public static void acceptNetworkDefaultsNotice() {
        load();
        networkDefaultsNoticePending = false;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putString(KEY_NETWORK_DEFAULTS_NOTICE_STATE_V1, MirrlyNetworkDefaultsPolicy.STATE_ACCEPTED)
                    .remove(KEY_NETWORK_DEFAULTS_BACKUP_V1)
                    .apply();
        }
    }

    public static void declineAndRevertNetworkDefaultsNotice() {
        load();
        MirrlyNetworkDefaultsPolicy.Snapshot snapshot = MirrlyNetworkDefaultsPolicy.Snapshot.deserialize(
                ApplicationLoader.applicationContext != null
                        ? getPrefs().getString(KEY_NETWORK_DEFAULTS_BACKUP_V1, null)
                        : null
        );
        flowsealPerDcEnabled = snapshot.flowsealPerDcEnabled;
        forceCellularProfile = snapshot.forceCellularProfile;
        tlsSplitAllDomains = snapshot.tlsSplitAllDomains;
        wsHttpFallback = snapshot.wsHttpFallback;
        socks5SafeMediaHandshake = snapshot.socks5SafeMediaHandshake;
        mediaCdnStripe = snapshot.mediaCdnStripe;
        networkDefaultsNoticePending = false;
        networkDefaultsUserDeclined = true;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putBoolean("flowseal_per_dc_enabled", snapshot.flowsealPerDcEnabled)
                    .putBoolean("force_cellular_profile", snapshot.forceCellularProfile)
                    .putBoolean("media_tls_split_all_domains", snapshot.tlsSplitAllDomains)
                    .putBoolean("media_ws_http_fallback", snapshot.wsHttpFallback)
                    .putBoolean("media_socks5_safe_handshake", snapshot.socks5SafeMediaHandshake)
                    .putBoolean("media_cdn_stripe", snapshot.mediaCdnStripe)
                    .putString(KEY_NETWORK_DEFAULTS_NOTICE_STATE_V1, MirrlyNetworkDefaultsPolicy.STATE_DECLINED)
                    .putBoolean(KEY_NETWORK_DEFAULTS_USER_DECLINED_V1, true)
                    .remove(KEY_NETWORK_DEFAULTS_BACKUP_V1)
                    .commit();
        }
        MirrlyEngineController.applyFlowsealPerDcEnabled(snapshot.flowsealPerDcEnabled);
        MirrlyEngineController.applyTlsSplitAllDomains(snapshot.tlsSplitAllDomains);
        MirrlyEngineController.applyWsHttpFallback(snapshot.wsHttpFallback);
        MirrlyEngineController.applySocks5SafeMediaHandshake(snapshot.socks5SafeMediaHandshake);
        MirrlyEngineController.applyMediaCdnStripe(snapshot.mediaCdnStripe);
        if (ApplicationLoader.applicationContext == null
                || (!getPrefs().contains("mirrly_auto_pilot_enabled") && !getPrefs().contains("mirrly_auto_pilot_mode"))) {
            autoPilotMode = 0;
            autoPilotEnabled = false;
            MirrlyEngineController.setAutoPilotMode(0);
        }
        MirrlyEngineController.forceNotifyNetworkState();
        MirrlyEngineController.softReconnect();
        MirrlyDatacenterController.invalidateCache();
        try {
            org.telegram.tgnet.ConnectionsManager.getInstance(org.telegram.messenger.UserConfig.selectedAccount).resumeNetworkMaybe();
        } catch (Throwable ignore) {
        }
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        );
    }

    public static void setFlowsealPerDcEnabled(boolean value) {
        flowsealPerDcEnabled = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("flowseal_per_dc_enabled", value).apply();
        }
        MirrlyEngineController.applyFlowsealPerDcEnabled(value);
        MirrlyEngineController.softReconnect();
        MirrlyDatacenterController.invalidateCache();
        try {
            org.telegram.tgnet.ConnectionsManager.getInstance(org.telegram.messenger.UserConfig.selectedAccount).resumeNetworkMaybe();
        } catch (Throwable ignore) {
        }
        org.telegram.messenger.AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        );
    }

    public static int normalizeMediaGatewayMode(int mode) {
        if (mode == MEDIA_GATEWAY_FLOWSEAL_220 || mode == MEDIA_GATEWAY_PASSTHROUGH) {
            return mode;
        }
        return MEDIA_GATEWAY_DEFAULT;
    }

    public static void setTlsSplitAllDomains(boolean value) {
        load();
        tlsSplitAllDomains = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("media_tls_split_all_domains", value).apply();
        }
        MirrlyEngineController.applyTlsSplitAllDomains(value);
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        );
    }

    public static void setWsHttpFallback(boolean value) {
        load();
        wsHttpFallback = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("media_ws_http_fallback", value).apply();
        }
        MirrlyEngineController.applyWsHttpFallback(value);
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        );
    }

    public static void setMediaGatewayMode(int mode) {
        load();
        int clamped = normalizeMediaGatewayMode(mode);
        mediaGatewayMode = clamped;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("media_gateway_mode", clamped).apply();
        }
        MirrlyEngineController.applyMediaGatewayMode(clamped);
        try {
            org.telegram.tgnet.ConnectionsManager.getInstance(org.telegram.messenger.UserConfig.selectedAccount).resumeNetworkMaybe();
        } catch (Throwable ignore) {
        }
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        );
    }

    public static void setSocks5SafeMediaHandshake(boolean value) {
        load();
        socks5SafeMediaHandshake = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("media_socks5_safe_handshake", value).apply();
        }
        MirrlyEngineController.applySocks5SafeMediaHandshake(value);
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        );
    }

    public static void setMediaCdnStripe(boolean value) {
        load();
        mediaCdnStripe = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("media_cdn_stripe", value).apply();
        }
        MirrlyEngineController.applyMediaCdnStripe(value);
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        );
    }

    public static int getActiveMediaRescueCount() {
        load();
        int count = 0;
        if (tlsSplitAllDomains) count++;
        if (wsHttpFallback) count++;
        if (mediaGatewayMode != MEDIA_GATEWAY_DEFAULT) count++;
        if (socks5SafeMediaHandshake) count++;
        if (mediaCdnStripe) count++;
        return count;
    }

    public static boolean isMediaRescueAtDefaults() {
        load();
        return tlsSplitAllDomains
                && wsHttpFallback
                && normalizeMediaGatewayMode(mediaGatewayMode) == MEDIA_GATEWAY_DEFAULT
                && socks5SafeMediaHandshake
                && mediaCdnStripe;
    }

    public static void resetMediaRescueDefaults() {
        load();
        tlsSplitAllDomains = true;
        wsHttpFallback = true;
        mediaGatewayMode = MEDIA_GATEWAY_DEFAULT;
        socks5SafeMediaHandshake = true;
        mediaCdnStripe = true;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putBoolean("media_tls_split_all_domains", true)
                    .putBoolean("media_ws_http_fallback", true)
                    .putInt("media_gateway_mode", MEDIA_GATEWAY_DEFAULT)
                    .putBoolean("media_socks5_safe_handshake", true)
                    .putBoolean("media_cdn_stripe", true)
                    .apply();
        }
        MirrlyEngineController.applyTlsSplitAllDomains(true);
        MirrlyEngineController.applyWsHttpFallback(true);
        MirrlyEngineController.applyMediaGatewayMode(MEDIA_GATEWAY_DEFAULT);
        MirrlyEngineController.applySocks5SafeMediaHandshake(true);
        MirrlyEngineController.applyMediaCdnStripe(true);
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        );
    }

    public static String sanitizeWorkerDomain(String domain) {
        if (domain == null) {
            return "";
        }
        String sanitized = domain.replaceAll("[\\r\\n\\t\\p{Cntrl}]", "").trim();
        if (sanitized.regionMatches(true, 0, "https://", 0, 8)) {
            sanitized = sanitized.substring(8);
        } else if (sanitized.regionMatches(true, 0, "http://", 0, 7)) {
            sanitized = sanitized.substring(7);
        }
        int cut = -1;
        for (int i = 0; i < sanitized.length(); i++) {
            char c = sanitized.charAt(i);
            if (c == '/' || c == '?' || c == '#' || Character.isWhitespace(c)) {
                cut = i;
                break;
            }
        }
        if (cut >= 0) {
            sanitized = sanitized.substring(0, cut);
        }
        if (sanitized.indexOf('@') >= 0) {
            return "";
        }
        while (sanitized.endsWith(".")) {
            sanitized = sanitized.substring(0, sanitized.length() - 1);
        }
        return sanitized.toLowerCase(java.util.Locale.US);
    }

    public static void setWorkerDomain(String domain) {
        workerDomain = sanitizeWorkerDomain(domain);
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("worker_domain", workerDomain).apply();
            MirrlyEngineController.nativeSetCfProxyConfig(cfProxyEnabled ? workerDomain : "", "");
        }
    }

    public static void setCfProxyEnabled(boolean enabled) {
        cfProxyEnabled = enabled;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("cf_proxy_enabled", enabled).apply();
            MirrlyEngineController.nativeSetCfProxyConfig(enabled ? sanitizeWorkerDomain(workerDomain) : "", "");
        }
    }

    public static synchronized String getOrCreateMtprotoSecret(String generatedFallback) {
        load();
        if (!TextUtils.isEmpty(mtprotoSecret) && mtprotoSecret.length() >= 32) {
            return mtprotoSecret;
        }
        String secret = generatedFallback;
        if (TextUtils.isEmpty(secret)) {
            secret = "ee0123456789abcdef0123456789abcdef7777772e676f6f676c652e636f6d";
        }
        mtprotoSecret = secret;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("mtproto_secret", secret).apply();
        }
        return mtprotoSecret;
    }

    public static String extractSecretCore32(String secret) {
        if (TextUtils.isEmpty(secret)) {
            return "0123456789abcdef0123456789abcdef";
        }
        String trimmed = secret.trim().toLowerCase(java.util.Locale.US);
        if ((trimmed.startsWith("ee") || trimmed.startsWith("dd")) && trimmed.length() >= 34) {
            return trimmed.substring(2, 34);
        }
        if (trimmed.length() >= 32) {
            return trimmed.substring(0, 32);
        }
        return "0123456789abcdef0123456789abcdef";
    }

    public static synchronized String getEffectiveMtprotoSecret(String generatedFallback) {
        String baseSecret = getOrCreateMtprotoSecret(generatedFallback);
        return "dd" + extractSecretCore32(baseSecret);
    }

    private static int normalizeDeletedAlphaPercent(int percent) {
        return Math.max(15, Math.min(100, percent));
    }

    private static int normalizeDeletedLocalPolicy(int policy) {
        return policy == DELETED_LOCAL_POLICY_ALWAYS_KEEP ? DELETED_LOCAL_POLICY_ALWAYS_KEEP : DELETED_LOCAL_POLICY_ASK;
    }

    public static boolean isSaveDeletedMessages() {
        load();
        return saveDeletedMessages;
    }

    public static void setSaveDeletedMessages(boolean value) {
        load();
        if (saveDeletedMessages == value) {
            return;
        }
        saveDeletedMessages = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("save_deleted_messages", value).apply();
        }
        AndroidUtilities.runOnUIThread(() -> {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyDeletedAppearanceChanged);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyDeletedDidUpdate);
        });
    }

    public static int getDeletedMessageAlphaPercent() {
        load();
        return normalizeDeletedAlphaPercent(deletedMessageAlphaPercent);
    }

    public static float getDeletedMessageAlphaFactor() {
        return getDeletedMessageAlphaPercent() / 100.0f;
    }

    public static void setDeletedMessageAlphaPercent(int percent, boolean save) {
        load();
        int normalized = normalizeDeletedAlphaPercent(percent);
        boolean changed = deletedMessageAlphaPercent != normalized;
        deletedMessageAlphaPercent = normalized;
        if (save && ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("deleted_message_alpha_percent", normalized).apply();
        }
        if (changed) {
            AndroidUtilities.runOnUIThread(() ->
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyDeletedAppearanceChanged)
            );
        }
    }

    public static void setDeletedMessageAlphaPercent(int percent) {
        setDeletedMessageAlphaPercent(percent, true);
    }

    public static boolean isDeletedTrashIconEnabled() {
        load();
        return deletedTrashIconEnabled;
    }

    public static void setDeletedTrashIconEnabled(boolean enabled) {
        load();
        if (deletedTrashIconEnabled == enabled) {
            return;
        }
        deletedTrashIconEnabled = enabled;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("deleted_trash_icon_enabled", enabled).apply();
        }
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyDeletedAppearanceChanged)
        );
    }

    public static int getDeletedTrashIconColor() {
        load();
        return deletedTrashIconColor;
    }

    public static int getEffectiveDeletedTrashIconColor() {
        int c = getDeletedTrashIconColor();
        return c != 0 ? c : DEFAULT_DELETED_TRASH_COLOR;
    }

    public static boolean isDeletedTrashCustomColor() {
        return getDeletedTrashIconColor() != 0;
    }

    public static void setDeletedTrashIconColor(int colorOrZero) {
        load();
        if (deletedTrashIconColor == colorOrZero) {
            return;
        }
        deletedTrashIconColor = colorOrZero;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("deleted_trash_icon_color", colorOrZero).apply();
        }
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyDeletedAppearanceChanged)
        );
    }

    public static int getDeletedLocalDeletePolicy() {
        load();
        return normalizeDeletedLocalPolicy(deletedLocalDeletePolicy);
    }

    public static void setDeletedLocalDeletePolicy(int policy) {
        load();
        int normalized = normalizeDeletedLocalPolicy(policy);
        if (deletedLocalDeletePolicy == normalized) {
            return;
        }
        deletedLocalDeletePolicy = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("deleted_local_delete_policy", normalized).apply();
        }
    }

    public static boolean isSaveDeletedChats() {
        load();
        return saveDeletedChats;
    }

    public static void setSaveDeletedChats(boolean value) {
        load();
        if (saveDeletedChats == value) {
            return;
        }
        saveDeletedChats = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("save_deleted_chats", value).apply();
        }
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyDeletedChatsDidUpdate)
        );
    }

    public static boolean isDialogExcludedFromDeletedMessages(long dialogId) {
        if (dialogId == 0) {
            return false;
        }
        load();
        synchronized (deletedMessagesExcludedLock) {
            return deletedMessagesExcludedDialogs.contains(dialogId);
        }
    }

    public static boolean isSaveDeletedMessagesForDialog(long dialogId) {
        return isSaveDeletedMessages() && !isDialogExcludedFromDeletedMessages(dialogId);
    }

    public static void setDialogExcludedFromDeletedMessages(long dialogId, boolean excluded) {
        if (dialogId == 0) {
            return;
        }
        load();
        boolean changed = false;
        String serialized = "";
        synchronized (deletedMessagesExcludedLock) {
            if (excluded) {
                changed = deletedMessagesExcludedDialogs.add(dialogId);
            } else {
                changed = deletedMessagesExcludedDialogs.remove(dialogId);
            }
            if (changed) {
                StringBuilder sb = new StringBuilder();
                boolean first = true;
                for (Long id : deletedMessagesExcludedDialogs) {
                    if (!first) {
                        sb.append(",");
                    }
                    sb.append(id);
                    first = false;
                }
                serialized = sb.toString();
            }
        }
        if (changed) {
            if (ApplicationLoader.applicationContext != null) {
                getPrefs().edit().putString("deleted_messages_excluded_chats", serialized).apply();
            }
            AndroidUtilities.runOnUIThread(() -> {
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyDeletedAppearanceChanged);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyDeletedDidUpdate);
            });
        }
    }

    public static ArrayList<Long> getDeletedMessagesExcludedDialogs() {
        load();
        synchronized (deletedMessagesExcludedLock) {
            return new ArrayList<>(deletedMessagesExcludedDialogs);
        }
    }

    public static int getDeletedMessagesExcludedDialogsCount() {
        load();
        synchronized (deletedMessagesExcludedLock) {
            return deletedMessagesExcludedDialogs.size();
        }
    }

    public static void clearDeletedMessagesExcludedDialogs() {
        load();
        boolean changed = false;
        synchronized (deletedMessagesExcludedLock) {
            if (!deletedMessagesExcludedDialogs.isEmpty()) {
                deletedMessagesExcludedDialogs.clear();
                changed = true;
            }
        }
        if (changed) {
            if (ApplicationLoader.applicationContext != null) {
                getPrefs().edit().remove("deleted_messages_excluded_chats").apply();
            }
            AndroidUtilities.runOnUIThread(() -> {
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyDeletedAppearanceChanged);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyDeletedDidUpdate);
            });
        }
    }

    private static int normalizePowerPushInterval(int minutes) {
        if (minutes >= POWER_PUSH_INTERVAL_20_MIN) {
            return POWER_PUSH_INTERVAL_20_MIN;
        }
        if (minutes >= POWER_PUSH_INTERVAL_10_MIN) {
            return POWER_PUSH_INTERVAL_10_MIN;
        }
        return POWER_PUSH_INTERVAL_3_MIN;
    }

    public static int normalizePowerPushWifiInterval(int minutes) {
        return Math.max(PUSH_WIFI_MIN_INTERVAL, Math.min(PUSH_WIFI_MAX_INTERVAL, minutes));
    }

    public static int normalizePowerPushMobileInterval(int minutes) {
        return Math.max(PUSH_MOBILE_MIN_INTERVAL, Math.min(PUSH_MOBILE_MAX_INTERVAL, minutes));
    }

    public static int normalizePushServiceMode(int mode) {
        return mode == PUSH_MODE_BACKGROUND_STEALTH ? PUSH_MODE_BACKGROUND_STEALTH : PUSH_MODE_FOREGROUND;
    }

    public static int normalizePushBannerStyle(int style) {
        if (style < PUSH_BANNER_STYLE_DEFAULT || style > PUSH_BANNER_STYLE_DISGUISED) {
            return PUSH_BANNER_STYLE_COMPACT;
        }
        return style;
    }

    public static int normalizeWakeLockTimeoutMs(int timeoutMs) {
        switch (timeoutMs) {
            case 2500:
            case 3500:
            case 5000:
            case 8000:
                return timeoutMs;
            default:
                return 0;
        }
    }

    public static int normalizeNotifDeletedScope(int scope) {
        if (scope < NOTIF_DELETED_SCOPE_ALL || scope > NOTIF_DELETED_SCOPE_PRIVATE) {
            return NOTIF_DELETED_SCOPE_ALL;
        }
        return scope;
    }

    public static int normalizeNotifDeletedPrefixMode(int mode) {
        if (mode < NOTIF_DELETED_PREFIX_DEFAULT || mode > NOTIF_DELETED_PREFIX_CUSTOM) {
            return NOTIF_DELETED_PREFIX_DEFAULT;
        }
        return mode;
    }

    public static int normalizeNotifMuteMinutes(int minutes) {
        switch (minutes) {
            case 15:
            case 60:
            case 480:
            case 1440:
                return minutes;
            default:
                return 60;
        }
    }

    public static int getPowerAutoEcoLevel() {
        load();
        return powerAutoEcoLevel;
    }

    public static void setPowerAutoEcoLevel(int level) {
        load();
        int clamped = Math.max(0, Math.min(100, level));
        if (powerAutoEcoLevel == clamped) {
            return;
        }
        powerAutoEcoLevel = clamped;
        powerProfile = POWER_PROFILE_CUSTOM;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putInt("power_auto_eco_level", clamped)
                    .putInt("power_profile", POWER_PROFILE_CUSTOM)
                    .apply();
        }
        MirrlyPowerPolicy.evaluateAsync();
    }

    public static boolean isPowerFollowSystemSaver() {
        load();
        return powerFollowSystemSaver;
    }

    public static void setPowerFollowSystemSaver(boolean enabled) {
        load();
        if (powerFollowSystemSaver == enabled) {
            return;
        }
        powerFollowSystemSaver = enabled;
        powerProfile = POWER_PROFILE_CUSTOM;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putBoolean("power_follow_system_saver", enabled)
                    .putInt("power_profile", POWER_PROFILE_CUSTOM)
                    .apply();
        }
        MirrlyPowerPolicy.evaluateAsync();
    }

    public static int getPowerPushWifiIntervalMinutes() {
        load();
        return normalizePowerPushWifiInterval(powerPushWifiIntervalMinutes);
    }

    public static void setPowerPushWifiIntervalMinutes(int minutes) {
        load();
        int normalized = normalizePowerPushWifiInterval(minutes);
        if (powerPushWifiIntervalMinutes == normalized) {
            return;
        }
        powerPushWifiIntervalMinutes = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("power_push_wifi_interval_min", normalized).apply();
        }
        MirrlyPowerPolicy.onPushIntervalConfigChanged();
        postPushAndNotificationSettingsChanged();
    }

    public static int getPowerPushMobileIntervalMinutes() {
        load();
        return normalizePowerPushMobileInterval(powerPushMobileIntervalMinutes);
    }

    public static void setPowerPushMobileIntervalMinutes(int minutes) {
        load();
        int normalized = normalizePowerPushMobileInterval(minutes);
        if (powerPushMobileIntervalMinutes == normalized) {
            return;
        }
        powerPushMobileIntervalMinutes = normalized;
        powerPushIntervalMinutes = normalizePowerPushInterval(normalized);
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putInt("power_push_mobile_interval_min", normalized)
                    .putInt("power_push_interval_min", powerPushIntervalMinutes)
                    .apply();
        }
        MirrlyPowerPolicy.onPushIntervalConfigChanged();
        postPushAndNotificationSettingsChanged();
    }

    public static int getPowerPushIntervalMinutes() {
        load();
        if (MirrlyPowerPolicy.isCurrentlyOnWifi()) {
            return getPowerPushWifiIntervalMinutes();
        }
        return getPowerPushMobileIntervalMinutes();
    }

    public static void setPowerPushIntervalMinutes(int minutes) {
        load();
        if (MirrlyPowerPolicy.isCurrentlyOnWifi()) {
            setPowerPushWifiIntervalMinutes(minutes);
        } else {
            setPowerPushMobileIntervalMinutes(minutes);
        }
    }

    public static int getPushServiceMode() {
        load();
        return normalizePushServiceMode(pushServiceMode);
    }

    public static void setPushServiceMode(int mode) {
        load();
        int normalized = normalizePushServiceMode(mode);
        if (pushServiceMode == normalized) {
            return;
        }
        pushServiceMode = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("push_service_mode", normalized).apply();
            MirrlyPushKeepAliveController.syncPushServiceState(ApplicationLoader.applicationContext);
        }
        postPushAndNotificationSettingsChanged();
    }

    public static int getPushBannerStyle() {
        load();
        return normalizePushBannerStyle(pushBannerStyle);
    }

    public static void setPushBannerStyle(int style) {
        load();
        int normalized = normalizePushBannerStyle(style);
        if (pushBannerStyle == normalized) {
            return;
        }
        pushBannerStyle = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("push_banner_style", normalized).apply();
            org.telegram.messenger.NotificationsService.refreshForegroundNotification(ApplicationLoader.applicationContext);
        }
        postNotificationSettingsChangedOnly();
    }

    public static String getPushBannerCustomText() {
        load();
        return pushBannerCustomText != null ? pushBannerCustomText : "";
    }

    public static void setPushBannerCustomText(String text) {
        load();
        String sanitized = text != null ? text.trim() : "";
        if (sanitized.length() > 64) {
            sanitized = sanitized.substring(0, 64).trim();
        }
        if (TextUtils.equals(pushBannerCustomText, sanitized)) {
            return;
        }
        pushBannerCustomText = sanitized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("push_banner_custom_text", sanitized).apply();
            org.telegram.messenger.NotificationsService.refreshForegroundNotification(ApplicationLoader.applicationContext);
        }
        postNotificationSettingsChangedOnly();
    }

    public static int getPushWakeLockTimeoutMs() {
        load();
        return normalizeWakeLockTimeoutMs(pushWakeLockTimeoutMs);
    }

    public static void setPushWakeLockTimeoutMs(int timeoutMs) {
        load();
        int normalized = normalizeWakeLockTimeoutMs(timeoutMs);
        if (pushWakeLockTimeoutMs == normalized) {
            return;
        }
        pushWakeLockTimeoutMs = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("push_wakelock_timeout_ms", normalized).apply();
        }
        postPushAndNotificationSettingsChanged();
    }

    public static boolean isPushChargeBoost() {
        load();
        return pushChargeBoost;
    }

    public static void setPushChargeBoost(boolean enabled) {
        load();
        if (pushChargeBoost == enabled) {
            return;
        }
        pushChargeBoost = enabled;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("push_charge_boost", enabled).apply();
        }
        MirrlyPowerPolicy.onPushIntervalConfigChanged();
        postPushAndNotificationSettingsChanged();
    }

    public static boolean isPushReconnectOnHandover() {
        load();
        return pushReconnectOnHandover;
    }

    public static void setPushReconnectOnHandover(boolean enabled) {
        load();
        if (pushReconnectOnHandover == enabled) {
            return;
        }
        pushReconnectOnHandover = enabled;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("push_reconnect_handover", enabled).apply();
        }
        postNotificationSettingsChangedOnly();
    }

    public static boolean isPushRespectEcoInterval() {
        load();
        return pushRespectEcoInterval;
    }

    public static void setPushRespectEcoInterval(boolean enabled) {
        load();
        boolean maskHasPush = (powerEcoMask & POWER_ECO_FLAG_PUSH_INTERVAL) != 0;
        if (pushRespectEcoInterval == enabled && maskHasPush == enabled) {
            return;
        }
        pushRespectEcoInterval = enabled;
        int nextMask = (enabled
                ? (powerEcoMask | POWER_ECO_FLAG_PUSH_INTERVAL)
                : (powerEcoMask & ~POWER_ECO_FLAG_PUSH_INTERVAL)) & POWER_ECO_MASK_ALL;
        powerEcoMask = nextMask;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putBoolean("push_respect_eco_interval", enabled)
                    .putInt("power_eco_mask", nextMask)
                    .apply();
        }
        MirrlyPowerPolicy.reconcileIfActive();
        MirrlyPowerPolicy.onPushIntervalConfigChanged();
        postPushAndNotificationSettingsChanged();
    }

    public static boolean isKeepDeletedInNotifications() {
        load();
        return keepDeletedInNotifications;
    }

    public static void setKeepDeletedInNotifications(boolean value) {
        load();
        if (keepDeletedInNotifications == value) {
            return;
        }
        keepDeletedInNotifications = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("notif_keep_deleted", value).apply();
        }
        postNotificationSettingsChangedOnly();
    }

    public static int getNotifKeepDeletedScope() {
        load();
        return normalizeNotifDeletedScope(notifKeepDeletedScope);
    }

    public static void setNotifKeepDeletedScope(int scope) {
        load();
        int normalized = normalizeNotifDeletedScope(scope);
        if (notifKeepDeletedScope == normalized) {
            return;
        }
        notifKeepDeletedScope = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("notif_keep_deleted_scope", normalized).apply();
        }
        postNotificationSettingsChangedOnly();
    }

    public static int getNotifDeletedPrefixMode() {
        load();
        return normalizeNotifDeletedPrefixMode(notifDeletedPrefixMode);
    }

    public static void setNotifDeletedPrefixMode(int mode) {
        load();
        int normalized = normalizeNotifDeletedPrefixMode(mode);
        if (notifDeletedPrefixMode == normalized) {
            return;
        }
        notifDeletedPrefixMode = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("notif_deleted_prefix_mode", normalized).apply();
        }
        org.telegram.messenger.NotificationsController.refreshAllMirrlyShades();
        postNotificationSettingsChangedOnly();
    }

    public static String getNotifDeletedCustomPrefix() {
        load();
        return notifDeletedCustomPrefix != null ? notifDeletedCustomPrefix : "";
    }

    public static void setNotifDeletedCustomPrefix(String prefix) {
        load();
        String sanitized = prefix != null ? prefix.trim() : "";
        if (sanitized.length() > 24) {
            sanitized = sanitized.substring(0, 24).trim();
        }
        if (TextUtils.equals(notifDeletedCustomPrefix, sanitized)) {
            return;
        }
        notifDeletedCustomPrefix = sanitized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putString("notif_deleted_custom_prefix", sanitized).apply();
        }
        org.telegram.messenger.NotificationsController.refreshAllMirrlyShades();
        postNotificationSettingsChangedOnly();
    }

    public static boolean isNotifKeepDeletedSilentUpdate() {
        load();
        return notifKeepDeletedSilentUpdate;
    }

    public static void setNotifKeepDeletedSilentUpdate(boolean silent) {
        load();
        if (notifKeepDeletedSilentUpdate == silent) {
            return;
        }
        notifKeepDeletedSilentUpdate = silent;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("notif_keep_deleted_silent", silent).apply();
        }
        postNotificationSettingsChangedOnly();
    }

    public static boolean isNotifCountDeletedInBadge() {
        load();
        return notifCountDeletedInBadge;
    }

    public static void setNotifCountDeletedInBadge(boolean count) {
        load();
        if (notifCountDeletedInBadge == count) {
            return;
        }
        notifCountDeletedInBadge = count;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("notif_count_deleted_badge", count).apply();
        }
        org.telegram.messenger.NotificationsController.refreshAllMirrlyBadges();
        postNotificationSettingsChangedOnly();
    }

    public static boolean isNotifActionReplyEnabled() {
        load();
        return notifActionReply;
    }

    public static void setNotifActionReplyEnabled(boolean value) {
        load();
        if (notifActionReply == value) {
            return;
        }
        notifActionReply = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("notif_action_reply", value).apply();
        }
        org.telegram.messenger.NotificationsController.refreshAllMirrlyShades();
        postNotificationSettingsChangedOnly();
    }

    public static boolean isNotifActionMarkReadEnabled() {
        load();
        return notifActionMarkRead;
    }

    public static void setNotifActionMarkReadEnabled(boolean value) {
        load();
        if (notifActionMarkRead == value) {
            return;
        }
        notifActionMarkRead = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("notif_action_mark_read", value).apply();
        }
        org.telegram.messenger.NotificationsController.refreshAllMirrlyShades();
        postNotificationSettingsChangedOnly();
    }

    public static boolean isNotifActionMute1hEnabled() {
        load();
        return notifActionMute1h;
    }

    public static void setNotifActionMute1hEnabled(boolean value) {
        load();
        if (notifActionMute1h == value) {
            return;
        }
        notifActionMute1h = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("notif_action_mute_1h", value).apply();
        }
        org.telegram.messenger.NotificationsController.refreshAllMirrlyShades();
        postNotificationSettingsChangedOnly();
    }

    public static int getNotifActionMuteMinutes() {
        load();
        return normalizeNotifMuteMinutes(notifActionMuteMinutes);
    }

    public static void setNotifActionMuteMinutes(int minutes) {
        load();
        int normalized = normalizeNotifMuteMinutes(minutes);
        if (notifActionMuteMinutes == normalized) {
            return;
        }
        notifActionMuteMinutes = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("notif_action_mute_min", normalized).apply();
        }
        org.telegram.messenger.NotificationsController.refreshAllMirrlyShades();
        postNotificationSettingsChangedOnly();
    }

    public static boolean isNotifActionDismissEnabled() {
        load();
        return notifActionDismiss;
    }

    public static void setNotifActionDismissEnabled(boolean value) {
        load();
        if (notifActionDismiss == value) {
            return;
        }
        notifActionDismiss = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("notif_action_dismiss", value).apply();
        }
        org.telegram.messenger.NotificationsController.refreshAllMirrlyShades();
        postNotificationSettingsChangedOnly();
    }

    public static boolean isNotifLockscreenSafeActions() {
        load();
        return notifLockscreenSafeActions;
    }

    public static void setNotifLockscreenSafeActions(boolean value) {
        load();
        if (notifLockscreenSafeActions == value) {
            return;
        }
        notifLockscreenSafeActions = value;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("notif_lockscreen_safe_actions", value).apply();
        }
        org.telegram.messenger.NotificationsController.refreshAllMirrlyShades();
        postNotificationSettingsChangedOnly();
    }

    public static void notifyNotificationSettingsChanged() {
        postPushAndNotificationSettingsChanged();
    }

    private static void postPushAndNotificationSettingsChanged() {
        AndroidUtilities.runOnUIThread(() -> {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyPowerPolicyChanged);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyNotificationSettingsChanged);
        });
    }

    private static void postNotificationSettingsChangedOnly() {
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyNotificationSettingsChanged)
        );
    }

    public static int normalizePowerProfile(int profile) {
        if (profile < POWER_PROFILE_BALANCED || profile > POWER_PROFILE_CUSTOM) {
            return POWER_PROFILE_BALANCED;
        }
        return profile;
    }

    public static int normalizePowerThermalEco(int level) {
        if (level < POWER_THERMAL_ECO_OFF || level > POWER_THERMAL_ECO_SEVERE) {
            return POWER_THERMAL_ECO_MODERATE;
        }
        return level;
    }

    public static int normalizePowerDisplayUnit(int unit) {
        if (unit < POWER_UNIT_PERCENT || unit > POWER_UNIT_MWH) {
            return POWER_UNIT_PERCENT;
        }
        return unit;
    }

    public static int normalizePowerCalibrationMode(int mode) {
        return mode == POWER_CALIBRATION_RAW_MODEL ? POWER_CALIBRATION_RAW_MODEL : POWER_CALIBRATION_OEM_COULOMB;
    }

    public static int normalizeManualCapacityMah(int mah) {
        if (mah <= 0) {
            return 0;
        }
        return Math.max(1500, Math.min(12000, mah));
    }

    public static int normalizePowerSampleRateMode(int mode) {
        if (mode < POWER_SAMPLE_RATE_LOW_OVERHEAD || mode > POWER_SAMPLE_RATE_DETAILED) {
            return POWER_SAMPLE_RATE_BALANCED;
        }
        return mode;
    }

    public static int getPowerProfile() {
        load();
        return normalizePowerProfile(powerProfile);
    }

    public static void setPowerProfileCustomIfNeeded() {
        load();
        if (powerProfile == POWER_PROFILE_CUSTOM) {
            return;
        }
        powerProfile = POWER_PROFILE_CUSTOM;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("power_profile", POWER_PROFILE_CUSTOM).apply();
        }
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyPowerPolicyChanged)
        );
    }

    public static void applyPowerProfilePreset(int profile) {
        load();
        int target = normalizePowerProfile(profile);
        if (target == POWER_PROFILE_CUSTOM) {
            setPowerProfileCustomIfNeeded();
            return;
        }
        powerProfile = target;
        SharedPreferences.Editor editor = ApplicationLoader.applicationContext != null ? getPrefs().edit() : null;
        if (editor != null) {
            editor.putInt("power_profile", target);
        }
        if (target == POWER_PROFILE_MAX_BATTERY) {
            powerAutoEcoLevel = 30;
            powerFollowSystemSaver = true;
            powerEcoThermalLevel = POWER_THERMAL_ECO_LIGHT;
            powerEcoPauseOnCharge = true;
            powerEcoMask = POWER_ECO_MASK_ALL & ~POWER_ECO_FLAG_VIBRATIONS;
            pushRespectEcoInterval = (powerEcoMask & POWER_ECO_FLAG_PUSH_INTERVAL) != 0;
            if (editor != null) {
                editor.putInt("power_auto_eco_level", powerAutoEcoLevel)
                        .putBoolean("power_follow_system_saver", true)
                        .putInt("power_eco_thermal_level", powerEcoThermalLevel)
                        .putBoolean("power_eco_pause_charge", true)
                        .putInt("power_eco_mask", powerEcoMask)
                        .putBoolean("push_respect_eco_interval", pushRespectEcoInterval);
            }
            setGlassQualityProfile(GLASS_QUALITY_ECO);
            setLiquidGlassEverywhere(false);
        } else if (target == POWER_PROFILE_PERFORMANCE) {
            powerAutoEcoLevel = 0;
            powerFollowSystemSaver = false;
            powerEcoThermalLevel = POWER_THERMAL_ECO_SEVERE;
            powerEcoPauseOnCharge = true;
            powerEcoMask = POWER_ECO_FLAG_GLASS_QUALITY | POWER_ECO_FLAG_LIQUID_EVERYWHERE;
            pushRespectEcoInterval = false;
            if (editor != null) {
                editor.putInt("power_auto_eco_level", 0)
                        .putBoolean("power_follow_system_saver", false)
                        .putInt("power_eco_thermal_level", powerEcoThermalLevel)
                        .putBoolean("power_eco_pause_charge", true)
                        .putInt("power_eco_mask", powerEcoMask)
                        .putBoolean("push_respect_eco_interval", false);
            }
            setGlassQualityProfile(GLASS_QUALITY_MAX);
            setGlassBlurEnabled(true);
            if (isGlassLiquidSupported()) {
                setGlassLiquidEnabled(true);
                setLiquidGlassEverywhere(true);
            }
            setDisableAllVibrations(false);
            setPowerPushWifiIntervalMinutes(POWER_PUSH_WIFI_5_MIN);
            setPowerPushMobileIntervalMinutes(POWER_PUSH_MOBILE_2_MIN);
        } else {
            powerAutoEcoLevel = 15;
            powerFollowSystemSaver = true;
            powerEcoThermalLevel = POWER_THERMAL_ECO_MODERATE;
            powerEcoPauseOnCharge = true;
            powerEcoMask = POWER_ECO_MASK_DEFAULT;
            pushRespectEcoInterval = (powerEcoMask & POWER_ECO_FLAG_PUSH_INTERVAL) != 0;
            if (editor != null) {
                editor.putInt("power_auto_eco_level", 15)
                        .putBoolean("power_follow_system_saver", true)
                        .putInt("power_eco_thermal_level", powerEcoThermalLevel)
                        .putBoolean("power_eco_pause_charge", true)
                        .putInt("power_eco_mask", powerEcoMask)
                        .putBoolean("push_respect_eco_interval", pushRespectEcoInterval);
            }
            setGlassQualityProfile(GLASS_QUALITY_BALANCED);
            setGlassBlurEnabled(true);
            setPowerPushWifiIntervalMinutes(POWER_PUSH_WIFI_20_MIN);
            setPowerPushMobileIntervalMinutes(POWER_PUSH_MOBILE_3_MIN);
        }
        if (editor != null) {
            editor.apply();
        }
        MirrlyPowerPolicy.reconcileIfActive();
        MirrlyPowerPolicy.onPushIntervalConfigChanged();
        MirrlyPowerPolicy.evaluateAsync();
        AndroidUtilities.runOnUIThread(() -> {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyPowerPolicyChanged);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyNotificationSettingsChanged);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyPowerStatsUpdated);
        });
    }

    public static int getPowerEcoThermalLevel() {
        load();
        return normalizePowerThermalEco(powerEcoThermalLevel);
    }

    public static void setPowerEcoThermalLevel(int level) {
        load();
        int normalized = normalizePowerThermalEco(level);
        if (powerEcoThermalLevel == normalized) {
            return;
        }
        powerEcoThermalLevel = normalized;
        powerProfile = POWER_PROFILE_CUSTOM;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putInt("power_eco_thermal_level", normalized)
                    .putInt("power_profile", POWER_PROFILE_CUSTOM)
                    .apply();
        }
        MirrlyPowerPolicy.evaluateAsync();
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyPowerPolicyChanged)
        );
    }

    public static boolean isPowerEcoPauseOnCharge() {
        load();
        return powerEcoPauseOnCharge;
    }

    public static void setPowerEcoPauseOnCharge(boolean pause) {
        load();
        if (powerEcoPauseOnCharge == pause) {
            return;
        }
        powerEcoPauseOnCharge = pause;
        powerProfile = POWER_PROFILE_CUSTOM;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit()
                    .putBoolean("power_eco_pause_charge", pause)
                    .putInt("power_profile", POWER_PROFILE_CUSTOM)
                    .apply();
        }
        MirrlyPowerPolicy.evaluateAsync();
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyPowerPolicyChanged)
        );
    }

    public static int getPowerDisplayUnit() {
        load();
        return normalizePowerDisplayUnit(powerDisplayUnit);
    }

    public static void setPowerDisplayUnit(int unit) {
        load();
        int normalized = normalizePowerDisplayUnit(unit);
        if (powerDisplayUnit == normalized) {
            return;
        }
        powerDisplayUnit = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("power_display_unit", normalized).apply();
        }
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyPowerStatsUpdated)
        );
    }

    public static int getPowerCalibrationMode() {
        load();
        return normalizePowerCalibrationMode(powerCalibrationMode);
    }

    public static void setPowerCalibrationMode(int mode) {
        load();
        int normalized = normalizePowerCalibrationMode(mode);
        if (powerCalibrationMode == normalized) {
            return;
        }
        powerCalibrationMode = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("power_calibration_mode", normalized).apply();
        }
        MirrlyPowerTelemetry.onTelemetrySettingsChangedAsync();
    }

    public static int getPowerManualCapacityMah() {
        load();
        return normalizeManualCapacityMah(powerManualCapacityMah);
    }

    public static void setPowerManualCapacityMah(int mah) {
        load();
        int normalized = normalizeManualCapacityMah(mah);
        if (powerManualCapacityMah == normalized) {
            return;
        }
        powerManualCapacityMah = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("power_manual_cap_mah", normalized).apply();
        }
        MirrlyPowerTelemetry.onTelemetrySettingsChangedAsync();
    }

    public static float getPowerCalibrationScale() {
        load();
        return Utilities.clamp(powerCalibrationScale, 1.50f, 0.50f);
    }

    public static void setPowerCalibrationScale(float scale) {
        load();
        float clamped = Math.round(Utilities.clamp(scale, 1.50f, 0.50f) * 100f) / 100f;
        if (Math.abs(powerCalibrationScale - clamped) < 0.005f) {
            return;
        }
        powerCalibrationScale = clamped;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putFloat("power_calibration_scale", clamped).apply();
        }
        MirrlyPowerTelemetry.onTelemetrySettingsChangedAsync();
    }

    public static boolean isPowerExcludeChargingSamples() {
        load();
        return powerExcludeChargingSamples;
    }

    public static void setPowerExcludeChargingSamples(boolean exclude) {
        load();
        if (powerExcludeChargingSamples == exclude) {
            return;
        }
        powerExcludeChargingSamples = exclude;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("power_exclude_charging", exclude).apply();
        }
        MirrlyPowerTelemetry.onTelemetrySettingsChangedAsync();
    }

    public static int getPowerSampleRateMode() {
        load();
        return normalizePowerSampleRateMode(powerSampleRateMode);
    }

    public static long getPowerSampleMinIntervalMs() {
        int mode = getPowerSampleRateMode();
        if (mode == POWER_SAMPLE_RATE_DETAILED) {
            return 10_000L;
        }
        if (mode == POWER_SAMPLE_RATE_LOW_OVERHEAD) {
            return 60_000L;
        }
        return 25_000L;
    }

    public static void setPowerSampleRateMode(int mode) {
        load();
        int normalized = normalizePowerSampleRateMode(mode);
        if (powerSampleRateMode == normalized) {
            return;
        }
        powerSampleRateMode = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("power_sample_rate_mode", normalized).apply();
        }
        MirrlyPowerTelemetry.onTelemetrySettingsChangedAsync();
    }

    public static int getPowerRetentionDays() {
        load();
        return powerRetentionDays == POWER_RETENTION_24H ? POWER_RETENTION_24H : POWER_RETENTION_7D;
    }

    public static void setPowerRetentionDays(int days) {
        load();
        int normalized = days == POWER_RETENTION_24H ? POWER_RETENTION_24H : POWER_RETENTION_7D;
        if (powerRetentionDays == normalized) {
            return;
        }
        powerRetentionDays = normalized;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putInt("power_retention_days", normalized).apply();
        }
        MirrlyPowerTelemetry.onTelemetrySettingsChangedAsync();
    }

    public static int getPowerEcoMask() {
        load();
        return powerEcoMask & POWER_ECO_MASK_ALL;
    }

    public static boolean isPowerEcoFlagEnabled(int flag) {
        load();
        return (powerEcoMask & flag) != 0;
    }

    public static void setPowerEcoFlag(int flag, boolean enabled) {
        load();
        int next = (enabled ? (powerEcoMask | flag) : (powerEcoMask & ~flag)) & POWER_ECO_MASK_ALL;
        boolean pushFlagChanged = (flag & POWER_ECO_FLAG_PUSH_INTERVAL) != 0 && pushRespectEcoInterval != enabled;
        if (powerEcoMask == next && !pushFlagChanged) {
            return;
        }
        powerEcoMask = next;
        powerProfile = POWER_PROFILE_CUSTOM;
        if ((flag & POWER_ECO_FLAG_PUSH_INTERVAL) != 0) {
            pushRespectEcoInterval = enabled;
        }
        if (ApplicationLoader.applicationContext != null) {
            SharedPreferences.Editor ed = getPrefs().edit()
                    .putInt("power_eco_mask", next)
                    .putInt("power_profile", POWER_PROFILE_CUSTOM);
            if ((flag & POWER_ECO_FLAG_PUSH_INTERVAL) != 0) {
                ed.putBoolean("push_respect_eco_interval", enabled);
            }
            ed.apply();
        }
        MirrlyPowerPolicy.reconcileIfActive();
        if ((flag & POWER_ECO_FLAG_PUSH_INTERVAL) != 0) {
            MirrlyPowerPolicy.onPushIntervalConfigChanged();
        }
        AndroidUtilities.runOnUIThread(() -> {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyPowerPolicyChanged);
            if ((flag & POWER_ECO_FLAG_PUSH_INTERVAL) != 0) {
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyNotificationSettingsChanged);
            }
        });
    }

    static SharedPreferences getPowerPrefs() {
        return getPrefs();
    }

    public static boolean isAutoCheckUpdates() {
        load();
        return autoCheckUpdates;
    }

    public static void setAutoCheckUpdates(boolean enabled) {
        load();
        if (autoCheckUpdates == enabled) {
            return;
        }
        autoCheckUpdates = enabled;
        if (ApplicationLoader.applicationContext != null) {
            getPrefs().edit().putBoolean("auto_check_updates", enabled).apply();
        }
    }
}
