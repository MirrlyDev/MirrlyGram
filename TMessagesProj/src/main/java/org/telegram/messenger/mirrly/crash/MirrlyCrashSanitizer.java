package org.telegram.messenger.mirrly.crash;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Unconditionally redacts sensitive identifiers, tokens, secrets, PII, non-loopback IPs,
 * and private user paths before crash data is written to disk or exported externally.
 */
public final class MirrlyCrashSanitizer {

    private static final Pattern BOT_TOKEN_PATTERN =
            Pattern.compile("\\b\\d{6,12}:[A-Za-z0-9_-]{20,}\\b");

    private static final Pattern BEARER_PATTERN =
            Pattern.compile("(?i)(authorization\\s*[:=]\\s*bearer\\s+|bearer\\s+)[A-Za-z0-9._~+/=-]{8,}");

    private static final Pattern SENSITIVE_KV_PATTERN =
            Pattern.compile("(?i)\\b(token|secret|auth_key|auth|password|passwd|access_hash|session_id|api_hash|private_key)\\s*([=:])\\s*([^\\s&'\",;)}\\]]+)");

    private static final Pattern HEX_SECRET_PATTERN =
            Pattern.compile("(?i)\\b(?:ee|dd)?[0-9a-f]{32,}\\b");

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b");

    private static final Pattern PHONE_PATTERN =
            Pattern.compile("(?<!\\w)\\+\\d{1,3}[\\s.-]?(?:\\(?\\d{2,4}\\)?[\\s.-]?){2,4}\\d{2,4}(?!\\w)");

    private static final Pattern IPV4_PATTERN =
            Pattern.compile("(?<!\\d)(?:(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(?!\\d)");

    private static final Pattern STORAGE_EMULATED_PATTERN =
            Pattern.compile("/storage/emulated/\\d+/");

    private static final Pattern DATA_USER_PATTERN =
            Pattern.compile("/data/user/\\d+/");

    private static final Pattern WORKERS_DEV_PATTERN =
            Pattern.compile("(?i)\\b[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.workers\\.dev\\b");

    private static final String TRUNCATED_SUFFIX = "\n... [truncated]";

    private MirrlyCrashSanitizer() {
    }

    @NonNull
    public static String sanitizeLine(@Nullable String text, int maxLen) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String singleLine = text.replace('\r', ' ').replace('\n', ' ').trim();
        String redacted = redactSecretsAndPii(singleLine);
        if (maxLen > 0 && redacted.length() > maxLen) {
            return redacted.substring(0, maxLen) + "...";
        }
        return redacted;
    }

    @NonNull
    public static String sanitizeMultiline(@Nullable String text, int maxLen) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n').trim();
        String redacted = redactSecretsAndPii(normalized);
        if (maxLen > 0 && redacted.length() > maxLen) {
            int cut = Math.max(0, maxLen - TRUNCATED_SUFFIX.length());
            return redacted.substring(0, cut) + TRUNCATED_SUFFIX;
        }
        return redacted;
    }

    @NonNull
    public static String redactSecretsAndPii(@Nullable String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        String result = input;
        result = BOT_TOKEN_PATTERN.matcher(result).replaceAll("[REDACTED_BOT_TOKEN]");
        result = BEARER_PATTERN.matcher(result).replaceAll("$1[REDACTED]");
        result = SENSITIVE_KV_PATTERN.matcher(result).replaceAll("$1$2[REDACTED]");
        result = HEX_SECRET_PATTERN.matcher(result).replaceAll("[REDACTED_HEX]");
        result = EMAIL_PATTERN.matcher(result).replaceAll("[REDACTED_EMAIL]");
        result = PHONE_PATTERN.matcher(result).replaceAll("[REDACTED_PHONE]");
        result = redactNonLoopbackIpv4(result);
        result = STORAGE_EMULATED_PATTERN.matcher(result).replaceAll("/storage/emulated/[USER]/");
        result = DATA_USER_PATTERN.matcher(result).replaceAll("/data/user/[USER]/");
        result = WORKERS_DEV_PATTERN.matcher(result).replaceAll("[REDACTED].workers.dev");
        return result;
    }

    @NonNull
    private static String redactNonLoopbackIpv4(@NonNull String input) {
        Matcher matcher = IPV4_PATTERN.matcher(input);
        StringBuffer sb = null;
        while (matcher.find()) {
            String ip = matcher.group();
            if ("127.0.0.1".equals(ip) || "0.0.0.0".equals(ip)) {
                continue;
            }
            if (sb == null) {
                sb = new StringBuffer(input.length() + 16);
            }
            matcher.appendReplacement(sb, "[REDACTED_IP]");
        }
        if (sb == null) {
            return input;
        }
        matcher.appendTail(sb);
        return sb.toString();
    }
}
