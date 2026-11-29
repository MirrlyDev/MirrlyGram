package org.telegram.messenger.mirrly.voip;

import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Base64;

import org.json.JSONObject;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class VoipVlessServer {

    public static final String PROTO_VLESS = "vless";
    public static final String PROTO_HYSTERIA2 = "hysteria2";
    public static final String PROTO_SHADOWSOCKS = "shadowsocks";

    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );

    private static final Set<String> VALID_UTLS_FPS = new HashSet<>(Arrays.asList(
            "chrome", "firefox", "safari", "ios", "android", "edge", "360", "qq", "random", "randomized"
    ));

    private static final Set<String> VALID_SS_METHODS = new HashSet<>(Arrays.asList(
            "aes-128-gcm",
            "aes-192-gcm",
            "aes-256-gcm",
            "chacha20-ietf-poly1305",
            "xchacha20-ietf-poly1305",
            "2022-blake3-aes-128-gcm",
            "2022-blake3-aes-256-gcm",
            "2022-blake3-chacha20-poly1305"
    ));

    // Domestic exits inside censored jurisdictions where Telegram VoIP/DCs are blocked upstream
    private static final Set<String> CENSORED_EXIT_ISO_CODES = new HashSet<>(Arrays.asList(
            "CN", "IR", "TM"
    ));

    private static boolean hasCensoredExitRemark(String uriStr) {
        int hashIdx = uriStr.indexOf('#');
        if (hashIdx < 0 || hashIdx + 1 >= uriStr.length()) {
            return false;
        }
        try {
            String remark = URLDecoder.decode(uriStr.substring(hashIdx + 1), StandardCharsets.UTF_8.name()).trim();
            if (remark.length() == 2 && Character.isUpperCase(remark.charAt(0)) && Character.isUpperCase(remark.charAt(1))) {
                return CENSORED_EXIT_ISO_CODES.contains(remark);
            }
            int len = remark.length();
            int i = 0;
            String detectedIso = null;
            while (i < len) {
                int cp1 = Character.codePointAt(remark, i);
                int step1 = Character.charCount(cp1);
                if (cp1 >= 0x1F1E6 && cp1 <= 0x1F1FF && (i + step1) < len) {
                    int cp2 = Character.codePointAt(remark, i + step1);
                    if (cp2 >= 0x1F1E6 && cp2 <= 0x1F1FF) {
                        detectedIso = new String(new char[]{
                                (char) ('A' + (cp1 - 0x1F1E6)),
                                (char) ('A' + (cp2 - 0x1F1E6))
                        });
                        break;
                    }
                }
                i += step1;
            }
            if (detectedIso != null) {
                return CENSORED_EXIT_ISO_CODES.contains(detectedIso);
            }
            String lowerRem = remark.toLowerCase(Locale.US);
            // In happ_tmn feeds, lines without a country flag ("#@happ_tmn") failed upstream exit GeoIP health check
            if (lowerRem.contains("happ_tmn")) {
                return true;
            }
        } catch (Throwable ignore) {
        }
        return false;
    }

    public static final String[] EDGE_CLUSTER_NAMES = new String[]{
            "Edge Phoenix", "Edge Nova", "Edge Vega", "Edge Zenith", "Edge Pulse",
            "Edge Nexus", "Edge Horizon", "Edge Polaris", "Edge Cosmos", "Edge Sirius",
            "Edge Astra", "Edge Apex", "Edge Titan", "Edge Aurora", "Edge Hyper",
            "Edge Quantum", "Edge Eclipse", "Edge Helios", "Edge Vesper", "Edge Centauri",
            "Edge Lyra", "Edge Orion", "Edge Cygnus", "Edge Draco", "Edge Aquila",
            "Edge Perseus", "Edge Andromeda", "Edge Cassiopeia", "Edge Pegasus", "Edge Altair",
            "Edge Rigel", "Edge Antares", "Edge Capella", "Edge Arcturus", "Edge Spica",
            "Edge Deneb", "Edge Regulus", "Edge Aldebaran", "Edge Carina", "Edge Vela",
            "Edge Hydra", "Edge Leo", "Edge Taurus", "Edge Gemini", "Edge Aries",
            "Edge Scorpius", "Edge Sagitta", "Edge Delphinus", "Edge Columba", "Edge Corvus",
            "Edge Crater", "Edge Dorado", "Edge Eridanus", "Edge Fornax", "Edge Grus",
            "Edge Indus", "Edge Lacerta", "Edge Lepus", "Edge Lupus", "Edge Lynx",
            "Edge Mensa", "Edge Monoceros", "Edge Norma", "Edge Pyxis"
    };

    public final String id;
    public final String protocol; // "vless", "hysteria2", "shadowsocks"
    public final String uuid; // UUID for vless, password for hysteria2 / shadowsocks
    public final String host;
    public final int port;
    public final String security; // "reality", "tls", or "none"
    public final String sni;
    public final String pbk; // reality public key
    public final String sid; // reality short id
    public final String flow; // "xtls-rprx-vision"
    public final String transport; // "tcp", "ws", "grpc", "httpupgrade", "http"
    public final String path;
    public final String fp;
    public final String hostHeader;
    public final String serviceName;
    public final String ssMethod;
    public final boolean allowInsecure;
    public final String obfsType;
    public final String obfsPassword;
    public final String baseClusterName;
    public final String remark;
    public final boolean isWhiteList;
    public final boolean isRussianNode;
    public final boolean isForeignNode;
    public volatile String name;
    public volatile long pingMs = -1;
    public volatile int udpState = 0; // 0 = untested, 1 = Telegram+UDP verified, -1 = TCP-only
    public volatile String preferredPacketEncoding = "xudp";
    public volatile boolean e2eFailed = false;
    public volatile long failedAt = 0;
    public transient volatile boolean checking = false;
    public transient volatile long availableCheckTime = 0;
    public transient volatile long generation = 0;

    public boolean isFailed() {
        if (!e2eFailed) {
            return false;
        }
        long now = SystemClock.elapsedRealtime();
        if (failedAt > 0 && (now - failedAt) > 45_000L) {
            e2eFailed = false;
            failedAt = 0;
            return false;
        }
        return true;
    }

    public VoipVlessServer(String id, String uuid, String host, int port, String security,
                           String sni, String pbk, String sid, String flow,
                           String transport, String path, String name) {
        this(id, PROTO_VLESS, uuid, host, port, security, sni, pbk, sid, flow,
                transport, path, "chrome", "", "", "", false, "", "", name, "");
    }

    public VoipVlessServer(String id, String protocol, String uuid, String host, int port,
                           String security, String sni, String pbk, String sid, String flow,
                           String transport, String path, String fp,
                           String hostHeader, String serviceName,
                           String ssMethod, boolean allowInsecure,
                           String obfsType, String obfsPassword, String name) {
        this(id, protocol, uuid, host, port, security, sni, pbk, sid, flow,
                transport, path, fp, hostHeader, serviceName, ssMethod, allowInsecure,
                obfsType, obfsPassword, name, "");
    }

    public VoipVlessServer(String id, String protocol, String uuid, String host, int port,
                           String security, String sni, String pbk, String sid, String flow,
                           String transport, String path, String fp,
                           String hostHeader, String serviceName,
                           String ssMethod, boolean allowInsecure,
                           String obfsType, String obfsPassword, String name, String remark) {
        this.protocol = !TextUtils.isEmpty(protocol) ? protocol.trim().toLowerCase(Locale.US) : PROTO_VLESS;
        this.uuid = uuid != null ? uuid.trim() : "";
        this.host = normalizeHost(host);
        this.port = port;
        this.id = !TextUtils.isEmpty(id) ? id : (this.protocol + ":" + this.host + ":" + this.port + ":" + this.uuid);
        this.security = !TextUtils.isEmpty(security) ? security.trim().toLowerCase(Locale.US) : "reality";
        this.sni = sni != null ? sni.trim() : "";
        this.pbk = pbk != null ? pbk.trim() : "";
        this.sid = sid != null ? sid.trim() : "";
        this.flow = flow != null ? flow.trim() : "";
        this.transport = normalizeTransport(transport);
        this.path = path != null ? path.trim() : "";
        this.fp = normalizeFingerprint(fp);
        this.hostHeader = hostHeader != null ? hostHeader.trim() : "";
        this.serviceName = serviceName != null ? serviceName.trim() : "";
        this.ssMethod = ssMethod != null ? ssMethod.trim().toLowerCase(Locale.US) : "";
        this.allowInsecure = allowInsecure;
        this.obfsType = obfsType != null ? obfsType.trim().toLowerCase(Locale.US) : "";
        this.obfsPassword = obfsPassword != null ? obfsPassword.trim() : "";
        this.remark = remark != null ? remark.trim() : "";
        this.baseClusterName = computeClusterName(this.id);
        this.name = !TextUtils.isEmpty(name) ? name : this.baseClusterName;
        this.isWhiteList = detectWhiteList(this.sni, this.host, this.remark);
        this.isRussianNode = detectRussianNode(this.sni, this.host, this.remark, this.isWhiteList);
        this.isForeignNode = !this.isRussianNode;
    }

    public static String computeClusterName(String stableKey) {
        if (TextUtils.isEmpty(stableKey)) {
            return EDGE_CLUSTER_NAMES[0];
        }
        int hash = 0x811c9dc5;
        for (int i = 0; i < stableKey.length(); i++) {
            hash ^= stableKey.charAt(i);
            hash *= 0x01000193;
        }
        int idx = (hash & 0x7fffffff) % EDGE_CLUSTER_NAMES.length;
        return EDGE_CLUSTER_NAMES[idx];
    }

    public String getDisplayName() {
        return !TextUtils.isEmpty(name) ? name : baseClusterName;
    }

    public boolean isUdpNativeProtocol() {
        return PROTO_HYSTERIA2.equals(protocol);
    }

    private static String normalizeHost(String rawHost) {
        if (rawHost == null) {
            return "";
        }
        String h = rawHost.trim();
        if (h.startsWith("[") && h.endsWith("]") && h.length() > 2) {
            h = h.substring(1, h.length() - 1).trim();
        }
        return h;
    }

    public static String normalizeTransport(String rawTransport) {
        if (rawTransport == null) {
            return "tcp";
        }
        String t = rawTransport.trim().toLowerCase(Locale.US);
        if (t.isEmpty() || "raw".equals(t) || "tcp".equals(t) || "none".equals(t)) {
            return "tcp";
        }
        if ("websocket".equals(t)) {
            return "ws";
        }
        if ("h2".equals(t) || "http".equals(t) || "xhttp".equals(t)) {
            return "httpupgrade";
        }
        return t;
    }

    public static String normalizeFingerprint(String rawFp) {
        if (rawFp == null) {
            return "chrome";
        }
        String clean = rawFp.trim().toLowerCase(Locale.US);
        if (VALID_UTLS_FPS.contains(clean)) {
            return "randomized".equals(clean) ? "random" : clean;
        }
        return "chrome";
    }

    private static boolean allSameChar(String s) {
        if (s == null || s.isEmpty()) {
            return true;
        }
        char first = s.charAt(0);
        for (int i = 1; i < s.length(); i++) {
            if (s.charAt(i) != first) {
                return false;
            }
        }
        return true;
    }

    private static boolean isMalformedSni(String rawSni) {
        if (TextUtils.isEmpty(rawSni)) {
            return true;
        }
        String lower = rawSni.trim().toLowerCase(Locale.US);
        return "xx.xx".equals(lower)
                || !lower.contains(".")
                || lower.endsWith(".")
                || lower.endsWith(".rkn")
                || lower.endsWith(".local")
                || lower.endsWith(".invalid");
    }

    private static final Set<String> WHITE_LIST_DOMAINS = new HashSet<>(Arrays.asList(
            "x5media.ru", "max.ru", "birch-ledger.justext.space", "ya.ru", "yandex.ru",
            "yandexcloud.net", "storage.yandex.net", "vk.com", "vk-portal.net", "vkuser.net", "userapi.com",
            "gosuslugi.ru", "sberbank.ru", "tbank.ru", "tinkoff.ru", "ozon.ru", "wildberries.ru", "wb.ru",
            "rutube.ru", "dzen.ru", "mail.ru", "ok.ru", "kinopoisk.ru", "avito.ru", "auto.ru",
            "fastly.net", "fastly.com", "steamstatic.com", "2gis.ru", "2gis-online.ru", "rambler.ru",
            "megafon.ru", "mts.ru", "beeline.ru", "tele2.ru", "rostelecom.ru", "hh.ru", "cian.ru", "x5.ru", "apple.com"
    ));

    public static boolean isWhiteListDomain(String domain) {
        if (TextUtils.isEmpty(domain)) {
            return false;
        }
        String d = domain.trim().toLowerCase(Locale.US);
        for (String wl : WHITE_LIST_DOMAINS) {
            if (d.equals(wl) || d.endsWith("." + wl)) {
                return true;
            }
        }
        return false;
    }

    public static boolean detectWhiteList(String sni, String host, String remark) {
        if (isWhiteListDomain(sni) || isWhiteListDomain(host)) {
            return true;
        }
        String rem = (remark != null ? remark : "").toLowerCase(Locale.US);
        return rem.contains("vk")
                || rem.contains("cidr")
                || rem.contains("whitelist")
                || rem.contains("white_list")
                || rem.contains("white-list")
                || rem.contains("белые")
                || rem.contains("белый")
                || rem.contains("вайтлист")
                || rem.contains("x5media")
                || rem.contains("max.ru")
                || rem.contains("birch-ledger");
    }

    private static boolean isKnownRussianIp(String host) {
        if (TextUtils.isEmpty(host)) {
            return false;
        }
        return host.startsWith("37.9.") || host.startsWith("82.202.") || host.startsWith("88.218.")
                || host.startsWith("84.54.") || host.startsWith("178.236.") || host.startsWith("195.209.")
                || host.startsWith("141.8.") || host.startsWith("212.233.") || host.startsWith("213.171.")
                || host.startsWith("188.225.") || host.startsWith("185.129.") || host.startsWith("185.178.")
                || host.startsWith("109.237.") || host.startsWith("109.236.") || host.startsWith("109.122.")
                || host.startsWith("109.120.") || host.startsWith("109.107.") || host.startsWith("129.101.")
                || host.startsWith("130.193.") || host.startsWith("130.49.") || host.startsWith("103.88.")
                || host.startsWith("94.228.") || host.startsWith("94.131.") || host.startsWith("95.213.")
                || host.startsWith("91.240.") || host.startsWith("95.173.") || host.startsWith("77.88.");
    }

    public static boolean detectRussianNode(String sni, String host, String remark, boolean isWhiteList) {
        if (isWhiteList) {
            return true;
        }
        String lowerHost = (host != null ? host : "").toLowerCase(Locale.US);
        String lowerSni = (sni != null ? sni : "").toLowerCase(Locale.US);
        String lowerRem = (remark != null ? remark : "").toLowerCase(Locale.US);

        if (lowerHost.endsWith(".ru") || lowerSni.endsWith(".ru")
                || lowerHost.contains("russia") || lowerSni.contains("russia")
                || lowerSni.startsWith("ru") || lowerSni.contains("sbrussia")
                || lowerSni.contains("yandex") || lowerSni.contains("vk.com")
                || lowerSni.contains("userapi") || lowerSni.contains("x5media")) {
            return true;
        }

        if (lowerRem.contains("🇷🇺") || lowerRem.contains("россия") || lowerRem.contains("russia")
                || lowerRem.contains("sbrussia") || lowerRem.contains("moscow") || lowerRem.contains("москва")
                || lowerRem.contains("spb") || lowerRem.contains("спб") || lowerRem.contains("kuertov")
                || lowerRem.contains("ru-") || lowerRem.contains("-ru") || lowerRem.contains(" ru ")
                || lowerRem.contains("tmn") || lowerRem.contains("vlessforu") || lowerRem.contains("aetrisvpn")
                || lowerRem.startsWith("ru ") || lowerRem.endsWith(" ru") || lowerRem.equals("ru")
                || lowerRem.contains("ru_") || lowerRem.contains("_ru")) {
            return true;
        }

        return isKnownRussianIp(lowerHost);
    }

    public boolean matchesFilter(int filterMode) {
        switch (filterMode) {
            case org.telegram.messenger.mirrly.MirrlyConfig.NODE_FILTER_WHITE_LISTS:
                return this.isWhiteList;
            case org.telegram.messenger.mirrly.MirrlyConfig.NODE_FILTER_RU_ONLY:
                return this.isRussianNode;
            case org.telegram.messenger.mirrly.MirrlyConfig.NODE_FILTER_FOREIGN_ONLY:
                return this.isForeignNode;
            case org.telegram.messenger.mirrly.MirrlyConfig.NODE_FILTER_ALL:
            default:
                return true;
        }
    }

    public boolean isValid() {
        if (TextUtils.isEmpty(host) || host.contains(" ")) {
            return false;
        }
        String lowerHost = host.toLowerCase(Locale.US);
        if ("localhost".equals(lowerHost)
                || "127.0.0.1".equals(lowerHost)
                || "0.0.0.0".equals(lowerHost)
                || "::1".equals(lowerHost)
                || "::".equals(lowerHost)
                || lowerHost.startsWith("127.")) {
            return false;
        }
        if (port <= 0 || port > 65535) {
            return false;
        }

        if (PROTO_HYSTERIA2.equals(protocol)) {
            if (TextUtils.isEmpty(uuid)) {
                return false;
            }
            if (!TextUtils.isEmpty(sni) && isMalformedSni(sni)) {
                return false;
            }
            return true;
        }

        if (PROTO_SHADOWSOCKS.equals(protocol)) {
            return !TextUtils.isEmpty(uuid) && VALID_SS_METHODS.contains(ssMethod);
        }

        // Default: VLESS
        if (!PROTO_VLESS.equals(protocol)) {
            return false;
        }
        if (!UUID_PATTERN.matcher(uuid).matches()) {
            return false;
        }
        if ("reality".equalsIgnoreCase(security)) {
            if (TextUtils.isEmpty(pbk) || pbk.length() < 20 || allSameChar(pbk)) {
                return false;
            }
            if (isMalformedSni(sni)) {
                return false;
            }
        }
        if (!("tcp".equals(transport) || "ws".equals(transport) || "grpc".equals(transport)
                || "httpupgrade".equals(transport) || "http".equals(transport))) {
            return false;
        }
        return true;
    }

    public static VoipVlessServer parse(String uriStr) {
        if (TextUtils.isEmpty(uriStr)) {
            return null;
        }
        String trimmed = uriStr.trim();
        if (hasCensoredExitRemark(trimmed)) {
            return null;
        }
        if (trimmed.startsWith("vless://")) {
            return parseVless(trimmed);
        }
        if (trimmed.startsWith("hysteria2://") || trimmed.startsWith("hy2://")) {
            return parseHysteria2(trimmed);
        }
        if (trimmed.startsWith("ss://")) {
            return parseShadowsocks(trimmed);
        }
        return null;
    }

    private static String[] splitHostAndPort(String hostAndPort) {
        if (TextUtils.isEmpty(hostAndPort)) {
            return null;
        }
        if (hostAndPort.endsWith("/")) {
            hostAndPort = hostAndPort.substring(0, hostAndPort.length() - 1);
        }
        if (hostAndPort.startsWith("[")) {
            int closeBracket = hostAndPort.indexOf(']');
            if (closeBracket <= 1 || closeBracket + 2 > hostAndPort.length() || hostAndPort.charAt(closeBracket + 1) != ':') {
                return null;
            }
            String portPart = hostAndPort.substring(closeBracket + 2);
            int dashIdx = portPart.indexOf('-');
            if (dashIdx > 0) {
                portPart = portPart.substring(0, dashIdx);
            }
            return new String[]{hostAndPort.substring(1, closeBracket), portPart};
        } else {
            int colonIdx = hostAndPort.lastIndexOf(':');
            if (colonIdx <= 0) {
                return null;
            }
            String portPart = hostAndPort.substring(colonIdx + 1);
            int dashIdx = portPart.indexOf('-');
            if (dashIdx > 0) {
                portPart = portPart.substring(0, dashIdx);
            }
            return new String[]{hostAndPort.substring(0, colonIdx), portPart};
        }
    }

    private static VoipVlessServer parseVless(String uriStr) {
        try {
            String withoutPrefix = uriStr.substring("vless://".length()).trim();
            String remark = "";
            int hashIdx = withoutPrefix.indexOf('#');
            if (hashIdx >= 0) {
                if (hashIdx + 1 < withoutPrefix.length()) {
                    try {
                        remark = URLDecoder.decode(withoutPrefix.substring(hashIdx + 1), StandardCharsets.UTF_8.name()).trim();
                    } catch (Throwable ignore) {
                        remark = withoutPrefix.substring(hashIdx + 1).trim();
                    }
                }
                withoutPrefix = withoutPrefix.substring(0, hashIdx);
            }

            int atIdx = withoutPrefix.indexOf('@');
            if (atIdx <= 0) {
                return null;
            }
            String uuid = withoutPrefix.substring(0, atIdx).trim();
            String hostAndRest = withoutPrefix.substring(atIdx + 1);

            int qIdx = hostAndRest.indexOf('?');
            String hostAndPort = qIdx >= 0 ? hostAndRest.substring(0, qIdx) : hostAndRest;
            String query = qIdx >= 0 ? hostAndRest.substring(qIdx + 1) : "";

            String[] hp = splitHostAndPort(hostAndPort);
            if (hp == null) {
                return null;
            }
            String host = hp[0];
            int port = Integer.parseInt(hp[1]);

            String security = "reality";
            String sni = "";
            String pbk = "";
            String sid = "";
            String flow = "";
            String transport = "tcp";
            String path = "";
            String fp = "chrome";
            String hostHeader = "";
            String serviceName = "";
            boolean allowInsecure = false;

            if (!TextUtils.isEmpty(query)) {
                for (String p : query.split("&")) {
                    int eqIdx = p.indexOf('=');
                    if (eqIdx > 0) {
                        String key = p.substring(0, eqIdx).trim().toLowerCase(Locale.US);
                        String val = URLDecoder.decode(p.substring(eqIdx + 1), StandardCharsets.UTF_8.name());
                        switch (key) {
                            case "security":
                                security = val;
                                break;
                            case "sni":
                                sni = val;
                                break;
                            case "pbk":
                                pbk = val;
                                break;
                            case "sid":
                                sid = val;
                                break;
                            case "flow":
                                flow = val;
                                break;
                            case "type":
                                transport = normalizeTransport(val);
                                break;
                            case "path":
                            case "spx":
                                if ("path".equals(key) || TextUtils.isEmpty(path)) {
                                    path = val;
                                }
                                break;
                            case "fp":
                                fp = val;
                                break;
                            case "host":
                                hostHeader = val;
                                break;
                            case "servicename":
                                serviceName = val;
                                break;
                            case "allowinsecure":
                            case "insecure":
                                allowInsecure = "1".equals(val) || "true".equalsIgnoreCase(val);
                                break;
                        }
                    }
                }
            }

            String cleanHost = normalizeHost(host);
            String id = "vl:" + cleanHost + ":" + port + ":" + uuid;
            VoipVlessServer server = new VoipVlessServer(
                    id, PROTO_VLESS, uuid, cleanHost, port, security, sni, pbk, sid, flow,
                    transport, path, fp, hostHeader, serviceName, "", allowInsecure, "", "", "", remark
            );
            return server.isValid() ? server : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static VoipVlessServer parseHysteria2(String uriStr) {
        try {
            int prefixLen = uriStr.startsWith("hysteria2://") ? "hysteria2://".length() : "hy2://".length();
            String withoutPrefix = uriStr.substring(prefixLen).trim();
            String remark = "";
            int hashIdx = withoutPrefix.indexOf('#');
            if (hashIdx >= 0) {
                if (hashIdx + 1 < withoutPrefix.length()) {
                    try {
                        remark = URLDecoder.decode(withoutPrefix.substring(hashIdx + 1), StandardCharsets.UTF_8.name()).trim();
                    } catch (Throwable ignore) {
                        remark = withoutPrefix.substring(hashIdx + 1).trim();
                    }
                }
                withoutPrefix = withoutPrefix.substring(0, hashIdx);
            }

            int atIdx = withoutPrefix.indexOf('@');
            if (atIdx <= 0) {
                return null;
            }
            String password = URLDecoder.decode(withoutPrefix.substring(0, atIdx).trim(), StandardCharsets.UTF_8.name());
            String hostAndRest = withoutPrefix.substring(atIdx + 1);

            int qIdx = hostAndRest.indexOf('?');
            String hostAndPort = qIdx >= 0 ? hostAndRest.substring(0, qIdx) : hostAndRest;
            String query = qIdx >= 0 ? hostAndRest.substring(qIdx + 1) : "";

            String[] hp = splitHostAndPort(hostAndPort);
            if (hp == null) {
                return null;
            }
            String host = normalizeHost(hp[0]);
            int port = Integer.parseInt(hp[1]);

            String sni = "";
            boolean insecure = false;
            String obfs = "";
            String obfsPassword = "";

            if (!TextUtils.isEmpty(query)) {
                for (String p : query.split("&")) {
                    int eqIdx = p.indexOf('=');
                    if (eqIdx > 0) {
                        String key = p.substring(0, eqIdx).trim().toLowerCase(Locale.US);
                        String val = URLDecoder.decode(p.substring(eqIdx + 1), StandardCharsets.UTF_8.name());
                        switch (key) {
                            case "sni":
                            case "peer":
                                if (TextUtils.isEmpty(sni)) {
                                    sni = val;
                                }
                                break;
                            case "insecure":
                            case "allowinsecure":
                                insecure = "1".equals(val) || "true".equalsIgnoreCase(val);
                                break;
                            case "obfs":
                                obfs = val;
                                break;
                            case "obfs-password":
                                obfsPassword = val;
                                break;
                        }
                    }
                }
            }

            String id = "hy2:" + host + ":" + port + ":" + password;
            VoipVlessServer server = new VoipVlessServer(
                    id, PROTO_HYSTERIA2, password, host, port, "tls", sni, "", "", "",
                    "udp", "", "chrome", "", "", "", insecure, obfs, obfsPassword, "", remark
            );
            return server.isValid() ? server : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String decodeBase64Flexible(String raw) {
        String padded = raw.trim().replace('-', '+').replace('_', '/');
        int mod = padded.length() % 4;
        if (mod > 0) {
            padded += "====".substring(mod);
        }
        byte[] decoded = Base64.decode(padded, Base64.DEFAULT);
        return new String(decoded, StandardCharsets.UTF_8);
    }

    private static VoipVlessServer parseShadowsocks(String uriStr) {
        try {
            String withoutPrefix = uriStr.substring("ss://".length()).trim();
            String remark = "";
            int hashIdx = withoutPrefix.indexOf('#');
            if (hashIdx >= 0) {
                if (hashIdx + 1 < withoutPrefix.length()) {
                    try {
                        remark = URLDecoder.decode(withoutPrefix.substring(hashIdx + 1), StandardCharsets.UTF_8.name()).trim();
                    } catch (Throwable ignore) {
                        remark = withoutPrefix.substring(hashIdx + 1).trim();
                    }
                }
                withoutPrefix = withoutPrefix.substring(0, hashIdx);
            }
            int qIdx = withoutPrefix.indexOf('?');
            if (qIdx >= 0) {
                // Skip plugin-dependent SS nodes (v2ray-plugin/obfs-local) that require external binaries
                String query = withoutPrefix.substring(qIdx + 1);
                if (query.toLowerCase(Locale.US).contains("plugin=")) {
                    return null;
                }
                withoutPrefix = withoutPrefix.substring(0, qIdx);
            }

            String userInfo;
            String hostAndPort;
            int atIdx = withoutPrefix.lastIndexOf('@');
            if (atIdx > 0) {
                String rawUser = URLDecoder.decode(withoutPrefix.substring(0, atIdx), StandardCharsets.UTF_8.name());
                userInfo = rawUser.contains(":") ? rawUser : decodeBase64Flexible(rawUser);
                hostAndPort = withoutPrefix.substring(atIdx + 1);
            } else {
                String decoded = decodeBase64Flexible(withoutPrefix);
                int decAt = decoded.lastIndexOf('@');
                if (decAt <= 0) {
                    return null;
                }
                userInfo = decoded.substring(0, decAt);
                hostAndPort = decoded.substring(decAt + 1);
            }

            int colonMethod = userInfo.indexOf(':');
            if (colonMethod <= 0) {
                return null;
            }
            String method = userInfo.substring(0, colonMethod).trim().toLowerCase(Locale.US);
            String password = userInfo.substring(colonMethod + 1).trim();

            String[] hp = splitHostAndPort(hostAndPort);
            if (hp == null) {
                return null;
            }
            String host = normalizeHost(hp[0]);
            int port = Integer.parseInt(hp[1]);

            String id = "ss:" + host + ":" + port + ":" + method;
            VoipVlessServer server = new VoipVlessServer(
                    id, PROTO_SHADOWSOCKS, password, host, port, "none", "", "", "", "",
                    "tcp", "", "chrome", "", "", method, false, "", "", "", remark
            );
            return server.isValid() ? server : null;
        } catch (Throwable t) {
            return null;
        }
    }

    public JSONObject toJsonObject() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("id", id);
            obj.put("protocol", protocol);
            obj.put("uuid", uuid);
            obj.put("host", host);
            obj.put("port", port);
            obj.put("security", security);
            obj.put("sni", sni);
            obj.put("pbk", pbk);
            obj.put("sid", sid);
            obj.put("flow", flow);
            obj.put("transport", transport);
            obj.put("path", path);
            obj.put("fp", fp);
            obj.put("hostHeader", hostHeader);
            obj.put("serviceName", serviceName);
            obj.put("ssMethod", ssMethod);
            obj.put("allowInsecure", allowInsecure);
            obj.put("obfsType", obfsType);
            obj.put("obfsPassword", obfsPassword);
            obj.put("name", name);
            obj.put("remark", remark);
            obj.put("isWhiteList", isWhiteList);
            obj.put("isRussianNode", isRussianNode);
            obj.put("pingMs", pingMs);
            obj.put("udpState", udpState);
            obj.put("packetEncoding", preferredPacketEncoding);
            obj.put("e2eFailed", e2eFailed);
        } catch (Throwable ignore) {
        }
        return obj;
    }

    public static VoipVlessServer fromJsonObject(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        VoipVlessServer s = new VoipVlessServer(
                obj.optString("id"),
                obj.optString("protocol", PROTO_VLESS),
                obj.optString("uuid"),
                obj.optString("host"),
                obj.optInt("port", 443),
                obj.optString("security", "reality"),
                obj.optString("sni"),
                obj.optString("pbk"),
                obj.optString("sid"),
                obj.optString("flow"),
                obj.optString("transport", "tcp"),
                obj.optString("path"),
                obj.optString("fp", "chrome"),
                obj.optString("hostHeader"),
                obj.optString("serviceName"),
                obj.optString("ssMethod"),
                obj.optBoolean("allowInsecure", false),
                obj.optString("obfsType"),
                obj.optString("obfsPassword"),
                obj.optString("name"),
                obj.optString("remark")
        );
        if (!s.isValid()) {
            return null;
        }
        s.pingMs = obj.optLong("pingMs", -1);
        s.udpState = obj.optInt("udpState", 0);
        String enc = obj.optString("packetEncoding", "xudp");
        s.preferredPacketEncoding = ("packetaddr".equals(enc) || "none".equals(enc)) ? enc : "xudp";
        s.e2eFailed = obj.optBoolean("e2eFailed", false);
        return s;
    }
}
