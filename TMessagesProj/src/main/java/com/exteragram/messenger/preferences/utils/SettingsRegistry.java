package com.exteragram.messenger.preferences.utils;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;

public class SettingsRegistry {
    public static final String deeplinkPrefix = "exteraSettings";
    public static final String deeplinkPluginIdQueryKey = "p";
    public static final String deeplinkSettingQueryKey = "s";
    public static final String SHRUG_MAN = "🤷‍♂️";

    private static volatile SettingsRegistry instance;

    public static SettingsRegistry getInstance() {
        if (instance == null) {
            synchronized (SettingsRegistry.class) {
                if (instance == null) {
                    instance = new SettingsRegistry();
                }
            }
        }
        return instance;
    }

    public static boolean markAsNewFeature(String alias) {
        return false;
    }

    public String getFirstSettingLink(Class<?> clazz, org.telegram.ui.Components.UItem item) {
        return null;
    }

    public void onSettingNotFound(BaseFragment fragment) {
        if (fragment != null) {
            BulletinFactory.of(fragment).createEmojiBulletin(SHRUG_MAN, LocaleController.getString(R.string.NoSuchSetting)).show();
        }
    }
}
