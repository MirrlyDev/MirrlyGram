package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RawRes;
import androidx.annotation.StringRes;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.browser.Browser;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlyFeedbackHelper;
import org.telegram.messenger.mirrly.MirrlyHaptics;
import org.telegram.messenger.mirrly.MirrlyPushKeepAliveController;
import org.telegram.messenger.mirrly.masque.MasqueIdentityStore;
import org.telegram.messenger.mirrly.masque.MasqueNativeEngine;
import org.telegram.messenger.mirrly.masque.MasqueProxyController;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.CheckBoxCell;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Premium.StarParticlesView;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.ViewPagerFixed;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.util.Locale;

/**
 * Multi-step interactive welcome and setup guide for MirrlyGram modeled structurally
 * after Mirrly TG Proxy's OnboardingScreen, adapted onto native Telegram views,
 * Frosted Glass buttons, dynamic Theme colors, and EN / RU / FA + RTL support.
 */
public class MirrlyOnboardingActivity extends BaseFragment implements NotificationCenter.NotificationCenterDelegate {

    public static final int STEP_FEEDBACK = 0;
    public static final int STEP_NETWORK = 1;
    public static final int STEP_VPN = 2;
    public static final int STEP_BACKGROUND = 3;
    public static final int STEP_QUICK_START = 4;
    private static final int STEP_COUNT = 5;

    private final boolean openedOnLaunch;
    private final int initialStep;
    private int currentStep;
    private boolean networkRevertedThisSession = false;
    private boolean launchedCompleted = false;

    private FrameLayout rootContainer;
    private LinearLayout topBarContainer;
    private LinearLayout bottomBarContainer;
    private TextView brandTitleView;
    private TextView betaChipView;
    private AnimatedTextView stepCounterView;
    private final View[] progressPills = new View[STEP_COUNT];
    private final ValueAnimator[] pillAnimators = new ValueAnimator[STEP_COUNT];

    private ViewPagerFixed pager;
    private TextView secondaryBtn;
    private ButtonWithCounterView primaryBtn;

    private StarParticlesView ambientParticles;

    // Live UI bindings refreshed across lifecycle / callbacks
    private TextView revertDefaultsBtn;

    private TextView masqueStatusBadge;
    private TextView masqueDetailsView;
    private StepProgressBar masqueProgressBar;
    private CheckBoxCell masqueMiniAppsToggle;
    private ButtonWithCounterView masqueActionBtn;

    private TextView batteryStatusBadge;
    private ButtonWithCounterView batteryActionBtn;

    private int insetLeft;
    private int insetTop;
    private int insetRight;
    private int insetBottom;

    private final MasqueProxyController.StateListener masqueListener = () ->
            AndroidUtilities.runOnUIThread(this::bindMasqueStepState);

    public MirrlyOnboardingActivity() {
        this(false, 0);
    }

    public MirrlyOnboardingActivity(boolean openedOnLaunch) {
        this(openedOnLaunch, 0);
    }

    public MirrlyOnboardingActivity(boolean openedOnLaunch, int initialStep) {
        super();
        this.openedOnLaunch = openedOnLaunch;
        this.initialStep = Math.max(0, Math.min(STEP_COUNT - 1, initialStep));
        this.currentStep = this.initialStep;
    }

    @Override
    public boolean onFragmentCreate() {
        MirrlyConfig.load();
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyMasqueStateChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyCallSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxySettingsChanged);
        MasqueProxyController.addListener(masqueListener);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        for (int i = 0; i < STEP_COUNT; i++) {
            if (pillAnimators[i] != null) {
                pillAnimators[i].cancel();
                pillAnimators[i] = null;
            }
        }
        MasqueProxyController.removeListener(masqueListener);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyMasqueStateChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyCallSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.proxySettingsChanged);
        finalizeLaunchFlagsIfNeeded();
        super.onFragmentDestroy();
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    @Override
    public View createView(Context context) {
        actionBar.setAddToContainer(false);

        rootContainer = new FrameLayout(context) {
            @Override
            protected void dispatchDraw(@NonNull Canvas canvas) {
                super.dispatchDraw(canvas);
            }
        };
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            rootContainer.setOnApplyWindowInsetsListener((v, insets) -> {
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets sys = insets.getInsets(
                            android.view.WindowInsets.Type.systemBars()
                                    | android.view.WindowInsets.Type.displayCutout()
                    );
                    insetLeft = sys.left;
                    insetTop = sys.top;
                    insetRight = sys.right;
                    insetBottom = sys.bottom;
                } else {
                    insetLeft = insets.getSystemWindowInsetLeft();
                    insetTop = insets.getSystemWindowInsetTop();
                    insetRight = insets.getSystemWindowInsetRight();
                    insetBottom = insets.getSystemWindowInsetBottom();
                }
                applySafeMargins();
                return insets;
            });
            rootContainer.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(@NonNull View v) {
                    v.requestApplyInsets();
                }

                @Override
                public void onViewDetachedFromWindow(@NonNull View v) {
                }
            });
        }
        applyRootBackground();

        // Subtle ambient star particles in the background respecting animation settings
        if (SharedConfig.animationsEnabled() && LiteMode.isEnabled(LiteMode.FLAG_PARTICLES)) {
            ambientParticles = MirrlyUiKit.createHeaderParticles(context, resourceProvider, false);
            ambientParticles.setAlpha(0.45f);
            rootContainer.addView(ambientParticles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 220, Gravity.TOP));
        }

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        rootContainer.addView(column, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        // 1. Top brand header + step counter + segmented progress bar (modeled on Mirrly TG Proxy)
        topBarContainer = new LinearLayout(context);
        topBarContainer.setOrientation(LinearLayout.VERTICAL);
        topBarContainer.setPadding(dp(20), dp(12), dp(20), dp(10));

        LinearLayout headerRow = new LinearLayout(context);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout brandCluster = new LinearLayout(context);
        brandCluster.setOrientation(LinearLayout.HORIZONTAL);
        brandCluster.setGravity(Gravity.CENTER_VERTICAL);

        brandTitleView = new TextView(context);
        brandTitleView.setText(LocaleController.getString(R.string.MirrlyOnboardingBrandHeader));
        brandTitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f);
        brandTitleView.setTypeface(AndroidUtilities.bold());
        brandTitleView.setLetterSpacing(0.08f);

        betaChipView = new TextView(context);
        betaChipView.setText(LocaleController.getString(R.string.MirrlyOnboardingBetaChip));
        betaChipView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10f);
        betaChipView.setTypeface(AndroidUtilities.bold());
        betaChipView.setPadding(dp(7), dp(2), dp(7), dp(2));

        if (LocaleController.isRTL) {
            brandCluster.addView(betaChipView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 8, 0));
            brandCluster.addView(brandTitleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        } else {
            brandCluster.addView(brandTitleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 8, 0));
            brandCluster.addView(betaChipView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        }

        stepCounterView = new AnimatedTextView(context, false, true, true);
        stepCounterView.setAnimationProperties(0.35f, 0L, 220L, CubicBezierInterpolator.EASE_OUT_QUINT);
        stepCounterView.setTextSize(dp(12));
        stepCounterView.setTypeface(AndroidUtilities.bold());
        stepCounterView.setGravity(Gravity.CENTER);
        stepCounterView.setPadding(dp(12), 0, dp(12), 0);

        if (LocaleController.isRTL) {
            headerRow.addView(stepCounterView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 28));
            headerRow.addView(new View(context), LayoutHelper.createLinear(0, 1, 1f));
            headerRow.addView(brandCluster, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        } else {
            headerRow.addView(brandCluster, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
            headerRow.addView(new View(context), LayoutHelper.createLinear(0, 1, 1f));
            headerRow.addView(stepCounterView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 28));
        }
        topBarContainer.addView(headerRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Interactive segmented progress bars
        LinearLayout pillsRow = new LinearLayout(context);
        pillsRow.setOrientation(LinearLayout.HORIZONTAL);
        pillsRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int idx = 0; idx < STEP_COUNT; idx++) {
            final int stepTarget = LocaleController.isRTL ? (STEP_COUNT - 1 - idx) : idx;
            View pill = new View(context);
            pill.setOnClickListener(v -> {
                if (stepTarget != currentStep) {
                    MirrlyHaptics.performKeyboardTap(v);
                    goToStep(stepTarget);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    stepTarget == currentStep ? dp(36) : dp(14),
                    dp(5)
            );
            lp.rightMargin = idx < STEP_COUNT - 1 ? dp(7) : 0;
            pillsRow.addView(pill, lp);
            progressPills[stepTarget] = pill;
        }
        topBarContainer.addView(pillsRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        column.addView(topBarContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // 2. Pager content area
        pager = new ViewPagerFixed(context) {
            @Override
            protected long getManualScrollDuration() {
                return 360;
            }

            @Override
            protected void onTabPageSelected(int position, boolean forward) {
                super.onTabPageSelected(position, forward);
                if (position != currentStep) {
                    currentStep = position;
                    updateChromeForStep(true);
                }
            }

            @Override
            public void onTabScrollEnd(int position) {
                super.onTabScrollEnd(position);
                if (position != currentStep) {
                    currentStep = position;
                    updateChromeForStep(true);
                }
            }
        };
        pager.setAdapter(new StepsAdapter(context));
        if (initialStep > 0) {
            pager.setPosition(initialStep);
        }
        column.addView(pager, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f));

        // 3. Bottom pinned navigation bar with safe nav margin
        bottomBarContainer = new LinearLayout(context);
        bottomBarContainer.setOrientation(LinearLayout.HORIZONTAL);
        bottomBarContainer.setGravity(Gravity.CENTER_VERTICAL);
        bottomBarContainer.setPadding(dp(20), dp(12), dp(20), dp(24));

        secondaryBtn = new TextView(context);
        secondaryBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f);
        secondaryBtn.setTypeface(AndroidUtilities.bold());
        secondaryBtn.setGravity(Gravity.CENTER);
        secondaryBtn.setSingleLine(true);
        secondaryBtn.setPadding(dp(20), 0, dp(20), 0);
        ScaleStateListAnimator.apply(secondaryBtn, 0.04f, 1.0f);
        secondaryBtn.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            if (currentStep > 0) {
                goToStep(currentStep - 1);
            } else {
                completeAndFinish();
            }
        });

        primaryBtn = MirrlyUiKit.createFlickerButton(context, resourceProvider, true);
        primaryBtn.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            if (currentStep < STEP_COUNT - 1) {
                goToStep(currentStep + 1);
            } else {
                completeAndFinish();
            }
        });

        if (LocaleController.isRTL) {
            bottomBarContainer.addView(primaryBtn, LayoutHelper.createLinear(0, 48, 1f, 0, 0, 12, 0));
            bottomBarContainer.addView(secondaryBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 48));
        } else {
            bottomBarContainer.addView(secondaryBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 48, 0, 0, 12, 0));
            bottomBarContainer.addView(primaryBtn, LayoutHelper.createLinear(0, 48, 1f));
        }
        column.addView(bottomBarContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        applySafeMargins();
        applyThemeColors();
        updateChromeForStep(false);

        if (openedOnLaunch) {
            rootContainer.post(() -> {
                if (!finishing && rootContainer.isAttachedToWindow()) {
                    launchedCompleted = true;
                    MirrlyConfig.markOnboardingCompleted();
                }
            });
        }

        return fragmentView = rootContainer;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (ambientParticles != null) {
            ambientParticles.setPaused(false);
        }
        bindBatteryStepState();
        bindMasqueStepState();
    }

    @Override
    public void onPause() {
        super.onPause();
        if (ambientParticles != null) {
            ambientParticles.setPaused(true);
        }
    }

    @Override
    public boolean onBackPressed(boolean invoked) {
        if (currentStep > 0) {
            if (invoked) {
                goToStep(currentStep - 1);
            }
            return false;
        }
        if (invoked) {
            completeAndFinish();
            return false;
        }
        return true;
    }

    @Override
    public boolean isSwipeBackEnabled(MotionEvent event) {
        return currentStep == 0;
    }

    private void goToStep(int target) {
        int clamped = Math.max(0, Math.min(STEP_COUNT - 1, target));
        if (pager != null) {
            boolean started = pager.scrollToPosition(clamped);
            if (!started) {
                pager.setPosition(clamped);
            }
        }
        currentStep = clamped;
        updateChromeForStep(true);
    }

    private void completeAndFinish() {
        finalizeLaunchFlagsIfNeeded();
        finishFragment();
    }

    private void finalizeLaunchFlagsIfNeeded() {
        if (!openedOnLaunch) {
            return;
        }
        if (launchedCompleted || currentStep > 0) {
            MirrlyConfig.markOnboardingCompleted();
        }
        if (MirrlyConfig.isNetworkDefaultsNoticePending() && !networkRevertedThisSession) {
            MirrlyConfig.acceptNetworkDefaultsNotice();
        }
        MirrlyConfig.setMasqueSetupDismissed(true);
    }

    @Override
    public void onInsets(int left, int top, int right, int bottom) {
        insetLeft = left;
        insetTop = top;
        insetRight = right;
        insetBottom = bottom;
        applySafeMargins();
    }

    @Override
    public boolean isLightStatusBar() {
        int bg = Theme.getColor(Theme.key_windowBackgroundGray, resourceProvider);
        return ColorUtils.calculateLuminance(bg) > 0.7f;
    }

    private int resolveStatusBarHeightFallback(@NonNull Context context) {
        int resId = context.getResources().getIdentifier("status_bar_height", "dimen", "android");
        int resHeight = resId > 0 ? context.getResources().getDimensionPixelSize(resId) : 0;
        return resHeight > 0 ? resHeight : dp(28);
    }

    private void applySafeMargins() {
        int knownTop = Math.max(insetTop, AndroidUtilities.statusBarHeight);
        if (knownTop <= 0 && rootContainer != null) {
            knownTop = resolveStatusBarHeightFallback(rootContainer.getContext());
        }
        int topPad = knownTop + dp(10);
        int botPad = Math.max(insetBottom, AndroidUtilities.navigationBarHeight) + dp(18);
        if (topBarContainer != null) {
            topBarContainer.setPadding(dp(20) + insetLeft, topPad, dp(20) + insetRight, dp(10));
        }
        if (pager != null) {
            pager.setPadding(insetLeft, 0, insetRight, 0);
        }
        if (bottomBarContainer != null) {
            bottomBarContainer.setPadding(dp(20) + insetLeft, dp(12), dp(20) + insetRight, botPad);
        }
    }

    private void applyRootBackground() {
        if (rootContainer == null) {
            return;
        }
        int bg = Theme.getColor(Theme.key_windowBackgroundGray, resourceProvider);
        rootContainer.setBackgroundColor(bg);
    }

    private void applyThemeColors() {
        applyRootBackground();
        int textPrimary = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourceProvider);
        int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourceProvider);
        int borderNeutral = Theme.getColor(Theme.key_divider, resourceProvider);

        if (brandTitleView != null) {
            brandTitleView.setTextColor(textPrimary);
        }
        if (betaChipView != null) {
            betaChipView.setTextColor(accent);
            GradientDrawable gd = new GradientDrawable();
            gd.setCornerRadius(dp(8));
            gd.setColor(Theme.multAlpha(accent, 0.14f));
            gd.setStroke(dp(1), Theme.multAlpha(accent, 0.45f));
            betaChipView.setBackground(gd);
        }
        if (stepCounterView != null) {
            stepCounterView.setTextColor(accent);
            GradientDrawable gd = new GradientDrawable();
            gd.setCornerRadius(dp(10));
            gd.setColor(Theme.multAlpha(accent, 0.12f));
            gd.setStroke(dp(1), Theme.multAlpha(accent, 0.40f));
            stepCounterView.setBackground(gd);
        }
        if (secondaryBtn != null) {
            secondaryBtn.setTextColor(textPrimary);
            GradientDrawable gd = new GradientDrawable();
            gd.setCornerRadius(dp(24));
            gd.setColor(Theme.multAlpha(textPrimary, 0.06f));
            gd.setStroke(dp(1), Theme.multAlpha(borderNeutral, 0.65f));
            secondaryBtn.setBackground(gd);
        }
        updateProgressPills(false);
    }

    private void updateChromeForStep(boolean animated) {
        if (stepCounterView != null) {
            stepCounterView.setText(
                    LocaleController.formatString(R.string.MirrlyOnboardingStepCounter, currentStep + 1, STEP_COUNT),
                    animated && SharedConfig.animationsEnabled()
            );
        }
        if (secondaryBtn != null) {
            secondaryBtn.setText(LocaleController.getString(
                    currentStep == 0 ? R.string.MirrlyOnboardingBtnSkip : R.string.MirrlyOnboardingBtnBack
            ));
        }
        if (primaryBtn != null) {
            primaryBtn.setText(LocaleController.getString(
                    currentStep == STEP_COUNT - 1 ? R.string.MirrlyOnboardingBtnStart : R.string.MirrlyOnboardingBtnNext
            ), animated);
        }
        updateProgressPills(animated);
        if (currentStep == STEP_VPN) {
            bindMasqueStepState();
        } else if (currentStep == STEP_BACKGROUND) {
            bindBatteryStepState();
        }
    }

    private void updateProgressPills(boolean animated) {
        int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourceProvider);
        int textMuted = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourceProvider);
        for (int i = 0; i < STEP_COUNT; i++) {
            final View pill = progressPills[i];
            if (pill == null) {
                continue;
            }
            boolean selected = (i == currentStep);
            boolean passed = i < currentStep;
            int color = selected ? accent : (passed ? ColorUtils.setAlphaComponent(accent, 0x7A) : ColorUtils.setAlphaComponent(textMuted, 0x45));
            GradientDrawable gd = new GradientDrawable();
            gd.setCornerRadius(dp(3));
            gd.setColor(color);
            pill.setBackground(gd);

            int targetW = selected ? dp(36) : dp(14);
            ViewGroup.LayoutParams lp = pill.getLayoutParams();
            if (lp != null && lp.width != targetW) {
                if (pillAnimators[i] != null) {
                    pillAnimators[i].cancel();
                    pillAnimators[i] = null;
                }
                if (animated && SharedConfig.animationsEnabled()) {
                    final int startW = lp.width > 0 ? lp.width : dp(14);
                    ValueAnimator anim = ValueAnimator.ofInt(startW, targetW);
                    anim.setDuration(260);
                    anim.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
                    anim.addUpdateListener(a -> {
                        ViewGroup.LayoutParams cur = pill.getLayoutParams();
                        if (cur != null) {
                            cur.width = (int) a.getAnimatedValue();
                            pill.requestLayout();
                        }
                    });
                    pillAnimators[i] = anim;
                    anim.start();
                } else {
                    lp.width = targetW;
                    pill.requestLayout();
                }
            }
        }
    }

    private class StepsAdapter extends ViewPagerFixed.Adapter {
        private final Context context;

        StepsAdapter(@NonNull Context context) {
            this.context = context;
        }

        @Override
        public int getItemCount() {
            return STEP_COUNT;
        }

        @Override
        public int getItemViewType(int position) {
            return position;
        }

        @Override
        public View createView(int viewType) {
            return buildStepScrollPage(context, viewType);
        }

        @Override
        public void bindView(View view, int position, int viewType) {
            if (viewType == STEP_VPN) {
                bindMasqueStepState();
            } else if (viewType == STEP_BACKGROUND) {
                bindBatteryStepState();
            }
        }
    }

    private View buildStepScrollPage(@NonNull Context context, int step) {
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(4), dp(20), dp(18));
        scroll.addView(content, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));

        switch (step) {
            case STEP_FEEDBACK:
                buildFeedbackStep(context, content);
                break;
            case STEP_NETWORK:
                buildNetworkStep(context, content);
                break;
            case STEP_VPN:
                buildVpnStep(context, content);
                break;
            case STEP_BACKGROUND:
                buildBackgroundStep(context, content);
                break;
            case STEP_QUICK_START:
            default:
                buildQuickStartStep(context, content);
                break;
        }
        return scroll;
    }

    private void addStepIntroHeader(
            @NonNull Context context,
            @NonNull LinearLayout container,
            @RawRes int lottieRes,
            @StringRes int tagRes,
            @StringRes int titleRes,
            @StringRes int descRes
    ) {
        RLottieImageView iconView = new RLottieImageView(context);
        iconView.setAutoRepeat(true);
        iconView.setAnimation(lottieRes, 64, 64);
        if (SharedConfig.animationsEnabled()) {
            iconView.playAnimation();
        }
        ScaleStateListAnimator.apply(iconView);
        iconView.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            iconView.playAnimation();
            iconView.animate().cancel();
            iconView.setScaleX(0.88f);
            iconView.setScaleY(0.88f);
            iconView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(420)
                    .setInterpolator(new OvershootInterpolator(2.1f))
                    .start();
        });
        container.addView(iconView, LayoutHelper.createLinear(64, 64, Gravity.CENTER_HORIZONTAL, 0, 2, 0, 10));

        int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourceProvider);
        int textPrimary = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourceProvider);
        int textSecondary = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourceProvider);

        TextView tagView = new TextView(context);
        tagView.setText(LocaleController.getString(tagRes));
        tagView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        tagView.setTypeface(AndroidUtilities.bold());
        tagView.setLetterSpacing(0.06f);
        tagView.setTextColor(accent);
        tagView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        container.addView(tagView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 4));

        TextView titleView = new TextView(context);
        titleView.setText(LocaleController.getString(titleRes));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 21f);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(textPrimary);
        titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        container.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

        TextView descView = new TextView(context);
        descView.setText(LocaleController.getString(descRes));
        descView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f);
        descView.setLineSpacing(dp(2.5f), 1.0f);
        descView.setTextColor(textSecondary);
        descView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        container.addView(descView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));
    }

    @NonNull
    private LinearLayout createStepCard(@NonNull Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        int bg = Theme.getColor(Theme.key_windowBackgroundWhite, resourceProvider);
        int border = Theme.multAlpha(Theme.getColor(Theme.key_divider, resourceProvider), 0.7f);
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(18));
        gd.setColor(bg);
        gd.setStroke(dp(1), border);
        card.setBackground(gd);
        return card;
    }

    private void addFeatureRow(
            @NonNull Context context,
            @NonNull LinearLayout card,
            @DrawableRes int iconRes,
            @StringRes int titleRes,
            @StringRes int descRes,
            boolean withDivider
    ) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);

        int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourceProvider);
        int textPrimary = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourceProvider);
        int textSecondary = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourceProvider);

        FrameLayout iconBox = new FrameLayout(context);
        GradientDrawable iconBg = new GradientDrawable();
        iconBg.setCornerRadius(dp(10));
        iconBg.setColor(Theme.multAlpha(accent, 0.12f));
        iconBg.setStroke(dp(1), Theme.multAlpha(accent, 0.28f));
        iconBox.setBackground(iconBg);

        ImageView icon = new ImageView(context);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        icon.setImageResource(iconRes);
        icon.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));
        iconBox.addView(icon, LayoutHelper.createFrame(20, 20, Gravity.CENTER));

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleView = new TextView(context);
        titleView.setText(LocaleController.getString(titleRes));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(textPrimary);
        titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        textCol.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView descView = new TextView(context);
        descView.setText(LocaleController.getString(descRes));
        descView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.8f);
        descView.setLineSpacing(dp(1.5f), 1.0f);
        descView.setTextColor(textSecondary);
        descView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        textCol.addView(descView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 0));

        if (LocaleController.isRTL) {
            row.addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 12, 0));
            row.addView(iconBox, LayoutHelper.createLinear(36, 36));
        } else {
            row.addView(iconBox, LayoutHelper.createLinear(36, 36, 0, 0, 12, 0));
            row.addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        }
        card.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        if (withDivider) {
            View div = new View(context);
            div.setBackgroundColor(Theme.multAlpha(Theme.getColor(Theme.key_divider, resourceProvider), 0.55f));
            card.addView(div, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1, 0, 11, 0, 11));
        }
    }

    private TextView createSoftActionPill(@NonNull Context context, @StringRes int labelRes, boolean accentStyle) {
        TextView btn = new TextView(context);
        btn.setText(LocaleController.getString(labelRes));
        btn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        btn.setTypeface(AndroidUtilities.bold());
        btn.setGravity(Gravity.CENTER);
        btn.setSingleLine(true);
        btn.setEllipsize(TextUtils.TruncateAt.END);
        btn.setPadding(dp(14), dp(11), dp(14), dp(11));

        int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourceProvider);
        int textPrimary = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourceProvider);
        int fg = accentStyle ? accent : textPrimary;
        btn.setTextColor(fg);

        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(13));
        gd.setColor(Theme.multAlpha(fg, accentStyle ? 0.12f : 0.06f));
        gd.setStroke(dp(1), Theme.multAlpha(fg, accentStyle ? 0.38f : 0.18f));
        btn.setBackground(gd);

        ScaleStateListAnimator.apply(btn, 0.04f, 1.0f);
        MirrlyUiKit.attachDisallowInterceptTouch(btn);
        return btn;
    }

    @NonNull
    private TextView createStatusPill(@NonNull Context context) {
        TextView pill = new TextView(context);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11f);
        pill.setTypeface(AndroidUtilities.bold());
        pill.setSingleLine(true);
        pill.setPadding(dp(8), dp(3), dp(8), dp(3));
        return pill;
    }

    private void styleStatusPill(@NonNull TextView pill, @NonNull CharSequence text, boolean positive) {
        int color = Theme.getColor(
                positive ? Theme.key_windowBackgroundWhiteBlueText4 : Theme.key_windowBackgroundWhiteGrayText,
                resourceProvider
        );
        pill.setText(text);
        pill.setTextColor(color);
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(8));
        gd.setColor(Theme.multAlpha(color, positive ? 0.14f : 0.10f));
        gd.setStroke(dp(1), Theme.multAlpha(color, positive ? 0.42f : 0.28f));
        pill.setBackground(gd);
    }

    private void buildFeedbackStep(@NonNull Context context, @NonNull LinearLayout container) {
        addStepIntroHeader(
                context,
                container,
                R.raw.utyan_newborn,
                R.string.MirrlyOnboardingStep1Tag,
                R.string.MirrlyOnboardingStep1Title,
                R.string.MirrlyOnboardingStep1Desc
        );

        LinearLayout card = createStepCard(context);
        addFeatureRow(context, card, R.drawable.mirrly_settings_bug,
                R.string.MirrlyOnboardingStep1Feat1Title, R.string.MirrlyOnboardingStep1Feat1Desc, true);
        addFeatureRow(context, card, R.drawable.star,
                R.string.MirrlyOnboardingStep1Feat2Title, R.string.MirrlyOnboardingStep1Feat2Desc, true);
        addFeatureRow(context, card, R.drawable.outline_shield_check,
                R.string.MirrlyOnboardingStep1Feat3Title, R.string.MirrlyOnboardingStep1Feat3Desc, false);
        container.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Direct action card for bug report & GitHub Issues
        LinearLayout actionsCard = createStepCard(context);
        TextView feedbackBtn = createSoftActionPill(context, R.string.MirrlyOnboardingStep1BtnFeedback, true);
        feedbackBtn.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            MirrlyFeedbackSheet.show(this, MirrlyFeedbackHelper.TYPE_BUG);
        });
        actionsCard.addView(feedbackBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        TextView githubQuickBtn = createSoftActionPill(context, R.string.MirrlyOnboardingStep1BtnGithub, false);
        githubQuickBtn.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            MirrlyFeedbackHelper.EnvironmentSnapshot env = MirrlyFeedbackHelper.captureEnvironmentSnapshot(context);
            MirrlyFeedbackHelper.IssueLinkResult res = MirrlyFeedbackHelper.buildGitHubIssue(
                    MirrlyFeedbackHelper.TYPE_BUG, "", "", env, true
            );
            Browser.openUrl(context, res.url);
        });
        actionsCard.addView(githubQuickBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        TextView tgChannelBtn = createSoftActionPill(context, R.string.MirrlyOnboardingStep1BtnTelegram, false);
        tgChannelBtn.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            Browser.openUrl(context, MirrlyFeedbackHelper.URL_TG_CHANNEL);
        });
        actionsCard.addView(tgChannelBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        container.addView(actionsCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private void buildNetworkStep(@NonNull Context context, @NonNull LinearLayout container) {
        addStepIntroHeader(
                context,
                container,
                R.raw.utyan_streaming,
                R.string.MirrlyOnboardingStep2Tag,
                R.string.MirrlyOnboardingStep2Title,
                R.string.MirrlyOnboardingStep2Desc
        );

        LinearLayout card = createStepCard(context);
        addFeatureRow(context, card, R.drawable.outline_shield_check,
                R.string.MirrlyOnboardingStep2Feat1Title, R.string.MirrlyOnboardingStep2Feat1Desc, true);
        addFeatureRow(context, card, R.drawable.mirrly_settings_engine,
                R.string.MirrlyOnboardingStep2Feat2Title, R.string.MirrlyOnboardingStep2Feat2Desc, false);
        container.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Absorbed Network Defaults Notice if pending from upgrade migration
        if (MirrlyConfig.isNetworkDefaultsNoticePending()) {
            LinearLayout noticeCard = createStepCard(context);

            TextView nTitle = new TextView(context);
            nTitle.setText(LocaleController.getString(R.string.MirrlyOnboardingStep2DefaultsTitle));
            nTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
            nTitle.setTypeface(AndroidUtilities.bold());
            nTitle.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourceProvider));
            nTitle.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            noticeCard.addView(nTitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 4));

            TextView nDesc = new TextView(context);
            nDesc.setText(LocaleController.getString(R.string.MirrlyOnboardingStep2DefaultsDesc));
            nDesc.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.8f);
            nDesc.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourceProvider));
            nDesc.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            noticeCard.addView(nDesc, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

            revertDefaultsBtn = createSoftActionPill(context, R.string.MirrlyOnboardingStep2RevertBtn, false);
            revertDefaultsBtn.setOnClickListener(v -> {
                if (networkRevertedThisSession) {
                    return;
                }
                MirrlyHaptics.performKeyboardTap(v);
                networkRevertedThisSession = true;
                MirrlyConfig.declineAndRevertNetworkDefaultsNotice();
                revertDefaultsBtn.setText(LocaleController.getString(R.string.MirrlyOnboardingStep2RevertedBtn));
                revertDefaultsBtn.setEnabled(false);
                revertDefaultsBtn.setAlpha(0.6f);
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.info,
                        LocaleController.getString(R.string.MirrlyDefaultsNoticeRevertedToast)
                ).show();
            });
            noticeCard.addView(revertDefaultsBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            container.addView(noticeCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));
        }

        LinearLayout openNetCard = createStepCard(context);
        TextView openNetBtn = createSoftActionPill(context, R.string.MirrlyOnboardingStep2OpenNetBtn, true);
        openNetBtn.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            presentFragment(new MirrlyNetworkSettingsActivity());
        });
        openNetCard.addView(openNetBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        container.addView(openNetCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private void buildVpnStep(@NonNull Context context, @NonNull LinearLayout container) {
        addStepIntroHeader(
                context,
                container,
                R.raw.utyan_call,
                R.string.MirrlyOnboardingStep3Tag,
                R.string.MirrlyOnboardingStep3Title,
                R.string.MirrlyOnboardingStep3Desc
        );

        LinearLayout card = createStepCard(context);
        LinearLayout topRow = new LinearLayout(context);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView cardTitle = new TextView(context);
        cardTitle.setText(LocaleController.getString(R.string.MirrlyVpnTitle));
        cardTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f);
        cardTitle.setTypeface(AndroidUtilities.bold());
        cardTitle.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourceProvider));
        cardTitle.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

        masqueStatusBadge = createStatusPill(context);
        if (LocaleController.isRTL) {
            topRow.addView(masqueStatusBadge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 8, 0));
            topRow.addView(cardTitle, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        } else {
            topRow.addView(cardTitle, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 8, 0));
            topRow.addView(masqueStatusBadge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        }
        card.addView(topRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        masqueProgressBar = new StepProgressBar(context, resourceProvider);
        card.addView(masqueProgressBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 6, 0, 0, 0, 8));

        masqueDetailsView = new TextView(context);
        masqueDetailsView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.8f);
        masqueDetailsView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourceProvider));
        masqueDetailsView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        card.addView(masqueDetailsView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        masqueMiniAppsToggle = new CheckBoxCell(context, 4, 21, resourceProvider);
        masqueMiniAppsToggle.setText(LocaleController.getString(R.string.MirrlyCallsMiniAppsToggle), "", MirrlyConfig.isMiniAppsProxyEnabled(), false);
        masqueMiniAppsToggle.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            boolean next = !masqueMiniAppsToggle.isChecked();
            masqueMiniAppsToggle.setChecked(next, true);
            MirrlyConfig.setMiniAppsProxyEnabled(next);
            bindMasqueStepState();
        });
        card.addView(masqueMiniAppsToggle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, -4, 0, -4, 6));

        masqueActionBtn = new ButtonWithCounterView(context, true, resourceProvider).setRound();
        card.addView(masqueActionBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 0, 2, 0, 8));

        TextView openVpnBtn = createSoftActionPill(context, R.string.MirrlyOnboardingStep3BtnOpenVpn, false);
        openVpnBtn.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            presentFragment(new MirrlyVpnSettingsActivity());
        });
        card.addView(openVpnBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        container.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        bindMasqueStepState();
    }

    private void buildBackgroundStep(@NonNull Context context, @NonNull LinearLayout container) {
        addStepIntroHeader(
                context,
                container,
                R.raw.utyan_schedule,
                R.string.MirrlyOnboardingStep4Tag,
                R.string.MirrlyOnboardingStep4Title,
                R.string.MirrlyOnboardingStep4Desc
        );

        String deviceLabel = (Build.MANUFACTURER != null ? Build.MANUFACTURER : "") + " "
                + (Build.MODEL != null ? Build.MODEL : "");
        TextView deviceChip = new TextView(context);
        deviceChip.setText(LocaleController.formatString(R.string.MirrlyOnboardingStep4DeviceFormat, deviceLabel.trim()));
        deviceChip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f);
        deviceChip.setTypeface(AndroidUtilities.bold());
        deviceChip.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourceProvider));
        deviceChip.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        container.addView(deviceChip, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        // Card 1: Doze exemption
        LinearLayout batteryCard = createStepCard(context);
        LinearLayout bHeader = new LinearLayout(context);
        bHeader.setOrientation(LinearLayout.HORIZONTAL);
        bHeader.setGravity(Gravity.CENTER_VERTICAL);

        TextView bTitle = new TextView(context);
        bTitle.setText(LocaleController.getString(R.string.MirrlyOnboardingStep4BatteryTitle));
        bTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        bTitle.setTypeface(AndroidUtilities.bold());
        bTitle.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourceProvider));
        bTitle.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

        batteryStatusBadge = createStatusPill(context);
        if (LocaleController.isRTL) {
            bHeader.addView(batteryStatusBadge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 8, 0));
            bHeader.addView(bTitle, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        } else {
            bHeader.addView(bTitle, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 8, 0));
            bHeader.addView(batteryStatusBadge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        }
        batteryCard.addView(bHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

        TextView bDesc = new TextView(context);
        bDesc.setText(LocaleController.getString(R.string.MirrlyOnboardingStep4BatteryDesc));
        bDesc.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.8f);
        bDesc.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourceProvider));
        bDesc.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        batteryCard.addView(bDesc, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        batteryActionBtn = new ButtonWithCounterView(context, true, resourceProvider).setRound();
        batteryActionBtn.setText(LocaleController.getString(R.string.MirrlyOnboardingStep4BtnBattery), false);
        batteryActionBtn.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            Activity act = getParentActivity();
            if (act != null) {
                MirrlyPushKeepAliveController.requestIgnoreBatteryOptimizations(act);
            }
        });
        batteryCard.addView(batteryActionBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46));
        container.addView(batteryCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Card 2: Firmware Autostart / Background manager
        LinearLayout oemCard = createStepCard(context);
        addFeatureRow(context, oemCard, R.drawable.settings_power,
                R.string.MirrlyOnboardingStep4OemTitle, R.string.MirrlyOnboardingStep4OemDesc, false);
        TextView oemBtn = createSoftActionPill(context, R.string.MirrlyOnboardingStep4BtnOem, false);
        oemBtn.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            Activity act = getParentActivity();
            if (act != null) {
                MirrlyPushKeepAliveController.openOemAutostartOrBatterySettings(act);
            }
        });
        oemCard.addView(oemBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 12, 0, 0));
        container.addView(oemCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        bindBatteryStepState();
    }

    private void buildQuickStartStep(@NonNull Context context, @NonNull LinearLayout container) {
        addStepIntroHeader(
                context,
                container,
                R.raw.utyan_passcode,
                R.string.MirrlyOnboardingStep5Tag,
                R.string.MirrlyOnboardingStep5Title,
                R.string.MirrlyOnboardingStep5Desc
        );

        LinearLayout card = createStepCard(context);
        addFeatureRow(context, card, R.drawable.mirrly_settings_ghost,
                R.string.MirrlyOnboardingStep5Feat1Title, R.string.MirrlyOnboardingStep5Feat1Desc, true);
        addFeatureRow(context, card, R.drawable.mirrly_settings_vault,
                R.string.MirrlyOnboardingStep5Feat2Title, R.string.MirrlyOnboardingStep5Feat2Desc, true);
        addFeatureRow(context, card, R.drawable.mirrly_settings_customization,
                R.string.MirrlyOnboardingStep5Feat3Title, R.string.MirrlyOnboardingStep5Feat3Desc, false);
        container.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        LinearLayout jumpCard = createStepCard(context);
        TextView openSettingsBtn = createSoftActionPill(context, R.string.MirrlyOnboardingStep5BtnSettings, true);
        openSettingsBtn.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            finalizeLaunchFlagsIfNeeded();
            presentFragment(new MirrlyGramSettingsActivity(), true);
        });
        jumpCard.addView(openSettingsBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        container.addView(jumpCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private void bindMasqueStepState() {
        if (masqueStatusBadge == null || masqueDetailsView == null || masqueActionBtn == null || masqueProgressBar == null) {
            return;
        }
        Context ctx = getParentActivity();
        boolean hasIdentity = ctx != null && MasqueIdentityStore.hasIdentityNonBlocking(ctx);
        boolean registering = MasqueProxyController.isRegistering();
        int pct = MasqueProxyController.getRegistrationPercent();
        String err = MasqueProxyController.getRegistrationError();
        MasqueNativeEngine.EngineStatus status = MasqueNativeEngine.getStatus();

        if (masqueMiniAppsToggle != null) {
            masqueMiniAppsToggle.setChecked(MirrlyConfig.isMiniAppsProxyEnabled(), false);
        }

        if (registering) {
            masqueProgressBar.setError(false);
            masqueProgressBar.setProgress(Math.max(0.08f, Math.min(0.95f, pct / 100f)), true);
            styleStatusPill(masqueStatusBadge, pct + "%", true);
            masqueDetailsView.setText(MasqueProxyController.getRegistrationStage());
            masqueActionBtn.setText(LocaleController.getString(R.string.MirrlyMasqueBtnContinueBg), false);
            masqueActionBtn.setOnClickListener(v -> goToStep(currentStep + 1));
        } else if (status.isReady() || hasIdentity) {
            masqueProgressBar.setError(false);
            masqueProgressBar.setProgress(1f, true);
            styleStatusPill(masqueStatusBadge, MirrlyVpnSettingsActivity.getShortHubBadge(), true);
            masqueDetailsView.setText(MirrlyVpnSettingsActivity.formatNetworkRowSubtext());
            masqueActionBtn.setText(LocaleController.getString(R.string.MirrlyOnboardingStep3BtnReconnect), false);
            masqueActionBtn.setOnClickListener(v -> {
                MirrlyHaptics.performKeyboardTap(v);
                if (ctx != null) {
                    MasqueProxyController.reconnectAsync(ctx, this::bindMasqueStepState);
                }
            });
        } else if (!TextUtils.isEmpty(err)) {
            masqueProgressBar.setError(true);
            masqueProgressBar.setProgress(0.25f, true);
            styleStatusPill(masqueStatusBadge, LocaleController.getString(R.string.MirrlyCallsTagOff), false);
            masqueDetailsView.setText(err);
            masqueActionBtn.setText(LocaleController.getString(R.string.MirrlyOnboardingStep3BtnSetup), false);
            masqueActionBtn.setOnClickListener(v -> {
                MirrlyHaptics.performKeyboardTap(v);
                if (ctx != null) {
                    MasqueProxyController.startRegistrationAsync(ctx, false);
                }
            });
        } else {
            masqueProgressBar.setError(false);
            masqueProgressBar.setProgress(0.05f, false);
            styleStatusPill(masqueStatusBadge, MirrlyVpnSettingsActivity.getShortHubBadge(), false);
            masqueDetailsView.setText(MirrlyVpnSettingsActivity.formatNetworkRowSubtext());
            masqueActionBtn.setText(LocaleController.getString(R.string.MirrlyOnboardingStep3BtnSetup), false);
            masqueActionBtn.setOnClickListener(v -> {
                MirrlyHaptics.performKeyboardTap(v);
                if (ctx != null) {
                    MasqueProxyController.startRegistrationAsync(ctx, false);
                }
            });
        }
    }

    private void bindBatteryStepState() {
        if (batteryStatusBadge == null || batteryActionBtn == null) {
            return;
        }
        Context ctx = getParentActivity();
        boolean ignoring = MirrlyPushKeepAliveController.isIgnoringBatteryOptimizations(ctx);
        styleStatusPill(
                batteryStatusBadge,
                LocaleController.getString(ignoring ? R.string.MirrlyOnboardingStep4BadgeOk : R.string.MirrlyOnboardingStep4BadgeRec),
                ignoring
        );
        batteryActionBtn.setAlpha(ignoring ? 0.65f : 1f);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.didSetNewTheme) {
            applyThemeColors();
            if (pager != null && getContext() != null) {
                pager.setAdapter(new StepsAdapter(getContext()));
                pager.setPosition(currentStep);
            }
            bindMasqueStepState();
            bindBatteryStepState();
        } else if (id == NotificationCenter.mirrlyMasqueStateChanged
                || id == NotificationCenter.mirrlyCallSettingsChanged
                || id == NotificationCenter.proxySettingsChanged) {
            bindMasqueStepState();
        }
    }

    private static final class StepProgressBar extends View {

        private final Theme.ResourcesProvider resourcesProvider;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float progress = 0.05f;
        private boolean isError = false;
        private ValueAnimator anim;

        StepProgressBar(@NonNull Context context, @Nullable Theme.ResourcesProvider resourcesProvider) {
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
            if (anim != null) {
                anim.cancel();
                anim = null;
            }
            if (!animated) {
                progress = clamped;
                invalidate();
                return;
            }
            anim = ValueAnimator.ofFloat(progress, clamped);
            anim.setDuration(260);
            anim.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            anim.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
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
            float r = h * 0.5f;
            AndroidUtilities.rectTmp.set(0, 0, w, h);
            canvas.drawRoundRect(AndroidUtilities.rectTmp, r, r, trackPaint);

            float fillW = Math.max(h, w * progress);
            if (LocaleController.isRTL) {
                AndroidUtilities.rectTmp.set(w - fillW, 0, w, h);
            } else {
                AndroidUtilities.rectTmp.set(0, 0, fillW, h);
            }
            canvas.drawRoundRect(AndroidUtilities.rectTmp, r, r, fillPaint);
        }
    }
}
