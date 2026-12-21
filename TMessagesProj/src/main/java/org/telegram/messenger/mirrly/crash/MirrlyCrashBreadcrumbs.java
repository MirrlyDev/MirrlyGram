package org.telegram.messenger.mirrly.crash;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Lightweight, thread-safe in-memory ring buffer capturing the latest sanitized error
 * breadcrumbs with zero disk I/O until a crash actually occurs.
 */
public final class MirrlyCrashBreadcrumbs {

    public static final int MAX_ENTRIES = 40;
    public static final int MAX_ENTRY_CHARS = 240;

    private static final Object LOCK = new Object();
    private static final String[] RING = new String[MAX_ENTRIES];
    private static int writeIndex = 0;
    private static int count = 0;

    private static final ThreadLocal<SimpleDateFormat> TIME_FORMAT = ThreadLocal.withInitial(() -> {
        SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt;
    });

    private MirrlyCrashBreadcrumbs() {
    }

    public static void record(@NonNull String level, @Nullable String message) {
        try {
            if (message == null || message.isEmpty()) {
                return;
            }
            String safeLevel = level.isEmpty() ? "E" : level;
            String safeMessage = MirrlyCrashSanitizer.sanitizeLine(message, MAX_ENTRY_CHARS);
            if (safeMessage.isEmpty()) {
                return;
            }
            SimpleDateFormat fmt = TIME_FORMAT.get();
            String ts = fmt != null ? fmt.format(new Date()) : "";
            String entry = ts + " [" + safeLevel + "] " + safeMessage;
            synchronized (LOCK) {
                RING[writeIndex] = entry;
                writeIndex = (writeIndex + 1) % MAX_ENTRIES;
                if (count < MAX_ENTRIES) {
                    count++;
                }
            }
        } catch (Throwable ignore) {
        }
    }

    public static void recordThrowable(@NonNull String level, @Nullable String prefix, @Nullable Throwable throwable) {
        try {
            if (throwable == null) {
                if (prefix != null && !prefix.isEmpty()) {
                    record(level, prefix);
                }
                return;
            }
            StringBuilder sb = new StringBuilder(128);
            if (prefix != null && !prefix.isEmpty()) {
                sb.append(prefix).append(": ");
            }
            sb.append(throwable.getClass().getSimpleName());
            String msg = throwable.getMessage();
            if (msg != null && !msg.isEmpty()) {
                sb.append(": ").append(msg);
            }
            record(level, sb.toString());
        } catch (Throwable ignore) {
        }
    }

    @NonNull
    public static List<String> snapshot() {
        synchronized (LOCK) {
            List<String> result = new ArrayList<>(count);
            int start = (writeIndex - count + MAX_ENTRIES) % MAX_ENTRIES;
            for (int i = 0; i < count; i++) {
                String entry = RING[(start + i) % MAX_ENTRIES];
                if (entry != null) {
                    result.add(entry);
                }
            }
            return result;
        }
    }

    public static void clear() {
        synchronized (LOCK) {
            for (int i = 0; i < MAX_ENTRIES; i++) {
                RING[i] = null;
            }
            writeIndex = 0;
            count = 0;
        }
    }
}
