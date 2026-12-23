package org.telegram.ui;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.text.TextUtils;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlyEngineController;
import org.telegram.messenger.mirrly.MirrlyNetworkIdentityHelper;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;

/**
 * Full-screen Smart Auto-Pilot dashboard built strictly with native Telegram components:
 * manual test-cycle launcher, 4 live phases, per-probe trace, DC1-DC5 matrix,
 * engine decisions & reasons, applied parameters summary, and Wi-Fi location helper.
 */
public class MirrlyAutoPilotActivity extends MirrlyBaseSettingsFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_HERO = 1;
    private static final int ID_MODE_OFF = 10;
    private static final int ID_MODE_FULL = 11;
    private static final int ID_MODE_RESCUE = 12;
    private static final int ID_RUN_TESTS = 3;
    private static final int ID_CLEAR_CACHE = 4;
    private static final int ID_LOCATION_PERM = 5;

    private static final int ID_DIAGNOSIS = 6;
    private static final int ID_PLANES_STATUS = 7;
    private static final int ID_RESCUE_STATUS = 8;

    private static final int ID_PHASE_BASE = 100;
    private static final int ID_DC_BASE = 200;
    private static final int ID_DECISION_BASE = 300;
    private static final int ID_PROBE_BASE = 400;
    private static final int ID_APPLIED_BASE = 600;

    private static final int REQUEST_LOCATION_CODE = 8843;

    private boolean polling = false;
    private String lastJson = "";
    private String lastAppliedTerminalKey = "";

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!polling) {
                return;
            }
            String fresh = MirrlyEngineController.getAutoCalibrationStatusJson();
            boolean changed = !TextUtils.equals(fresh, lastJson);
            if (changed) {
                lastJson = fresh;
                String terminalKey = MirrlyEngineController.extractTerminalCalibrationKey(fresh);
                if (terminalKey != null && !TextUtils.equals(terminalKey, lastAppliedTerminalKey)) {
                    lastAppliedTerminalKey = terminalKey;
                    MirrlyConfig.applyCalibratedProfileJson(fresh, false);
                }
                refreshAll(true);
            }
            boolean running = fresh != null && fresh.contains("\"state\":\"running\"");
            AndroidUtilities.runOnUIThread(this, running ? 250L : 1000L);
        }
    };

    public static String getShortHubBadge() {
        if (MirrlyConfig.autoPilotMode == 0) {
            return LocaleController.getString(R.string.MirrlyAboutEngineOff);
        }
        if (MirrlyConfig.autoPilotMode == 2) {
            return LocaleController.getString(R.string.MirrlyAutoPilotModeRescue);
        }
        String json = MirrlyEngineController.getAutoCalibrationStatusJson();
        if (TextUtils.isEmpty(json)) {
            return LocaleController.getString(R.string.MirrlyAutoPilotStatusIdle);
        }
        try {
            JSONObject obj = new JSONObject(json);
            String state = obj.optString("state", "idle");
            int pct = obj.optInt("progress_percent", 0);
            if ("running".equals(state)) {
                return LocaleController.formatString(R.string.MirrlyAutoPilotStatusRunning, pct);
            }
            JSONObject prof = obj.optJSONObject("applied_profile");
            String diag = prof != null ? prof.optString("diagnosis_code", "OK") : "OK";
            if ("REGIONAL_WHITELIST".equals(diag)) {
                return LocaleController.getString(R.string.MirrlyAutoPilotDiagShortWhitelist);
            } else if ("TSPU_CDN_THROTTLED".equals(diag)) {
                return LocaleController.getString(R.string.MirrlyAutoPilotDiagShortTspu);
            } else if ("DEGRADED_OR_RATE_LIMITED".equals(diag)) {
                return LocaleController.getString(R.string.MirrlyAutoPilotDiagShortDegraded);
            } else if ("OFFLINE".equals(diag)) {
                return LocaleController.getString(R.string.MirrlyAutoPilotDiagShortOffline);
            } else if ("cached_ready".equals(state)) {
                return LocaleController.getString(R.string.MirrlyAutoPilotStatusCached);
            } else if ("timed_out_partial_started".equals(state)) {
                return LocaleController.getString(R.string.MirrlyAutoPilotStatusTimeout);
            } else if ("completed".equals(state)) {
                return LocaleController.getString(R.string.MirrlyAutoPilotStatusDone);
            }
        } catch (Throwable ignore) {
        }
        return LocaleController.getString(R.string.MirrlyAutoPilotStatusIdle);
    }

    @Override
    public boolean onFragmentCreate() {
        MirrlyEngineController.ensureStarted();
        MirrlyConfig.load();
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        polling = false;
        AndroidUtilities.cancelRunOnUIThread(ticker);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        super.onFragmentDestroy();
    }

    @Override
    public void onResume() {
        super.onResume();
        polling = true;
        AndroidUtilities.cancelRunOnUIThread(ticker);
        AndroidUtilities.runOnUIThread(ticker, 150L);
    }

    @Override
    public void onPause() {
        super.onPause();
        polling = false;
        AndroidUtilities.cancelRunOnUIThread(ticker);
    }

    @Override
    protected CharSequence getScreenTitle() {
        return LocaleController.getString(R.string.MirrlyAutoPilotSheetTitle);
    }

    private CharSequence[] buildHeroSubtitles(@Nullable JSONObject statusObj) {
        String stateLine = getShortHubBadge();
        long elapsedMs = statusObj != null ? statusObj.optLong("elapsed_ms", 0L) : 0L;
        String key = statusObj != null ? statusObj.optString("network_key", "") : "";
        String sub2 = !TextUtils.isEmpty(key)
                ? (elapsedMs > 0 ? key + " · " + elapsedMs + " ms" : key)
                : LocaleController.getString(R.string.MirrlyAutoPilotSheetSubIdle);
        return new CharSequence[]{stateLine, sub2};
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        MirrlyConfig.load();
        String json = MirrlyEngineController.getAutoCalibrationStatusJson();
        lastJson = json;
        JSONObject obj = null;
        try {
            if (!TextUtils.isEmpty(json)) {
                obj = new JSONObject(json);
            }
        } catch (Throwable ignore) {
        }

        String state = obj != null ? obj.optString("state", "idle") : "idle";
        String phase = obj != null ? obj.optString("phase", "idle") : "idle";
        boolean isRunning = "running".equals(state);
        JSONObject profile = obj != null ? obj.optJSONObject("applied_profile") : null;

        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                        R.raw.utyan_private,
                        false,
                        LocaleController.getString(R.string.MirrlyAutoPilotSheetTitle),
                        buildHeroSubtitles(obj),
                        getShortHubBadge()
                )
        ));

        // 1. Controls
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyAutoPilotModeHeader)));
        items.add(UItem.asRadio(ID_MODE_OFF, LocaleController.getString(R.string.MirrlyAutoPilotModeOff)).setChecked(MirrlyConfig.autoPilotMode == 0));
        items.add(UItem.asRadio(ID_MODE_FULL, LocaleController.getString(R.string.MirrlyAutoPilotModeFull)).setChecked(MirrlyConfig.autoPilotMode == 1));
        items.add(UItem.asRadio(ID_MODE_RESCUE, LocaleController.getString(R.string.MirrlyAutoPilotModeRescue)).setChecked(MirrlyConfig.autoPilotMode == 2));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_RUN_TESTS,
                R.drawable.msg_retry,
                LocaleController.getString(R.string.MirrlyAutoPilotRunTestsBtn),
                isRunning ? LocaleController.formatString(R.string.MirrlyAutoPilotStatusRunning, obj != null ? obj.optInt("progress_percent", 0) : 0) : null
        ).accent());
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_CLEAR_CACHE,
                R.drawable.msg_delete,
                LocaleController.getString(R.string.MirrlyAutoPilotClearCacheBtn),
                null
        ));
        items.add(UItem.asShadow(LocaleController.getString(
                MirrlyConfig.autoPilotMode == 2
                        ? R.string.MirrlyAutoPilotModeRescueHint
                        : R.string.MirrlyAutoPilotHint
        )));

        if (obj != null) {
            boolean netOk = obj.optBoolean("plane_network_online", true);
            boolean chatsOk = obj.optBoolean("plane_chats_ok", true);
            boolean mediaOk = obj.optBoolean("plane_media_ok", true);
            boolean rescueApplied = obj.optBoolean("emergency_rescue_applied", false);
            String rescueReason = obj.optString("emergency_rescue_reason", "");
            boolean rescueRecovered = obj.optBoolean("emergency_rescue_recovered", false);

            items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyAutoPilotPlanesHeader)));
            int okCount = (netOk ? 1 : 0) + (chatsOk ? 1 : 0) + (mediaOk ? 1 : 0);
            String planesBadge = LocaleController.formatString(R.string.MirrlyAutoPilotPlanesBadgeOk, okCount, 3);
            String planesSub = LocaleController.getString(R.string.MirrlyAutoPilotPlaneNet) + ": " + (netOk ? "OK" : "ERR")
                    + " · " + LocaleController.getString(R.string.MirrlyAutoPilotPlaneChats) + ": " + (chatsOk ? "OK" : "ERR")
                    + " · " + LocaleController.getString(R.string.MirrlyAutoPilotPlaneMedia) + ": " + (mediaOk ? "OK" : "ERR");
            UItem planesRow = MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_PLANES_STATUS,
                    (netOk && chatsOk && mediaOk) ? R.drawable.msg_select : R.drawable.msg_info,
                    LocaleController.getString(R.string.MirrlyAutoPilotPlanesHeader),
                    planesBadge,
                    planesSub
            );
            if (netOk && chatsOk && mediaOk) {
                planesRow.accent();
            }
            items.add(planesRow);
            if (rescueApplied) {
                String val = TextUtils.isEmpty(rescueReason) ? "active" : rescueReason;
                if (rescueRecovered) {
                    val = val + " · " + LocaleController.getString(R.string.MirrlyAutoPilotRescueRecovered);
                }
                items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                        ID_RESCUE_STATUS,
                        R.drawable.msg_info,
                        LocaleController.getString(R.string.MirrlyAutoPilotRescueRow),
                        val
                ));
            }
            items.add(UItem.asShadow(null));
        }

        // 2. 4 Phases cycle
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyAutoPilotSheetTitle)));
        int currentIdx;
        switch (phase) {
            case "cache_check":
            case "ip_stack":
                currentIdx = 0;
                break;
            case "tls_dpi_matrix":
                currentIdx = 1;
                break;
            case "dc_and_media":
                currentIdx = 2;
                break;
            case "cellular_and_qos":
            case "qos_commit":
                currentIdx = 3;
                break;
            case "done":
                currentIdx = 4;
                break;
            default:
                currentIdx = -1;
        }
        boolean doneAll = "completed".equals(state) || "cached_ready".equals(state) || "timed_out_partial_started".equals(state);
        int[] phaseRes = new int[]{
                R.string.MirrlyAutoPilotPhase1,
                R.string.MirrlyAutoPilotPhase2,
                R.string.MirrlyAutoPilotPhase3,
                R.string.MirrlyAutoPilotPhase4
        };
        for (int i = 0; i < phaseRes.length; i++) {
            boolean done = doneAll || currentIdx > i;
            boolean active = !doneAll && currentIdx == i && isRunning;
            String val = done ? "OK" : (active ? "..." : "");
            UItem row = MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_PHASE_BASE + i,
                    done ? R.drawable.msg_select : R.drawable.msg_speed,
                    LocaleController.getString(phaseRes[i]),
                    val
            );
            if (active || done) {
                row.accent();
            }
            items.add(row);
        }

        // 3. Decisions ("What was decided and why")
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyAutoPilotDecisionsSection)));
        JSONArray decisions = profile != null ? profile.optJSONArray("decisions") : null;
        if (decisions == null || decisions.length() == 0) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyAutoPilotDecisionsEmpty)));
        } else {
            for (int i = 0; i < decisions.length(); i++) {
                JSONObject d = decisions.optJSONObject(i);
                if (d == null) continue;
                String text = formatDecisionText(
                        d.optString("code", ""),
                        d.optString("setting", ""),
                        d.optString("value", ""),
                        d.optLong("metric_ms", -1L)
                );
                items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                        ID_DECISION_BASE + i,
                        R.drawable.msg_select,
                        text,
                        null
                ));
            }
            items.add(UItem.asShadow(null));
        }

        // 4. Full Probe Trace ("Detailed cycle of every test")
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyAutoPilotProbesSection)));
        JSONArray traces = profile != null ? profile.optJSONArray("probe_trace") : null;
        if (traces == null || traces.length() == 0) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyAutoPilotProbesEmpty)));
        } else {
            for (int i = 0; i < traces.length(); i++) {
                JSONObject tr = traces.optJSONObject(i);
                if (tr == null) continue;
                boolean passed = tr.optBoolean("passed", false);
                String title = tr.optString("label", "");
                String target = tr.optString("target", "");
                long rttMs = tr.optLong("rtt_ms", -1L);
                String detail = tr.optString("detail", "");
                String badge;
                if (!passed) {
                    badge = (!TextUtils.isEmpty(detail) && detail.length() <= 16) ? detail : "ERR";
                } else if (rttMs >= 0) {
                    badge = rttMs + " ms";
                } else {
                    badge = (!TextUtils.isEmpty(detail) && detail.length() <= 16) ? detail : "OK";
                }
                String sub;
                if (!TextUtils.isEmpty(target) && !TextUtils.isEmpty(detail) && !detail.equals(badge)) {
                    sub = target + " · " + detail;
                } else if (!TextUtils.isEmpty(target)) {
                    sub = target;
                } else {
                    sub = !detail.equals(badge) ? detail : "";
                }
                items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                        ID_PROBE_BASE + i,
                        passed ? R.drawable.msg_select : R.drawable.msg_close,
                        title,
                        badge,
                        TextUtils.isEmpty(sub) ? null : sub
                ));
            }
            items.add(UItem.asShadow(null));
        }

        // 5. DC1..DC5 & Media
        JSONArray dcHealth = profile != null ? profile.optJSONArray("dc_health") : null;
        if (dcHealth != null && dcHealth.length() > 0) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyAutoPilotDcSection)));
            for (int i = 0; i < dcHealth.length(); i++) {
                JSONObject dc = dcHealth.optJSONObject(i);
                if (dc == null) continue;
                int dcId = dc.optInt("dc_id", 0);
                boolean isMedia = dc.optBoolean("is_media", false);
                boolean alive = dc.optBoolean("alive", false);
                long rtt = dc.optLong("rtt_ms", -1L);
                String dom = dc.optString("domain", "");
                items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                        ID_DC_BASE + i,
                        R.drawable.msg_language,
                        "DC" + dcId + (isMedia ? " · Media" : " · Chat"),
                        alive && rtt >= 0 ? (rtt + " ms") : "offline",
                        TextUtils.isEmpty(dom) ? null : dom
                ));
            }
            items.add(UItem.asShadow(null));
        }

        // 5.5. Network Diagnosis (Whitelist / TSPU 16KB / Degraded / Offline)
        if (profile != null) {
            String diagCode = profile.optString("diagnosis_code", "OK");
            String diagDetail = profile.optString("diagnosis_detail", "");
            long goodputKbps = profile.optLong("goodput_kbps", 0L);
            String dohUsed = profile.optString("doh_provider_used", "system");
            int diagTitleRes;
            if ("REGIONAL_WHITELIST".equals(diagCode)) {
                diagTitleRes = R.string.MirrlyAutoPilotDiagTitleWhitelist;
            } else if ("TSPU_CDN_THROTTLED".equals(diagCode)) {
                diagTitleRes = R.string.MirrlyAutoPilotDiagTitleTspu;
            } else if ("DEGRADED_OR_RATE_LIMITED".equals(diagCode)) {
                diagTitleRes = R.string.MirrlyAutoPilotDiagTitleDegraded;
            } else if ("OFFLINE".equals(diagCode)) {
                diagTitleRes = R.string.MirrlyAutoPilotDiagTitleOffline;
            } else {
                diagTitleRes = R.string.MirrlyAutoPilotDiagTitleOk;
            }
            String diagBadge = goodputKbps > 0 ? (goodputKbps + " kbps") : ("DoH: " + dohUsed);
            items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyAutoPilotDiagSection)));
            UItem diagRow = MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_DIAGNOSIS,
                    "OK".equals(diagCode) ? R.drawable.msg_select : R.drawable.msg_info,
                    LocaleController.getString(diagTitleRes),
                    diagBadge,
                    diagDetail
            );
            if ("OK".equals(diagCode)) {
                diagRow.accent();
            }
            items.add(diagRow);
            items.add(UItem.asShadow(null));
        }

        // 6. Applied Parameters Summary (Full Engine & Hidden Matrix + Reasons)
        if (profile != null) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyAutoPilotAppliedSection)));
            JSONArray appliedArr = profile.optJSONArray("applied_settings");
            if (appliedArr != null && appliedArr.length() > 0) {
                for (int i = 0; i < appliedArr.length(); i++) {
                    JSONObject entry = appliedArr.optJSONObject(i);
                    if (entry == null) continue;
                    String key = entry.optString("key", "");
                    String val = entry.optString("value", "");
                    String reason = entry.optString("reason", "");
                    String localizedTitle = formatAppliedSettingTitle(key);
                    String localizedReason = formatAppliedSettingReason(reason);
                    boolean inlineVal = val.length() <= 18;
                    String rightBadge = inlineVal ? val : localizedReason;
                    String bottomDetail = inlineVal ? localizedReason : val;
                    items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                            ID_APPLIED_BASE + i,
                            0,
                            localizedTitle,
                            TextUtils.isEmpty(rightBadge) ? null : rightBadge,
                            TextUtils.isEmpty(bottomDetail) ? null : bottomDetail
                    ));
                }
            } else {
                String[][] kv = new String[][]{
                        {"IP Stack", profile.optString("ip_family_preference", "DUAL_STACK") + " · " + profile.optLong("happy_eyeballs_delay_ms", 200) + "ms"},
                        {"TLS / Port", profile.optBoolean("tls_enabled", false) ? ("ON · " + profile.optString("tls_fingerprint", "chrome")) : "HTTP 80"},
                        {"TLS Split", profile.optString("tls_split_mode", "sni_mid") + " (" + profile.optInt("tls_split_delay_ms", 5) + "ms)"},
                        {"TLS Padding", profile.optBoolean("tls_record_padding", false) ? "ON" : "OFF"},
                        {"SNI Split All", profile.optBoolean("tls_split_all_domains", true) ? "ON" : "OFF"},
                        {"Flowseal per-DC", profile.optBoolean("flowseal_per_dc_enabled", true) ? "ON" : "OFF"},
                        {"CDN Stripe", profile.optBoolean("media_cdn_stripe", true) ? "ON" : "OFF"},
                        {"Safe Media SOCKS5", profile.optBoolean("socks5_safe_media_handshake", true) ? "ON" : "OFF"},
                        {"DoH", profile.optString("doh_mode", "auto") + " (" + profile.optString("doh_provider_used", "system") + ")"},
                        {"TCP MSS / NoDelay", profile.optInt("tcp_mss", 0) + " · " + (profile.optBoolean("tcp_nodelay", true) ? "NoDelay" : "Nagle")},
                        {"Pool / Zombie", profile.optInt("mtproto_pool_size", 2) + " · " + profile.optInt("zombie_pool_max_age_secs", 180) + "s"},
                        {"Keep-Alive", profile.optLong("websocket_keep_alive_seconds", 60) + "s"},
                        {"Cellular / QoS", (profile.optBoolean("cellular_profile", true) ? "Cellular" : "Wi-Fi") + " · QoS " + (profile.optBoolean("adaptive_qos", true) ? "ON" : "OFF")}
                };
                for (int i = 0; i < kv.length; i++) {
                    items.add(MirrlyUiKit.ValueRowCell.Factory.of(ID_APPLIED_BASE + i, 0, kv[i][0], kv[i][1]));
                }
            }
            items.add(UItem.asShadow(null));
        }

        // 7. Wi-Fi Location Permission explanation
        Context ctx = getParentActivity();
        boolean hasLoc = MirrlyNetworkIdentityHelper.hasLocationPermission(ctx);
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyAutoPilotLocationTitle)));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_LOCATION_PERM,
                R.drawable.msg_location,
                LocaleController.getString(hasLoc ? R.string.MirrlyAutoPilotLocationGranted : R.string.MirrlyAutoPilotLocationAllowBtn),
                hasLoc ? "OK" : LocaleController.getString(R.string.MirrlyAutoPilotLocationFallback)
        ).accent());
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyAutoPilotLocationDesc)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        switch (item.id) {
            case ID_MODE_OFF: {
                MirrlyConfig.setAutoPilotMode(0);
                refreshAll(true);
                break;
            }
            case ID_MODE_FULL: {
                MirrlyConfig.setAutoPilotMode(1);
                refreshAll(true);
                break;
            }
            case ID_MODE_RESCUE: {
                MirrlyConfig.setAutoPilotMode(2);
                refreshAll(true);
                break;
            }

            case ID_RUN_TESTS: {
                if (view != null) {
                    AndroidUtilities.vibrateCursor(view);
                }
                if (MirrlyConfig.autoPilotMode != 1) {
                    MirrlyConfig.setAutoPilotMode(1);
                }
                MirrlyEngineController.triggerAutoPilotAsync(true);
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.info,
                        LocaleController.getString(R.string.MirrlyAutoPilotRecalibStartedToast)
                ).show();
                AndroidUtilities.cancelRunOnUIThread(ticker);
                AndroidUtilities.runOnUIThread(ticker, 150L);
                break;
            }

            case ID_CLEAR_CACHE: {
                if (view != null) {
                    AndroidUtilities.vibrateCursor(view);
                }
                MirrlyEngineController.resetAutoCalibrationCache();
                lastJson = MirrlyEngineController.getAutoCalibrationStatusJson();
                refreshAll(true);
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.done,
                        LocaleController.getString(R.string.MirrlyAutoPilotCacheClearedToast)
                ).show();
                break;
            }

            case ID_LOCATION_PERM: {
                Activity act = getParentActivity();
                if (act != null && !MirrlyNetworkIdentityHelper.hasLocationPermission(act)) {
                    ActivityCompat.requestPermissions(
                            act,
                            new String[]{
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                            },
                            REQUEST_LOCATION_CODE
                    );
                }
                break;
            }
        }
    }

    private void refreshAll(boolean animated) {
        String json = MirrlyEngineController.getAutoCalibrationStatusJson();
        JSONObject obj = null;
        try {
            if (!TextUtils.isEmpty(json)) {
                obj = new JSONObject(json);
            }
        } catch (Throwable ignore) {
        }
        refreshHeroSubtitles(buildHeroSubtitles(obj), animated);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(animated);
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.proxySettingsChanged) {
            refreshAll(true);
        } else if (id == NotificationCenter.didSetNewTheme && listView != null && listView.adapter != null) {
            listView.adapter.updateWithoutNotify();
            for (int i = 0; i < listView.getChildCount(); i++) {
                View child = listView.getChildAt(i);
                if (child instanceof Theme.Colorable) {
                    ((Theme.Colorable) child).updateColors();
                }
            }
            listView.invalidate();
        }
    }

    private static String formatDecisionText(String code, String setting, String value, long metricMs) {
        switch (code) {
            case "ip_ipv4_only_blackhole":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecIpv4);
            case "ip_ipv6_first":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecIpv6);
            case "ip_dual_stack":
                return LocaleController.formatString(R.string.MirrlyAutoPilotDecDual, Math.max(0L, metricMs));
            case "http80_fallback_winner":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecHttp80);
            case "tls_padding_enabled":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecTlsPadOn);
            case "tls_padding_disabled":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecTlsPadOff);
            case "flowseal_per_dc_calibrated":
                return LocaleController.formatString(R.string.MirrlyAutoPilotDecPerDc, value);
            case "media_rescue_hardened":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecMedia);
            case "cellular_throttling_enabled":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecCellular);
            case "worker_media_gateway_selected":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecGateway);
            case "timeout_partial_commit":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecTimeout);
            case "keepalive_nat_adapted":
                return LocaleController.formatString(R.string.MirrlyAutoPilotDecKeepalive, value);
            case "adaptive_qos_engaged":
                return LocaleController.formatString(R.string.MirrlyAutoPilotDecAdaptiveQos, formatAdaptiveQosValue(value));
            default:
                return LocaleController.formatString(
                        R.string.MirrlyAutoPilotDecGeneric,
                        formatAppliedSettingTitle(setting),
                        formatAdaptiveQosValue(value)
                );
        }
    }

    private static String formatAdaptiveQosValue(String raw) {
        if (TextUtils.isEmpty(raw)) {
            return "";
        }
        String s = raw.trim();
        String upper = s.toUpperCase(java.util.Locale.US);
        if (upper.startsWith("LVL")) {
            int paren = s.indexOf('(');
            String lvlPart = paren > 3 ? s.substring(3, paren).trim() : s.substring(3).trim();
            String reasonPart = (paren > 0 && s.endsWith(")")) ? s.substring(paren + 1, s.length() - 1).trim() : "";
            String lvlLocalized = LocaleController.formatString(R.string.MirrlyAutoPilotDecQosLevel, lvlPart);
            if (!TextUtils.isEmpty(reasonPart)) {
                return lvlLocalized + " · " + formatAppliedSettingReason(reasonPart);
            }
            return lvlLocalized;
        }
        return formatAppliedSettingReason(s);
    }

    private static String formatAppliedSettingTitle(String key) {
        switch (key) {
            case "diagnosis":
                return LocaleController.getString(R.string.MirrlyAutoPilotParamDiagnosis);
            case "ip_stack":
                return LocaleController.getString(R.string.MirrlyAutoPilotParamIpStack);
            case "doh_resolver":
                return LocaleController.getString(R.string.MirrlyAutoPilotParamDohResolver);
            case "tls_transport":
                return LocaleController.getString(R.string.MirrlyAutoPilotParamTlsTransport);
            case "dpi_fragmentation":
                return LocaleController.getString(R.string.MirrlyAutoPilotParamDpiFrag);
            case "ws_http_fallback":
                return LocaleController.getString(R.string.MirrlyAutoPilotParamWsHttp);
            case "socks5_uplink":
                return LocaleController.getString(R.string.MirrlyAutoPilotParamSocks5Uplink);
            case "media_routing":
                return LocaleController.getString(R.string.MirrlyAutoPilotParamMediaRouting);
            case "tcp_and_buffers":
                return LocaleController.getString(R.string.MirrlyAutoPilotParamTcpBuffers);
            case "pool_and_zombie":
                return LocaleController.getString(R.string.MirrlyAutoPilotParamPoolZombie);
            case "zombie_max_age":
            case "zombie_pool_max_age_secs":
                return LocaleController.getString(R.string.MirrlyAutoPilotParamZombieAge);
            case "adaptive_qos":
                return LocaleController.getString(R.string.MirrlyAutoPilotParamAdaptiveQos);
            case "adaptive_qos_thermal":
                return LocaleController.getString(R.string.MirrlyAutoPilotParamAdaptiveQosThermal);
            case "keepalive_idle_ms":
            case "websocket_keep_alive_seconds":
                return "Keep-Alive";
            default:
                return key.replace('_', ' ');
        }
    }

    private static String formatAppliedSettingReason(String reason) {
        if (TextUtils.isEmpty(reason)) {
            return "";
        }
        switch (reason) {
            case "live_probe":
                return LocaleController.getString(R.string.MirrlyAutoPilotReasonLiveProbe);
            case "DNS integrity":
                return LocaleController.getString(R.string.MirrlyAutoPilotReasonDnsIntegrity);
            case "16KB bypass":
                return LocaleController.getString(R.string.MirrlyAutoPilotReason16kbBypass);
            case "byte_probe":
                return LocaleController.getString(R.string.MirrlyAutoPilotReasonByteProbe);
            case "TSPU evasion":
                return LocaleController.getString(R.string.MirrlyAutoPilotReasonTspuEvasion);
            case "port 80 rescue":
                return LocaleController.getString(R.string.MirrlyAutoPilotReasonPort80Rescue);
            case "0-RTT safety":
                return LocaleController.getString(R.string.MirrlyAutoPilotReason0RttSafety);
            case "CGNAT anti-zombie":
                return LocaleController.getString(R.string.MirrlyAutoPilotReasonCgnatAntiZombie);
            case "thermal_ok":
                return LocaleController.getString(R.string.MirrlyAutoPilotReasonThermalOk);
            case "thermal_moderate":
                return LocaleController.getString(R.string.MirrlyAutoPilotReasonThermalModerate);
            case "thermal_severe":
                return LocaleController.getString(R.string.MirrlyAutoPilotReasonThermalSevere);
            case "heating_slope":
                return LocaleController.getString(R.string.MirrlyAutoPilotReasonHeatingSlope);
            case "high_drain":
                return LocaleController.getString(R.string.MirrlyAutoPilotReasonHighDrain);
            case "drain_severe":
                return LocaleController.getString(R.string.MirrlyAutoPilotReasonDrainSevere);
            default:
                return reason;
        }
    }
}
