package org.telegram.messenger.mirrly;

import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.mirrly.masque.MasqueNativeEngine;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.utils.proxy.ProxySettings;

import java.io.File;
import java.io.FileOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bounded in-memory diagnostic ring buffer, privacy sanitizer, and full GitHub Issues
 * report builder for connection, VPN, calibration, and packet-stage failures.
 * Zero disk I/O on the hot path and strict redaction of secrets, local IPs, SSID/BSSID,
 * custom worker domains, and external proxy hostnames.
 */
public final class MirrlyConnectionDiagnostics {

    private static final int RING_CAPACITY = 180;
    private static final int MAX_MESSAGE_LEN = 320;
    private static final String DIAG_EXPORT_FILE = "mirrly_connection_diag.txt";

    private static final Pattern PATTERN_ROUTE_IP = Pattern.compile("(?i)\\b(v[46]):[^\\s|,;)\\]\"'\\\\}]+");
    private static final Pattern PATTERN_MTPROTO_SECRET = Pattern.compile("(?<![0-9a-fA-F])(?:ee|dd)[0-9a-fA-F]{32,}(?![0-9a-fA-F])");
    private static final Pattern PATTERN_AUTH_IN_URL = Pattern.compile("(?i)(https?|socks5?|wss?)://[^/@\\s:]+:[^/@\\s]+@");
    private static final Pattern PATTERN_KV_SECRET = Pattern.compile("(?i)\\b(secret|password|pass|token|authorization|auth|apikey|api_key|bearer)\\s*[:=]\\s*[^\\s,;&]+");
    private static final Pattern PATTERN_IPV4 = Pattern.compile("\\b(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\b");
    private static final Pattern PATTERN_IPV6_PRIVATE = Pattern.compile("(?i)(?<![0-9a-z])(?:fe80:[0-9a-f:%]*|f[cd][0-9a-f]{2}:[0-9a-f:%]*)");
    private static final Pattern PATTERN_WIFI_TOKEN = Pattern.compile("(?i)(ssid|bssid)\\s*[:=]\\s*\"?[^\"\\s,;]+\"?");

    public static final class Event {
        public final long wallMs;
        public final long elapsedMs;
        public final String tag;
        public final String message;

        public Event(long wallMs, long elapsedMs, @NonNull String tag, @NonNull String message) {
            this.wallMs = wallMs;
            this.elapsedMs = elapsedMs;
            this.tag = tag;
            this.message = message;
        }
    }

    public static final class IssuePayload {
        @NonNull public final String url;
        @NonNull public final String fullMarkdownBody;
        public final boolean bodyTruncatedForUrl;

        public IssuePayload(@NonNull String url, @NonNull String fullMarkdownBody, boolean bodyTruncatedForUrl) {
            this.url = url;
            this.fullMarkdownBody = fullMarkdownBody;
            this.bodyTruncatedForUrl = bodyTruncatedForUrl;
        }
    }

    private static final Object LOCK = new Object();
    private static final ArrayDeque<Event> RING = new ArrayDeque<>(RING_CAPACITY);
    private static volatile String lastBindError = "";
    private static volatile String lastRestartOutcome = "";
    private static volatile boolean lastRevertedToDefaults = false;

    private MirrlyConnectionDiagnostics() {
    }

    public static void recordEvent(@NonNull String tag, @Nullable String message) {
        long elapsed = 0L;
        try {
            elapsed = SystemClock.elapsedRealtime();
        } catch (Throwable ignore) {
        }
        recordEventAt(tag, message, System.currentTimeMillis(), elapsed);
    }

    static void recordEventAt(@NonNull String tag, @Nullable String message, long wallMs, long elapsedMs) {
        String cleanTag = sanitizeToken(tag, 32);
        String cleanMsg = sanitizeForExport(message, null, null);
        if (cleanMsg.length() > MAX_MESSAGE_LEN) {
            cleanMsg = cleanMsg.substring(0, MAX_MESSAGE_LEN);
        }
        synchronized (LOCK) {
            if (RING.size() >= RING_CAPACITY) {
                RING.pollFirst();
            }
            RING.addLast(new Event(wallMs, elapsedMs, cleanTag, cleanMsg));
        }
    }

    public static void recordBindError(@Nullable String errorCodeOrMsg) {
        lastBindError = sanitizeForExport(errorCodeOrMsg, null, null);
        recordEvent("bind_err", lastBindError);
    }

    public static void clearBindError() {
        lastBindError = "";
    }

    @NonNull
    public static String getLastBindError() {
        return lastBindError;
    }

    public static void recordRestartOutcome(@NonNull String outcome) {
        lastRestartOutcome = sanitizeForExport(outcome, null, null);
        recordEvent("restart", lastRestartOutcome);
    }

    public static void setLastRevertedToDefaults(boolean reverted) {
        lastRevertedToDefaults = reverted;
    }

    public static boolean wasLastRevertedToDefaults() {
        return lastRevertedToDefaults;
    }

    @NonNull
    public static List<Event> snapshotEvents() {
        synchronized (LOCK) {
            return new ArrayList<>(RING);
        }
    }

    public static void clearForTests() {
        synchronized (LOCK) {
            RING.clear();
            lastBindError = "";
            lastRestartOutcome = "";
            lastRevertedToDefaults = false;
        }
    }

    /**
     * Redacts secrets, local/CGNAT/link-local IP addresses, SSID/BSSID, credentials,
     * custom worker domains, and external proxy hostnames before sharing logs externally.
     */
    @NonNull
    public static String sanitizeForExport(
            @Nullable String raw,
            @Nullable String customWorkerDomain,
            @Nullable String externalProxyHost
    ) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String s = raw.replace("\r\n", "\n").replace('\r', '\n');
        if (customWorkerDomain != null && !customWorkerDomain.isEmpty()) {
            String w = customWorkerDomain.trim();
            if (w.length() >= 4) {
                s = s.replace(w, "<custom-worker>");
            }
        }
        if (externalProxyHost != null && !externalProxyHost.isEmpty()) {
            String h = externalProxyHost.trim();
            if (h.length() >= 3 && !MirrlyConfig.LOCALHOST.equals(h) && !"localhost".equalsIgnoreCase(h)) {
                s = s.replace(h, "<external-proxy>");
            }
        }
        s = PATTERN_ROUTE_IP.matcher(s).replaceAll("$1:<ip>");
        s = PATTERN_MTPROTO_SECRET.matcher(s).replaceAll("<secret>");
        s = PATTERN_AUTH_IN_URL.matcher(s).replaceAll("$1://<auth>@");
        s = PATTERN_KV_SECRET.matcher(s).replaceAll("$1=<redacted>");
        s = PATTERN_WIFI_TOKEN.matcher(s).replaceAll("$1=<redacted>");
        s = PATTERN_IPV6_PRIVATE.matcher(s).replaceAll("<local-ipv6>");
        s = maskPrivateIpv4(s);
        return s.trim();
    }

    @NonNull
    private static String maskPrivateIpv4(@NonNull String input) {
        Matcher m = PATTERN_IPV4.matcher(input);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            try {
                int a = Integer.parseInt(m.group(1));
                int b = Integer.parseInt(m.group(2));
                int c = Integer.parseInt(m.group(3));
                int d = Integer.parseInt(m.group(4));
                if (a <= 255 && b <= 255 && c <= 255 && d <= 255 && isPrivateOrCgnat(a, b)) {
                    m.appendReplacement(sb, "<local-ip>");
                } else {
                    m.appendReplacement(sb, Matcher.quoteReplacement(m.group(0)));
                }
            } catch (Throwable ignore) {
                m.appendReplacement(sb, Matcher.quoteReplacement(m.group(0)));
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static boolean isPrivateOrCgnat(int a, int b) {
        return a == 10
                || (a == 192 && b == 168)
                || (a == 172 && b >= 16 && b <= 31)
                || (a == 100 && b >= 64 && b <= 127)
                || (a == 169 && b == 254);
    }

    @NonNull
    private static String sanitizeToken(@Nullable String s, int maxLen) {
        if (s == null) {
            return "unknown";
        }
        String t = s.replace('\n', '_').replace('\r', '_').trim();
        if (t.isEmpty()) {
            return "unknown";
        }
        return t.length() > maxLen ? t.substring(0, maxLen) : t;
    }

    @NonNull
    public static String buildFullConnectionReport(
            @Nullable Context context,
            @Nullable String diagnosisSummary,
            long stuckDurationMs
    ) {
        Context ctx = context != null ? context : ApplicationLoader.applicationContext;
        MirrlyConfig.load();

        String workerDom = MirrlyConfig.workerDomain;
        ProxySettings curSettings = (SharedConfig.currentProxy != null) ? SharedConfig.currentProxy.settings : null;
        String externalHost = (curSettings != null && !MirrlyConfig.LOCALHOST.equals(curSettings.getAddress()))
                ? curSettings.getAddress()
                : null;

        StringBuilder sb = new StringBuilder(4096);
        sb.append("### Connection Failure Diagnostics\n");
        if (!TextUtils.isEmpty(diagnosisSummary)) {
            sb.append("- Diagnosis: ").append(sanitizeForExport(diagnosisSummary, workerDom, externalHost)).append('\n');
        }
        sb.append("- Stuck duration: ").append(Math.max(0L, stuckDurationMs)).append(" ms\n");
        if (!TextUtils.isEmpty(lastBindError)) {
            sb.append("- Last bind error: ").append(sanitizeForExport(lastBindError, workerDom, externalHost)).append('\n');
        }
        if (!TextUtils.isEmpty(lastRestartOutcome)) {
            sb.append("- Last restart outcome: ").append(sanitizeForExport(lastRestartOutcome, workerDom, externalHost)).append('\n');
        }
        if (lastRevertedToDefaults) {
            sb.append("- Manual settings reverted to developer defaults: yes\n");
        }

        // 1. Environment
        sb.append("\n### Environment\n");
        try {
            MirrlyFeedbackHelper.EnvironmentSnapshot env = MirrlyFeedbackHelper.captureEnvironmentSnapshot(ctx);
            sb.append(MirrlyFeedbackHelper.formatEnvironmentSummary(env)).append('\n');
        } catch (Throwable t) {
            sb.append("- env_err: ").append(t.getClass().getSimpleName()).append('\n');
        }

        // 2. Android Connectivity & VPN
        sb.append("\n### Android Network & VPN\n");
        sb.append("- Capabilities: ").append(MirrlyNetworkIdentityHelper.describeSanitizedCapabilities(ctx)).append('\n');
        try {
            MirrlyNetworkIdentityHelper.Identity id = MirrlyNetworkIdentityHelper.resolve(ctx);
            sb.append("- Fingerprint key: ").append(id.key)
                    .append(" (transport=").append(id.transportLabel)
                    .append(", exactWifi=").append(id.exactWifiFingerprint).append(")\n");
        } catch (Throwable t) {
            sb.append("- identity_err: ").append(t.getClass().getSimpleName()).append('\n');
        }
        sb.append("- System VPN active: ").append(isSystemVpnActive(ctx)).append('\n');
        sb.append("- Proxy enabled: ").append(SharedConfig.isProxyEnabled()).append('\n');
        if (curSettings != null) {
            boolean isLocal = MirrlyConfig.LOCALHOST.equals(curSettings.getAddress());
            sb.append("- Active proxy: type=").append(curSettings.getType())
                    .append(" host=").append(isLocal ? MirrlyConfig.LOCALHOST : "<external-proxy>")
                    .append(" port=").append(isLocal ? curSettings.getPort() : 0)
                    .append(" local=").append(isLocal).append('\n');
        } else {
            sb.append("- Active proxy: none\n");
        }
        sb.append("- Dual transport: ").append(MirrlyConfig.dualTransportEnabled)
                .append(", preferMtproto: ").append(MirrlyConfig.preferMtprotoTransport).append('\n');

        // 3. Telegram ConnectionsManager state
        sb.append("\n### Telegram Connection States\n");
        try {
            int any = 0;
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                if (UserConfig.getInstance(a).isClientActivated()) {
                    int st = ConnectionsManager.getInstance(a).getConnectionState();
                    sb.append("- Slot ").append(any).append(": ").append(formatConnectionState(st)).append(" (").append(st).append(")\n");
                    any++;
                }
            }
            if (any == 0) {
                sb.append("- No activated account\n");
            }
        } catch (Throwable t) {
            sb.append("- tg_state_err: ").append(t.getClass().getSimpleName()).append('\n');
        }

        // 4. MirrlyEngine config & live stats
        sb.append("\n### MirrlyEngine Settings & Stats\n");
        sb.append("- autoPilotMode: ").append(MirrlyConfig.autoPilotMode)
                .append(" (manualModifiedFromDefaults=").append(MirrlyConfig.areManualSettingsModifiedFromDefaults()).append(")\n");
        sb.append("- hasCustomWorker: ").append(!TextUtils.isEmpty(MirrlyConfig.workerDomain))
                .append(", cfProxyEnabled=").append(MirrlyConfig.cfProxyEnabled).append('\n');
        sb.append("- libraryLoaded: ").append(MirrlyEngineController.isLibraryLoaded()).append('\n');

        String engineSettings = MirrlyEngineController.getEngineSettingsJson();
        if (!TextUtils.isEmpty(engineSettings) && !"{}".equals(engineSettings)) {
            sb.append("```json\n").append(sanitizeForExport(engineSettings, workerDom, externalHost)).append("\n```\n");
        }
        String statsJson = MirrlyEngineController.getStatsJson();
        if (!TextUtils.isEmpty(statsJson) && !"{}".equals(statsJson)) {
            sb.append("#### Runtime Stats\n```json\n")
                    .append(sanitizeForExport(statsJson, workerDom, externalHost))
                    .append("\n```\n");
        }

        // 5. Auto-Pilot Calibration & DC matrix
        sb.append("\n### Auto-Pilot Calibration & DC Matrix\n");
        String calJson = MirrlyEngineController.getAutoCalibrationStatusJson();
        appendCalibrationSummary(sb, calJson, workerDom, externalHost);

        // 6. MASQUE state
        sb.append("\n### MASQUE Status\n");
        try {
            MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
            sb.append("- phase=").append(st.phase)
                    .append(" transport=").append(st.transport)
                    .append(" family=").append(st.endpointFamily)
                    .append(" v4=").append(st.ipv4Available)
                    .append(" v6=").append(st.ipv6Available)
                    .append(" reconnects=").append(st.reconnectCount)
                    .append(" err=").append(sanitizeForExport(st.errorCode, workerDom, externalHost))
                    .append('\n');
        } catch (Throwable t) {
            sb.append("- masque_err: ").append(t.getClass().getSimpleName()).append('\n');
        }

        // 7. Engine diagnostic ring (TCP/TLS/DNS/WS/packet errors)
        sb.append("\n### Engine Diagnostic Ring\n");
        String engDiagJson = MirrlyEngineController.getDiagnosticLogJson();
        appendEngineDiagRing(sb, engDiagJson, workerDom, externalHost);

        // 8. Android event ring
        sb.append("\n### Client Network & Lifecycle Events\n");
        List<Event> events = snapshotEvents();
        if (events.isEmpty()) {
            sb.append("- (no recorded events)\n");
        } else {
            SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
            fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
            sb.append("```text\n");
            int start = Math.max(0, events.size() - 90);
            for (int i = start; i < events.size(); i++) {
                Event e = events.get(i);
                sb.append(fmt.format(new Date(e.wallMs)))
                        .append("Z [").append(e.tag).append("] ")
                        .append(sanitizeForExport(e.message, workerDom, externalHost))
                        .append('\n');
            }
            sb.append("```\n");
        }

        return sb.toString();
    }

    private static void appendCalibrationSummary(
            @NonNull StringBuilder sb,
            @Nullable String calJson,
            @Nullable String workerDom,
            @Nullable String externalHost
    ) {
        if (TextUtils.isEmpty(calJson) || "{}".equals(calJson)) {
            sb.append("- (empty)\n");
            return;
        }
        try {
            JSONObject obj = new JSONObject(calJson);
            sb.append("- state=").append(obj.optString("state"))
                    .append(" phase=").append(obj.optString("phase"))
                    .append(" pct=").append(obj.optInt("progress_percent"))
                    .append(" elapsedMs=").append(obj.optLong("elapsed_ms"))
                    .append(" gen=").append(obj.optLong("generation"))
                    .append(" stagedReady=").append(obj.optBoolean("staged_profile_ready"))
                    .append(" fromCache=").append(obj.optBoolean("from_cache"))
                    .append(" netKey=").append(obj.optString("network_key"))
                    .append('\n');
            String err = obj.optString("error", "");
            if (!err.isEmpty()) {
                sb.append("- error=").append(sanitizeForExport(err, workerDom, externalHost)).append('\n');
            }
            if (obj.optBoolean("emergency_rescue_applied", false)) {
                sb.append("- emergency_rescue: reason=").append(obj.optString("emergency_rescue_reason"))
                        .append(" recovered=").append(obj.optBoolean("emergency_rescue_recovered"))
                        .append(" actions=").append(obj.optJSONArray("emergency_rescue_actions"))
                        .append('\n');
            }
            JSONObject ph = obj.optJSONObject("plane_health");
            if (ph != null) {
                sb.append("- planes: net=").append(ph.optBoolean("network_online"))
                        .append(" chats=").append(ph.optBoolean("chats_ok"))
                        .append(" (alive=").append(ph.optInt("chats_alive_count"))
                        .append(", fails=").append(ph.optInt("chats_consecutive_fails")).append(")")
                        .append(" media=").append(ph.optBoolean("media_ok"))
                        .append(" (alive=").append(ph.optInt("media_alive_count"))
                        .append(", fails=").append(ph.optInt("media_consecutive_fails")).append(")")
                        .append(" escRound=").append(ph.optInt("escalation_round"))
                        .append(" runtimeEsc=").append(ph.optInt("runtime_escalation_attempts"))
                        .append('\n');
            }
            JSONObject prof = obj.optJSONObject("applied_profile");
            if (prof != null) {
                sb.append("- profile: diag=").append(prof.optString("diagnosis_code"))
                        .append(" detail=").append(sanitizeForExport(prof.optString("diagnosis_detail"), workerDom, externalHost))
                        .append(" goodputKbps=").append(prof.optLong("goodput_kbps"))
                        .append(" tspu16kb=").append(prof.optBoolean("tspu_16kb_detected"))
                        .append(" ruBeacons=").append(prof.optInt("ru_whitelist_probes_ok"))
                        .append(" tls=").append(prof.optBoolean("tls_enabled"))
                        .append(" split=").append(prof.optString("tls_split_mode"))
                        .append(" doh=").append(prof.optString("doh_mode"))
                        .append("->").append(prof.optString("doh_provider_used"))
                        .append(" ipFam=").append(prof.optString("ip_family_preference"))
                        .append(" partialTimeout=").append(prof.optBoolean("partial_timeout"))
                        .append('\n');

                JSONArray dcs = prof.optJSONArray("dc_health");
                if (dcs != null && dcs.length() > 0) {
                    sb.append("#### DC Health\n");
                    for (int i = 0; i < dcs.length(); i++) {
                        JSONObject d = dcs.optJSONObject(i);
                        if (d == null) continue;
                        sb.append("- DC").append(d.optInt("dc_id"))
                                .append(d.optBoolean("is_media") ? " media" : " chat")
                                .append(": alive=").append(d.optBoolean("alive"))
                                .append(" rtt=").append(d.optLong("rtt_ms")).append("ms")
                                .append(" colo=").append(d.optString("colo"))
                                .append('\n');
                    }
                }

                JSONArray traces = prof.optJSONArray("probe_trace");
                if (traces != null && traces.length() > 0) {
                    sb.append("#### Probe Trace\n```text\n");
                    int max = Math.min(traces.length(), 40);
                    for (int i = 0; i < max; i++) {
                        JSONObject t = traces.optJSONObject(i);
                        if (t == null) continue;
                        sb.append("[").append(t.optString("phase")).append("] ")
                                .append(t.optString("label")).append(" -> ")
                                .append(t.optBoolean("passed") ? "OK" : "ERR")
                                .append(" rtt=").append(t.optLong("rtt_ms")).append("ms ")
                                .append(sanitizeForExport(t.optString("detail"), workerDom, externalHost))
                                .append('\n');
                    }
                    sb.append("```\n");
                }

                JSONArray decs = prof.optJSONArray("decisions");
                if (decs != null && decs.length() > 0) {
                    sb.append("#### Decisions\n");
                    for (int i = 0; i < decs.length(); i++) {
                        JSONObject d = decs.optJSONObject(i);
                        if (d == null) continue;
                        sb.append("- ").append(d.optString("code"))
                                .append(" ").append(d.optString("setting"))
                                .append("=").append(sanitizeForExport(d.optString("value"), workerDom, externalHost))
                                .append(" (").append(d.optLong("metric_ms")).append("ms)\n");
                    }
                }
            }
        } catch (Throwable t) {
            sb.append("- parse_err: ").append(t.getClass().getSimpleName()).append('\n');
        }
    }

    private static void appendEngineDiagRing(
            @NonNull StringBuilder sb,
            @Nullable String engDiagJson,
            @Nullable String workerDom,
            @Nullable String externalHost
    ) {
        if (TextUtils.isEmpty(engDiagJson) || "{}".equals(engDiagJson)) {
            sb.append("- (unavailable)\n");
            return;
        }
        try {
            JSONObject obj = new JSONObject(engDiagJson);
            sb.append("- last_connect_stage=").append(obj.optString("last_connect_stage")).append('\n');
            sb.append("- last_connect_error=").append(sanitizeForExport(obj.optString("last_connect_error"), workerDom, externalHost)).append('\n');
            sb.append("- last_dns_error=").append(sanitizeForExport(obj.optString("last_dns_error"), workerDom, externalHost)).append('\n');
            sb.append("- last_packet_error=").append(sanitizeForExport(obj.optString("last_packet_error"), workerDom, externalHost)).append('\n');
            JSONArray entries = obj.optJSONArray("entries");
            if (entries != null && entries.length() > 0) {
                sb.append("```text\n");
                int start = Math.max(0, entries.length() - 90);
                for (int i = start; i < entries.length(); i++) {
                    JSONObject e = entries.optJSONObject(i);
                    if (e == null) continue;
                    String lvl = e.optInt("level") == 2 ? "E" : (e.optInt("level") == 1 ? "W" : (e.optInt("level") == 3 ? "D" : "I"));
                    sb.append(lvl).append(" [").append(e.optString("tag")).append("] ")
                            .append(sanitizeForExport(e.optString("msg"), workerDom, externalHost))
                            .append('\n');
                }
                sb.append("```\n");
            }
        } catch (Throwable t) {
            sb.append("- engine_diag_err: ").append(t.getClass().getSimpleName()).append('\n');
        }
    }

    @NonNull
    public static IssuePayload buildGitHubIssue(
            @Nullable Context context,
            @Nullable String diagnosisSummary,
            long stuckDurationMs
    ) {
        String fullMarkdown = buildFullConnectionReport(context, diagnosisSummary, stuckDurationMs);
        String title = "[Bug]: Proxy connection stuck" + (isSystemVpnActive(context) ? " (VPN)" : "");
        String fullUrl = encodeIssueUrl("bug", title, fullMarkdown);
        if (fullUrl.length() <= MirrlyFeedbackHelper.MAX_ISSUE_URL_CHARS) {
            return new IssuePayload(fullUrl, fullMarkdown, false);
        }
        String compactBody = "### Connection Failure Diagnostics\n"
                + "- Summary: " + sanitizeForExport(diagnosisSummary, MirrlyConfig.workerDomain, null) + "\n"
                + "- Stuck duration: " + Math.max(0L, stuckDurationMs) + " ms\n"
                + "- System VPN active: " + isSystemVpnActive(context) + "\n"
                + "- Network: " + MirrlyNetworkIdentityHelper.describeSanitizedCapabilities(context) + "\n\n"
                + "_Full sanitized diagnostic log has been copied to your clipboard. Paste it below before submitting._\n";
        String compactUrl = encodeIssueUrl("bug", title, compactBody);
        if (compactUrl.length() > MirrlyFeedbackHelper.MAX_ISSUE_URL_CHARS) {
            compactUrl = encodeIssueUrl("bug", title, "### Connection Failure Diagnostics\n_(Paste full diagnostic log from clipboard)_");
        }
        return new IssuePayload(compactUrl, fullMarkdown, true);
    }

    public static boolean shareReportAsTextFile(@Nullable Context context, @NonNull String reportBody) {
        if (context == null || TextUtils.isEmpty(reportBody)) {
            return false;
        }
        try {
            File cacheDir = context.getCacheDir();
            if (cacheDir == null) {
                return false;
            }
            File outFile = new File(cacheDir, DIAG_EXPORT_FILE);
            try (FileOutputStream fos = new FileOutputStream(outFile, false)) {
                fos.write(reportBody.getBytes(StandardCharsets.UTF_8));
                fos.flush();
            }
            Uri uri = FileProvider.getUriForFile(context, ApplicationLoader.getApplicationId() + ".provider", outFile);
            Intent sendIntent = new Intent(Intent.ACTION_SEND);
            sendIntent.setType("text/plain");
            sendIntent.putExtra(Intent.EXTRA_SUBJECT, "MirrlyGram connection diagnostic log");
            sendIntent.putExtra(Intent.EXTRA_STREAM, uri);
            sendIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent chooser = Intent.createChooser(sendIntent, "MirrlyGram diagnostic log");
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(chooser);
            return true;
        } catch (Throwable t) {
            FileLog.e(t);
            return false;
        }
    }

    public static boolean isSystemVpnActive(@Nullable Context context) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return false;
        }
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network active = cm != null ? cm.getActiveNetwork() : null;
            NetworkCapabilities caps = active != null ? cm.getNetworkCapabilities(active) : null;
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        } catch (Throwable ignore) {
            return false;
        }
    }

    @NonNull
    public static String formatConnectionState(int state) {
        switch (state) {
            case ConnectionsManager.ConnectionStateConnecting:
                return "Connecting";
            case ConnectionsManager.ConnectionStateWaitingForNetwork:
                return "WaitingForNetwork";
            case ConnectionsManager.ConnectionStateConnected:
                return "Connected";
            case ConnectionsManager.ConnectionStateConnectingToProxy:
                return "ConnectingToProxy";
            case ConnectionsManager.ConnectionStateUpdating:
                return "Updating";
            default:
                return "State(" + state + ")";
        }
    }

    @NonNull
    private static String encodeIssueUrl(@NonNull String label, @NonNull String title, @NonNull String body) {
        return MirrlyFeedbackHelper.URL_ISSUES_NEW
                + "?labels=" + urlEncode(label)
                + "&title=" + urlEncode(title)
                + "&body=" + urlEncode(body);
    }

    @NonNull
    private static String urlEncode(@NonNull String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Throwable ignore) {
            return "";
        }
    }
}
