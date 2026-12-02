package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.masque.MasqueIdentityStore;
import org.telegram.messenger.mirrly.masque.MasqueNativeEngine;
import org.telegram.messenger.mirrly.masque.MasqueProxyController;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Premium.StarParticlesView;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.voip.CellFlickerDrawable;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

/**
 * Native Telegram frosted bottom sheet displaying first-run anonymous Cloudflare WARP (MASQUE)
 * device enrollment progress in percent with clear explanation and legal/safety disclaimer.
 */
public final class MirrlyMasqueSetupSheet {

    private static volatile boolean launchPromptShownThisSession;
    private static volatile @Nullable BottomSheet activeSheet;

    private MirrlyMasqueSetupSheet() {
    }

    public static void maybeShowOnLaunch(@Nullable Context context) {
        if (context == null || launchPromptShownThisSession || activeSheet != null) {
            return;
        }
        if (MirrlyConfig.isMasqueSetupDismissed() || MasqueIdentityStore.hasIdentityNonBlocking(context)) {
            return;
        }
        if (!MirrlyConfig.isVoipProxyEnabled() && !MirrlyConfig.isMiniAppsProxyEnabled()) {
            return;
        }
        MasqueProxyController.checkNeedsLaunchSetupAsync(context, () -> {
            if (!launchPromptShownThisSession && activeSheet == null) {
                launchPromptShownThisSession = true;
                show(context, null, false);
            }
        });
    }

    public static void show(
            @Nullable Context context,
            @Nullable BaseFragment fragment,
            boolean forceResetIdentity
    ) {
        if (context == null && fragment != null) {
            context = fragment.getParentActivity();
        }
        if (context == null) {
            return;
        }
        if (activeSheet != null && activeSheet.isShowing()) {
            return;
        }

        final Theme.ResourcesProvider resourcesProvider = fragment != null ? fragment.getResourceProvider() : null;
        final Context hostContext = context;

        ScrollView scrollWrapper = new ScrollView(hostContext);
        scrollWrapper.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(hostContext);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(10), dp(20), dp(18));
        scrollWrapper.addView(root, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));

        // 1. Hero Animation (Utyan Call + Particles)
        FrameLayout headerBox = new FrameLayout(hostContext);
        headerBox.setClipChildren(false);
        headerBox.setClipToPadding(false);

        final StarParticlesView particles = MirrlyUiKit.createHeaderParticles(hostContext, resourcesProvider, false);
        headerBox.addView(particles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 96, Gravity.CENTER));

        RLottieImageView iconView = new RLottieImageView(hostContext);
        iconView.setAutoRepeat(true);
        iconView.setAnimation(R.raw.utyan_call, 74, 74);
        iconView.playAnimation();
        ScaleStateListAnimator.apply(iconView);
        iconView.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(iconView);
            iconView.playAnimation();
            particles.flingParticles(110f);
            iconView.animate().cancel();
            iconView.setScaleX(0.90f);
            iconView.setScaleY(0.90f);
            iconView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(380)
                    .setInterpolator(new OvershootInterpolator(2.1f))
                    .start();
        });
        headerBox.addView(iconView, LayoutHelper.createFrame(74, 74, Gravity.CENTER));
        root.addView(headerBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 96, 0, 0, 0, 2));

        // 2. Title
        TextView titleView = new TextView(hostContext);
        titleView.setText(LocaleController.getString(R.string.MirrlyMasqueSetupTitle));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // 3. Progress Card (stage label + animated percentage + smooth flicker bar)
        LinearLayout progressCard = new LinearLayout(hostContext);
        progressCard.setOrientation(LinearLayout.VERTICAL);
        progressCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        progressCard.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider));

        LinearLayout statusRow = new LinearLayout(hostContext);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);

        AnimatedTextView stageView = new AnimatedTextView(hostContext, true, true, true);
        stageView.setAnimationProperties(0.35f, 0, 240, CubicBezierInterpolator.EASE_OUT_QUINT);
        stageView.setTextSize(dp(14));
        stageView.setTypeface(AndroidUtilities.bold());
        stageView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        stageView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

        AnimatedTextView percentView = new AnimatedTextView(hostContext, true, true, true);
        percentView.setAnimationProperties(0.45f, 0, 260, CubicBezierInterpolator.EASE_OUT_QUINT);
        percentView.setTextSize(dp(15));
        percentView.setTypeface(AndroidUtilities.bold());
        percentView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider));
        percentView.setGravity(LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT);

        if (LocaleController.isRTL) {
            statusRow.addView(percentView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 22, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
            statusRow.addView(stageView, LayoutHelper.createLinear(0, 22, 1f, Gravity.CENTER_VERTICAL));
        } else {
            statusRow.addView(stageView, LayoutHelper.createLinear(0, 22, 1f, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
            statusRow.addView(percentView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 22, Gravity.CENTER_VERTICAL));
        }
        progressCard.addView(statusRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        MasqueProgressBar progressBar = new MasqueProgressBar(hostContext, resourcesProvider);
        progressCard.addView(progressBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 10, 0, 0, 0, 0));

        TextView errorSubView = new TextView(hostContext);
        errorSubView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        errorSubView.setTextColor(Theme.getColor(Theme.key_text_RedBold, resourcesProvider));
        errorSubView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        errorSubView.setVisibility(View.GONE);
        progressCard.addView(errorSubView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 8, 0, 0));

        root.addView(progressCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // 4. Plain-language explanation card
        LinearLayout infoCard = new LinearLayout(hostContext);
        infoCard.setOrientation(LinearLayout.VERTICAL);
        infoCard.setPadding(dp(16), dp(12), dp(16), dp(12));
        infoCard.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider));

        TextView explainTitle = new TextView(hostContext);
        explainTitle.setText(LocaleController.getString(R.string.MirrlyMasqueExplainTitle));
        explainTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        explainTitle.setTypeface(AndroidUtilities.bold());
        explainTitle.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        explainTitle.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        infoCard.addView(explainTitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 4));

        TextView explainBody = new TextView(hostContext);
        explainBody.setText(LocaleController.getString(R.string.MirrlyMasqueExplainBody));
        explainBody.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        explainBody.setLineSpacing(dp(2), 1f);
        explainBody.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        explainBody.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        infoCard.addView(explainBody, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        root.addView(infoCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        // 5. Legal & safety disclaimer row
        LinearLayout disclaimerCard = new LinearLayout(hostContext);
        disclaimerCard.setOrientation(LinearLayout.HORIZONTAL);
        disclaimerCard.setGravity(Gravity.TOP);
        disclaimerCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        int accentTint = Theme.multAlpha(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider), 0.10f);
        disclaimerCard.setBackground(Theme.createRoundRectDrawable(dp(14), accentTint));

        ImageView infoIcon = new ImageView(hostContext);
        infoIcon.setImageResource(R.drawable.msg_info);
        infoIcon.setColorFilter(new PorterDuffColorFilter(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider), PorterDuff.Mode.MULTIPLY));

        TextView disclaimerText = new TextView(hostContext);
        disclaimerText.setText(LocaleController.getString(R.string.MirrlyMasqueDisclaimer));
        disclaimerText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        disclaimerText.setLineSpacing(dp(2), 1f);
        disclaimerText.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        disclaimerText.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

        if (LocaleController.isRTL) {
            disclaimerCard.addView(disclaimerText, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 10, 0));
            disclaimerCard.addView(infoIcon, LayoutHelper.createLinear(20, 20, Gravity.TOP, 0, 2, 0, 0));
        } else {
            disclaimerCard.addView(infoIcon, LayoutHelper.createLinear(20, 20, Gravity.TOP, 0, 2, 10, 0));
            disclaimerCard.addView(disclaimerText, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        }
        root.addView(disclaimerCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 16));

        // 6. Primary action button
        ButtonWithCounterView actionBtn = MirrlyUiKit.createFlickerButton(hostContext, resourcesProvider, true);
        actionBtn.setText(LocaleController.getString(R.string.MirrlyMasqueBtnContinueBg), false);
        root.addView(actionBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 0));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(hostContext, false, resourcesProvider, scrollWrapper);
        activeSheet = sheet;

        final boolean[] completedNotified = {false};
        final boolean[] errorNotified = {false};
        final Runnable renderState = () -> {
            if (!sheet.isShowing()) {
                return;
            }
            boolean hasId = MasqueIdentityStore.hasIdentity(hostContext);
            boolean registering = MasqueProxyController.isRegistering();
            int pct = hasId && !registering ? 100 : MasqueProxyController.getRegistrationPercent();
            String stage = MasqueProxyController.getRegistrationStage();
            String err = MasqueProxyController.getRegistrationError();

            if (!registering && !TextUtils.isEmpty(err) && !hasId) {
                stageView.setText(LocaleController.getString(R.string.MirrlyMasqueStageFailed), true);
                percentView.setText(pct + "%", true);
                percentView.setTextColor(Theme.getColor(Theme.key_text_RedBold, resourcesProvider));
                progressBar.setState(pct / 100f, MasqueProgressBar.MODE_ERROR);
                errorSubView.setText(formatFriendlyError(err));
                errorSubView.setVisibility(View.VISIBLE);
                actionBtn.setText(LocaleController.getString(R.string.MirrlyMasqueBtnRetry), true);
                if (!errorNotified[0]) {
                    errorNotified[0] = true;
                    AndroidUtilities.shakeViewSpring(progressCard, -4f);
                    org.telegram.messenger.BotWebViewVibrationEffect.APP_ERROR.vibrate();
                }
            } else if ((hasId && !registering) || pct >= 100) {
                errorNotified[0] = false;
                stageView.setText(LocaleController.getString(R.string.MirrlyMasqueStageDone), true);
                percentView.setText("100%", true);
                percentView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGreenText, resourcesProvider));
                progressBar.setState(1f, MasqueProgressBar.MODE_DONE);
                errorSubView.setVisibility(View.GONE);
                actionBtn.setText(LocaleController.getString(R.string.Done), true);
                if (!completedNotified[0]) {
                    completedNotified[0] = true;
                    AndroidUtilities.vibrateCursor(progressCard);
                    particles.flingParticles(135f);
                }
            } else {
                errorNotified[0] = false;
                completedNotified[0] = false;
                int safePct = Math.max(4, Math.min(99, pct));
                stageView.setText(resolveStageLabel(stage), true);
                percentView.setText(safePct + "%", true);
                percentView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider));
                progressBar.setState(safePct / 100f, MasqueProgressBar.MODE_PROGRESS);
                errorSubView.setVisibility(View.GONE);
                actionBtn.setText(LocaleController.getString(R.string.MirrlyMasqueBtnContinueBg), true);
            }
        };

        final MasqueProxyController.StateListener stateListener = renderState::run;

        actionBtn.setOnClickListener(v -> {
            boolean hasId = MasqueIdentityStore.hasIdentity(hostContext);
            boolean registering = MasqueProxyController.isRegistering();
            String err = MasqueProxyController.getRegistrationError();
            if (!registering && !hasId && !TextUtils.isEmpty(err)) {
                errorNotified[0] = false;
                AndroidUtilities.vibrateCursor(actionBtn);
                MasqueProxyController.startRegistrationAsync(hostContext, false);
                renderState.run();
                return;
            }
            MirrlyConfig.setMasqueSetupDismissed(true);
            sheet.dismiss();
        });

        sheet.setOnShowListener(d -> {
            MasqueProxyController.addListener(stateListener);
            renderState.run();
            if (forceResetIdentity || (!MasqueIdentityStore.hasIdentity(hostContext) && !MasqueProxyController.isRegistering())) {
                MasqueProxyController.startRegistrationAsync(hostContext, forceResetIdentity);
            }
        });
        sheet.setOnDismissListener(d -> {
            MasqueProxyController.removeListener(stateListener);
            if (MasqueIdentityStore.hasIdentity(hostContext)) {
                MirrlyConfig.setMasqueSetupDismissed(true);
            }
            if (activeSheet == sheet) {
                activeSheet = null;
            }
        });

        if (fragment != null) {
            fragment.showDialog(sheet);
        } else {
            sheet.show();
        }
    }

    @NonNull
    private static String resolveStageLabel(@Nullable String stage) {
        if ("registering_device".equals(stage)) {
            return LocaleController.getString(R.string.MirrlyMasqueStageDevice);
        }
        if ("enrolling_masque".equals(stage)) {
            return LocaleController.getString(R.string.MirrlyMasqueStageEnroll);
        }
        if ("finalizing_identity".equals(stage)) {
            return LocaleController.getString(R.string.MirrlyMasqueStageFinish);
        }
        if ("completed".equals(stage)) {
            return LocaleController.getString(R.string.MirrlyMasqueStageDone);
        }
        return LocaleController.getString(R.string.MirrlyMasqueStagePrepare);
    }

    @NonNull
    private static String formatFriendlyError(@NonNull String raw) {
        if ("native_library_not_loaded".equals(raw)) {
            return LocaleController.getString(R.string.MirrlyMasqueErrorNative);
        }
        return LocaleController.getString(R.string.MirrlyMasqueErrorNetwork);
    }

    private static final class MasqueProgressBar extends View {
        static final int MODE_PROGRESS = 0;
        static final int MODE_DONE = 1;
        static final int MODE_ERROR = 2;

        private final Theme.ResourcesProvider resourcesProvider;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF barRect = new RectF();
        private final Path clipPath = new Path();
        private final CellFlickerDrawable flickerDrawable;

        private float targetProgress = 0.04f;
        private float currentProgress = 0.04f;
        private int mode = MODE_PROGRESS;
        private @Nullable ValueAnimator progressAnimator;

        MasqueProgressBar(@NonNull Context context, @Nullable Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            this.flickerDrawable = new CellFlickerDrawable(34, 72, 140);
            this.flickerDrawable.drawFrame = false;
            this.flickerDrawable.repeatProgress = 2.6f;
            this.flickerDrawable.animationSpeedScale = 1.05f;
        }

        void setState(float progress, int newMode) {
            float clamped = Math.max(0.02f, Math.min(1f, progress));
            boolean modeChanged = this.mode != newMode;
            this.mode = newMode;
            if (Math.abs(clamped - targetProgress) > 0.005f) {
                targetProgress = clamped;
                if (progressAnimator != null) {
                    progressAnimator.cancel();
                }
                final float start = currentProgress;
                progressAnimator = ValueAnimator.ofFloat(start, targetProgress);
                progressAnimator.setDuration(360);
                progressAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
                progressAnimator.addUpdateListener(anim -> {
                    currentProgress = (float) anim.getAnimatedValue();
                    invalidate();
                });
                progressAnimator.start();
            } else if (modeChanged) {
                invalidate();
            }
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            flickerDrawable.setParentWidth(w);
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            float radius = h / 2f;
            int accentColor;
            if (mode == MODE_ERROR) {
                accentColor = Theme.getColor(Theme.key_text_RedBold, resourcesProvider);
            } else if (mode == MODE_DONE) {
                accentColor = Theme.getColor(Theme.key_windowBackgroundWhiteGreenText, resourcesProvider);
            } else {
                accentColor = Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider);
            }

            trackPaint.setColor(Theme.multAlpha(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider), 0.16f));
            barRect.set(0, 0, w, h);
            canvas.drawRoundRect(barRect, radius, radius, trackPaint);

            float fillW = Math.max(h, w * currentProgress);
            if (LocaleController.isRTL) {
                barRect.set(w - fillW, 0, w, h);
            } else {
                barRect.set(0, 0, fillW, h);
            }
            fillPaint.setColor(accentColor);
            canvas.drawRoundRect(barRect, radius, radius, fillPaint);

            if (mode == MODE_PROGRESS && SharedConfig.animationsEnabled() && LiteMode.isEnabled(LiteMode.FLAG_PARTICLES)) {
                canvas.save();
                clipPath.rewind();
                clipPath.addRoundRect(barRect, radius, radius, Path.Direction.CW);
                canvas.clipPath(clipPath);
                flickerDrawable.draw(canvas, barRect, radius, this);
                canvas.restore();
            }
        }
    }
}
