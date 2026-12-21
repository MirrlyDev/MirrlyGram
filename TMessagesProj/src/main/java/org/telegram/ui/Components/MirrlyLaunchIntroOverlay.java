package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.R;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.Premium.StarParticlesView;
import org.telegram.ui.LaunchActivity;
import org.telegram.ui.MirrlyUiKit;

import java.util.ArrayList;
import java.util.HashSet;

/**
 * Seamless cold-launch intro overlay for MirrlyGram with OS splash handoff,
 * native Telegram particle/ripple choreography, and lifecycle-safe teardown.
 */
public class MirrlyLaunchIntroOverlay extends FrameLayout implements Theme.Colorable {

    private static final long WATCHDOG_TIMEOUT_MS = 1600L;

    private final int style;
    private final boolean fromPreview;
    @Nullable
    private Runnable onFinished;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int initialSplashBg;
    private int targetBgColor;
    private int accentColor;
    private boolean isDarkTheme;

    private float backdropBlendProgress;
    private float glowAlpha;
    private float ringProgress;
    private int lastGlowW = -1;
    private int lastGlowH = -1;
    private int lastGlowAccent = 0;

    @Nullable
    private StarParticlesView particlesView;
    private final MirrlyUiKit.BrandEmblemView emblemView;
    @Nullable
    private final TextView wordmarkView;

    private final ArrayList<Animator> activeAnimators = new ArrayList<>();
    private final Runnable exitRunnable;
    private final Runnable watchdogRunnable = this::cancelImmediate;

    private boolean started = false;
    private boolean exiting = false;
    private boolean finished = false;

    public MirrlyLaunchIntroOverlay(
            @NonNull Context context,
            int style,
            boolean fromPreview,
            @Nullable Runnable onFinished
    ) {
        super(context);
        this.style = MirrlyConfig.normalizeLaunchIntroStyle(style);
        this.exitRunnable = () -> startExitReveal(this.style == MirrlyConfig.LAUNCH_INTRO_STYLE_SIGNATURE ? 320L : 280L);
        this.fromPreview = fromPreview;
        this.onFinished = onFinished;

        setWillNotDraw(false);
        setClipChildren(false);
        setClipToPadding(false);
        setClickable(true);
        setFocusable(true);
        setOnClickListener(v -> dismissAnimated());

        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(dp(1.5f));

        boolean sysNight = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        initialSplashBg = sysNight ? Color.BLACK : Color.WHITE;
        backdropBlendProgress = fromPreview ? 1f : 0f;
        glowAlpha = this.style == MirrlyConfig.LAUNCH_INTRO_STYLE_SIGNATURE ? 0.35f : 0.25f;
        ringProgress = 0f;

        if (this.style == MirrlyConfig.LAUNCH_INTRO_STYLE_SIGNATURE
                && LiteMode.isEnabled(LiteMode.FLAG_PARTICLES)) {
            particlesView = new StarParticlesView(context, 42) {
                @Override
                protected void configure() {
                    drawable = new Drawable(42);
                    drawable.type = 100;
                    drawable.colorKey = Theme.key_windowBackgroundWhiteBlueText4;
                    drawable.useGradient = true;
                    drawable.useBlur = true;
                    drawable.useRotate = true;
                    drawable.roundEffect = true;
                    drawable.useScale = true;
                    drawable.startFromCenter = true;
                    drawable.checkBounds = true;
                    drawable.isCircle = false;
                    drawable.excludeRadius = dp(54);
                    drawable.size1 = 14;
                    drawable.size2 = 10;
                    drawable.size3 = 7;
                    drawable.speedScale = 0.85f;
                    drawable.init();
                }

                @Override
                protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                    super.onLayout(changed, left, top, right, bottom);
                    if (drawable != null) {
                        int w = right - left;
                        int h = bottom - top;
                        float cx = w * 0.5f;
                        float cy = h * 0.5f - dp(16);
                        float halfSpan = Math.min(w, h) * 0.44f;
                        drawable.rect.set(cx - halfSpan, cy - halfSpan, cx + halfSpan, cy + halfSpan);
                        drawable.rect2.set(0, 0, w, h);
                        drawable.centerOffsetX = cx - drawable.rect.centerX();
                        drawable.centerOffsetY = cy - drawable.rect.centerY();
                        drawable.excludeRect.set(cx - dp(54), cy - dp(54), cx + dp(54), cy + dp(54));
                    }
                }
            };
            particlesView.setAlpha(0.92f);
            addView(particlesView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        }

        LinearLayout centerBox = new LinearLayout(context);
        centerBox.setOrientation(LinearLayout.VERTICAL);
        centerBox.setGravity(Gravity.CENTER);
        centerBox.setClipChildren(false);
        centerBox.setClipToPadding(false);

        emblemView = new MirrlyUiKit.BrandEmblemView(context, null);
        emblemView.setBrandDrawable(R.mipmap.mirrly_icon_foreground, false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            emblemView.setElevation(dp(12));
            emblemView.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(26));
                }
            });
        }
        float initialScale = this.style == MirrlyConfig.LAUNCH_INTRO_STYLE_SIGNATURE ? 1.14f : 1.12f;
        emblemView.setScaleX(initialScale);
        emblemView.setScaleY(initialScale);
        centerBox.addView(emblemView, LayoutHelper.createLinear(108, 108, Gravity.CENTER_HORIZONTAL));

        if (this.style == MirrlyConfig.LAUNCH_INTRO_STYLE_SIGNATURE) {
            wordmarkView = new TextView(context);
            wordmarkView.setText("MirrlyGram");
            wordmarkView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22);
            wordmarkView.setTypeface(AndroidUtilities.bold());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                wordmarkView.setLetterSpacing(0.015f);
            }
            wordmarkView.setGravity(Gravity.CENTER);
            wordmarkView.setAlpha(0f);
            wordmarkView.setTranslationY(dp(12));
            centerBox.addView(wordmarkView, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT,
                    LayoutHelper.WRAP_CONTENT,
                    Gravity.CENTER_HORIZONTAL,
                    0, 18, 0, 0
            ));
        } else {
            wordmarkView = null;
        }

        addView(centerBox, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER));

        if (fromPreview) {
            setAlpha(0f);
        }

        updateColors();
    }

    public void start() {
        if (started || finished) {
            return;
        }
        started = true;
        AndroidUtilities.runOnUIThread(watchdogRunnable, WATCHDOG_TIMEOUT_MS);

        if (fromPreview) {
            ValueAnimator fadeIn = ValueAnimator.ofFloat(0f, 1f);
            fadeIn.setDuration(140L);
            fadeIn.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            fadeIn.addUpdateListener(anim -> setAlpha((float) anim.getAnimatedValue()));
            trackAndStart(fadeIn);
        } else {
            ValueAnimator bgBlend = ValueAnimator.ofFloat(0f, 1f);
            bgBlend.setDuration(style == MirrlyConfig.LAUNCH_INTRO_STYLE_SIGNATURE ? 160L : 150L);
            bgBlend.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            bgBlend.addUpdateListener(anim -> {
                backdropBlendProgress = (float) anim.getAnimatedValue();
                invalidate();
            });
            trackAndStart(bgBlend);
        }

        if (style == MirrlyConfig.LAUNCH_INTRO_STYLE_SIGNATURE) {
            ValueAnimator emblemAnim = ValueAnimator.ofFloat(1.14f, 1.0f);
            emblemAnim.setDuration(360L);
            emblemAnim.setInterpolator(new OvershootInterpolator(1.35f));
            emblemAnim.addUpdateListener(anim -> {
                float s = (float) anim.getAnimatedValue();
                emblemView.setScaleX(s);
                emblemView.setScaleY(s);
            });
            trackAndStart(emblemAnim);

            ValueAnimator glowAnim = ValueAnimator.ofFloat(0.35f, 1.0f);
            glowAnim.setDuration(340L);
            glowAnim.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            glowAnim.addUpdateListener(anim -> {
                glowAlpha = (float) anim.getAnimatedValue();
                invalidate();
            });
            trackAndStart(glowAnim);

            ValueAnimator ringAnim = ValueAnimator.ofFloat(0f, 1f);
            ringAnim.setStartDelay(60L);
            ringAnim.setDuration(520L);
            ringAnim.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            ringAnim.addUpdateListener(anim -> {
                ringProgress = (float) anim.getAnimatedValue();
                invalidate();
            });
            trackAndStart(ringAnim);

            if (wordmarkView != null) {
                ValueAnimator wordmarkAnim = ValueAnimator.ofFloat(0f, 1f);
                wordmarkAnim.setStartDelay(110L);
                wordmarkAnim.setDuration(300L);
                wordmarkAnim.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
                wordmarkAnim.addUpdateListener(anim -> {
                    float f = (float) anim.getAnimatedValue();
                    wordmarkView.setAlpha(f);
                    wordmarkView.setTranslationY(dp(12) * (1f - f));
                });
                trackAndStart(wordmarkAnim);
            }

            AndroidUtilities.runOnUIThread(exitRunnable, 600L);
        } else {
            ValueAnimator emblemAnim = ValueAnimator.ofFloat(1.12f, 1.0f);
            emblemAnim.setDuration(280L);
            emblemAnim.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            emblemAnim.addUpdateListener(anim -> {
                float s = (float) anim.getAnimatedValue();
                emblemView.setScaleX(s);
                emblemView.setScaleY(s);
            });
            trackAndStart(emblemAnim);

            ValueAnimator glowAnim = ValueAnimator.ofFloat(0.25f, 0.8f);
            glowAnim.setDuration(280L);
            glowAnim.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            glowAnim.addUpdateListener(anim -> {
                glowAlpha = (float) anim.getAnimatedValue();
                invalidate();
            });
            trackAndStart(glowAnim);

            AndroidUtilities.runOnUIThread(exitRunnable, 340L);
        }
    }

    public boolean isShowing() {
        return !finished && getParent() != null;
    }

    public void dismissAnimated() {
        if (finished || exiting) {
            return;
        }
        AndroidUtilities.cancelRunOnUIThread(exitRunnable);
        startExitReveal(180L);
    }

    public void cancelImmediate() {
        if (finished) {
            return;
        }
        finished = true;
        exiting = true;
        AndroidUtilities.cancelRunOnUIThread(exitRunnable);
        AndroidUtilities.cancelRunOnUIThread(watchdogRunnable);
        cancelAllAnimators();
        if (particlesView != null) {
            particlesView.setPaused(true);
        }
        detachSelf();
        notifyFinishedOnce();
    }

    private void startExitReveal(long durationMs) {
        if (finished || exiting) {
            return;
        }
        exiting = true;
        setClickable(false);
        setFocusable(false);
        AndroidUtilities.cancelRunOnUIThread(exitRunnable);

        if (style == MirrlyConfig.LAUNCH_INTRO_STYLE_SIGNATURE
                && LiteMode.isEnabled(LiteMode.FLAG_PARTICLES)) {
            if (particlesView != null) {
                particlesView.flingParticles(120f);
            }
            if (getWidth() > 0 && getHeight() > 0) {
                LaunchActivity.makeRipple(getWidth() * 0.5f, getHeight() * 0.5f, 0.72f);
            }
        }

        final float startAlpha = getAlpha();
        final float startScale = emblemView.getScaleX();
        final float endScale = style == MirrlyConfig.LAUNCH_INTRO_STYLE_SIGNATURE ? 1.18f : 1.08f;

        ValueAnimator overlayFade = ValueAnimator.ofFloat(startAlpha, 0f);
        overlayFade.setDuration(durationMs);
        overlayFade.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        overlayFade.addUpdateListener(anim -> setAlpha((float) anim.getAnimatedValue()));

        ValueAnimator emblemExit = ValueAnimator.ofFloat(startScale, endScale);
        emblemExit.setDuration(durationMs);
        emblemExit.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        emblemExit.addUpdateListener(anim -> {
            float s = (float) anim.getAnimatedValue();
            emblemView.setScaleX(s);
            emblemView.setScaleY(s);
        });

        AnimatorSet exitSet = new AnimatorSet();
        if (wordmarkView != null) {
            final float wordmarkStartAlpha = wordmarkView.getAlpha();
            ValueAnimator wordmarkFade = ValueAnimator.ofFloat(wordmarkStartAlpha, 0f);
            wordmarkFade.setDuration(Math.min(160L, durationMs));
            wordmarkFade.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            wordmarkFade.addUpdateListener(anim -> wordmarkView.setAlpha((float) anim.getAnimatedValue()));
            exitSet.playTogether(overlayFade, emblemExit, wordmarkFade);
        } else {
            exitSet.playTogether(overlayFade, emblemExit);
        }

        exitSet.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                completeExit();
            }

            @Override
            public void onAnimationCancel(Animator animation) {
                completeExit();
            }
        });
        trackAndStart(exitSet);
    }

    private void completeExit() {
        if (finished) {
            return;
        }
        finished = true;
        AndroidUtilities.cancelRunOnUIThread(exitRunnable);
        AndroidUtilities.cancelRunOnUIThread(watchdogRunnable);
        if (particlesView != null) {
            particlesView.setPaused(true);
        }
        detachSelf();
        notifyFinishedOnce();
    }

    private void trackAndStart(Animator animator) {
        activeAnimators.add(animator);
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                activeAnimators.remove(animation);
            }

            @Override
            public void onAnimationCancel(Animator animation) {
                activeAnimators.remove(animation);
            }
        });
        animator.start();
    }

    private void cancelAllAnimators() {
        ArrayList<Animator> copy = new ArrayList<>(activeAnimators);
        activeAnimators.clear();
        for (int i = 0; i < copy.size(); i++) {
            copy.get(i).cancel();
        }
    }

    private void detachSelf() {
        if (getParent() instanceof ViewGroup) {
            ((ViewGroup) getParent()).removeView(this);
        }
    }

    private void notifyFinishedOnce() {
        Runnable cb = onFinished;
        onFinished = null;
        if (cb != null) {
            cb.run();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuildGlowShaderIfNeeded(w, h);
    }

    private void rebuildGlowShaderIfNeeded(int w, int h) {
        if (w <= 0 || h <= 0) {
            return;
        }
        if (w == lastGlowW && h == lastGlowH && accentColor == lastGlowAccent) {
            return;
        }
        lastGlowW = w;
        lastGlowH = h;
        lastGlowAccent = accentColor;
        float cx = w * 0.5f;
        float cy = h * 0.5f - (wordmarkView != null ? dp(18) : 0);
        float radius = Math.max(dp(180), Math.min(w, h) * 0.42f);
        int centerAlpha = isDarkTheme ? 58 : 34;
        int midAlpha = isDarkTheme ? 20 : 12;
        glowPaint.setShader(new RadialGradient(
                cx, cy, radius,
                new int[]{
                        ColorUtils.setAlphaComponent(accentColor, centerAlpha),
                        ColorUtils.setAlphaComponent(accentColor, midAlpha),
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.52f, 1f},
                Shader.TileMode.CLAMP
        ));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        int bgColor = backdropBlendProgress >= 1f
                ? targetBgColor
                : ColorUtils.blendARGB(initialSplashBg, targetBgColor, backdropBlendProgress);
        bgPaint.setColor(bgColor);
        canvas.drawRect(0, 0, w, h, bgPaint);

        if (glowPaint.getShader() != null && glowAlpha > 0.005f) {
            glowPaint.setAlpha(Math.min(255, Math.max(0, Math.round(glowAlpha * 255f))));
            float cx = w * 0.5f;
            float cy = h * 0.5f - (wordmarkView != null ? dp(18) : 0);
            float radius = Math.max(dp(180), Math.min(w, h) * 0.42f);
            canvas.drawCircle(cx, cy, radius, glowPaint);
        }

        if (style == MirrlyConfig.LAUNCH_INTRO_STYLE_SIGNATURE
                && ringProgress > 0f && ringProgress < 1f) {
            float cx = w * 0.5f;
            float cy = h * 0.5f - dp(21);
            float radius = dp(54) + (dp(146) - dp(54)) * ringProgress;
            int ringAlpha = Math.round((1f - ringProgress) * (isDarkTheme ? 110f : 86f));
            if (ringAlpha > 0) {
                ringPaint.setColor(ColorUtils.setAlphaComponent(accentColor, ringAlpha));
                canvas.drawCircle(cx, cy, radius, ringPaint);
            }
        }
    }

    @Override
    public void updateColors() {
        targetBgColor = Theme.getColor(Theme.key_windowBackgroundWhite);
        accentColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4);
        isDarkTheme = Theme.isCurrentThemeDark();
        emblemView.updateColors();
        if (wordmarkView != null) {
            wordmarkView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        }
        if (particlesView != null) {
            particlesView.updateColors();
        }
        lastGlowAccent = 0;
        rebuildGlowShaderIfNeeded(getWidth(), getHeight());
        invalidate();
    }

    @Override
    public void addColorKeys(HashSet<Integer> colors) {
        colors.add(Theme.key_windowBackgroundWhite);
        colors.add(Theme.key_windowBackgroundWhiteBlueText4);
        colors.add(Theme.key_windowBackgroundWhiteBlackText);
        emblemView.addColorKeys(colors);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        AndroidUtilities.cancelRunOnUIThread(exitRunnable);
        AndroidUtilities.cancelRunOnUIThread(watchdogRunnable);
        cancelAllAnimators();
        if (particlesView != null) {
            particlesView.setPaused(true);
        }
        if (!finished) {
            finished = true;
            exiting = true;
            notifyFinishedOnce();
        }
    }
}
