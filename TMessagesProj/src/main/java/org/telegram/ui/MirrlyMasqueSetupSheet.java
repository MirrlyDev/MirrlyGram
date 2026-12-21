package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.masque.MasqueIdentityStore;
import org.telegram.messenger.mirrly.masque.MasqueNativeEngine;
import org.telegram.messenger.mirrly.masque.MasqueProxyController;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.CheckBoxCell;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Premium.StarParticlesView;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.lang.ref.WeakReference;
import java.util.Locale;

/**
 * Interactive frosted-glass onboarding and re-registration sheet for anonymous
 * Cloudflare WARP (MASQUE Connect-IP) device enrollment.
 */
public final class MirrlyMasqueSetupSheet {

    private static WeakReference<BottomSheet> activeSheetRef;
    private static boolean launchCheckTriggered;

    private MirrlyMasqueSetupSheet() {
    }

    public static boolean isShowing() {
        BottomSheet existing = activeSheetRef != null ? activeSheetRef.get() : null;
        return existing != null && existing.isShowing();
    }

    public static void maybeShowOnLaunch(@Nullable Activity activity) {
        if (activity == null || activity.isFinishing() || launchCheckTriggered) {
            return;
        }
        if (MirrlyCrashReportSheet.isShowing()
                || org.telegram.messenger.mirrly.crash.MirrlyCrashReportManager.hasPendingCrash()) {
            return;
        }
        launchCheckTriggered = true;
        MasqueProxyController.checkNeedsLaunchSetupAsync(activity, () -> {
            if (!activity.isFinishing()) {
                show(activity, null, false);
            }
        });
    }

    public static void show(@Nullable Context context, @Nullable BaseFragment fragment, boolean forceReregister) {
        Context ctx = context != null ? context : (fragment != null ? fragment.getParentActivity() : null);
        if (ctx == null) {
            return;
        }
        BottomSheet existing = activeSheetRef != null ? activeSheetRef.get() : null;
        if (existing != null && existing.isShowing()) {
            return;
        }

        final Theme.ResourcesProvider resourcesProvider = fragment != null ? fragment.getResourceProvider() : null;

        ScrollView scrollView = new ScrollView(ctx);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(12), dp(20), dp(18));
        scrollView.addView(root, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));

        // 1. Header particles + RLottie hero emblem
        FrameLayout headerBox = new FrameLayout(ctx);
        headerBox.setClipChildren(false);
        headerBox.setClipToPadding(false);

        final StarParticlesView particles = MirrlyUiKit.createHeaderParticles(ctx, resourcesProvider, false);
        headerBox.addView(particles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 90, Gravity.CENTER));

        final RLottieImageView iconView = new RLottieImageView(ctx);
        iconView.setAutoRepeat(true);
        iconView.setAnimation(R.raw.utyan_call, 70, 70);
        iconView.playAnimation();
        ScaleStateListAnimator.apply(iconView);
        iconView.setOnClickListener(v -> {
            AndroidUtilities.vibrate(iconView);
            iconView.playAnimation();
            particles.flingParticles(110f);
            iconView.animate().cancel();
            iconView.setScaleX(0.88f);
            iconView.setScaleY(0.88f);
            iconView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(420)
                    .setInterpolator(new OvershootInterpolator(2.2f))
                    .start();
        });
        headerBox.addView(iconView, LayoutHelper.createFrame(70, 70, Gravity.CENTER));
        root.addView(headerBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 90, 0, 0, 0, 2));

        TextView titleView = new TextView(ctx);
        titleView.setText(LocaleController.getString(R.string.MirrlyMasqueSetupTitle));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19.5f);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // 2. Live enrollment progress card
        LinearLayout statusCard = createSurfaceCard(ctx, resourcesProvider);
        statusCard.setPadding(dp(14), dp(12), dp(14), dp(12));

        LinearLayout stageRow = new LinearLayout(ctx);
        stageRow.setOrientation(LinearLayout.HORIZONTAL);
        stageRow.setGravity(Gravity.CENTER_VERTICAL);

        final AnimatedTextView stageView = new AnimatedTextView(ctx, true, true, true);
        stageView.setAnimationProperties(0.35f, 0, 220, CubicBezierInterpolator.EASE_OUT_QUINT);
        stageView.setTextSize(dp(14.5f));
        stageView.setTypeface(AndroidUtilities.bold());
        stageView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        stageView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));

        final AnimatedTextView pctView = new AnimatedTextView(ctx, true, true, true);
        pctView.setAnimationProperties(0.35f, 0, 200, CubicBezierInterpolator.EASE_OUT_QUINT);
        pctView.setTextSize(dp(14));
        pctView.setTypeface(AndroidUtilities.bold());
        pctView.setGravity(LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT);
        pctView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider));

        if (LocaleController.isRTL) {
            stageRow.addView(pctView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 22, Gravity.CENTER_VERTICAL, 0, 0, 10, 0));
            stageRow.addView(stageView, LayoutHelper.createLinear(0, 22, 1f, Gravity.CENTER_VERTICAL));
        } else {
            stageRow.addView(stageView, LayoutHelper.createLinear(0, 22, 1f, Gravity.CENTER_VERTICAL, 0, 0, 10, 0));
            stageRow.addView(pctView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 22, Gravity.CENTER_VERTICAL));
        }
        statusCard.addView(stageRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        final SmoothProgressBar progressBar = new SmoothProgressBar(ctx, resourcesProvider);
        statusCard.addView(progressBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 6, 0, 0, 0, 4));

        final TextView readyDetailsView = new TextView(ctx);
        readyDetailsView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        readyDetailsView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        readyDetailsView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        readyDetailsView.setVisibility(View.GONE);
        statusCard.addView(readyDetailsView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 0));

        final TextView errorDetailsView = new TextView(ctx);
        errorDetailsView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.8f);
        errorDetailsView.setTextColor(Theme.getColor(Theme.key_text_RedBold, resourcesProvider));
        errorDetailsView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        errorDetailsView.setVisibility(View.GONE);
        statusCard.addView(errorDetailsView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 6, 0, 0));

        root.addView(statusCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        // 3. Routing quick switches right during setup
        LinearLayout switchesCard = createSurfaceCard(ctx, resourcesProvider);
        switchesCard.setPadding(dp(4), dp(4), dp(4), dp(4));

        TextView switchHint = new TextView(ctx);
        switchHint.setText(LocaleController.getString(R.string.MirrlyMasqueSetupSwitchHint));
        switchHint.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        switchHint.setTypeface(AndroidUtilities.bold());
        switchHint.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        switchHint.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        switchHint.setPadding(dp(12), dp(8), dp(12), dp(4));
        switchesCard.addView(switchHint, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final CheckBoxCell miniAppsToggle = new CheckBoxCell(ctx, 4, 21, resourcesProvider);
        miniAppsToggle.setText(LocaleController.getString(R.string.MirrlyCallsMiniAppsToggle), "", MirrlyConfig.isMiniAppsProxyEnabled(), true);
        miniAppsToggle.setOnClickListener(v -> {
            boolean next = !miniAppsToggle.isChecked();
            miniAppsToggle.setChecked(next, true);
            MirrlyConfig.setMiniAppsProxyEnabled(next);
        });
        switchesCard.addView(miniAppsToggle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46));

        final CheckBoxCell dismissLaunchToggle = new CheckBoxCell(ctx, 4, 21, resourcesProvider);
        dismissLaunchToggle.setText(LocaleController.getString(R.string.MirrlyMasqueSetupDontRemind), "", MirrlyConfig.isMasqueSetupDismissed(), false);
        dismissLaunchToggle.setOnClickListener(v -> {
            boolean next = !dismissLaunchToggle.isChecked();
            dismissLaunchToggle.setChecked(next, true);
            MirrlyConfig.setMasqueSetupDismissed(next);
        });
        switchesCard.addView(dismissLaunchToggle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46));

        root.addView(switchesCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        // 4. Concise Explanation + Disclaimer card
        LinearLayout infoCard = createSurfaceCard(ctx, resourcesProvider);
        infoCard.setPadding(dp(14), dp(11), dp(14), dp(11));

        TextView explainTitle = new TextView(ctx);
        explainTitle.setText(LocaleController.getString(R.string.MirrlyMasqueExplainTitle));
        explainTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        explainTitle.setTypeface(AndroidUtilities.bold());
        explainTitle.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        explainTitle.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        infoCard.addView(explainTitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 4));

        TextView explainBody = new TextView(ctx);
        explainBody.setText(LocaleController.getString(R.string.MirrlyMasqueExplainBody));
        explainBody.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        explainBody.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        explainBody.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        infoCard.addView(explainBody, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        TextView disclaimerView = new TextView(ctx);
        disclaimerView.setText(LocaleController.getString(R.string.MirrlyMasqueDisclaimer));
        disclaimerView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.8f);
        disclaimerView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        disclaimerView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        infoCard.addView(disclaimerView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        root.addView(infoCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        // 5. Action buttons
        final BottomSheet[] sheetHolder = new BottomSheet[1];

        final ButtonWithCounterView fallbackH2Btn = new ButtonWithCounterView(ctx, resourcesProvider).setRound().setNeutral();
        fallbackH2Btn.setText(LocaleController.getString(R.string.MirrlyMasqueSetupRetryH2), false);
        fallbackH2Btn.setVisibility(View.GONE);
        root.addView(fallbackH2Btn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 0, 0, 0, 8));

        final ButtonWithCounterView primaryBtn = MirrlyUiKit.createFlickerButton(ctx, resourcesProvider, false);
        root.addView(primaryBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        final boolean[] autoFinished = new boolean[1];
        final boolean[] awaitingForceStart = new boolean[]{forceReregister};
        final Runnable bindState = () -> {
            if (sheetHolder[0] != null && !sheetHolder[0].isShowing()) {
                return;
            }
            boolean nativeLoaded = MasqueNativeEngine.isLibraryLoaded();
            boolean registering = MasqueProxyController.isRegistering();
            int percent = MasqueProxyController.getRegistrationPercent();
            String stage = MasqueProxyController.getRegistrationStage();
            String error = MasqueProxyController.getRegistrationError();
            if (registering || !TextUtils.isEmpty(error)) {
                awaitingForceStart[0] = false;
            }
            MasqueIdentityStore.StoredIdentitySummary idSummary = MasqueIdentityStore.loadSummaryNonBlocking(ctx);
            boolean hasId = !awaitingForceStart[0]
                    && idSummary != null
                    && !TextUtils.isEmpty(idSummary.deviceId)
                    && (!forceReregister || (!registering && TextUtils.isEmpty(error) && percent >= 100));

            if (!nativeLoaded) {
                stageView.setText(LocaleController.getString(R.string.MirrlyMasqueStageFailed), true);
                pctView.setText("", true);
                progressBar.setProgress(0f, true);
                progressBar.setError(true);
                errorDetailsView.setText(LocaleController.getString(R.string.MirrlyMasqueErrorNative));
                errorDetailsView.setVisibility(View.VISIBLE);
                readyDetailsView.setVisibility(View.GONE);
                fallbackH2Btn.setVisibility(View.GONE);
                primaryBtn.setText(LocaleController.getString(R.string.OK), false);
                primaryBtn.setOnClickListener(v -> {
                    if (sheetHolder[0] != null) sheetHolder[0].dismiss();
                });
                return;
            }

            if (!registering && !TextUtils.isEmpty(error)) {
                stageView.setText(LocaleController.getString(R.string.MirrlyMasqueStageFailed), true);
                pctView.setText("", true);
                progressBar.setProgress(0.15f, true);
                progressBar.setError(true);
                errorDetailsView.setText(LocaleController.getString(R.string.MirrlyMasqueErrorNetwork) + "\n(" + error + ")");
                errorDetailsView.setVisibility(View.VISIBLE);
                readyDetailsView.setVisibility(View.GONE);
                fallbackH2Btn.setVisibility(View.VISIBLE);
                fallbackH2Btn.setOnClickListener(v -> {
                    awaitingForceStart[0] = true;
                    MirrlyConfig.setMasqueTransportPolicy(MirrlyConfig.MASQUE_TRANSPORT_HTTP2);
                    MirrlyConfig.setMasqueIpPolicy(MirrlyConfig.MASQUE_IP_PREFER_IPV4);
                    MasqueProxyController.startRegistrationAsync(ctx, forceReregister);
                });
                primaryBtn.setText(LocaleController.getString(R.string.MirrlyMasqueBtnRetry), false);
                primaryBtn.setOnClickListener(v -> {
                    awaitingForceStart[0] = true;
                    MasqueProxyController.startRegistrationAsync(ctx, forceReregister);
                });
                return;
            }

            if (hasId && !registering) {
                progressBar.setError(false);
                progressBar.setProgress(1f, true);
                stageView.setText(LocaleController.getString(R.string.MirrlyMasqueStageDone), true);
                pctView.setText("100%", true);
                errorDetailsView.setVisibility(View.GONE);
                fallbackH2Btn.setVisibility(View.GONE);

                if (idSummary != null) {
                    String vips = (!TextUtils.isEmpty(idSummary.ipv4) ? idSummary.ipv4 : "-")
                            + " / "
                            + (!TextUtils.isEmpty(idSummary.ipv6) ? idSummary.ipv6 : "-");
                    readyDetailsView.setText(
                            idSummary.getRedactedDeviceId() + " • "
                                    + LocaleController.formatString(R.string.MirrlyMasqueSetupReadyCard, vips)
                    );
                    readyDetailsView.setVisibility(View.VISIBLE);
                }
                if (!autoFinished[0]) {
                    autoFinished[0] = true;
                    particles.flingParticles(120f);
                }
                primaryBtn.setText(LocaleController.getString(R.string.OK), false);
                primaryBtn.setOnClickListener(v -> {
                    if (sheetHolder[0] != null) sheetHolder[0].dismiss();
                });
                return;
            }

            // Actively registering
            int effectivePct = awaitingForceStart[0] ? 10 : Math.max(5, percent);
            progressBar.setError(false);
            progressBar.setProgress(Math.max(0.08f, Math.min(0.95f, effectivePct / 100f)), true);
            stageView.setText(resolveStageLabel(stage, effectivePct), true);
            pctView.setText(String.format(Locale.US, "%d%%", effectivePct), true);
            errorDetailsView.setVisibility(View.GONE);
            readyDetailsView.setVisibility(View.GONE);
            fallbackH2Btn.setVisibility(View.GONE);

            primaryBtn.setText(LocaleController.getString(R.string.MirrlyMasqueBtnContinueBg), false);
            primaryBtn.setOnClickListener(v -> {
                if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            });
        };

        final MasqueProxyController.StateListener listener = () -> AndroidUtilities.runOnUIThread(bindState);
        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(ctx, false, resourcesProvider, scrollView);
        sheetHolder[0] = sheet;
        activeSheetRef = new WeakReference<>(sheet);

        sheet.setOnShowListener(d -> {
            MasqueProxyController.addListener(listener);
            if (forceReregister || !MasqueIdentityStore.hasIdentityNonBlocking(ctx)) {
                MasqueProxyController.startRegistrationAsync(ctx, forceReregister);
            }
            bindState.run();
        });
        sheet.setOnDismissListener(d -> {
            MasqueProxyController.removeListener(listener);
            if (activeSheetRef != null && activeSheetRef.get() == sheet) {
                activeSheetRef.clear();
            }
        });

        bindState.run();
        if (fragment != null) {
            fragment.showDialog(sheet);
        } else {
            sheet.show();
        }
    }

    private static String resolveStageLabel(@Nullable String stage, int percent) {
        if (stage != null) {
            String low = stage.toLowerCase(Locale.US);
            if (low.contains("complete") || low.contains("done")) {
                return LocaleController.getString(R.string.MirrlyMasqueStageDone);
            }
            if (low.contains("save") || low.contains("finish") || low.contains("store")) {
                return LocaleController.getString(R.string.MirrlyMasqueStageFinish);
            }
            if (low.contains("enroll") || low.contains("register") || low.contains("masque")) {
                return LocaleController.getString(R.string.MirrlyMasqueStageEnroll);
            }
            if (low.contains("device") || low.contains("key")) {
                return LocaleController.getString(R.string.MirrlyMasqueStageDevice);
            }
        }
        if (percent >= 88) {
            return LocaleController.getString(R.string.MirrlyMasqueStageFinish);
        }
        if (percent >= 55) {
            return LocaleController.getString(R.string.MirrlyMasqueStageEnroll);
        }
        if (percent >= 25) {
            return LocaleController.getString(R.string.MirrlyMasqueStageDevice);
        }
        return LocaleController.getString(R.string.MirrlyMasqueStagePrepare);
    }

    private static LinearLayout createSurfaceCard(@NonNull Context ctx, @Nullable Theme.ResourcesProvider resourcesProvider) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider, false));
        return card;
    }

    private static final class SmoothProgressBar extends View {

        private final Theme.ResourcesProvider resourcesProvider;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private float progress = 0.08f;
        private boolean isError;
        private ValueAnimator animator;

        SmoothProgressBar(@NonNull Context context, @Nullable Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            updateColors();
        }

        void setError(boolean error) {
            if (this.isError != error) {
                this.isError = error;
                updateColors();
                invalidate();
            }
        }

        void setProgress(float target, boolean animated) {
            float clamped = Math.max(0f, Math.min(1f, target));
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            if (!animated) {
                progress = clamped;
                invalidate();
                return;
            }
            animator = ValueAnimator.ofFloat(progress, clamped);
            animator.addUpdateListener(anim -> {
                progress = (float) anim.getAnimatedValue();
                invalidate();
            });
            animator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            animator.setDuration(280);
            animator.start();
        }

        private void updateColors() {
            int accent = Theme.getColor(
                    isError ? Theme.key_text_RedBold : Theme.key_windowBackgroundWhiteBlueText4,
                    resourcesProvider
            );
            trackPaint.setColor(ColorUtils.setAlphaComponent(accent, 0x24));
            fillPaint.setColor(accent);
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float r = h / 2f;
            rect.set(0f, 0f, w, h);
            canvas.drawRoundRect(rect, r, r, trackPaint);

            float fillW = Math.max(h, w * progress);
            if (LocaleController.isRTL) {
                rect.set(w - fillW, 0f, w, h);
            } else {
                rect.set(0f, 0f, fillW, h);
            }
            canvas.drawRoundRect(rect, r, r, fillPaint);
        }
    }
}
