/*
 * This is the source code of exteraGram for Android, adapted for MirrlyGram V2.
 * Copyright @exteraGram, 2022-2026.
 */

package com.exteragram.messenger.security;

import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;

import java.util.Date;

public final class SensitiveRequestSwitch {

    public static final int STATE_ENFORCED = 0;
    public static final int STATE_PENDING = 1;
    public static final int STATE_DISABLED = 2;

    private static final String PREF_NAME = "sensitive_requests";
    private static final String KEY_DISABLE_AT = "disable_at";

    private SensitiveRequestSwitch() {
    }

    private static SharedPreferences preferences() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public static void init(Context context) {
    }

    public static int getState() {
        long disableAt = getDisableAt();
        if (disableAt == 0) {
            return STATE_ENFORCED;
        }
        return System.currentTimeMillis() >= disableAt ? STATE_DISABLED : STATE_PENDING;
    }

    public static long getDisableAt() {
        return preferences().getLong(KEY_DISABLE_AT, 0);
    }

    public static String formatDisableAt() {
        Date date = new Date(getDisableAt());
        return LocaleController.formatString(R.string.formatDateAtTime, LocaleController.getInstance().getFormatterDayMonth().format(date), LocaleController.getInstance().getFormatterDay().format(date));
    }

    public static void enforce() {
        preferences().edit().remove(KEY_DISABLE_AT).apply();
    }

    public static void requestDisable(BaseFragment fragment, Runnable onChanged) {
        Activity activity = fragment != null ? fragment.getParentActivity() : null;
        if (activity == null || getState() != STATE_ENFORCED) {
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(activity, fragment.getResourceProvider())
                .setTitle(getString(R.string.SensitiveRequestsDisableTitle))
                .setMessage(getString(R.string.SensitiveRequestsDisableText))
                .setPositiveButton(getString(R.string.SensitiveRequestsDisableAction), (d, which) -> {
                    long disableAt = System.currentTimeMillis() + 6 * 3600 * 1000;
                    preferences().edit().putLong(KEY_DISABLE_AT, disableAt).apply();
                    if (onChanged != null) {
                        onChanged.run();
                    }
                })
                .setNegativeButton(getString(R.string.Cancel), null)
                .create();
        fragment.showDialog(dialog);
        dialog.redPositive();
    }

    public static boolean onActivityResult(int requestCode, int resultCode) {
        return false;
    }
}
