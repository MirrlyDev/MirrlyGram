package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BotWebViewVibrationEffect;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.utils.settings.SharedSettings;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.VideoEditedInfo;
import org.telegram.messenger.utils.Choreographer60FpsContent;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundColorProvider;
import org.telegram.ui.Components.voip.CellFlickerDrawable;
import org.telegram.ui.Stories.recorder.FlashViews;
import org.telegram.utils.recorder.round.RoundVideoSession;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;

/** Telegram UI adapter for the standalone Camera2 round-video session. */
public final class InstantCameraView2 extends InstantCameraViewBase {

    private static final long MINIMUM_DURATION_MS = 800L;
    private static final float ZOOM_GESTURE_EFFORT = 1.5f;
    private static final int SWITCH_PREVIEW_BITMAP_SIZE = 180;
    private static final long UI_FRAME_FALLBACK_DELAY_NS = 70_000_000L;
    private static final long CAMERA_FLIP_MINIMUM_DURATION_MS = 580L;

    private final Delegate delegate;
    private final Theme.ResourcesProvider resourcesProvider;
    private final boolean isNewDesign;
    private final int currentAccount = UserConfig.selectedAccount;
    private final int recordingGuid;
    private final boolean secretChat;
    private final View parentView;
    private final CameraContainer cameraContainer;
    private final RoundVideoProgressView progressView;
    private final FrameLayout previewContainer;
    private final TextureView textureView;
    private final FocusIndicatorView focusIndicatorView;
    private final LinearLayout focusLockBadge;
    private final TextView focusLockBadgeText;
    private final BackupImageView textureOverlayView;
    private final LinearLayout buttonsLayout;
    private final RoundZoomBarView zoomBarView;
    private final RoundZoomTutorialOverlay zoomTutorialOverlay;
    private final FlashViews.ImageViewInvertable switchCameraButton;
    private final FlashViews.ImageViewInvertable flashButton;
    private final FlashViews.ImageViewInvertable muteButton;
    private final ImageView muteImageView;
    private final FlashViews flashViews;
    private final int[] screenPosition = new int[2];
    private final Matrix previewBitmapMatrix = new Matrix();
    private final float[] previewBitmapMatrixValues = new float[9];
    private final Paint previewBitmapPaint = new Paint(
            Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG
    );
    private final int buttonIconSize;
    private final int tapTouchSlopSq;

    private RoundVideoSession session;
    private RoundVideoSession.OutputResolution activeOutputResolution;
    private RoundVideoSession.StateInfo stateInfo;
    private RoundVideoSession.CameraCapabilities capabilities;
    private TelegramRoundVideoUpload upload;
    private VideoEditedInfo videoEditedInfo;
    private SendOptions pendingSend;
    private boolean finishRequested;
    /** The host destroyed the view while a send was finishing; the session completes detached. */
    private boolean sendDetached;
    private AnimatorSet visibilityAnimator;
    private ValueAnimator zoomResetAnimator;
    private ValueAnimator cameraFlipAnimator;
    private RLottieDrawable switchCameraDrawable;
    private RLottieDrawable flashOnDrawable;
    private RLottieDrawable flashOffDrawable;
    private RLottieDrawable muteButtonDrawable;
    private boolean startedNotificationSent;
    private boolean resumeNotificationPending;
    private boolean stopNotificationSent;
    private boolean muted;
    private boolean sent;
    private boolean opened;
    private boolean setVisibilityFromPause;
    private boolean drawInitialPlaceholder;
    private boolean switchPlaceholderVisible;
    private boolean cameraFlipInProgress;
    private boolean cameraFlipSessionReady;
    private boolean cameraFlipFirstFrameReady;
    private boolean cameraFlipAnimationCompleted;
    private long cameraFlipStartedRealtimeMs;
    private int cameraFlipGeneration;
    private Bitmap lastBitmap;
    private long lastVisibleDurationMs;
    private float panTranslationY;
    private float animationTranslationY;
    private float pinchStartDistance;
    private float pinchStartRatio = 1f;
    private float currentZoomRatio = 1f;
    private float builtMinZoomRatio = -1f;
    private float builtNativeMaxZoomRatio = -1f;
    private float builtMaxZoomRatio = -1f;
    private boolean builtFrontCamera;
    private boolean builtMacroSupported;
    private int zoomPointerId1 = -1;
    private int zoomPointerId2 = -1;

    private boolean tapCandidate;
    private boolean focusLongPressTriggered;
    private boolean focusAeAfLocked;
    private float tapDownX;
    private float tapDownY;
    private float currentExposureNormalized;
    private float currentExposureEv;
    private boolean exposureDragActive;
    private boolean dragZoomActive;
    private float dragZoomStartY;
    private float dragZoomStartRatio = 1f;
    private boolean canAdjustExposureHere;
    private float exposureDragStartY;
    private float exposureDragStartNorm;
    private float lastHapticExposureNorm;
    private boolean parentPinchIntercepted;
    private final float exposureTouchSlop;
    private final int[] hitLocationTmp = new int[2];
    private boolean pinchZoomActive;
    private boolean tutorialTriggeredThisSession;
    private long tutorialWaitStartMs;
    private boolean heavyOperationsStopped;
    private float previousWindowBrightness = Float.NaN;
    private int textureViewSize;
    private long lastPreviewUiFrameRealtimeNs;
    private boolean recordingUiFallbackRegistered;
    private boolean handlingPreviewTextureInvalidate;

    private final Runnable focusLongPressRunnable = this::triggerPendingFocusLock;

    private void triggerPendingFocusLock() {
        if (!tapCandidate || pinchZoomActive || !opened || cameraFlipInProgress
                || stateInfo == null || !stateInfo.canControlCamera() || session == null) {
            return;
        }
        tapCandidate = false;
        focusLongPressTriggered = true;
        handleFocusLock(textureView, tapDownX, tapDownY, textureView.getWidth(), textureView.getHeight());
    }

    private final Runnable recordingUiFallback = () -> {
        if (!isRecordingState()) return;
        long nowNs = SystemClock.elapsedRealtimeNanos();
        if (lastPreviewUiFrameRealtimeNs == 0L
                || nowNs - lastPreviewUiFrameRealtimeNs >= UI_FRAME_FALLBACK_DELAY_NS) {
            updateRecordingUiFrame();
        }
    };

    private final Runnable showZoomTutorialRunnable = this::showZoomTutorialIfReady;

    private void showZoomTutorialIfReady() {
        if (!opened || !isRecordingState() || !shouldShowZoomPill()) {
            return;
        }
        if (capabilities == null || capabilities.getActiveFacing() == null) {
            // Wait briefly for real Camera2 lens discovery so ultra-wide/macro steps match hardware.
            if (SystemClock.elapsedRealtime() - tutorialWaitStartMs < 1400L) {
                AndroidUtilities.cancelRunOnUIThread(showZoomTutorialRunnable);
                AndroidUtilities.runOnUIThread(showZoomTutorialRunnable, 140L);
                return;
            }
        }
        if (MirrlyConfig.shouldShowRoundVideoZoomTutorial()) {
            boolean front = isFrontFacingActiveOrConfigured();
            float minZoom = getMinimumZoomRatio();
            boolean hasUw = minZoom < 0.98f;
            boolean macroSupported = !front && capabilities != null && capabilities.isMacroSupported();
            boolean macroDedicated = macroSupported && capabilities.isMacroDedicated();
            zoomTutorialOverlay.configureCapabilities(hasUw, minZoom, front, macroSupported, macroDedicated);
            zoomTutorialOverlay.show();
        }
    }

    public InstantCameraView2(
            Context context,
            Delegate delegate,
            Theme.ResourcesProvider resourcesProvider,
            boolean isNewDesign
    ) {
        super(context);
        this.delegate = delegate;
        this.resourcesProvider = resourcesProvider;
        this.isNewDesign = isNewDesign;
        recordingGuid = delegate.getClassGuid();
        secretChat = delegate.isSecretChat();
        parentView = delegate.getFragmentView();
        int touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        tapTouchSlopSq = touchSlop * touchSlop;
        exposureTouchSlop = Math.max(dp(5), touchSlop * 0.65f);
        setWillNotDraw(false);

        flashViews = new FlashViews(context, null, this, null);
        flashViews.setWarmth(0.5f);
        addView(flashViews.backgroundView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                LayoutHelper.MATCH_PARENT,
                Gravity.FILL
        ));

        cameraContainer = new CameraContainer(context);
        cameraContainer.setMotionEventSplittingEnabled(false);
        progressView = new RoundVideoProgressView(context);
        progressView.setMotionEventSplittingEnabled(false);
        previewContainer = new FrameLayout(context);
        previewContainer.setMotionEventSplittingEnabled(false);
        textureView = createTextureView(context);
        previewContainer.addView(textureView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                LayoutHelper.MATCH_PARENT,
                Gravity.FILL
        ));
        focusIndicatorView = new FocusIndicatorView(context);
        previewContainer.addView(focusIndicatorView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                LayoutHelper.MATCH_PARENT,
                Gravity.FILL
        ));
        focusLockBadge = new LinearLayout(context);
        focusLockBadge.setOrientation(LinearLayout.HORIZONTAL);
        focusLockBadge.setGravity(Gravity.CENTER_VERTICAL);
        focusLockBadge.setPadding(dp(9), dp(4), dp(10), dp(4));
        focusLockBadge.setVisibility(GONE);
        focusLockBadge.setAlpha(0f);
        GradientDrawable lockBadgeBg = new GradientDrawable();
        lockBadgeBg.setShape(GradientDrawable.RECTANGLE);
        lockBadgeBg.setCornerRadius(dp(14));
        lockBadgeBg.setColor(0xB8111318);
        lockBadgeBg.setStroke(dp(1), 0xB8FFCA28);
        focusLockBadge.setBackground(lockBadgeBg);
        ImageView lockBadgeIcon = new ImageView(context);
        lockBadgeIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        lockBadgeIcon.setImageResource(R.drawable.outline_header_lock_24);
        lockBadgeIcon.setColorFilter(new PorterDuffColorFilter(0xFFFFCA28, PorterDuff.Mode.SRC_IN));
        focusLockBadgeText = new TextView(context);
        focusLockBadgeText.setTypeface(AndroidUtilities.bold());
        focusLockBadgeText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        focusLockBadgeText.setSingleLine(true);
        focusLockBadgeText.setEllipsize(TextUtils.TruncateAt.END);
        focusLockBadgeText.setTextColor(0xFFFFE082);
        focusLockBadgeText.setText(LocaleController.getString(R.string.MirrlyRoundFocusLocked));
        if (LocaleController.isRTL) {
            focusLockBadge.addView(focusLockBadgeText, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 5, 0));
            focusLockBadge.addView(lockBadgeIcon, LayoutHelper.createLinear(13, 13));
        } else {
            focusLockBadge.addView(lockBadgeIcon, LayoutHelper.createLinear(13, 13, 0, 0, 5, 0));
            focusLockBadge.addView(focusLockBadgeText, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        }
        ScaleStateListAnimator.apply(focusLockBadge, 0.04f, 1.4f);
        focusLockBadge.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            if (session != null && focusAeAfLocked) {
                session.unlockFocus();
            }
        });
        previewContainer.addView(focusLockBadge, LayoutHelper.createFrame(
                LayoutHelper.WRAP_CONTENT,
                LayoutHelper.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL,
                16,
                14,
                16,
                0
        ));
        Paint placeholderDimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        placeholderDimPaint.setColor(Color.argb(40, 0, 0, 0));
        textureOverlayView = new BackupImageView(context) {
            private final CellFlickerDrawable flickerDrawable = new CellFlickerDrawable();

            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                if (!drawInitialPlaceholder) return;
                float radius = Math.min(getWidth(), getHeight()) * 0.5f;
                AndroidUtilities.rectTmp.set(0, 0, getWidth(), getHeight());
                canvas.drawRoundRect(AndroidUtilities.rectTmp, radius, radius, placeholderDimPaint);
                AndroidUtilities.rectTmp.inset(dp(1), dp(1));
                flickerDrawable.setParentWidth(getWidth());
                flickerDrawable.draw(canvas, AndroidUtilities.rectTmp, radius, null);
                invalidate();
            }
        };
        textureOverlayView.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View target, Outline outline) {
                outline.setOval(0, 0, target.getWidth(), target.getHeight());
            }
        });
        textureOverlayView.setClipToOutline(true);
        previewContainer.addView(textureOverlayView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                LayoutHelper.MATCH_PARENT,
                Gravity.FILL
        ));
        progressView.addView(previewContainer, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                LayoutHelper.MATCH_PARENT,
                Gravity.FILL,
                14,
                14,
                14,
                14
        ));
        cameraContainer.addView(progressView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                LayoutHelper.MATCH_PARENT,
                Gravity.FILL
        ));
        addView(cameraContainer, new LayoutParams(
                AndroidUtilities.roundPlayingMessageSize,
                AndroidUtilities.roundPlayingMessageSize,
                Gravity.CENTER
        ));
        addView(flashViews.foregroundView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                LayoutHelper.MATCH_PARENT,
                Gravity.FILL
        ));

        buttonsLayout = new LinearLayout(context);
        buttonsLayout.setOrientation(LinearLayout.HORIZONTAL);
        buttonsLayout.setPadding(dp(6), dp(6), dp(6), dp(6));
        addView(buttonsLayout, LayoutHelper.createFrame(
                LayoutHelper.WRAP_CONTENT,
                56,
                Gravity.LEFT | Gravity.BOTTOM,
                1,
                0,
                0,
                0
        ));

        switchCameraButton = new FlashViews.ImageViewInvertable(context);
        switchCameraButton.setScaleType(ImageView.ScaleType.CENTER);
        switchCameraButton.setContentDescription(
                LocaleController.getString(R.string.AccDescrSwitchCamera)
        );
        buttonsLayout.addView(switchCameraButton, LayoutHelper.createLinear(44, 44));
        switchCameraButton.setOnClickListener(view -> switchCamera());

        flashButton = new FlashViews.ImageViewInvertable(context);
        flashButton.setScaleType(ImageView.ScaleType.CENTER);
        buttonsLayout.addView(flashButton, LayoutHelper.createLinear(44, 44));
        flashButton.setOnClickListener(view -> toggleFlash());

        muteButton = new FlashViews.ImageViewInvertable(context);
        muteButton.setScaleType(ImageView.ScaleType.CENTER);
        ScaleStateListAnimator.apply(muteButton, 0.08f, 1.4f);
        buttonsLayout.addView(muteButton, LayoutHelper.createLinear(44, 44));
        muteButton.setOnClickListener(view -> toggleMute());

        buttonIconSize = dp(isNewDesign ? 24 : 28);
        switchCameraDrawable = new RLottieDrawable(
                R.raw.roundcamera_flip,
                buttonIconSize,
                buttonIconSize
        );
        switchCameraDrawable.setCallback(switchCameraButton);
        switchCameraDrawable.setCurrentFrame(switchCameraDrawable.getFramesCount() - 1);
        switchCameraButton.setImageDrawable(switchCameraDrawable);
        updateFlashIcon();
        muteButtonDrawable = new RLottieDrawable(
                R.raw.media_mute_unmute,
                buttonIconSize,
                buttonIconSize,
                true,
                null
        );
        muteButtonDrawable.multiplySpeed(1.5f);
        muteButtonDrawable.setCallback(muteButton);
        muteButton.setImageDrawable(muteButtonDrawable);
        updateMuteButtonUi(false);

        if (!isNewDesign) {
            flashViews.add(switchCameraButton);
            flashViews.add(flashButton);
            flashViews.add(muteButton);
        } else if (resourcesProvider != null && !resourcesProvider.isDark()) {
            switchCameraButton.setInvert(0.6f);
            flashButton.setInvert(0.6f);
            muteButton.setInvert(0.6f);
        }

        muteImageView = new ImageView(context);
        muteImageView.setScaleType(ImageView.ScaleType.CENTER);
        muteImageView.setImageResource(R.drawable.video_mute);
        muteImageView.setAlpha(0f);
        addView(muteImageView, LayoutHelper.createFrame(48, 48, Gravity.CENTER));

        zoomTutorialOverlay = new RoundZoomTutorialOverlay(
                context,
                resourcesProvider,
                new RoundZoomTutorialOverlay.Listener() {
                    @Override
                    public void onDimProgressChanged(float dimProgress) {
                        delegate.onZoomTutorialDimChanged(dimProgress);
                    }

                    @Override
                    public void onTutorialShownSettled() {
                        MirrlyConfig.consumeRoundVideoZoomTutorial();
                    }

                    @Override
                    public void onTutorialDismissed(boolean neverShowAgain) {
                        if (neverShowAgain) {
                            MirrlyConfig.dismissRoundVideoZoomTutorialForever();
                        } else {
                            MirrlyConfig.consumeRoundVideoZoomTutorial();
                        }
                    }
                }
        );
        addView(zoomTutorialOverlay, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                LayoutHelper.MATCH_PARENT,
                Gravity.FILL
        ));

        zoomBarView = new RoundZoomBarView(context, new RoundZoomBarView.Delegate() {
            @Override
            public void onZoomRatioSelected(float targetRatio, boolean animated) {
                if (session == null || !canAcceptZoomControl()) {
                    return;
                }
                if (zoomResetAnimator != null) zoomResetAnimator.cancel();
                currentZoomRatio = clamp(targetRatio, Math.min(1f, getMinimumZoomRatio()), getMaximumZoomRatio());
                session.setZoomRatio(currentZoomRatio);
            }

            @Override
            public void onZoomInteractionChanged(boolean dragging) {
                if (zoomTutorialOverlay.isShowing()) {
                    zoomTutorialOverlay.invalidate();
                }
            }

            @Override
            public void onMacroToggled(boolean enabled) {
                if (session == null || !canAcceptZoomControl()) {
                    return;
                }
                if (zoomResetAnimator != null) zoomResetAnimator.cancel();
                if (enabled) {
                    currentZoomRatio = 1f;
                    zoomBarView.setZoomRatio(1f, false);
                }
                boolean accepted = session.setMacroEnabled(enabled);
                boolean effectiveMacro = accepted ? enabled : (capabilities != null && capabilities.isMacroActive());
                zoomBarView.setMacroActive(effectiveMacro);
            }
        });
        zoomBarView.setVisibility(GONE);
        zoomBarView.setAlpha(0f);
        zoomBarView.setDarkTheme(!isNewDesign || (resourcesProvider != null ? resourcesProvider.isDark() : Theme.isCurrentThemeDark()));
        zoomTutorialOverlay.setAnchorZoomView(zoomBarView);
        addView(zoomBarView, LayoutHelper.createFrame(
                LayoutHelper.WRAP_CONTENT,
                LayoutHelper.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM
        ));

        textureView.setOnTouchListener(this::handleZoomTouch);
        super.setVisibility(INVISIBLE);
    }

    @Override
    public void setButtonsBackground(
            BlurredBackgroundDrawableViewFactory factory,
            BlurredBackgroundColorProvider colorProvider
    ) {
        BlurredBackgroundDrawable drawable = factory.create(buttonsLayout, colorProvider);
        drawable.setLiquidGlassEffectAllowed(true);
        drawable.setPadding(dp(6));
        drawable.setRadius(dp(21));
        buttonsLayout.setBackground(drawable);

        zoomBarView.setBlurredBackground(factory, colorProvider);
        zoomTutorialOverlay.setBlurredBackground(factory, colorProvider);
    }

    @Override
    public void setInternalPadding(int padding) {
        setPadding(0, 0, 0, padding);
        zoomTutorialOverlay.setBottomPassThroughInset(padding);
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        buttonsLayout.setAlpha(0f);
        zoomBarView.setAlpha(0f);
        cameraContainer.setAlpha(0f);
        cameraContainer.setScaleX(setVisibilityFromPause ? 1f : 0.1f);
        cameraContainer.setScaleY(setVisibilityFromPause ? 1f : 0.1f);
        cameraContainer.setTranslationX(0f);
        muteImageView.setAlpha(0f);
        muteImageView.setScaleX(1f);
        muteImageView.setScaleY(1f);
        progressView.getPaint().setAlpha(0);
        try {
            Activity activity = (Activity) getContext();
            if (visibility == VISIBLE) {
                activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            } else {
                activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    @Override
    public void destroy(boolean async) {
        AndroidUtilities.cancelRunOnUIThread(showZoomTutorialRunnable);
        AndroidUtilities.cancelRunOnUIThread(focusLongPressRunnable);
        zoomTutorialOverlay.resetImmediate();
        zoomBarView.collapseImmediate();
        focusIndicatorView.hideImmediate();
        setFocusLockBadgeVisible(false, false);
        setRecordingUiFrameClockActive(false);
        cancelCameraFlipAnimation();
        if (zoomResetAnimator != null) zoomResetAnimator.cancel();
        if (session != null && isSendFinishing()) {
            // The output is still being produced: the session keeps finishing on its own and
            // the message is sent from onCompleted, so neither the session nor the upload goes.
            sendDetached = true;
            session.release();
        } else if (session != null) {
            session.release();
            session = null;
        }
        if (upload != null && !sendDetached) {
            upload.release(!sent);
            upload = null;
        }
        setScreenFlashEnabled(false);
        MediaController.getInstance().requestRecordAudioFocus(false);
        startHeavyOperations();
    }

    @Override
    public void togglePause() {
        if (session == null || stateInfo == null) return;
        if (stateInfo.getState() == RoundVideoSession.State.RECORDING) {
            pauseForPreview();
        } else if (stateInfo.getState() == RoundVideoSession.State.PREVIEWING) {
            // Refused at the duration limit: the host keeps showing the paused preview.
            if (!session.resumeRecording()) return;
            videoEditedInfo = null;
            resumeNotificationPending = true;
            stopNotificationSent = false;
        }
    }

    @Override
    public boolean isPaused() {
        return stateInfo != null && (
                stateInfo.getState() == RoundVideoSession.State.PAUSING
                        || stateInfo.getState() == RoundVideoSession.State.PREVIEWING
                        || stateInfo.getState() == RoundVideoSession.State.RESUMING
        );
    }

    @Override
    public void showCamera(boolean fromPaused) {
        if (session != null) return;
        setVisibilityFromPause = fromPaused;
        setVisibility(VISIBLE);
        progressView.getPaint().setAlpha(255);
        sent = false;
        muted = false;
        muteImageView.animate().cancel();
        muteImageView.setAlpha(0f);
        muteImageView.setScaleX(1f);
        muteImageView.setScaleY(1f);
        updateMuteButtonUi(false);
        pendingSend = null;
        finishRequested = false;
        startedNotificationSent = false;
        stopNotificationSent = false;
        lastVisibleDurationMs = 0L;
        tutorialTriggeredThisSession = false;
        AndroidUtilities.cancelRunOnUIThread(showZoomTutorialRunnable);
        AndroidUtilities.cancelRunOnUIThread(focusLongPressRunnable);
        zoomTutorialOverlay.resetImmediate();
        if (zoomResetAnimator != null) zoomResetAnimator.cancel();
        currentZoomRatio = 1f;
        builtMinZoomRatio = -1f;
        builtNativeMaxZoomRatio = -1f;
        builtMaxZoomRatio = -1f;
        builtFrontCamera = false;
        capabilities = null;
        focusAeAfLocked = false;
        focusLongPressTriggered = false;
        exposureDragActive = false;
        currentExposureNormalized = 0f;
        currentExposureEv = 0f;
        setFocusLockBadgeVisible(false, false);
        updateFocusLockBadgeUi();
        focusIndicatorView.hideImmediate();
        zoomBarView.collapseImmediate();
        zoomBarView.setZoomRatio(1f, false);
        updateZoomPill(false);
        progressView.setProgress(0f);
        showInitialPlaceholder();
        upload = new TelegramRoundVideoUpload(currentAccount, secretChat);
        activeOutputResolution = SharedSettings.roundVideoOutputResolution.get();
        int cameraPolicy = org.telegram.messenger.mirrly.MirrlyConfig.getRoundVideoCameraPolicy();
        RoundVideoSession.CameraFacing initialFacing;
        if (cameraPolicy == org.telegram.messenger.mirrly.MirrlyConfig.ROUND_CAMERA_BACK) {
            initialFacing = RoundVideoSession.CameraFacing.BACK;
        } else if (cameraPolicy == org.telegram.messenger.mirrly.MirrlyConfig.ROUND_CAMERA_LAST) {
            initialFacing = SharedSettings.roundVideoLastCamera.get();
        } else {
            initialFacing = RoundVideoSession.CameraFacing.FRONT;
        }
        session = new RoundVideoSession.Builder(getContext(), textureView)
                .setOutputDirectory(new File(ApplicationLoader.getFilesDirFixed(), "cache"))
                .setInitialFacing(initialFacing)
                .setOutputResolution(activeOutputResolution)
                .setVideoBitrate(SharedSettings.roundVideoVideoBitrate.get())
                .setCameraResolution(SharedSettings.roundVideoCameraResolution.get())
                .setFrameRate(SharedSettings.roundVideoFrameRate.get())
                .setCompositionEnabled(SharedSettings.roundVideoComposition.get())
                .setZoomMode(SharedSettings.roundVideoZoomMode.get())
                .setAppendOnlyOutput(secretChat)
                .setListener(sessionListener)
                .setOutputListener(upload)
                .setScreenFlashController(this::setScreenFlashEnabled)
                .build();
        MediaController.getInstance().requestRecordAudioFocus(true);
        session.start();
        startAnimation(true, fromPaused);
    }

    @Override
    public void startAnimation(boolean open, boolean fromPaused) {
        dispatchAnimationState(open, fromPaused);
        if (visibilityAnimator != null) {
            visibilityAnimator.removeAllListeners();
            visibilityAnimator.cancel();
        }
        MediaController.getInstance().setRoundPipHidden(open);
        if (open && !opened) {
            cameraContainer.setTranslationX(0f);
            animationTranslationY = fromPaused ? 0f : getMeasuredHeight() * 0.5f;
            updateTranslationY();
        }
        opened = open;
        if (!open) {
            AndroidUtilities.cancelRunOnUIThread(showZoomTutorialRunnable);
            AndroidUtilities.cancelRunOnUIThread(focusLongPressRunnable);
            zoomTutorialOverlay.dismiss(false, false);
            zoomBarView.collapseImmediate();
        } else {
            maybeScheduleZoomTutorial();
        }
        if (parentView != null) parentView.invalidate();
        float targetTranslationX = !open
                && Math.max(getCurrentDurationMs(), lastVisibleDurationMs) > 300L
                ? dp(24) - getMeasuredWidth() * 0.5f
                : 0f;
        ValueAnimator translationYAnimator = ValueAnimator.ofFloat(
                open ? 1f : 0f,
                open ? 0f : 1f
        );
        translationYAnimator.addUpdateListener(animation -> {
            animationTranslationY = fromPaused
                    ? 0f
                    : getMeasuredHeight() * 0.5f * (float) animation.getAnimatedValue();
            updateTranslationY();
        });
        visibilityAnimator = new AnimatorSet();
        visibilityAnimator.playTogether(
                ObjectAnimator.ofFloat(buttonsLayout, View.ALPHA, open ? 1f : 0f),
                ObjectAnimator.ofFloat(zoomBarView, View.ALPHA, open && shouldShowZoomPill() ? 1f : 0f),
                ObjectAnimator.ofFloat(cameraContainer, View.ALPHA, open ? 1f : 0f),
                ObjectAnimator.ofFloat(cameraContainer, View.SCALE_X, open ? 1f : 0.1f),
                ObjectAnimator.ofFloat(cameraContainer, View.SCALE_Y, open ? 1f : 0.1f),
                ObjectAnimator.ofFloat(cameraContainer, View.TRANSLATION_X, targetTranslationX),
                ObjectAnimator.ofFloat(muteImageView, View.ALPHA, muted && open ? 1f : 0f),
                translationYAnimator
        );
        visibilityAnimator.setDuration(180L);
        visibilityAnimator.setInterpolator(new DecelerateInterpolator());
        if (!open) {
            visibilityAnimator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (animation == visibilityAnimator) {
                        hideCamera(true);
                        setVisibilityFromPause = false;
                        setVisibility(INVISIBLE);
                    }
                }
            });
        } else {
            setTranslationX(0f);
        }
        visibilityAnimator.start();
    }

    @Override
    public RectF getCameraRect() {
        textureView.getLocationOnScreen(screenPosition);
        return new RectF(
                screenPosition[0],
                screenPosition[1],
                screenPosition[0] + textureView.getWidth(),
                screenPosition[1] + textureView.getHeight()
        );
    }

    @Override
    public void changeVideoPreviewState(int state, float progress) {
        if (session == null || stateInfo == null
                || stateInfo.getState() != RoundVideoSession.State.PREVIEWING) {
            return;
        }
        applyExternalTrim();
        if (state == 0) {
            session.playPreview();
        } else if (state == 1) {
            session.pausePreview();
        } else if (state == 2) {
            session.seekPreview((long) (progress * stateInfo.getRecordedDurationMs()));
        }
    }

    @Override
    public void send(
            int state,
            boolean notify,
            int scheduleDate,
            int scheduleRepeatPeriod,
            int ttl,
            long effectId,
            long stars
    ) {
        if (session == null || stateInfo == null) return;
        if (state == 3) {
            pauseForPreview();
            return;
        }
        if (state != 1 && state != 4 || pendingSend != null) return;
        long duration = getCurrentDurationMs();
        if (duration < MINIMUM_DURATION_MS) {
            NotificationCenter.getInstance(currentAccount).postNotificationName(
                    NotificationCenter.audioRecordTooShort,
                    recordingGuid,
                    true,
                    (int) duration
            );
            cancel(false);
            return;
        }
        if (stateInfo.getState() == RoundVideoSession.State.RECORDING) {
            postRecordStopped(5);
        }
        // A resume in progress must not bring the host back into the recording state.
        resumeNotificationPending = false;
        pendingSend = new SendOptions(
                notify,
                scheduleDate,
                scheduleRepeatPeriod,
                ttl,
                effectId,
                stars
        );
        finishPendingSend();
    }

    private boolean isSendFinishing() {
        return pendingSend != null
                && finishRequested
                && session != null
                && session.getStateInfo().getState() == RoundVideoSession.State.FINISHING;
    }

    /** Finishes a requested send once the session can finish: PAUSING and RESUMING defer it. */
    private void finishPendingSend() {
        if (pendingSend == null || finishRequested || session == null || stateInfo == null) return;
        RoundVideoSession.State state = stateInfo.getState();
        if (state == RoundVideoSession.State.PREVIEWING) {
            applyExternalTrim();
        } else if (state != RoundVideoSession.State.RECORDING) {
            return;
        }
        finishRequested = session.finish(!muted);
    }

    @Override
    public void cancel(boolean byGesture) {
        // A send that is already finishing is not cancelled by a late back press or gesture.
        if (isSendFinishing()) return;
        // Refused once the result was delivered: the recording is being sent.
        if (session == null || !session.cancel()) return;
        pendingSend = null;
        postRecordStopped(byGesture ? 0 : 6);
        if (upload != null) upload.release(true);
        upload = null;
        MediaController.getInstance().requestRecordAudioFocus(false);
        startAnimation(false, false);
    }

    @Override
    public View getButtonsLayout() {
        return buttonsLayout;
    }

    @Override
    public View getZoomButtonsLayout() {
        return zoomBarView;
    }

    @Override
    public View getMuteImageView() {
        return muteImageView;
    }

    @Override
    public Paint getPaint() {
        return progressView.getPaint();
    }

    @Override
    public void hideCamera(boolean async) {
        AndroidUtilities.cancelRunOnUIThread(showZoomTutorialRunnable);
        zoomTutorialOverlay.resetImmediate();
        destroy(async);
        cameraContainer.setTranslationX(0f);
        animationTranslationY = 0f;
        updateTranslationY();
        cameraContainer.setImageReceiver(null);
        MediaController.getInstance().resumeByRewind();
    }

    @Override
    public TextureView getTextureView() {
        return textureView;
    }

    @Override
    public InstantCameraViewBase.InstantViewCameraContainer getCameraContainer() {
        return cameraContainer;
    }

    @Override
    public void setIsMessageTransition(boolean messageTransition) {
        cameraContainer.messageTransition = messageTransition;
    }

    @Override
    public void resetCameraFile() {
    }

    @Override
    public void onPanTranslationUpdate(float translationY) {
        panTranslationY = translationY * 0.5f;
        updateTranslationY();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN
                && event.getY() > getMeasuredHeight() - getPaddingBottom()) {
            return false;
        }
        if (handleRootPinchTouch(event)) {
            return true;
        }
        return true;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        if (zoomTutorialOverlay.isShowing()) {
            return super.onInterceptTouchEvent(event);
        }
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_POINTER_DOWN && event.getPointerCount() >= 2 && canAcceptZoomControl()) {
            int actionIdx = event.getActionIndex();
            int existingIdx = zoomPointerId1 >= 0 ? event.findPointerIndex(zoomPointerId1) : -1;
            int otherIdx = (existingIdx >= 0 && existingIdx != actionIdx)
                    ? existingIdx
                    : (actionIdx == 0 ? 1 : 0);
            if (!isEventInsideInteractiveControls(event, otherIdx)
                    && !isEventInsideInteractiveControls(event, actionIdx)) {
                AndroidUtilities.cancelRunOnUIThread(focusLongPressRunnable);
                tapCandidate = false;
                dragZoomActive = false;
                finishExposureDragIfNeeded();
                startPinchFromEvent(event, otherIdx, actionIdx);
                parentPinchIntercepted = pinchZoomActive;
                if (pinchZoomActive) {
                    return true;
                }
            }
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            parentPinchIntercepted = false;
        }
        return super.onInterceptTouchEvent(event);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        AndroidUtilities.cancelRunOnUIThread(showZoomTutorialRunnable);
        AndroidUtilities.cancelRunOnUIThread(focusLongPressRunnable);
        zoomTutorialOverlay.resetImmediate();
        focusIndicatorView.hideImmediate();
        setFocusLockBadgeVisible(false, false);
        setScreenFlashEnabled(false);
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != VISIBLE) pauseForHiddenWindow();
    }

    /**
     * The camera is evicted and the microphone silenced in the background, so an active recording
     * is kept as a paused preview, and preview playback stops.
     */
    private void pauseForHiddenWindow() {
        if (session == null || stateInfo == null) return;
        if (stateInfo.getState() == RoundVideoSession.State.RECORDING) {
            pauseForPreview();
        } else if (stateInfo.isPreviewPlaying()) {
            session.pausePreview();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int newSize = MeasureSpec.getSize(heightMeasureSpec) - getPaddingBottom()
                > MeasureSpec.getSize(widthMeasureSpec) * 1.3f
                ? AndroidUtilities.roundPlayingMessageSize
                : AndroidUtilities.roundMessageSize;
        if (textureViewSize != newSize) {
            textureViewSize = newSize;
            cameraContainer.getLayoutParams().width = newSize + dp(28);
            cameraContainer.getLayoutParams().height = newSize + dp(28);
            ((LayoutParams) muteImageView.getLayoutParams()).topMargin = newSize / 2 - dp(24);
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        int width = MeasureSpec.makeMeasureSpec(getMeasuredWidth(), MeasureSpec.EXACTLY);
        int height = MeasureSpec.makeMeasureSpec(getMeasuredHeight(), MeasureSpec.EXACTLY);
        flashViews.backgroundView.measure(width, height);
        flashViews.foregroundView.measure(width, height);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        positionZoomBar();
    }

    private void positionZoomBar() {
        int w = getMeasuredWidth();
        int h = getMeasuredHeight();
        int barW = zoomBarView.getMeasuredWidth();
        int barH = zoomBarView.getMeasuredHeight();
        if (w <= 0 || h <= 0 || barW <= 0 || barH <= 0) {
            return;
        }
        int barLeft = (w - barW) / 2;
        int circleBottom = cameraContainer.getBottom() - dp(14);
        int maxViewBottom = h - getPaddingBottom() - dp(62) + dp(7);
        int desiredViewBottom = circleBottom + dp(14) + dp(44) + dp(7);
        int viewBottom = Math.min(desiredViewBottom, maxViewBottom);
        int viewTop = Math.max(dp(12), viewBottom - barH);
        zoomBarView.layout(barLeft, viewTop, barLeft + barW, viewTop + barH);
        zoomTutorialOverlay.setBottomPassThroughInset(getPaddingBottom());
        zoomTutorialOverlay.syncCardPosition();
    }

    private boolean isRecordingState() {
        return stateInfo != null
                && stateInfo.getState() == RoundVideoSession.State.RECORDING;
    }

    private void setRecordingUiFrameClockActive(boolean active) {
        if (active == recordingUiFallbackRegistered) return;
        recordingUiFallbackRegistered = active;
        lastPreviewUiFrameRealtimeNs = 0L;
        if (active) {
            Choreographer60FpsContent.getInstance().addFrameCallback(
                    recordingUiFallback,
                    30
            );
        } else {
            Choreographer60FpsContent.getInstance().removeFrameCallback(recordingUiFallback);
        }
        dispatchRecordingUiFrameClockActive(active);
    }

    private void updateRecordingUiFrame() {
        RoundVideoSession.StateInfo info = stateInfo;
        if (info == null || info.getState() != RoundVideoSession.State.RECORDING) return;
        long duration = Math.min(
                info.getMaximumDurationMs(),
                info.getRecordedDurationMs()
                        + SystemClock.elapsedRealtime()
                        - info.getRecordingStartedAtRealtimeMs()
        );
        lastVisibleDurationMs = duration;
        progressView.setProgress(duration / (float) info.getMaximumDurationMs());
        dispatchRecordingUiFrame(duration);
    }

    private final RoundVideoSession.Listener sessionListener = new RoundVideoSession.Listener() {
        @Override
        public void onStateChanged(@NonNull RoundVideoSession.StateInfo info) {
            RoundVideoSession.State previous = stateInfo == null ? null : stateInfo.getState();
            stateInfo = info;
            if (previous == RoundVideoSession.State.RECORDING
                    && info.getState() != RoundVideoSession.State.RECORDING) {
                saveLastCameraBitmap(true);
            }
            lastVisibleDurationMs = Math.max(lastVisibleDurationMs, info.getRecordedDurationMs());
            if (info.getState() == RoundVideoSession.State.RECORDING) {
                stopHeavyOperations();
                hideInitialPlaceholder();
                setRecordingUiFrameClockActive(true);
                updateRecordingUiFrame();
                maybeScheduleZoomTutorial();
                if (!startedNotificationSent) {
                    startedNotificationSent = true;
                    NotificationCenter.getInstance(currentAccount).postNotificationName(
                            NotificationCenter.recordStarted,
                            recordingGuid,
                            false
                    );
                } else if (resumeNotificationPending) {
                    resumeNotificationPending = false;
                    NotificationCenter.getInstance(currentAccount).postNotificationName(
                            NotificationCenter.recordResumed
                    );
                }
            } else {
                AndroidUtilities.cancelRunOnUIThread(focusLongPressRunnable);
                exposureDragActive = false;
                dragZoomActive = false;
                parentPinchIntercepted = false;
                pinchZoomActive = false;
                if (info.getState() != RoundVideoSession.State.STARTING
                        && info.getState() != RoundVideoSession.State.RESUMING) {
                    currentExposureNormalized = 0f;
                    currentExposureEv = 0f;
                    focusIndicatorView.hideImmediate();
                    setFocusLockBadgeVisible(false, false);
                    if (Math.abs(currentZoomRatio - 1f) > 0.001f) {
                        if (zoomResetAnimator != null) zoomResetAnimator.cancel();
                        currentZoomRatio = 1f;
                        zoomBarView.collapseImmediate();
                        zoomBarView.setZoomRatio(1f, false);
                    }
                }
                setRecordingUiFrameClockActive(false);
                progressView.setProgress(
                        info.getRecordedDurationMs() / (float) info.getMaximumDurationMs()
                );
            }
            if (info.getState() == RoundVideoSession.State.COMPLETED
                    || info.getState() == RoundVideoSession.State.ERROR
                    || info.getState() == RoundVideoSession.State.RELEASED) {
                cancelCameraFlipAnimation();
                startHeavyOperations();
            }
            if (previous == RoundVideoSession.State.RECORDING
                    && info.getState() == RoundVideoSession.State.PAUSING) {
                postRecordStopped(2);
            }
            updateButtons();
            if (pendingSend != null && !finishRequested) {
                AndroidUtilities.runOnUIThread(InstantCameraView2.this::finishPendingSend);
            }
            if (info.isPreviewPlaying() && getWindowVisibility() != VISIBLE) {
                AndroidUtilities.runOnUIThread(InstantCameraView2.this::pauseForHiddenWindow);
            }
        }

        @Override
        public void onCameraCapabilitiesChanged(
                @NonNull RoundVideoSession.CameraCapabilities cameraCapabilities
        ) {
            capabilities = cameraCapabilities;
            if (cameraCapabilities.getActiveFacing() != null
                    && org.telegram.messenger.mirrly.MirrlyConfig.getRoundVideoCameraPolicy() == org.telegram.messenger.mirrly.MirrlyConfig.ROUND_CAMERA_LAST) {
                SharedSettings.roundVideoLastCamera.set(cameraCapabilities.getActiveFacing());
            }
            builtMinZoomRatio = -1f;
            builtNativeMaxZoomRatio = -1f;
            builtMaxZoomRatio = -1f;
            updateButtons();
            maybeScheduleZoomTutorial();
        }

        @Override
        public void onCameraSwitchStarted(@NonNull RoundVideoSession.CameraFacing facing) {
            AndroidUtilities.cancelRunOnUIThread(focusLongPressRunnable);
            exposureDragActive = false;
            dragZoomActive = false;
            parentPinchIntercepted = false;
            pinchZoomActive = false;
            currentExposureNormalized = 0f;
            currentExposureEv = 0f;
            focusIndicatorView.hideImmediate();
            setFocusLockBadgeVisible(false, false);
            if (zoomResetAnimator != null) zoomResetAnimator.cancel();
            currentZoomRatio = 1f;
            zoomBarView.collapseImmediate();
            zoomBarView.setZoomRatio(1f, false);
            startCameraFlipAnimation(facing);
        }

        @Override
        public void onCameraSwitchCompleted(@NonNull RoundVideoSession.CameraFacing facing) {
            cameraFlipSessionReady = true;
            FileLog.d("RoundVideo camera flip session ready: facing=" + facing
                    + ", elapsedMs=" + getCameraFlipElapsedMs());
            maybeFinishCameraFlip();
        }

        @Override
        public void onCameraSwitchFirstFrame() {
            cameraFlipFirstFrameReady = true;
            FileLog.d("RoundVideo camera flip first frame: elapsedMs="
                    + getCameraFlipElapsedMs());
            hideCameraSwitchPlaceholder(true);
            maybeFinishCameraFlip();
        }

        @Override
        public void onFocusChanged(float nx, float ny, boolean locked) {
            focusIndicatorView.onFocusLocked(locked);
        }

        @Override
        public void onFocusLockStateChanged(boolean aeAfLocked, float nx, float ny) {
            focusAeAfLocked = aeAfLocked;
            updateFocusLockBadgeUi();
            setFocusLockBadgeVisible(aeAfLocked, true);
        }

        @Override
        public void onZoomRatioChanged(float zoomRatio) {
            if (zoomResetAnimator != null) zoomResetAnimator.cancel();
            float minAllowed = Math.min(1f, getMinimumZoomRatio());
            currentZoomRatio = clamp(zoomRatio, minAllowed, getMaximumZoomRatio());
            zoomBarView.setZoomRatio(currentZoomRatio, false);
        }

        @Override
        public void onExposureChanged(float normalized, float ev) {
            currentExposureNormalized = normalized;
            currentExposureEv = ev;
            focusIndicatorView.setExposure(normalized, ev);
            updateFocusLockBadgeUi();
        }

        @Override
        public void onPreviewReady(long durationMs, long trimStartMs, long trimEndMs) {
            progressView.setProgress(durationMs / 60_000f);
            muteImageView.animate().cancel();
            muteImageView.setAlpha(muted ? 1f : 0f);
            muteImageView.setScaleX(1f);
            muteImageView.setScaleY(1f);
            updateMuteButtonUi(false);
            if (session != null && muted) {
                session.setPreviewMuted(true);
            }
            // A send deferred while pausing finishes right away; the host already left the
            // recording UI and must not switch to the preview.
            if (pendingSend != null) return;
            File previewFile = session == null ? null : session.getPreviewFile();
            if (previewFile == null) return;
            videoEditedInfo = createVideoEditedInfo(previewFile, durationMs, null);
            videoEditedInfo.startTime = trimStartMs > 0 ? trimStartMs : -1;
            videoEditedInfo.endTime = trimEndMs < durationMs ? trimEndMs : -1;
            videoEditedInfo.muted = muted;
            NotificationCenter.getInstance(currentAccount).postNotificationName(
                    NotificationCenter.audioDidSent,
                    recordingGuid,
                    videoEditedInfo,
                    previewFile.getAbsolutePath(),
                    new ArrayList<>()
            );
            float duration = Math.max(1L, durationMs);
            dispatchTrimRange(trimStartMs / duration, trimEndMs / duration);
        }

        @Override
        public void onPreviewFirstFrame() {
            hideInitialPlaceholder();
        }

        @Override
        public void onCompleted(@NonNull RoundVideoSession.Result result) {
            completeSend(result);
        }

        @Override
        public void onError(@NonNull Exception error) {
            startHeavyOperations();
            FileLog.e(error);
            if (upload != null) upload.release(true);
            upload = null;
            if (sendDetached) {
                // The session releases itself on failure; nothing is left for the host.
                sendDetached = false;
                session = null;
                return;
            }
            MediaController.getInstance().requestRecordAudioFocus(false);
            if (startedNotificationSent) {
                postRecordStopped(6);
            } else {
                NotificationCenter.getInstance(currentAccount).postNotificationName(
                    NotificationCenter.recordStartError,
                    recordingGuid
                );
            }
            startAnimation(false, false);
        }
    };

    private void stopHeavyOperations() {
        if (heavyOperationsStopped) return;
        heavyOperationsStopped = true;
        NotificationCenter.getGlobalInstance().postNotificationName(
                NotificationCenter.stopAllHeavyOperations,
                512
        );
    }

    private void startHeavyOperations() {
        if (!heavyOperationsStopped) return;
        heavyOperationsStopped = false;
        NotificationCenter.getGlobalInstance().postNotificationName(
                NotificationCenter.startAllHeavyOperations,
                512
        );
    }

    private void pauseForPreview() {
        if (session == null || stateInfo == null
                || stateInfo.getState() != RoundVideoSession.State.RECORDING) {
            return;
        }
        AndroidUtilities.cancelRunOnUIThread(showZoomTutorialRunnable);
        zoomTutorialOverlay.dismiss(false, true);
        postRecordStopped(2);
        session.pauseRecording();
    }

    private void postRecordStopped(int reason) {
        if (stopNotificationSent && reason == 2) return;
        stopNotificationSent = true;
        NotificationCenter.getInstance(currentAccount).postNotificationName(
                NotificationCenter.recordStopped,
                recordingGuid,
                reason
        );
    }

    private long getCurrentDurationMs() {
        if (session == null || stateInfo == null) return 0L;
        if (stateInfo.getState() == RoundVideoSession.State.RECORDING) {
            return session.getRecordedDurationMs();
        }
        return stateInfo.getRecordedDurationMs();
    }

    private void applyExternalTrim() {
        if (session == null || stateInfo == null || videoEditedInfo == null) return;
        long duration = stateInfo.getRecordedDurationMs();
        long start = Math.max(0L, videoEditedInfo.startTime);
        long end = videoEditedInfo.endTime < 0
                ? duration
                : Math.min(duration, videoEditedInfo.endTime);
        session.setTrimRange(start, end);
    }

    private void completeSend(@NonNull RoundVideoSession.Result result) {
        SendOptions options = pendingSend;
        if (options == null) return;
        pendingSend = null;
        sent = true;
        TelegramRoundVideoUpload.UploadInfo uploadInfo = upload == null
                ? null
                : upload.getUploadInfo(result.getOutputId(), result.getFile());
        VideoEditedInfo info = createVideoEditedInfo(
                result.getFile(),
                result.getDurationMs(),
                uploadInfo
        );
        info.muted = !result.hasAudio();
        MediaController.PhotoEntry entry = new MediaController.PhotoEntry(
                0,
                0,
                0,
                result.getFile().getAbsolutePath(),
                0,
                true,
                0,
                0,
                0
        );
        entry.ttl = options.ttl;
        entry.effectId = options.effectId;
        delegate.sendMedia(
                entry,
                info,
                options.notify,
                options.scheduleDate,
                options.scheduleRepeatPeriod,
                false,
                options.stars
        );
        if (upload != null) upload.release(false);
        upload = null;
        MediaController.getInstance().requestRecordAudioFocus(false);
        if (sendDetached) {
            // Released by the session itself right after this completion callback.
            sendDetached = false;
            session = null;
        }
    }

    private VideoEditedInfo createVideoEditedInfo(
            @NonNull File file,
            long durationMs,
            TelegramRoundVideoUpload.UploadInfo uploadInfo
    ) {
        VideoEditedInfo info = new VideoEditedInfo();
        info.startTime = -1;
        info.endTime = -1;
        info.estimatedDuration = durationMs;
        info.estimatedSize = Math.max(1L, uploadInfo == null ? file.length() : uploadInfo.size);
        info.roundVideo = true;
        info.framerate = session == null || session.getActiveFrameRate() == null
                ? RoundVideoSession.FrameRate.FPS_30.getValue()
                : session.getActiveFrameRate().getValue();
        int outputSize = activeOutputResolution == null
                ? RoundVideoSession.OutputResolution.P480.getSize()
                : activeOutputResolution.getSize();
        info.resultWidth = info.originalWidth = outputSize;
        info.resultHeight = info.originalHeight = outputSize;
        info.originalPath = file.getAbsolutePath();
        if (uploadInfo != null) {
            info.file = uploadInfo.inputFile;
            info.encryptedFile = uploadInfo.encryptedFile;
            info.key = uploadInfo.key;
            info.iv = uploadInfo.iv;
        }
        return info;
    }

    private void switchCamera() {
        if (session == null || stateInfo == null || capabilities == null
                || !stateInfo.canControlCamera() || cameraFlipInProgress) {
            return;
        }
        RoundVideoSession.CameraFacing facing =
                capabilities.getRequestedFacing() == RoundVideoSession.CameraFacing.FRONT
                        ? RoundVideoSession.CameraFacing.BACK
                        : RoundVideoSession.CameraFacing.FRONT;
        if (session.setCameraFacing(facing)) {
            switchCameraDrawable.setCurrentFrame(0);
            switchCameraDrawable.start();
        }
    }

    private void toggleFlash() {
        if (session == null || stateInfo == null || capabilities == null) return;
        if (session.setFlashEnabled(!stateInfo.isFlashEnabled())) {
            updateFlashIcon();
        }
    }

    private void updateFlashIcon() {
        boolean enabled = stateInfo != null && stateInfo.isFlashEnabled();
        if (enabled) {
            if (flashOffDrawable == null) {
                flashOffDrawable = new RLottieDrawable(
                        R.raw.roundcamera_flash_off,
                        buttonIconSize,
                        buttonIconSize
                );
                flashOffDrawable.setCallback(flashButton);
            }
            flashButton.setImageDrawable(flashOffDrawable);
        } else {
            if (flashOnDrawable == null) {
                flashOnDrawable = new RLottieDrawable(
                        R.raw.roundcamera_flash_on,
                        buttonIconSize,
                        buttonIconSize
                );
                flashOnDrawable.setCallback(flashButton);
            }
            flashButton.setImageDrawable(flashOnDrawable);
        }
    }

    private void updateButtons() {
        boolean cameraControls = stateInfo != null
                && stateInfo.canControlCamera()
                && !cameraFlipInProgress;
        switchCameraButton.setEnabled(cameraControls);
        flashButton.setEnabled(cameraControls
                && capabilities != null
                && capabilities.getFlashType() != RoundVideoSession.FlashType.NONE);
        boolean muteEnabled = canToggleMute();
        muteButton.setEnabled(muteEnabled);
        muteButton.setAlpha(muteEnabled ? 1f : 0.45f);
        updateFlashIcon();
        updateZoomPill(opened);
    }

    private boolean canAcceptZoomControl() {
        if (session == null || cameraFlipInProgress) {
            return false;
        }
        if (stateInfo == null) {
            return true;
        }
        RoundVideoSession.State s = stateInfo.getState();
        return (s == RoundVideoSession.State.RECORDING
                || s == RoundVideoSession.State.STARTING
                || s == RoundVideoSession.State.RESUMING)
                && !stateInfo.isCameraSwitching();
    }

    private boolean isFrontFacingActiveOrConfigured() {
        if (capabilities != null) {
            RoundVideoSession.CameraFacing effectiveFacing = capabilities.getActiveFacing() != null
                    ? capabilities.getActiveFacing()
                    : capabilities.getRequestedFacing();
            return effectiveFacing == RoundVideoSession.CameraFacing.FRONT;
        }
        int policy = org.telegram.messenger.mirrly.MirrlyConfig.getRoundVideoCameraPolicy();
        if (policy == org.telegram.messenger.mirrly.MirrlyConfig.ROUND_CAMERA_BACK) {
            return false;
        }
        if (policy == org.telegram.messenger.mirrly.MirrlyConfig.ROUND_CAMERA_LAST) {
            return SharedSettings.roundVideoLastCamera.get() == RoundVideoSession.CameraFacing.FRONT;
        }
        return true;
    }

    private float getMaximumZoomRatio() {
        if (capabilities != null) {
            return Math.max(1.2f, capabilities.getMaximumZoomRatio());
        }
        return isFrontFacingActiveOrConfigured() ? 4f : RoundZoomBarView.EXTENDED_MAX_RATIO;
    }

    private boolean shouldShowZoomPill() {
        if (!MirrlyConfig.isRoundVideoZoomPillEnabled()) {
            return false;
        }
        return stateInfo == null
                || stateInfo.getState() == RoundVideoSession.State.STARTING
                || stateInfo.getState() == RoundVideoSession.State.RESUMING
                || stateInfo.canControlCamera();
    }

    private void maybeScheduleZoomTutorial() {
        if (tutorialTriggeredThisSession
                || !opened
                || !isRecordingState()
                || !shouldShowZoomPill()
                || !MirrlyConfig.shouldShowRoundVideoZoomTutorial()) {
            return;
        }
        tutorialTriggeredThisSession = true;
        tutorialWaitStartMs = SystemClock.elapsedRealtime();
        AndroidUtilities.cancelRunOnUIThread(showZoomTutorialRunnable);
        AndroidUtilities.runOnUIThread(showZoomTutorialRunnable, 320L);
    }

    private float getMinimumZoomRatio() {
        return capabilities == null ? 1f : capabilities.getMinimumZoomRatio();
    }

    private float getCurrentZoomRatio() {
        float minRatio = getMinimumZoomRatio();
        float maxRatio = getMaximumZoomRatio();
        return clamp(currentZoomRatio, Math.min(1f, minRatio), Math.max(1f, maxRatio));
    }

    private void applyUserZoomRatio(float targetRatio) {
        float minRatio = Math.min(1f, getMinimumZoomRatio());
        float maxRatio = getMaximumZoomRatio();
        currentZoomRatio = clamp(targetRatio, minRatio, maxRatio);
        if (session != null) {
            session.setZoomRatio(currentZoomRatio);
        }
        zoomBarView.setZoomRatio(currentZoomRatio, false);
    }

    private void updateZoomPill(boolean animated) {
        boolean darkPill = !isNewDesign || (resourcesProvider != null ? resourcesProvider.isDark() : Theme.isCurrentThemeDark());
        zoomBarView.setDarkTheme(darkPill);
        zoomTutorialOverlay.setDarkTheme(darkPill);

        if (!shouldShowZoomPill()) {
            zoomBarView.setInteractiveEnabled(false);
            if (zoomBarView.getVisibility() == VISIBLE) {
                zoomBarView.animate().cancel();
                if (animated) {
                    zoomBarView.animate()
                            .alpha(0f)
                            .setDuration(150L)
                            .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                            .withEndAction(() -> {
                                if (!shouldShowZoomPill()) {
                                    zoomBarView.setVisibility(GONE);
                                }
                            })
                            .start();
                } else {
                    zoomBarView.setAlpha(0f);
                    zoomBarView.setVisibility(GONE);
                }
            }
            return;
        }

        float minZoom = getMinimumZoomRatio();
        float nativeMaxRatio = capabilities != null ? capabilities.getNativeMaximumZoomRatio() : 1f;
        float maxRatio = getMaximumZoomRatio();
        boolean frontCamera = isFrontFacingActiveOrConfigured();
        boolean macroSupported = !frontCamera && capabilities != null && capabilities.isMacroSupported();
        boolean macroActive = macroSupported && capabilities.isMacroActive();
        currentZoomRatio = clamp(currentZoomRatio, Math.min(1f, minZoom), maxRatio);
        if (Math.abs(minZoom - builtMinZoomRatio) >= 0.01f
                || Math.abs(nativeMaxRatio - builtNativeMaxZoomRatio) >= 0.01f
                || Math.abs(maxRatio - builtMaxZoomRatio) >= 0.01f
                || frontCamera != builtFrontCamera
                || macroSupported != builtMacroSupported) {
            builtMinZoomRatio = minZoom;
            builtNativeMaxZoomRatio = nativeMaxRatio;
            builtMaxZoomRatio = maxRatio;
            builtFrontCamera = frontCamera;
            builtMacroSupported = macroSupported;
            zoomBarView.setCapabilities(minZoom, nativeMaxRatio, maxRatio, frontCamera, macroSupported);
            zoomTutorialOverlay.setAnchorZoomView(zoomBarView);
        }
        boolean macroDedicated = macroSupported && capabilities != null && capabilities.isMacroDedicated();
        zoomTutorialOverlay.configureCapabilities(minZoom < 0.98f, minZoom, frontCamera, macroSupported, macroDedicated);
        boolean interactive = canAcceptZoomControl();
        zoomBarView.setInteractiveEnabled(interactive);
        zoomBarView.setMacroActive(macroActive);
        zoomBarView.setZoomRatio(getCurrentZoomRatio(), false);

        if (zoomBarView.getVisibility() != VISIBLE) {
            zoomBarView.setVisibility(VISIBLE);
            zoomBarView.animate().cancel();
            if (animated) {
                zoomBarView.setAlpha(0f);
                zoomBarView.animate()
                        .alpha(1f)
                        .setDuration(180L)
                        .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                        .start();
            } else {
                zoomBarView.setAlpha(1f);
            }
            positionZoomBar();
        } else if (zoomBarView.getAlpha() < 1f && animated) {
            zoomBarView.animate().cancel();
            zoomBarView.animate()
                    .alpha(1f)
                    .setDuration(150L)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                    .start();
        }
    }

    private void animateZoomTo(float targetRatio) {
        if (session == null) return;
        if (zoomResetAnimator != null) zoomResetAnimator.cancel();
        float minRatio = getMinimumZoomRatio();
        float maxRatio = capabilities == null ? RoundZoomBarView.EXTENDED_MAX_RATIO : capabilities.getMaximumZoomRatio();
        float clampedTarget = clamp(targetRatio, Math.min(1f, minRatio), Math.max(1f, maxRatio));
        float start = currentZoomRatio;
        if (Math.abs(clampedTarget - start) < 0.005f) {
            currentZoomRatio = clampedTarget;
            session.setZoomRatio(currentZoomRatio);
            zoomBarView.setZoomRatio(currentZoomRatio, false);
            return;
        }
        zoomResetAnimator = ValueAnimator.ofFloat(start, clampedTarget);
        zoomResetAnimator.setDuration(230L);
        zoomResetAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        zoomResetAnimator.addUpdateListener(animation -> {
            currentZoomRatio = (float) animation.getAnimatedValue();
            if (session != null) session.setZoomRatio(currentZoomRatio);
            zoomBarView.setZoomRatio(currentZoomRatio, false);
        });
        zoomResetAnimator.start();
    }

    private boolean canToggleMute() {
        if (session == null || stateInfo == null) {
            return false;
        }
        RoundVideoSession.State s = stateInfo.getState();
        return s == RoundVideoSession.State.RECORDING
                || s == RoundVideoSession.State.STARTING
                || s == RoundVideoSession.State.RESUMING
                || s == RoundVideoSession.State.PREVIEWING;
    }

    private void toggleMute() {
        if (!canToggleMute()) {
            return;
        }
        setMuted(!muted, true);
    }

    private void togglePreviewMuted() {
        if (session == null || stateInfo == null
                || stateInfo.getState() != RoundVideoSession.State.PREVIEWING) {
            return;
        }
        setMuted(!muted, true);
    }

    private void setMuted(boolean nextMuted, boolean animated) {
        if (muted == nextMuted && animated) {
            return;
        }
        muted = nextMuted;
        if (animated) {
            AndroidUtilities.vibrateCursor(muteButton);
        }
        if (session != null && stateInfo != null
                && stateInfo.getState() == RoundVideoSession.State.PREVIEWING) {
            session.setPreviewMuted(muted);
        }
        if (videoEditedInfo != null) {
            videoEditedInfo.muted = muted;
        }
        updateMuteButtonUi(animated);
        muteImageView.animate().cancel();
        if (animated) {
            if (muted) {
                muteImageView.setScaleX(0.85f);
                muteImageView.setScaleY(0.85f);
            }
            muteImageView.animate()
                    .alpha(muted ? 1f : 0f)
                    .scaleX(muted ? 1f : 0.85f)
                    .scaleY(muted ? 1f : 0.85f)
                    .setDuration(200L)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                    .start();
        } else {
            muteImageView.setAlpha(muted ? 1f : 0f);
            muteImageView.setScaleX(1f);
            muteImageView.setScaleY(1f);
        }
    }

    private void updateMuteButtonUi(boolean animated) {
        muteButton.setContentDescription(LocaleController.getString(
                muted ? R.string.MirrlyRoundVideoUnmute : R.string.MirrlyRoundVideoMute
        ));
        if (muteButtonDrawable == null) {
            return;
        }
        if (!animated) {
            muteButtonDrawable.stop();
            muteButtonDrawable.setCurrentFrame(muted ? 20 : 0, false);
            return;
        }
        if (muted) {
            if (muteButtonDrawable.getCurrentFrame() > 20) {
                muteButtonDrawable.setCurrentFrame(0, false);
            }
            muteButtonDrawable.setCustomEndFrame(20);
            muteButtonDrawable.start();
        } else {
            if (muteButtonDrawable.getCurrentFrame() == 0 || muteButtonDrawable.getCurrentFrame() >= 43) {
                return;
            }
            muteButtonDrawable.setCustomEndFrame(43);
            muteButtonDrawable.start();
        }
    }

    private boolean isEventInsideInteractiveControls(MotionEvent event, int pointerIndex) {
        if (pointerIndex < 0 || pointerIndex >= event.getPointerCount()) {
            return false;
        }
        float rawX = event.getX(pointerIndex);
        float rawY = event.getY(pointerIndex);
        return isPointInView(zoomBarView, rawX, rawY, true)
                || isPointInView(buttonsLayout, rawX, rawY, false)
                || isPointInView(focusLockBadge, rawX, rawY, false);
    }

    private boolean isPointInView(View child, float xInParent, float yInParent, boolean useZoomPillBounds) {
        if (child == null || child.getVisibility() != VISIBLE || child.getAlpha() < 0.05f) {
            return false;
        }
        child.getLocationOnScreen(hitLocationTmp);
        int cx = hitLocationTmp[0];
        int cy = hitLocationTmp[1];
        getLocationOnScreen(hitLocationTmp);
        float localX = xInParent - (cx - hitLocationTmp[0]);
        float localY = yInParent - (cy - hitLocationTmp[1]);
        if (useZoomPillBounds && child == zoomBarView) {
            RectF pillRect = new RectF();
            zoomBarView.getVisualPillRect(pillRect);
            return localX >= pillRect.left - dp(6) && localX <= pillRect.right + dp(6)
                    && localY >= pillRect.top - dp(10) && localY <= pillRect.bottom + dp(10);
        }
        return localX >= 0 && localX <= child.getWidth() && localY >= 0 && localY <= child.getHeight();
    }

    private void startPinchFromEvent(MotionEvent event, int index1, int index2) {
        if (index1 < 0 || index2 < 0 || index1 >= event.getPointerCount() || index2 >= event.getPointerCount()) {
            return;
        }
        float dist = pointerDistance(event, index1, index2);
        if (dist <= dp(6)) {
            return;
        }
        zoomPointerId1 = event.getPointerId(index1);
        zoomPointerId2 = event.getPointerId(index2);
        pinchStartDistance = dist;
        pinchStartRatio = getCurrentZoomRatio();
        pinchZoomActive = true;
    }

    private boolean updatePinchFromEvent(MotionEvent event) {
        int index1 = event.findPointerIndex(zoomPointerId1);
        int index2 = event.findPointerIndex(zoomPointerId2);
        if (index1 < 0 || index2 < 0) {
            finishZoomGesture();
            return true;
        }
        float scale = pointerDistance(event, index1, index2) / pinchStartDistance;
        float minRatio = Math.min(1f, getMinimumZoomRatio());
        float maxRatio = getMaximumZoomRatio();
        float requestedZoomRatio = scale >= 1f
                ? pinchStartRatio + (scale - 1f) * Math.max(1f, pinchStartRatio) / ZOOM_GESTURE_EFFORT
                : Math.max(minRatio, pinchStartRatio * scale);
        applyUserZoomRatio(requestedZoomRatio);
        return true;
    }

    private boolean handleRootPinchTouch(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            if (!pinchZoomActive && event.getPointerCount() >= 2 && canAcceptZoomControl()) {
                int actionIdx = event.getActionIndex();
                int existingIdx = zoomPointerId1 >= 0 ? event.findPointerIndex(zoomPointerId1) : -1;
                int otherIdx = (existingIdx >= 0 && existingIdx != actionIdx)
                        ? existingIdx
                        : (actionIdx == 0 ? 1 : 0);
                AndroidUtilities.cancelRunOnUIThread(focusLongPressRunnable);
                tapCandidate = false;
                dragZoomActive = false;
                finishExposureDragIfNeeded();
                startPinchFromEvent(event, otherIdx, actionIdx);
            }
            return pinchZoomActive;
        }
        if (action == MotionEvent.ACTION_MOVE && pinchZoomActive) {
            return updatePinchFromEvent(event);
        }
        if (action == MotionEvent.ACTION_POINTER_UP && pinchZoomActive) {
            int pointerId = event.getPointerId(event.getActionIndex());
            if (pointerId == zoomPointerId1 || pointerId == zoomPointerId2) {
                finishZoomGesture();
                parentPinchIntercepted = false;
            }
            return true;
        }
        if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) && (pinchZoomActive || parentPinchIntercepted)) {
            finishZoomGesture();
            parentPinchIntercepted = false;
            return true;
        }
        return false;
    }

    private void updateExposureDrag(float targetNormalized) {
        if (session == null) return;
        float clamped = clamp(targetNormalized, -1f, 1f);
        if ((lastHapticExposureNorm < -0.04f && clamped >= -0.04f)
                || (lastHapticExposureNorm > 0.04f && clamped <= 0.04f)
                || (Math.abs(clamped) >= 0.98f && Math.abs(lastHapticExposureNorm) < 0.98f)) {
            AndroidUtilities.vibrateCursor(textureView);
        }
        lastHapticExposureNorm = clamped;
        currentExposureNormalized = clamped;
        session.setExposureNormalized(clamped, true);
    }

    private void finishExposureDragIfNeeded() {
        if (!exposureDragActive) {
            return;
        }
        exposureDragActive = false;
        focusIndicatorView.setExposureDragging(false);
        if (session != null) {
            session.setExposureNormalized(currentExposureNormalized, false);
        }
    }

    private boolean handleZoomTouch(View view, MotionEvent event) {
        if (session == null || stateInfo == null) {
            return false;
        }
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (zoomResetAnimator != null) zoomResetAnimator.cancel();
            AndroidUtilities.cancelRunOnUIThread(focusLongPressRunnable);
            pinchZoomActive = false;
            exposureDragActive = false;
            dragZoomActive = false;
            focusLongPressTriggered = false;
            zoomPointerId1 = event.getPointerId(0);
            zoomPointerId2 = -1;
            if (stateInfo.getState() == RoundVideoSession.State.PREVIEWING) {
                tapCandidate = false;
                canAdjustExposureHere = false;
                togglePreviewMuted();
            } else {
                tapCandidate = stateInfo.canControlCamera() && !cameraFlipInProgress;
                tapDownX = event.getX();
                tapDownY = event.getY();
                exposureDragStartY = tapDownY;
                exposureDragStartNorm = currentExposureNormalized;
                canAdjustExposureHere = tapCandidate
                        && capabilities != null
                        && capabilities.isExposureSupported()
                        && (focusIndicatorView.isShowing() || focusAeAfLocked);
                if (tapCandidate && capabilities != null && capabilities.isTapToFocusSupported()) {
                    long longPressMs = Math.min(400L, Math.max(320L, ViewConfiguration.getLongPressTimeout()));
                    AndroidUtilities.runOnUIThread(focusLongPressRunnable, longPressMs);
                }
            }
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            tapCandidate = false;
            canAdjustExposureHere = false;
            dragZoomActive = false;
            AndroidUtilities.cancelRunOnUIThread(focusLongPressRunnable);
            finishExposureDragIfNeeded();
            if (event.getPointerCount() >= 2 && canAcceptZoomControl()) {
                int actionIdx = event.getActionIndex();
                int existingIdx = zoomPointerId1 >= 0 ? event.findPointerIndex(zoomPointerId1) : -1;
                int otherIdx = (existingIdx >= 0 && existingIdx != actionIdx)
                        ? existingIdx
                        : (actionIdx == 0 ? 1 : 0);
                startPinchFromEvent(event, otherIdx, actionIdx);
            }
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (pinchZoomActive) {
                updatePinchFromEvent(event);
            } else if (exposureDragActive) {
                int index = event.findPointerIndex(zoomPointerId1);
                if (index >= 0) {
                    float dy = event.getY(index) - exposureDragStartY;
                    float span = Math.max(dp(110), view.getHeight() * 0.45f);
                    float nextNorm = clamp(exposureDragStartNorm - dy / span, -1f, 1f);
                    updateExposureDrag(nextNorm);
                }
            } else if (dragZoomActive) {
                int index = event.findPointerIndex(zoomPointerId1);
                if (index >= 0) {
                    float dy = event.getY(index) - dragZoomStartY;
                    float span = Math.max(dp(135), view.getHeight() * 0.7f);
                    float nextRatio = (float) (dragZoomStartRatio * Math.exp(-dy / span));
                    applyUserZoomRatio(nextRatio);
                }
            } else {
                int index = event.findPointerIndex(zoomPointerId1);
                if (index < 0 || event.getPointerCount() > 1) {
                    tapCandidate = false;
                    canAdjustExposureHere = false;
                    AndroidUtilities.cancelRunOnUIThread(focusLongPressRunnable);
                } else {
                    float dx = event.getX(index) - tapDownX;
                    float dy = event.getY(index) - tapDownY;
                    if (canAdjustExposureHere
                            && Math.abs(dy) > Math.abs(dx) * 1.15f
                            && Math.abs(dy) > exposureTouchSlop) {
                        tapCandidate = false;
                        AndroidUtilities.cancelRunOnUIThread(focusLongPressRunnable);
                        exposureDragActive = true;
                        exposureDragStartY = event.getY(index);
                        exposureDragStartNorm = currentExposureNormalized;
                        lastHapticExposureNorm = currentExposureNormalized;
                        if (!focusIndicatorView.isShowing() && focusAeAfLocked) {
                            focusIndicatorView.revealForLockedExposure(currentExposureNormalized, currentExposureEv);
                        }
                        focusIndicatorView.setExposureDragging(true);
                    } else if (!canAdjustExposureHere
                            && canAcceptZoomControl()
                            && Math.abs(dy) > Math.abs(dx) * 1.15f
                            && dx * dx + dy * dy > tapTouchSlopSq) {
                        tapCandidate = false;
                        AndroidUtilities.cancelRunOnUIThread(focusLongPressRunnable);
                        dragZoomActive = true;
                        dragZoomStartY = event.getY(index);
                        dragZoomStartRatio = getCurrentZoomRatio();
                    } else if (tapCandidate && dx * dx + dy * dy > tapTouchSlopSq) {
                        tapCandidate = false;
                        AndroidUtilities.cancelRunOnUIThread(focusLongPressRunnable);
                    }
                }
            }
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_UP) {
            tapCandidate = false;
            canAdjustExposureHere = false;
            dragZoomActive = false;
            AndroidUtilities.cancelRunOnUIThread(focusLongPressRunnable);
            if (pinchZoomActive) {
                int pointerId = event.getPointerId(event.getActionIndex());
                if (pointerId == zoomPointerId1 || pointerId == zoomPointerId2) {
                    finishZoomGesture();
                }
            }
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            tapCandidate = false;
            canAdjustExposureHere = false;
            dragZoomActive = false;
            AndroidUtilities.cancelRunOnUIThread(focusLongPressRunnable);
            finishExposureDragIfNeeded();
            if (pinchZoomActive && !parentPinchIntercepted) {
                finishZoomGesture();
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            AndroidUtilities.cancelRunOnUIThread(focusLongPressRunnable);
            canAdjustExposureHere = false;
            if (pinchZoomActive) {
                tapCandidate = false;
                dragZoomActive = false;
                finishZoomGesture();
                return true;
            }
            if (dragZoomActive) {
                tapCandidate = false;
                dragZoomActive = false;
                if (!MirrlyConfig.isRoundVideoZoomPillEnabled()) {
                    animateZoomReset();
                } else {
                    zoomBarView.setZoomRatio(getCurrentZoomRatio(), false);
                }
                return true;
            }
            if (exposureDragActive) {
                tapCandidate = false;
                finishExposureDragIfNeeded();
                return true;
            }
            boolean shouldTapFocus = tapCandidate && !focusLongPressTriggered;
            tapCandidate = false;
            focusLongPressTriggered = false;
            if (shouldTapFocus && stateInfo.canControlCamera() && !cameraFlipInProgress) {
                handleFocusTap(view, event.getX(), event.getY(), view.getWidth(), view.getHeight());
            }
            return true;
        }
        return true;
    }

    private void handleFocusTap(View view, float x, float y, int width, int height) {
        if (session == null || width <= 0 || height <= 0) {
            return;
        }
        float nx = x / (float) width;
        float ny = y / (float) height;
        if (Math.hypot(nx - 0.5f, ny - 0.5f) > 0.5f) {
            return;
        }
        if (session.focusAtNormalizedPoint(nx, ny)) {
            AndroidUtilities.vibrate(view);
            boolean expSupported = capabilities != null && capabilities.isExposureSupported();
            currentExposureNormalized = 0f;
            currentExposureEv = 0f;
            focusIndicatorView.showFocus(x, y, expSupported);
        }
    }

    private void handleFocusLock(View view, float x, float y, int width, int height) {
        if (session == null || width <= 0 || height <= 0) {
            return;
        }
        float nx = x / (float) width;
        float ny = y / (float) height;
        if (Math.hypot(nx - 0.5f, ny - 0.5f) > 0.5f) {
            return;
        }
        if (session.focusAndLockAtNormalizedPoint(nx, ny)) {
            BotWebViewVibrationEffect.NOTIFICATION_SUCCESS.vibrate();
            boolean expSupported = capabilities != null && capabilities.isExposureSupported();
            currentExposureNormalized = 0f;
            currentExposureEv = 0f;
            focusIndicatorView.showFocusLock(x, y, expSupported);
        }
    }

    private void updateFocusLockBadgeUi() {
        if (!focusAeAfLocked) {
            focusLockBadgeText.setText(LocaleController.getString(R.string.MirrlyRoundFocusLocked));
            return;
        }
        if (Math.abs(currentExposureEv) >= 0.05f) {
            String evLabel = formatEvStop(currentExposureEv);
            focusLockBadgeText.setText(LocaleController.formatString(R.string.MirrlyRoundFocusLockedEv, evLabel));
        } else {
            focusLockBadgeText.setText(LocaleController.getString(R.string.MirrlyRoundFocusLocked));
        }
    }

    private static String formatEvStop(float ev) {
        if (Math.abs(ev) < 0.05f) {
            return "0 EV";
        }
        return String.format(java.util.Locale.US, "%+.1f EV", ev);
    }

    private void setFocusLockBadgeVisible(boolean visible, boolean animated) {
        focusAeAfLocked = visible;
        focusLockBadge.animate().cancel();
        if (!animated || !SharedConfig.animationsEnabled()) {
            focusLockBadge.setAlpha(visible ? 1f : 0f);
            focusLockBadge.setScaleX(1f);
            focusLockBadge.setScaleY(1f);
            focusLockBadge.setVisibility(visible ? VISIBLE : GONE);
            return;
        }
        if (visible) {
            if (focusLockBadge.getVisibility() != VISIBLE) {
                focusLockBadge.setAlpha(0f);
                focusLockBadge.setScaleX(0.84f);
                focusLockBadge.setScaleY(0.84f);
                focusLockBadge.setVisibility(VISIBLE);
            }
            focusLockBadge.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(210L)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                    .start();
        } else if (focusLockBadge.getVisibility() == VISIBLE) {
            focusLockBadge.animate()
                    .alpha(0f)
                    .scaleX(0.88f)
                    .scaleY(0.88f)
                    .setDuration(170L)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                    .withEndAction(() -> {
                        if (!focusAeAfLocked) {
                            focusLockBadge.setVisibility(GONE);
                        }
                    })
                    .start();
        }
    }

    private static float pointerDistance(MotionEvent event, int index1, int index2) {
        return (float) Math.hypot(
                event.getX(index2) - event.getX(index1),
                event.getY(index2) - event.getY(index1)
        );
    }

    private void finishZoomGesture() {
        if (!pinchZoomActive) return;
        pinchZoomActive = false;
        zoomPointerId1 = -1;
        zoomPointerId2 = -1;
        if (!MirrlyConfig.isRoundVideoZoomPillEnabled()) {
            animateZoomReset();
        } else {
            zoomBarView.setZoomRatio(getCurrentZoomRatio(), false);
        }
    }

    private void animateZoomReset() {
        animateZoomTo(1f);
    }

    private void setScreenFlashEnabled(boolean enabled) {
        Activity activity = delegate.getParentActivity();
        if (activity == null) activity = AndroidUtilities.findActivity(getContext());
        if (activity == null) return;
        WindowManager.LayoutParams attributes = activity.getWindow().getAttributes();
        if (enabled) {
            if (Float.isNaN(previousWindowBrightness)) {
                previousWindowBrightness = attributes.screenBrightness;
            }
            attributes.screenBrightness = 1f;
            flashViews.flashIn(null);
        } else {
            if (!Float.isNaN(previousWindowBrightness)) {
                attributes.screenBrightness = previousWindowBrightness;
                previousWindowBrightness = Float.NaN;
            }
            flashViews.flashOut();
        }
        activity.getWindow().setAttributes(attributes);
    }

    private void updateTranslationY() {
        cameraContainer.setTranslationY(animationTranslationY + panTranslationY);
    }

    private void showInitialPlaceholder() {
        if (drawInitialPlaceholder) return;
        if (lastBitmap == null) {
            try {
                File file = new File(ApplicationLoader.getFilesDirFixed(), "icthumb.jpg");
                lastBitmap = BitmapFactory.decodeFile(file.getAbsolutePath());
            } catch (Throwable ignore) {
            }
        }
        if (lastBitmap != null) {
            textureOverlayView.setImageBitmap(lastBitmap);
        } else {
            textureOverlayView.setImageResource(R.drawable.icplaceholder);
        }
        drawInitialPlaceholder = true;
        textureOverlayView.animate().cancel();
        textureOverlayView.setAlpha(1f);
        textureOverlayView.invalidate();
    }

    private void hideInitialPlaceholder() {
        if (!drawInitialPlaceholder) return;
        drawInitialPlaceholder = false;
        textureOverlayView.invalidate();
        textureOverlayView.animate().cancel();
        textureOverlayView.animate()
                .alpha(0f)
                .setDuration(120L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private void showCameraSwitchPlaceholder() {
        saveLastCameraBitmap(false);
        if (lastBitmap == null) return;
        textureOverlayView.setImageBitmap(lastBitmap);
        switchPlaceholderVisible = true;
        textureOverlayView.animate().cancel();
        textureOverlayView.setAlpha(1f);
    }

    private void startCameraFlipAnimation(
            @NonNull RoundVideoSession.CameraFacing facing
    ) {
        cameraFlipGeneration++;
        if (cameraFlipAnimator != null) {
            cameraFlipAnimator.removeAllListeners();
            cameraFlipAnimator.cancel();
            cameraFlipAnimator = null;
        }
        cameraFlipInProgress = true;
        cameraFlipSessionReady = false;
        cameraFlipFirstFrameReady = false;
        cameraFlipAnimationCompleted = false;
        cameraFlipStartedRealtimeMs = SystemClock.elapsedRealtime();
        showCameraSwitchPlaceholder();
        previewContainer.animate().cancel();
        previewContainer.setRotationY(0f);
        previewContainer.setCameraDistance(previewContainer.getMeasuredHeight() * 8f);
        int generation = cameraFlipGeneration;
        cameraFlipAnimator = ValueAnimator.ofFloat(0f, 1f);
        cameraFlipAnimator.setDuration(CAMERA_FLIP_MINIMUM_DURATION_MS);
        cameraFlipAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        cameraFlipAnimator.addUpdateListener(animation -> {
            if (generation != cameraFlipGeneration) return;
            float progress = (float) animation.getAnimatedValue();
            float rotation = progress < 0.5f ? progress : progress - 1f;
            previewContainer.setRotationY(rotation * 180f);
        });
        cameraFlipAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (generation != cameraFlipGeneration) return;
                previewContainer.setRotationY(0f);
                cameraFlipAnimationCompleted = true;
                cameraFlipAnimator = null;
                FileLog.d("RoundVideo camera flip visual animation completed: elapsedMs="
                        + getCameraFlipElapsedMs());
                maybeFinishCameraFlip();
            }
        });
        cameraFlipAnimator.start();
        FileLog.d("RoundVideo camera flip started: facing=" + facing
                + ", minimumDurationMs=" + CAMERA_FLIP_MINIMUM_DURATION_MS);
        updateButtons();
    }

    private void maybeFinishCameraFlip() {
        if (!cameraFlipInProgress
                || !cameraFlipAnimationCompleted
                || !cameraFlipSessionReady
                || !cameraFlipFirstFrameReady) {
            return;
        }
        cameraFlipInProgress = false;
        FileLog.d("RoundVideo camera flip completed: elapsedMs="
                + getCameraFlipElapsedMs());
        updateButtons();
    }

    private void cancelCameraFlipAnimation() {
        if (!cameraFlipInProgress && cameraFlipAnimator == null) return;
        cameraFlipGeneration++;
        if (cameraFlipAnimator != null) {
            cameraFlipAnimator.removeAllListeners();
            cameraFlipAnimator.cancel();
            cameraFlipAnimator = null;
        }
        previewContainer.animate().cancel();
        previewContainer.animate().setListener(null);
        previewContainer.setRotationY(0f);
        cameraFlipInProgress = false;
        cameraFlipSessionReady = false;
        cameraFlipFirstFrameReady = false;
        cameraFlipAnimationCompleted = false;
        hideCameraSwitchPlaceholder(false);
    }

    private long getCameraFlipElapsedMs() {
        return cameraFlipStartedRealtimeMs == 0L
                ? 0L
                : Math.max(0L, SystemClock.elapsedRealtime() - cameraFlipStartedRealtimeMs);
    }

    private void hideCameraSwitchPlaceholder(boolean animated) {
        if (!switchPlaceholderVisible) return;
        switchPlaceholderVisible = false;
        textureOverlayView.animate().cancel();
        if (animated) {
            textureOverlayView.animate()
                    .alpha(0f)
                    .setDuration(120L)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        } else {
            textureOverlayView.setAlpha(0f);
        }
    }

    private void saveLastCameraBitmap(boolean persist) {
        if (!textureView.isAvailable()) return;
        Bitmap bitmap = textureView.getBitmap(
                SWITCH_PREVIEW_BITMAP_SIZE,
                SWITCH_PREVIEW_BITMAP_SIZE
        );
        if (bitmap == null) return;
        try {
            if (bitmap.getWidth() == 0
                    || bitmap.getHeight() == 0
                    || bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 2) == 0) {
                return;
            }
            bitmap = applyPreviewBitmapTransform(bitmap);
            Utilities.stackBlurBitmap(bitmap, 15);
            Bitmap previous = lastBitmap;
            lastBitmap = bitmap;
            if (previous != null && previous != bitmap && !previous.isRecycled()) {
                previous.recycle();
            }
            if (persist) {
                try (FileOutputStream stream = new FileOutputStream(
                        new File(ApplicationLoader.getFilesDirFixed(), "icthumb.jpg")
                )) {
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 87, stream);
                } catch (Throwable ignore) {
                }
            }
        } finally {
            if (bitmap != lastBitmap) bitmap.recycle();
        }
    }

    private Bitmap applyPreviewBitmapTransform(@NonNull Bitmap source) {
        if (textureView.getWidth() <= 0 || textureView.getHeight() <= 0) return source;
        textureView.getTransform(previewBitmapMatrix);
        if (previewBitmapMatrix.isIdentity()) return source;

        previewBitmapMatrix.getValues(previewBitmapMatrixValues);
        float scaleX = source.getWidth() / (float) textureView.getWidth();
        float scaleY = source.getHeight() / (float) textureView.getHeight();
        previewBitmapMatrixValues[Matrix.MSKEW_X] *= scaleX / scaleY;
        previewBitmapMatrixValues[Matrix.MTRANS_X] *= scaleX;
        previewBitmapMatrixValues[Matrix.MSKEW_Y] *= scaleY / scaleX;
        previewBitmapMatrixValues[Matrix.MTRANS_Y] *= scaleY;
        previewBitmapMatrixValues[Matrix.MPERSP_0] /= scaleX;
        previewBitmapMatrixValues[Matrix.MPERSP_1] /= scaleY;
        previewBitmapMatrix.setValues(previewBitmapMatrixValues);

        Bitmap transformed = Bitmap.createBitmap(
                source.getWidth(),
                source.getHeight(),
                Bitmap.Config.ARGB_8888
        );
        Canvas canvas = new Canvas(transformed);
        canvas.drawBitmap(source, previewBitmapMatrix, previewBitmapPaint);
        source.recycle();
        return transformed;
    }

    private TextureView createTextureView(Context context) {
        TextureView view = new TextureView(context) {
            @Override
            public void invalidate() {
                onPreviewTextureInvalidated();
                super.invalidate();
            }
        };
        view.setOpaque(true);
        view.setClickable(true);
        view.setCameraDistance(dp(8000));
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View target, Outline outline) {
                outline.setOval(0, 0, target.getWidth(), target.getHeight());
            }
        });
        view.setClipToOutline(true);
        return view;
    }

    private void onPreviewTextureInvalidated() {
        if (handlingPreviewTextureInvalidate || !isRecordingState()) return;
        handlingPreviewTextureInvalidate = true;
        try {
            lastPreviewUiFrameRealtimeNs = SystemClock.elapsedRealtimeNanos();
            updateRecordingUiFrame();
        } finally {
            handlingPreviewTextureInvalidate = false;
        }
    }

    private static float clamp(float value, float minimum, float maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private final class CameraContainer extends InstantCameraViewBase.InstantViewCameraContainer {
        private ImageReceiver imageReceiver;
        private float imageProgress;
        private boolean messageTransition;

        CameraContainer(Context context) {
            super(context);
            setWillNotDraw(false);
        }

        @Override
        public void setImageReceiver(ImageReceiver imageReceiver) {
            if (this.imageReceiver == null) imageProgress = 0f;
            this.imageReceiver = imageReceiver;
            invalidate();
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            super.dispatchDraw(canvas);
            if (imageReceiver == null) return;
            if (imageProgress < 1f) {
                imageProgress = Math.min(1f, imageProgress + 16f / 250f);
                invalidate();
            }
            canvas.save();
            canvas.translate(
                    progressView.getLeft() + previewContainer.getLeft() + textureView.getLeft(),
                    progressView.getTop() + previewContainer.getTop() + textureView.getTop()
            );
            if (imageReceiver.getImageWidth() != textureView.getWidth()) {
                float scale = textureView.getWidth() / imageReceiver.getImageWidth();
                canvas.scale(scale, scale);
            }
            canvas.translate(-imageReceiver.getImageX(), -imageReceiver.getImageY());
            float oldAlpha = imageReceiver.getAlpha();
            imageReceiver.setAlpha(imageProgress);
            imageReceiver.draw(canvas);
            imageReceiver.setAlpha(oldAlpha);
            canvas.restore();
        }
    }

    private static final class SendOptions {
        final boolean notify;
        final int scheduleDate;
        final int scheduleRepeatPeriod;
        final int ttl;
        final long effectId;
        final long stars;

        SendOptions(
                boolean notify,
                int scheduleDate,
                int scheduleRepeatPeriod,
                int ttl,
                long effectId,
                long stars
        ) {
            this.notify = notify;
            this.scheduleDate = scheduleDate;
            this.scheduleRepeatPeriod = scheduleRepeatPeriod;
            this.ttl = ttl;
            this.effectId = effectId;
            this.stars = stars;
        }
    }

    private static final class FocusIndicatorView extends View {
        private static final long INTRO_DURATION_MS = 220L;
        private static final long LOCK_HOLD_DELAY_MS = 320L;
        private static final long EXPOSURE_HOLD_DELAY_MS = 1900L;
        private static final long PERMANENT_LOCK_HOLD_DELAY_MS = 1900L;
        private static final long UNLOCK_HOLD_DELAY_MS = 180L;
        private static final long FADE_OUT_DURATION_MS = 240L;
        private static final long SAFETY_TIMEOUT_MS = 2600L;

        private final Paint outerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint lockRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint innerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sunTrackBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sunTrackFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sunKnobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sunRayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint evBadgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint evBadgeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF evBadgeRectTmp = new RectF();
        private final int baseRadius = dp(18);
        private final float startExpandRadius = dp(10);

        private ValueAnimator introAnimator;
        private ValueAnimator fadeAnimator;
        private float cx;
        private float cy;
        private float focusProgress = 1f;
        private float innerAlpha;
        private float outerAlpha;
        private boolean permanentLockMode;
        private boolean exposureSupported;
        private boolean exposureDragging;
        private float exposureNormalized;
        private float exposureEv;
        private boolean visible;
        private int generation;

        private final Runnable holdFadeRunnable = this::startFadeOut;
        private final Runnable safetyTimeoutRunnable = this::startFadeOut;

        FocusIndicatorView(Context context) {
            super(context);
            setClickable(false);
            setFocusable(false);
            setVisibility(GONE);
            outerPaint.setColor(0xffffffff);
            outerPaint.setStyle(Paint.Style.STROKE);
            outerPaint.setStrokeWidth(AndroidUtilities.dpf2(1.6f));
            lockRingPaint.setColor(0xffffca28);
            lockRingPaint.setStyle(Paint.Style.STROKE);
            lockRingPaint.setStrokeWidth(AndroidUtilities.dpf2(1.5f));
            innerPaint.setColor(0x7fffffff);
            innerPaint.setStyle(Paint.Style.FILL);
            sunTrackBgPaint.setStyle(Paint.Style.STROKE);
            sunTrackBgPaint.setStrokeCap(Paint.Cap.ROUND);
            sunTrackBgPaint.setStrokeWidth(AndroidUtilities.dpf2(2.4f));
            sunTrackFillPaint.setStyle(Paint.Style.STROKE);
            sunTrackFillPaint.setStrokeCap(Paint.Cap.ROUND);
            sunTrackFillPaint.setStrokeWidth(AndroidUtilities.dpf2(2.8f));
            sunKnobPaint.setStyle(Paint.Style.FILL);
            sunRayPaint.setStyle(Paint.Style.STROKE);
            sunRayPaint.setStrokeCap(Paint.Cap.ROUND);
            sunRayPaint.setStrokeWidth(AndroidUtilities.dpf2(1.5f));
            evBadgeBgPaint.setStyle(Paint.Style.FILL);
            evBadgeTextPaint.setColor(0xFFFFFFFF);
            evBadgeTextPaint.setTextSize(dp(10.5f));
            evBadgeTextPaint.setTypeface(AndroidUtilities.bold());
            evBadgeTextPaint.setTextAlign(Paint.Align.CENTER);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View target, Outline outline) {
                    outline.setOval(0, 0, target.getWidth(), target.getHeight());
                }
            });
            setClipToOutline(true);
        }

        boolean isShowing() {
            return visible && outerAlpha > 0.05f;
        }

        void showFocus(float x, float y, boolean expSupported) {
            showFocusInternal(x, y, false, expSupported, 0f, 0f);
        }

        void showFocusLock(float x, float y, boolean expSupported) {
            showFocusInternal(x, y, true, expSupported, 0f, 0f);
        }

        void revealForLockedExposure(float norm, float ev) {
            float tx = cx > 0f ? cx : getWidth() * 0.5f;
            float ty = cy > 0f ? cy : getHeight() * 0.5f;
            showFocusInternal(tx, ty, true, true, norm, ev);
        }

        void setExposure(float norm, float ev) {
            exposureNormalized = norm;
            exposureEv = ev;
            if (visible) {
                invalidate();
            }
        }

        void setExposureDragging(boolean dragging) {
            exposureDragging = dragging;
            if (dragging) {
                removeCallbacks(safetyTimeoutRunnable);
                removeCallbacks(holdFadeRunnable);
                if (fadeAnimator != null) {
                    fadeAnimator.cancel();
                    fadeAnimator = null;
                }
                outerAlpha = 1f;
                innerAlpha = 0.65f;
                focusProgress = 1f;
                setVisibility(VISIBLE);
                invalidate();
            } else if (visible) {
                long delay = Math.abs(exposureNormalized) > 0.02f || permanentLockMode
                        ? EXPOSURE_HOLD_DELAY_MS
                        : LOCK_HOLD_DELAY_MS;
                postDelayed(holdFadeRunnable, delay);
                invalidate();
            }
        }

        private void showFocusInternal(float x, float y, boolean permanentLock, boolean expSupported, float initNorm, float initEv) {
            cancelTimersAndAnimators();
            generation++;
            cx = x;
            cy = y;
            permanentLockMode = permanentLock;
            exposureSupported = expSupported;
            exposureNormalized = initNorm;
            exposureEv = initEv;
            exposureDragging = false;
            int ringColor = permanentLock ? 0xffffca28 : 0xffffffff;
            outerPaint.setColor(ringColor);
            innerPaint.setColor(permanentLock ? 0x66ffca28 : 0x7fffffff);
            visible = true;
            setVisibility(VISIBLE);
            if (!SharedConfig.animationsEnabled()) {
                focusProgress = 1f;
                innerAlpha = 0.55f;
                outerAlpha = 1f;
                invalidate();
                postDelayed(safetyTimeoutRunnable, (expSupported || permanentLock) ? PERMANENT_LOCK_HOLD_DELAY_MS : SAFETY_TIMEOUT_MS);
                return;
            }
            focusProgress = 0f;
            innerAlpha = 1f;
            outerAlpha = 1f;
            introAnimator = ValueAnimator.ofFloat(0f, 1f);
            introAnimator.setDuration(INTRO_DURATION_MS);
            introAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            introAnimator.addUpdateListener(animation -> {
                focusProgress = (float) animation.getAnimatedValue();
                invalidate();
            });
            introAnimator.start();
            postDelayed(safetyTimeoutRunnable, expSupported ? Math.max(SAFETY_TIMEOUT_MS, EXPOSURE_HOLD_DELAY_MS + 700L) : SAFETY_TIMEOUT_MS);
            invalidate();
        }

        void onFocusLocked(boolean locked) {
            if (!visible) {
                return;
            }
            if (locked && !permanentLockMode) {
                BotWebViewVibrationEffect.SELECTION_CHANGE.vibrate();
            }
            if (exposureDragging) {
                return;
            }
            removeCallbacks(safetyTimeoutRunnable);
            removeCallbacks(holdFadeRunnable);
            long delay = permanentLockMode
                    ? PERMANENT_LOCK_HOLD_DELAY_MS
                    : (exposureSupported ? EXPOSURE_HOLD_DELAY_MS : (locked ? LOCK_HOLD_DELAY_MS : UNLOCK_HOLD_DELAY_MS));
            postDelayed(holdFadeRunnable, delay);
        }

        void hideImmediate() {
            cancelTimersAndAnimators();
            generation++;
            visible = false;
            permanentLockMode = false;
            exposureDragging = false;
            exposureNormalized = 0f;
            exposureEv = 0f;
            focusProgress = 1f;
            innerAlpha = 0f;
            outerAlpha = 0f;
            if (getVisibility() != GONE) {
                setVisibility(GONE);
            }
            invalidate();
        }

        private void startFadeOut() {
            if (!visible || exposureDragging) {
                return;
            }
            removeCallbacks(safetyTimeoutRunnable);
            removeCallbacks(holdFadeRunnable);
            if (!SharedConfig.animationsEnabled()) {
                hideImmediate();
                return;
            }
            if (fadeAnimator != null) {
                fadeAnimator.cancel();
                fadeAnimator = null;
            }
            final int currentGen = generation;
            final float startOuter = outerAlpha;
            final float startInner = innerAlpha;
            fadeAnimator = ValueAnimator.ofFloat(1f, 0f);
            fadeAnimator.setDuration(FADE_OUT_DURATION_MS);
            fadeAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            fadeAnimator.addUpdateListener(animation -> {
                float factor = (float) animation.getAnimatedValue();
                outerAlpha = startOuter * factor;
                innerAlpha = startInner * factor * factor;
                invalidate();
            });
            fadeAnimator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (generation == currentGen && !exposureDragging) {
                        hideImmediate();
                    }
                }
            });
            fadeAnimator.start();
        }

        private void cancelTimersAndAnimators() {
            removeCallbacks(holdFadeRunnable);
            removeCallbacks(safetyTimeoutRunnable);
            if (introAnimator != null) {
                introAnimator.cancel();
                introAnimator = null;
            }
            if (fadeAnimator != null) {
                fadeAnimator.cancel();
                fadeAnimator = null;
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            cancelTimersAndAnimators();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (!visible || (outerAlpha <= 0f && innerAlpha <= 0f)) {
                return;
            }
            float clampedOuter = clamp(outerAlpha, 0f, 1f);
            outerPaint.setAlpha(Math.round(clampedOuter * 255f));
            innerPaint.setAlpha(Math.round(clamp(innerAlpha, 0f, 1f) * 127f));
            float outerR = baseRadius + startExpandRadius * (1f - focusProgress);
            canvas.drawCircle(cx, cy, outerR, outerPaint);
            if (permanentLockMode) {
                lockRingPaint.setAlpha(Math.round(clampedOuter * 225f));
                canvas.drawCircle(cx, cy, Math.max(dp(6), outerR - dp(5)), lockRingPaint);
            }
            canvas.drawCircle(cx, cy, baseRadius * focusProgress, innerPaint);

            if (exposureSupported && focusProgress > 0.1f) {
                drawExposureSlider(canvas, clampedOuter * Math.min(1f, (focusProgress - 0.1f) / 0.9f));
            }
        }

        private void drawExposureSlider(@NonNull Canvas canvas, float alphaFactor) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0 || alphaFactor <= 0.01f) {
                return;
            }
            float centerX = w * 0.5f;
            float centerY = h * 0.5f;
            float circleR = Math.min(w, h) * 0.5f - dp(12);
            float halfTrack = dp(42);
            float sideOffset = dp(34);
            boolean placeLeft = LocaleController.isRTL;
            float candX = placeLeft ? cx - sideOffset : cx + sideOffset;
            float trackTopLimit = cy - halfTrack;
            float trackBottomLimit = cy + halfTrack;
            if (Math.hypot(candX - centerX, Math.max(Math.abs(trackTopLimit - centerY), Math.abs(trackBottomLimit - centerY))) > circleR) {
                candX = placeLeft ? cx + sideOffset : cx - sideOffset;
            }
            float dxFromCenter = Math.abs(candX - centerX);
            float maxVerticalSpan = (float) Math.sqrt(Math.max(dp(20) * dp(20), circleR * circleR - dxFromCenter * dxFromCenter));
            float trackCenterY = clamp(cy, centerY - Math.max(0f, maxVerticalSpan - halfTrack), centerY + Math.max(0f, maxVerticalSpan - halfTrack));
            float trackTop = trackCenterY - halfTrack;
            float trackBottom = trackCenterY + halfTrack;
            float knobY = trackCenterY - clamp(exposureNormalized, -1f, 1f) * halfTrack;

            int accentColor = (permanentLockMode || exposureDragging || Math.abs(exposureNormalized) > 0.02f)
                    ? 0xFFFFCA28
                    : 0xFFFFFFFF;

            // Subtle track backing & neutral 0-EV tick
            sunTrackBgPaint.setColor(ColorUtils.setAlphaComponent(0xFFFFFFFF, Math.round(72f * alphaFactor)));
            canvas.drawLine(candX, trackTop, candX, trackBottom, sunTrackBgPaint);

            if (Math.abs(knobY - trackCenterY) > dp(2)) {
                sunTrackFillPaint.setColor(ColorUtils.setAlphaComponent(accentColor, Math.round(230f * alphaFactor)));
                canvas.drawLine(candX, trackCenterY, candX, knobY, sunTrackFillPaint);
            }

            // Center tick notch at 0 EV
            sunTrackBgPaint.setColor(ColorUtils.setAlphaComponent(0xFFFFFFFF, Math.round(145f * alphaFactor)));
            canvas.drawLine(candX - dp(3), trackCenterY, candX + dp(3), trackCenterY, sunTrackBgPaint);

            // Animated Sun icon at knobY
            float sunAlpha = Math.round(255f * alphaFactor);
            float rayLenBoost = 1f + 0.35f * clamp(exposureNormalized, -0.5f, 1f);
            float sunCoreR = dp(3.4f);
            float rayInnerR = dp(5.2f);
            float rayOuterR = dp(7.6f) * rayLenBoost;
            double rotOffset = exposureNormalized * 0.45;
            sunKnobPaint.setColor(ColorUtils.setAlphaComponent(accentColor, (int) sunAlpha));
            sunRayPaint.setColor(ColorUtils.setAlphaComponent(accentColor, (int) sunAlpha));
            canvas.drawCircle(candX, knobY, sunCoreR, sunKnobPaint);
            for (int i = 0; i < 8; i++) {
                double a = rotOffset + i * (Math.PI / 4.0);
                float cos = (float) Math.cos(a);
                float sin = (float) Math.sin(a);
                canvas.drawLine(candX + cos * rayInnerR, knobY + sin * rayInnerR, candX + cos * rayOuterR, knobY + sin * rayOuterR, sunRayPaint);
            }

            // Compact EV value badge shown while dragging exposure
            if (exposureDragging) {
                String evText = formatEvStop(exposureEv);
                float textW = evBadgeTextPaint.measureText(evText);
                float badgeW = textW + dp(12);
                float badgeH = dp(20);
                boolean badgeOnLeft = candX > centerX;
                float badgeCx = badgeOnLeft ? candX - dp(12) - badgeW * 0.5f : candX + dp(12) + badgeW * 0.5f;
                evBadgeRectTmp.set(badgeCx - badgeW * 0.5f, knobY - badgeH * 0.5f, badgeCx + badgeW * 0.5f, knobY + badgeH * 0.5f);
                evBadgeBgPaint.setColor(ColorUtils.setAlphaComponent(0xCC111318, (int) sunAlpha));
                canvas.drawRoundRect(evBadgeRectTmp, dp(10), dp(10), evBadgeBgPaint);
                evBadgeTextPaint.setColor(ColorUtils.setAlphaComponent(accentColor, (int) sunAlpha));
                Paint.FontMetrics fm = evBadgeTextPaint.getFontMetrics();
                canvas.drawText(evText, badgeCx, knobY - (fm.ascent + fm.descent) * 0.5f, evBadgeTextPaint);
            }
        }
    }
}
