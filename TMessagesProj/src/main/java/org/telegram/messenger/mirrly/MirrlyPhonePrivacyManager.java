package org.telegram.messenger.mirrly;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.util.SparseArray;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;
import org.telegram.PhoneFormat.PhoneFormat;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.TextStyleSpan;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Local per-account manager for hiding, masking, auto-hiding, and spoofing phone numbers
 * on this device without modifying server-side account privacy settings.
 */
public final class MirrlyPhonePrivacyManager {

    private static final String PREFS_NAME = "mirrly_phone_privacy";

    public static final int REASON_SETTINGS_CHANGED = 0;
    public static final int REASON_TEMP_REVEAL_EXPIRED = 1;
    public static final int REASON_TEMP_REVEAL_STARTED = 2;

    public static final int OWN_MODE_DEFAULT = 0;
    public static final int OWN_MODE_HIDE = 1;
    public static final int OWN_MODE_SPOOF = 2;
    public static final int OWN_MODE_SPOILER = 3;
    public static final int OWN_MODE_PARTIAL_MASK = 4;

    public static final int MASK_STYLE_NONE = 0;
    public static final int MASK_STYLE_SPOILER = 1;
    public static final int MASK_STYLE_PARTIAL = 2;

    public static final int MASK_CHAR_DOT = 0;
    public static final int MASK_CHAR_STAR = 1;
    public static final int MASK_CHAR_X = 2;

    public static final int SCOPE_SETTINGS_HEADER = 1;
    public static final int SCOPE_PROFILE = 1 << 1;
    public static final int SCOPE_CHECK_BANNER = 1 << 2;
    public static final int SCOPE_FALLBACK_AND_CARDS = 1 << 3;
    public static final int SCOPE_PUBLIC_UI = SCOPE_SETTINGS_HEADER | SCOPE_PROFILE;
    public static final int SCOPE_ALL = SCOPE_SETTINGS_HEADER | SCOPE_PROFILE | SCOPE_CHECK_BANNER | SCOPE_FALLBACK_AND_CARDS;

    public static final int PEER_MODE_DEFAULT = 0;
    public static final int PEER_MODE_SPOILER = 1;
    public static final int PEER_MODE_SPOOF = 2;
    public static final int PEER_MODE_PARTIAL_MASK = 3;
    public static final int PEER_MODE_FORCE_SHOW = 4;

    public static final int PEER_POLICY_KEEP = 0;
    public static final int PEER_POLICY_SPOILER = 1;
    public static final int PEER_POLICY_PARTIAL_MASK = 2;
    public static final int PEER_POLICY_HIDE_LABEL = 3;

    public static final int PRESET_COLLECTIBLE_888 = 0;
    public static final int PRESET_MASKED_TAIL = 1;
    public static final int PRESET_RANDOM = 2;
    public static final int PRESET_RANDOM_RU = 3;
    public static final int PRESET_RANDOM_UK = 4;
    public static final int PRESET_HIDDEN_TEXT = 5;

    private static final String KEY_OWN_MODE_PREFIX = "own_mode_";
    private static final String KEY_OWN_SPOOF_PREFIX = "own_spoof_";
    private static final String KEY_OWN_SPOOF_AUTOFORMAT_PREFIX = "own_spoof_af_";
    private static final String KEY_OWN_SPOOF_MASK_STYLE_PREFIX = "own_spoof_ms_";
    private static final String KEY_OWN_SPOOF_FRAGMENT_PREFIX = "own_spoof_frag_";
    private static final String KEY_OWN_SPOOF_EYE_PREFIX = "own_spoof_eye_";
    private static final String KEY_OWN_CUSTOM_LABEL_PREFIX = "own_custom_lbl_";
    private static final String KEY_OWN_REHIDE_PREFIX = "own_rehide_";
    private static final String KEY_OWN_REHIDE_BG_PREFIX = "own_rehide_bg_";
    private static final String KEY_OWN_REHIDE_SEC_PREFIX = "own_rehide_sec_";
    private static final String KEY_OWN_ALLOW_EYE_PREFIX = "own_allow_eye_";
    private static final String KEY_OWN_BLOCK_COPY_PREFIX = "own_block_copy_";
    private static final String KEY_OWN_MASK_BANNER_PREFIX = "own_mask_banner_";
    private static final String KEY_OWN_SCOPE_MASK_PREFIX = "own_scope_";
    private static final String KEY_MASK_SHOW_CODE_PREFIX = "mask_code_";
    private static final String KEY_MASK_TAIL_DIGITS_PREFIX = "mask_tail_";
    private static final String KEY_MASK_CHAR_PREFIX = "mask_char_";
    private static final String KEY_PEER_NON_CONTACT_POLICY_PREFIX = "peer_nc_pol_";
    private static final String KEY_PEER_CONTACT_POLICY_PREFIX = "peer_c_pol_";
    private static final String KEY_PEER_PREFIX = "peer_";

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final SparseArray<Long> TEMP_REVEAL_DEADLINES = new SparseArray<>();
    private static final SparseArray<Runnable> TEMP_REVEAL_TIMERS = new SparseArray<>();

    public static final class PeerRule {
        public final long userId;
        public final int mode;
        public final String customPhone;
        public final boolean alsoSpoiler;
        public final boolean autoFormat;
        public final String cachedName;
        public final long updatedAt;

        public PeerRule(long userId, int mode, @Nullable String customPhone, boolean alsoSpoiler, @Nullable String cachedName, long updatedAt) {
            this(userId, mode, customPhone, alsoSpoiler, true, cachedName, updatedAt);
        }

        public PeerRule(long userId, int mode, @Nullable String customPhone, boolean alsoSpoiler, boolean autoFormat, @Nullable String cachedName, long updatedAt) {
            this.userId = userId;
            this.mode = mode;
            this.customPhone = customPhone != null ? customPhone : "";
            this.alsoSpoiler = mode == PEER_MODE_SPOILER || alsoSpoiler;
            this.autoFormat = autoFormat;
            this.cachedName = cachedName != null ? cachedName : "";
            this.updatedAt = updatedAt;
        }
    }

    public static final class ResolvedPhone {
        public final boolean hasDisplayRow;
        public final boolean isSelf;
        public final boolean hiddenLabel;
        public final boolean spoilered;
        public final boolean masked;
        public final boolean spoofed;
        public final boolean isCustomRule;
        public final boolean canEyeToggle;
        public final boolean canCopy;
        public final boolean copyBlockedByPolicy;
        public final boolean isFragmentNumber;
        public final CharSequence displayText;
        public final String plainDisplayText;
        public final String copyValue;

        private ResolvedPhone(
                boolean hasDisplayRow,
                boolean isSelf,
                boolean hiddenLabel,
                boolean spoilered,
                boolean masked,
                boolean spoofed,
                boolean isCustomRule,
                boolean canEyeToggle,
                boolean canCopy,
                boolean copyBlockedByPolicy,
                boolean isFragmentNumber,
                CharSequence displayText,
                String plainDisplayText,
                String copyValue
        ) {
            this.hasDisplayRow = hasDisplayRow;
            this.isSelf = isSelf;
            this.hiddenLabel = hiddenLabel;
            this.spoilered = spoilered;
            this.masked = masked;
            this.spoofed = spoofed;
            this.isCustomRule = isCustomRule;
            this.canEyeToggle = canEyeToggle;
            this.canCopy = canCopy;
            this.copyBlockedByPolicy = copyBlockedByPolicy;
            this.isFragmentNumber = isFragmentNumber;
            this.displayText = displayText;
            this.plainDisplayText = plainDisplayText;
            this.copyValue = copyValue;
        }
    }

    private MirrlyPhonePrivacyManager() {
    }

    @Nullable
    private static SharedPreferences getPrefs() {
        Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            return null;
        }
        return context.getSharedPreferences(PREFS_NAME, Activity.MODE_PRIVATE);
    }

    @NonNull
    public static String getAccountScopeKey(int account) {
        long clientUserId = UserConfig.getInstance(account).getClientUserId();
        if (clientUserId > 0) {
            return "u_" + clientUserId;
        }
        return "slot_" + account;
    }

    private static int clampOwnMode(int mode) {
        if (mode < OWN_MODE_DEFAULT || mode > OWN_MODE_PARTIAL_MASK) {
            return OWN_MODE_DEFAULT;
        }
        return mode;
    }

    public static int getOwnMode(int account) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) {
            return OWN_MODE_DEFAULT;
        }
        String scope = getAccountScopeKey(account);
        int mode = clampOwnMode(prefs.getInt(KEY_OWN_MODE_PREFIX + scope, OWN_MODE_DEFAULT));
        if (mode == OWN_MODE_SPOOF && TextUtils.isEmpty(getOwnSpoofPhone(account))) {
            return OWN_MODE_DEFAULT;
        }
        return mode;
    }

    public static void setOwnMode(int account, int mode) {
        int clamped = clampOwnMode(mode);
        if (clamped == OWN_MODE_SPOOF && TextUtils.isEmpty(getOwnSpoofPhone(account))) {
            return;
        }
        SharedPreferences prefs = getPrefs();
        if (prefs == null) {
            return;
        }
        String scope = getAccountScopeKey(account);
        prefs.edit().putInt(KEY_OWN_MODE_PREFIX + scope, clamped).apply();
        revokeTempRevealInternal(account, false);
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    public static boolean isOwnHidden(int account) {
        int mode = getOwnMode(account);
        return mode == OWN_MODE_HIDE || mode == OWN_MODE_SPOILER || mode == OWN_MODE_PARTIAL_MASK;
    }

    public static boolean isOwnSpoofed(int account) {
        return getOwnMode(account) == OWN_MODE_SPOOF;
    }

    public static boolean isOwnProtected(int account) {
        return getOwnMode(account) != OWN_MODE_DEFAULT;
    }

    @NonNull
    public static String getOwnSpoofPhone(int account) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) {
            return "";
        }
        String raw = prefs.getString(KEY_OWN_SPOOF_PREFIX + getAccountScopeKey(account), "");
        return raw != null ? raw.trim() : "";
    }

    public static boolean isOwnSpoofAutoFormat(int account) {
        SharedPreferences prefs = getPrefs();
        return prefs == null || prefs.getBoolean(KEY_OWN_SPOOF_AUTOFORMAT_PREFIX + getAccountScopeKey(account), true);
    }

    public static void setOwnSpoofAutoFormat(int account, boolean enabled) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return;
        prefs.edit().putBoolean(KEY_OWN_SPOOF_AUTOFORMAT_PREFIX + getAccountScopeKey(account), enabled).apply();
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    public static int getOwnSpoofMaskStyle(int account) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return MASK_STYLE_NONE;
        int val = prefs.getInt(KEY_OWN_SPOOF_MASK_STYLE_PREFIX + getAccountScopeKey(account), MASK_STYLE_NONE);
        return (val >= MASK_STYLE_NONE && val <= MASK_STYLE_PARTIAL) ? val : MASK_STYLE_NONE;
    }

    public static void setOwnSpoofMaskStyle(int account, int style) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return;
        int clamped = (style >= MASK_STYLE_NONE && style <= MASK_STYLE_PARTIAL) ? style : MASK_STYLE_NONE;
        prefs.edit().putInt(KEY_OWN_SPOOF_MASK_STYLE_PREFIX + getAccountScopeKey(account), clamped).apply();
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    public static boolean isOwnSpoofFragmentBadge(int account) {
        SharedPreferences prefs = getPrefs();
        return prefs != null && prefs.getBoolean(KEY_OWN_SPOOF_FRAGMENT_PREFIX + getAccountScopeKey(account), false);
    }

    public static void setOwnSpoofFragmentBadge(int account, boolean enabled) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return;
        prefs.edit().putBoolean(KEY_OWN_SPOOF_FRAGMENT_PREFIX + getAccountScopeKey(account), enabled).apply();
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    public static boolean isOwnSpoofAllowEye(int account) {
        SharedPreferences prefs = getPrefs();
        return prefs != null && prefs.getBoolean(KEY_OWN_SPOOF_EYE_PREFIX + getAccountScopeKey(account), false);
    }

    public static void setOwnSpoofAllowEye(int account, boolean enabled) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return;
        prefs.edit().putBoolean(KEY_OWN_SPOOF_EYE_PREFIX + getAccountScopeKey(account), enabled).apply();
        revokeTempRevealInternal(account, false);
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    @NonNull
    public static String getOwnCustomPlaceholder(int account) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return "";
        String raw = prefs.getString(KEY_OWN_CUSTOM_LABEL_PREFIX + getAccountScopeKey(account), "");
        return raw != null ? raw.trim() : "";
    }

    public static void setOwnCustomPlaceholder(int account, @Nullable String label) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return;
        String clean = label != null ? label.trim() : "";
        if (clean.length() > 28) {
            clean = clean.substring(0, 28);
        }
        prefs.edit().putString(KEY_OWN_CUSTOM_LABEL_PREFIX + getAccountScopeKey(account), clean).apply();
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    public static boolean isAutoRehideOnLeave(int account) {
        SharedPreferences prefs = getPrefs();
        return prefs == null || prefs.getBoolean(KEY_OWN_REHIDE_PREFIX + getAccountScopeKey(account), true);
    }

    public static void setAutoRehideOnLeave(int account, boolean enabled) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return;
        prefs.edit().putBoolean(KEY_OWN_REHIDE_PREFIX + getAccountScopeKey(account), enabled).apply();
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    public static boolean isAutoRehideOnBackground(int account) {
        SharedPreferences prefs = getPrefs();
        return prefs == null || prefs.getBoolean(KEY_OWN_REHIDE_BG_PREFIX + getAccountScopeKey(account), true);
    }

    public static void setAutoRehideOnBackground(int account, boolean enabled) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return;
        prefs.edit().putBoolean(KEY_OWN_REHIDE_BG_PREFIX + getAccountScopeKey(account), enabled).apply();
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    public static int getAutoRehideTimeoutSec(int account) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return 0;
        int sec = prefs.getInt(KEY_OWN_REHIDE_SEC_PREFIX + getAccountScopeKey(account), 0);
        if (sec != 0 && sec != 5 && sec != 15 && sec != 30 && sec != 60) {
            return 0;
        }
        return sec;
    }

    public static void setAutoRehideTimeoutSec(int account, int seconds) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return;
        int clean = (seconds == 5 || seconds == 15 || seconds == 30 || seconds == 60) ? seconds : 0;
        prefs.edit().putInt(KEY_OWN_REHIDE_SEC_PREFIX + getAccountScopeKey(account), clean).apply();
        revokeTempRevealInternal(account, false);
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    public static boolean isAllowEyeReveal(int account) {
        SharedPreferences prefs = getPrefs();
        return prefs == null || prefs.getBoolean(KEY_OWN_ALLOW_EYE_PREFIX + getAccountScopeKey(account), true);
    }

    public static void setAllowEyeReveal(int account, boolean enabled) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return;
        prefs.edit().putBoolean(KEY_OWN_ALLOW_EYE_PREFIX + getAccountScopeKey(account), enabled).apply();
        if (!enabled) {
            revokeTempRevealInternal(account, false);
        }
        notifyChanged(account, enabled ? REASON_SETTINGS_CHANGED : REASON_TEMP_REVEAL_EXPIRED);
    }

    public static boolean isBlockRealPhoneCopy(int account) {
        SharedPreferences prefs = getPrefs();
        return prefs != null && prefs.getBoolean(KEY_OWN_BLOCK_COPY_PREFIX + getAccountScopeKey(account), false);
    }

    public static void setBlockRealPhoneCopy(int account, boolean blocked) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return;
        prefs.edit().putBoolean(KEY_OWN_BLOCK_COPY_PREFIX + getAccountScopeKey(account), blocked).apply();
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    public static int getOwnScopeMask(int account) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return SCOPE_ALL;
        String scopeKey = KEY_OWN_SCOPE_MASK_PREFIX + getAccountScopeKey(account);
        if (!prefs.contains(scopeKey)) {
            boolean legacyBanner = isMaskCheckPhoneBanner(account);
            return legacyBanner ? SCOPE_ALL : (SCOPE_ALL & ~SCOPE_CHECK_BANNER);
        }
        return prefs.getInt(scopeKey, SCOPE_ALL) & SCOPE_ALL;
    }

    public static boolean isScopeEnabled(int account, int scopeFlag) {
        return (getOwnScopeMask(account) & scopeFlag) != 0;
    }

    public static void setScopeEnabled(int account, int scopeFlag, boolean enabled) {
        int current = getOwnScopeMask(account);
        int next = enabled ? (current | (scopeFlag & SCOPE_ALL)) : (current & ~(scopeFlag & SCOPE_ALL));
        setOwnScopeMask(account, next);
    }

    public static void setOwnScopeMask(int account, int mask) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return;
        int clean = mask & SCOPE_ALL;
        prefs.edit()
                .putInt(KEY_OWN_SCOPE_MASK_PREFIX + getAccountScopeKey(account), clean)
                .putBoolean(KEY_OWN_MASK_BANNER_PREFIX + getAccountScopeKey(account), (clean & SCOPE_CHECK_BANNER) != 0)
                .apply();
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    public static boolean isMaskCheckPhoneBanner(int account) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return true;
        return prefs.getBoolean(KEY_OWN_MASK_BANNER_PREFIX + getAccountScopeKey(account), true);
    }

    public static void setMaskCheckPhoneBanner(int account, boolean enabled) {
        setScopeEnabled(account, SCOPE_CHECK_BANNER, enabled);
    }

    public static boolean isPartialMaskShowCountry(int account) {
        SharedPreferences prefs = getPrefs();
        return prefs == null || prefs.getBoolean(KEY_MASK_SHOW_CODE_PREFIX + getAccountScopeKey(account), true);
    }

    public static void setPartialMaskShowCountry(int account, boolean show) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return;
        prefs.edit().putBoolean(KEY_MASK_SHOW_CODE_PREFIX + getAccountScopeKey(account), show).apply();
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    public static int getPartialMaskTailDigits(int account) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return 2;
        int val = prefs.getInt(KEY_MASK_TAIL_DIGITS_PREFIX + getAccountScopeKey(account), 2);
        return (val == 0 || val == 2 || val == 4) ? val : 2;
    }

    public static void setPartialMaskTailDigits(int account, int digits) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return;
        int clean = (digits == 0 || digits == 2 || digits == 4) ? digits : 2;
        prefs.edit().putInt(KEY_MASK_TAIL_DIGITS_PREFIX + getAccountScopeKey(account), clean).apply();
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    public static int getPartialMaskCharIndex(int account) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return MASK_CHAR_DOT;
        int val = prefs.getInt(KEY_MASK_CHAR_PREFIX + getAccountScopeKey(account), MASK_CHAR_DOT);
        return (val >= MASK_CHAR_DOT && val <= MASK_CHAR_X) ? val : MASK_CHAR_DOT;
    }

    public static char getPartialMaskChar(int account) {
        int idx = getPartialMaskCharIndex(account);
        if (idx == MASK_CHAR_STAR) return '*';
        if (idx == MASK_CHAR_X) return 'X';
        return '\u2022';
    }

    public static void setPartialMaskCharIndex(int account, int charIdx) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return;
        int clean = (charIdx >= MASK_CHAR_DOT && charIdx <= MASK_CHAR_X) ? charIdx : MASK_CHAR_DOT;
        prefs.edit().putInt(KEY_MASK_CHAR_PREFIX + getAccountScopeKey(account), clean).apply();
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    public static int getNonContactDefaultPolicy(int account) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return PEER_POLICY_KEEP;
        int val = prefs.getInt(KEY_PEER_NON_CONTACT_POLICY_PREFIX + getAccountScopeKey(account), PEER_POLICY_KEEP);
        return (val >= PEER_POLICY_KEEP && val <= PEER_POLICY_HIDE_LABEL) ? val : PEER_POLICY_KEEP;
    }

    public static void setNonContactDefaultPolicy(int account, int policy) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return;
        int clean = (policy >= PEER_POLICY_KEEP && policy <= PEER_POLICY_HIDE_LABEL) ? policy : PEER_POLICY_KEEP;
        prefs.edit().putInt(KEY_PEER_NON_CONTACT_POLICY_PREFIX + getAccountScopeKey(account), clean).apply();
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    public static int getContactDefaultPolicy(int account) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return PEER_POLICY_KEEP;
        int val = prefs.getInt(KEY_PEER_CONTACT_POLICY_PREFIX + getAccountScopeKey(account), PEER_POLICY_KEEP);
        return (val >= PEER_POLICY_KEEP && val <= PEER_POLICY_HIDE_LABEL) ? val : PEER_POLICY_KEEP;
    }

    public static void setContactDefaultPolicy(int account, int policy) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) return;
        int clean = (policy >= PEER_POLICY_KEEP && policy <= PEER_POLICY_HIDE_LABEL) ? policy : PEER_POLICY_KEEP;
        prefs.edit().putInt(KEY_PEER_CONTACT_POLICY_PREFIX + getAccountScopeKey(account), clean).apply();
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    /**
     * Enables or disables own phone hiding seamlessly.
     */
    public static boolean setOwnHide(int account, boolean hide) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) {
            return false;
        }
        String scope = getAccountScopeKey(account);
        prefs.edit().putInt(KEY_OWN_MODE_PREFIX + scope, hide ? OWN_MODE_HIDE : OWN_MODE_DEFAULT).apply();
        revokeTempRevealInternal(account, false);
        notifyChanged(account, REASON_SETTINGS_CHANGED);
        return true;
    }

    /**
     * Sets or clears own local phone spoof seamlessly.
     */
    public static boolean setOwnSpoof(int account, @Nullable String rawPhone) {
        String trimmed = rawPhone != null ? rawPhone.trim() : "";
        if (TextUtils.isEmpty(trimmed)) {
            clearOwnRule(account);
            return true;
        }
        SharedPreferences prefs = getPrefs();
        if (prefs == null) {
            return false;
        }
        String scope = getAccountScopeKey(account);
        prefs.edit()
                .putString(KEY_OWN_SPOOF_PREFIX + scope, trimmed)
                .putInt(KEY_OWN_MODE_PREFIX + scope, OWN_MODE_SPOOF)
                .apply();
        revokeTempRevealInternal(account, false);
        notifyChanged(account, REASON_SETTINGS_CHANGED);
        return true;
    }

    public static void clearOwnRule(int account) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) {
            return;
        }
        String scope = getAccountScopeKey(account);
        prefs.edit()
                .putInt(KEY_OWN_MODE_PREFIX + scope, OWN_MODE_DEFAULT)
                .remove(KEY_OWN_SPOOF_PREFIX + scope)
                .apply();
        revokeTempRevealInternal(account, false);
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    public static void grantTempReveal(int account) {
        if (!isAllowEyeReveal(account)) {
            return;
        }
        int timeoutSec = getAutoRehideTimeoutSec(account);
        Runnable oldTimer = TEMP_REVEAL_TIMERS.get(account);
        if (oldTimer != null) {
            AndroidUtilities.cancelRunOnUIThread(oldTimer);
            TEMP_REVEAL_TIMERS.remove(account);
        }
        if (timeoutSec <= 0) {
            TEMP_REVEAL_DEADLINES.put(account, Long.MAX_VALUE);
            return;
        }
        long deadline = SystemClock.elapsedRealtime() + timeoutSec * 1000L;
        TEMP_REVEAL_DEADLINES.put(account, deadline);
        Runnable timer = () -> {
            TEMP_REVEAL_TIMERS.remove(account);
            TEMP_REVEAL_DEADLINES.remove(account);
            notifyChanged(account, REASON_TEMP_REVEAL_EXPIRED);
        };
        TEMP_REVEAL_TIMERS.put(account, timer);
        AndroidUtilities.runOnUIThread(timer, timeoutSec * 1000L);
        notifyChanged(account, REASON_TEMP_REVEAL_STARTED);
    }

    public static void revokeTempReveal(int account) {
        if (revokeTempRevealInternal(account, true)) {
            notifyChanged(account, REASON_TEMP_REVEAL_EXPIRED);
        }
    }

    private static boolean revokeTempRevealInternal(int account, boolean onlyIfActive) {
        boolean had = TEMP_REVEAL_DEADLINES.indexOfKey(account) >= 0;
        Runnable oldTimer = TEMP_REVEAL_TIMERS.get(account);
        if (oldTimer != null) {
            AndroidUtilities.cancelRunOnUIThread(oldTimer);
            TEMP_REVEAL_TIMERS.remove(account);
            had = true;
        }
        TEMP_REVEAL_DEADLINES.remove(account);
        return !onlyIfActive || had;
    }

    public static void onAppBackgrounded() {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (isAutoRehideOnBackground(a)) {
                revokeTempRevealInternal(a, false);
                notifyChanged(a, REASON_TEMP_REVEAL_EXPIRED);
            }
        }
    }

    public static boolean isTempRevealEffective(int account, boolean localRevealed) {
        if (!localRevealed || !isAllowEyeReveal(account)) {
            return false;
        }
        long deadline = TEMP_REVEAL_DEADLINES.get(account, -1L);
        if (deadline == -1L || deadline == Long.MAX_VALUE) {
            return true;
        }
        if (SystemClock.elapsedRealtime() >= deadline) {
            TEMP_REVEAL_DEADLINES.remove(account);
            return false;
        }
        return true;
    }

    public static int getTempRevealRemainingSec(int account) {
        long deadline = TEMP_REVEAL_DEADLINES.get(account, -1L);
        if (deadline <= 0L || deadline == Long.MAX_VALUE) {
            return 0;
        }
        long remainingMs = deadline - SystemClock.elapsedRealtime();
        if (remainingMs <= 0L) {
            return 0;
        }
        return (int) ((remainingMs + 999L) / 1000L);
    }

    @Nullable
    public static PeerRule getPeerRule(int account, long userId) {
        if (userId == 0) {
            return null;
        }
        long selfId = UserConfig.getInstance(account).getClientUserId();
        if (selfId > 0 && userId == selfId) {
            return null;
        }
        SharedPreferences prefs = getPrefs();
        if (prefs == null) {
            return null;
        }
        String key = buildPeerPrefKey(account, userId);
        String json = prefs.getString(key, null);
        if (TextUtils.isEmpty(json)) {
            return null;
        }
        return parsePeerRule(userId, json);
    }

    public static void setPeerRule(
            int account,
            long userId,
            int mode,
            @Nullable String customPhone,
            boolean alsoSpoiler,
            @Nullable String cachedName
    ) {
        setPeerRule(account, userId, mode, customPhone, alsoSpoiler, true, cachedName);
    }

    public static void setPeerRule(
            int account,
            long userId,
            int mode,
            @Nullable String customPhone,
            boolean alsoSpoiler,
            boolean autoFormat,
            @Nullable String cachedName
    ) {
        if (userId == 0) {
            return;
        }
        long selfId = UserConfig.getInstance(account).getClientUserId();
        if (selfId > 0 && userId == selfId) {
            return;
        }
        String trimmedPhone = customPhone != null ? customPhone.trim() : "";
        if (mode == PEER_MODE_DEFAULT || (mode == PEER_MODE_SPOOF && TextUtils.isEmpty(trimmedPhone))) {
            removePeerRule(account, userId);
            return;
        }
        SharedPreferences prefs = getPrefs();
        if (prefs == null) {
            return;
        }
        try {
            JSONObject obj = new JSONObject();
            obj.put("mode", mode);
            obj.put("phone", trimmedPhone);
            obj.put("spoiler", mode == PEER_MODE_SPOILER || alsoSpoiler);
            obj.put("autoFormat", autoFormat);
            obj.put("name", cachedName != null ? cachedName.trim() : "");
            obj.put("updatedAt", System.currentTimeMillis());
            prefs.edit().putString(buildPeerPrefKey(account, userId), obj.toString()).apply();
            notifyChanged(account, REASON_SETTINGS_CHANGED);
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    public static void removePeerRule(int account, long userId) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null || userId == 0) {
            return;
        }
        prefs.edit().remove(buildPeerPrefKey(account, userId)).apply();
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    @NonNull
    public static List<PeerRule> getPeerRules(int account) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) {
            return Collections.emptyList();
        }
        String prefix = KEY_PEER_PREFIX + getAccountScopeKey(account) + "_";
        ArrayList<PeerRule> rules = new ArrayList<>();
        Map<String, ?> all = prefs.getAll();
        for (Map.Entry<String, ?> entry : all.entrySet()) {
            String key = entry.getKey();
            if (key == null || !key.startsWith(prefix) || !(entry.getValue() instanceof String)) {
                continue;
            }
            try {
                long uid = Long.parseLong(key.substring(prefix.length()));
                PeerRule rule = parsePeerRule(uid, (String) entry.getValue());
                if (rule != null && rule.mode != PEER_MODE_DEFAULT) {
                    rules.add(rule);
                }
            } catch (Exception ignore) {
            }
        }
        Collections.sort(rules, (a, b) -> Long.compare(b.updatedAt, a.updatedAt));
        return rules;
    }

    public static int clearAllPeerRules(int account) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) {
            return 0;
        }
        String prefix = KEY_PEER_PREFIX + getAccountScopeKey(account) + "_";
        SharedPreferences.Editor editor = prefs.edit();
        int removed = 0;
        for (String key : prefs.getAll().keySet()) {
            if (key != null && key.startsWith(prefix)) {
                editor.remove(key);
                removed++;
            }
        }
        if (removed > 0) {
            editor.apply();
            notifyChanged(account, REASON_SETTINGS_CHANGED);
        }
        return removed;
    }

    @Nullable
    private static PeerRule parsePeerRule(long userId, String raw) {
        try {
            JSONObject obj = new JSONObject(raw);
            int mode = obj.optInt("mode", PEER_MODE_DEFAULT);
            String phone = obj.optString("phone", "");
            boolean spoiler = obj.optBoolean("spoiler", mode == PEER_MODE_SPOILER);
            boolean autoFormat = obj.optBoolean("autoFormat", true);
            String name = obj.optString("name", "");
            long updatedAt = obj.optLong("updatedAt", 0L);
            if (mode == PEER_MODE_SPOOF && TextUtils.isEmpty(phone.trim())) {
                return null;
            }
            return new PeerRule(userId, mode, phone, spoiler, autoFormat, name, updatedAt);
        } catch (Exception e) {
            return null;
        }
    }

    private static String buildPeerPrefKey(int account, long userId) {
        return KEY_PEER_PREFIX + getAccountScopeKey(account) + "_" + userId;
    }

    public static String formatDisplayPhone(@Nullable String raw) {
        return formatDisplayPhone(raw, true);
    }

    public static String formatDisplayPhone(@Nullable String raw, boolean autoFormat) {
        if (TextUtils.isEmpty(raw)) {
            return "";
        }
        String trimmed = raw.trim();
        if (!autoFormat) {
            return trimmed;
        }
        boolean hasMaskOrLetters = false;
        int digitCount = 0;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (Character.isDigit(c)) {
                digitCount++;
            } else if (c != '+' && c != ' ' && c != '-' && c != '(' && c != ')') {
                hasMaskOrLetters = true;
            }
        }
        if (hasMaskOrLetters || digitCount < 3) {
            return trimmed;
        }
        String digits = PhoneFormat.stripExceptNumbers(trimmed);
        if (TextUtils.isEmpty(digits)) {
            return trimmed;
        }
        String formatted = PhoneFormat.getInstance().format("+" + digits);
        return !TextUtils.isEmpty(formatted) ? formatted : ("+" + digits);
    }

    @NonNull
    public static String formatPartialMaskedPhone(@Nullable String rawOrFormatted, int account) {
        if (TextUtils.isEmpty(rawOrFormatted)) {
            return LocaleController.getString(R.string.MirrlyPhoneHiddenLabel);
        }
        String trimmed = rawOrFormatted.trim();
        String digits = PhoneFormat.stripExceptNumbers(trimmed);
        char maskChar = getPartialMaskChar(account);
        if (TextUtils.isEmpty(digits) || digits.length() < 4) {
            StringBuilder fallback = new StringBuilder();
            for (int i = 0; i < trimmed.length(); i++) {
                char c = trimmed.charAt(i);
                if (i == 0 && trimmed.length() > 2 && !Character.isDigit(c)) {
                    fallback.append(c);
                } else if (Character.isLetterOrDigit(c)) {
                    fallback.append(maskChar);
                } else {
                    fallback.append(c);
                }
            }
            return fallback.toString();
        }
        String formatted = PhoneFormat.getInstance().format("+" + digits);
        if (TextUtils.isEmpty(formatted)) {
            formatted = "+" + digits;
        }
        int totalDigits = 0;
        for (int i = 0; i < formatted.length(); i++) {
            if (Character.isDigit(formatted.charAt(i))) {
                totalDigits++;
            }
        }
        int countryDigitsCount = 0;
        int firstSpace = formatted.indexOf(' ');
        if (firstSpace > 0) {
            for (int i = 0; i < firstSpace; i++) {
                if (Character.isDigit(formatted.charAt(i))) {
                    countryDigitsCount++;
                }
            }
        }
        boolean showCountry = isPartialMaskShowCountry(account);
        int tailDigits = Math.min(getPartialMaskTailDigits(account), Math.max(0, totalDigits - (showCountry ? Math.max(countryDigitsCount, 1) : 1)));
        int keepPrefixDigits = showCountry ? Math.min(countryDigitsCount, Math.max(0, totalDigits - tailDigits)) : 0;

        StringBuilder out = new StringBuilder(formatted.length());
        int seenDigit = 0;
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (Character.isDigit(c)) {
                boolean keep = seenDigit < keepPrefixDigits || seenDigit >= (totalDigits - tailDigits);
                out.append(keep ? c : maskChar);
                seenDigit++;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    public static CharSequence applySpoilerSpan(@NonNull CharSequence text) {
        if (TextUtils.isEmpty(text)) {
            return text;
        }
        SpannableStringBuilder ssb = new SpannableStringBuilder(text);
        TextStyleSpan.TextStyleRun run = new TextStyleSpan.TextStyleRun();
        run.flags = TextStyleSpan.FLAG_STYLE_SPOILER;
        ssb.setSpan(new TextStyleSpan(run), 0, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return ssb;
    }

    @NonNull
    public static String resolveOwnHiddenPlaceholder(int account) {
        String custom = getOwnCustomPlaceholder(account);
        if (!TextUtils.isEmpty(custom)) {
            return custom;
        }
        return LocaleController.getString(R.string.MirrlyPhoneHiddenLabel);
    }

    @NonNull
    public static String resolveCheckPhoneBannerText(int account, @Nullable TLRPC.User selfUser) {
        if (selfUser == null) {
            return "";
        }
        String fallbackReal = !TextUtils.isEmpty(selfUser.phone)
                ? PhoneFormat.getInstance().format("+" + selfUser.phone)
                : "";
        if (!isScopeEnabled(account, SCOPE_CHECK_BANNER)) {
            return LocaleController.formatString(R.string.CheckPhoneNumber, fallbackReal);
        }
        int ownMode = getOwnMode(account);
        if (ownMode == OWN_MODE_HIDE || ownMode == OWN_MODE_SPOILER) {
            String custom = getOwnCustomPlaceholder(account);
            return TextUtils.isEmpty(custom)
                    ? LocaleController.getString(R.string.MirrlyPhoneCheckBannerHidden)
                    : LocaleController.formatString(R.string.CheckPhoneNumber, custom);
        }
        if (ownMode == OWN_MODE_PARTIAL_MASK) {
            return LocaleController.formatString(R.string.CheckPhoneNumber, formatPartialMaskedPhone(selfUser.phone, account));
        }
        if (ownMode == OWN_MODE_SPOOF) {
            int maskStyle = getOwnSpoofMaskStyle(account);
            String spoofed = formatDisplayPhone(getOwnSpoofPhone(account), isOwnSpoofAutoFormat(account));
            if (maskStyle == MASK_STYLE_PARTIAL) {
                spoofed = formatPartialMaskedPhone(spoofed, account);
            } else if (maskStyle == MASK_STYLE_SPOILER) {
                return LocaleController.getString(R.string.MirrlyPhoneCheckBannerHidden);
            }
            if (!TextUtils.isEmpty(spoofed)) {
                return LocaleController.formatString(R.string.CheckPhoneNumber, spoofed);
            }
        }
        return LocaleController.formatString(R.string.CheckPhoneNumber, fallbackReal);
    }

    @NonNull
    public static ResolvedPhone resolveSelfPhone(int account, @Nullable TLRPC.User selfUser, boolean tempRevealed) {
        return resolveSelfPhone(account, selfUser, tempRevealed, SCOPE_ALL);
    }

    @NonNull
    public static ResolvedPhone resolveSelfPhone(int account, @Nullable TLRPC.User selfUser, boolean tempRevealed, int scopeFlag) {
        String realRaw = selfUser != null && !TextUtils.isEmpty(selfUser.phone) ? selfUser.phone : "";
        String realFormatted = !TextUtils.isEmpty(realRaw) ? PhoneFormat.getInstance().format("+" + realRaw) : "";
        boolean hasReal = !TextUtils.isEmpty(realRaw);
        boolean realIsFragment = hasReal && realRaw.matches("888\\d{8}");
        boolean allowEye = isAllowEyeReveal(account);
        boolean effectiveReveal = isTempRevealEffective(account, tempRevealed);
        boolean blockCopy = isBlockRealPhoneCopy(account);

        if (scopeFlag != SCOPE_ALL && !isScopeEnabled(account, scopeFlag)) {
            String shown = hasReal ? realFormatted : LocaleController.getString(R.string.NumberUnknown);
            return new ResolvedPhone(
                    true, true, false, false, false, false, false, false,
                    hasReal && !blockCopy, blockCopy && hasReal,
                    realIsFragment, shown, shown, (hasReal && !blockCopy) ? ("+" + realRaw) : null
            );
        }

        int ownMode = getOwnMode(account);

        if (ownMode == OWN_MODE_HIDE || ownMode == OWN_MODE_SPOILER || ownMode == OWN_MODE_PARTIAL_MASK) {
            if (effectiveReveal) {
                String shown = hasReal ? realFormatted : LocaleController.getString(R.string.NumberUnknown);
                return new ResolvedPhone(
                        true, true, false, false, false, false, true, allowEye,
                        hasReal && !blockCopy, blockCopy && hasReal,
                        realIsFragment, shown, shown, (hasReal && !blockCopy) ? ("+" + realRaw) : null
                );
            }
            if (ownMode == OWN_MODE_SPOILER) {
                String baseText = hasReal ? realFormatted : LocaleController.getString(R.string.NumberUnknown);
                return new ResolvedPhone(
                        true, true, false, true, false, false, true, allowEye,
                        false, blockCopy && hasReal,
                        realIsFragment, applySpoilerSpan(baseText), resolveOwnHiddenPlaceholder(account), null
                );
            }
            if (ownMode == OWN_MODE_PARTIAL_MASK) {
                String masked = formatPartialMaskedPhone(realRaw, account);
                return new ResolvedPhone(
                        true, true, false, false, true, false, true, allowEye,
                        false, blockCopy && hasReal,
                        realIsFragment, masked, masked, null
                );
            }
            String hiddenLabel = resolveOwnHiddenPlaceholder(account);
            return new ResolvedPhone(
                    true, true, true, false, false, false, true, allowEye,
                    false, blockCopy && hasReal,
                    false, hiddenLabel, hiddenLabel, null
            );
        }

        if (ownMode == OWN_MODE_SPOOF) {
            boolean eyeOnSpoof = allowEye && isOwnSpoofAllowEye(account);
            if (eyeOnSpoof && effectiveReveal) {
                String shown = hasReal ? realFormatted : LocaleController.getString(R.string.NumberUnknown);
                return new ResolvedPhone(
                        true, true, false, false, false, true, true, true,
                        hasReal && !blockCopy, blockCopy && hasReal,
                        realIsFragment, shown, shown, (hasReal && !blockCopy) ? ("+" + realRaw) : null
                );
            }
            String rawSpoof = getOwnSpoofPhone(account);
            String formattedSpoof = formatDisplayPhone(rawSpoof, isOwnSpoofAutoFormat(account));
            int maskStyle = getOwnSpoofMaskStyle(account);
            boolean isFrag = isOwnSpoofFragmentBadge(account) || rawSpoof.replaceAll("[^0-9]", "").matches("888\\d{8}");
            boolean eyeAvailable = eyeOnSpoof || (allowEye && maskStyle == MASK_STYLE_SPOILER);
            if (maskStyle == MASK_STYLE_SPOILER) {
                return new ResolvedPhone(
                        true, true, false, true, false, true, true, eyeAvailable,
                        false, false, isFrag,
                        applySpoilerSpan(formattedSpoof), formattedSpoof, null
                );
            }
            if (maskStyle == MASK_STYLE_PARTIAL) {
                String masked = formatPartialMaskedPhone(formattedSpoof, account);
                return new ResolvedPhone(
                        true, true, false, false, true, true, true, eyeAvailable,
                        !TextUtils.isEmpty(masked), false, isFrag,
                        masked, masked, !TextUtils.isEmpty(masked) ? masked : null
                );
            }
            return new ResolvedPhone(
                    true, true, false, false, false, true, true, eyeAvailable,
                    !TextUtils.isEmpty(formattedSpoof), false, isFrag,
                    formattedSpoof, formattedSpoof, formattedSpoof
            );
        }

        String shown = hasReal ? realFormatted : LocaleController.getString(R.string.NumberUnknown);
        return new ResolvedPhone(
                true, true, false, false, false, false, false, false,
                hasReal, false, realIsFragment, shown, shown, hasReal ? ("+" + realRaw) : null
        );
    }

    @NonNull
    public static ResolvedPhone resolveUserPhone(
            int account,
            @Nullable TLRPC.User user,
            @Nullable String vcardPhone,
            boolean tempRevealed
    ) {
        return resolveUserPhone(account, user, vcardPhone, tempRevealed, SCOPE_PROFILE);
    }

    @NonNull
    public static ResolvedPhone resolveUserPhone(
            int account,
            @Nullable TLRPC.User user,
            @Nullable String vcardPhone,
            boolean tempRevealed,
            int selfScopeFlag
    ) {
        long selfId = UserConfig.getInstance(account).getClientUserId();
        if (user != null && selfId > 0 && user.id == selfId) {
            return resolveSelfPhone(account, user, tempRevealed, selfScopeFlag);
        }

        PeerRule peerRule = user != null ? getPeerRule(account, user.id) : null;
        String baseRaw = !TextUtils.isEmpty(vcardPhone)
                ? vcardPhone
                : (user != null && !TextUtils.isEmpty(user.phone) ? user.phone : "");
        boolean hasServerOrVcard = !TextUtils.isEmpty(baseRaw);
        boolean baseIsFragment = hasServerOrVcard && PhoneFormat.stripExceptNumbers(baseRaw).matches("888\\d{8}");
        boolean allowEye = isAllowEyeReveal(account);
        boolean effectiveReveal = isTempRevealEffective(account, tempRevealed);

        if (peerRule != null && peerRule.mode == PEER_MODE_FORCE_SHOW) {
            if (hasServerOrVcard) {
                String formatted = PhoneFormat.getInstance().format("+" + baseRaw);
                return new ResolvedPhone(
                        true, false, false, false, false, false, true, false,
                        true, false, baseIsFragment, formatted, formatted, "+" + baseRaw
                );
            }
            String hidden = LocaleController.getString(R.string.PhoneHidden);
            return new ResolvedPhone(false, false, false, false, false, false, true, false, false, false, false, hidden, hidden, null);
        }

        if (peerRule != null && peerRule.mode == PEER_MODE_SPOOF) {
            String spoofFormatted = formatDisplayPhone(peerRule.customPhone, peerRule.autoFormat);
            boolean useSpoiler = peerRule.alsoSpoiler;
            boolean showSpoiler = useSpoiler && !effectiveReveal;
            CharSequence display = showSpoiler ? applySpoilerSpan(spoofFormatted) : spoofFormatted;
            boolean isFrag = peerRule.customPhone.replaceAll("[^0-9]", "").matches("888\\d{8}");
            return new ResolvedPhone(
                    true, false, false, showSpoiler, false, true, true,
                    useSpoiler && allowEye, !showSpoiler && !TextUtils.isEmpty(spoofFormatted),
                    false, isFrag, display, spoofFormatted, !showSpoiler ? spoofFormatted : null
            );
        }

        int effectivePolicy = PEER_POLICY_KEEP;
        if (peerRule != null && peerRule.mode == PEER_MODE_SPOILER) {
            effectivePolicy = PEER_POLICY_SPOILER;
        } else if (peerRule != null && peerRule.mode == PEER_MODE_PARTIAL_MASK) {
            effectivePolicy = PEER_POLICY_PARTIAL_MASK;
        } else if (user != null && !user.bot && !user.support && hasServerOrVcard) {
            boolean isContact = ContactsController.getInstance(account).contactsDict.get(user.id) != null;
            effectivePolicy = isContact ? getContactDefaultPolicy(account) : getNonContactDefaultPolicy(account);
        }

        if (hasServerOrVcard && effectivePolicy != PEER_POLICY_KEEP) {
            return resolveByPeerPolicy(account, baseRaw, effectivePolicy, peerRule != null, effectiveReveal, allowEye, baseIsFragment);
        }

        if (hasServerOrVcard) {
            String formatted = PhoneFormat.getInstance().format("+" + baseRaw);
            return new ResolvedPhone(
                    true, false, false, false, false, false, false, false,
                    true, false, baseIsFragment, formatted, formatted, "+" + baseRaw
            );
        }

        String hidden = LocaleController.getString(R.string.PhoneHidden);
        return new ResolvedPhone(
                false, false, false, false, false, false, false, false,
                false, false, false, hidden, hidden, null
        );
    }

    /**
     * Resolves a preview phone sample under a default peer policy without persisting a user rule.
     */
    @NonNull
    public static ResolvedPhone resolveSamplePolicyPhone(int account, @NonNull String sampleRaw, int policy, boolean tempRevealed) {
        String digits = PhoneFormat.stripExceptNumbers(sampleRaw);
        if (TextUtils.isEmpty(digits)) {
            digits = "79991234567";
        }
        boolean allowEye = isAllowEyeReveal(account);
        boolean effectiveReveal = isTempRevealEffective(account, tempRevealed);
        boolean isFrag = digits.matches("888\\d{8}");
        if (policy == PEER_POLICY_KEEP) {
            String formatted = PhoneFormat.getInstance().format("+" + digits);
            return new ResolvedPhone(true, false, false, false, false, false, false, false, true, false, isFrag, formatted, formatted, "+" + digits);
        }
        return resolveByPeerPolicy(account, digits, policy, false, effectiveReveal, allowEye, isFrag);
    }

    @NonNull
    private static ResolvedPhone resolveByPeerPolicy(
            int account,
            @NonNull String baseRaw,
            int effectivePolicy,
            boolean fromCustomRule,
            boolean effectiveReveal,
            boolean allowEye,
            boolean baseIsFragment
    ) {
        String formatted = PhoneFormat.getInstance().format("+" + baseRaw);
        if (effectiveReveal) {
            return new ResolvedPhone(
                    true, false, false, false, false, false, fromCustomRule, allowEye,
                    true, false, baseIsFragment, formatted, formatted, "+" + baseRaw
            );
        }
        if (effectivePolicy == PEER_POLICY_HIDE_LABEL) {
            String lbl = LocaleController.getString(R.string.MirrlyPhoneHiddenLabel);
            return new ResolvedPhone(
                    true, false, true, false, false, false, fromCustomRule, allowEye,
                    false, false, false, lbl, lbl, null
            );
        }
        if (effectivePolicy == PEER_POLICY_PARTIAL_MASK) {
            String masked = formatPartialMaskedPhone(baseRaw, account);
            return new ResolvedPhone(
                    true, false, false, false, true, false, fromCustomRule, allowEye,
                    false, false, baseIsFragment, masked, masked, null
            );
        }
        return new ResolvedPhone(
                true, false, false, true, false, false, fromCustomRule, allowEye,
                false, false, baseIsFragment, applySpoilerSpan(formatted), formatted, null
        );
    }

    /**
     * Safe fallback replacement for UserObject.getUserName when first/last names are empty.
     * Avoids calling UserObject.getUserName directly to prevent recursion.
     */
    @NonNull
    public static String resolveEmptyNamePhoneFallback(@NonNull TLRPC.User user) {
        if (TextUtils.isEmpty(user.phone)) {
            return "";
        }
        int account = UserConfig.selectedAccount;
        if (user.self) {
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                if (UserConfig.getInstance(a).getClientUserId() == user.id) {
                    account = a;
                    break;
                }
            }
            if (isOwnProtected(account) && isScopeEnabled(account, SCOPE_FALLBACK_AND_CARDS)) {
                ResolvedPhone resolved = resolveSelfPhone(account, user, false, SCOPE_FALLBACK_AND_CARDS);
                if (resolved.spoilered || resolved.hiddenLabel) {
                    return resolveOwnHiddenPlaceholder(account);
                }
                return resolved.plainDisplayText;
            }
            return PhoneFormat.getInstance().format("+" + user.phone);
        }
        if (isScopeEnabled(account, SCOPE_FALLBACK_AND_CARDS)) {
            ResolvedPhone resolved = resolveUserPhone(account, user, null, false, SCOPE_FALLBACK_AND_CARDS);
            if (resolved.hiddenLabel || resolved.spoilered) {
                return LocaleController.getString(R.string.MirrlyPhoneHiddenLabel);
            }
            if (resolved.masked || resolved.spoofed) {
                return resolved.plainDisplayText;
            }
        }
        return PhoneFormat.getInstance().format("+" + user.phone);
    }

    @NonNull
    public static String generatePreset(int presetType, @Nullable TLRPC.User selfUser) {
        if (presetType == PRESET_COLLECTIBLE_888) {
            int p1 = RANDOM.nextInt(10000);
            int p2 = RANDOM.nextInt(10000);
            return String.format(Locale.US, "+888 %04d %04d", p1, p2);
        }
        if (presetType == PRESET_MASKED_TAIL) {
            String raw = selfUser != null && !TextUtils.isEmpty(selfUser.phone)
                    ? PhoneFormat.stripExceptNumbers(selfUser.phone)
                    : "";
            if (raw.length() >= 6) {
                String tail = raw.substring(raw.length() - 4);
                String prefix = raw.length() >= 11 && raw.startsWith("7")
                        ? "+7"
                        : (raw.startsWith("1") ? "+1" : ("+" + raw.substring(0, Math.min(2, raw.length() - 4))));
                return prefix + " \u2022\u2022\u2022 \u2022\u2022\u2022-" + tail.substring(0, 2) + "-" + tail.substring(2, 4);
            }
            return "+7 \u2022\u2022\u2022 \u2022\u2022\u2022-00-42";
        }
        if (presetType == PRESET_RANDOM_RU) {
            int p1 = 900 + RANDOM.nextInt(99);
            int p2 = 100 + RANDOM.nextInt(899);
            int p3 = 10 + RANDOM.nextInt(89);
            int p4 = 10 + RANDOM.nextInt(89);
            return String.format(Locale.US, "+7 (%03d) %03d-%02d-%02d", p1, p2, p3, p4);
        }
        if (presetType == PRESET_RANDOM_UK) {
            int p1 = 7100 + RANDOM.nextInt(899);
            int p2 = 100000 + RANDOM.nextInt(899999);
            return String.format(Locale.US, "+44 %04d %06d", p1, p2);
        }
        if (presetType == PRESET_HIDDEN_TEXT) {
            return LocaleController.getString(R.string.MirrlyPhoneHiddenLabel);
        }
        int a = 200 + RANDOM.nextInt(799);
        int b = 100 + RANDOM.nextInt(899);
        int c = 1000 + RANDOM.nextInt(9000);
        return String.format(Locale.US, "+1 (%03d) %03d-%04d", a, b, c);
    }

    @NonNull
    public static String resolveUserDisplayName(@Nullable TLRPC.User user, long fallbackUserId) {
        if (user != null) {
            String formatted = AndroidUtilities.removeRTL(AndroidUtilities.removeDiacritics(
                    ContactsController.formatName(user.first_name, user.last_name)
            ));
            if (!TextUtils.isEmpty(formatted)) {
                return formatted;
            }
            String username = user.username;
            if (TextUtils.isEmpty(username) && user.usernames != null) {
                for (int i = 0; i < user.usernames.size(); i++) {
                    TLRPC.TL_username u = user.usernames.get(i);
                    if (u != null && u.active && !TextUtils.isEmpty(u.username)) {
                        username = u.username;
                        break;
                    }
                }
            }
            if (!TextUtils.isEmpty(username)) {
                return "@" + username;
            }
        }
        return "ID " + fallbackUserId;
    }

    public static void notifyChanged(int account) {
        notifyChanged(account, REASON_SETTINGS_CHANGED);
    }

    public static void notifyChanged(int account, int reason) {
        AndroidUtilities.runOnUIThread(() -> {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyPhonePrivacyChanged, account, reason);
            NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_PHONE);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_PHONE);
        });
    }
}
