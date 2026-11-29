package com.exteragram.messenger.translator;

import android.text.TextUtils;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.Components.TranslateAlert2;

public class TranslatorUtils {

    public interface TranslateCallback {
        void onSuccess(String translatedText);
        void onFailed();
    }

    public static boolean isRestrictedLanguage(String language) {
        try {
            LocaleController.LocaleInfo info = LocaleController.getInstance().getCurrentLocaleInfo();
            return info != null && TextUtils.equals(info.pluralLangCode, language);
        } catch (Exception e) {
            return false;
        }
    }

    public static String getResolvedTargetLanguageCode() {
        try {
            String code = TranslateAlert2.getToLanguage();
            if (TextUtils.isEmpty(code)) {
                code = LocaleController.getInstance().getCurrentLocale().getLanguage();
            }
            return code != null ? code : "en";
        } catch (Exception e) {
            return "en";
        }
    }

    public static Object getCurrentTranslator() {
        return null;
    }

    public static void translate(CharSequence text, String fromLang, String toLang, TranslateCallback callback) {
        if (text == null || TextUtils.isEmpty(text)) {
            if (callback != null) callback.onSuccess("");
            return;
        }
        if (callback != null) {
            callback.onFailed();
        }
    }
}
