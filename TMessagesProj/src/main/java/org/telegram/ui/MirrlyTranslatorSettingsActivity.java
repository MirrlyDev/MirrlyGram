package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.net.Uri;
import android.os.Build;
import android.text.InputType;
import android.text.TextUtils;
import android.text.method.HideReturnsTransformationMethod;
import android.text.method.PasswordTransformationMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlySttEngine;
import org.telegram.messenger.mirrly.MirrlyTranslatorEngine;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.Bulletin;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.MirrlyTranslateSendSheet;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.util.ArrayList;

/**
 * Settings fragment for MirrlyGram multi-engine translation and free voice/round-video STT.
 */
public class MirrlyTranslatorSettingsActivity extends MirrlyBaseSettingsFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_HERO = 1;

    private static final int ID_CHAT_TRANSLATE = 9;
    private static final int ID_MSG_TRANSLATE_BTN = 10;
    private static final int ID_MSG_TRANSLATE_SCOPE = 11;
    private static final int ID_DEFAULT_SOURCE_LANG = 14;
    private static final int ID_DEFAULT_TARGET_LANG = 12;
    private static final int ID_SHOW_PROVIDER_TOAST = 13;

    private static final int ID_TRANSLATOR_PROVIDER = 20;
    private static final int ID_CUSTOM_URL = 21;
    private static final int ID_DEEPL_KEY = 22;
    private static final int ID_YANDEX_KEY = 23;
    private static final int ID_GEMINI_KEY = 24;
    private static final int ID_TEST_TRANSLATOR = 26;
    private static final int ID_CLEAR_TRANSLATOR_CACHE = 27;

    private static final int ID_FREE_STT_ENABLED = 40;
    private static final int ID_FREE_STT_MODE = 41;
    private static final int ID_FREE_STT_PROVIDER = 42;
    private static final int ID_FREE_STT_LANGUAGE = 43;
    private static final int ID_FREE_STT_OFFLINE = 44;
    private static final int ID_STT_GROQ_KEY = 45;
    private static final int ID_STT_CUSTOM_URL = 46;

    @Nullable
    private MirrlyTranslatorEngine.CancelToken activeTestCancelToken;
    private boolean isTestingTranslator;

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyTranslatorSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        if (activeTestCancelToken != null) {
            activeTestCancelToken.cancel();
            activeTestCancelToken = null;
        }
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyTranslatorSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        super.onFragmentDestroy();
    }

    @Override
    protected CharSequence getScreenTitle() {
        return LocaleController.getString(R.string.MirrlyTranslatorSettingsTitle);
    }

    private CharSequence[] buildHeroSubtitles() {
        String trLabel = MirrlyTranslatorEngine.getProviderShortName(MirrlyConfig.getTranslatorProviderRaw());
        String sttLabel = MirrlyConfig.isFreeSttEnabled()
                ? LocaleController.formatString(
                        R.string.MirrlySttHeroOn,
                        MirrlySttEngine.getProviderShortName(MirrlyConfig.getFreeSttProvider())
                )
                : LocaleController.getString(R.string.MirrlySttHeroOff);
        return new CharSequence[]{
                trLabel + " · " + sttLabel,
                LocaleController.getString(R.string.MirrlyTranslatorHeroPill)
        };
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                        R.raw.msg_translate,
                        true,
                        LocaleController.getString(R.string.MirrlyTranslatorSettingsTitle),
                        buildHeroSubtitles(),
                        null
                )
        ));

        // 1. Chat & Messages
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyTranslatorChatHeader)));
        boolean chatTranslateEnabled = MirrlyConfig.isChatTranslateEnabled();
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_CHAT_TRANSLATE,
                R.drawable.msg_translate,
                LocaleController.getString(R.string.MirrlyTranslatorWholeChatToggle),
                chatTranslateEnabled
        ));
        boolean msgBtnEnabled = MirrlyConfig.isMsgTranslateButtonEnabled();
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_MSG_TRANSLATE_BTN,
                R.drawable.msg_translate,
                LocaleController.getString(R.string.MirrlyTranslatorMsgButtonToggle),
                msgBtnEnabled
        ));
        if (msgBtnEnabled) {
            items.add(MirrlyUiKit.SegmentedCardCell.Factory.of(
                    ID_MSG_TRANSLATE_SCOPE,
                    new MirrlyUiKit.SegmentedSpec(
                            R.drawable.outline_groups_24,
                            LocaleController.getString(R.string.MirrlyTranslatorScopeAllShort),
                            R.drawable.filled_profile_message_24,
                            LocaleController.getString(R.string.MirrlyTranslatorScopeInShort),
                            MirrlyConfig.getMsgTranslateButtonScope() == MirrlyConfig.TRANSLATE_SCOPE_INCOMING ? 1 : 0,
                            idx -> MirrlyConfig.setMsgTranslateButtonScope(
                                    idx == 1 ? MirrlyConfig.TRANSLATE_SCOPE_INCOMING : MirrlyConfig.TRANSLATE_SCOPE_ALL
                            )
                    )
            ));
        }
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_DEFAULT_SOURCE_LANG,
                R.drawable.msg_language,
                LocaleController.getString(R.string.MirrlyTranslatorDefaultSourceLang),
                MirrlyTranslateSendSheet.formatLanguageDisplay(MirrlyConfig.getTranslatorSourceLang(), true)
        ));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_DEFAULT_TARGET_LANG,
                R.drawable.msg_language,
                LocaleController.getString(R.string.MirrlyTranslatorDefaultTargetLang),
                formatDefaultTargetSummary()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_SHOW_PROVIDER_TOAST,
                R.drawable.msg_info,
                LocaleController.getString(R.string.MirrlyTranslatorShowProviderToast),
                MirrlyConfig.isTranslatorShowProviderToast()
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyTranslatorChatHint)));

        // 2. Translation Engines & BYOK Credentials
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyTranslatorEngineHeader)));
        int selectedTranslator = MirrlyConfig.getTranslatorProviderRaw();
        String providerValue = MirrlyTranslatorEngine.getProviderShortName(selectedTranslator);
        if (!MirrlyConfig.isTranslatorProviderConfigured(selectedTranslator)) {
            int badgeRes = selectedTranslator == MirrlyConfig.TRANSLATOR_PROVIDER_LIBRE
                    ? R.string.MirrlyTranslatorNeedsUrl
                    : R.string.MirrlyTranslatorNeedsKey;
            providerValue = LocaleController.getString(badgeRes);
        }
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_TRANSLATOR_PROVIDER,
                R.drawable.outline_ai_translate2,
                LocaleController.getString(R.string.MirrlyTranslatorProviderRow),
                providerValue
        ));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_CUSTOM_URL,
                R.drawable.msg_link2,
                LocaleController.getString(R.string.MirrlyTranslatorCustomUrl),
                formatUrlBadge(MirrlyConfig.getTranslatorCustomUrl())
        ));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_DEEPL_KEY,
                R.drawable.wallet_key,
                LocaleController.getString(R.string.MirrlyTranslatorDeepLKey),
                formatKeyBadge(MirrlyConfig.getTranslatorDeepLApiKey())
        ));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_YANDEX_KEY,
                R.drawable.wallet_key,
                LocaleController.getString(R.string.MirrlyTranslatorYandexKey),
                formatYandexBadge()
        ));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_GEMINI_KEY,
                R.drawable.input_ai,
                LocaleController.getString(R.string.MirrlyTranslatorGeminiKey),
                formatKeyBadge(MirrlyConfig.getGeminiApiKey())
        ));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_TEST_TRANSLATOR,
                R.drawable.msg_retry,
                LocaleController.getString(R.string.MirrlyTranslatorTestAction),
                isTestingTranslator
                        ? LocaleController.getString(R.string.MirrlyTranslatorTesting)
                        : MirrlyTranslatorEngine.getProviderShortName(MirrlyConfig.getTranslatorProvider())
        ));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_CLEAR_TRANSLATOR_CACHE,
                R.drawable.msg_delete,
                LocaleController.getString(R.string.MirrlyTranslatorClearCache),
                String.valueOf(MirrlyTranslatorEngine.getCacheSize())
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyTranslatorEngineHint)));

        // 3. Free Voice & Round Video Transcription (STT)
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlySttHeader)));
        boolean sttEnabled = MirrlyConfig.isFreeSttEnabled();
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_FREE_STT_ENABLED,
                R.drawable.msg_voice_unmuted,
                LocaleController.getString(R.string.MirrlySttEnableToggle),
                sttEnabled
        ));
        if (sttEnabled) {
            items.add(MirrlyUiKit.SegmentedCardCell.Factory.of(
                    ID_FREE_STT_MODE,
                    new MirrlyUiKit.SegmentedSpec(
                            R.drawable.outline_shield_check,
                            LocaleController.getString(R.string.MirrlySttModeAutoShort),
                            R.drawable.msg_speed,
                            LocaleController.getString(R.string.MirrlySttModeAlwaysShort),
                            MirrlyConfig.getFreeSttMode() == MirrlyConfig.STT_MODE_ALWAYS ? 1 : 0,
                            idx -> MirrlyConfig.setFreeSttMode(
                                    idx == 1 ? MirrlyConfig.STT_MODE_ALWAYS : MirrlyConfig.STT_MODE_TRIAL_EXHAUSTED
                            )
                    )
            ));
            int sttProvider = MirrlyConfig.getFreeSttProvider();
            String sttValue = MirrlySttEngine.getProviderShortName(sttProvider);
            if (!MirrlyConfig.isSttProviderConfigured(sttProvider)
                    && sttProvider != MirrlyConfig.STT_PROVIDER_SYSTEM
                    && sttProvider != MirrlyConfig.STT_PROVIDER_AUTO) {
                int badgeRes = sttProvider == MirrlyConfig.STT_PROVIDER_CUSTOM
                        ? R.string.MirrlyTranslatorNeedsUrl
                        : R.string.MirrlyTranslatorNeedsKey;
                sttValue = LocaleController.getString(badgeRes);
            }
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_FREE_STT_PROVIDER,
                    R.drawable.msg_settings,
                    LocaleController.getString(R.string.MirrlySttProviderRow),
                    sttValue
            ));
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_FREE_STT_LANGUAGE,
                    R.drawable.msg_language,
                    LocaleController.getString(R.string.MirrlySttLanguageRow),
                    MirrlyTranslateSendSheet.formatLanguageDisplay(MirrlyConfig.getFreeSttLanguage(), true)
            ));
            if (sttProvider == MirrlyConfig.STT_PROVIDER_AUTO || sttProvider == MirrlyConfig.STT_PROVIDER_SYSTEM) {
                items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                        ID_FREE_STT_OFFLINE,
                        R.drawable.msg_download,
                        LocaleController.getString(R.string.MirrlySttPreferOfflineToggle),
                        MirrlyConfig.isFreeSttPreferOffline()
                ));
            }
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_STT_GROQ_KEY,
                    R.drawable.wallet_key,
                    LocaleController.getString(R.string.MirrlySttGroqKey),
                    formatKeyBadge(MirrlyConfig.getFreeSttGroqApiKey())
            ));
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_STT_CUSTOM_URL,
                    R.drawable.msg_link2,
                    LocaleController.getString(R.string.MirrlySttCustomUrl),
                    formatUrlBadge(MirrlyConfig.getFreeSttCustomUrl())
            ));
        }
        items.add(UItem.asShadow(buildSttFooterText()));
    }

    private String formatDefaultTargetSummary() {
        int mode = MirrlyConfig.getTranslatorTargetMode();
        if (mode == MirrlyConfig.TRANSLATOR_TARGET_MODE_SYSTEM) {
            return LocaleController.formatString(
                    R.string.MirrlyTranslatorTargetSystem,
                    MirrlyTranslateSendSheet.formatLanguageDisplay(MirrlyTranslatorEngine.getSystemTargetLanguageCode(), false)
            );
        }
        if (mode == MirrlyConfig.TRANSLATOR_TARGET_MODE_APP) {
            return LocaleController.formatString(
                    R.string.MirrlyTranslatorTargetApp,
                    MirrlyTranslateSendSheet.formatLanguageDisplay(MirrlyTranslatorEngine.getAppTargetLanguageCode(), false)
            );
        }
        return MirrlyTranslateSendSheet.formatLanguageDisplay(MirrlyTranslatorEngine.getEffectiveDefaultTargetLanguage(), false);
    }

    private void showTargetLanguageModeMenu(@NonNull View anchor) {
        int mode = MirrlyConfig.getTranslatorTargetMode();
        String sysDisplay = MirrlyTranslateSendSheet.formatLanguageDisplay(MirrlyTranslatorEngine.getSystemTargetLanguageCode(), false);
        String appDisplay = MirrlyTranslateSendSheet.formatLanguageDisplay(MirrlyTranslatorEngine.getAppTargetLanguageCode(), false);
        String customCode = MirrlyConfig.getTranslatorTargetLang();
        String customLabel = TextUtils.isEmpty(customCode)
                ? LocaleController.getString(R.string.MirrlyTranslatorTargetCustom)
                : LocaleController.formatString(R.string.MirrlyTranslatorTargetCustomFmt, MirrlyTranslateSendSheet.formatLanguageDisplay(customCode, false));

        ItemOptions options = ItemOptions.makeOptions(this, anchor);
        options.addChecked(
                mode == MirrlyConfig.TRANSLATOR_TARGET_MODE_SYSTEM,
                LocaleController.formatString(R.string.MirrlyTranslatorTargetSystem, sysDisplay),
                () -> {
                    MirrlyConfig.setTranslatorTargetMode(MirrlyConfig.TRANSLATOR_TARGET_MODE_SYSTEM);
                    refreshList(true);
                }
        );
        options.addChecked(
                mode == MirrlyConfig.TRANSLATOR_TARGET_MODE_APP,
                LocaleController.formatString(R.string.MirrlyTranslatorTargetApp, appDisplay),
                () -> {
                    MirrlyConfig.setTranslatorTargetMode(MirrlyConfig.TRANSLATOR_TARGET_MODE_APP);
                    refreshList(true);
                }
        );
        options.addChecked(
                mode == MirrlyConfig.TRANSLATOR_TARGET_MODE_CUSTOM,
                customLabel,
                () -> MirrlyTranslateSendSheet.showLanguagePickerSheet(
                        getParentActivity(),
                        getResourceProvider(),
                        MirrlyConfig.getTranslatorTargetLang(),
                        false,
                        code -> {
                            if (!TextUtils.isEmpty(code)) {
                                MirrlyConfig.setTranslatorTargetLang(code);
                                refreshList(true);
                            }
                        }
                )
        );
        options.show();
    }

    private String formatKeyBadge(@Nullable String key) {
        if (TextUtils.isEmpty(key)) {
            return LocaleController.getString(R.string.MirrlyValueUnset);
        }
        return MirrlyConfig.maskSecretKey(key);
    }

    private String formatYandexBadge() {
        String key = MirrlyConfig.getTranslatorYandexApiKey();
        if (TextUtils.isEmpty(key)) {
            return LocaleController.getString(R.string.MirrlyValueUnset);
        }
        String folder = MirrlyConfig.getTranslatorYandexFolderId();
        String masked = MirrlyConfig.maskSecretKey(key);
        return TextUtils.isEmpty(folder) ? masked : masked + " · +ID";
    }

    private String formatUrlBadge(@Nullable String rawUrl) {
        if (TextUtils.isEmpty(rawUrl)) {
            return LocaleController.getString(R.string.MirrlyValueUnset);
        }
        try {
            Uri uri = Uri.parse(rawUrl.trim());
            String host = uri.getHost();
            if (!TextUtils.isEmpty(host)) {
                int port = uri.getPort();
                return port > 0 ? host + ":" + port : host;
            }
        } catch (Throwable ignore) {
        }
        return rawUrl.trim();
    }

    private String buildSttFooterText() {
        StringBuilder sb = new StringBuilder();
        sb.append(LocaleController.getString(R.string.MirrlySttHint));
        sb.append('\n');
        if (Build.VERSION.SDK_INT < 33) {
            sb.append(LocaleController.getString(R.string.MirrlySttCompatOldAndroid));
        } else if (!MirrlySttEngine.isSystemSpeechFileInjectionSupported()) {
            sb.append(LocaleController.getString(R.string.MirrlySttCompatNoService));
        } else {
            sb.append(LocaleController.getString(R.string.MirrlySttCompatSupported));
        }

        ArrayList<String> cloudReady = new ArrayList<>();
        if (MirrlyConfig.isSttProviderConfigured(MirrlyConfig.STT_PROVIDER_GROQ)) {
            cloudReady.add(MirrlySttEngine.getProviderShortName(MirrlyConfig.STT_PROVIDER_GROQ));
        }
        if (MirrlyConfig.isSttProviderConfigured(MirrlyConfig.STT_PROVIDER_GEMINI)) {
            cloudReady.add(MirrlySttEngine.getProviderShortName(MirrlyConfig.STT_PROVIDER_GEMINI));
        }
        if (MirrlyConfig.isSttProviderConfigured(MirrlyConfig.STT_PROVIDER_CUSTOM)) {
            cloudReady.add(MirrlySttEngine.getProviderShortName(MirrlyConfig.STT_PROVIDER_CUSTOM));
        }
        if (!cloudReady.isEmpty()) {
            sb.append('\n');
            sb.append(LocaleController.formatString(R.string.MirrlySttReadyCloud, TextUtils.join(", ", cloudReady)));
        }
        return sb.toString();
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        switch (item.id) {
            case ID_CHAT_TRANSLATE: {
                boolean next = !MirrlyConfig.isChatTranslateEnabled();
                MirrlyConfig.setChatTranslateEnabled(next);
                if (!next && !getUserConfig().isPremium()) {
                    getMessagesController().getTranslateController().cancelAllTranslations();
                }
                if (view instanceof MirrlyUiKit.IconSwitchCell) {
                    ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
                }
                refreshList(true);
                break;
            }
            case ID_MSG_TRANSLATE_BTN: {
                boolean next = !MirrlyConfig.isMsgTranslateButtonEnabled();
                MirrlyConfig.setMsgTranslateButtonEnabled(next);
                if (view instanceof MirrlyUiKit.IconSwitchCell) {
                    ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
                }
                refreshList(true);
                break;
            }
            case ID_DEFAULT_SOURCE_LANG: {
                MirrlyTranslateSendSheet.showLanguagePickerSheet(
                        getParentActivity(),
                        getResourceProvider(),
                        MirrlyConfig.getTranslatorSourceLang(),
                        true,
                        R.string.MirrlyTranslatorLangAuto,
                        code -> {
                            MirrlyConfig.setTranslatorSourceLang(TextUtils.isEmpty(code) ? "auto" : code);
                            refreshList(true);
                        }
                );
                break;
            }
            case ID_DEFAULT_TARGET_LANG: {
                showTargetLanguageModeMenu(view);
                break;
            }
            case ID_SHOW_PROVIDER_TOAST: {
                boolean next = !MirrlyConfig.isTranslatorShowProviderToast();
                MirrlyConfig.setTranslatorShowProviderToast(next);
                if (view instanceof MirrlyUiKit.IconSwitchCell) {
                    ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
                }
                refreshList(true);
                break;
            }
            case ID_TRANSLATOR_PROVIDER: {
                showTranslatorProviderMenu(view);
                break;
            }
            case ID_CUSTOM_URL: {
                openCustomTranslatorUrlSheet(false);
                break;
            }
            case ID_DEEPL_KEY: {
                openDeepLKeySheet(false);
                break;
            }
            case ID_YANDEX_KEY: {
                openYandexKeySheet(false);
                break;
            }
            case ID_GEMINI_KEY: {
                openGeminiKeySheet(false, false);
                break;
            }
            case ID_TEST_TRANSLATOR: {
                testActiveTranslator();
                break;
            }
            case ID_CLEAR_TRANSLATOR_CACHE: {
                int cacheCount = MirrlyTranslatorEngine.getCacheSize();
                if (cacheCount <= 0) {
                    AndroidUtilities.shakeViewSpring(view, 4f);
                    try {
                        BotWebViewVibrationEffect.APP_ERROR.vibrate();
                    } catch (Throwable ignore) {
                    }
                    BulletinFactory.of(this)
                            .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyTranslatorCacheEmpty))
                            .show();
                    break;
                }
                MirrlyTranslatorEngine.clearCache();
                AndroidUtilities.vibrateCursor(view);
                BulletinFactory.of(this)
                        .createSimpleBulletin(R.raw.ic_delete, LocaleController.getString(R.string.MirrlyTranslatorCacheCleared))
                        .show();
                refreshList(true);
                break;
            }
            case ID_FREE_STT_ENABLED: {
                boolean next = !MirrlyConfig.isFreeSttEnabled();
                MirrlyConfig.setFreeSttEnabled(next);
                if (view instanceof MirrlyUiKit.IconSwitchCell) {
                    ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
                }
                refreshList(true);
                break;
            }
            case ID_FREE_STT_PROVIDER: {
                showSttProviderMenu(view);
                break;
            }
            case ID_FREE_STT_LANGUAGE: {
                MirrlyTranslateSendSheet.showLanguagePickerSheet(
                        getParentActivity(),
                        getResourceProvider(),
                        MirrlyConfig.getFreeSttLanguage(),
                        true,
                        R.string.MirrlyTranslatorLangAuto,
                        code -> {
                            MirrlyConfig.setFreeSttLanguage(code);
                            refreshList(true);
                        }
                );
                break;
            }
            case ID_FREE_STT_OFFLINE: {
                boolean next = !MirrlyConfig.isFreeSttPreferOffline();
                MirrlyConfig.setFreeSttPreferOffline(next);
                if (view instanceof MirrlyUiKit.IconSwitchCell) {
                    ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
                }
                refreshList(true);
                break;
            }
            case ID_STT_GROQ_KEY: {
                openGroqKeySheet(false);
                break;
            }
            case ID_STT_CUSTOM_URL: {
                openCustomSttSheet(false);
                break;
            }
        }
    }

    private void testActiveTranslator() {
        if (isTestingTranslator) {
            return;
        }
        if (activeTestCancelToken != null) {
            activeTestCancelToken.cancel();
        }
        final MirrlyTranslatorEngine.CancelToken token = new MirrlyTranslatorEngine.CancelToken();
        activeTestCancelToken = token;
        isTestingTranslator = true;
        refreshList(true);

        final String target = MirrlyTranslatorEngine.getEffectiveDefaultTargetLanguage();
        final String sample = target.equals("en")
                ? LocaleController.getString(R.string.MirrlyTranslatorTestSampleAlt)
                : LocaleController.getString(R.string.MirrlyTranslatorTestSampleEn);

        final Bulletin working = BulletinFactory.of(this)
                .createSimpleBulletin(R.raw.msg_translate, LocaleController.getString(R.string.MirrlyTranslatorTesting));
        working.show();

        MirrlyTranslatorEngine.translateAsync(
                sample,
                null,
                target,
                MirrlyConfig.getTranslatorProvider(),
                token,
                true,
                res -> {
                    isTestingTranslator = false;
                    if (activeTestCancelToken == token) {
                        activeTestCancelToken = null;
                    }
                    working.hide();
                    if (getParentActivity() == null || !isAttachedToWindow()) {
                        return;
                    }
                    refreshList(true);
                    if (res.success && !TextUtils.isEmpty(res.translatedText)) {
                        String msg = LocaleController.formatString(
                                R.string.MirrlyTranslatorTestSuccess,
                                res.providerLabel,
                                (int) res.latencyMs,
                                res.translatedText
                        );
                        BulletinFactory.of(this)
                                .createSimpleBulletin(R.raw.done, msg)
                                .show();
                    } else {
                        String err = !TextUtils.isEmpty(res.errorMessage)
                                ? res.errorMessage
                                : LocaleController.getString(R.string.ErrorOccurred);
                        BulletinFactory.of(this)
                                .createErrorBulletin(LocaleController.formatString(R.string.MirrlyTranslatorTestFailed, err))
                                .show();
                    }
                }
        );
    }

    private boolean isAttachedToWindow() {
        return getFragmentView() != null && getFragmentView().isAttachedToWindow();
    }

    private void showTranslatorProviderMenu(@NonNull View anchor) {
        if (getParentActivity() == null) {
            return;
        }
        final int[] ids = new int[]{
                MirrlyConfig.TRANSLATOR_PROVIDER_AUTO,
                MirrlyConfig.TRANSLATOR_PROVIDER_GOOGLE,
                MirrlyConfig.TRANSLATOR_PROVIDER_LINGVA,
                MirrlyConfig.TRANSLATOR_PROVIDER_MYMEMORY,
                MirrlyConfig.TRANSLATOR_PROVIDER_LIBRE,
                MirrlyConfig.TRANSLATOR_PROVIDER_DEEPL,
                MirrlyConfig.TRANSLATOR_PROVIDER_YANDEX,
                MirrlyConfig.TRANSLATOR_PROVIDER_GEMINI
        };
        final int current = MirrlyConfig.getTranslatorProviderRaw();
        ItemOptions options = ItemOptions.makeOptions(this, anchor);
        if (listView != null) {
            options.setScrimViewBackground(listView.getClipBackground(anchor));
        }
        for (int id : ids) {
            final boolean configured = MirrlyConfig.isTranslatorProviderConfigured(id);
            String label = MirrlyTranslatorEngine.getProviderDisplayName(id);
            if (!configured) {
                int badgeRes = id == MirrlyConfig.TRANSLATOR_PROVIDER_LIBRE
                        ? R.string.MirrlyTranslatorNeedsUrl
                        : R.string.MirrlyTranslatorNeedsKey;
                label = label + " · " + LocaleController.getString(badgeRes);
            }
            options.addChecked(id == current, label, () -> {
                if (configured) {
                    MirrlyConfig.setTranslatorProvider(id);
                    refreshList(true);
                    return;
                }
                if (id == MirrlyConfig.TRANSLATOR_PROVIDER_LIBRE) {
                    openCustomTranslatorUrlSheet(true);
                } else if (id == MirrlyConfig.TRANSLATOR_PROVIDER_DEEPL) {
                    openDeepLKeySheet(true);
                } else if (id == MirrlyConfig.TRANSLATOR_PROVIDER_YANDEX) {
                    openYandexKeySheet(true);
                } else if (id == MirrlyConfig.TRANSLATOR_PROVIDER_GEMINI) {
                    openGeminiKeySheet(true, false);
                }
            });
        }
        options.show();
    }

    private void showSttProviderMenu(@NonNull View anchor) {
        if (getParentActivity() == null) {
            return;
        }
        final int[] ids = new int[]{
                MirrlyConfig.STT_PROVIDER_AUTO,
                MirrlyConfig.STT_PROVIDER_SYSTEM,
                MirrlyConfig.STT_PROVIDER_GROQ,
                MirrlyConfig.STT_PROVIDER_GEMINI,
                MirrlyConfig.STT_PROVIDER_CUSTOM
        };
        final int current = MirrlyConfig.getFreeSttProvider();
        final boolean systemReady = Build.VERSION.SDK_INT >= 33 && MirrlySttEngine.isSystemSpeechFileInjectionSupported();
        ItemOptions options = ItemOptions.makeOptions(this, anchor);
        if (listView != null) {
            options.setScrimViewBackground(listView.getClipBackground(anchor));
        }
        for (int id : ids) {
            String label = MirrlySttEngine.getProviderDisplayName(id);
            final boolean configured = MirrlyConfig.isSttProviderConfigured(id);
            if (id == MirrlyConfig.STT_PROVIDER_SYSTEM && !systemReady) {
                label = label + " · 13+";
            } else if (!configured && id != MirrlyConfig.STT_PROVIDER_SYSTEM && id != MirrlyConfig.STT_PROVIDER_AUTO) {
                int badgeRes = id == MirrlyConfig.STT_PROVIDER_CUSTOM
                        ? R.string.MirrlyTranslatorNeedsUrl
                        : R.string.MirrlyTranslatorNeedsKey;
                label = label + " · " + LocaleController.getString(badgeRes);
            }
            options.addChecked(id == current, label, () -> {
                if (id == MirrlyConfig.STT_PROVIDER_SYSTEM && !systemReady) {
                    int msgRes = Build.VERSION.SDK_INT < 33
                            ? R.string.MirrlySttCompatOldAndroid
                            : R.string.MirrlySttCompatNoService;
                    BulletinFactory.of(this)
                            .createSimpleBulletin(R.raw.info, LocaleController.getString(msgRes))
                            .show();
                    return;
                }
                if (configured || id == MirrlyConfig.STT_PROVIDER_SYSTEM || id == MirrlyConfig.STT_PROVIDER_AUTO) {
                    MirrlyConfig.setFreeSttProvider(id);
                    refreshList(true);
                    return;
                }
                if (id == MirrlyConfig.STT_PROVIDER_GROQ) {
                    openGroqKeySheet(true);
                } else if (id == MirrlyConfig.STT_PROVIDER_GEMINI) {
                    openGeminiKeySheet(false, true);
                } else if (id == MirrlyConfig.STT_PROVIDER_CUSTOM) {
                    openCustomSttSheet(true);
                }
            });
        }
        options.show();
    }

    private void openCustomTranslatorUrlSheet(boolean activateLibreOnSave) {
        openCredentialEditorSheet(
                LocaleController.getString(R.string.MirrlyTranslatorCustomUrl),
                LocaleController.getString(R.string.MirrlyTranslatorCustomUrlHint),
                MirrlyConfig.getTranslatorCustomUrl(),
                LocaleController.getString(R.string.MirrlyTranslatorServerPlaceholder),
                false,
                true,
                null,
                null,
                null,
                false,
                (primary, secondary) -> {
                    MirrlyConfig.setTranslatorCustomUrl(primary);
                    if (!TextUtils.isEmpty(primary) && activateLibreOnSave) {
                        MirrlyConfig.setTranslatorProvider(MirrlyConfig.TRANSLATOR_PROVIDER_LIBRE);
                    }
                    refreshList(true);
                }
        );
    }

    private void openDeepLKeySheet(boolean activateOnSave) {
        openCredentialEditorSheet(
                LocaleController.getString(R.string.MirrlyTranslatorDeepLKey),
                LocaleController.getString(R.string.MirrlyTranslatorDeepLKeyHint),
                MirrlyConfig.getTranslatorDeepLApiKey(),
                LocaleController.getString(R.string.MirrlyTranslatorKeyPlaceholder),
                true,
                false,
                null,
                null,
                null,
                false,
                (primary, secondary) -> {
                    MirrlyConfig.setTranslatorDeepLApiKey(primary);
                    if (!TextUtils.isEmpty(primary) && activateOnSave) {
                        MirrlyConfig.setTranslatorProvider(MirrlyConfig.TRANSLATOR_PROVIDER_DEEPL);
                    }
                    refreshList(true);
                }
        );
    }

    private void openYandexKeySheet(boolean activateOnSave) {
        openCredentialEditorSheet(
                LocaleController.getString(R.string.MirrlyTranslatorYandexKey),
                LocaleController.getString(R.string.MirrlyTranslatorYandexKeyHint),
                MirrlyConfig.getTranslatorYandexApiKey(),
                LocaleController.getString(R.string.MirrlyTranslatorKeyPlaceholder),
                true,
                false,
                LocaleController.getString(R.string.MirrlyTranslatorYandexFolder),
                MirrlyConfig.getTranslatorYandexFolderId(),
                LocaleController.getString(R.string.MirrlyTranslatorYandexFolderHint),
                false,
                (primary, secondary) -> {
                    MirrlyConfig.setTranslatorYandexApiKey(primary);
                    MirrlyConfig.setTranslatorYandexFolderId(secondary);
                    if (!TextUtils.isEmpty(primary) && activateOnSave) {
                        MirrlyConfig.setTranslatorProvider(MirrlyConfig.TRANSLATOR_PROVIDER_YANDEX);
                    }
                    refreshList(true);
                }
        );
    }

    private void openGeminiKeySheet(boolean activateTranslatorOnSave, boolean activateSttOnSave) {
        openCredentialEditorSheet(
                LocaleController.getString(R.string.MirrlyTranslatorGeminiKey),
                LocaleController.getString(R.string.MirrlyTranslatorGeminiKeyHint),
                MirrlyConfig.getGeminiApiKey(),
                LocaleController.getString(R.string.MirrlyTranslatorKeyPlaceholder),
                true,
                false,
                null,
                null,
                null,
                false,
                (primary, secondary) -> {
                    MirrlyConfig.setGeminiApiKey(primary);
                    if (!TextUtils.isEmpty(primary)) {
                        if (activateTranslatorOnSave) {
                            MirrlyConfig.setTranslatorProvider(MirrlyConfig.TRANSLATOR_PROVIDER_GEMINI);
                        }
                        if (activateSttOnSave) {
                            MirrlyConfig.setFreeSttProvider(MirrlyConfig.STT_PROVIDER_GEMINI);
                        }
                    }
                    refreshList(true);
                }
        );
    }

    private void openGroqKeySheet(boolean activateOnSave) {
        openCredentialEditorSheet(
                LocaleController.getString(R.string.MirrlySttGroqKey),
                LocaleController.getString(R.string.MirrlySttGroqKeyHint),
                MirrlyConfig.getFreeSttGroqApiKey(),
                LocaleController.getString(R.string.MirrlyTranslatorKeyPlaceholder),
                true,
                false,
                null,
                null,
                null,
                false,
                (primary, secondary) -> {
                    MirrlyConfig.setFreeSttGroqApiKey(primary);
                    if (!TextUtils.isEmpty(primary) && activateOnSave) {
                        MirrlyConfig.setFreeSttProvider(MirrlyConfig.STT_PROVIDER_GROQ);
                    }
                    refreshList(true);
                }
        );
    }

    private void openCustomSttSheet(boolean activateOnSave) {
        openCredentialEditorSheet(
                LocaleController.getString(R.string.MirrlySttCustomUrl),
                LocaleController.getString(R.string.MirrlySttCustomUrlHint),
                MirrlyConfig.getFreeSttCustomUrl(),
                LocaleController.getString(R.string.MirrlySttUrlPlaceholder),
                false,
                true,
                LocaleController.getString(R.string.MirrlySttCustomKey),
                MirrlyConfig.getFreeSttCustomApiKey(),
                LocaleController.getString(R.string.MirrlySttCustomKeyHint),
                true,
                (primary, secondary) -> {
                    MirrlyConfig.setFreeSttCustomUrl(primary);
                    MirrlyConfig.setFreeSttCustomApiKey(secondary);
                    if (!TextUtils.isEmpty(primary) && activateOnSave) {
                        MirrlyConfig.setFreeSttProvider(MirrlyConfig.STT_PROVIDER_CUSTOM);
                    }
                    refreshList(true);
                }
        );
    }

    private interface CredentialSaveCallback {
        void onSave(@NonNull String primaryValue, @NonNull String secondaryValue);
    }

    private void openCredentialEditorSheet(
            @NonNull String title,
            @Nullable String subtitle,
            @Nullable String initialPrimary,
            @Nullable String primaryHint,
            boolean primaryIsSecret,
            boolean validatePrimaryUrl,
            @Nullable String secondaryLabel,
            @Nullable String initialSecondary,
            @Nullable String secondaryHint,
            boolean secondaryIsSecret,
            @NonNull CredentialSaveCallback onSaved
    ) {
        Context context = getParentActivity();
        if (context == null) {
            return;
        }
        Theme.ResourcesProvider rp = getResourceProvider();
        int textPrimary = Theme.getColor(Theme.key_dialogTextBlack, rp);
        int textSecondary = Theme.getColor(Theme.key_dialogTextGray3, rp);
        int blueAccent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, rp);
        boolean isDark = rp != null ? rp.isDark() : Theme.isCurrentThemeDark();
        int surfaceFill = ColorUtils.setAlphaComponent(isDark ? Color.WHITE : Color.BLACK, isDark ? 0x16 : 0x0D);
        int surfaceRim = MirrlyUiKit.resolveSurfaceHairlineColor(rp);

        ScrollView scrollView = new ScrollView(context);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(14), dp(20), dp(18));
        scrollView.addView(root, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        titleView.setTextColor(textPrimary);
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

        if (!TextUtils.isEmpty(subtitle)) {
            TextView subtitleView = new TextView(context);
            subtitleView.setText(subtitle);
            subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
            subtitleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            subtitleView.setTextColor(textSecondary);
            root.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));
        }

        FrameLayout primaryBox = new FrameLayout(context);
        primaryBox.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, surfaceFill, surfaceRim, rp, false));
        EditTextBoldCursor primaryEdit = buildSheetEditText(
                context,
                primaryHint,
                initialPrimary,
                primaryIsSecret,
                textPrimary,
                textSecondary,
                blueAccent
        );
        primaryEdit.setPadding(
                dp(primaryIsSecret && LocaleController.isRTL ? 44 : 14),
                dp(12),
                dp(primaryIsSecret && !LocaleController.isRTL ? 44 : 14),
                dp(12)
        );
        primaryBox.addView(primaryEdit, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        if (primaryIsSecret) {
            addSecretRevealToggle(primaryBox, primaryEdit, context, textSecondary);
        }
        root.addView(primaryBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, secondaryLabel != null ? 12 : 14));

        EditTextBoldCursor secondaryEdit = null;
        if (secondaryLabel != null) {
            TextView secTitle = new TextView(context);
            secTitle.setText(secondaryLabel);
            secTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            secTitle.setTypeface(AndroidUtilities.bold());
            secTitle.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            secTitle.setTextColor(textSecondary);
            root.addView(secTitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

            FrameLayout secondaryBox = new FrameLayout(context);
            secondaryBox.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, surfaceFill, surfaceRim, rp, false));
            secondaryEdit = buildSheetEditText(
                    context,
                    secondaryHint,
                    initialSecondary,
                    secondaryIsSecret,
                    textPrimary,
                    textSecondary,
                    blueAccent
            );
            secondaryEdit.setPadding(
                    dp(secondaryIsSecret && LocaleController.isRTL ? 44 : 14),
                    dp(12),
                    dp(secondaryIsSecret && !LocaleController.isRTL ? 44 : 14),
                    dp(12)
            );
            secondaryBox.addView(secondaryEdit, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            if (secondaryIsSecret) {
                addSecretRevealToggle(secondaryBox, secondaryEdit, context, textSecondary);
            }
            root.addView(secondaryBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));
        }

        final BottomSheet[] sheetHolder = new BottomSheet[1];
        final EditTextBoldCursor secRef = secondaryEdit;
        final boolean hasExistingValue = !TextUtils.isEmpty(initialPrimary) || !TextUtils.isEmpty(initialSecondary);

        ButtonWithCounterView saveBtn = MirrlyUiKit.createFlickerButton(context, rp, true);
        saveBtn.setText(LocaleController.getString(R.string.MirrlyTranslatorSaveBtn), false);
        saveBtn.setOnClickListener(v -> {
            String val = primaryEdit.getText() != null ? primaryEdit.getText().toString().trim() : "";
            String secVal = secRef != null && secRef.getText() != null ? secRef.getText().toString().trim() : "";
            if (validatePrimaryUrl && !TextUtils.isEmpty(val) && !MirrlyTranslatorEngine.isSafeEndpointUrl(val)) {
                AndroidUtilities.shakeViewSpring(primaryBox, 6f);
                try {
                    BotWebViewVibrationEffect.APP_ERROR.vibrate();
                } catch (Throwable ignore) {
                }
                if (sheetHolder[0] != null && sheetHolder[0].getContainer() != null) {
                    BulletinFactory.of(sheetHolder[0].getContainer(), rp)
                            .createErrorBulletin(LocaleController.getString(R.string.MirrlyErrHttpsRequired))
                            .show();
                }
                return;
            }
            AndroidUtilities.vibrateCursor(saveBtn);
            AndroidUtilities.hideKeyboard(primaryEdit);
            if (secRef != null) {
                AndroidUtilities.hideKeyboard(secRef);
            }
            if (sheetHolder[0] != null) {
                sheetHolder[0].dismiss();
            }
            onSaved.onSave(val, secVal);
            int msgRes = TextUtils.isEmpty(val) && TextUtils.isEmpty(secVal)
                    ? R.string.MirrlyTranslatorCleared
                    : R.string.MirrlyTranslatorSaved;
            int rawRes = TextUtils.isEmpty(val) && TextUtils.isEmpty(secVal) ? R.raw.ic_delete : R.raw.done;
            BulletinFactory.of(this)
                    .createSimpleBulletin(rawRes, LocaleController.getString(msgRes))
                    .show();
        });
        root.addView(saveBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, hasExistingValue ? 8 : 0));

        if (hasExistingValue) {
            ButtonWithCounterView clearBtn = new ButtonWithCounterView(context, rp).setRound().setNeutral();
            clearBtn.setText(LocaleController.getString(R.string.MirrlyTranslatorClearBtn), false);
            clearBtn.setOnClickListener(v -> {
                AndroidUtilities.vibrateCursor(clearBtn);
                AndroidUtilities.hideKeyboard(primaryEdit);
                if (secRef != null) {
                    AndroidUtilities.hideKeyboard(secRef);
                }
                if (sheetHolder[0] != null) {
                    sheetHolder[0].dismiss();
                }
                onSaved.onSave("", "");
                BulletinFactory.of(this)
                        .createSimpleBulletin(R.raw.ic_delete, LocaleController.getString(R.string.MirrlyTranslatorCleared))
                        .show();
            });
            root.addView(clearBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));
        }

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, true, rp, scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        sheet.setOnDismissListener(d -> {
            AndroidUtilities.hideKeyboard(primaryEdit);
            if (secRef != null) {
                AndroidUtilities.hideKeyboard(secRef);
            }
        });
        showDialog(sheet);
        primaryEdit.postDelayed(() -> {
            if (sheetHolder[0] != null && sheetHolder[0].isShowing() && primaryEdit.isAttachedToWindow()) {
                primaryEdit.requestFocus();
                AndroidUtilities.showKeyboard(primaryEdit);
            }
        }, 120);
    }

    private EditTextBoldCursor buildSheetEditText(
            @NonNull Context context,
            @Nullable String hint,
            @Nullable String initialValue,
            boolean secret,
            int textPrimary,
            int textSecondary,
            int blueAccent
    ) {
        EditTextBoldCursor editText = new EditTextBoldCursor(context);
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        editText.setTextColor(textPrimary);
        editText.setHintTextColor(ColorUtils.blendARGB(textSecondary, textPrimary, 0.25f));
        editText.setCursorColor(blueAccent);
        editText.setCursorSize(dp(20));
        editText.setCursorWidth(1.5f);
        editText.setBackground(null);
        editText.setSingleLine(true);
        editText.setMaxLines(1);
        editText.setImeOptions(EditorInfo.IME_ACTION_DONE);
        int baseInput = secret
                ? (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD)
                : (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editText.setInputType(baseInput);
        if (secret) {
            editText.setTransformationMethod(PasswordTransformationMethod.getInstance());
        }
        editText.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        if (!TextUtils.isEmpty(hint)) {
            editText.setHint(hint);
        }
        if (!TextUtils.isEmpty(initialValue)) {
            editText.setText(initialValue);
            editText.setSelection(initialValue.length());
        }
        return editText;
    }

    private void addSecretRevealToggle(
            @NonNull FrameLayout box,
            @NonNull EditTextBoldCursor editText,
            @NonNull Context context,
            int iconColor
    ) {
        final boolean[] revealed = new boolean[]{false};
        ImageView toggle = new ImageView(context);
        toggle.setScaleType(ImageView.ScaleType.CENTER);
        toggle.setContentDescription(LocaleController.getString(R.string.MirrlyTranslatorShowHideKey));
        toggle.setColorFilter(new PorterDuffColorFilter(iconColor, PorterDuff.Mode.SRC_IN));
        toggle.setImageResource(R.drawable.msg_stories_views);
        toggle.setOnClickListener(v -> {
            revealed[0] = !revealed[0];
            int selStart = editText.getSelectionStart();
            int selEnd = editText.getSelectionEnd();
            editText.setTransformationMethod(
                    revealed[0]
                            ? HideReturnsTransformationMethod.getInstance()
                            : PasswordTransformationMethod.getInstance()
            );
            toggle.setImageResource(revealed[0] ? R.drawable.msg_stories_myhide : R.drawable.msg_stories_views);
            if (selStart >= 0 && selEnd >= 0) {
                editText.setSelection(selStart, selEnd);
            }
        });
        box.addView(
                toggle,
                LayoutHelper.createFrame(
                        40,
                        40,
                        (LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT) | Gravity.CENTER_VERTICAL,
                        LocaleController.isRTL ? 4 : 0,
                        0,
                        LocaleController.isRTL ? 0 : 4,
                        0
                )
        );
    }

    private void refreshList(boolean animated) {
        refreshHeroSubtitles(buildHeroSubtitles(), animated);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(animated);
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.mirrlyTranslatorSettingsChanged) {
            refreshList(true);
        } else if (id == NotificationCenter.didSetNewTheme && listView != null && listView.adapter != null) {
            listView.adapter.update(false);
        }
    }
}
