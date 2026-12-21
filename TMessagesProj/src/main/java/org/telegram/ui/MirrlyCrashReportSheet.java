package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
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
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.browser.Browser;
import org.telegram.messenger.mirrly.MirrlyFeedbackHelper;
import org.telegram.messenger.mirrly.MirrlyHaptics;
import org.telegram.messenger.mirrly.crash.MirrlyCrashReport;
import org.telegram.messenger.mirrly.crash.MirrlyCrashReportManager;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Premium.StarParticlesView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.lang.ref.WeakReference;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Native Frosted-Glass crash report bottom sheet for MirrlyGram.
 * Supports one-tap pre-filled GitHub Issues submission, sanitized Markdown copy,
 * FileProvider .log export, expandable stack trace/breadcrumbs, and RTL/dynamic themes.
 */
public final class MirrlyCrashReportSheet {

    private static WeakReference<BottomSheet> activeSheetRef;
    private static boolean launchCheckTriggered;
    private static int waitRetries;

    private MirrlyCrashReportSheet() {
    }

    public static boolean isShowing() {
        BottomSheet existing = activeSheetRef != null ? activeSheetRef.get() : null;
        return existing != null && existing.isShowing();
    }

    public static void maybeShowOnLaunch(@Nullable LaunchActivity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || launchCheckTriggered) {
            return;
        }
        if (!MirrlyCrashReportManager.hasPendingCrash()) {
            return;
        }
        launchCheckTriggered = true;
        waitRetries = 0;
        scheduleLaunchCheck(activity, 550L);
    }

    private static void scheduleLaunchCheck(@NonNull LaunchActivity activity, long delayMs) {
        AndroidUtilities.runOnUIThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) {
                launchCheckTriggered = false;
                return;
            }
            if (!MirrlyCrashReportManager.hasPendingCrash()) {
                launchCheckTriggered = false;
                return;
            }
            boolean blocked = activity.isMirrlyLaunchIntroShowing()
                    || activity.isPasscodeOverlayVisible()
                    || VoIPFragment.getInstance() != null
                    || MirrlyMasqueSetupSheet.isShowing()
                    || (activity.getActionBarLayout() != null
                        && activity.getActionBarLayout().getLastFragment() instanceof MirrlyOnboardingActivity);
            if (blocked) {
                if (waitRetries++ < 20) {
                    scheduleLaunchCheck(activity, 350L);
                } else {
                    launchCheckTriggered = false;
                }
                return;
            }
            MirrlyCrashReport pending = MirrlyCrashReportManager.getPendingCrash(activity);
            if (pending == null) {
                launchCheckTriggered = false;
                return;
            }
            // Mark handled before inflating/showing so a crash inside the sheet cannot loop infinitely.
            MirrlyCrashReportManager.markPendingCrashHandled(activity, pending.id);
            show(activity, null, pending, false, null);
        }, delayMs);
    }

    public static void show(
            @Nullable Context context,
            @Nullable BaseFragment fragment,
            @NonNull MirrlyCrashReport report,
            boolean fromHistory,
            @Nullable Runnable onReportDeleted
    ) {
        Context ctx = context != null ? context : (fragment != null ? fragment.getParentActivity() : null);
        if (ctx == null) {
            return;
        }
        if (ctx instanceof Activity) {
            Activity act = (Activity) ctx;
            if (act.isFinishing() || act.isDestroyed()) {
                return;
            }
        }
        if (isShowing()) {
            return;
        }

        final Theme.ResourcesProvider resourcesProvider = fragment != null ? fragment.getResourceProvider() : null;
        final int dialogBg = Theme.getColor(Theme.key_dialogBackground, resourcesProvider);
        final boolean isDark = AndroidUtilities.computePerceivedBrightness(dialogBg) < 0.5f;
        final int redColor = Theme.getColor(Theme.key_text_RedBold, resourcesProvider);
        final int textPrimary = Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider);
        final int textMuted = Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider);
        final int accentColor = Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider);
        final int redFill = Theme.multAlpha(redColor, isDark ? 0.14f : 0.08f);
        final int redBorder = Theme.multAlpha(redColor, isDark ? 0.38f : 0.24f);
        final boolean isRtl = LocaleController.isRTL;

        ScrollView outerScroll = new ScrollView(ctx);
        outerScroll.setFillViewport(true);
        outerScroll.setVerticalScrollBarEnabled(false);
        outerScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(8), dp(18), dp(16));
        // Prevent EditText from grabbing focus and opening the keyboard automatically on sheet open.
        root.setFocusableInTouchMode(true);
        root.requestFocus();
        outerScroll.addView(root, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));

        // 1. Header with particles and interactive red emblem
        FrameLayout headerBox = new FrameLayout(ctx);
        headerBox.setClipChildren(false);
        headerBox.setClipToPadding(false);

        final StarParticlesView particles = MirrlyUiKit.createHeaderParticles(ctx, resourcesProvider, false);
        headerBox.addView(particles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 92, Gravity.CENTER));

        final FrameLayout emblem = new FrameLayout(ctx);
        GradientDrawable emblemBg = new GradientDrawable();
        emblemBg.setShape(GradientDrawable.OVAL);
        emblemBg.setColor(Theme.multAlpha(redColor, isDark ? 0.18f : 0.11f));
        emblemBg.setStroke(Math.max(1, dp(0.75f)), redBorder);
        emblem.setBackground(emblemBg);

        ImageView bugIcon = new ImageView(ctx);
        bugIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        bugIcon.setImageResource(R.drawable.mirrly_settings_bug);
        bugIcon.setColorFilter(new PorterDuffColorFilter(redColor, PorterDuff.Mode.SRC_IN));
        emblem.addView(bugIcon, LayoutHelper.createFrame(32, 32, Gravity.CENTER));

        ScaleStateListAnimator.apply(emblem, 0.08f, 1.4f);
        emblem.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            if (SharedConfig.animationsEnabled()) {
                particles.flingParticles(110f);
                v.animate().cancel();
                v.setScaleX(0.88f);
                v.setScaleY(0.88f);
                v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(420)
                        .setInterpolator(new OvershootInterpolator(2.2f))
                        .start();
            }
        });
        headerBox.addView(emblem, LayoutHelper.createFrame(64, 64, Gravity.CENTER));
        root.addView(headerBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 92, 0, 0, 0, 2));

        TextView titleView = new TextView(ctx);
        titleView.setText(LocaleController.getString(R.string.MirrlyCrashSheetTitle));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextColor(textPrimary);
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 4));

        TextView subtitleView = new TextView(ctx);
        subtitleView.setText(LocaleController.getString(R.string.MirrlyCrashSheetSubtitle));
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f);
        subtitleView.setGravity(Gravity.CENTER);
        subtitleView.setTextColor(textMuted);
        subtitleView.setLineSpacing(dp(2), 1.0f);
        root.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 8, 0, 8, 8));

        // Compact metadata pill: Java/Native Crash • HH:mm
        String kindLabel = LocaleController.getString(
                report.isNativeCrash() ? R.string.MirrlyCrashKindNative : R.string.MirrlyCrashKindJava
        );
        String timeLabel = formatLocalTime(report.timestampMs);
        TextView badgePill = new TextView(ctx);
        badgePill.setText(TextUtils.isEmpty(timeLabel) ? kindLabel : (kindLabel + " • " + timeLabel));
        badgePill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        badgePill.setTypeface(AndroidUtilities.bold());
        badgePill.setTextColor(redColor);
        badgePill.setSingleLine(true);
        badgePill.setPadding(dp(11), dp(4), dp(11), dp(4));
        badgePill.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, redFill, redBorder, resourcesProvider, false));
        root.addView(badgePill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 12));

        // 2. Exception overview card
        LinearLayout exCard = new LinearLayout(ctx);
        exCard.setOrientation(LinearLayout.VERTICAL);
        exCard.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, redFill, redBorder, resourcesProvider, false));
        exCard.setPadding(dp(14), dp(12), dp(14), dp(11));

        TextView exClassView = new TextView(ctx);
        exClassView.setText(report.getShortExceptionClass());
        exClassView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        exClassView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        exClassView.setTextColor(redColor);
        exClassView.setMaxLines(2);
        exClassView.setEllipsize(TextUtils.TruncateAt.END);
        exClassView.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        exCard.addView(exClassView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        if (!TextUtils.isEmpty(report.exceptionMessage)) {
            TextView exMsgView = new TextView(ctx);
            exMsgView.setText(report.exceptionMessage);
            exMsgView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f);
            exMsgView.setTextColor(textPrimary);
            exMsgView.setMaxLines(4);
            exMsgView.setEllipsize(TextUtils.TruncateAt.END);
            exMsgView.setLineSpacing(dp(2), 1.0f);
            exMsgView.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
            exCard.addView(exMsgView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 0));
        }

        if (!TextUtils.isEmpty(report.causeMessage)) {
            TextView causeView = new TextView(ctx);
            causeView.setText(LocaleController.formatString(R.string.MirrlyCrashCausePrefix, report.causeMessage));
            causeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
            causeView.setTypeface(Typeface.MONOSPACE);
            causeView.setTextColor(textMuted);
            causeView.setMaxLines(2);
            causeView.setEllipsize(TextUtils.TruncateAt.END);
            causeView.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
            exCard.addView(causeView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 5, 0, 0));
        }

        if (!TextUtils.isEmpty(report.suspectedPluginId)) {
            TextView pluginView = new TextView(ctx);
            pluginView.setText(LocaleController.formatString(R.string.MirrlyCrashPluginPrefix, report.suspectedPluginId));
            pluginView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
            pluginView.setTypeface(AndroidUtilities.bold());
            pluginView.setTextColor(redColor);
            pluginView.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
            exCard.addView(pluginView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 5, 0, 0));
        }

        TextView threadView = new TextView(ctx);
        threadView.setText(LocaleController.formatString(R.string.MirrlyCrashThreadPrefix, report.threadName));
        threadView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11f);
        threadView.setTypeface(Typeface.MONOSPACE);
        threadView.setTextColor(textMuted);
        threadView.setSingleLine(true);
        threadView.setEllipsize(TextUtils.TruncateAt.END);
        threadView.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        exCard.addView(threadView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 6, 0, 0));

        // Subtle privacy reassurance line
        LinearLayout privacyRow = new LinearLayout(ctx);
        privacyRow.setOrientation(LinearLayout.HORIZONTAL);
        privacyRow.setGravity(Gravity.CENTER_VERTICAL);
        ImageView shieldIcon = new ImageView(ctx);
        shieldIcon.setImageResource(R.drawable.outline_shield_check);
        shieldIcon.setColorFilter(new PorterDuffColorFilter(textMuted, PorterDuff.Mode.SRC_IN));
        TextView privacyText = new TextView(ctx);
        privacyText.setText(LocaleController.getString(R.string.MirrlyCrashPrivacyNote));
        privacyText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        privacyText.setTextColor(textMuted);
        privacyText.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        if (isRtl) {
            privacyRow.addView(privacyText, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 6, 0));
            privacyRow.addView(shieldIcon, LayoutHelper.createLinear(14, 14));
        } else {
            privacyRow.addView(shieldIcon, LayoutHelper.createLinear(14, 14, 0, 0, 6, 0));
            privacyRow.addView(privacyText, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        }
        exCard.addView(privacyRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 8, 0, 0));

        root.addView(exCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        // 3. Compact Environment Card (4 clean rows)
        LinearLayout envCard = new LinearLayout(ctx);
        envCard.setOrientation(LinearLayout.VERTICAL);
        envCard.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider, false));
        envCard.setPadding(dp(14), dp(10), dp(14), dp(10));

        addKeyValueRow(envCard, ctx, LocaleController.getString(R.string.MirrlyCrashEnvApp),
                report.appVersion + " (" + report.buildType + ")", textMuted, textPrimary, isRtl, true);
        addKeyValueRow(envCard, ctx, LocaleController.getString(R.string.MirrlyCrashEnvDevice),
                report.deviceName, textMuted, textPrimary, isRtl, true);
        addKeyValueRow(envCard, ctx, LocaleController.getString(R.string.MirrlyCrashEnvSystem),
                "Android " + report.androidVersion + " (API " + report.androidSdk + ") • " + report.abi,
                textMuted, textPrimary, isRtl, true);
        addKeyValueRow(envCard, ctx, LocaleController.getString(R.string.MirrlyCrashEnvNetwork),
                report.transportMode + " • " + report.autoPilotMode, textMuted, textPrimary, isRtl, false);

        root.addView(envCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        // 4. Optional user note input
        LinearLayout noteCard = new LinearLayout(ctx);
        noteCard.setOrientation(LinearLayout.VERTICAL);
        noteCard.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider, false));
        noteCard.setPadding(dp(14), dp(10), dp(14), dp(10));

        final EditTextBoldCursor commentInput = new EditTextBoldCursor(ctx);
        commentInput.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f);
        commentInput.setTextColor(textPrimary);
        commentInput.setHintTextColor(textMuted);
        commentInput.setCursorColor(accentColor);
        commentInput.setCursorSize(dp(18));
        commentInput.setCursorWidth(1.5f);
        commentInput.setBackground(null);
        commentInput.setMinLines(2);
        commentInput.setMaxLines(4);
        commentInput.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        commentInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        commentInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(1000)});
        commentInput.setGravity((isRtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.TOP);
        commentInput.setHint(LocaleController.getString(R.string.MirrlyCrashCommentHint));
        noteCard.addView(commentInput, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        root.addView(noteCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        // 5. Expandable Stack Trace Accordion
        int lineCount = report.getStackTraceLineCount();
        String stackText = TextUtils.isEmpty(report.stackTrace) ? "—" : report.stackTrace;
        root.addView(
                buildCodeAccordion(
                        ctx,
                        resourcesProvider,
                        LocaleController.getString(R.string.MirrlyCrashStackTraceTitle),
                        LocaleController.formatPluralString("MirrlyCrashLines", lineCount),
                        stackText,
                        210,
                        isDark,
                        isRtl,
                        textPrimary,
                        textMuted
                ),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, report.recentBreadcrumbs.isEmpty() ? 14 : 8)
        );

        // 6. Expandable Recent Breadcrumbs Accordion
        if (!report.recentBreadcrumbs.isEmpty()) {
            StringBuilder logsSb = new StringBuilder();
            for (int i = 0; i < report.recentBreadcrumbs.size(); i++) {
                if (i > 0) {
                    logsSb.append('\n');
                }
                logsSb.append(report.recentBreadcrumbs.get(i));
            }
            root.addView(
                    buildCodeAccordion(
                            ctx,
                            resourcesProvider,
                            LocaleController.getString(R.string.MirrlyCrashRecentLogsTitle),
                            LocaleController.formatPluralString("MirrlyCrashEvents", report.recentBreadcrumbs.size()),
                            logsSb.toString(),
                            180,
                            isDark,
                            isRtl,
                            textPrimary,
                            textMuted
                    ),
                    LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14)
            );
        }

        // Create Frosted BottomSheet early so button listeners can use it cleanly
        final BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(ctx, true, resourcesProvider, outerScroll);
        sheet.setApplyBottomPadding(false);
        sheet.smoothKeyboardAnimationEnabled = true;

        // 7. Primary CTA: One-tap pre-filled GitHub Issue
        ButtonWithCounterView sendBtn = MirrlyUiKit.createFlickerButton(ctx, resourcesProvider, true);
        sendBtn.setText(LocaleController.getString(R.string.MirrlyCrashSendGithubBtn), false);
        sendBtn.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            String userNote = commentInput.getText() != null ? commentInput.getText().toString() : "";
            MirrlyFeedbackHelper.IssueLinkResult issue = report.buildGitHubIssue(userNote);
            AndroidUtilities.hideKeyboard(commentInput);
            if (issue.bodyTruncatedForUrl) {
                AndroidUtilities.addToClipboard(issue.fullMarkdownBody);
                BulletinFactory.global().createSimpleBulletin(
                        R.raw.copy,
                        LocaleController.getString(R.string.MirrlyCrashTruncatedToast)
                ).show();
            }
            sheet.dismiss();
            try {
                Browser.openUrl(ctx, issue.url);
            } catch (Throwable e) {
                try {
                    Intent fallback = new Intent(Intent.ACTION_VIEW, Uri.parse(issue.url));
                    fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(fallback);
                } catch (Throwable ignore) {
                    AndroidUtilities.addToClipboard(issue.fullMarkdownBody);
                    BulletinFactory.global().createSimpleBulletin(
                            R.raw.copy,
                            LocaleController.getString(R.string.MirrlyCrashCopiedToast)
                    ).show();
                }
            }
        });
        root.addView(sendBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 8));

        // 8. Secondary Actions Row: Copy & Share .log file
        LinearLayout secondaryRow = new LinearLayout(ctx);
        secondaryRow.setOrientation(LinearLayout.HORIZONTAL);

        ButtonWithCounterView copyBtn = new ButtonWithCounterView(ctx, false, resourcesProvider);
        copyBtn.setRound();
        copyBtn.setNeutral();
        copyBtn.setText(LocaleController.getString(R.string.MirrlyCrashCopyBtn), false);
        copyBtn.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            String userNote = commentInput.getText() != null ? commentInput.getText().toString() : "";
            String md = report.toMarkdown(userNote);
            MirrlyUiKit.copyTextWithBulletin(
                    fragment,
                    md,
                    LocaleController.getString(R.string.MirrlyCrashCopiedToast),
                    sheet,
                    resourcesProvider
            );
        });

        ButtonWithCounterView shareFileBtn = new ButtonWithCounterView(ctx, false, resourcesProvider);
        shareFileBtn.setRound();
        shareFileBtn.setNeutral();
        shareFileBtn.setText(LocaleController.getString(R.string.MirrlyCrashShareFileBtn), false);
        shareFileBtn.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            String userNote = commentInput.getText() != null ? commentInput.getText().toString() : "";
            boolean shared = MirrlyCrashReportManager.shareReportFile(ctx, report, userNote);
            if (!shared) {
                BotWebViewVibrationEffect.APP_ERROR.vibrate();
                AndroidUtilities.shakeViewSpring(shareFileBtn, -3);
                BulletinFactory.of(sheet.getContainer(), resourcesProvider)
                        .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.MirrlyCrashExportError))
                        .show();
            }
        });

        if (isRtl) {
            secondaryRow.addView(shareFileBtn, LayoutHelper.createLinear(0, 44, 1f, 0, 0, 4, 0));
            secondaryRow.addView(copyBtn, LayoutHelper.createLinear(0, 44, 1f, 4, 0, 0, 0));
        } else {
            secondaryRow.addView(copyBtn, LayoutHelper.createLinear(0, 44, 1f, 0, 0, 4, 0));
            secondaryRow.addView(shareFileBtn, LayoutHelper.createLinear(0, 44, 1f, 4, 0, 0, 0));
        }
        root.addView(secondaryRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44, 0, 0, 0, 6));

        // 9. Bottom dismiss / optional delete row
        LinearLayout bottomRow = new LinearLayout(ctx);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        bottomRow.setGravity(Gravity.CENTER);

        TextView closeBtn = new TextView(ctx);
        closeBtn.setText(LocaleController.getString(R.string.MirrlyCrashDismissBtn));
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f);
        closeBtn.setTypeface(AndroidUtilities.bold());
        closeBtn.setTextColor(textMuted);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setPadding(dp(18), dp(10), dp(18), dp(10));
        closeBtn.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector, resourcesProvider), Theme.RIPPLE_MASK_ROUNDRECT_6DP));
        ScaleStateListAnimator.apply(closeBtn, 0.04f, 1.3f);
        closeBtn.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            AndroidUtilities.hideKeyboard(commentInput);
            sheet.dismiss();
        });

        if (fromHistory) {
            TextView deleteBtn = new TextView(ctx);
            deleteBtn.setText(LocaleController.getString(R.string.MirrlyCrashDeleteBtn));
            deleteBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f);
            deleteBtn.setTypeface(AndroidUtilities.bold());
            deleteBtn.setTextColor(redColor);
            deleteBtn.setGravity(Gravity.CENTER);
            deleteBtn.setPadding(dp(18), dp(10), dp(18), dp(10));
            deleteBtn.setBackground(Theme.createSelectorDrawable(Theme.multAlpha(redColor, 0.12f), Theme.RIPPLE_MASK_ROUNDRECT_6DP));
            ScaleStateListAnimator.apply(deleteBtn, 0.04f, 1.3f);
            deleteBtn.setOnClickListener(v -> {
                MirrlyHaptics.performKeyboardTap(v);
                MirrlyCrashReportManager.deleteSavedCrashReports(ctx);
                if (onReportDeleted != null) {
                    onReportDeleted.run();
                }
                AndroidUtilities.hideKeyboard(commentInput);
                sheet.dismiss();
                BulletinFactory factory = fragment != null ? BulletinFactory.of(fragment) : BulletinFactory.global();
                factory.createSimpleBulletin(R.raw.ic_delete, LocaleController.getString(R.string.MirrlyCrashDeletedToast)).show();
            });
            if (isRtl) {
                bottomRow.addView(deleteBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 8, 0));
                bottomRow.addView(closeBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 8, 0, 0, 0));
            } else {
                bottomRow.addView(closeBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 8, 0));
                bottomRow.addView(deleteBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 8, 0, 0, 0));
            }
        } else {
            bottomRow.addView(closeBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        }
        root.addView(bottomRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        activeSheetRef = new WeakReference<>(sheet);
        sheet.setOnDismissListener(d -> {
            AndroidUtilities.hideKeyboard(commentInput);
            BottomSheet cur = activeSheetRef != null ? activeSheetRef.get() : null;
            if (cur == sheet) {
                activeSheetRef = null;
            }
        });

        if (fragment != null) {
            fragment.showDialog(sheet);
        } else {
            sheet.show();
        }
    }

    private static void addKeyValueRow(
            @NonNull LinearLayout parent,
            @NonNull Context ctx,
            @NonNull String label,
            @NonNull String value,
            int labelColor,
            int valueColor,
            boolean isRtl,
            boolean divider
    ) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(3), 0, dp(divider ? 6 : 3));

        TextView labelView = new TextView(ctx);
        labelView.setText(label);
        labelView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.2f);
        labelView.setTextColor(labelColor);
        labelView.setSingleLine(true);

        TextView valueView = new TextView(ctx);
        valueView.setText(value);
        valueView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.2f);
        valueView.setTypeface(Typeface.MONOSPACE);
        valueView.setTextColor(valueColor);
        valueView.setSingleLine(true);
        valueView.setEllipsize(TextUtils.TruncateAt.END);
        valueView.setGravity(isRtl ? Gravity.LEFT : Gravity.RIGHT);

        if (isRtl) {
            row.addView(valueView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 10, 0));
            row.addView(labelView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        } else {
            row.addView(labelView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 10, 0));
            row.addView(valueView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        }
        parent.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    @NonNull
    private static View buildCodeAccordion(
            @NonNull Context ctx,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull String title,
            @NonNull String countLabel,
            @NonNull String codeText,
            int maxBodyHeightDp,
            boolean isDark,
            boolean isRtl,
            int textPrimary,
            int textMuted
    ) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider, false));

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(14), dp(11), dp(12), dp(11));
        header.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector, resourcesProvider), Theme.RIPPLE_MASK_ROUNDRECT_6DP));

        LinearLayout headerTitles = new LinearLayout(ctx);
        headerTitles.setOrientation(LinearLayout.VERTICAL);

        TextView titleView = new TextView(ctx);
        titleView.setText(title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(textPrimary);
        titleView.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        headerTitles.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView countView = new TextView(ctx);
        countView.setText(countLabel);
        countView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        countView.setTextColor(textMuted);
        countView.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        headerTitles.addView(countView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 1, 0, 0));

        ImageView chevron = new ImageView(ctx);
        chevron.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        chevron.setImageResource(R.drawable.arrow_more);
        chevron.setColorFilter(new PorterDuffColorFilter(textMuted, PorterDuff.Mode.SRC_IN));

        if (isRtl) {
            header.addView(chevron, LayoutHelper.createLinear(20, 20, 0, 0, 10, 0));
            header.addView(headerTitles, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        } else {
            header.addView(headerTitles, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 10, 0));
            header.addView(chevron, LayoutHelper.createLinear(20, 20));
        }
        card.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Code body container (collapsed by default)
        final FrameLayout bodyWrap = new FrameLayout(ctx);
        bodyWrap.setVisibility(View.GONE);
        bodyWrap.setPadding(dp(10), 0, dp(10), dp(10));

        GradientDrawable codeBg = new GradientDrawable();
        codeBg.setCornerRadius(dp(10));
        int baseBg = Theme.getColor(Theme.key_dialogBackground, resourcesProvider);
        codeBg.setColor(ColorUtils.blendARGB(baseBg, isDark ? 0xFF000000 : 0xFF101820, isDark ? 0.45f : 0.05f));
        codeBg.setStroke(Math.max(1, Math.round(dpf2(0.5f))), MirrlyUiKit.resolveSurfaceHairlineColor(resourcesProvider));

        ScrollView codeVerticalScroll = new ScrollView(ctx) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int maxH = dp(maxBodyHeightDp);
                int hMode = MeasureSpec.getMode(heightMeasureSpec);
                int hSize = MeasureSpec.getSize(heightMeasureSpec);
                int constrained = (hMode == MeasureSpec.UNSPECIFIED || hSize > maxH)
                        ? MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST)
                        : heightMeasureSpec;
                super.onMeasure(widthMeasureSpec, constrained);
            }
        };
        codeVerticalScroll.setBackground(codeBg);
        codeVerticalScroll.setVerticalScrollBarEnabled(true);
        codeVerticalScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        attachNestedScrollGuard(codeVerticalScroll);

        HorizontalScrollView codeHorizontalScroll = new HorizontalScrollView(ctx);
        codeHorizontalScroll.setHorizontalScrollBarEnabled(true);
        codeHorizontalScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        attachNestedScrollGuard(codeHorizontalScroll);

        TextView codeView = new TextView(ctx);
        codeView.setText(codeText);
        codeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10.5f);
        codeView.setTypeface(Typeface.MONOSPACE);
        codeView.setTextColor(ColorUtils.setAlphaComponent(textPrimary, isDark ? 230 : 225));
        codeView.setLineSpacing(dp(2), 1.0f);
        codeView.setTextIsSelectable(true);
        codeView.setPadding(dp(10), dp(8), dp(10), dp(8));

        codeHorizontalScroll.addView(codeView, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        codeVerticalScroll.addView(codeHorizontalScroll, new ScrollView.LayoutParams(ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        bodyWrap.addView(codeVerticalScroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        card.addView(bodyWrap, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final boolean[] expanded = new boolean[]{false};
        final ValueAnimator[] chevronAnim = new ValueAnimator[1];
        header.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            expanded[0] = !expanded[0];
            bodyWrap.setVisibility(expanded[0] ? View.VISIBLE : View.GONE);
            if (chevronAnim[0] != null) {
                chevronAnim[0].cancel();
            }
            if (SharedConfig.animationsEnabled()) {
                float startRot = chevron.getRotation();
                float endRot = expanded[0] ? 180f : 0f;
                ValueAnimator anim = ValueAnimator.ofFloat(startRot, endRot);
                anim.setDuration(240);
                anim.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
                anim.addUpdateListener(a -> chevron.setRotation((float) a.getAnimatedValue()));
                chevronAnim[0] = anim;
                anim.start();
            } else {
                chevron.setRotation(expanded[0] ? 180f : 0f);
            }
        });

        return card;
    }

    /**
     * Prevents parent BottomSheet drag interception or outer ScrollView hijacking
     * while the user scrolls vertically or horizontally inside a monospace log block.
     */
    private static void attachNestedScrollGuard(@NonNull View scrollView) {
        scrollView.setOnTouchListener((v, event) -> {
            if (v.getParent() != null) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                    case MotionEvent.ACTION_MOVE:
                        v.getParent().requestDisallowInterceptTouchEvent(true);
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.getParent().requestDisallowInterceptTouchEvent(false);
                        break;
                }
            }
            return false;
        });
    }

    @NonNull
    private static String formatLocalTime(long timestampMs) {
        if (timestampMs <= 0L) {
            return "";
        }
        try {
            SimpleDateFormat fmt = new SimpleDateFormat("HH:mm", Locale.getDefault());
            return fmt.format(new Date(timestampMs));
        } catch (Throwable ignore) {
            return "";
        }
    }
}
