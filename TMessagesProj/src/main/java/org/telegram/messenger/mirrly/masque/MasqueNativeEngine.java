package org.telegram.messenger.mirrly.masque;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;
import org.telegram.messenger.FileLog;

/**
 * JNI bridge for the isolated libmirrlymasque.so Cloudflare WARP MASQUE engine.
 * Runs in user-space ConnectIp SOCKS5/HTTP proxy mode without Android VpnService.
 */
@Keep
public final class MasqueNativeEngine {

    public static final int START_OK = 0;
    public static final int START_ALREADY_RUNNING = 1;
    public static final int START_INVALID_IDENTITY = 2;
    public static final int START_INVALID_CONFIG = 3;
    public static final int START_TRANSPORT_FAILURE = 5;
    public static final int START_PLATFORM_FAILURE = 6;

    public static final int BIND_RESULT_BOUND = 0;
    public static final int BIND_RESULT_STALE = 1;
    public static final int BIND_RESULT_REJECTED = 2;

    public static final int FAMILY_IPV4 = 1;
    public static final int FAMILY_IPV6 = 2;
    public static final int FAMILY_AUTHORITATIVE = 4;

    private static final boolean LIBRARY_LOADED;
    private static final @Nullable String LOAD_ERROR;

    static {
        boolean loaded = false;
        String err = null;
        try {
            System.loadLibrary("mirrlymasque");
            loaded = true;
        } catch (Throwable t) {
            err = t.getClass().getSimpleName() + ": " + t.getMessage();
            FileLog.e("MasqueNativeEngine: failed to load libmirrlymasque.so", t);
        }
        LIBRARY_LOADED = loaded;
        LOAD_ERROR = err;
    }

    private MasqueNativeEngine() {
    }

    @Keep
    public interface RegistrationProgressCallback {
        @Keep
        void onProgress(int percent, @NonNull String stage);
    }

    @Keep
    public interface ServiceCallback {
        @Keep
        int bindSocketToUnderlyingGeneration(int fd, long expectedGeneration, boolean requireVpnProtection);

        @Keep
        int getUnderlyingFamilyMask();

        @Keep
        long getUnderlyingNetworkGeneration();

        @Keep
        long[] getUnderlyingRecoverySnapshot();

        @Keep
        String[] resolveUnderlyingHost(String host);

        @Keep
        String[] getUnderlyingDnsServers();

        @Keep
        boolean onIdentityRefreshed(byte[] portableJsonBytes);

        @Keep
        byte[] loadWgIdentityJson();

        @Keep
        boolean onWgIdentitySaved(byte[] wgJsonBytes);
    }

    public static final class RegistrationResult {
        public final boolean ok;
        public final @NonNull String identityJson;
        public final @NonNull String deviceId;
        public final @NonNull String ipv4;
        public final @NonNull String ipv6;
        public final @NonNull String entitlement;
        public final @NonNull String accountType;
        public final boolean hasLicense;
        public final @NonNull String error;

        RegistrationResult(
                boolean ok,
                @NonNull String identityJson,
                @NonNull String deviceId,
                @NonNull String ipv4,
                @NonNull String ipv6,
                @NonNull String entitlement,
                @NonNull String accountType,
                boolean hasLicense,
                @NonNull String error
        ) {
            this.ok = ok;
            this.identityJson = identityJson;
            this.deviceId = deviceId;
            this.ipv4 = ipv4;
            this.ipv6 = ipv6;
            this.entitlement = entitlement;
            this.accountType = accountType;
            this.hasLicense = hasLicense;
            this.error = error;
        }
    }

    public static final class IdentityInspection {
        public final boolean valid;
        public final boolean hasPrivateKey;
        public final @NonNull String deviceId;
        public final @NonNull String ipv4;
        public final @NonNull String ipv6;
        public final @NonNull String entitlement;
        public final @NonNull String accountType;
        public final boolean hasLicense;
        public final @NonNull String error;

        IdentityInspection(
                boolean valid,
                boolean hasPrivateKey,
                @NonNull String deviceId,
                @NonNull String ipv4,
                @NonNull String ipv6,
                @NonNull String entitlement,
                @NonNull String accountType,
                boolean hasLicense,
                @NonNull String error
        ) {
            this.valid = valid;
            this.hasPrivateKey = hasPrivateKey;
            this.deviceId = deviceId;
            this.ipv4 = ipv4;
            this.ipv6 = ipv6;
            this.entitlement = entitlement;
            this.accountType = accountType;
            this.hasLicense = hasLicense;
            this.error = error;
        }
    }

    public static final class EngineStatus {
        public final @NonNull String phase;
        public final @NonNull String transport;
        public final @NonNull String endpointFamily;
        public final boolean ipv4Available;
        public final boolean ipv6Available;
        public final int socksPort;
        public final int httpPort;
        public final long txBytes;
        public final long rxBytes;
        public final long reconnectCount;
        public final @NonNull String errorCode;
        public final @NonNull String errorMessage;

        public static final EngineStatus STOPPED = new EngineStatus(
                "stopped", "", "", false, false, 0, 0, 0L, 0L, 0L, "", ""
        );

        EngineStatus(
                @NonNull String phase,
                @NonNull String transport,
                @NonNull String endpointFamily,
                boolean ipv4Available,
                boolean ipv6Available,
                int socksPort,
                int httpPort,
                long txBytes,
                long rxBytes,
                long reconnectCount,
                @NonNull String errorCode,
                @NonNull String errorMessage
        ) {
            this.phase = phase;
            this.transport = transport;
            this.endpointFamily = endpointFamily;
            this.ipv4Available = ipv4Available;
            this.ipv6Available = ipv6Available;
            this.socksPort = socksPort;
            this.httpPort = httpPort;
            this.txBytes = txBytes;
            this.rxBytes = rxBytes;
            this.reconnectCount = reconnectCount;
            this.errorCode = errorCode;
            this.errorMessage = errorMessage;
        }

        public boolean isReady() {
            return ("connected".equals(phase) || "running".equals(phase))
                    && socksPort > 0 && socksPort <= 65535;
        }

        public boolean isConnectingOrReconnecting() {
            return "reconnecting".equals(phase)
                    || "starting".equals(phase)
                    || phase.startsWith("connecting");
        }

        public boolean hasLiveSession() {
            return socksPort > 0 && (isReady() || isConnectingOrReconnecting());
        }
    }

    public static boolean isLibraryLoaded() {
        return LIBRARY_LOADED;
    }

    @Nullable
    public static String getLoadError() {
        return LOAD_ERROR;
    }

    @NonNull
    public static RegistrationResult registerFree(
            @NonNull String deviceName,
            @NonNull String locale,
            @Nullable RegistrationProgressCallback progressCallback
    ) {
        if (!LIBRARY_LOADED) {
            return new RegistrationResult(false, "", "", "", "", "free", "free", false, LOAD_ERROR != null ? LOAD_ERROR : "native_library_not_loaded");
        }
        try {
            String raw = nativeRegisterFree(deviceName, locale, progressCallback);
            JSONObject json = new JSONObject(raw != null ? raw : "{}");
            return new RegistrationResult(
                    json.optBoolean("ok", false),
                    json.optString("identityJson", ""),
                    json.optString("deviceId", ""),
                    json.optString("ipv4", ""),
                    json.optString("ipv6", ""),
                    json.optString("entitlement", "free"),
                    json.optString("accountType", "free"),
                    json.optBoolean("hasLicense", false),
                    json.optString("error", "")
            );
        } catch (Throwable t) {
            return new RegistrationResult(false, "", "", "", "", "free", "free", false, t.getMessage() != null ? t.getMessage() : "jni_error");
        }
    }

    @NonNull
    public static IdentityInspection inspectIdentity(@Nullable String identityJson) {
        if (!LIBRARY_LOADED || identityJson == null || identityJson.isEmpty()) {
            return new IdentityInspection(false, false, "", "", "", "free", "free", false, "invalid_input");
        }
        try {
            String raw = nativeInspectIdentity(identityJson);
            JSONObject json = new JSONObject(raw != null ? raw : "{}");
            boolean valid = json.optBoolean("valid", json.optBoolean("ok", false));
            boolean hasPrivateKey = json.optBoolean("hasPrivateKey", valid);
            return new IdentityInspection(
                    valid,
                    hasPrivateKey,
                    json.optString("deviceId", ""),
                    json.optString("ipv4", ""),
                    json.optString("ipv6", ""),
                    json.optString("entitlement", "free"),
                    json.optString("accountType", "free"),
                    json.optBoolean("hasLicense", false),
                    json.optString("error", "")
            );
        } catch (Throwable t) {
            return new IdentityInspection(false, false, "", "", "", "free", "free", false, t.getMessage() != null ? t.getMessage() : "jni_error");
        }
    }

    public static int startProxy(
            @NonNull String identityJson,
            @NonNull String configJson,
            @NonNull ServiceCallback serviceCallback
    ) {
        if (!LIBRARY_LOADED) {
            return START_PLATFORM_FAILURE;
        }
        try {
            return nativeStartProxy(identityJson, configJson, serviceCallback);
        } catch (Throwable t) {
            FileLog.e("MasqueNativeEngine: nativeStartProxy threw", t);
            return START_PLATFORM_FAILURE;
        }
    }

    public static void stopProxy() {
        if (!LIBRARY_LOADED) {
            return;
        }
        try {
            nativeStopProxy();
        } catch (Throwable t) {
            FileLog.e("MasqueNativeEngine: nativeStopProxy threw", t);
        }
    }

    public static void notifyNetworkChanged(long generation) {
        if (!LIBRARY_LOADED) {
            return;
        }
        try {
            nativeNotifyNetworkChanged(generation);
        } catch (Throwable ignore) {
        }
    }

    public static void wakeRecovery() {
        if (!LIBRARY_LOADED) {
            return;
        }
        try {
            nativeWakeRecovery();
        } catch (Throwable ignore) {
        }
    }

    @NonNull
    public static EngineStatus getStatus() {
        if (!LIBRARY_LOADED) {
            return new EngineStatus("error", "", "", false, false, 0, 0, 0L, 0L, 0L, "native_not_loaded", LOAD_ERROR != null ? LOAD_ERROR : "");
        }
        try {
            String raw = nativeGetStatusJson();
            if (raw == null || raw.isEmpty()) {
                return EngineStatus.STOPPED;
            }
            JSONObject json = new JSONObject(raw);
            return new EngineStatus(
                    json.optString("phase", "stopped"),
                    json.optString("transport", ""),
                    json.optString("endpointFamily", ""),
                    json.optBoolean("ipv4Available", false),
                    json.optBoolean("ipv6Available", false),
                    json.optInt("socksPort", 0),
                    json.optInt("httpPort", 0),
                    json.optLong("txBytes", 0L),
                    json.optLong("rxBytes", 0L),
                    json.optLong("reconnectCount", 0L),
                    json.optString("errorCode", ""),
                    json.optString("errorMessage", "")
            );
        } catch (Throwable t) {
            return EngineStatus.STOPPED;
        }
    }

    @NonNull
    public static String buildStartConfigJson(
            @NonNull String transport,
            @NonNull String tlsFingerprint,
            @NonNull String congestionControl,
            @NonNull String ipPolicy,
            int mtu,
            int socksPort,
            int httpPort
    ) {
        return buildStartConfigJson(transport, tlsFingerprint, congestionControl, ipPolicy, mtu, socksPort, httpPort, null);
    }

    @NonNull
    public static String buildStartConfigJson(
            @NonNull String transport,
            @NonNull String tlsFingerprint,
            @NonNull String congestionControl,
            @NonNull String ipPolicy,
            int mtu,
            int socksPort,
            int httpPort,
            @Nullable String sni
    ) {
        try {
            JSONObject json = new JSONObject();
            json.put("transport", transport);
            json.put("tlsFingerprint", tlsFingerprint);
            json.put("congestionControl", congestionControl);
            json.put("ipPolicy", ipPolicy);
            json.put("mtu", mtu);
            json.put("socksPort", socksPort);
            json.put("httpPort", httpPort);
            if (sni != null && !sni.trim().isEmpty()) {
                json.put("sni", sni.trim());
            }
            return json.toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    @Keep
    public static native String nativeRegisterFree(String deviceName, String locale, Object progressCallback);

    @Keep
    public static native String nativeInspectIdentity(String identityJson);

    @Keep
    public static native int nativeStartProxy(String identityJson, String configJson, Object serviceCallback);

    @Keep
    public static native void nativeStopProxy();

    @Keep
    public static native void nativeNotifyNetworkChanged(long generation);

    @Keep
    public static native void nativeWakeRecovery();

    @Keep
    public static native String nativeGetStatusJson();
}
