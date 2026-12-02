package org.telegram.messenger.mirrly;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.collection.LruCache;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Map;

/**
 * Offline Registration Date Engine for MirrlyGram.
 * Determines approximate or exact account/channel creation date using
 * peer settings, cached server hints, first profile photo timestamp,
 * and Telegram ID linear interpolation from local binary dataset (registration_dates.bin).
 */
public class MirrlyRegDateController {

    public enum Flag {
        EXACT,
        APPROXIMATE,
        BEFORE,
        AFTER
    }

    public static class RegDateResult {
        public final long timestamp; // Unix epoch timestamp in seconds
        public final Flag flag;

        public RegDateResult(long timestamp, Flag flag) {
            this.timestamp = timestamp;
            this.flag = flag;
        }
    }

    public interface RegDateCallback {
        void onResult(@Nullable RegDateResult result);
    }

    private static final String CHARACTERS = "\u200A\u200B\u200C\u200F\u202F\u206A\u206B\u206C\u206D\u206E\u206F";
    private static final String PREFIX = "\u2001\u2002";
    private static final char DELIMITER = '\u2000';

    private static final Object lock = new Object();
    private static volatile long[] ids = null;
    private static volatile long[] dates = null;

    private static final MirrlyRegDateController[] instances = new MirrlyRegDateController[UserConfig.MAX_ACCOUNT_COUNT];
    private final int currentAccount;
    private final LruCache<Long, RegDateResult> cache = new LruCache<>(256);

    public static MirrlyRegDateController getInstance(int account) {
        if (account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT) {
            account = UserConfig.selectedAccount;
        }
        synchronized (lock) {
            MirrlyRegDateController instance = instances[account];
            if (instance == null) {
                instance = new MirrlyRegDateController(account);
                instances[account] = instance;
            }
            return instance;
        }
    }

    private MirrlyRegDateController(int currentAccount) {
        this.currentAccount = currentAccount;
    }

    private static SharedPreferences getRegistrationMonthsPrefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("registration_months", Context.MODE_PRIVATE);
    }

    public static void saveRegistrationMonth(long userId, @Nullable String month) {
        if (TextUtils.isEmpty(month)) {
            return;
        }
        try {
            SharedPreferences prefs = getRegistrationMonthsPrefs();
            String existing = prefs.getString(String.valueOf(userId), null);
            if (!month.equals(existing)) {
                prefs.edit().putString(String.valueOf(userId), month).apply();
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    public static long parseRegistrationMonth(@Nullable String monthStr) {
        if (TextUtils.isEmpty(monthStr)) {
            return 0;
        }
        try {
            String[] parts = monthStr.split("\\.");
            if (parts.length != 2) {
                return 0;
            }
            int month = Integer.parseInt(parts[0]);
            int year = Integer.parseInt(parts[1]);
            Calendar cal = Calendar.getInstance();
            cal.set(year, month - 1, 1, 0, 0, 0);
            cal.set(Calendar.MILLISECOND, 0);
            return cal.getTimeInMillis() / 1000L;
        } catch (Exception e) {
            return 0;
        }
    }

    @Nullable
    private RegDateResult getTelegramRegistrationMonth(long userId) {
        String month = null;
        try {
            TLRPC.PeerSettings settings = MessagesController.getInstance(currentAccount).getPeerSettings(userId);
            if (settings != null) {
                month = settings.registration_month;
            }
        } catch (Exception ignored) {
        }
        if (TextUtils.isEmpty(month)) {
            month = getRegistrationMonthsPrefs().getString(String.valueOf(userId), null);
        }
        long ts = parseRegistrationMonth(month);
        if (ts > 0) {
            return new RegDateResult(ts, Flag.EXACT);
        }
        return null;
    }

    public void fetchRegistrationDate(long userId, @NonNull RegDateCallback callback) {
        if (userId == 0) {
            callback.onResult(null);
            return;
        }
        RegDateResult exact = getTelegramRegistrationMonth(userId);
        if (exact != null) {
            callback.onResult(exact);
            return;
        }
        RegDateResult cached = cache.get(userId);
        if (cached != null) {
            callback.onResult(limitByProfilePhotos(userId, cached));
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            RegDateResult cachedBg = cache.get(userId);
            RegDateResult baseResult = cachedBg != null ? cachedBg : LocalRegDates.estimate(userId);
            AndroidUtilities.runOnUIThread(() -> {
                RegDateResult finalResult = limitByProfilePhotos(userId, baseResult);
                if (finalResult != null && cachedBg == null) {
                    cache.put(userId, finalResult);
                }
                callback.onResult(finalResult);
            });
        });
    }

    @Nullable
    public RegDateResult getCachedRegistrationDate(long userId) {
        if (userId == 0) {
            return null;
        }
        RegDateResult exact = getTelegramRegistrationMonth(userId);
        if (exact != null) {
            return exact;
        }
        return cache.get(userId);
    }

    private RegDateResult limitByProfilePhotos(long userId, @Nullable RegDateResult result) {
        if (result == null || result.flag == Flag.EXACT) {
            return result;
        }
        long photoDate = Long.MAX_VALUE;
        try {
            MessagesController mc = MessagesController.getInstance(currentAccount);
            TLRPC.UserFull userFull = mc.getUserFull(userId);
            if (userFull != null && userFull.profile_photo != null && userFull.profile_photo.date > 0) {
                photoDate = (long) userFull.profile_photo.date;
            }
            MessagesController.DialogPhotos dialogPhotos = mc.getDialogPhotos(userId);
            if (dialogPhotos != null && dialogPhotos.photos != null) {
                for (TLRPC.Photo photo : dialogPhotos.photos) {
                    if (photo != null && photo.date > 0) {
                        photoDate = Math.min(photoDate, (long) photo.date);
                    }
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        if (photoDate < result.timestamp && photoDate != Long.MAX_VALUE) {
            return new RegDateResult(photoDate, Flag.BEFORE);
        }
        return result;
    }

    @NonNull
    public String formatRegistrationDateShort(@NonNull RegDateResult result) {
        String formatted = LocaleController.formatYearMont(result.timestamp, true);
        switch (result.flag) {
            case EXACT:
                return LocaleController.formatString("MirrlyRegistrationDateExact", R.string.MirrlyRegistrationDateExact, formatted);
            case BEFORE:
                return LocaleController.formatString("MirrlyRegistrationDateBefore", R.string.MirrlyRegistrationDateBefore, formatted);
            case AFTER:
                return LocaleController.formatString("MirrlyRegistrationDateAfter", R.string.MirrlyRegistrationDateAfter, formatted);
            case APPROXIMATE:
            default:
                return LocaleController.formatString("MirrlyRegistrationDateApprox", R.string.MirrlyRegistrationDateApprox, formatted);
        }
    }

    @NonNull
    public String formatRegistrationDateFull(long userId, @NonNull RegDateResult result) {
        String formatted = LocaleController.formatYearMont(result.timestamp, true);
        long selfId = UserConfig.getInstance(currentAccount).getClientUserId();
        if (userId == selfId) {
            switch (result.flag) {
                case EXACT:
                    return LocaleController.formatString("MirrlyRegistrationDateSelfExact", R.string.MirrlyRegistrationDateSelfExact, formatted);
                case BEFORE:
                    return LocaleController.formatString("MirrlyRegistrationDateSelfBefore", R.string.MirrlyRegistrationDateSelfBefore, formatted);
                case AFTER:
                    return LocaleController.formatString("MirrlyRegistrationDateSelfAfter", R.string.MirrlyRegistrationDateSelfAfter, formatted);
                case APPROXIMATE:
                default:
                    return LocaleController.formatString("MirrlyRegistrationDateSelfApprox", R.string.MirrlyRegistrationDateSelfApprox, formatted);
            }
        } else {
            TLRPC.User user = MessagesController.getInstance(currentAccount).getUser(userId);
            String name = user != null ? ContactsController.formatName(user.first_name, user.last_name) : "";
            switch (result.flag) {
                case EXACT:
                    return LocaleController.formatString("MirrlyRegistrationDateUserExact", R.string.MirrlyRegistrationDateUserExact, name, formatted);
                case BEFORE:
                    return LocaleController.formatString("MirrlyRegistrationDateUserBefore", R.string.MirrlyRegistrationDateUserBefore, name, formatted);
                case AFTER:
                    return LocaleController.formatString("MirrlyRegistrationDateUserAfter", R.string.MirrlyRegistrationDateUserAfter, name, formatted);
                case APPROXIMATE:
                default:
                    return LocaleController.formatString("MirrlyRegistrationDateUserApprox", R.string.MirrlyRegistrationDateUserApprox, name, formatted);
            }
        }
    }

    private static class LocalRegDates {

        private static void load() {
            if (ids != null) {
                return;
            }
            synchronized (lock) {
                if (ids != null) {
                    return;
                }
                try (InputStream is = ApplicationLoader.applicationContext.getAssets().open("mirrly/registration_dates.bin");
                     java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream()) {
                    byte[] buf = new byte[8192];
                    int r;
                    while ((r = is.read(buf)) != -1) {
                        baos.write(buf, 0, r);
                    }
                    String json = decode(baos.toByteArray());
                    if (json != null) {
                        JsonObject obj = new Gson().fromJson(json, JsonObject.class);
                        List<Map.Entry<String, JsonElement>> entries = new ArrayList<>(obj.entrySet());
                        entries.sort((a, b) -> Long.compare(Long.parseLong(a.getKey()), Long.parseLong(b.getKey())));
                        long[] parsedIds = new long[entries.size()];
                        long[] parsedDates = new long[entries.size()];
                        for (int i = 0; i < entries.size(); i++) {
                            parsedIds[i] = Long.parseLong(entries.get(i).getKey());
                            parsedDates[i] = entries.get(i).getValue().getAsLong();
                        }
                        dates = parsedDates;
                        ids = parsedIds;
                    } else {
                        dates = new long[0];
                        ids = new long[0];
                    }
                } catch (Exception e) {
                    FileLog.e(e);
                    dates = new long[0];
                    ids = new long[0];
                }
            }
        }

        private static String decode(byte[] rawBytes) {
            try {
                String source = new String(rawBytes, StandardCharsets.UTF_8);
                if (source.startsWith(PREFIX)) {
                    source = source.substring(PREFIX.length());
                }
                String[] tokens = source.split(String.valueOf(DELIMITER));
                byte[] plain = new byte[tokens.length];
                int charLen = CHARACTERS.length();
                for (int i = 0; i < tokens.length; i++) {
                    String token = tokens[i];
                    int num = 0;
                    int tokenLen = token.length();
                    for (int j = 0; j < tokenLen; j++) {
                        int idx = tokenLen - j - 1;
                        char c = token.charAt(idx);
                        int cIdx = CHARACTERS.indexOf(c);
                        if (cIdx >= 0) {
                            num += cIdx * (int) Math.pow(charLen, j);
                        }
                    }
                    plain[i] = (byte) num;
                }
                return new String(plain, StandardCharsets.UTF_8);
            } catch (Exception e) {
                FileLog.e(e);
                return null;
            }
        }

        @Nullable
        public static RegDateResult estimate(long userId) {
            load();
            long[] localIds = ids;
            long[] localDates = dates;
            if (localIds == null || localIds.length == 0) {
                return null;
            }
            int index = Arrays.binarySearch(localIds, userId);
            if (index >= 0) {
                return new RegDateResult(localDates[index], Flag.EXACT);
            }
            if (userId < localIds[0]) {
                return new RegDateResult(localDates[0], Flag.BEFORE);
            }
            if (userId > localIds[localIds.length - 1]) {
                return new RegDateResult(localDates[localDates.length - 1], Flag.AFTER);
            }
            int to = -index - 1;
            int from = to - 1;
            double ratio = (double) (userId - localIds[from]) / (double) (localIds[to] - localIds[from]);
            long interpolated = (long) (localDates[from] + (localDates[to] - localDates[from]) * ratio);
            return new RegDateResult(interpolated, Flag.APPROXIMATE);
        }
    }
}
