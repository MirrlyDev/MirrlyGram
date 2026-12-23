package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.WindowCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.VideoEditedInfo;
import org.telegram.messenger.mirrly.MirrlyRoundVideoMath;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Stories.DarkThemeResourceProvider;
import org.telegram.utils.recorder.round.RoundVideoSession;
import org.telegram.utils.settings.SharedSettings;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Full-screen native dark composer that displays the full video behind a dimmed circular
 * crop mask (un-dimmed center circle with guide lines), lets the user trim up to 59.95s,
 * choose available resolution/FPS/bitrate from source capabilities, toggle audio, and send
 * as a Telegram round video message.
 */
public class MirrlyRoundVideoComposerDialog extends Dialog {

    public interface Callback {
        void onSendRoundVideo(@NonNull VideoEditedInfo info, boolean notify, int scheduleDate, int scheduleRepeatPeriod);
    }

    private static final int CONTROLS_HEIGHT_DP = 212;

    private final Activity activity;
    private final String videoPath;
    private final int currentAccount;
    private final long dialogId;
    private final Theme.ResourcesProvider resourcesProvider;
    private final Callback callback;

    private int rawWidth;
    private int rawHeight;
    private int rotationValue;
    private int displayWidth;
    private int displayHeight;
    private int sourceFramerate = 30;
    private int sourceBitrate;
    private long totalDurationMs;
    private boolean hasAudioTrack = true;

    private final List<Integer> availableSizes = new ArrayList<>();
    private final List<Integer> availableFps = new ArrayList<>();
    private final List<Integer> availableBitrates = new ArrayList<>();

    private long startMs;
    private long endMs;
    private int outputSize;
    private int outputFps = 30;
    private int outputBitrate = 1_000_000;
    private boolean muted;
    private boolean userPlaying = true;
    private boolean timelineDragging;
    private boolean sentOrClosing;
    private boolean firstFrameRendered;

    private float panXNorm;
    private float panYNorm;
    private float zoom = 1.0f;
    private float lastSnapSignX;
    private float lastSnapSignY;

    private FrameLayout rootView;
    private FrameLayout topBar;
    private TextView qualitySummaryPill;
    private FrameLayout previewStage;
    private TextureView textureView;
    private CropOverlayView cropOverlayView;
    private ImageView playGlyphView;
    private LinearLayout controlsColumn;
    private TextView rangeReadoutView;
    private TextView sizeChipView;
    private TextView fpsChipView;
    private TextView bitrateChipView;
    private TextView estSizeView;
    private TextView hintTextView;
    private VideoTimelinePlayView timelineView;
    private FrameLayout bottomBar;
    private ImageView muteButton;
    private ImageView resetCropButton;
    private ImageView playPauseButton;
    private FrameLayout sendButton;

    private ExoPlayer player;
    private int topInset;
    private int bottomInset;
    private int circleDiameter;
    private float guideAlpha;
    private ValueAnimator guideAnimator;
    private ValueAnimator resetAnimator;

    private final Runnable progressLoopRunnable = new Runnable() {
        @Override
        public void run() {
            if (sentOrClosing || player == null) {
                return;
            }
            if (!timelineDragging && userPlaying) {
                long posMs = player.getCurrentPosition();
                if (posMs < startMs || posMs >= endMs) {
                    player.seekTo(startMs);
                    posMs = startMs;
                }
                if (totalDurationMs > 0) {
                    timelineView.setProgress(posMs / (float) totalDurationMs);
                }
                long segLen = Math.max(1L, endMs - startMs);
                float ringProgress = Math.max(0f, Math.min(1f, (posMs - startMs) / (float) segLen));
                if (cropOverlayView != null) {
                    cropOverlayView.setProgress(ringProgress);
                }
            }
            AndroidUtilities.runOnUIThread(this, 33L);
        }
    };

    public MirrlyRoundVideoComposerDialog(
            @NonNull Activity activity,
            @NonNull String videoPath,
            int currentAccount,
            long dialogId,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull Callback callback
    ) {
        super(activity, R.style.TransparentDialogNoAnimation);
        this.activity = activity;
        this.videoPath = videoPath;
        this.currentAccount = currentAccount;
        this.dialogId = dialogId;
        this.resourcesProvider = resourcesProvider;
        this.callback = callback;
        this.outputSize = SharedSettings.roundVideoOutputResolution.get() == RoundVideoSession.OutputResolution.P360
                ? MirrlyRoundVideoMath.COMPACT_OUTPUT_SIZE
                : MirrlyRoundVideoMath.DEFAULT_OUTPUT_SIZE;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        configureFullscreenWindow();

        topInset = AndroidUtilities.statusBarHeight;
        bottomInset = AndroidUtilities.navigationBarHeight;

        if (!loadVideoMetadata()) {
            AndroidUtilities.runOnUIThread(() -> {
                dismiss();
                if (activity != null) {
                    BulletinFactory.global()
                            .createErrorBulletin(LocaleController.getString(R.string.MirrlyRoundVideoPrepareError))
                            .show();
                }
            });
            return;
        }

        buildUi();
        setContentView(rootView, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));
        configureFullscreenWindow();

        rootView.setAlpha(0f);
        rootView.animate().alpha(1f).setDuration(180L)
                .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                .start();
        initPlayer();
    }

    @Override
    protected void onStart() {
        super.onStart();
        configureFullscreenWindow();
    }

    private void configureFullscreenWindow() {
        Window window = getWindow();
        if (window == null) {
            return;
        }
        window.setWindowAnimations(R.style.DialogNoAnimation);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        window.setBackgroundDrawable(new ColorDrawable(0xFF0A0B0D));
        window.setGravity(Gravity.FILL);
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.MATCH_PARENT;
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(lp);
        }
        WindowCompat.setDecorFitsSystemWindows(window, false);
    }

    private boolean loadVideoMetadata() {
        File file = new File(videoPath);
        if (!file.exists() || file.length() <= 0) {
            return false;
        }
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(videoPath);
            String wStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            String hStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            String durStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            String rotStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            String brStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE);
            String hasAudioStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO);
            rawWidth = wStr != null ? Utilities.parseInt(wStr) : 0;
            rawHeight = hStr != null ? Utilities.parseInt(hStr) : 0;
            totalDurationMs = durStr != null ? Math.max(0L, Long.parseLong(durStr)) : 0L;
            rotationValue = rotStr != null ? ((Utilities.parseInt(rotStr) % 360) + 360) % 360 : 0;
            sourceBitrate = brStr != null ? Math.max(0, Utilities.parseInt(brStr)) : 0;
            hasAudioTrack = "yes".equalsIgnoreCase(hasAudioStr);
        } catch (Throwable e) {
            FileLog.e(e);
            return false;
        } finally {
            try {
                retriever.release();
            } catch (Throwable ignore) {
            }
        }
        if (rawWidth <= 0 || rawHeight <= 0 || totalDurationMs <= 0) {
            return false;
        }

        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(videoPath);
            boolean foundVideo = false;
            boolean foundAudio = false;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime == null) continue;
                if (!foundVideo && mime.startsWith("video/")) {
                    foundVideo = true;
                    if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        try {
                            sourceFramerate = Math.max(1, format.getInteger(MediaFormat.KEY_FRAME_RATE));
                        } catch (Throwable ignore) {
                            sourceFramerate = 30;
                        }
                    }
                } else if (mime.startsWith("audio/")) {
                    foundAudio = true;
                }
            }
            if (!foundVideo) {
                return false;
            }
            hasAudioTrack = foundAudio;
        } catch (Throwable e) {
            FileLog.e(e);
        } finally {
            try {
                extractor.release();
            } catch (Throwable ignore) {
            }
        }

        if (rotationValue == 90 || rotationValue == 270) {
            displayWidth = rawHeight;
            displayHeight = rawWidth;
        } else {
            displayWidth = rawWidth;
            displayHeight = rawHeight;
        }

        initEncodingOptions();

        MirrlyRoundVideoMath.Segment initial = MirrlyRoundVideoMath.clampSegment(0L, totalDurationMs, totalDurationMs);
        startMs = initial.startMs;
        endMs = initial.endMs;
        muted = !hasAudioTrack;
        return true;
    }

    private void initEncodingOptions() {
        availableSizes.clear();
        int minSide = Math.min(displayWidth, displayHeight);
        availableSizes.add(MirrlyRoundVideoMath.COMPACT_OUTPUT_SIZE);
        if (minSide >= 420) {
            availableSizes.add(MirrlyRoundVideoMath.DEFAULT_OUTPUT_SIZE);
        }
        if (minSide >= 580) {
            availableSizes.add(MirrlyRoundVideoMath.MAX_SERVER_DIMENSION);
        }
        if (!availableSizes.contains(outputSize)) {
            outputSize = availableSizes.contains(MirrlyRoundVideoMath.DEFAULT_OUTPUT_SIZE)
                    ? MirrlyRoundVideoMath.DEFAULT_OUTPUT_SIZE
                    : availableSizes.get(availableSizes.size() - 1);
        }

        availableFps.clear();
        if (sourceFramerate >= 20) {
            availableFps.add(24);
        }
        if (sourceFramerate >= 25 || availableFps.isEmpty()) {
            availableFps.add(30);
        }
        if (sourceFramerate >= 50) {
            availableFps.add(60);
        }
        if (availableFps.contains(30)) {
            outputFps = 30;
        } else {
            outputFps = availableFps.get(availableFps.size() - 1);
        }

        availableBitrates.clear();
        int[] candidates = new int[]{600_000, 900_000, 1_200_000, 1_600_000, 2_200_000};
        int cap = sourceBitrate > 0 ? Math.max(900_000, Math.min(2_200_000, sourceBitrate)) : 1_600_000;
        for (int c : candidates) {
            if (c <= cap + 150_000) {
                availableBitrates.add(c);
            }
        }
        if (availableBitrates.isEmpty()) {
            availableBitrates.add(900_000);
        }
        int preferred = SharedSettings.roundVideoVideoBitrate.get();
        if (preferred <= 0) {
            preferred = 1_200_000;
        }
        int best = availableBitrates.get(0);
        int bestDiff = Math.abs(best - preferred);
        for (int b : availableBitrates) {
            int d = Math.abs(b - preferred);
            if (d < bestDiff) {
                best = b;
                bestDiff = d;
            }
        }
        outputBitrate = best;
    }

    private void buildUi() {
        int initialW = Math.max(dp(320), AndroidUtilities.displaySize.x);
        int initialH = Math.max(dp(560), AndroidUtilities.displaySize.y);
        circleDiameter = computeCircleDiameter(initialW, initialH);

        rootView = new FrameLayout(activity) {
            @Override
            public WindowInsets onApplyWindowInsets(WindowInsets insets) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    android.graphics.Insets sys = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    topInset = Math.max(AndroidUtilities.statusBarHeight, sys.top);
                    bottomInset = Math.max(AndroidUtilities.navigationBarHeight, sys.bottom);
                } else {
                    topInset = Math.max(AndroidUtilities.statusBarHeight, insets.getSystemWindowInsetTop());
                    bottomInset = Math.max(AndroidUtilities.navigationBarHeight, insets.getSystemWindowInsetBottom());
                }
                applyInsetsPadding();
                return super.onApplyWindowInsets(insets);
            }

            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int w = MeasureSpec.getSize(widthMeasureSpec);
                int h = MeasureSpec.getSize(heightMeasureSpec);
                int nextCircle = computeCircleDiameter(w, h);
                if (nextCircle != circleDiameter) {
                    circleDiameter = nextCircle;
                }
                updatePreviewStageLayout();
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }
        };
        rootView.setBackgroundColor(0xFF0A0B0D);

        // True edge-to-edge video canvas (same look & feel as Telegram's native PhotoViewer).
        // The circle center sits in the visual midpoint between topBar and the floating bottom controls.
        previewStage = new FrameLayout(activity);
        previewStage.setBackgroundColor(0xFF000000);
        previewStage.setClipChildren(true);

        textureView = new TextureView(activity);
        textureView.setAlpha(0f);
        previewStage.addView(textureView, new FrameLayout.LayoutParams(circleDiameter, circleDiameter, Gravity.TOP | Gravity.LEFT));

        cropOverlayView = new CropOverlayView(activity);
        previewStage.addView(cropOverlayView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        playGlyphView = new ImageView(activity);
        playGlyphView.setScaleType(ImageView.ScaleType.CENTER);
        playGlyphView.setImageResource(R.drawable.msg_round_play_m);
        playGlyphView.setColorFilter(Color.WHITE);
        playGlyphView.setBackground(Theme.createCircleDrawable(dp(58), 0x7A000000));
        playGlyphView.setAlpha(0f);
        playGlyphView.setScaleX(0.78f);
        playGlyphView.setScaleY(0.78f);
        previewStage.addView(playGlyphView, LayoutHelper.createFrame(58, 58, Gravity.TOP | Gravity.LEFT));

        attachStageGestures(previewStage);
        rootView.addView(previewStage, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        // Top Bar floating over the edge-to-edge video with soft native gradient.
        topBar = new FrameLayout(activity);
        GradientDrawable topGrad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xB3000000, 0x00000000}
        );
        topBar.setBackground(topGrad);

        ImageView closeButton = new ImageView(activity);
        closeButton.setScaleType(ImageView.ScaleType.CENTER);
        closeButton.setImageResource(R.drawable.ic_ab_back);
        closeButton.setColorFilter(Color.WHITE);
        if (LocaleController.isRTL) {
            closeButton.setScaleX(-1f);
        }
        closeButton.setBackground(Theme.createSelectorDrawable(0x28FFFFFF, 1));
        closeButton.setContentDescription(LocaleController.getString(R.string.Back));
        closeButton.setOnClickListener(v -> cancelAndDismiss());
        ScaleStateListAnimator.apply(closeButton, 0.08f, 1.5f);
        topBar.addView(closeButton, LayoutHelper.createFrame(
                44, 44, (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL,
                LocaleController.isRTL ? 0 : 10, 0, LocaleController.isRTL ? 10 : 0, 0
        ));

        TextView titleView = new TextView(activity);
        titleView.setText(LocaleController.getString(R.string.MirrlyRoundVideoEditorTitle));
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17.5f);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setShadowLayer(dp(4), 0, dp(1), 0x66000000);
        topBar.addView(titleView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER));

        qualitySummaryPill = new TextView(activity);
        qualitySummaryPill.setTextColor(Color.WHITE);
        qualitySummaryPill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        qualitySummaryPill.setTypeface(AndroidUtilities.bold());
        qualitySummaryPill.setSingleLine(true);
        qualitySummaryPill.setGravity(Gravity.CENTER);
        qualitySummaryPill.setPadding(dp(12), 0, dp(12), 0);
        qualitySummaryPill.setBackground(Theme.createRoundRectDrawable(dp(15), 0x33000000));
        qualitySummaryPill.setOnClickListener(v -> showQualityMenu(v));
        ScaleStateListAnimator.apply(qualitySummaryPill, 0.06f, 1.5f);
        topBar.addView(qualitySummaryPill, LayoutHelper.createFrame(
                LayoutHelper.WRAP_CONTENT, 30,
                (LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT) | Gravity.CENTER_VERTICAL,
                LocaleController.isRTL ? 14 : 0, 0, LocaleController.isRTL ? 0 : 14, 0
        ));
        rootView.addView(topBar, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 56, Gravity.TOP));

        // Floating Bottom Controls over a soft native gradient (opaque enough near bottom so video text never bleeds through).
        controlsColumn = new LinearLayout(activity);
        controlsColumn.setOrientation(LinearLayout.VERTICAL);
        controlsColumn.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable bottomBg = new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xF2000000, 0xCC000000, 0x00000000}
        );
        controlsColumn.setBackground(bottomBg);
        controlsColumn.setPadding(0, dp(22), 0, bottomInset);

        // Plain TextView (never AnimatedTextView with WRAP_CONTENT height!).
        rangeReadoutView = new TextView(activity);
        rangeReadoutView.setTextColor(0xF2FFFFFF);
        rangeReadoutView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        rangeReadoutView.setTypeface(AndroidUtilities.bold());
        rangeReadoutView.setSingleLine(true);
        rangeReadoutView.setGravity(Gravity.CENTER);
        rangeReadoutView.setShadowLayer(dp(4), 0, dp(1), 0x80000000);
        controlsColumn.addView(rangeReadoutView, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, 22, Gravity.CENTER_HORIZONTAL, 16, 0, 16, 6
        ));

        // Soft borderless parameter pills row (only source-supported Resolution / FPS / Bitrate).
        LinearLayout chipsRow = new LinearLayout(activity);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setGravity(Gravity.CENTER);

        sizeChipView = createOptionChip();
        sizeChipView.setOnClickListener(v -> showSizeMenu(v));
        chipsRow.addView(sizeChipView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 26, 0, 0, 6, 0));

        fpsChipView = createOptionChip();
        fpsChipView.setOnClickListener(v -> showFpsMenu(v));
        chipsRow.addView(fpsChipView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 26, 0, 0, 6, 0));

        bitrateChipView = createOptionChip();
        bitrateChipView.setOnClickListener(v -> showBitrateMenu(v));
        chipsRow.addView(bitrateChipView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 26, 0, 0, 8, 0));

        estSizeView = new TextView(activity);
        estSizeView.setTextColor(0xB3FFFFFF);
        estSizeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f);
        estSizeView.setSingleLine(true);
        estSizeView.setGravity(Gravity.CENTER_VERTICAL);
        estSizeView.setShadowLayer(dp(3), 0, dp(1), 0x66000000);
        chipsRow.addView(estSizeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 26));

        controlsColumn.addView(chipsRow, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, 28, 16, 0, 16, 8
        ));

        // Native borderless timeline directly on the gradient (matches Telegram PhotoViewer).
        timelineView = new VideoTimelinePlayView(activity);
        timelineView.setMode(VideoTimelinePlayView.MODE_VIDEO);
        timelineView.setAllowWindowDrag(true);
        timelineView.setMinProgressDiff(Math.min(1.0f, MirrlyRoundVideoMath.MIN_SEGMENT_MS / (float) Math.max(1L, totalDurationMs)));
        timelineView.setMaxProgressDiff(Math.min(1.0f, MirrlyRoundVideoMath.MAX_SEGMENT_MS / (float) Math.max(1L, totalDurationMs)));
        timelineView.setVideoPath(videoPath, 0, startMs / (float) totalDurationMs, endMs / (float) totalDurationMs, -1);
        timelineView.setDelegate(new VideoTimelinePlayView.VideoTimelineViewDelegate() {
            @Override
            public void onLeftProgressChanged(float progress) {
                long nextStart = (long) (progress * totalDurationMs);
                MirrlyRoundVideoMath.Segment seg = MirrlyRoundVideoMath.clampSegment(nextStart, endMs, totalDurationMs);
                startMs = seg.startMs;
                endMs = seg.endMs;
                seekPreviewTo(startMs);
                updateReadouts();
            }

            @Override
            public void onRightProgressChanged(float progress) {
                long nextEnd = (long) (progress * totalDurationMs);
                MirrlyRoundVideoMath.Segment seg = MirrlyRoundVideoMath.clampSegment(startMs, nextEnd, totalDurationMs);
                startMs = seg.startMs;
                endMs = seg.endMs;
                seekPreviewTo(Math.max(startMs, endMs - 100L));
                updateReadouts();
            }

            @Override
            public void onWindowProgressChanged(float left, float right) {
                long windowMs = Math.max(MirrlyRoundVideoMath.MIN_SEGMENT_MS, endMs - startMs);
                long desiredStart = (long) (left * totalDurationMs);
                MirrlyRoundVideoMath.Segment seg = MirrlyRoundVideoMath.shiftWindow(
                        startMs,
                        windowMs,
                        desiredStart - startMs,
                        totalDurationMs
                );
                startMs = seg.startMs;
                endMs = seg.endMs;
                seekPreviewTo(startMs);
                updateReadouts();
            }

            @Override
            public void onPlayProgressChanged(float progress) {
                long target = (long) (progress * totalDurationMs);
                target = Math.max(startMs, Math.min(endMs, target));
                seekPreviewTo(target);
            }

            @Override
            public void didStartDragging(int type) {
                timelineDragging = true;
                if (player != null) {
                    player.pause();
                }
                AndroidUtilities.vibrateCursor(timelineView);
            }

            @Override
            public void didStopDragging(int type) {
                timelineDragging = false;
                if (player != null) {
                    long seekTarget = type == VideoTimelinePlayView.TYPE_RIGHT
                            ? startMs
                            : Math.max(startMs, Math.min(endMs, player.getCurrentPosition()));
                    player.seekTo(seekTarget);
                    if (userPlaying) {
                        player.play();
                    }
                }
                updateReadouts();
            }
        });
        controlsColumn.addView(timelineView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 12, 0, 12, 4));

        hintTextView = new TextView(activity);
        hintTextView.setTextColor(0xA6FFFFFF);
        hintTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        hintTextView.setGravity(Gravity.CENTER);
        hintTextView.setSingleLine(true);
        hintTextView.setEllipsize(TextUtils.TruncateAt.END);
        hintTextView.setShadowLayer(dp(3), 0, dp(1), 0x66000000);
        hintTextView.setText(totalDurationMs > MirrlyRoundVideoMath.MAX_SEGMENT_MS
                ? LocaleController.getString(R.string.MirrlyRoundVideoWindowHint)
                : LocaleController.getString(R.string.MirrlyRoundVideoCropHint));
        controlsColumn.addView(hintTextView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 20, 0, 20, 6));

        // Bottom Action Bar
        bottomBar = new FrameLayout(activity);

        muteButton = new ImageView(activity);
        muteButton.setScaleType(ImageView.ScaleType.CENTER);
        muteButton.setOnClickListener(v -> toggleMute());
        ScaleStateListAnimator.apply(muteButton, 0.08f, 1.5f);
        bottomBar.addView(muteButton, LayoutHelper.createFrame(
                46, 46, (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL,
                LocaleController.isRTL ? 0 : 18, 0, LocaleController.isRTL ? 18 : 0, 0
        ));

        resetCropButton = new ImageView(activity);
        resetCropButton.setScaleType(ImageView.ScaleType.CENTER);
        resetCropButton.setImageResource(R.drawable.msg_reset);
        resetCropButton.setColorFilter(Color.WHITE);
        resetCropButton.setBackground(Theme.createCircleDrawable(dp(46), 0x1EFFFFFF));
        resetCropButton.setContentDescription(LocaleController.getString(R.string.MirrlyRoundVideoResetCrop));
        resetCropButton.setOnClickListener(v -> resetCropAnimated());
        ScaleStateListAnimator.apply(resetCropButton, 0.08f, 1.5f);
        bottomBar.addView(resetCropButton, LayoutHelper.createFrame(
                46, 46, (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL,
                LocaleController.isRTL ? 0 : 74, 0, LocaleController.isRTL ? 74 : 0, 0
        ));

        playPauseButton = new ImageView(activity);
        playPauseButton.setScaleType(ImageView.ScaleType.CENTER);
        playPauseButton.setColorFilter(Color.WHITE);
        playPauseButton.setBackground(Theme.createCircleDrawable(dp(46), 0x1EFFFFFF));
        playPauseButton.setOnClickListener(v -> togglePlayback());
        ScaleStateListAnimator.apply(playPauseButton, 0.08f, 1.5f);
        bottomBar.addView(playPauseButton, LayoutHelper.createFrame(46, 46, Gravity.CENTER));

        sendButton = new FrameLayout(activity);
        sendButton.setBackground(Theme.createCircleDrawable(dp(54), Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider)));
        ImageView sendIcon = new ImageView(activity);
        sendIcon.setScaleType(ImageView.ScaleType.CENTER);
        sendIcon.setImageResource(R.drawable.ic_send);
        sendIcon.setColorFilter(Color.WHITE);
        if (LocaleController.isRTL) {
            sendIcon.setScaleX(-1f);
        }
        sendButton.addView(sendIcon, LayoutHelper.createFrame(28, 28, Gravity.CENTER, LocaleController.isRTL ? -1 : 1, 0, 0, 0));
        sendButton.setContentDescription(LocaleController.getString(R.string.MirrlyRoundVideoSend));
        sendButton.setOnClickListener(v -> triggerSend(true, 0, 0));
        sendButton.setOnLongClickListener(v -> showSendOptions(v));
        ScaleStateListAnimator.apply(sendButton, 0.08f, 1.5f);
        bottomBar.addView(sendButton, LayoutHelper.createFrame(
                54, 54, (LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT) | Gravity.CENTER_VERTICAL,
                LocaleController.isRTL ? 18 : 0, 0, LocaleController.isRTL ? 0 : 18, 0
        ));

        controlsColumn.addView(bottomBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 60, 0, 0, 0, 8));
        rootView.addView(controlsColumn, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.BOTTOM));

        updatePreviewStageLayout();
        updatePlayPauseUi();
        updateMuteUi();
        updateResetCropUi();
        updateReadouts();
        applyInsetsPadding();
    }

    private TextView createOptionChip() {
        TextView tv = new TextView(activity);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f);
        tv.setTypeface(AndroidUtilities.bold());
        tv.setSingleLine(true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(11), 0, dp(11), 0);
        tv.setBackground(Theme.createRoundRectDrawable(dp(13), 0x29FFFFFF));
        ScaleStateListAnimator.apply(tv, 0.06f, 1.5f);
        return tv;
    }

    private int computeCircleDiameter(int viewW, int viewH) {
        int usableH = Math.max(dp(220), viewH - topInset - bottomInset - dp(56 + CONTROLS_HEIGHT_DP + 12));
        return Math.max(dp(200), Math.min(viewW - dp(12), usableH));
    }

    private void applyInsetsPadding() {
        if (topBar != null) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) topBar.getLayoutParams();
            if (lp != null && lp.topMargin != topInset) {
                lp.topMargin = topInset;
                topBar.setLayoutParams(lp);
            }
        }
        if (controlsColumn != null && controlsColumn.getPaddingBottom() != bottomInset) {
            controlsColumn.setPadding(0, dp(22), 0, bottomInset);
        }
        updatePreviewStageLayout();
    }

    private void updatePreviewStageLayout() {
        if (textureView == null || circleDiameter <= 0) {
            return;
        }
        int stageW = rootView != null && rootView.getMeasuredWidth() > 0 ? rootView.getMeasuredWidth() : AndroidUtilities.displaySize.x;
        int stageH = rootView != null && rootView.getMeasuredHeight() > 0 ? rootView.getMeasuredHeight() : AndroidUtilities.displaySize.y;
        int safeTop = topInset + dp(56);
        int safeBottom = stageH - bottomInset - dp(CONTROLS_HEIGHT_DP);
        float centerY = safeTop + Math.max(circleDiameter, safeBottom - safeTop) * 0.5f;
        float centerX = stageW * 0.5f;

        if (cropOverlayView != null) {
            cropOverlayView.setCircleGeometry(circleDiameter, centerX, centerY);
        }

        // Fill edge-to-edge smoothly when the video aspect matches the screen (native Telegram style),
        // while always keeping the circle 100% covered.
        float scaleToCircle = circleDiameter / Math.max(1f, Math.min(displayWidth, displayHeight));
        float scaleFitScreen = Math.min(stageW / Math.max(1f, displayWidth), stageH / Math.max(1f, displayHeight));
        float baseScale = Math.max(scaleToCircle, scaleFitScreen);
        int texW = Math.max(circleDiameter, Math.round(displayWidth * baseScale));
        int texH = Math.max(circleDiameter, Math.round(displayHeight * baseScale));

        FrameLayout.LayoutParams tLp = (FrameLayout.LayoutParams) textureView.getLayoutParams();
        if (tLp != null && (tLp.width != texW || tLp.height != texH
                || tLp.leftMargin != Math.round(centerX - texW * 0.5f)
                || tLp.topMargin != Math.round(centerY - texH * 0.5f))) {
            tLp.width = texW;
            tLp.height = texH;
            tLp.leftMargin = Math.round(centerX - texW * 0.5f);
            tLp.topMargin = Math.round(centerY - texH * 0.5f);
            textureView.setLayoutParams(tLp);
        }
        if (playGlyphView != null) {
            FrameLayout.LayoutParams pLp = (FrameLayout.LayoutParams) playGlyphView.getLayoutParams();
            int px = Math.round(centerX - dp(29));
            int py = Math.round(centerY - dp(29));
            if (pLp != null && (pLp.leftMargin != px || pLp.topMargin != py)) {
                pLp.leftMargin = px;
                pLp.topMargin = py;
                playGlyphView.setLayoutParams(pLp);
            }
        }
        applyPreviewTransform();
    }

    private void applyPreviewTransform() {
        if (textureView == null || circleDiameter <= 0) {
            return;
        }
        int texW = textureView.getLayoutParams() != null && textureView.getLayoutParams().width > 0
                ? textureView.getLayoutParams().width
                : circleDiameter;
        int texH = textureView.getLayoutParams() != null && textureView.getLayoutParams().height > 0
                ? textureView.getLayoutParams().height
                : circleDiameter;
        float maxShiftX = Math.max(0f, (texW * zoom - circleDiameter) * 0.5f);
        float maxShiftY = Math.max(0f, (texH * zoom - circleDiameter) * 0.5f);

        textureView.setScaleX(zoom);
        textureView.setScaleY(zoom);
        textureView.setTranslationX(panXNorm * maxShiftX);
        textureView.setTranslationY(panYNorm * maxShiftY);
        updateResetCropUi();
    }

    private void attachStageGestures(View target) {
        final ScaleGestureDetector scaleDetector = new ScaleGestureDetector(activity, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(@NonNull ScaleGestureDetector detector) {
                float nextZoom = Math.max(1.0f, Math.min(MirrlyRoundVideoMath.MAX_ZOOM, zoom * detector.getScaleFactor()));
                if (Math.abs(nextZoom - zoom) > 0.001f) {
                    zoom = nextZoom;
                    applyPreviewTransform();
                    setGuideVisible(true);
                }
                return true;
            }
        });

        final GestureDetector gestureDetector = new GestureDetector(activity, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(@NonNull MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
                togglePlayback();
                return true;
            }

            @Override
            public boolean onDoubleTap(@NonNull MotionEvent e) {
                resetCropAnimated();
                return true;
            }

            @Override
            public boolean onScroll(@Nullable MotionEvent e1, @NonNull MotionEvent e2, float distanceX, float distanceY) {
                if (circleDiameter <= 0) {
                    return false;
                }
                int texW = textureView != null && textureView.getLayoutParams() != null && textureView.getLayoutParams().width > 0
                        ? textureView.getLayoutParams().width
                        : circleDiameter;
                int texH = textureView != null && textureView.getLayoutParams() != null && textureView.getLayoutParams().height > 0
                        ? textureView.getLayoutParams().height
                        : circleDiameter;
                float maxShiftX = Math.max(0f, (texW * zoom - circleDiameter) * 0.5f);
                float maxShiftY = Math.max(0f, (texH * zoom - circleDiameter) * 0.5f);
                boolean moved = false;
                if (maxShiftX > 1f) {
                    float nextX = Math.max(-1f, Math.min(1f, panXNorm - distanceX / maxShiftX));
                    float signX = Math.abs(nextX) < 0.03f ? 0f : Math.signum(nextX);
                    if (signX == 0f && lastSnapSignX != 0f) {
                        nextX = 0f;
                        AndroidUtilities.vibrateCursor(target);
                    }
                    lastSnapSignX = signX;
                    panXNorm = nextX;
                    moved = true;
                }
                if (maxShiftY > 1f) {
                    float nextY = Math.max(-1f, Math.min(1f, panYNorm - distanceY / maxShiftY));
                    float signY = Math.abs(nextY) < 0.03f ? 0f : Math.signum(nextY);
                    if (signY == 0f && lastSnapSignY != 0f) {
                        nextY = 0f;
                        AndroidUtilities.vibrateCursor(target);
                    }
                    lastSnapSignY = signY;
                    panYNorm = nextY;
                    moved = true;
                }
                if (moved) {
                    setGuideVisible(true);
                    applyPreviewTransform();
                }
                return moved;
            }
        });

        target.setOnTouchListener((v, event) -> {
            if (resetAnimator != null) {
                resetAnimator.cancel();
            }
            scaleDetector.onTouchEvent(event);
            gestureDetector.onTouchEvent(event);
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                setGuideVisible(false);
            }
            return true;
        });
    }

    private void setGuideVisible(boolean visible) {
        if (guideAnimator != null) {
            guideAnimator.cancel();
        }
        float target = visible ? 1f : 0f;
        guideAnimator = ValueAnimator.ofFloat(guideAlpha, target);
        guideAnimator.setDuration(visible ? 120L : 260L);
        guideAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        guideAnimator.addUpdateListener(anim -> {
            guideAlpha = (float) anim.getAnimatedValue();
            if (cropOverlayView != null) {
                cropOverlayView.setGuideAlpha(guideAlpha);
            }
        });
        guideAnimator.start();
    }

    private void resetCropAnimated() {
        if (Math.abs(panXNorm) < 0.005f && Math.abs(panYNorm) < 0.005f && Math.abs(zoom - 1f) < 0.005f) {
            return;
        }
        AndroidUtilities.vibrateCursor(resetCropButton);
        final float fromX = panXNorm;
        final float fromY = panYNorm;
        final float fromZ = zoom;
        if (resetAnimator != null) {
            resetAnimator.cancel();
        }
        resetAnimator = ValueAnimator.ofFloat(0f, 1f);
        resetAnimator.setDuration(240L);
        resetAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        resetAnimator.addUpdateListener(anim -> {
            float t = (float) anim.getAnimatedValue();
            panXNorm = AndroidUtilities.lerp(fromX, 0f, t);
            panYNorm = AndroidUtilities.lerp(fromY, 0f, t);
            zoom = AndroidUtilities.lerp(fromZ, 1f, t);
            applyPreviewTransform();
        });
        resetAnimator.start();
    }

    private void showQualityMenu(View anchor) {
        if (rootView == null) {
            return;
        }
        ItemOptions opts = ItemOptions.makeOptions(rootView, new DarkThemeResourceProvider(), anchor);
        for (int sz : availableSizes) {
            final int choice = sz;
            opts.addChecked(outputSize == choice, choice + "p", () -> {
                outputSize = choice;
                AndroidUtilities.vibrateCursor(anchor);
                updateReadouts();
            });
        }
        opts.addGap();
        for (int fps : availableFps) {
            final int choice = fps;
            opts.addChecked(outputFps == choice, choice + " fps", () -> {
                outputFps = choice;
                AndroidUtilities.vibrateCursor(anchor);
                updateReadouts();
            });
        }
        opts.addGap();
        for (int br : availableBitrates) {
            final int choice = br;
            opts.addChecked(outputBitrate == choice, formatBitrate(choice), () -> {
                outputBitrate = choice;
                AndroidUtilities.vibrateCursor(anchor);
                updateReadouts();
            });
        }
        opts.show();
    }

    private void showSizeMenu(View anchor) {
        if (rootView == null) return;
        ItemOptions opts = ItemOptions.makeOptions(rootView, new DarkThemeResourceProvider(), anchor);
        for (int sz : availableSizes) {
            final int choice = sz;
            opts.addChecked(outputSize == choice, choice + "p", () -> {
                outputSize = choice;
                AndroidUtilities.vibrateCursor(anchor);
                updateReadouts();
            });
        }
        opts.show();
    }

    private void showFpsMenu(View anchor) {
        if (rootView == null) return;
        ItemOptions opts = ItemOptions.makeOptions(rootView, new DarkThemeResourceProvider(), anchor);
        for (int fps : availableFps) {
            final int choice = fps;
            opts.addChecked(outputFps == choice, choice + " fps", () -> {
                outputFps = choice;
                AndroidUtilities.vibrateCursor(anchor);
                updateReadouts();
            });
        }
        opts.show();
    }

    private void showBitrateMenu(View anchor) {
        if (rootView == null) return;
        ItemOptions opts = ItemOptions.makeOptions(rootView, new DarkThemeResourceProvider(), anchor);
        for (int br : availableBitrates) {
            final int choice = br;
            opts.addChecked(outputBitrate == choice, formatBitrate(choice), () -> {
                outputBitrate = choice;
                AndroidUtilities.vibrateCursor(anchor);
                updateReadouts();
            });
        }
        opts.show();
    }

    private static String formatBitrate(int bps) {
        return String.format(Locale.US, "%.1f Mbps", bps / 1_000_000.0);
    }

    private static String formatEstimatedSize(long bytes) {
        if (bytes < 1024 * 1024) {
            return String.format(Locale.US, "~%d KB", Math.max(1L, bytes / 1024L));
        }
        return String.format(Locale.US, "~%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private void toggleMute() {
        if (!hasAudioTrack) {
            AndroidUtilities.shakeViewSpring(muteButton, -4f);
            BotWebViewVibrationEffect.APP_ERROR.vibrate();
            if (rootView != null) {
                BulletinFactory.of(rootView, resourcesProvider)
                        .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyRoundVideoNoAudio))
                        .show();
            }
            return;
        }
        muted = !muted;
        if (player != null) {
            player.setVolume(muted ? 0f : 1f);
        }
        AndroidUtilities.vibrateCursor(muteButton);
        updateMuteUi();
        updateReadouts();
    }

    private void updateMuteUi() {
        if (muteButton == null) {
            return;
        }
        // In Telegram's assets, media_mute shows speaker waves (sound ON) and media_unmute shows speaker with X (muted).
        muteButton.setImageResource(muted ? R.drawable.media_unmute : R.drawable.media_mute);
        muteButton.setColorFilter(muted ? 0xFFFF5A5F : Color.WHITE);
        muteButton.setBackground(Theme.createCircleDrawable(dp(46), muted ? 0x38FF5A5F : 0x24FFFFFF));
        muteButton.setAlpha(hasAudioTrack ? 1f : 0.45f);
        muteButton.setContentDescription(LocaleController.getString(
                muted ? R.string.MirrlyRoundVideoUnmute : R.string.MirrlyRoundVideoMute
        ));
    }

    private void updatePlayPauseUi() {
        if (playPauseButton == null) {
            return;
        }
        playPauseButton.setImageResource(userPlaying ? R.drawable.msg_round_pause_m : R.drawable.msg_round_play_m);
        playPauseButton.setContentDescription(LocaleController.getString(
                userPlaying ? R.string.AccActionPause : R.string.AccActionPlay
        ));
    }

    private void updateResetCropUi() {
        if (resetCropButton == null) {
            return;
        }
        boolean modified = Math.abs(panXNorm) > 0.01f || Math.abs(panYNorm) > 0.01f || zoom > 1.01f;
        resetCropButton.setAlpha(modified ? 1f : 0.35f);
        resetCropButton.setEnabled(modified);
    }

    private void updateReadouts() {
        long segLen = Math.max(0L, endMs - startMs);
        if (rangeReadoutView != null) {
            String text = MirrlyRoundVideoMath.formatTimeTenths(startMs)
                    + " – "
                    + MirrlyRoundVideoMath.formatTimeTenths(endMs)
                    + "  •  "
                    + MirrlyRoundVideoMath.formatTimeTenths(segLen);
            if (totalDurationMs > MirrlyRoundVideoMath.MAX_SEGMENT_MS) {
                text += "  •  " + LocaleController.getString(R.string.MirrlyRoundVideoMaxDuration);
            }
            rangeReadoutView.setText(text);
        }
        if (qualitySummaryPill != null) {
            qualitySummaryPill.setText(outputSize + "p · " + outputFps);
        }
        if (sizeChipView != null) {
            sizeChipView.setText(outputSize + "p");
        }
        if (fpsChipView != null) {
            fpsChipView.setText(outputFps + " fps");
        }
        if (bitrateChipView != null) {
            bitrateChipView.setText(formatBitrate(outputBitrate));
        }
        if (estSizeView != null) {
            boolean finalMuted = muted || !hasAudioTrack;
            double durationSec = Math.max(0.1, segLen / 1000.0);
            long estBytes = Math.max(1L, (long) (durationSec * (outputBitrate + (finalMuted ? 0 : 64_000)) / 8.0));
            estSizeView.setText(formatEstimatedSize(estBytes));
        }
    }

    private void togglePlayback() {
        if (player == null) {
            return;
        }
        userPlaying = !userPlaying;
        if (userPlaying) {
            if (player.getCurrentPosition() >= endMs || player.getCurrentPosition() < startMs) {
                player.seekTo(startMs);
            }
            player.play();
        } else {
            player.pause();
        }
        playGlyphView.animate().cancel();
        playGlyphView.animate()
                .alpha(userPlaying ? 0f : 1f)
                .scaleX(userPlaying ? 0.78f : 1f)
                .scaleY(userPlaying ? 0.78f : 1f)
                .setDuration(180L)
                .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                .start();
        updatePlayPauseUi();
    }

    private void seekPreviewTo(long ms) {
        if (player != null) {
            player.seekTo(Math.max(0L, Math.min(totalDurationMs, ms)));
        }
        long segLen = Math.max(1L, endMs - startMs);
        if (cropOverlayView != null) {
            cropOverlayView.setProgress(Math.max(0f, Math.min(1f, (ms - startMs) / (float) segLen)));
        }
    }

    private boolean showSendOptions(View anchor) {
        if (rootView == null) {
            return false;
        }
        boolean canSchedule = dialogId != 0 && dialogId != -1;
        TLRPC.Chat chat = dialogId < 0 ? MessagesController.getInstance(currentAccount).getChat(-dialogId) : null;
        if (chat != null && !ChatObject.canWriteToChat(chat)) {
            canSchedule = false;
        }
        final boolean scheduleAllowed = canSchedule;
        ItemOptions.makeOptions(rootView, new DarkThemeResourceProvider(), anchor)
                .add(R.drawable.input_notify_off, LocaleController.getString(R.string.MirrlyRoundVideoSendSilent), () -> triggerSend(false, 0, 0))
                .addIf(scheduleAllowed, R.drawable.msg_calendar2, LocaleController.getString(
                        dialogId == UserConfig.getInstance(currentAccount).getClientUserId()
                                ? R.string.SetReminder
                                : R.string.ScheduleMessage
                ), () -> AlertsCreator.createScheduleDatePickerDialog(
                        activity,
                        dialogId,
                        (notify, scheduleDate, scheduleRepeatPeriod) -> triggerSend(notify, scheduleDate, scheduleRepeatPeriod),
                        resourcesProvider
                ))
                .show();
        return true;
    }

    private void triggerSend(boolean notify, int scheduleDate, int scheduleRepeatPeriod) {
        if (sentOrClosing) {
            return;
        }
        if (totalDurationMs <= 0 || endMs <= startMs) {
            AndroidUtilities.shakeViewSpring(sendButton, -5f);
            BotWebViewVibrationEffect.APP_ERROR.vibrate();
            return;
        }
        sentOrClosing = true;
        VideoEditedInfo info = buildVideoEditedInfo();
        releasePlayer();
        callback.onSendRoundVideo(info, notify, scheduleDate, scheduleRepeatPeriod);
        dismissAnimated();
    }

    private VideoEditedInfo buildVideoEditedInfo() {
        MirrlyRoundVideoMath.Segment safeSeg = MirrlyRoundVideoMath.clampSegment(startMs, endMs, totalDurationMs);
        float effectiveZoom = zoom;
        if (textureView != null && circleDiameter > 0) {
            int texW = textureView.getLayoutParams() != null && textureView.getLayoutParams().width > 0
                    ? textureView.getLayoutParams().width
                    : circleDiameter;
            float minTexSide = Math.max(1f, Math.min(texW,
                    textureView.getLayoutParams() != null && textureView.getLayoutParams().height > 0
                            ? textureView.getLayoutParams().height
                            : circleDiameter));
            effectiveZoom = Math.max(1.0f, Math.min(MirrlyRoundVideoMath.MAX_ZOOM, (minTexSide * zoom) / circleDiameter));
        }
        MirrlyRoundVideoMath.SquareCropParams crop = MirrlyRoundVideoMath.computeSquareCropParams(
                rawWidth,
                rawHeight,
                rotationValue,
                panXNorm,
                panYNorm,
                effectiveZoom,
                outputSize
        );
        int bitrate = Math.max(400_000, outputBitrate);
        boolean finalMuted = muted || !hasAudioTrack;
        long durationMs = safeSeg.durationMs();
        double durationSec = Math.max(0.1, durationMs / 1000.0);

        VideoEditedInfo info = new VideoEditedInfo();
        info.roundVideo = true;
        info.originalPath = videoPath;
        info.originalWidth = rawWidth;
        info.originalHeight = rawHeight;
        info.rotationValue = rotationValue;
        info.resultWidth = crop.transformWidth;
        info.resultHeight = crop.transformHeight;
        info.startTime = safeSeg.startMs * 1000L;
        info.endTime = safeSeg.endMs * 1000L;
        info.start = safeSeg.startMs / (float) Math.max(1L, totalDurationMs);
        info.end = safeSeg.endMs / (float) Math.max(1L, totalDurationMs);
        info.originalDuration = totalDurationMs * 1000L;
        info.estimatedDuration = durationMs;
        info.framerate = outputFps;
        info.bitrate = finalMuted ? -1 : bitrate;
        info.originalBitrate = sourceBitrate;
        info.muted = finalMuted;
        info.estimatedSize = Math.max(1L, (long) (durationSec * (bitrate + (finalMuted ? 0 : 64_000)) / 8.0));

        MediaController.CropState cropState = new MediaController.CropState();
        cropState.cropPx = crop.cropPx;
        cropState.cropPy = crop.cropPy;
        cropState.cropPw = crop.cropPw;
        cropState.cropPh = crop.cropPh;
        cropState.cropScale = crop.cropScale;
        cropState.cropRotate = 0f;
        cropState.transformWidth = crop.transformWidth;
        cropState.transformHeight = crop.transformHeight;
        cropState.transformRotation = crop.transformRotation;
        cropState.mirrored = false;
        info.cropState = cropState;
        return info;
    }

    private void initPlayer() {
        releasePlayer();
        player = VideoPlayer.withSteadyPositionUpdates(new ExoPlayer.Builder(activity)).build();
        player.setVideoTextureView(textureView);
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(new File(videoPath))));
        player.setRepeatMode(Player.REPEAT_MODE_OFF);
        player.setVolume(muted ? 0f : 1f);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (!sentOrClosing && playbackState == Player.STATE_ENDED && player != null && userPlaying && !timelineDragging) {
                    player.seekTo(startMs);
                    player.play();
                }
            }

            @Override
            public void onRenderedFirstFrame() {
                if (!firstFrameRendered && textureView != null) {
                    firstFrameRendered = true;
                    textureView.animate().alpha(1f).setDuration(160L)
                            .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                            .start();
                }
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                FileLog.e(error);
            }
        });
        player.prepare();
        player.seekTo(startMs);
        player.play();
        AndroidUtilities.runOnUIThread(progressLoopRunnable, 33L);
    }

    private void releasePlayer() {
        AndroidUtilities.cancelRunOnUIThread(progressLoopRunnable);
        if (guideAnimator != null) {
            guideAnimator.cancel();
            guideAnimator = null;
        }
        if (resetAnimator != null) {
            resetAnimator.cancel();
            resetAnimator = null;
        }
        if (player != null) {
            try {
                player.clearVideoTextureView(textureView);
                player.release();
            } catch (Throwable ignore) {
            }
            player = null;
        }
    }

    private void cancelAndDismiss() {
        if (sentOrClosing) {
            return;
        }
        sentOrClosing = true;
        dismissAnimated();
    }

    private void dismissAnimated() {
        releasePlayer();
        if (timelineView != null) {
            timelineView.destroy();
        }
        if (rootView == null) {
            dismiss();
            return;
        }
        rootView.animate().alpha(0f).setDuration(180L)
                .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        if (isShowing()) {
                            MirrlyRoundVideoComposerDialog.super.dismiss();
                        }
                    }
                }).start();
    }

    @Override
    public void onBackPressed() {
        cancelAndDismiss();
    }

    @Override
    public void dismiss() {
        if (!sentOrClosing) {
            sentOrClosing = true;
            releasePlayer();
            if (timelineView != null) {
                timelineView.destroy();
            }
        }
        try {
            super.dismiss();
        } catch (Throwable ignore) {
        }
    }

    /**
     * Draws a dimmed mask outside the circle while leaving the circular video region
     * completely clear and bright, plus crop guide lines, crisp border, and playback ring.
     */
    private final class CropOverlayView extends View {
        private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint guidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringProgressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path maskPath = new Path();
        private final Path circleClipPath = new Path();
        private final RectF ringOval = new RectF();
        private int diameter;
        private float centerX = -1f;
        private float centerY = -1f;
        private float progress;
        private float guideAlpha;

        CropOverlayView(Context context) {
            super(context);
            scrimPaint.setColor(0xA6000000);
            scrimPaint.setStyle(Paint.Style.FILL);
            maskPath.setFillType(Path.FillType.EVEN_ODD);

            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(dp(1.25f));
            borderPaint.setColor(0x99FFFFFF);

            guidePaint.setStyle(Paint.Style.STROKE);
            guidePaint.setStrokeWidth(dp(1f));
            guidePaint.setColor(Color.WHITE);

            ringTrackPaint.setStyle(Paint.Style.STROKE);
            ringTrackPaint.setStrokeWidth(dp(2.5f));
            ringTrackPaint.setColor(0x26FFFFFF);

            ringProgressPaint.setStyle(Paint.Style.STROKE);
            ringProgressPaint.setStrokeWidth(dp(3.0f));
            ringProgressPaint.setStrokeCap(Paint.Cap.ROUND);
            ringProgressPaint.setColor(Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider));
        }

        void setCircleGeometry(int diameterPx, float cx, float cy) {
            if (diameter != diameterPx || Math.abs(centerX - cx) > 0.5f || Math.abs(centerY - cy) > 0.5f) {
                diameter = diameterPx;
                centerX = cx;
                centerY = cy;
                invalidate();
            }
        }

        void setProgress(float value) {
            float clamped = Math.max(0f, Math.min(1f, value));
            if (Math.abs(clamped - progress) > 0.001f) {
                progress = clamped;
                invalidate();
            }
        }

        void setGuideAlpha(float alpha) {
            guideAlpha = Math.max(0f, Math.min(1f, alpha));
            invalidate();
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0 || diameter <= 0) {
                return;
            }
            float cx = centerX >= 0f ? centerX : w * 0.5f;
            float cy = centerY >= 0f ? centerY : h * 0.5f;
            float r = diameter * 0.5f;

            // 1. Softly dim everything outside the circle; keep the inside 100% clear.
            maskPath.reset();
            maskPath.addRect(0, 0, w, h, Path.Direction.CW);
            maskPath.addCircle(cx, cy, r, Path.Direction.CCW);
            canvas.drawPath(maskPath, scrimPaint);

            // 2. Native rule-of-thirds lines shown smoothly only while dragging/zooming.
            if (guideAlpha > 0.01f) {
                canvas.save();
                circleClipPath.reset();
                circleClipPath.addCircle(cx, cy, r, Path.Direction.CW);
                canvas.clipPath(circleClipPath);
                guidePaint.setAlpha((int) (130 * guideAlpha));
                float left = cx - r;
                float top = cy - r;
                canvas.drawLine(left + diameter / 3f, top, left + diameter / 3f, top + diameter, guidePaint);
                canvas.drawLine(left + diameter * 2f / 3f, top, left + diameter * 2f / 3f, top + diameter, guidePaint);
                canvas.drawLine(left, top + diameter / 3f, left + diameter, top + diameter / 3f, guidePaint);
                canvas.drawLine(left, top + diameter * 2f / 3f, left + diameter, top + diameter * 2f / 3f, guidePaint);
                guidePaint.setAlpha((int) (190 * guideAlpha));
                float tick = dp(7);
                canvas.drawLine(cx - tick, cy, cx + tick, cy, guidePaint);
                canvas.drawLine(cx, cy - tick, cx, cy + tick, guidePaint);
                canvas.restore();
            }

            // 3. Clean native circle border + outer playback progress ring (no camera-style corner brackets).
            canvas.drawCircle(cx, cy, r, borderPaint);

            float ringR = r + dp(6);
            ringOval.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR);
            canvas.drawOval(ringOval, ringTrackPaint);
            if (progress > 0.001f) {
                canvas.drawArc(ringOval, -90f, progress * 360f, false, ringProgressPaint);
            }
        }
    }
}
