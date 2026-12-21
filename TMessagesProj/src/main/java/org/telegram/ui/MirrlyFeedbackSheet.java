package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.browser.Browser;
import org.telegram.messenger.mirrly.MirrlyFeedbackHelper;
import org.telegram.messenger.mirrly.MirrlyHaptics;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

/**
 * Native Frosted-Glass feedback and bug-report sheet for MirrlyGram with sanitized
 * diagnostics bundling and one-tap pre-filled GitHub Issues submission.
 */
public final class MirrlyFeedbackSheet {

    private MirrlyFeedbackSheet() {
    }

    public static void show(@Nullable BaseFragment fragment) {
        show(fragment, MirrlyFeedbackHelper.TYPE_BUG);
    }

    public static void show(@Nullable BaseFragment fragment, int initialType) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        boolean allowGuideRow = !(fragment instanceof MirrlyOnboardingActivity);
        show(fragment.getParentActivity(), fragment, fragment.getResourceProvider(), initialType, allowGuideRow);
    }

    public static void show(
            @Nullable Context context,
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            int initialType,
            boolean allowOpenGuideRow
    ) {
        Context ctx = context != null ? context : (fragment != null ? fragment.getParentActivity() : null);
        if (ctx == null) {
            return;
        }

        final int[] selectedType = new int[]{
                initialType == MirrlyFeedbackHelper.TYPE_FEATURE
                        ? MirrlyFeedbackHelper.TYPE_FEATURE
                        : MirrlyFeedbackHelper.TYPE_BUG
        };
        final boolean[] includeEnv = new boolean[]{true};
        final MirrlyFeedbackHelper.EnvironmentSnapshot env =
                MirrlyFeedbackHelper.captureEnvironmentSnapshot(ctx);

        final MirrlyUiKit.SheetScaffold scaffold = MirrlyUiKit.createSheetScaffold(
                ctx,
                resourcesProvider,
                R.drawable.mirrly_settings_bug,
                LocaleController.getString(R.string.MirrlyFeedbackTitle),
                LocaleController.getString(R.string.MirrlyFeedbackSubtitle),
                true
        );

        // Honest active-development notice box
        LinearLayout noticeCard = new LinearLayout(ctx);
        noticeCard.setOrientation(LinearLayout.VERTICAL);
        noticeCard.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider, false));
        noticeCard.setPadding(dp(14), dp(11), dp(14), dp(11));

        TextView noticeText = new TextView(ctx);
        noticeText.setText(LocaleController.getString(R.string.MirrlyFeedbackNotice));
        noticeText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f);
        noticeText.setLineSpacing(dp(2), 1.0f);
        noticeText.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        noticeText.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        noticeCard.addView(noticeText, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        scaffold.body.addView(noticeCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 14, 4, 14, 6));

        // Details edit field reference updated when switching Bug <-> Feature
        final EditTextBoldCursor titleInput = MirrlyUiKit.createSheetInput(
                ctx,
                resourcesProvider,
                LocaleController.getString(R.string.MirrlyFeedbackTitleHint),
                null,
                120,
                false
        );
        final EditTextBoldCursor detailsInput = new EditTextBoldCursor(ctx);
        detailsInput.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        detailsInput.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        detailsInput.setHintTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        detailsInput.setCursorColor(Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider));
        detailsInput.setCursorSize(dp(18));
        detailsInput.setCursorWidth(1.5f);
        detailsInput.setBackground(null);
        detailsInput.setMinLines(3);
        detailsInput.setMaxLines(5);
        detailsInput.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        detailsInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        detailsInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4000)});
        detailsInput.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.TOP);
        detailsInput.setHint(LocaleController.getString(selectedType[0] == MirrlyFeedbackHelper.TYPE_FEATURE
                ? R.string.MirrlyFeedbackDetailsHintFeature
                : R.string.MirrlyFeedbackDetailsHintBug));

        MirrlyUiKit.SegmentedCardCell typeSelector = new MirrlyUiKit.SegmentedCardCell(ctx, resourcesProvider);
        typeSelector.bind(new MirrlyUiKit.SegmentedSpec(
                R.drawable.mirrly_settings_bug,
                LocaleController.getString(R.string.MirrlyFeedbackTypeBug),
                R.drawable.star,
                LocaleController.getString(R.string.MirrlyFeedbackTypeFeature),
                selectedType[0],
                idx -> {
                    selectedType[0] = idx == 1 ? MirrlyFeedbackHelper.TYPE_FEATURE : MirrlyFeedbackHelper.TYPE_BUG;
                    detailsInput.setHint(LocaleController.getString(
                            selectedType[0] == MirrlyFeedbackHelper.TYPE_FEATURE
                                    ? R.string.MirrlyFeedbackDetailsHintFeature
                                    : R.string.MirrlyFeedbackDetailsHintBug
                    ));
                }
        ));
        scaffold.body.addView(typeSelector, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Combined input box (Summary + Details)
        LinearLayout inputCard = new LinearLayout(ctx);
        inputCard.setOrientation(LinearLayout.VERTICAL);
        inputCard.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider, false));
        inputCard.setPadding(dp(14), dp(10), dp(14), dp(10));
        inputCard.addView(titleInput, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        View hairline = new View(ctx);
        hairline.setBackgroundColor(Theme.getColor(Theme.key_divider, resourcesProvider));
        inputCard.addView(hairline, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1, 0, 0, 0, 8));
        inputCard.addView(detailsInput, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        scaffold.body.addView(inputCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 14, 2, 14, 4));

        // Environment preview & toggle
        final TextView envPreviewView = new TextView(ctx);
        envPreviewView.setText(MirrlyFeedbackHelper.formatCompactPreview(env));
        envPreviewView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.8f);
        envPreviewView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider));
        envPreviewView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        envPreviewView.setPadding(dp(18), dp(2), dp(18), dp(2));

        MirrlyUiKit.addSheetSwitchRow(
                scaffold.body,
                resourcesProvider,
                R.drawable.outline_shield_check,
                LocaleController.getString(R.string.MirrlyFeedbackIncludeEnv),
                true,
                false,
                checked -> {
                    includeEnv[0] = checked;
                    envPreviewView.setVisibility(checked ? View.VISIBLE : View.GONE);
                }
        );
        scaffold.body.addView(envPreviewView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView envHint = new TextView(ctx);
        envHint.setText(LocaleController.getString(R.string.MirrlyFeedbackIncludeEnvHint));
        envHint.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f);
        envHint.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        envHint.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        envHint.setPadding(dp(18), dp(2), dp(18), dp(10));
        scaffold.body.addView(envHint, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Primary CTA button: open pre-filled GitHub Issues form
        ButtonWithCounterView openGithubBtn = MirrlyUiKit.createFlickerButton(ctx, resourcesProvider, true);
        openGithubBtn.setText(LocaleController.getString(R.string.MirrlyFeedbackOpenGithubBtn), false);
        openGithubBtn.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            String title = titleInput.getText() != null ? titleInput.getText().toString() : "";
            String details = detailsInput.getText() != null ? detailsInput.getText().toString() : "";
            MirrlyFeedbackHelper.IssueLinkResult issue = MirrlyFeedbackHelper.buildGitHubIssue(
                    selectedType[0], title, details, env, includeEnv[0]
            );
            AndroidUtilities.hideKeyboard(detailsInput);
            if (issue.bodyTruncatedForUrl) {
                AndroidUtilities.addToClipboard(issue.fullMarkdownBody);
                BulletinFactory.global().createSimpleBulletin(
                        R.raw.copy,
                        LocaleController.getString(R.string.MirrlyFeedbackTruncatedToast)
                ).show();
            }
            scaffold.sheet.dismiss();
            Browser.openUrl(ctx, issue.url);
        });
        scaffold.body.addView(openGithubBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 16, 4, 16, 10));

        // Quick links
        addIconActionRow(
                scaffold.body,
                resourcesProvider,
                R.drawable.mirrly_about_github,
                LocaleController.getString(R.string.MirrlyFeedbackChooseTemplateRow),
                true,
                () -> {
                    AndroidUtilities.hideKeyboard(detailsInput);
                    scaffold.sheet.dismiss();
                    Browser.openUrl(ctx, MirrlyFeedbackHelper.URL_ISSUES_CHOOSE);
                }
        );
        addIconActionRow(
                scaffold.body,
                resourcesProvider,
                R.drawable.mirrly_about_channel,
                LocaleController.getString(R.string.MirrlyFeedbackOpenTelegramRow),
                true,
                () -> {
                    AndroidUtilities.hideKeyboard(detailsInput);
                    scaffold.sheet.dismiss();
                    Browser.openUrl(ctx, MirrlyFeedbackHelper.URL_TG_CHANNEL);
                }
        );
        final org.telegram.messenger.mirrly.crash.MirrlyCrashReport lastCrash =
                org.telegram.messenger.mirrly.crash.MirrlyCrashReportManager.getLastCrash(ctx);
        if (lastCrash != null) {
            addIconActionRow(
                    scaffold.body,
                    resourcesProvider,
                    R.drawable.mirrly_settings_bug,
                    LocaleController.getString(R.string.MirrlyCrashLastReportTitle),
                    true,
                    () -> {
                        AndroidUtilities.hideKeyboard(detailsInput);
                        scaffold.sheet.dismiss();
                        MirrlyCrashReportSheet.show(ctx, fragment, lastCrash, true, null);
                    }
            );
        }
        addIconActionRow(
                scaffold.body,
                resourcesProvider,
                R.drawable.msg_copy,
                LocaleController.getString(R.string.MirrlyFeedbackCopyReportRow),
                allowOpenGuideRow && fragment != null,
                () -> {
                    String title = titleInput.getText() != null ? titleInput.getText().toString() : "";
                    String details = detailsInput.getText() != null ? detailsInput.getText().toString() : "";
                    String text = MirrlyFeedbackHelper.composePlainTextReport(
                            selectedType[0], title, details, env, includeEnv[0]
                    );
                    if (!TextUtils.isEmpty(text)) {
                        MirrlyUiKit.copyTextWithBulletin(
                                fragment,
                                text,
                                LocaleController.getString(R.string.MirrlyFeedbackCopiedToast),
                                scaffold.sheet,
                                resourcesProvider
                        );
                    }
                }
        );
        if (allowOpenGuideRow && fragment != null) {
            addIconActionRow(
                    scaffold.body,
                    resourcesProvider,
                    R.drawable.outline_question_mark,
                    LocaleController.getString(R.string.MirrlyFeedbackOpenGuideRow),
                    false,
                    () -> {
                        AndroidUtilities.hideKeyboard(detailsInput);
                        scaffold.sheet.dismiss();
                        fragment.presentFragment(new MirrlyOnboardingActivity(false));
                    }
            );
        }

        scaffold.sheet.setOnDismissListener(d -> AndroidUtilities.hideKeyboard(detailsInput));
        if (fragment != null) {
            fragment.showDialog(scaffold.sheet);
        } else {
            scaffold.sheet.show();
        }
    }

    private static void addIconActionRow(
            @NonNull LinearLayout parent,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @DrawableRes int iconRes,
            @NonNull CharSequence title,
            boolean divider,
            @NonNull Runnable onClick
    ) {
        TextCell cell = new TextCell(parent.getContext(), resourcesProvider);
        cell.setColors(Theme.key_windowBackgroundWhiteGrayIcon, Theme.key_dialogTextBlack);
        cell.setTextAndIcon(title, iconRes, divider);
        cell.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            onClick.run();
        });
        parent.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }
}
