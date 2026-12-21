package org.telegram.messenger.mirrly;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.HashMap;

/**
 * Pure snapshot and startup-evaluation policy for the one-time network &amp; media
 * defaults migration notice shown only to previously installed MirrlyGram users.
 */
public final class MirrlyNetworkDefaultsPolicy {

    public static final String STATE_UNSET = "";
    public static final String STATE_PENDING = "pending";
    public static final String STATE_ACCEPTED = "accepted";
    public static final String STATE_DECLINED = "declined";

    private MirrlyNetworkDefaultsPolicy() {
    }

    public static final class Snapshot {
        public final boolean flowsealPerDcEnabled;
        public final boolean forceCellularProfile;
        public final boolean tlsSplitAllDomains;
        public final boolean wsHttpFallback;
        public final boolean socks5SafeMediaHandshake;
        public final boolean mediaCdnStripe;

        public Snapshot(
                boolean flowsealPerDcEnabled,
                boolean forceCellularProfile,
                boolean tlsSplitAllDomains,
                boolean wsHttpFallback,
                boolean socks5SafeMediaHandshake,
                boolean mediaCdnStripe
        ) {
            this.flowsealPerDcEnabled = flowsealPerDcEnabled;
            this.forceCellularProfile = forceCellularProfile;
            this.tlsSplitAllDomains = tlsSplitAllDomains;
            this.wsHttpFallback = wsHttpFallback;
            this.socks5SafeMediaHandshake = socks5SafeMediaHandshake;
            this.mediaCdnStripe = mediaCdnStripe;
        }

        public static Snapshot legacyPreV3Defaults() {
            return new Snapshot(false, false, false, false, false, false);
        }

        public static Snapshot optimalDefaults() {
            return new Snapshot(true, false, true, true, true, true);
        }

        @NonNull
        public String serialize() {
            return "flowseal_per_dc=" + flowsealPerDcEnabled + "\n"
                    + "force_cellular=" + forceCellularProfile + "\n"
                    + "tls_split_all=" + tlsSplitAllDomains + "\n"
                    + "ws_http_fallback=" + wsHttpFallback + "\n"
                    + "socks5_safe_media=" + socks5SafeMediaHandshake + "\n"
                    + "media_cdn_stripe=" + mediaCdnStripe;
        }

        @NonNull
        public static Snapshot deserialize(@Nullable String raw) {
            Snapshot def = legacyPreV3Defaults();
            if (raw == null || raw.trim().isEmpty()) {
                return def;
            }
            HashMap<String, String> map = new HashMap<>();
            String[] lines = raw.split("\\r?\\n");
            for (String line : lines) {
                int idx = line.indexOf('=');
                if (idx > 0) {
                    map.put(line.substring(0, idx).trim(), line.substring(idx + 1).trim());
                }
            }
            return new Snapshot(
                    parseBool(map.get("flowseal_per_dc"), def.flowsealPerDcEnabled),
                    parseBool(map.get("force_cellular"), def.forceCellularProfile),
                    parseBool(map.get("tls_split_all"), def.tlsSplitAllDomains),
                    parseBool(map.get("ws_http_fallback"), def.wsHttpFallback),
                    parseBool(map.get("socks5_safe_media"), def.socks5SafeMediaHandshake),
                    parseBool(map.get("media_cdn_stripe"), def.mediaCdnStripe)
            );
        }

        private static boolean parseBool(@Nullable String value, boolean fallback) {
            if ("true".equalsIgnoreCase(value)) {
                return true;
            }
            if ("false".equalsIgnoreCase(value)) {
                return false;
            }
            return fallback;
        }
    }

    public static final class StartupEvaluation {
        @NonNull
        public final String nextNoticeState;
        public final boolean applyOptimalDefaults;
        @Nullable
        public final Snapshot saveBackupSnapshot;

        public StartupEvaluation(
                @NonNull String nextNoticeState,
                boolean applyOptimalDefaults,
                @Nullable Snapshot saveBackupSnapshot
        ) {
            this.nextNoticeState = nextNoticeState;
            this.applyOptimalDefaults = applyOptimalDefaults;
            this.saveBackupSnapshot = saveBackupSnapshot;
        }
    }

    @NonNull
    public static StartupEvaluation evaluateStartup(
            boolean hadPriorInstallation,
            @Nullable String existingNoticeState,
            boolean v3AlreadyMigrated,
            boolean hasExistingBackup,
            @NonNull Snapshot preResetSnapshot
    ) {
        String state = existingNoticeState != null ? existingNoticeState : STATE_UNSET;
        if (STATE_PENDING.equals(state) || STATE_ACCEPTED.equals(state) || STATE_DECLINED.equals(state)) {
            return new StartupEvaluation(state, false, null);
        }

        if (!hadPriorInstallation) {
            return new StartupEvaluation(STATE_ACCEPTED, true, null);
        }

        Snapshot backup = null;
        if (!v3AlreadyMigrated) {
            backup = preResetSnapshot;
        } else if (!hasExistingBackup) {
            backup = Snapshot.legacyPreV3Defaults();
        }

        return new StartupEvaluation(STATE_PENDING, !v3AlreadyMigrated, backup);
    }
}
