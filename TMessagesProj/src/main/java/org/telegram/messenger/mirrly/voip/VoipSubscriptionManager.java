package org.telegram.messenger.mirrly.voip;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.util.Base64;

import org.json.JSONArray;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyConfig;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/**
 * Multi-protocol subscription reservoir (VLESS Reality, Hysteria2, Shadowsocks)
 * with embedded zero-latency asset seed for instant first-boot start and
 * proxy-assisted background updates from all configured subscription feeds.
 */
public final class VoipSubscriptionManager {

    public static final String[] DEFAULT_SUB_URLS = new String[]{
            "https://raw.githubusercontent.com/kort0881/vpn-checker-backend/main/checked/RU_Best/ru_white_part1.txt",
            "https://raw.githubusercontent.com/kort0881/vpn-checker-backend/main/checked/RU_Best/ru_white_part2.txt",
            "https://raw.githubusercontent.com/kort0881/vpn-checker-backend/main/checked/RU_Best/ru_white_part3.txt",
            "https://raw.githubusercontent.com/kort0881/vpn-checker-backend/main/checked/RU_Best/ru_white_all_part4.txt",
            "https://raw.githubusercontent.com/kort0881/vpn-checker-backend/main/checked/RU_Best/ru_white_all_part5.txt",
            "https://raw.githubusercontent.com/rtwo2/FastNodes/main/sub/countries/RU.txt",
            "https://raw.githubusercontent.com/3inker/v2ray-subscription/main/subs/all_ru.txt",
            "https://raw.githubusercontent.com/alexprokopev2007/kuertov/refs/heads/main/kuertov_sub_b64.txt",
            "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/refs/heads/main/Vless-Reality-White-Lists-Rus-Mobile.txt"
    };

    private static final String[] GITHUB_FALLBACK_IPS = new String[]{
            "185.199.108.133",
            "185.199.109.133",
            "185.199.110.133",
            "185.199.111.133"
    };

    public static final String DEFAULT_SUB_URL = DEFAULT_SUB_URLS[0];
    private static final String ASSET_SEED_FILE = "mirrly_voip_seed.txt";

    public static final int MAX_CURATED_CLUSTERS = 5;
    private static final int MAX_RAW_POOL_SIZE = 320;

    private static final String PREF_NAME = "mirrly_voip_vless";
    private static final String KEY_SUB_URL = "sub_url";
    private static final String KEY_SERVERS_CACHE = "servers_cache_multi_v13";
    private static final String KEY_SELECTED_ID = "selected_id_v13";
    private static final String KEY_STICKY_AUTO_ID = "sticky_auto_id_v13";
    private static final String KEY_CURATED_IDS = "curated_ids_v13";
    private static final String KEY_LAST_FETCH_WALL_MS = "last_fetch_wall_ms_v13";
    public static final long AUTO_REFRESH_TTL_MS = 12L * 60L * 60L * 1000L;

    private static final List<VoipVlessServer> cachedServers = new ArrayList<>();
    private static final List<String> curatedIds = new ArrayList<>();
    private static volatile boolean isLoaded = false;
    private static volatile boolean isFetching = false;

    private VoipSubscriptionManager() {
    }

    private static SharedPreferences getPrefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    private static void assignUniqueClusterNamesLocked() {
        HashMap<String, VoipVlessServer> byIdMap = new HashMap<>(cachedServers.size());
        for (VoipVlessServer s : cachedServers) {
            byIdMap.put(s.id, s);
        }

        List<VoipVlessServer> ordered = new ArrayList<>(cachedServers.size());
        HashSet<String> placed = new HashSet<>();

        String stickyId = getPrefs().getString(KEY_STICKY_AUTO_ID, "");
        String selectedId = getPrefs().getString(KEY_SELECTED_ID, "");
        if (!TextUtils.isEmpty(stickyId)) {
            VoipVlessServer st = byIdMap.get(stickyId);
            if (st != null && placed.add(st.id)) {
                ordered.add(st);
            }
        }
        if (!TextUtils.isEmpty(selectedId)) {
            VoipVlessServer sel = byIdMap.get(selectedId);
            if (sel != null && placed.add(sel.id)) {
                ordered.add(sel);
            }
        }
        for (String cid : curatedIds) {
            VoipVlessServer cs = byIdMap.get(cid);
            if (cs != null && placed.add(cs.id)) {
                ordered.add(cs);
            }
        }

        List<VoipVlessServer> rest = new ArrayList<>();
        for (VoipVlessServer s : cachedServers) {
            if (placed.add(s.id)) {
                rest.add(s);
            }
        }
        Collections.sort(rest, (a, b) -> a.id.compareTo(b.id));
        ordered.addAll(rest);

        HashMap<String, Integer> counts = new HashMap<>();
        for (VoipVlessServer s : ordered) {
            int next = counts.getOrDefault(s.baseClusterName, 0) + 1;
            counts.put(s.baseClusterName, next);
            s.name = next == 1 ? s.baseClusterName : (s.baseClusterName + " " + next);
        }
    }

    private static void loadSeedFromAssetsLocked() {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx == null) {
            return;
        }
        HashSet<String> seenIds = new HashSet<>();
        HashSet<String> seenEndpoints = new HashSet<>();
        for (VoipVlessServer existing : cachedServers) {
            seenIds.add(existing.id);
            seenEndpoints.add(existing.protocol + ":" + existing.host + ":" + existing.port);
        }
        try (InputStream in = ctx.getAssets().open(ASSET_SEED_FILE);
             BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null && cachedServers.size() < MAX_RAW_POOL_SIZE) {
                VoipVlessServer s = VoipVlessServer.parse(line);
                if (s != null && s.isValid() && seenIds.add(s.id)) {
                    String epKey = s.protocol + ":" + s.host + ":" + s.port;
                    if (seenEndpoints.add(epKey)) {
                        cachedServers.add(s);
                    }
                }
            }
        } catch (Throwable t) {
            FileLog.e("VoipSubscriptionManager: asset seed load failed", t);
        }
    }

    public static synchronized void load() {
        if (isLoaded) {
            return;
        }
        cachedServers.clear();
        curatedIds.clear();

        SharedPreferences prefs = getPrefs();
        if (!prefs.getBoolean("legacy_v12_evicted", false)) {
            prefs.edit()
                    .putBoolean("legacy_v12_evicted", true)
                    .remove("servers_cache_multi_v10")
                    .remove("servers_cache_multi_v9")
                    .remove("servers_cache_multi_v8")
                    .remove("servers_cache_multi_v7")
                    .remove("servers_cache_multi_v6")
                    .remove("servers_cache_multi_v5")
                    .remove("servers_cache_multi_v4")
                    .remove("servers_cache_multi_v3")
                    .remove("servers_cache_multi_v2")
                    .remove("servers_cache")
                    .remove("curated_ids_v10")
                    .remove("curated_ids_v9")
                    .remove("curated_ids_v8")
                    .remove("curated_ids")
                    .remove("sticky_auto_id_v10")
                    .remove("sticky_auto_id_v9")
                    .remove("sticky_auto_id_v8")
                    .remove("sticky_auto_id")
                    .remove("selected_id_v10")
                    .remove("selected_id_v9")
                    .remove("selected_id_v8")
                    .remove("selected_id")
                    .apply();
        }
        String curatedJson = prefs.getString(KEY_CURATED_IDS, "");
        if (!TextUtils.isEmpty(curatedJson)) {
            try {
                JSONArray cArr = new JSONArray(curatedJson);
                for (int i = 0; i < cArr.length() && curatedIds.size() < MAX_CURATED_CLUSTERS; i++) {
                    String cid = cArr.optString(i, "");
                    if (!TextUtils.isEmpty(cid) && !curatedIds.contains(cid)) {
                        curatedIds.add(cid);
                    }
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }

        HashSet<String> protectedIds = new HashSet<>(curatedIds);
        String stickyId = prefs.getString(KEY_STICKY_AUTO_ID, "");
        String selectedId = prefs.getString(KEY_SELECTED_ID, "");
        if (!TextUtils.isEmpty(stickyId)) {
            protectedIds.add(stickyId);
        }
        if (!TextUtils.isEmpty(selectedId)) {
            protectedIds.add(selectedId);
        }

        HashSet<String> seenIds = new HashSet<>();
        HashSet<String> seenEndpoints = new HashSet<>();
        int savedVer = prefs.getInt("mirrly_seed_version", 0);
        if (savedVer < 6) {
            prefs.edit().putInt("mirrly_seed_version", 6).remove(KEY_SERVERS_CACHE).remove(KEY_CURATED_IDS).remove(KEY_STICKY_AUTO_ID).apply();
            cachedServers.clear();
            curatedIds.clear();
            loadSeedFromAssetsLocked();
            saveCacheLocked();
            saveCuratedLocked();
        } else {
            String json = prefs.getString(KEY_SERVERS_CACHE, "");
            if (!TextUtils.isEmpty(json)) {
                boolean purgedInvalid = false;
                try {
                    JSONArray arr = new JSONArray(json);
                    for (int i = 0; i < arr.length(); i++) {
                        VoipVlessServer s = VoipVlessServer.fromJsonObject(arr.getJSONObject(i));
                        String epKey = s != null ? (s.protocol + ":" + s.host + ":" + s.port) : "";
                        if (s != null && s.isValid() && seenIds.add(s.id)
                                && (protectedIds.contains(s.id) || (seenEndpoints.add(epKey) && cachedServers.size() < MAX_RAW_POOL_SIZE))) {
                            seenEndpoints.add(epKey);
                            cachedServers.add(s);
                        } else {
                            purgedInvalid = true;
                        }
                    }
                } catch (Throwable t) {
                    FileLog.e(t);
                }
                if (purgedInvalid) {
                    saveCacheLocked();
                }
            }

            // Instant zero-network startup: populate from bundled APK asset seed if cache is empty
            if (cachedServers.isEmpty()) {
                loadSeedFromAssetsLocked();
            }
        }

        pruneInvalidCuratedLocked();
        assignUniqueClusterNamesLocked();
        isLoaded = true;

        if (isPoolStale()) {
            refreshSubscriptionsInBackground();
        }
    }

    private static void pruneInvalidCuratedLocked() {
        HashSet<String> validIds = new HashSet<>(cachedServers.size());
        for (VoipVlessServer s : cachedServers) {
            if (s != null && s.isValid()) {
                validIds.add(s.id);
            }
        }
        boolean changed = curatedIds.removeIf(id -> !validIds.contains(id));
        if (changed) {
            saveCuratedLocked();
        }
    }

    public static synchronized void saveCache() {
        saveCacheLocked();
    }

    private static void saveCacheLocked() {
        try {
            JSONArray arr = new JSONArray();
            for (VoipVlessServer s : cachedServers) {
                arr.put(s.toJsonObject());
            }
            getPrefs().edit().putString(KEY_SERVERS_CACHE, arr.toString()).apply();
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private static void saveCuratedLocked() {
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < Math.min(MAX_CURATED_CLUSTERS, curatedIds.size()); i++) {
                arr.put(curatedIds.get(i));
            }
            getPrefs().edit().putString(KEY_CURATED_IDS, arr.toString()).apply();
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static boolean isPoolStale() {
        long last = getPrefs().getLong(KEY_LAST_FETCH_WALL_MS, 0L);
        return last <= 0L || (System.currentTimeMillis() - last) >= AUTO_REFRESH_TTL_MS;
    }

    public static synchronized VoipVlessServer getServerById(String id) {
        if (TextUtils.isEmpty(id)) {
            return null;
        }
        load();
        for (VoipVlessServer s : cachedServers) {
            if (id.equals(s.id)) {
                return s;
            }
        }
        return null;
    }

    public static String getSubscriptionUrl() {
        return getPrefs().getString(KEY_SUB_URL, DEFAULT_SUB_URL);
    }

    public static void setSubscriptionUrl(String url) {
        getPrefs().edit().putString(KEY_SUB_URL, url).apply();
    }

    public static String getSelectedServerId() {
        return getPrefs().getString(KEY_SELECTED_ID, "");
    }

    public static synchronized void setSelectedServerId(String id) {
        load();
        String normalized = id != null ? id : "";
        getPrefs().edit().putString(KEY_SELECTED_ID, normalized).apply();
        if (!TextUtils.isEmpty(normalized) && !curatedIds.contains(normalized)) {
            VoipVlessServer s = getServerById(normalized);
            if (s != null) {
                if (curatedIds.size() >= MAX_CURATED_CLUSTERS) {
                    String sticky = getStickyAutoServerId();
                    int removeIdx = curatedIds.size() - 1;
                    if (removeIdx >= 0 && curatedIds.get(removeIdx).equals(sticky) && curatedIds.size() > 1) {
                        removeIdx = curatedIds.size() - 2;
                    }
                    if (removeIdx >= 0) {
                        curatedIds.remove(removeIdx);
                    }
                }
                curatedIds.add(normalized);
                assignUniqueClusterNamesLocked();
                saveCuratedLocked();
            }
        }
    }

    public static String getStickyAutoServerId() {
        return getPrefs().getString(KEY_STICKY_AUTO_ID, "");
    }

    public static synchronized void setStickyAutoServerId(String id) {
        load();
        String normalized = id != null ? id : "";
        getPrefs().edit().putString(KEY_STICKY_AUTO_ID, normalized).apply();
    }

    public static synchronized void onFilterModeChanged() {
        load();
        resetAllE2eFailures();
        int filterMode = MirrlyConfig.getVoipNodeFilterMode();
        String selectedId = getSelectedServerId();
        if (!TextUtils.isEmpty(selectedId)) {
            VoipVlessServer sel = getServerById(selectedId);
            if (sel != null && !sel.matchesFilter(filterMode)) {
                setSelectedServerId("");
            }
        }
        String stickyId = getStickyAutoServerId();
        if (!TextUtils.isEmpty(stickyId)) {
            VoipVlessServer sticky = getServerById(stickyId);
            if (sticky != null && !sticky.matchesFilter(filterMode)) {
                setStickyAutoServerId("");
            }
        }
        curatedIds.clear();
        for (VoipVlessServer s : cachedServers) {
            if (s != null && s.isValid() && s.matchesFilter(filterMode)) {
                if (curatedIds.size() < MAX_CURATED_CLUSTERS) {
                    curatedIds.add(s.id);
                }
            }
        }
        assignUniqueClusterNamesLocked();
        saveCuratedLocked();

        Context ctx = ApplicationLoader.applicationContext;
        if (ctx != null) {
            VoipProxyController.reloadActiveServerAsync(ctx);
        }
        org.telegram.messenger.AndroidUtilities.runOnUIThread(() -> {
            org.telegram.messenger.NotificationCenter.getGlobalInstance().postNotificationName(org.telegram.messenger.NotificationCenter.proxySettingsChanged);
            org.telegram.messenger.NotificationCenter.getGlobalInstance().postNotificationName(org.telegram.messenger.NotificationCenter.mirrlyVoipNodesCheckDone, "");
        });
        MirrlyCallNodesController.checkAll(true);
    }

    public static synchronized void updateCuratedAndSticky(VoipVlessServer winner, List<VoipVlessServer> verifiedFast) {
        load();
        int filterMode = MirrlyConfig.getVoipNodeFilterMode();
        if (winner != null && winner.isValid() && winner.matchesFilter(filterMode)) {
            getPrefs().edit().putString(KEY_STICKY_AUTO_ID, winner.id).apply();
        }

        List<VoipVlessServer> merged = new ArrayList<>();
        HashSet<String> seenIds = new HashSet<>();
        HashSet<String> seenHosts = new HashSet<>();

        if (winner != null && winner.isValid() && winner.matchesFilter(filterMode)) {
            seenIds.add(winner.id);
            seenHosts.add(winner.host);
            merged.add(winner);
        }

        if (verifiedFast != null) {
            List<VoipVlessServer> sortedFast = new ArrayList<>(verifiedFast);
            Collections.sort(sortedFast, (a, b) -> {
                long pa = a.pingMs > 0 ? a.pingMs : Long.MAX_VALUE;
                long pb = b.pingMs > 0 ? b.pingMs : Long.MAX_VALUE;
                return Long.compare(pa, pb);
            });
            for (VoipVlessServer s : sortedFast) {
                if (merged.size() >= MAX_CURATED_CLUSTERS) {
                    break;
                }
                if (s != null && s.isValid() && !s.e2eFailed && s.matchesFilter(filterMode) && seenIds.add(s.id) && seenHosts.add(s.host)) {
                    merged.add(s);
                }
            }
        }

        if (merged.size() < MAX_CURATED_CLUSTERS) {
            for (String prevId : curatedIds) {
                if (merged.size() >= MAX_CURATED_CLUSTERS) {
                    break;
                }
                VoipVlessServer prev = getServerById(prevId);
                if (prev != null && prev.isValid() && !prev.e2eFailed
                        && prev.pingMs > 0 && prev.matchesFilter(filterMode) && seenIds.add(prev.id) && seenHosts.add(prev.host)) {
                    merged.add(prev);
                }
            }
        }

        if (merged.size() < MAX_CURATED_CLUSTERS) {
            for (VoipVlessServer s : cachedServers) {
                if (merged.size() >= MAX_CURATED_CLUSTERS) {
                    break;
                }
                if (s != null && s.isValid() && !s.isFailed() && s.matchesFilter(filterMode)
                        && seenIds.add(s.id) && seenHosts.add(s.host)) {
                    merged.add(s);
                }
            }
        }

        String manualId = getSelectedServerId();
        if (!TextUtils.isEmpty(manualId) && !seenIds.contains(manualId)) {
            VoipVlessServer manual = getServerById(manualId);
            if (manual != null && manual.isValid() && manual.matchesFilter(filterMode)) {
                if (merged.size() >= MAX_CURATED_CLUSTERS) {
                    merged.set(MAX_CURATED_CLUSTERS - 1, manual);
                } else {
                    merged.add(manual);
                }
            }
        }

        Collections.sort(merged, (a, b) -> {
            long pa = a.pingMs > 0 ? a.pingMs : Long.MAX_VALUE;
            long pb = b.pingMs > 0 ? b.pingMs : Long.MAX_VALUE;
            return Long.compare(pa, pb);
        });

        curatedIds.clear();
        for (int i = 0; i < Math.min(MAX_CURATED_CLUSTERS, merged.size()); i++) {
            curatedIds.add(merged.get(i).id);
        }
        assignUniqueClusterNamesLocked();
        saveCuratedLocked();
        saveCacheLocked();
    }

    public static synchronized List<VoipVlessServer> getCuratedServers() {
        load();
        int filterMode = MirrlyConfig.getVoipNodeFilterMode();
        List<VoipVlessServer> list = new ArrayList<>(MAX_CURATED_CLUSTERS);
        HashSet<String> added = new HashSet<>();

        for (String id : curatedIds) {
            if (list.size() >= MAX_CURATED_CLUSTERS) {
                break;
            }
            VoipVlessServer s = getServerById(id);
            if (s != null && s.isValid() && s.matchesFilter(filterMode) && added.add(s.id)) {
                list.add(s);
            }
        }

        String stickyId = getStickyAutoServerId();
        if (!TextUtils.isEmpty(stickyId) && added.add(stickyId) && list.size() < MAX_CURATED_CLUSTERS) {
            VoipVlessServer st = getServerById(stickyId);
            if (st != null && st.isValid() && st.matchesFilter(filterMode)) {
                list.add(0, st);
            }
        }

        String selectedId = getSelectedServerId();
        if (!TextUtils.isEmpty(selectedId) && added.add(selectedId)) {
            VoipVlessServer sel = getServerById(selectedId);
            if (sel != null && sel.isValid() && sel.matchesFilter(filterMode)) {
                if (list.size() >= MAX_CURATED_CLUSTERS) {
                    list.set(MAX_CURATED_CLUSTERS - 1, sel);
                } else {
                    list.add(sel);
                }
            }
        }

        if (list.isEmpty()) {
            for (VoipVlessServer s : cachedServers) {
                if (list.size() >= MAX_CURATED_CLUSTERS) {
                    break;
                }
                if (s != null && s.isValid() && !s.isFailed() && s.matchesFilter(filterMode) && added.add(s.id)) {
                    list.add(s);
                }
            }
        }
        if (list.isEmpty()) {
            for (VoipVlessServer s : cachedServers) {
                if (list.size() >= MAX_CURATED_CLUSTERS) {
                    break;
                }
                if (s != null && s.isValid() && s.matchesFilter(filterMode) && added.add(s.id)) {
                    list.add(s);
                }
            }
        }
        return list;
    }

    public static synchronized List<VoipVlessServer> getRawPool() {
        load();
        return new ArrayList<>(cachedServers);
    }

    public static synchronized List<VoipVlessServer> getFilteredRawPool(int filterMode) {
        load();
        List<VoipVlessServer> list = new ArrayList<>(cachedServers.size());
        for (VoipVlessServer s : cachedServers) {
            if (s != null && s.isValid() && s.matchesFilter(filterMode)) {
                list.add(s);
            }
        }
        return list;
    }

    public static synchronized List<VoipVlessServer> getServers() {
        return getCuratedServers();
    }

    public static synchronized List<VoipVlessServer> getCandidateServers() {
        return getCuratedServers();
    }

    public static synchronized VoipVlessServer getActiveServer() {
        load();
        int filterMode = MirrlyConfig.getVoipNodeFilterMode();
        String selectedId = getSelectedServerId();
        if (!TextUtils.isEmpty(selectedId)) {
            VoipVlessServer pinned = getServerById(selectedId);
            if (pinned != null && pinned.isValid() && pinned.matchesFilter(filterMode)) {
                return pinned;
            }
        }
        String stickyId = getStickyAutoServerId();
        if (!TextUtils.isEmpty(stickyId)) {
            VoipVlessServer sticky = getServerById(stickyId);
            if (sticky != null && sticky.isValid() && !sticky.isFailed() && sticky.matchesFilter(filterMode)) {
                return sticky;
            }
        }
        for (String cid : curatedIds) {
            VoipVlessServer cs = getServerById(cid);
            if (cs != null && cs.isValid() && !cs.isFailed() && cs.matchesFilter(filterMode)) {
                return cs;
            }
        }
        for (VoipVlessServer s : cachedServers) {
            if (s != null && s.isValid() && !s.isFailed() && s.matchesFilter(filterMode)) {
                return s;
            }
        }
        for (VoipVlessServer s : cachedServers) {
            if (s != null && s.isValid() && s.matchesFilter(filterMode)) {
                return s;
            }
        }
        return null;
    }

    public static synchronized void markServerFailed(String id) {
        if (TextUtils.isEmpty(id)) {
            return;
        }
        load();
        for (VoipVlessServer s : cachedServers) {
            if (id.equals(s.id)) {
                s.pingMs = -2;
                s.e2eFailed = true;
                s.failedAt = android.os.SystemClock.elapsedRealtime();
                break;
            }
        }
        if (id.equals(getStickyAutoServerId())) {
            getPrefs().edit().putString(KEY_STICKY_AUTO_ID, "").apply();
        }
    }

    public static synchronized void resetAllE2eFailures() {
        load();
        for (VoipVlessServer s : cachedServers) {
            s.e2eFailed = false;
            if (s.pingMs == -2) {
                s.pingMs = -1;
            }
        }
        saveCacheLocked();
    }

    public interface FetchCallback {
        void onComplete(List<VoipVlessServer> servers, String error);
    }

    public static void refreshSubscriptionsInBackground() {
        if (isFetching) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            try {
                Thread.sleep(25_000L);
            } catch (InterruptedException ignored) {
                return;
            }
            fetchSubscriptionBlocking(null, null);
        });
    }

    private static String downloadTextWithProxyFallback(String targetUrl) {
        // 1. If local VoIP tunnel is already verified, fetch via 127.0.0.1:10850 first so GitHub TSPU throttling is bypassed
        if (VoipProxyController.isActiveVerified() && VoipProxyController.getPort() > 0) {
            String viaVoip = downloadSingleAttempt(targetUrl, new Proxy(Proxy.Type.SOCKS, new InetSocketAddress("127.0.0.1", VoipProxyController.getPort())), 4500, 7000);
            if (!TextUtils.isEmpty(viaVoip)) {
                return viaVoip;
            }
        }
        // 2. Fast direct attempt (short timeout so TSPU throttling never stalls)
        String direct = downloadSingleAttempt(targetUrl, Proxy.NO_PROXY, 3500, 6000);
        if (!TextUtils.isEmpty(direct)) {
            return direct;
        }
        // 3. Fallback via MirrlyEngine local SOCKS5 if listening
        if (MirrlyConfig.effectiveSocks5Port > 0) {
            String viaEngine = downloadSingleAttempt(targetUrl, new Proxy(Proxy.Type.SOCKS, new InetSocketAddress("127.0.0.1", MirrlyConfig.effectiveSocks5Port)), 5000, 8000);
            if (!TextUtils.isEmpty(viaEngine)) {
                return viaEngine;
            }
        }
        // 4. Fallback for raw.githubusercontent.com using hardcoded clean IPv4 addresses when DNS/IPv6 is broken by TSPU
        if (targetUrl.contains("raw.githubusercontent.com")) {
            for (String fallbackIp : GITHUB_FALLBACK_IPS) {
                String ipReplacedUrl = targetUrl.replace("raw.githubusercontent.com", fallbackIp);
                String fallbackDirect = downloadSingleAttempt(ipReplacedUrl, "raw.githubusercontent.com", Proxy.NO_PROXY, 4000, 6000);
                if (!TextUtils.isEmpty(fallbackDirect)) {
                    return fallbackDirect;
                }
            }
        }
        return null;
    }

    private static String downloadSingleAttempt(String targetUrl, Proxy proxy, int connectTimeoutMs, int readTimeoutMs) {
        return downloadSingleAttempt(targetUrl, null, proxy, connectTimeoutMs, readTimeoutMs);
    }

    private static String downloadSingleAttempt(String targetUrl, String hostHeader, Proxy proxy, int connectTimeoutMs, int readTimeoutMs) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(targetUrl);
            conn = (HttpURLConnection) (proxy != null ? url.openConnection(proxy) : url.openConnection());
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) MirrlyGram/13.2");
            if (!TextUtils.isEmpty(hostHeader)) {
                conn.setRequestProperty("Host", hostHeader);
            }
            if (conn.getResponseCode() != 200) {
                return null;
            }
            try (InputStream in = conn.getInputStream();
                 BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line).append('\n');
                }
                return sb.toString().trim();
            }
        } catch (Throwable ignore) {
            return null;
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Throwable ignore) {
                }
            }
        }
    }

    private static void appendStridedCap(List<VoipVlessServer> dst, List<VoipVlessServer> src, int cap) {
        if (src.isEmpty() || cap <= 0) {
            return;
        }
        if (src.size() <= cap) {
            dst.addAll(src);
            return;
        }
        double step = (double) src.size() / (double) cap;
        for (int i = 0; i < cap; i++) {
            int idx = Math.min(src.size() - 1, (int) (i * step));
            dst.add(src.get(idx));
        }
    }

    public static String fetchSubscriptionBlocking(String customUrl, List<VoipVlessServer> outServers) {
        if (isFetching) {
            List<VoipVlessServer> existing = getRawPool();
            if (outServers != null) {
                outServers.addAll(existing);
            }
            return existing.isEmpty() ? "Fetch already in progress" : null;
        }
        isFetching = true;
        List<VoipVlessServer> result = new ArrayList<>();
        String errorMsg = null;
        try {
            String[] urlsToFetch;
            if (!TextUtils.isEmpty(customUrl)) {
                urlsToFetch = new String[]{customUrl};
            } else {
                String saved = getPrefs().getString(KEY_SUB_URL, "");
                if (!TextUtils.isEmpty(saved) && !DEFAULT_SUB_URL.equals(saved)) {
                    urlsToFetch = new String[]{saved};
                } else {
                    urlsToFetch = DEFAULT_SUB_URLS;
                }
            }

            List<VoipVlessServer> hy2List = new ArrayList<>();
            List<VoipVlessServer> ssList = new ArrayList<>();
            List<VoipVlessServer> vlessList = new ArrayList<>();
            HashSet<String> seenIds = new HashSet<>();
            HashSet<String> seenEndpoints = new HashSet<>();

            for (String targetUrl : urlsToFetch) {
                String content = downloadTextWithProxyFallback(targetUrl);
                if (TextUtils.isEmpty(content)) {
                    continue;
                }
                if (!content.contains("://")) {
                    try {
                        byte[] decoded = Base64.decode(content, Base64.DEFAULT);
                        content = new String(decoded, StandardCharsets.UTF_8);
                    } catch (Throwable ignore) {
                    }
                }
                for (String rawLine : content.split("\n")) {
                    String line = rawLine.trim();
                    if (line.isEmpty()) {
                        continue;
                    }
                    VoipVlessServer s = VoipVlessServer.parse(line);
                    if (s != null && s.isValid() && seenIds.add(s.id)) {
                        String epKey = s.protocol + ":" + s.host + ":" + s.port;
                        if (seenEndpoints.add(epKey)) {
                            if (VoipVlessServer.PROTO_HYSTERIA2.equals(s.protocol)) {
                                hy2List.add(s);
                            } else if (VoipVlessServer.PROTO_SHADOWSOCKS.equals(s.protocol)) {
                                ssList.add(s);
                            } else {
                                vlessList.add(s);
                            }
                        }
                    }
                }
            }

            appendStridedCap(result, hy2List, 45);
            appendStridedCap(result, ssList, 35);
            appendStridedCap(result, vlessList, MAX_RAW_POOL_SIZE - result.size());

            if (result.size() >= 3) {
                synchronized (VoipSubscriptionManager.class) {
                    if (!isLoaded) {
                        isLoaded = true;
                    }
                    HashMap<String, VoipVlessServer> prevMap = new HashMap<>(cachedServers.size());
                    for (VoipVlessServer old : cachedServers) {
                        prevMap.put(old.id, old);
                    }
                    HashSet<String> includedIds = new HashSet<>(result.size());
                    for (VoipVlessServer s : result) {
                        includedIds.add(s.id);
                        VoipVlessServer prev = prevMap.get(s.id);
                        if (prev != null) {
                            if (prev.pingMs > 0 && !prev.e2eFailed) {
                                s.pingMs = prev.pingMs;
                            }
                            s.udpState = prev.udpState;
                            s.preferredPacketEncoding = prev.preferredPacketEncoding;
                        }
                    }

                    List<String> keepIds = new ArrayList<>(curatedIds);
                    String stickyId = getStickyAutoServerId();
                    String selectedId = getSelectedServerId();
                    if (!TextUtils.isEmpty(stickyId)) {
                        keepIds.add(stickyId);
                    }
                    if (!TextUtils.isEmpty(selectedId)) {
                        keepIds.add(selectedId);
                    }
                    for (String kid : keepIds) {
                        if (includedIds.add(kid)) {
                            VoipVlessServer kept = prevMap.get(kid);
                            if (kept != null && kept.isValid()) {
                                result.add(0, kept);
                            }
                        }
                    }

                    cachedServers.clear();
                    cachedServers.addAll(result);
                    pruneInvalidCuratedLocked();
                    assignUniqueClusterNamesLocked();
                    getPrefs().edit().putLong(KEY_LAST_FETCH_WALL_MS, System.currentTimeMillis()).apply();
                    saveCacheLocked();
                }
            } else {
                errorMsg = "No valid relay clusters found";
            }
        } catch (Throwable t) {
            FileLog.e(t);
            errorMsg = t.getMessage();
        } finally {
            isFetching = false;
        }
        if (outServers != null) {
            outServers.addAll(result);
        }
        return errorMsg;
    }

    public static void fetchSubscriptionAsync(String urlStr, FetchCallback callback) {
        Utilities.globalQueue.postRunnable(() -> {
            List<VoipVlessServer> res = new ArrayList<>();
            String err = fetchSubscriptionBlocking(urlStr, res);
            final String finalErr = err;
            final List<VoipVlessServer> finalCurated = getCuratedServers();
            if (callback != null) {
                AndroidUtilities.runOnUIThread(() -> callback.onComplete(finalCurated, finalErr));
            }
        });
    }
}
