package org.telegram.utils.recorder.round;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.MeteringRectangle;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Range;
import android.util.Size;
import android.util.SizeF;
import android.view.Display;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

final class RoundVideoCameraController {

    interface Callback {
        void onConfigured(@NonNull CameraInfo info, boolean cameraSwitch);

        void onRecordingStarted();

        void onCameraSwitchStarted(@NonNull RoundVideoSession.CameraFacing facing);

        void onCameraSwitchFirstFrame();

        void onTapFocusCompleted(float nx, float ny, boolean locked, boolean permanentLock);

        void onFocusLockChanged(boolean permanentLocked, float nx, float ny);

        void onZoomRatioCorrected(float effectiveZoomRatio);

        void onExposureChanged(float normalized, float ev);

        void onRecordingStopped();

        /** The active segment cannot continue, but the samples written so far stay valid. */
        void onSegmentInterrupted(@NonNull Exception error);

        void onError(@NonNull Exception error);
    }

    static final class CameraInfo {
        final RoundVideoSession.CameraFacing facing;
        final RoundVideoSession.CameraResolution cameraResolution;
        final RoundVideoSession.FrameRate frameRate;
        final Size recordingSize;
        final float minimumZoomRatio;
        final float maximumZoomRatio;
        final float extendedMaximumZoomRatio;
        final float hardwareMaximumZoomRatio;
        final boolean torchAvailable;
        final boolean tapToFocusSupported;
        final boolean exposureSupported;
        final float minExposureEv;
        final float maxExposureEv;
        final boolean macroSupported;
        final boolean macroActive;
        final boolean macroDedicated;

        CameraInfo(
                RoundVideoSession.CameraFacing facing,
                RoundVideoSession.CameraResolution cameraResolution,
                RoundVideoSession.FrameRate frameRate,
                Size recordingSize,
                float minimumZoomRatio,
                float maximumZoomRatio,
                float extendedMaximumZoomRatio,
                float hardwareMaximumZoomRatio,
                boolean torchAvailable,
                boolean tapToFocusSupported,
                boolean exposureSupported,
                float minExposureEv,
                float maxExposureEv,
                boolean macroSupported,
                boolean macroActive,
                boolean macroDedicated
        ) {
            this.facing = facing;
            this.cameraResolution = cameraResolution;
            this.frameRate = frameRate;
            this.recordingSize = recordingSize;
            this.minimumZoomRatio = minimumZoomRatio;
            this.maximumZoomRatio = maximumZoomRatio;
            this.extendedMaximumZoomRatio = extendedMaximumZoomRatio;
            this.hardwareMaximumZoomRatio = hardwareMaximumZoomRatio;
            this.torchAvailable = torchAvailable;
            this.tapToFocusSupported = tapToFocusSupported;
            this.exposureSupported = exposureSupported;
            this.minExposureEv = minExposureEv;
            this.maxExposureEv = maxExposureEv;
            this.macroSupported = macroSupported;
            this.macroActive = macroActive;
            this.macroDedicated = macroDedicated;
        }
    }

    /** What the controller does after the devices it is closing are gone. */
    private enum AfterClose {
        NONE,
        /** Open the camera for {@link #requestedFacing} again (sequential switch, recovery). */
        REOPEN,
        /** Create the single-camera session on the still open active device. */
        RETRY_SESSION,
        /** Continue a camera switch sequentially after a dual-active fallback. */
        CONTINUE_SWITCH,
        /** Submit the active repeating request (zoom) once the standby camera is gone. */
        APPLY_REQUEST
    }

    private static final class CameraSelection {
        final String id;
        final String deviceId;
        @Nullable final String physicalCameraId;
        final RoundVideoSession.CameraFacing facing;
        final CameraCharacteristics characteristics;
        final Size recordingSize;
        final int sourceCropSize;
        final RoundVideoSession.CameraResolution cameraResolution;
        final RoundVideoSession.FrameRate frameRate;
        final Range<Integer> fpsRange;
        final OutputPair regularFallbackPair;
        final float minimumZoomRatio;
        final float maximumZoomRatio;
        final float hardwareMaximumZoomRatio;
        final boolean ultraWideLens;
        final float ultraWideNominalRatio;
        final boolean macroLens;
        final boolean macroDedicated;
        final float macroNominalRatio;

        CameraSelection(
                String id,
                String deviceId,
                @Nullable String physicalCameraId,
                RoundVideoSession.CameraFacing facing,
                CameraCharacteristics characteristics,
                Size recordingSize,
                int sourceCropSize,
                RoundVideoSession.CameraResolution cameraResolution,
                RoundVideoSession.FrameRate frameRate,
                Range<Integer> fpsRange,
                OutputPair regularFallbackPair,
                float minimumZoomRatio,
                float maximumZoomRatio,
                float hardwareMaximumZoomRatio,
                boolean ultraWideLens,
                float ultraWideNominalRatio,
                boolean macroLens,
                boolean macroDedicated,
                float macroNominalRatio
        ) {
            this.id = id;
            this.deviceId = deviceId;
            this.physicalCameraId = physicalCameraId;
            this.facing = facing;
            this.characteristics = characteristics;
            this.recordingSize = recordingSize;
            this.sourceCropSize = sourceCropSize;
            this.cameraResolution = cameraResolution;
            this.frameRate = frameRate;
            this.fpsRange = fpsRange;
            this.regularFallbackPair = regularFallbackPair;
            this.minimumZoomRatio = minimumZoomRatio;
            this.maximumZoomRatio = maximumZoomRatio;
            this.hardwareMaximumZoomRatio = hardwareMaximumZoomRatio;
            this.ultraWideLens = ultraWideLens;
            this.ultraWideNominalRatio = ultraWideNominalRatio;
            this.macroLens = macroLens;
            this.macroDedicated = macroDedicated;
            this.macroNominalRatio = macroNominalRatio;
        }
    }

    private static final int PREVIEW_SHORT_SIDE = 720;
    private static final int MAXIMUM_SOURCE_SHORT_SIDE = 1088;
    private static final int MAXIMUM_SOURCE_LONG_SIDE = 1920;
    private static final int MAXIMUM_CROP_OVERSIZE_PERCENT = 15;
    private static final float MAXIMUM_UI_ZOOM_RATIO = 4f;
    private static final float DISCRETE_ULTRAWIDE_ENTER_RATIO = 0.92f;
    private static final float DISCRETE_ULTRAWIDE_EXIT_RATIO = 0.97f;
    private static final long ZOOM_REPEAT_INTERVAL_NS = 16_000_000L;
    private static final int ZOOM_VERIFICATION_FAILURE_FRAMES = 10;
    private static final int UW_ZOOM_VERIFICATION_FAILURE_FRAMES = 36;
    static final float EXTENDED_MAXIMUM_ZOOM_RATIO = RoundVideoZoomMath.BACK_EXTENDED_MAX_ZOOM_RATIO;
    private static final long FRAME_METRICS_PERIOD_NS = 5_000_000_000L;
    private static final long FRAME_GAP_WARNING_NS = 50_000_000L;
    private static final long FRAME_GAP_SEVERE_NS = 100_000_000L;
    private static final int TORCH_VERIFICATION_RETRY_FRAME = 3;
    private static final int TORCH_VERIFICATION_FAILURE_FRAME = 6;
    private static final long COMMON_START_TIMEOUT_MS = 3_000L;
    private static final long TAP_FOCUS_HOLD_TIMEOUT_MS = 3_000L;
    private static final long FIRST_FRAME_TIMEOUT_MS = 2_000L;

    private final Context context;
    private final CameraManager cameraManager;
    private final TextureView previewView;
    private final RoundVideoSession.OutputResolution outputResolution;
    private final int outputSize;
    private final int videoBitrate;
    private final RoundVideoSession.CameraResolution requestedCameraResolution;
    private final RoundVideoSession.FrameRate requestedFrameRate;
    private final boolean compositionEnabled;
    private final RoundVideoSession.ZoomMode zoomMode;
    private final RoundVideoDiagnostics diagnostics;
    private final Callback callback;
    private final Rect zoomCropRect = new Rect();
    private final HashSet<String> brokenHardwareZoomIds = new HashSet<>();
    private final HashSet<String> brokenLogicalUltraWideIds = new HashSet<>();
    private final HashSet<String> brokenDiscreteUltraWideIds = new HashSet<>();
    private final HashSet<String> brokenDiscreteMacroIds = new HashSet<>();
    private boolean hiddenRearIdsProbed;
    private final ArrayList<String> extraHiddenRearIds = new ArrayList<>();

    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private String cameraId;
    private String deviceId;
    @Nullable
    private String activePhysicalCameraId;
    private volatile CameraCharacteristics characteristics;
    private volatile Size recordingSize;
    private volatile int sourceCropSize;
    private Surface previewSurface;
    private Surface recordingSurface;
    private Surface secondaryRecordingSurface;
    private RoundVideoGlProcessor glProcessor;
    private RoundVideoCodecRecorder recorder;
    private RoundVideoCodecRecorder commonStartRecorder;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private CameraCaptureSession warmCaptureSession;
    private CaptureRequest.Builder repeatingBuilder;
    private CaptureRequest.Builder warmRepeatingBuilder;
    private RoundVideoMp4Writer writer;
    private volatile RoundVideoSession.CameraFacing requestedFacing;
    private RoundVideoSession.CameraFacing activeFacing;
    private RoundVideoSession.CameraFacing selectedFacing;
    private RoundVideoSession.CameraResolution activeCameraResolution;
    private RoundVideoSession.FrameRate activeFrameRate;
    private Range<Integer> activeFpsRange;
    private OutputPair regularFallbackPair;
    private long timelineOffsetUs;
    private volatile float zoomProgress;
    private volatile float requestedZoomRatio = 1f;
    private float lastAppliedHardwareZoomRatio = 1f;
    private volatile float minimumZoomRatio = 1f;
    private float maximumZoomRatio = 1f;
    private float hardwareMaximumZoomRatio = 1f;
    private float ultraWideNominalRatio = 1f;
    private boolean activeBackUltraWide;
    private boolean requestedBackUltraWide;
    private boolean activeBackMacro;
    private boolean requestedBackMacro;
    private boolean backMacroSupported;
    private boolean activeBackMacroDedicated;
    private float macroNominalRatio = 1f;
    private boolean switchingBackLens;
    private boolean discreteUltraWideDisabled;
    private boolean discreteMacroDisabled;
    private boolean backPreferLogicalUltraWide;
    @Nullable
    private String backLogicalMainPhysicalId;
    private boolean pendingZoomUpdate;
    private int zoomVerifyMinGeneration;
    private int hwZoomMismatchFrames;
    private int uwZoomMismatchFrames;
    private long lastZoomRepeatRequestNs;
    private boolean torchEnabled;
    private boolean torchVerificationPending;
    private int torchVerificationFrames;
    private int torchVerificationRetries;
    private int requestGeneration;
    private int torchVerificationGeneration;
    private int tapFocusGeneration;
    private boolean tapFocusActive;
    private boolean tapFocusPermanentLock;
    private boolean tapFocusAeLocked;
    private MeteringRectangle[] tapFocusAfRegions;
    private MeteringRectangle[] tapFocusAeRegions;
    private boolean tapFocusCompletionPending;
    private long tapFocusStartFrameNumber = -1L;
    private float tapFocusNx;
    private float tapFocusNy;
    private float exposureNormalized;
    private int exposureCompensationIndex;
    private boolean exposureDragging;
    private boolean exposurePendingRelock;
    private static final long EXPOSURE_RELOCK_DELAY_MS = 420L;
    private volatile boolean active;
    private volatile boolean switchingCamera;
    private boolean notifySwitchCompletion;
    private volatile boolean awaitingSwitchPreviewFrame;
    private volatile boolean stopping;
    private volatile boolean previewTransformEnabled;
    private boolean frontConfigurationLogged;
    private boolean backConfigurationLogged;
    private boolean frameRateFallbackAttempted;
    /** The GL processor reported the segment's first active camera frame; set on the GL thread. */
    private volatile boolean firstFrameReceived;
    private boolean firstFrameRecoveryAttempted;
    private boolean frameRatePolicyResolved;
    private boolean force30Fps;
    private int encoderFrameRate;
    private CameraSelection frontSelection;
    private CameraSelection backSelection;
    private CameraSelection backUltraWideSelection;
    private CameraSelection backMacroSelection;
    /** Both cameras of the session form an advertised concurrent pair; kept across segments. */
    private boolean dualPairSupported;
    /** Dual-active was given up for this session after a failure; never retried. */
    private boolean dualDisabled;
    /** The current segment streams both cameras, so a switch only swaps roles. */
    private boolean dualActiveMode;
    private boolean activeDualSessionConfigured;
    private boolean warmDualSessionConfigured;
    private boolean activeInputSecondary;
    private CameraDevice warmCameraDevice;
    private CameraSelection warmCameraSelection;
    private RoundVideoSession.CameraFacing pendingWarmSwitchFacing;
    /**
     * Every device handed to the controller by a current open request, until its onClosed.
     * Closing goes through {@link #closeDevice}, so no role field can leak a device.
     */
    private final ArrayList<CameraDevice> ownedDevices = new ArrayList<>();
    /** Owned devices whose close() was issued; their callbacks are ignored until onClosed. */
    private final ArrayList<CameraDevice> closingDevices = new ArrayList<>();
    /** Continuation run once every closing device has reported onClosed. */
    private AfterClose afterClose = AfterClose.NONE;
    /** Set on the main thread by {@link #release()}; the controller is not reusable after it. */
    private volatile boolean released;
    /** The main and warm open requests whose result may still be adopted; camera thread only. */
    private OpenRequest mainOpenRequest;
    private OpenRequest warmOpenRequest;
    /** Open requests without a first result yet; camera thread only. */
    private int unsettledOpenRequests;
    /** Camera thread to quit once {@link #unsettledOpenRequests} drops to zero after release. */
    private HandlerThread quitWhenOpensSettle;
    private long warmCameraOpenRequestedNs;
    private long cameraCloseRequestedNs;
    private long switchSelectionStartedNs;
    /** Display rotation the GL processor currently compensates; camera thread only. */
    private int appliedDisplayRotation;
    private long segmentStartedNs;
    private long cameraOpenRequestedNs;
    private long captureSessionRequestedNs;
    private long cameraSwitchStartedNs;
    private long previewFpsStartedNs;
    private long previewFrames;
    private long previewLastCallbackNs;
    private long previewLastTimestampNs;
    private long previewIntervalCount;
    private long previewIntervalTotalNs;
    private double previewIntervalSquaredTotalNs;
    private long previewIntervalMinimumNs;
    private long previewIntervalMaximumNs;
    private long previewGapsOver50Ms;
    private long previewGapsOver100Ms;
    private long previewTimestampFrames;
    private long previewTimestampFirstNs;
    private long previewTimestampLastNs;
    private long previewTimestampNonMonotonic;
    private long captureFpsFirstTimestampNs;
    private long captureFpsLastTimestampNs;
    private long captureFrames;
    private long captureLastCallbackNs;
    private long captureSensorIntervalCount;
    private long captureSensorIntervalTotalNs;
    private double captureSensorIntervalSquaredTotalNs;
    private long captureSensorIntervalMinimumNs;
    private long captureSensorIntervalMaximumNs;
    private long captureSensorGapsOver50Ms;
    private long captureSensorGapsOver100Ms;
    private long captureCallbackIntervalCount;
    private long captureCallbackIntervalTotalNs;
    private long captureCallbackIntervalMaximumNs;

    private final View.OnLayoutChangeListener layoutChangeListener = (
            view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom
    ) -> updatePreviewTransform();

    private final Runnable commonStartTimeoutRunnable = () -> {
        RoundVideoCodecRecorder pendingRecorder = commonStartRecorder;
        if (!active || stopping || pendingRecorder == null || recorder != pendingRecorder) return;
        commonStartRecorder = null;
        reportError(new IllegalStateException(
                "Timed out waiting for synchronized audio and video start"
        ));
    };

    private final Runnable tapFocusResetRunnable = () -> resetTapFocusIfCurrent(tapFocusGeneration);
    private final Runnable exposureRelockRunnable = this::relockExposureIfPending;
    private final Runnable firstFrameTimeoutRunnable = this::onFirstFrameTimeout;

    /**
     * Some HALs (OnePlus) occasionally stream only the standby camera of a concurrent pair, so
     * the active one never delivers a frame and the recording cannot start. The camera is then
     * reopened alone once.
     */
    private void onFirstFrameTimeout() {
        if (!active || stopping || firstFrameReceived || captureSession == null) return;
        diagnostics.log("active camera first frame timeout: dualActive=" + dualActiveMode
                + ", captureFrames=" + captureFrames
                + ", retried=" + firstFrameRecoveryAttempted
                + ", segmentElapsedMs=" + elapsedMs(segmentStartedNs));
        if (firstFrameRecoveryAttempted) return;
        firstFrameRecoveryAttempted = true;
        if (dualActiveMode) {
            fallbackFromDualMode("active camera delivered no frames", null, false);
        } else {
            closeAllAndReopen("active camera delivered no frames", null);
        }
    }

    RoundVideoCameraController(
            @NonNull Context context,
            @NonNull TextureView previewView,
            @NonNull RoundVideoSession.OutputResolution outputResolution,
            int videoBitrate,
            @NonNull RoundVideoSession.CameraResolution cameraResolution,
            @NonNull RoundVideoSession.FrameRate frameRate,
            boolean compositionEnabled,
            @NonNull RoundVideoSession.ZoomMode zoomMode,
            @NonNull RoundVideoDiagnostics diagnostics,
            @NonNull Callback callback
    ) {
        this.context = context.getApplicationContext();
        this.cameraManager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        this.previewView = previewView;
        this.outputResolution = outputResolution;
        this.outputSize = outputResolution.getSize();
        this.videoBitrate = videoBitrate;
        this.requestedCameraResolution = cameraResolution;
        this.requestedFrameRate = frameRate;
        this.compositionEnabled = compositionEnabled;
        this.zoomMode = zoomMode;
        this.diagnostics = diagnostics;
        this.callback = callback;
        previewView.addOnLayoutChangeListener(layoutChangeListener);
    }

    void startSegment(
            @NonNull RoundVideoMp4Writer writer,
            long timelineOffsetUs,
            @NonNull RoundVideoSession.CameraFacing facing
    ) {
        if (released) {
            diagnostics.log("camera segment start ignored: controller released");
            return;
        }
        ensureThread();
        this.writer = writer;
        this.timelineOffsetUs = timelineOffsetUs;
        requestedFacing = facing;
        active = true;
        stopping = false;
        requestedZoomRatio = 1f;
        zoomProgress = 0f;
        lastAppliedHardwareZoomRatio = 1f;
        requestedBackUltraWide = false;
        activeBackUltraWide = false;
        requestedBackMacro = false;
        activeBackMacro = false;
        activeBackMacroDedicated = false;
        switchingBackLens = false;
        discreteUltraWideDisabled = false;
        discreteMacroDisabled = false;
        pendingZoomUpdate = false;
        zoomVerifyMinGeneration = 0;
        hwZoomMismatchFrames = 0;
        uwZoomMismatchFrames = 0;
        lastZoomRepeatRequestNs = 0L;
        resetExposureState(false);
        resetTapFocusState();
        frameRateFallbackAttempted = false;
        firstFrameReceived = false;
        firstFrameRecoveryAttempted = false;
        commonStartRecorder = null;
        previewTransformEnabled = true;
        segmentStartedNs = SystemClock.elapsedRealtimeNanos();
        resetPreviewFrameMetrics();
        resetCaptureFpsMeasurement();
        diagnostics.log("camera segment start: facing=" + facing
                + ", timelineOffsetUs=" + timelineOffsetUs
                + ", textureAvailable=" + previewView.isAvailable());
        previewView.setSurfaceTextureListener(previewListener);
        maybeOpenCamera();
    }

    boolean setCameraFacing(@NonNull RoundVideoSession.CameraFacing facing) {
        requestedFacing = facing;
        Handler handler = cameraHandler;
        if (!active || handler == null) return false;
        handler.post(() -> switchCameraIfNeeded(facing));
        return true;
    }

    boolean setMacroEnabled(boolean enabled) {
        Handler handler = cameraHandler;
        if (!active || stopping || handler == null) return false;
        handler.post(() -> {
            if (!active || stopping || activeFacing != RoundVideoSession.CameraFacing.BACK) {
                return;
            }
            if (enabled && (!backMacroSupported || backMacroSelection == null)) {
                diagnostics.log("macro requested but unavailable on active rear camera");
                callback.onConfigured(buildCameraInfo(), false);
                return;
            }
            if (enabled == activeBackMacro) {
                return;
            }
            if (enabled) {
                // Dedicated macro lenses have their own optical magnification (e.g. 2x telemacro).
                if (backMacroSelection != null && backMacroSelection.macroDedicated) {
                    requestedZoomRatio = 1f;
                    zoomProgress = 0f;
                    callback.onZoomRatioCorrected(1f);
                }
                switchBackLensIfNeeded(false, true);
            } else {
                switchBackLensIfNeeded(false, false);
            }
        });
        return true;
    }

    boolean setZoom(float progress) {
        float clampedProgress = clamp(progress, 0f, 1f);
        float maxNative = Math.max(1f, maximumZoomRatio);
        return setZoomRatio(1f + clampedProgress * (maxNative - 1f));
    }

    boolean setZoomRatio(float ratio) {
        float minZoom = clamp(minimumZoomRatio, 0.35f, 1f);
        RoundVideoSession.CameraFacing currentFacing = activeFacing != null ? activeFacing : requestedFacing;
        float maxAllowed = RoundVideoZoomMath.getMaxZoomRatioForFacing(
                currentFacing == RoundVideoSession.CameraFacing.FRONT
        );
        float clamped = clamp(ratio, minZoom, maxAllowed);
        requestedZoomRatio = clamped;
        float maxNative = Math.max(1f, maximumZoomRatio);
        zoomProgress = maxNative <= 1f
                ? 0f
                : clamp((clamped - 1f) / (maxNative - 1f), 0f, 1f);
        Handler handler = cameraHandler;
        if (!active || handler == null) return true;
        handler.removeCallbacks(applyZoomRunnable);
        handler.post(applyZoomRunnable);
        return true;
    }

    boolean setExposureNormalized(float normalized, boolean userDragging) {
        Handler handler = cameraHandler;
        if (!active || stopping || switchingCamera || handler == null) {
            return false;
        }
        float clamped = clamp(normalized, -1f, 1f);
        handler.post(() -> applyExposureNormalized(clamped, userDragging));
        return true;
    }

    boolean setTorchEnabled(boolean enabled) {
        Handler handler = cameraHandler;
        if (!active || handler == null) return false;
        handler.post(() -> {
            torchEnabled = enabled;
            torchVerificationPending = isTorchAvailable();
            torchVerificationFrames = 0;
            torchVerificationRetries = 0;
            diagnostics.log("torch requested: enabled=" + enabled
                    + ", available=" + isTorchAvailable()
                    + ", cameraId=" + cameraId
                    + ", facing=" + activeFacing);
            applyRepeatingRequest();
        });
        return true;
    }

    boolean focusAtNormalizedPoint(float nx, float ny) {
        return focusAtNormalizedPoint(nx, ny, false);
    }

    boolean focusAndLockAtNormalizedPoint(float nx, float ny) {
        return focusAtNormalizedPoint(nx, ny, true);
    }

    private boolean focusAtNormalizedPoint(float nx, float ny, boolean permanentLock) {
        Handler handler = cameraHandler;
        if (!active || stopping || switchingCamera || handler == null) {
            return false;
        }
        if (!isTapToFocusSupported(characteristics)) {
            return false;
        }
        float clampedX = clamp(nx, 0f, 1f);
        float clampedY = clamp(ny, 0f, 1f);
        handler.post(() -> triggerTapToFocus(clampedX, clampedY, permanentLock));
        return true;
    }

    boolean unlockFocus() {
        Handler handler = cameraHandler;
        if (!active || stopping || switchingCamera || handler == null) {
            return false;
        }
        handler.post(() -> {
            if (!active || stopping || switchingCamera) {
                return;
            }
            boolean hadExposure = Math.abs(exposureNormalized) > 0.01f || exposureCompensationIndex != 0;
            if (!tapFocusActive && !hadExposure) {
                return;
            }
            submitTapFocusCancelIfPossible();
            resetExposureState(true);
            resetTapFocusState();
            applyRepeatingRequest();
        });
        return true;
    }

    boolean stopSegment() {
        Handler handler = cameraHandler;
        if (!active || stopping || handler == null) return false;
        stopping = true;
        previewTransformEnabled = false;
        diagnostics.log("camera segment stop requested");
        handler.post(() -> {
            active = false;
            cancelCommonStartWait();
            if (recorder != null) {
                long stopPresentationTimeUs = recorder.requestStop();
                if (glProcessor != null && stopPresentationTimeUs != Long.MAX_VALUE) {
                    glProcessor.stopRecordingAt(stopPresentationTimeUs);
                }
            }
            closeCameraAndSurfaces();
            if (recorder != null) {
                recorder.stop();
                recorder = null;
            }
            stopping = false;
            callback.onRecordingStopped();
        });
        return true;
    }

    void release() {
        released = true;
        active = false;
        previewView.setSurfaceTextureListener(null);
        previewView.removeOnLayoutChangeListener(layoutChangeListener);
        Handler handler = cameraHandler;
        HandlerThread thread = cameraThread;
        cameraHandler = null;
        cameraThread = null;
        if (handler == null || thread == null) return;
        handler.removeCallbacks(applyZoomRunnable);
        handler.removeCallbacks(deferredZoomRepeatRunnable);
        handler.removeCallbacks(exposureRelockRunnable);
        handler.post(() -> {
            cancelCommonStartWait();
            if (recorder != null) {
                long stopPresentationTimeUs = recorder.requestStop();
                if (glProcessor != null && stopPresentationTimeUs != Long.MAX_VALUE) {
                    glProcessor.stopRecordingAt(stopPresentationTimeUs);
                }
            }
            closeCameraAndSurfaces();
            if (recorder != null) {
                recorder.stop();
                recorder = null;
            }
            if (unsettledOpenRequests > 0) {
                // A result posted to a quit looper is dropped and its device never closed, so
                // the thread lives until every open request has answered.
                diagnostics.log("release waits for camera open results: pending="
                        + unsettledOpenRequests);
                quitWhenOpensSettle = thread;
            } else {
                thread.quitSafely();
            }
        });
    }

    /**
     * Issues one camera open with its own callback. Only the request still current for its role
     * when the device opens may hand it to the controller; a released, stopped or superseded
     * request closes the device it receives.
     */
    @SuppressLint("MissingPermission")
    private void openCameraTracked(@NonNull String id, boolean warm) throws CameraAccessException {
        OpenRequest request = new OpenRequest(warm ? warmDeviceCallback : deviceCallback, warm);
        if (warm) {
            warmOpenRequest = request;
        } else {
            mainOpenRequest = request;
        }
        try {
            cameraManager.openCamera(id, request, cameraHandler);
        } catch (CameraAccessException | RuntimeException e) {
            request.settle();
            if (warm ? warmOpenRequest == request : mainOpenRequest == request) {
                if (warm) warmOpenRequest = null; else mainOpenRequest = null;
            }
            throw e;
        }
    }

    private final class OpenRequest extends CameraDevice.StateCallback {
        private final CameraDevice.StateCallback delegate;
        private final boolean warm;
        private boolean cancelled;
        private boolean settled;
        /** The delegate received the opened device and owns it from then on. */
        private boolean adopted;
        /** Any callback reached the delegate, so it also expects the device's onClosed. */
        private boolean delivered;

        OpenRequest(@NonNull CameraDevice.StateCallback delegate, boolean warm) {
            this.delegate = delegate;
            this.warm = warm;
            unsettledOpenRequests++;
        }

        void cancel() {
            cancelled = true;
        }

        void settle() {
            if (settled) return;
            settled = true;
            unsettledOpenRequests--;
            HandlerThread thread = quitWhenOpensSettle;
            if (unsettledOpenRequests <= 0 && thread != null) {
                quitWhenOpensSettle = null;
                diagnostics.log("camera open results settled after release; quitting thread");
                thread.quitSafely();
            }
        }

        private boolean isCurrent() {
            return !released && !cancelled && (warm ? warmOpenRequest : mainOpenRequest) == this;
        }

        private void detach() {
            if (warm ? warmOpenRequest == this : mainOpenRequest == this) {
                if (warm) warmOpenRequest = null; else mainOpenRequest = null;
            }
        }

        @Override
        public void onOpened(@NonNull CameraDevice device) {
            boolean current = isCurrent();
            detach();
            settle();
            if (!current) {
                diagnostics.log("stale camera open closed: id=" + device.getId()
                        + ", warm=" + warm + ", released=" + released);
                device.close();
                if (warm && !released) {
                    onStaleWarmOpenSettled();
                }
                return;
            }
            adopted = true;
            delivered = true;
            ownedDevices.add(device);
            delegate.onOpened(device);
        }

        @Override
        public void onDisconnected(@NonNull CameraDevice device) {
            boolean current = isCurrent();
            settle();
            if (released || !adopted && !current) {
                detach();
                device.close();
                if (warm && !released) {
                    onStaleWarmOpenSettled();
                }
                return;
            }
            detach();
            delivered = true;
            delegate.onDisconnected(device);
        }

        @Override
        public void onError(@NonNull CameraDevice device, int error) {
            boolean current = isCurrent();
            settle();
            if (released || !adopted && !current) {
                diagnostics.log("stale camera error ignored: id=" + device.getId()
                        + ", error=" + cameraErrorName(error) + ", warm=" + warm);
                detach();
                device.close();
                if (warm && !released) {
                    onStaleWarmOpenSettled();
                }
                return;
            }
            detach();
            delivered = true;
            delegate.onError(device, error);
        }

        @Override
        public void onClosed(@NonNull CameraDevice device) {
            // A device that failed before opening is still closed by the delegate and tracked in
            // closingDevices until this callback, so it is forwarded after any delivery.
            if (delivered && !released) delegate.onClosed(device);
        }
    }

    private void ensureThread() {
        if (cameraThread != null) return;
        cameraThread = new HandlerThread("RoundVideoCamera2");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());
    }

    private final Runnable applyZoomRunnable = this::applyZoomRequest;
    private final Runnable deferredZoomRepeatRunnable = this::submitDeferredZoomRequest;

    /**
     * Some HALs (Oppo) reject or crash on a zoom change while the other camera streams
     * concurrently, so the first zoom ends dual-active and is applied once the standby closed.
     */
    private boolean hasDiscreteUltraWideBack() {
        return !discreteUltraWideDisabled
                && backUltraWideSelection != null
                && backSelection != null
                && (!backPreferLogicalUltraWide || isLogicalUltraWideBrokenForCamera(backSelection.id));
    }

    private boolean desiredBackUltraWideForZoom(float zoomRatio) {
        if (!hasDiscreteUltraWideBack()) {
            return false;
        }
        return activeBackUltraWide
                ? zoomRatio < DISCRETE_ULTRAWIDE_EXIT_RATIO
                : zoomRatio <= DISCRETE_ULTRAWIDE_ENTER_RATIO;
    }

    private boolean isHardwareZoomBlockedByDual() {
        return dualActiveMode || isStandbyOpening() || !closingDevices.isEmpty();
    }

    private boolean isHardwareZoomBlockedByPhysical() {
        return activePhysicalCameraId != null;
    }

    private boolean isHardwareZoomBrokenForActiveCamera() {
        return (cameraId != null && brokenHardwareZoomIds.contains(cameraId))
                || isHardwareZoomBlockedByPhysical();
    }

    private boolean isLogicalUltraWideBrokenForActiveCamera() {
        return cameraId != null && brokenLogicalUltraWideIds.contains(cameraId);
    }

    private boolean needsHardwareZoomExitFromDual() {
        if (requestedZoomRatio < 0.98f && !isLogicalUltraWideBrokenForActiveCamera()
                && minimumZoomRatio < 0.98f && !hasDiscreteUltraWideBack()) {
            return true;
        }
        if (requestedZoomRatio < 0.98f && hasDiscreteUltraWideBack()) {
            return true;
        }
        return zoomMode != RoundVideoSession.ZoomMode.GL_ONLY
                && !isHardwareZoomBrokenForActiveCamera()
                && requestedZoomRatio > 1.001f
                && hardwareMaximumZoomRatio > 1.05f;
    }

    @NonNull
    private RoundVideoZoomMath.ZoomTargets computeCurrentZoomTargets(boolean allowHardwareZoom, boolean allowLogicalUltraWide) {
        float activeNominal = activeBackUltraWide ? ultraWideNominalRatio : 1f;
        return RoundVideoZoomMath.computeZoomTargets(
                requestedZoomRatio,
                activeNominal,
                minimumZoomRatio,
                hardwareMaximumZoomRatio,
                allowHardwareZoom,
                allowLogicalUltraWide
        );
    }

    private float computeCurrentDigitalZoomRatio() {
        boolean allowHw = zoomMode != RoundVideoSession.ZoomMode.GL_ONLY
                && !isHardwareZoomBrokenForActiveCamera()
                && !isHardwareZoomBlockedByDual();
        boolean allowLogicalUw = !isLogicalUltraWideBrokenForActiveCamera()
                && !isHardwareZoomBlockedByDual();
        return computeCurrentZoomTargets(allowHw, allowLogicalUw).digitalZoomRatio;
    }

    private float computeHardwareZoomTarget() {
        boolean allowHw = zoomMode != RoundVideoSession.ZoomMode.GL_ONLY
                && !isHardwareZoomBrokenForActiveCamera()
                && !isHardwareZoomBlockedByDual();
        boolean allowLogicalUw = !isLogicalUltraWideBrokenForActiveCamera()
                && !isHardwareZoomBlockedByDual();
        return computeCurrentZoomTargets(allowHw, allowLogicalUw).hardwareZoomRatio;
    }

    private void submitDeferredZoomRequest() {
        if (!active || stopping) return;
        applyZoomRequest();
    }

    private void applyZoomRequest() {
        Handler handler = cameraHandler;
        if (handler != null) {
            handler.removeCallbacks(deferredZoomRepeatRunnable);
        }
        if (switchingCamera || switchingBackLens) {
            pendingZoomUpdate = true;
            return;
        }
        if (active && !stopping && activeFacing == RoundVideoSession.CameraFacing.BACK) {
            if (requestedZoomRatio < DISCRETE_ULTRAWIDE_ENTER_RATIO && hasDiscreteUltraWideBack()) {
                switchBackLensIfNeeded(true, false);
                return;
            }
            if (activeBackMacro && Math.abs(requestedZoomRatio - 1f) > 0.12f
                    && activeBackMacroDedicated && requestedZoomRatio < 0.98f) {
                switchBackLensIfNeeded(hasDiscreteUltraWideBack(), false);
                return;
            }
            if (hasDiscreteUltraWideBack() && !activeBackMacro) {
                boolean wantUltraWide = desiredBackUltraWideForZoom(requestedZoomRatio);
                if (wantUltraWide != activeBackUltraWide) {
                    switchBackLensIfNeeded(wantUltraWide, false);
                    return;
                }
            }
        }
        boolean dualBlocking = isHardwareZoomBlockedByDual();
        boolean allowHw = zoomMode != RoundVideoSession.ZoomMode.GL_ONLY
                && !isHardwareZoomBrokenForActiveCamera()
                && !dualBlocking;
        boolean allowLogicalUw = !isLogicalUltraWideBrokenForActiveCamera()
                && !dualBlocking;
        RoundVideoZoomMath.ZoomTargets targets = computeCurrentZoomTargets(allowHw, allowLogicalUw);
        if (dualActiveMode && needsHardwareZoomExitFromDual()) {
            if (glProcessor != null) {
                glProcessor.setDigitalZoom(targets.digitalZoomRatio);
            }
            pendingZoomUpdate = true;
            if (!active) {
                return;
            }
            disableDualActive(
                    cameraDevice == null
                            ? "zoom requested before camera open"
                            : (captureSession == null || !activeDualSessionConfigured
                                    ? "zoom requested during dual session setup"
                                    : "zoom requested"),
                    null,
                    AfterClose.APPLY_REQUEST
            );
            return;
        }
        if ((isStandbyOpening() || !closingDevices.isEmpty()) && needsHardwareZoomExitFromDual()) {
            if (glProcessor != null) {
                glProcessor.setDigitalZoom(targets.digitalZoomRatio);
            }
            pendingZoomUpdate = true;
            if (afterClose == AfterClose.NONE) {
                afterClose = AfterClose.APPLY_REQUEST;
            }
            return;
        }
        if (glProcessor != null) {
            glProcessor.setDigitalZoom(targets.digitalZoomRatio);
        }
        if (Math.abs(targets.hardwareZoomRatio - lastAppliedHardwareZoomRatio) < 0.001f) {
            pendingZoomUpdate = false;
            return;
        }
        long nowNs = SystemClock.elapsedRealtimeNanos();
        long sinceLastNs = nowNs - lastZoomRepeatRequestNs;
        if (lastZoomRepeatRequestNs != 0L && sinceLastNs < ZOOM_REPEAT_INTERVAL_NS && handler != null) {
            long delayMs = Math.max(1L, (ZOOM_REPEAT_INTERVAL_NS - sinceLastNs) / 1_000_000L);
            handler.postDelayed(deferredZoomRepeatRunnable, delayMs);
            return;
        }
        pendingZoomUpdate = false;
        if (!tapFocusPermanentLock && !hasActiveManualExposure()) {
            resetTapFocusState();
        }
        applyRepeatingRequest();
    }

    private final TextureView.SurfaceTextureListener previewListener =
            new TextureView.SurfaceTextureListener() {
                @Override
                public void onSurfaceTextureAvailable(
                        @NonNull SurfaceTexture surfaceTexture,
                        int width,
                        int height
                ) {
                    diagnostics.log("preview surface available: view=" + width + "x" + height);
                    maybeOpenCamera();
                }

                @Override
                public void onSurfaceTextureSizeChanged(
                        @NonNull SurfaceTexture surfaceTexture,
                        int width,
                        int height
                ) {
                    diagnostics.log("preview surface size changed: view=" + width + "x" + height);
                    updatePreviewTransform();
                }

                @Override
                public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surfaceTexture) {
                    diagnostics.log("preview surface destroyed: active=" + active);
                    if (active) {
                        reportError(new IllegalStateException("Preview SurfaceTexture was destroyed"));
                    }
                    return true;
                }

                @Override
                public void onSurfaceTextureUpdated(@NonNull SurfaceTexture surfaceTexture) {
                    if (awaitingSwitchPreviewFrame) {
                        awaitingSwitchPreviewFrame = false;
                        diagnostics.log("camera switch first preview frame: path="
                                + (dualActiveMode ? "DUAL_ACTIVE" : "SEQUENTIAL")
                                + ", totalElapsedMs=" + elapsedMs(cameraSwitchStartedNs));
                        callback.onCameraSwitchFirstFrame();
                    }
                    long now = SystemClock.elapsedRealtimeNanos();
                    long timestampNs = surfaceTexture.getTimestamp();
                    if (previewFpsStartedNs == 0L) {
                        previewFpsStartedNs = now;
                        diagnostics.log("preview frame delivery started: thread="
                                + Thread.currentThread().getName()
                                + ", view=" + previewView.getWidth() + "x" + previewView.getHeight()
                                + ", buffer=" + glPreviewBufferSize()
                                + ", attached=" + previewView.isAttachedToWindow()
                                + ", shown=" + previewView.isShown()
                                + ", alpha=" + previewView.getAlpha()
                                + ", hardwareAccelerated=" + previewView.isHardwareAccelerated()
                                + ", displayRefreshRate=" + (previewView.getDisplay() == null
                                ? "unknown" : previewView.getDisplay().getRefreshRate()));
                    }
                    if (previewLastCallbackNs != 0L) {
                        recordPreviewInterval(now - previewLastCallbackNs);
                    }
                    previewLastCallbackNs = now;
                    if (timestampNs > previewLastTimestampNs) {
                        if (previewTimestampFirstNs == 0L) previewTimestampFirstNs = timestampNs;
                        previewTimestampLastNs = timestampNs;
                        previewTimestampFrames++;
                    } else if (previewLastTimestampNs != 0L) {
                        previewTimestampNonMonotonic++;
                    }
                    previewLastTimestampNs = timestampNs;
                    previewFrames++;
                    long elapsedNs = now - previewFpsStartedNs;
                    if (elapsedNs >= FRAME_METRICS_PERIOD_NS) {
                        logPreviewFrameMetrics(now, elapsedNs);
                    }
                }
            };

    private void maybeOpenCamera() {
        Handler handler = cameraHandler;
        if (!active || handler == null || !previewView.isAvailable()) return;
        handler.post(this::openCameraIfReady);
    }

    @SuppressLint("MissingPermission")
    private void openCameraIfReady() {
        if (!active || isOpening() || cameraDevice != null) return;
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            reportError(new SecurityException("Camera permission is not granted"));
            return;
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            reportError(new SecurityException("Audio recording permission is not granted"));
            return;
        }
        try {
            switchSelectionStartedNs = SystemClock.elapsedRealtimeNanos();
            selectCameraAndSizes(requestedFacing);
            long selectionElapsedMs = elapsedMs(switchSelectionStartedNs);
            if (cameraDevice == null && recorder == null) {
                prepareDualActiveSupport();
            }
            SurfaceTexture previewTexture = previewView.getSurfaceTexture();
            if (previewTexture == null) return;
            configurePreviewBuffer(previewTexture);
            if (previewSurface == null) previewSurface = new Surface(previewTexture);
            if (recorder == null) {
                createRecordingPipelineWithFallback();
            } else if (glProcessor != null) {
                glProcessor.updateInputConfiguration(
                        recordingSize,
                        sourceCropSize,
                        isCameraTimestampRealtime()
                );
                if (!dualActiveMode && activeInputSecondary) {
                    activeInputSecondary = false;
                    glProcessor.setSecondaryInputActive(false);
                }
                recordingSurface = glProcessor.getCameraSurface();
                secondaryRecordingSurface = dualActiveMode
                        ? glProcessor.getSecondaryCameraSurface()
                        : null;
            }
            openStandbyCameraIfNeeded();
            cameraOpenRequestedNs = SystemClock.elapsedRealtimeNanos();
            String openTargetId = deviceId != null ? deviceId : cameraId;
            diagnostics.log("camera open requested: id=" + cameraId
                    + (activePhysicalCameraId != null ? ", physical=" + activePhysicalCameraId + ", parent=" + openTargetId : "")
                    + ", recording=" + recordingSize
                    + ", crop=" + sourceCropSize
                    + ", selectionElapsedMs=" + selectionElapsedMs
                    + ", dualActive=" + dualActiveMode);
            openCameraTracked(openTargetId, false);
        } catch (Exception e) {
            if (requestedBackMacro && activeFacing == RoundVideoSession.CameraFacing.BACK) {
                fallbackFromBrokenMacroLens("open request failed", e);
            } else if (requestedBackUltraWide && activeFacing == RoundVideoSession.CameraFacing.BACK) {
                fallbackFromBrokenUltraWideLens("open request failed", e);
            } else {
                reportError(e);
            }
        }
    }

    private boolean isOpening() {
        return mainOpenRequest != null;
    }

    private boolean isStandbyOpening() {
        return warmOpenRequest != null;
    }

    /**
     * The preview is always rendered by the GL processor from the single camera stream, so the
     * camera has one output in every mode and the preview shows exactly the recorded crop.
     */
    private void configurePreviewBuffer(@NonNull SurfaceTexture previewTexture) {
        int glPreviewSize = glPreviewBufferSize();
        previewTexture.setDefaultBufferSize(glPreviewSize, glPreviewSize);
    }

    /** Side of the square buffer the GL processor renders the preview into. */
    private int glPreviewBufferSize() {
        return Math.max(
                1,
                Math.min(
                        PREVIEW_SHORT_SIDE,
                        Math.min(previewView.getWidth(), previewView.getHeight())
                )
        );
    }

    private void createRecordingPipeline() throws IOException {
        // Later segments keep the first segment's encoder configuration: a different frame rate
        // can change the SPS, which cannot be appended to the same MP4 track.
        recorder = new RoundVideoCodecRecorder(
                writer,
                timelineOffsetUs,
                outputSize,
                videoBitrate,
                encoderFrameRate > 0 ? encoderFrameRate : activeFrameRate.getValue(),
                diagnostics,
                callback::onError,
                callback::onSegmentInterrupted
        );
        Surface encoderSurface = recorder.prepare();
        glProcessor = new RoundVideoGlProcessor(
                recordingSize,
                encoderSurface,
                previewSurface,
                dualActiveMode,
                outputSize,
                sourceCropSize,
                isCameraTimestampRealtime(),
                compositionEnabled,
                diagnostics,
                0,
                recorder,
                callback::onError
        );
        glProcessor.setFirstFrameListener(() -> {
            firstFrameReceived = true;
            Handler handler = cameraHandler;
            if (handler != null) handler.post(this::startRecordingAfterFirstFrame);
        });
        appliedDisplayRotation = displayRotationDegrees();
        glProcessor.setDisplayRotation(appliedDisplayRotation);
        glProcessor.setDigitalZoomImmediate(computeCurrentDigitalZoomRatio());
        recordingSurface = glProcessor.start();
        if (dualActiveMode) {
            CameraSelection secondarySelection = selectionForFacing(
                    selectedFacing == RoundVideoSession.CameraFacing.FRONT
                            ? RoundVideoSession.CameraFacing.BACK
                            : RoundVideoSession.CameraFacing.FRONT
            );
            if (secondarySelection == null) {
                throw new IllegalStateException("Secondary camera selection is unavailable");
            }
            glProcessor.configureSecondaryInput(
                    secondarySelection.recordingSize,
                    secondarySelection.sourceCropSize,
                    isCameraTimestampRealtime(secondarySelection.characteristics)
            );
            secondaryRecordingSurface = glProcessor.getSecondaryCameraSurface();
        } else {
            secondaryRecordingSurface = null;
        }
    }

    private void createRecordingPipelineWithFallback() throws IOException {
        try {
            createRecordingPipeline();
        } catch (IOException | RuntimeException e) {
            if (!dualActiveMode) throw e;
            diagnostics.log("camera dual-active fallback: reason=GL pipeline initialization failed"
                    + ", error=" + e);
            if (glProcessor != null) {
                glProcessor.stop();
                glProcessor = null;
            }
            if (recorder != null) {
                recorder.stop();
                recorder = null;
            }
            recordingSurface = null;
            secondaryRecordingSurface = null;
            dualActiveMode = false;
            dualPairSupported = false;
            dualDisabled = true;
            createRecordingPipeline();
        }
    }

    private void switchCameraIfNeeded(@NonNull RoundVideoSession.CameraFacing facing) {
        if (!active || switchingCamera || facing == activeFacing) return;
        switchingCamera = true;
        switchingBackLens = false;
        notifySwitchCompletion = true;
        torchEnabled = false;
        torchVerificationPending = false;
        zoomProgress = 0f;
        requestedZoomRatio = 1f;
        lastAppliedHardwareZoomRatio = 1f;
        requestedBackUltraWide = false;
        activeBackUltraWide = false;
        requestedBackMacro = false;
        activeBackMacro = false;
        activeBackMacroDedicated = false;
        resetExposureState(true);
        resetTapFocusState();
        callback.onCameraSwitchStarted(facing);
        cameraSwitchStartedNs = SystemClock.elapsedRealtimeNanos();
        diagnostics.log("camera device switch started: from=" + activeFacing + ", to=" + facing);
        if (switchDualActiveCamera(facing)) {
            return;
        }
        if (dualActiveMode) {
            pendingWarmSwitchFacing = facing;
            diagnostics.log("camera switch path: waiting for DUAL_ACTIVE standby session");
            return;
        }
        if (glProcessor != null) glProcessor.beginCameraSwitch(activeFacing, facing);
        continueSequentialSwitch();
    }

    private void switchBackLensIfNeeded(boolean targetUltraWide, boolean targetMacro) {
        if (!active || switchingCamera || switchingBackLens
                || activeFacing != RoundVideoSession.CameraFacing.BACK) {
            return;
        }
        boolean wantUltraWide = targetUltraWide && !targetMacro;
        boolean wantMacro = targetMacro;
        if (wantUltraWide && !hasDiscreteUltraWideBack()) {
            return;
        }
        if (wantMacro && (!backMacroSupported || backMacroSelection == null)) {
            return;
        }
        if (wantUltraWide == activeBackUltraWide && wantMacro == activeBackMacro) {
            return;
        }
        CameraSelection targetSelection = wantMacro
                ? backMacroSelection
                : (wantUltraWide ? backUltraWideSelection : backSelection);
        if (targetSelection == null) {
            return;
        }
        boolean sameStreamConfig = cameraDevice != null
                && cameraId != null
                && targetSelection.id.equals(cameraId)
                && targetSelection.deviceId.equals(cameraDevice.getId())
                && ((targetSelection.physicalCameraId == null && activePhysicalCameraId == null)
                || (targetSelection.physicalCameraId != null && targetSelection.physicalCameraId.equals(activePhysicalCameraId)));

        requestedBackUltraWide = wantUltraWide;
        requestedBackMacro = wantMacro;
        if (sameStreamConfig) {
            applySelection(targetSelection);
            activeBackMacro = wantMacro;
            activeBackMacroDedicated = wantMacro && targetSelection.macroDedicated;
            resetExposureState(true);
            resetTapFocusState();
            if (glProcessor != null) {
                glProcessor.setDigitalZoomImmediate(computeCurrentDigitalZoomRatio());
            }
            applyRepeatingRequest();
            diagnostics.log("back lens switch path: IN_PLACE, id=" + cameraId
                    + ", macro=" + activeBackMacro
                    + ", macroDedicated=" + activeBackMacroDedicated
                    + ", ultraWide=" + activeBackUltraWide);
            callback.onConfigured(buildCameraInfo(), false);
            return;
        }

        switchingCamera = true;
        switchingBackLens = true;
        notifySwitchCompletion = false;
        lastAppliedHardwareZoomRatio = 1f;
        resetExposureState(true);
        resetTapFocusState();
        cameraSwitchStartedNs = SystemClock.elapsedRealtimeNanos();
        diagnostics.log("back lens switch started: toUltraWide=" + wantUltraWide
                + ", toMacro=" + wantMacro
                + ", targetId=" + targetSelection.id
                + ", physical=" + targetSelection.physicalCameraId
                + ", dedicatedMacro=" + targetSelection.macroDedicated
                + ", zoom=" + requestedZoomRatio);
        if (dualActiveMode) {
            disableDualActive("back lens switch", null, AfterClose.CONTINUE_SWITCH);
            return;
        }
        beginBackLensSwitchGlTransition();
        continueBackLensSwitch();
    }

    private void beginBackLensSwitchGlTransition() {
        if (glProcessor == null) {
            return;
        }
        float fromOptical = activeBackUltraWide
                ? ultraWideNominalRatio
                : (activeBackMacro && activeBackMacroDedicated ? macroNominalRatio : 1f);
        CameraSelection targetSel = requestedBackMacro
                ? backMacroSelection
                : (requestedBackUltraWide ? backUltraWideSelection : backSelection);
        float toOptical = requestedBackUltraWide
                ? (backUltraWideSelection != null ? backUltraWideSelection.ultraWideNominalRatio : ultraWideNominalRatio)
                : (requestedBackMacro && targetSel != null && targetSel.macroDedicated ? targetSel.macroNominalRatio : 1f);
        float targetHwMax = targetSel != null ? targetSel.hardwareMaximumZoomRatio : hardwareMaximumZoomRatio;
        boolean dualBlocking = isHardwareZoomBlockedByDual();
        boolean allowHw = zoomMode != RoundVideoSession.ZoomMode.GL_ONLY
                && !(targetSel != null && brokenHardwareZoomIds.contains(targetSel.id))
                && !dualBlocking;
        boolean allowLogicalUw = !(targetSel != null && brokenLogicalUltraWideIds.contains(targetSel.id))
                && !dualBlocking;
        float targetDigital = RoundVideoZoomMath.computeZoomTargets(
                requestedZoomRatio,
                requestedBackMacro ? 1f : toOptical,
                minimumZoomRatio,
                targetHwMax,
                allowHw,
                allowLogicalUw
        ).digitalZoomRatio;
        glProcessor.beginCameraSwitch(
                RoundVideoSession.CameraFacing.BACK,
                RoundVideoSession.CameraFacing.BACK,
                targetDigital,
                fromOptical,
                toOptical,
                true
        );
    }

    private void continueBackLensSwitch() {
        CameraSelection targetSelection = requestedBackMacro
                ? backMacroSelection
                : (requestedBackUltraWide ? backUltraWideSelection : backSelection);
        if (targetSelection != null
                && cameraDevice != null
                && cameraDevice.getId().equals(targetSelection.deviceId)) {
            closeCaptureSession();
            applySelection(targetSelection);
            if (glProcessor != null) {
                glProcessor.updateInputConfiguration(
                        recordingSize,
                        sourceCropSize,
                        isCameraTimestampRealtime()
                );
                glProcessor.setDigitalZoomImmediate(computeCurrentDigitalZoomRatio());
                recordingSurface = glProcessor.getCameraSurface();
            }
            diagnostics.log("back lens switch path: SESSION_RECONFIGURE, id=" + cameraId
                    + ", physical=" + activePhysicalCameraId
                    + ", macro=" + activeBackMacro
                    + ", ultraWide=" + activeBackUltraWide);
            createCaptureSession();
            return;
        }
        continueSequentialSwitch();
    }

    private boolean switchDualActiveCamera(
            @NonNull RoundVideoSession.CameraFacing facing
    ) {
        if (!dualActiveMode
                || !activeDualSessionConfigured
                || !warmDualSessionConfigured
                || cameraDevice == null
                || warmCameraDevice == null
                || captureSession == null
                || warmCaptureSession == null
                || warmCameraSelection == null
                || warmCameraSelection.facing != facing
                || glProcessor == null) {
            return false;
        }

        CameraDevice previousDevice = cameraDevice;
        cameraDevice = warmCameraDevice;
        warmCameraDevice = previousDevice;

        CameraCaptureSession previousSession = captureSession;
        captureSession = warmCaptureSession;
        warmCaptureSession = previousSession;

        CaptureRequest.Builder previousBuilder = repeatingBuilder;
        repeatingBuilder = warmRepeatingBuilder;
        warmRepeatingBuilder = previousBuilder;

        Surface previousSurface = recordingSurface;
        recordingSurface = secondaryRecordingSurface;
        secondaryRecordingSurface = previousSurface;

        CameraSelection previousSelection = selectionForFacing(activeFacing);
        CameraSelection targetSelection = warmCameraSelection;
        warmCameraSelection = previousSelection;
        applySelection(targetSelection);
        resetTapFocusState();
        activeFacing = facing;
        try {
            repeatingBuilder = createRepeatingRequestBuilder(
                    cameraDevice,
                    recordingSurface,
                    targetSelection,
                    true,
                    false
            );
            captureSession.setRepeatingRequest(
                    repeatingBuilder.build(),
                    captureCallback,
                    cameraHandler
            );
            if (warmCameraSelection != null) {
                warmRepeatingBuilder = createRepeatingRequestBuilder(
                        warmCameraDevice,
                        secondaryRecordingSurface,
                        warmCameraSelection,
                        false,
                        false
                );
                warmCaptureSession.setRepeatingRequest(
                        warmRepeatingBuilder.build(),
                        captureCallback,
                        cameraHandler
                );
            }
        } catch (CameraAccessException | IllegalArgumentException | IllegalStateException e) {
            fallbackFromDualMode("role switch request failed", e, false);
            return true;
        }
        activeInputSecondary = !activeInputSecondary;
        long switchStartedNs = cameraSwitchStartedNs;
        RoundVideoSession.CameraFacing switchedFacing = facing;
        glProcessor.setDigitalZoomImmediate(1f);
        glProcessor.setSecondaryInputActive(activeInputSecondary, () -> previewView.post(() -> {
            if (!active || activeFacing != switchedFacing) return;
            diagnostics.log("camera switch first preview frame: path=DUAL_ACTIVE"
                    + ", totalElapsedMs=" + elapsedMs(switchStartedNs));
            callback.onCameraSwitchFirstFrame();
        }));

        activeDualSessionConfigured = true;
        warmDualSessionConfigured = true;
        notifySwitchCompletion = false;
        switchingCamera = false;
        awaitingSwitchPreviewFrame = false;
        resetCaptureFpsMeasurement();

        diagnostics.log("camera switch path: DUAL_ACTIVE, activeId=" + cameraDevice.getId()
                + ", standbyId=" + warmCameraDevice.getId()
                + ", input=" + (activeInputSecondary ? 1 : 0)
                + ", elapsedMs=" + elapsedMs(cameraSwitchStartedNs));
        previewView.post(RoundVideoCameraController.this::updatePreviewTransform);
        callback.onConfigured(buildCameraInfo(), true);
        return true;
    }

    private void completePendingDualSwitchIfReady() {
        RoundVideoSession.CameraFacing pending = pendingWarmSwitchFacing;
        if (pending == null
                || !dualActiveMode
                || !activeDualSessionConfigured
                || !warmDualSessionConfigured) {
            return;
        }
        pendingWarmSwitchFacing = null;
        if (!switchDualActiveCamera(pending)) {
            switchingCamera = false;
            switchCameraIfNeeded(pending);
        }
    }

    private void continueSequentialSwitch() {
        pendingWarmSwitchFacing = null;
        diagnostics.log("camera switch path: sequential"
                + (dualPairSupported
                ? ", reason=standby session not ready"
                : ", reason=concurrent pair unavailable"));
        closeCaptureSession();
        if (cameraDevice != null) {
            CameraDevice device = cameraDevice;
            cameraDevice = null;
            cameraCloseRequestedNs = SystemClock.elapsedRealtimeNanos();
            closeDevice(device, AfterClose.REOPEN);
        } else if (!isOpening()) {
            switchingCamera = false;
            openCameraIfReady();
        }
        // Otherwise an open for the previous facing is in flight: its result arrives while
        // switchingCamera is set, is closed, and the target is opened after that.
    }

    /**
     * Issues the only close() the controller ever calls on a device it owns. The device stays
     * in {@link #closingDevices} until onClosed, so its late callbacks are ignored, and the
     * continuation runs once nothing is closing any more.
     */
    private void closeDevice(@NonNull CameraDevice device, @NonNull AfterClose action) {
        if (!closingDevices.contains(device)) closingDevices.add(device);
        if (action != AfterClose.NONE) afterClose = action;
        device.close();
    }

    private boolean isClosing(@NonNull CameraDevice device) {
        return closingDevices.contains(device);
    }

    private void onOwnedDeviceClosed(@NonNull CameraDevice device) {
        ownedDevices.remove(device);
        closingDevices.remove(device);
        if (device == cameraDevice) cameraDevice = null;
        if (device == warmCameraDevice) warmCameraDevice = null;
        diagnostics.log("camera device closed: id=" + device.getId()
                + ", owned=" + ownedDevices.size()
                + ", closing=" + closingDevices.size()
                + ", afterClose=" + afterClose
                + ", closeElapsedMs=" + elapsedMs(cameraCloseRequestedNs));
        if (!closingDevices.isEmpty()) return;
        AfterClose action = afterClose;
        afterClose = AfterClose.NONE;
        if (!active || stopping || action == AfterClose.NONE) return;
        switch (action) {
            case REOPEN:
                switchingCamera = false;
                openCameraIfReady();
                break;
            case RETRY_SESSION:
                if (cameraDevice != null && captureSession == null) {
                    diagnostics.log("retrying capture session after standby camera closed");
                    createCaptureSession();
                }
                break;
            case CONTINUE_SWITCH:
                diagnostics.log("continuing pending switch after DUAL_ACTIVE fallback");
                if (switchingBackLens) {
                    beginBackLensSwitchGlTransition();
                    continueBackLensSwitch();
                } else {
                    continueSequentialSwitch();
                }
                break;
            case APPLY_REQUEST:
                if (cameraDevice != null && captureSession == null && !isOpening()) {
                    createCaptureSession();
                } else {
                    applyZoomRequest();
                }
                break;
            default:
                break;
        }
    }

    /** Closes every owned device and opens the requested camera again once all are gone. */
    private void closeAllAndReopen(@NonNull String reason, @Nullable Exception error) {
        dualDisabled = true;
        dualPairSupported = false;
        dualActiveMode = false;
        pendingWarmSwitchFacing = null;
        closeCaptureSession();
        closeWarmCaptureSession();
        cameraDevice = null;
        warmCameraDevice = null;
        warmCameraSelection = null;
        // Opens still in flight are superseded: their devices are closed when they arrive.
        mainOpenRequest = null;
        warmOpenRequest = null;
        diagnostics.log("camera recovery: reason=" + reason
                + ", target=" + requestedFacing
                + ", devices=" + ownedDevices.size()
                + ", switchElapsedMs=" + elapsedMs(cameraSwitchStartedNs)
                + (error == null ? "" : ", error=" + error));
        if (ownedDevices.isEmpty()) {
            switchingCamera = false;
            if (active && !stopping) openCameraIfReady();
            return;
        }
        cameraCloseRequestedNs = SystemClock.elapsedRealtimeNanos();
        for (CameraDevice device : new ArrayList<>(ownedDevices)) {
            closeDevice(device, AfterClose.REOPEN);
        }
    }

    private final CameraDevice.StateCallback deviceCallback = new CameraDevice.StateCallback() {
        @Override
        public void onOpened(@NonNull CameraDevice device) {
            diagnostics.log("camera opened: id=" + device.getId()
                    + ", elapsedMs=" + elapsedMs(cameraOpenRequestedNs)
                    + (notifySwitchCompletion ? ", switchElapsedMs="
                    + elapsedMs(cameraSwitchStartedNs) : ""));
            if (!active || switchingCamera) {
                closeDevice(device, switchingCamera ? AfterClose.REOPEN : AfterClose.NONE);
                return;
            }
            cameraDevice = device;
            if (dualActiveMode) {
                if (isStandbyOpening() || warmCameraDevice == null) {
                    diagnostics.log("active camera opened; waiting for dual peer before sessions");
                } else {
                    createDualCaptureSessions();
                }
            } else {
                createCaptureSession();
            }
        }

        @Override
        public void onDisconnected(@NonNull CameraDevice device) {
            diagnostics.log("camera disconnected: id=" + device.getId()
                    + ", closing=" + isClosing(device));
            if (isClosing(device)) {
                device.close();
                return;
            }
            if (device == warmCameraDevice) {
                handleStandbyDeviceFailure(device, "disconnected", null);
                return;
            }
            boolean unexpected = active && !stopping && !switchingCamera;
            if (cameraDevice == device) {
                closeCaptureSession();
                cameraDevice = null;
            }
            closeDevice(device, AfterClose.NONE);
            if (unexpected) {
                reportCameraLoss(new IllegalStateException("Camera device disconnected"));
            }
        }

        @Override
        public void onError(@NonNull CameraDevice device, int error) {
            diagnostics.log("camera error: id=" + device.getId()
                    + ", error=" + cameraErrorName(error) + " (" + error + ")"
                    + ", closing=" + isClosing(device));
            if (isClosing(device)) {
                device.close();
                return;
            }
            if (device == warmCameraDevice) {
                handleStandbyDeviceFailure(
                        device,
                        "error=" + cameraErrorName(error) + " (" + error + ")",
                        null
                );
                return;
            }
            if (cameraDevice == device) {
                closeCaptureSession();
                cameraDevice = null;
            }
            closeDevice(device, AfterClose.NONE);
            if ((switchingBackLens || activeBackMacro) && requestedBackMacro) {
                fallbackFromBrokenMacroLens("device error " + cameraErrorName(error), null);
                return;
            }
            if ((switchingBackLens || activeBackUltraWide) && requestedBackUltraWide) {
                fallbackFromBrokenUltraWideLens("device error " + cameraErrorName(error), null);
                return;
            }
            reportCameraLoss(new IllegalStateException("Camera device error: "
                    + cameraErrorName(error) + " (" + error + ")"));
        }

        @Override
        public void onClosed(@NonNull CameraDevice device) {
            onOwnedDeviceClosed(device);
        }
    };

    /** Callback of the standby camera opened for dual-active; roles may swap after a switch. */
    private final CameraDevice.StateCallback warmDeviceCallback =
            new CameraDevice.StateCallback() {
                @Override
                public void onOpened(@NonNull CameraDevice device) {
                    if (!active || stopping || !dualActiveMode
                            || warmCameraSelection == null
                            || !device.getId().equals(warmCameraSelection.deviceId)) {
                        diagnostics.log("stale warm camera open ignored: id=" + device.getId());
                        closeDevice(device, AfterClose.NONE);
                        return;
                    }
                    warmCameraDevice = device;
                    diagnostics.log("warm camera opened: id=" + device.getId()
                            + ", facing=" + warmCameraSelection.facing
                            + ", elapsedMs=" + elapsedMs(warmCameraOpenRequestedNs));
                    if (cameraDevice != null && captureSession == null && !switchingCamera) {
                        diagnostics.log("both camera devices opened; configuring dual sessions");
                        createDualCaptureSessions();
                    }
                }

                @Override
                public void onDisconnected(@NonNull CameraDevice device) {
                    diagnostics.log("warm camera disconnected: id=" + device.getId()
                            + ", closing=" + isClosing(device));
                    if (isClosing(device)) {
                        device.close();
                        return;
                    }
                    handleStandbyDeviceFailure(device, "disconnected", null);
                }

                @Override
                public void onError(@NonNull CameraDevice device, int error) {
                    diagnostics.log("warm camera error: id=" + device.getId()
                            + ", error=" + cameraErrorName(error) + " (" + error + ")"
                            + ", closing=" + isClosing(device));
                    if (isClosing(device)) {
                        device.close();
                        return;
                    }
                    handleStandbyDeviceFailure(
                            device,
                            "error=" + cameraErrorName(error) + " (" + error + ")",
                            new IllegalStateException("Warm camera device error: "
                                    + cameraErrorName(error) + " (" + error + ")")
                    );
                }

                @Override
                public void onClosed(@NonNull CameraDevice device) {
                    onOwnedDeviceClosed(device);
                }
            };

    private void openStandbyCameraIfNeeded() {
        if (!dualActiveMode || dualDisabled
                || isStandbyOpening() || warmCameraDevice != null) {
            return;
        }
        CameraSelection selection = selectionForFacing(
                selectedFacing == RoundVideoSession.CameraFacing.FRONT
                        ? RoundVideoSession.CameraFacing.BACK
                        : RoundVideoSession.CameraFacing.FRONT
        );
        if (selection == null) return;
        try {
            warmCameraSelection = selection;
            warmCameraOpenRequestedNs = SystemClock.elapsedRealtimeNanos();
            diagnostics.log("warm camera open requested: id=" + selection.deviceId
                    + ", facing=" + selection.facing);
            openCameraTracked(selection.deviceId, true);
        } catch (Exception e) {
            disableDualActive("standby open request failed", e);
        }
    }

    /**
     * A device opened as the standby failed. If it has become the active device through a
     * dual role switch the active segment is lost; otherwise dual-active ends and the session
     * continues on the active device alone.
     */
    private void handleStandbyDeviceFailure(
            @NonNull CameraDevice device,
            @NonNull String reason,
            @Nullable Exception error
    ) {
        if (device == cameraDevice) {
            closeCaptureSession();
            cameraDevice = null;
            closeDevice(device, AfterClose.NONE);
            reportCameraLoss(error != null
                    ? error
                    : new IllegalStateException("Active camera " + reason));
            return;
        }
        if (device == warmCameraDevice) warmCameraDevice = null;
        if (!dualActiveMode) {
            closeDevice(device, AfterClose.NONE);
            return;
        }
        diagnostics.log("camera dual-active fallback: reason=standby device " + reason
                + (error == null ? "" : ", error=" + error));
        dualActiveMode = false;
        dualPairSupported = false;
        dualDisabled = true;
        warmCameraSelection = null;
        closeWarmCaptureSession();
        boolean retrySession = active
                && cameraDevice != null
                && captureSession == null
                && !switchingCamera;
        boolean continueSwitch = switchingCamera && pendingWarmSwitchFacing != null;
        closeDevice(
                device,
                retrySession
                        ? AfterClose.RETRY_SESSION
                        : continueSwitch ? AfterClose.CONTINUE_SWITCH : AfterClose.NONE
        );
    }

    private void disableDualActive(@NonNull String reason, @Nullable Exception error) {
        disableDualActive(reason, error, AfterClose.NONE);
    }

    private void onStaleWarmOpenSettled() {
        if (!active || stopping) return;
        if (afterClose == AfterClose.APPLY_REQUEST
                && warmOpenRequest == null
                && closingDevices.isEmpty()) {
            afterClose = AfterClose.NONE;
            if (cameraDevice != null && captureSession == null && !isOpening()) {
                createCaptureSession();
            } else {
                applyZoomRequest();
            }
        }
    }

    private void disableDualActive(
            @NonNull String reason,
            @Nullable Exception error,
            @NonNull AfterClose afterStandbyClose
    ) {
        dualDisabled = true;
        dualPairSupported = false;
        dualActiveMode = false;
        diagnostics.log("camera dual-active disabled: reason=" + reason
                + (error == null ? "" : ", error=" + error));
        closeWarmCaptureSession();
        CameraDevice warm = warmCameraDevice;
        warmCameraDevice = null;
        warmCameraSelection = null;
        OpenRequest pendingWarm = warmOpenRequest;
        if (pendingWarm != null) {
            pendingWarm.cancel();
        }
        if (warm != null && warm != cameraDevice) {
            closeDevice(warm, afterStandbyClose);
        } else if (pendingWarm != null) {
            if (afterStandbyClose != AfterClose.NONE) {
                afterClose = afterStandbyClose;
            }
        } else if (afterStandbyClose == AfterClose.CONTINUE_SWITCH) {
            if (switchingBackLens) {
                beginBackLensSwitchGlTransition();
                continueBackLensSwitch();
            } else {
                continueSequentialSwitch();
            }
        } else if (afterStandbyClose == AfterClose.APPLY_REQUEST) {
            if (cameraDevice != null && captureSession == null && !isOpening()) {
                createCaptureSession();
            } else {
                applyZoomRequest();
            }
        }
    }

    private void createDualCaptureSessions() {
        CameraDevice activeDevice = cameraDevice;
        CameraDevice standbyDevice = warmCameraDevice;
        if (!dualActiveMode
                || activeDevice == null
                || standbyDevice == null
                || recordingSurface == null
                || secondaryRecordingSurface == null
                || captureSession != null
                || warmCaptureSession != null) {
            return;
        }
        activeDualSessionConfigured = false;
        warmDualSessionConfigured = false;
        try {
            captureSessionRequestedNs = SystemClock.elapsedRealtimeNanos();
            diagnostics.log("dual capture sessions requested: activeId="
                    + activeDevice.getId() + ", standbyId=" + standbyDevice.getId()
                    + ", input=" + recordingSize + ", fpsRange=" + activeFpsRange);
            activeDevice.createCaptureSession(
                    Arrays.asList(recordingSurface),
                    sessionCallback,
                    cameraHandler
            );
            standbyDevice.createCaptureSession(
                    Arrays.asList(secondaryRecordingSurface),
                    warmSessionCallback,
                    cameraHandler
            );
        } catch (CameraAccessException | IllegalArgumentException e) {
            fallbackFromDualMode("session request failed", e, false);
        }
    }

    private final CameraCaptureSession.StateCallback warmSessionCallback =
            new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(@NonNull CameraCaptureSession session) {
                    if (!active || !dualActiveMode || warmCameraDevice == null
                            || session.getDevice() != warmCameraDevice
                            || secondaryRecordingSurface == null
                            || warmCameraSelection == null) {
                        diagnostics.log("stale standby capture session ignored: id="
                                + session.getDevice().getId());
                        session.close();
                        return;
                    }
                    try {
                        warmCaptureSession = session;
                        warmRepeatingBuilder = createRepeatingRequestBuilder(
                                warmCameraDevice,
                                secondaryRecordingSurface,
                                warmCameraSelection,
                                false,
                                true
                        );
                        session.setRepeatingRequest(
                                warmRepeatingBuilder.build(),
                                captureCallback,
                                cameraHandler
                        );
                        warmDualSessionConfigured = true;
                        diagnostics.log("standby capture session configured: id="
                                + session.getDevice().getId()
                                + ", elapsedMs=" + elapsedMs(captureSessionRequestedNs));
                        completePendingDualSwitchIfReady();
                    } catch (Exception e) {
                        fallbackFromDualMode("standby request submission failed", e, true);
                    }
                }

                @Override
                public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                    session.close();
                    if (!dualActiveMode || warmCameraDevice == null
                            || session.getDevice() != warmCameraDevice) {
                        return;
                    }
                    fallbackFromDualMode("standby session configuration failed", null, true);
                }

                @Override
                public void onClosed(@NonNull CameraCaptureSession session) {
                    if (warmCaptureSession == session) {
                        warmCaptureSession = null;
                        warmRepeatingBuilder = null;
                        warmDualSessionConfigured = false;
                    }
                }
            };

    private void fallbackFromDualMode(
            @NonNull String reason,
            @Nullable Exception error,
            boolean keepActiveSession
    ) {
        if (!dualActiveMode) return;
        diagnostics.log("camera dual-active fallback: reason=" + reason
                + ", keepActive=" + keepActiveSession
                + (error == null ? "" : ", error=" + error));
        dualActiveMode = false;
        dualPairSupported = false;
        dualDisabled = true;
        activeDualSessionConfigured = false;
        warmDualSessionConfigured = false;
        if (!keepActiveSession || captureSession == null) {
            closeAllAndReopen("DUAL_ACTIVE " + reason, error);
            return;
        }
        closeWarmCaptureSession();
        CameraDevice standby = warmCameraDevice;
        warmCameraDevice = null;
        warmCameraSelection = null;
        boolean continueSwitch = switchingCamera && pendingWarmSwitchFacing != null;
        if (standby != null) {
            closeDevice(
                    standby,
                    continueSwitch ? AfterClose.CONTINUE_SWITCH : AfterClose.NONE
            );
        } else if (continueSwitch) {
            continueSequentialSwitch();
        }
    }

    private void createCaptureSession() {
        CameraDevice device = cameraDevice;
        if (device == null || previewSurface == null || recordingSurface == null) return;
        try {
            captureSessionRequestedNs = SystemClock.elapsedRealtimeNanos();
            diagnostics.log("capture session requested: recording=" + recordingSize
                    + ", fpsRange=" + activeFpsRange
                    + (activePhysicalCameraId != null ? ", physical=" + activePhysicalCameraId : ""));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && activePhysicalCameraId != null) {
                OutputConfiguration outputConfig = new OutputConfiguration(recordingSurface);
                outputConfig.setPhysicalCameraId(activePhysicalCameraId);
                SessionConfiguration sessionConfig = new SessionConfiguration(
                        SessionConfiguration.SESSION_REGULAR,
                        Collections.singletonList(outputConfig),
                        command -> {
                            Handler handler = cameraHandler;
                            if (handler != null) handler.post(command);
                        },
                        sessionCallback
                );
                device.createCaptureSession(sessionConfig);
            } else {
                device.createCaptureSession(
                        Arrays.asList(recordingSurface),
                        sessionCallback,
                        cameraHandler
                );
            }
        } catch (CameraAccessException | IllegalArgumentException e) {
            if ((switchingBackLens || activeBackMacro) && requestedBackMacro) {
                fallbackFromBrokenMacroLens("macro session creation rejected", e);
            } else if ((switchingBackLens || activeBackUltraWide) && requestedBackUltraWide) {
                fallbackFromBrokenUltraWideLens("ultrawide session creation rejected", e);
            } else if (activeFrameRate == RoundVideoSession.FrameRate.FPS_60) {
                fallbackTo30Fps("60 fps session creation rejected", e);
            } else {
                reportError(e);
            }
        }
    }

    private final CameraCaptureSession.StateCallback sessionCallback =
            new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(@NonNull CameraCaptureSession session) {
                    if (!active || cameraDevice == null
                            || session.getDevice() != cameraDevice) {
                        diagnostics.log("stale capture session ignored: deviceId="
                                + session.getDevice().getId());
                        session.close();
                        return;
                    }
                    captureSession = session;
                    resetTapFocusState();
                    float attemptedHwZoom = computeHardwareZoomTarget();
                    try {
                        activeFacing = selectedFacing;
                        repeatingBuilder = createRepeatingRequestBuilder(true);
                        if (glProcessor != null) {
                            glProcessor.onCameraSessionConfigured();
                            glProcessor.setDigitalZoomImmediate(computeCurrentDigitalZoomRatio());
                        }
                        boolean pendingDualSwitch = dualActiveMode
                                && pendingWarmSwitchFacing != null;
                        boolean wasSwitch = notifySwitchCompletion && !pendingDualSwitch;
                        boolean wasBackLensSwitch = switchingBackLens && !wasSwitch;
                        submitRepeatingRequest();
                        if (!firstFrameReceived) {
                            cameraHandler.removeCallbacks(firstFrameTimeoutRunnable);
                            cameraHandler.postDelayed(
                                    firstFrameTimeoutRunnable,
                                    FIRST_FRAME_TIMEOUT_MS
                            );
                        } else {
                            // A first frame that raced a recovery was dropped with its session.
                            startRecordingAfterFirstFrame();
                        }
                        if (dualActiveMode) activeDualSessionConfigured = true;
                        if (!pendingDualSwitch) notifySwitchCompletion = false;
                        if (wasSwitch || wasBackLensSwitch) {
                            switchingCamera = false;
                            switchingBackLens = false;
                        }
                        awaitingSwitchPreviewFrame = wasSwitch;
                        diagnostics.log("capture session configured: facing=" + activeFacing
                                + ", fpsRange=" + activeFpsRange
                                + ", elapsedMs=" + elapsedMs(captureSessionRequestedNs)
                                + ", segmentElapsedMs=" + elapsedMs(segmentStartedNs)
                                + (wasSwitch ? ", switchPath=SEQUENTIAL"
                                + ", switchElapsedMs=" + elapsedMs(cameraSwitchStartedNs) : "")
                                + (wasBackLensSwitch ? ", backUltraWide=" + activeBackUltraWide
                                + ", switchElapsedMs=" + elapsedMs(cameraSwitchStartedNs) : ""));
                        previewView.post(RoundVideoCameraController.this::updatePreviewTransform);
                        callback.onConfigured(buildCameraInfo(), wasSwitch);
                        if (pendingDualSwitch) {
                            completePendingDualSwitchIfReady();
                        } else if (requestedFacing != activeFacing) {
                            switchCameraIfNeeded(requestedFacing);
                        } else if (activeFacing == RoundVideoSession.CameraFacing.BACK
                                && !activeBackMacro
                                && hasDiscreteUltraWideBack()
                                && desiredBackUltraWideForZoom(requestedZoomRatio) != activeBackUltraWide) {
                            switchBackLensIfNeeded(desiredBackUltraWideForZoom(requestedZoomRatio), false);
                        } else if (pendingZoomUpdate) {
                            pendingZoomUpdate = false;
                            applyZoomRequest();
                        }
                    } catch (Exception e) {
                        if (dualActiveMode) {
                            fallbackFromDualMode("active request submission failed", e, false);
                        } else if ((e instanceof CameraAccessException || e instanceof IllegalArgumentException)
                                && Math.abs(attemptedHwZoom - 1f) > 0.01f
                                && cameraId != null) {
                            if (attemptedHwZoom < 0.98f) {
                                brokenLogicalUltraWideIds.add(cameraId);
                                diagnostics.log("initial logical ultrawide rejected; disabling: id="
                                        + cameraId + ", err=" + e);
                                handleBrokenLogicalUltraWide();
                            } else {
                                brokenHardwareZoomIds.add(cameraId);
                                lastAppliedHardwareZoomRatio = -1f;
                                diagnostics.log("initial hardware zoom rejected; falling back to GL zoom: id="
                                        + cameraId + ", err=" + e);
                                applyZoomRequest();
                            }
                        } else if ((switchingBackLens || activeBackMacro) && requestedBackMacro) {
                            fallbackFromBrokenMacroLens("macro request submission rejected", e);
                        } else if ((switchingBackLens || activeBackUltraWide) && requestedBackUltraWide) {
                            fallbackFromBrokenUltraWideLens("ultrawide request submission rejected", e);
                        } else if (activeFrameRate == RoundVideoSession.FrameRate.FPS_60) {
                            fallbackTo30Fps("60 fps request submission rejected", e);
                        } else {
                            reportError(e);
                        }
                    }
                }

                @Override
                public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                    session.close();
                    if (cameraDevice == null || session.getDevice() != cameraDevice) {
                        diagnostics.log("stale capture session configuration failure ignored: id="
                                + session.getDevice().getId());
                        return;
                    }
                    if (captureSession == session) {
                        captureSession = null;
                        repeatingBuilder = null;
                        resetTapFocusState();
                    }
                    if (!active || cameraDevice == null || stopping) {
                        diagnostics.log("stale capture session configuration failure ignored");
                        return;
                    }
                    if (dualActiveMode) {
                        fallbackFromDualMode(
                                "active session configuration failed",
                                null,
                                false
                        );
                        return;
                    }
                    if ((switchingBackLens || activeBackMacro) && requestedBackMacro) {
                        fallbackFromBrokenMacroLens("macro session configuration failed", null);
                        return;
                    }
                    if ((switchingBackLens || activeBackUltraWide) && requestedBackUltraWide) {
                        fallbackFromBrokenUltraWideLens("ultrawide session configuration failed", null);
                        return;
                    }
                    if (activeFrameRate == RoundVideoSession.FrameRate.FPS_60) {
                        fallbackTo30Fps("60 fps session configuration failed", null);
                    } else {
                        reportError(new IllegalStateException(
                                "Camera capture session configuration failed"
                        ));
                    }
                }

                @Override
                public void onClosed(@NonNull CameraCaptureSession session) {
                    if (captureSession != session) return;
                    captureSession = null;
                    repeatingBuilder = null;
                    torchVerificationPending = false;
                    resetTapFocusState();
                    diagnostics.log("capture session closed");
                }
            };

    private void startRecordingAfterFirstFrame() {
        if (!active || captureSession == null || recorder == null || recorder.isStarted()) return;
        try {
            RoundVideoCodecRecorder currentRecorder = recorder;
            commonStartRecorder = currentRecorder;
            Handler handler = cameraHandler;
            if (handler != null) {
                handler.removeCallbacks(commonStartTimeoutRunnable);
                handler.postDelayed(commonStartTimeoutRunnable, COMMON_START_TIMEOUT_MS);
            }
            currentRecorder.startRecording(
                    () -> postToCameraThread(
                            () -> startVideoAfterAudioReady(currentRecorder)
                    ),
                    () -> postToCameraThread(
                            () -> announceRecordingStarted(currentRecorder)
                    )
            );
            diagnostics.log("first camera frame received; audio startup requested: segmentElapsedMs="
                    + elapsedMs(segmentStartedNs));
        } catch (RuntimeException e) {
            cancelCommonStartWait();
            reportError(e);
        }
    }

    private void startVideoAfterAudioReady(
            @NonNull RoundVideoCodecRecorder expectedRecorder
    ) {
        if (!active || stopping || recorder != expectedRecorder
                || captureSession == null || glProcessor == null) {
            return;
        }
        try {
            glProcessor.startRecording(expectedRecorder.getTimeOriginNs());
            diagnostics.log("common A/V start armed; waiting for next camera frame: segmentElapsedMs="
                    + elapsedMs(segmentStartedNs));
        } catch (RuntimeException e) {
            cancelCommonStartWait();
            reportError(e);
        }
    }

    private void announceRecordingStarted(
            @NonNull RoundVideoCodecRecorder expectedRecorder
    ) {
        if (!active || stopping || recorder != expectedRecorder) return;
        cancelCommonStartWait();
        if (encoderFrameRate == 0) encoderFrameRate = expectedRecorder.getVideoFrameRate();
        diagnostics.log("common A/V start completed: segmentElapsedMs="
                + elapsedMs(segmentStartedNs));
        callback.onRecordingStarted();
    }

    private void postToCameraThread(@NonNull Runnable runnable) {
        Handler handler = cameraHandler;
        if (handler != null) handler.post(runnable);
    }

    private void cancelCommonStartWait() {
        Handler handler = cameraHandler;
        if (handler != null) handler.removeCallbacks(commonStartTimeoutRunnable);
        commonStartRecorder = null;
    }

    private void applyRepeatingRequest() {
        applyRepeatingRequest(false);
    }

    private void applyRepeatingRequest(boolean preserveTapFocus) {
        CameraCaptureSession session = captureSession;
        if (!active || session == null || cameraDevice == null) return;
        if (!preserveTapFocus && !tapFocusPermanentLock && !hasActiveManualExposure()) {
            resetTapFocusState();
        }
        float attemptedHwZoom = computeHardwareZoomTarget();
        try {
            repeatingBuilder = createRepeatingRequestBuilder(false);
            submitRepeatingRequest();
            lastZoomRepeatRequestNs = SystemClock.elapsedRealtimeNanos();
        } catch (IllegalStateException e) {
            if (dualActiveMode) {
                fallbackFromDualMode("active repeating request rejected", e, false);
            } else {
                recoverFromClosedCamera(session, e);
            }
        } catch (CameraAccessException | IllegalArgumentException e) {
            float effectiveAttempt = Math.abs(attemptedHwZoom - 1f) > 0.01f
                    ? attemptedHwZoom
                    : lastAppliedHardwareZoomRatio;
            if (dualActiveMode) {
                fallbackFromDualMode("active repeating request failed", e, false);
            } else if (Math.abs(effectiveAttempt - 1f) > 0.01f && cameraId != null) {
                if (effectiveAttempt < 0.98f) {
                    brokenLogicalUltraWideIds.add(cameraId);
                    diagnostics.log("logical ultrawide request rejected; disabling: id=" + cameraId + ", err=" + e);
                    handleBrokenLogicalUltraWide();
                } else {
                    brokenHardwareZoomIds.add(cameraId);
                    // Force applyZoomRequest() to rebuild the repeating request at hw=1f + GL zoom.
                    lastAppliedHardwareZoomRatio = -1f;
                    diagnostics.log("hardware zoom request rejected; falling back to GL zoom: id=" + cameraId + ", err=" + e);
                    applyZoomRequest();
                }
            } else if (activeFrameRate == RoundVideoSession.FrameRate.FPS_60) {
                fallbackTo30Fps("60 fps updated request rejected", e);
            } else {
                reportError(e);
            }
        }
    }

    private void recoverFromClosedCamera(
            @NonNull CameraCaptureSession session,
            @NonNull IllegalStateException error
    ) {
        if (!active || stopping || session != captureSession) {
            diagnostics.log("stale repeating request rejection ignored: " + error.getMessage());
            return;
        }

        diagnostics.log("repeating request rejected by closed camera; reopening device: "
                + error.getMessage());
        closeCaptureSession();
        CameraDevice device = cameraDevice;
        cameraDevice = null;
        if (device != null) {
            cameraCloseRequestedNs = SystemClock.elapsedRealtimeNanos();
            closeDevice(device, AfterClose.REOPEN);
        } else {
            openCameraIfReady();
        }
    }

    @NonNull
    private CaptureRequest.Builder createRepeatingRequestBuilder(boolean logConfiguration)
            throws CameraAccessException {
        CameraDevice device = cameraDevice;
        if (device == null || recordingSurface == null) {
            throw new IllegalStateException("Camera request surfaces are unavailable");
        }
        CameraSelection selection = captureSelection();
        return createRepeatingRequestBuilder(
                device,
                recordingSurface,
                selection,
                true,
                logConfiguration
        );
    }

    @NonNull
    private CaptureRequest.Builder createRepeatingRequestBuilder(
            @NonNull CameraDevice device,
            @NonNull Surface cameraInputSurface,
            @NonNull CameraSelection selection,
            boolean activeControls,
            boolean logConfiguration
    ) throws CameraAccessException {
        return createRepeatingRequestBuilder(
                device,
                cameraInputSurface,
                selection,
                activeControls,
                logConfiguration,
                torchVerificationPending
        );
    }

    @NonNull
    private CaptureRequest.Builder createRepeatingRequestBuilder(
            @NonNull CameraDevice device,
            @NonNull Surface cameraInputSurface,
            @NonNull CameraSelection selection,
            boolean activeControls,
            boolean logConfiguration,
            boolean trackTorchVerification
    ) throws CameraAccessException {
        CaptureRequest.Builder builder = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
        builder.addTarget(cameraInputSurface);
        builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
        builder.set(
                CaptureRequest.CONTROL_CAPTURE_INTENT,
                CaptureRequest.CONTROL_CAPTURE_INTENT_VIDEO_RECORD
        );
        if (activeControls && tapFocusActive
                && (tapFocusPermanentLock || exposureDragging)
                && isTapToFocusSupported(selection.characteristics)) {
            builder.set(
                    CaptureRequest.CONTROL_AF_MODE,
                    RoundVideoFocusMath.chooseTapAfMode(
                            selection.characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES),
                            activeBackMacro
                    )
            );
            if (tapFocusAfRegions != null) {
                builder.set(CaptureRequest.CONTROL_AF_REGIONS, tapFocusAfRegions);
            }
            if (tapFocusAeRegions != null) {
                builder.set(CaptureRequest.CONTROL_AE_REGIONS, tapFocusAeRegions);
            }
            if (isAeLockSupported(selection.characteristics)) {
                boolean lockAe = tapFocusPermanentLock && tapFocusAeLocked
                        && !exposureDragging && !exposurePendingRelock;
                builder.set(CaptureRequest.CONTROL_AE_LOCK, lockAe ? Boolean.TRUE : Boolean.FALSE);
            }
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
        } else {
            setContinuousVideoAf(builder, selection.characteristics);
            if (activeControls && tapFocusActive && tapFocusAeRegions != null) {
                builder.set(CaptureRequest.CONTROL_AE_REGIONS, tapFocusAeRegions);
            }
            if (isAeLockSupported(selection.characteristics)) {
                builder.set(CaptureRequest.CONTROL_AE_LOCK, Boolean.FALSE);
            }
        }
        if (activeControls && isExposureSupported(selection.characteristics)) {
            builder.set(
                    CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                    clampExposureIndex(exposureCompensationIndex, selection.characteristics)
            );
        }
        if (selection.fpsRange != null) {
            builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, selection.fpsRange);
            if (logConfiguration) {
                diagnostics.log("capture FPS range selected: " + selection.fpsRange
                        + ", cameraId=" + selection.id
                        + ", active=" + activeControls);
            }
        }
        if (activeControls) {
            applyZoom(builder);
            applyTorch(builder);
        } else {
            int[] aeModes = selection.characteristics.get(
                    CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES
            );
            if (contains(aeModes, CaptureRequest.CONTROL_AE_MODE_ON)) {
                builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            }
            builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF);
        }
        requestGeneration++;
        builder.setTag(requestGeneration);
        if (activeControls) {
            if (Math.abs(lastAppliedHardwareZoomRatio - 1f) >= 0.12f) {
                zoomVerifyMinGeneration = requestGeneration;
                hwZoomMismatchFrames = 0;
                uwZoomMismatchFrames = 0;
            } else {
                zoomVerifyMinGeneration = Integer.MAX_VALUE;
                hwZoomMismatchFrames = 0;
                uwZoomMismatchFrames = 0;
            }
        }
        if (trackTorchVerification && torchVerificationPending) {
            torchVerificationGeneration = requestGeneration;
        }
        return builder;
    }

    private void submitRepeatingRequest() throws CameraAccessException {
        CameraCaptureSession session = captureSession;
        CaptureRequest.Builder builder = repeatingBuilder;
        if (session == null || builder == null) return;
        CaptureRequest request = builder.build();
        session.setRepeatingRequest(request, captureCallback, cameraHandler);
    }

    private final CameraCaptureSession.CaptureCallback captureCallback =
            new CameraCaptureSession.CaptureCallback() {
                @Override
                public void onCaptureStarted(
                        @NonNull CameraCaptureSession session,
                        @NonNull CaptureRequest request,
                        long timestamp,
                        long frameNumber
                ) {
                    if (session != captureSession) return;
                    Object tag = request.getTag();
                    if (tag instanceof TapFocusTriggerTag) {
                        TapFocusTriggerTag focusTag = (TapFocusTriggerTag) tag;
                        if (tapFocusActive && focusTag.generation == tapFocusGeneration) {
                            tapFocusStartFrameNumber = frameNumber;
                        }
                    }
                }

                @Override
                public void onCaptureCompleted(
                        @NonNull CameraCaptureSession session,
                        @NonNull CaptureRequest request,
                        @NonNull TotalCaptureResult result
                ) {
                    if (session != captureSession) return;
                    verifyTorchResult(request, result);
                    verifyZoomResult(request, result);
                    checkTapFocusCompletion(result);
                    Long timestampNs = result.get(CaptureResult.SENSOR_TIMESTAMP);
                    if (timestampNs == null || timestampNs <= captureFpsLastTimestampNs) return;
                    long callbackNs = SystemClock.elapsedRealtimeNanos();
                    if (captureFpsFirstTimestampNs == 0L) {
                        captureFpsFirstTimestampNs = timestampNs;
                        captureFrames = 1L;
                    } else {
                        recordCaptureSensorInterval(timestampNs - captureFpsLastTimestampNs);
                        captureFrames++;
                    }
                    if (captureLastCallbackNs != 0L) {
                        long callbackIntervalNs = callbackNs - captureLastCallbackNs;
                        captureCallbackIntervalCount++;
                        captureCallbackIntervalTotalNs += callbackIntervalNs;
                        captureCallbackIntervalMaximumNs = Math.max(
                                captureCallbackIntervalMaximumNs,
                                callbackIntervalNs
                        );
                    }
                    captureLastCallbackNs = callbackNs;
                    captureFpsLastTimestampNs = timestampNs;
                    long durationNs = timestampNs - captureFpsFirstTimestampNs;
                    if (durationNs < 3_000_000_000L) return;
                    float measuredFps = (captureFrames - 1L) * 1_000_000_000f / durationNs;
                    int expectedFps = activeFrameRate == null
                            ? 0
                            : activeFrameRate.getValue();
                    diagnostics.log("camera capture rate: measuredFps=" + measuredFps
                            + ", requestedFps=" + requestedFrameRate.getValue()
                            + ", activeFps=" + (expectedFps == 0 ? "unknown" : expectedFps)
                            + ", targetMet=" + (expectedFps == 0
                            || measuredFps >= expectedFps * 0.85f)
                            + ", fpsRange=" + activeFpsRange
                            + ", sensorIntervalMs={avg="
                            + averageMs(captureSensorIntervalTotalNs, captureSensorIntervalCount)
                            + ", min=" + nanosToMs(captureSensorIntervalMinimumNs)
                            + ", max=" + nanosToMs(captureSensorIntervalMaximumNs)
                            + ", jitter=" + standardDeviationMs(
                            captureSensorIntervalTotalNs,
                            captureSensorIntervalSquaredTotalNs,
                            captureSensorIntervalCount)
                            + "}, sensorGaps={over50ms=" + captureSensorGapsOver50Ms
                            + ", over100ms=" + captureSensorGapsOver100Ms
                            + "}, callbackIntervalMs={avg="
                            + averageMs(captureCallbackIntervalTotalNs, captureCallbackIntervalCount)
                            + ", max=" + nanosToMs(captureCallbackIntervalMaximumNs) + "}");
                    resetCaptureFpsMeasurement();
                    captureFpsFirstTimestampNs = timestampNs;
                    captureFpsLastTimestampNs = timestampNs;
                    captureFrames = 1L;
                    captureLastCallbackNs = callbackNs;
                }
            };

    private void verifyTorchResult(
            @NonNull CaptureRequest request,
            @NonNull TotalCaptureResult result
    ) {
        if (!torchVerificationPending) return;
        Object tag = request.getTag();
        if (!(tag instanceof Integer) || (Integer) tag != torchVerificationGeneration) return;
        torchVerificationFrames++;
        Integer resultMode = result.get(CaptureResult.FLASH_MODE);
        Integer flashState = result.get(CaptureResult.FLASH_STATE);
        boolean modeMatches = torchEnabled
                ? resultMode != null && resultMode == CaptureResult.FLASH_MODE_TORCH
                : resultMode == null || resultMode == CaptureResult.FLASH_MODE_OFF;
        boolean stateMatches = !torchEnabled
                || flashState == null
                || flashState == CaptureResult.FLASH_STATE_FIRED
                || flashState == CaptureResult.FLASH_STATE_PARTIAL;
        if (modeMatches && stateMatches) {
            diagnostics.log("torch result confirmed: enabled=" + torchEnabled
                    + ", resultMode=" + resultMode
                    + ", flashState=" + flashState
                    + ", frames=" + torchVerificationFrames
                    + ", retries=" + torchVerificationRetries);
            torchVerificationPending = false;
            return;
        }
        if (torchVerificationFrames == TORCH_VERIFICATION_RETRY_FRAME
                && torchVerificationRetries == 0) {
            torchVerificationRetries++;
            torchVerificationFrames = 0;
            diagnostics.log("torch result not applied; rebuilding request: enabled="
                    + torchEnabled
                    + ", resultMode=" + resultMode
                    + ", flashState=" + flashState);
            applyRepeatingRequest();
        } else if (torchVerificationFrames >= TORCH_VERIFICATION_FAILURE_FRAME) {
            diagnostics.log("torch result failed: enabled=" + torchEnabled
                    + ", resultMode=" + resultMode
                    + ", flashState=" + flashState
                    + ", retries=" + torchVerificationRetries);
            torchVerificationPending = false;
        }
    }

    private void verifyZoomResult(
            @NonNull CaptureRequest request,
            @NonNull TotalCaptureResult result
    ) {
        if (!active || stopping || switchingCamera || switchingBackLens || captureSession == null) {
            return;
        }
        Object tag = request.getTag();
        if (!(tag instanceof Integer) || (Integer) tag < zoomVerifyMinGeneration) {
            return;
        }
        float expected = lastAppliedHardwareZoomRatio;
        if (expected >= 1.12f) {
            if (zoomMode == RoundVideoSession.ZoomMode.GL_ONLY || isHardwareZoomBrokenForActiveCamera()) {
                return;
            }
            Float actualRatio = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? result.get(CaptureResult.CONTROL_ZOOM_RATIO)
                    : null;
            Rect actualCrop = result.get(CaptureResult.SCALER_CROP_REGION);
            Rect activeArray = characteristics == null
                    ? null
                    : characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            boolean matched = RoundVideoZoomMath.isZoomCaptureResultMatching(
                    expected,
                    usesControlZoomRatio(characteristics),
                    actualRatio,
                    actualCrop,
                    activeArray
            );
            if (matched) {
                hwZoomMismatchFrames = 0;
                return;
            }
            hwZoomMismatchFrames++;
            if (hwZoomMismatchFrames >= ZOOM_VERIFICATION_FAILURE_FRAMES) {
                hwZoomMismatchFrames = 0;
                if (cameraId != null) {
                    brokenHardwareZoomIds.add(cameraId);
                }
                diagnostics.log("hardware zoom verification failed; switching to GL zoom: cameraId="
                        + cameraId + ", expected=" + expected + ", actualRatio=" + actualRatio);
                applyZoomRequest();
            }
            return;
        }
        if (expected <= 0.85f && !activeBackUltraWide && !isLogicalUltraWideBrokenForActiveCamera()) {
            Float actualRatio = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? result.get(CaptureResult.CONTROL_ZOOM_RATIO)
                    : null;
            boolean matched = RoundVideoZoomMath.isZoomCaptureResultMatching(
                    expected,
                    usesControlZoomRatio(characteristics),
                    actualRatio,
                    (int[]) null,
                    (int[]) null
            );
            if (!matched && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                String activePhysical = result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID);
                if (activePhysical != null && !activePhysical.isEmpty()) {
                    if (backUltraWideSelection != null && activePhysical.equals(backUltraWideSelection.id)) {
                        matched = true;
                    } else if (backLogicalMainPhysicalId != null
                            && !activePhysical.equals(backLogicalMainPhysicalId)) {
                        matched = true;
                    }
                }
            }
            if (matched) {
                uwZoomMismatchFrames = 0;
                return;
            }
            // If HAL omits CONTROL_ZOOM_RATIO from CaptureResult and we have no discrete fallback
            // lens, do not permanently revoke <1x logical zoom on blind metadata omission.
            boolean hasDiscreteBackup = !discreteUltraWideDisabled && backUltraWideSelection != null;
            if (actualRatio == null && !hasDiscreteBackup) {
                return;
            }
            uwZoomMismatchFrames++;
            if (uwZoomMismatchFrames >= UW_ZOOM_VERIFICATION_FAILURE_FRAMES) {
                uwZoomMismatchFrames = 0;
                if (cameraId != null) {
                    brokenLogicalUltraWideIds.add(cameraId);
                }
                if (activeFacing == RoundVideoSession.CameraFacing.BACK) {
                    backPreferLogicalUltraWide = false;
                }
                diagnostics.log("logical ultrawide verification failed: cameraId=" + cameraId
                        + ", expected=" + expected + ", actualRatio=" + actualRatio);
                handleBrokenLogicalUltraWide();
            }
        }
    }

    private void handleBrokenLogicalUltraWide() {
        if (!active || stopping) return;
        if (activeFacing == RoundVideoSession.CameraFacing.BACK && hasDiscreteUltraWideBack()) {
            if (backSelection != null) {
                backSelection = withMinimumZoom(backSelection, backUltraWideSelection.ultraWideNominalRatio);
            }
            minimumZoomRatio = backUltraWideSelection.ultraWideNominalRatio;
            if (desiredBackUltraWideForZoom(requestedZoomRatio)) {
                switchBackLensIfNeeded(true, false);
                return;
            }
        } else {
            if (activeFacing == RoundVideoSession.CameraFacing.BACK && backSelection != null) {
                backSelection = withMinimumZoom(backSelection, 1f);
            } else if (activeFacing == RoundVideoSession.CameraFacing.FRONT && frontSelection != null) {
                frontSelection = withMinimumZoom(frontSelection, 1f);
            }
            minimumZoomRatio = 1f;
            if (requestedZoomRatio < 1f) {
                requestedZoomRatio = 1f;
                zoomProgress = 0f;
                callback.onZoomRatioCorrected(1f);
            }
        }
        lastAppliedHardwareZoomRatio = 1f;
        applyZoomRequest();
        callback.onConfigured(buildCameraInfo(), false);
    }

    private void fallbackToBackSelection(
            @NonNull String fallbackKind,
            @NonNull String reason,
            @Nullable Exception error
    ) {
        switchingBackLens = false;
        switchingCamera = false;
        notifySwitchCompletion = false;
        requestedZoomRatio = 1f;
        zoomProgress = 0f;
        lastAppliedHardwareZoomRatio = 1f;
        callback.onZoomRatioCorrected(1f);
        if (backSelection != null) {
            float fallbackMin = isLogicalUltraWideBrokenForCamera(backSelection.id)
                    ? 1f
                    : readLogicalMinimumZoomRatio(backSelection.characteristics, false);
            backSelection = withMinimumZoom(backSelection, fallbackMin);
        }
        if (cameraDevice != null && backSelection != null
                && cameraDevice.getId().equals(backSelection.deviceId)) {
            closeCaptureSession();
            applySelection(backSelection);
            if (glProcessor != null) {
                glProcessor.updateInputConfiguration(
                        recordingSize,
                        sourceCropSize,
                        isCameraTimestampRealtime()
                );
                glProcessor.setDigitalZoomImmediate(1f);
                recordingSurface = glProcessor.getCameraSurface();
            }
            createCaptureSession();
            return;
        }
        requestedFacing = RoundVideoSession.CameraFacing.BACK;
        closeAllAndReopen(fallbackKind + " fallback: " + reason, error);
    }

    private void fallbackFromBrokenUltraWideLens(
            @NonNull String reason,
            @Nullable Exception error
    ) {
        diagnostics.log("ultrawide lens fallback to main: reason=" + reason
                + (error == null ? "" : ", error=" + error));
        discreteUltraWideDisabled = true;
        if (backUltraWideSelection != null) {
            brokenDiscreteUltraWideIds.add(backUltraWideSelection.id);
        }
        backUltraWideSelection = null;
        requestedBackUltraWide = false;
        activeBackUltraWide = false;
        fallbackToBackSelection("ultrawide", reason, error);
    }

    private void fallbackFromBrokenMacroLens(
            @NonNull String reason,
            @Nullable Exception error
    ) {
        diagnostics.log("macro lens fallback: reason=" + reason
                + (error == null ? "" : ", error=" + error));
        if (backMacroSelection != null && backMacroSelection.macroDedicated) {
            brokenDiscreteMacroIds.add(backMacroSelection.id);
        }
        requestedBackMacro = false;
        activeBackMacro = false;
        activeBackMacroDedicated = false;
        // If another dedicated macro or main-sensor fallback exists, keep macroSupported accurate.
        if (backSelection != null
                && RoundVideoZoomMath.supportsMainSensorMacroFallback(
                        readMinFocusDistanceDiopters(backSelection.characteristics),
                        hasMacroAfMode(backSelection.characteristics))) {
            backMacroSelection = new CameraSelection(
                    backSelection.id,
                    backSelection.deviceId,
                    backSelection.physicalCameraId,
                    RoundVideoSession.CameraFacing.BACK,
                    backSelection.characteristics,
                    backSelection.recordingSize,
                    backSelection.sourceCropSize,
                    backSelection.cameraResolution,
                    backSelection.frameRate,
                    backSelection.fpsRange,
                    backSelection.regularFallbackPair,
                    backSelection.minimumZoomRatio,
                    backSelection.maximumZoomRatio,
                    backSelection.hardwareMaximumZoomRatio,
                    false,
                    1f,
                    true,
                    false,
                    1f
            );
            backMacroSupported = true;
            discreteMacroDisabled = true;
        } else {
            backMacroSelection = null;
            backMacroSupported = false;
            discreteMacroDisabled = true;
        }
        fallbackToBackSelection("macro", reason, error);
    }

    private boolean isLogicalUltraWideBrokenForCamera(@Nullable String id) {
        return id != null && brokenLogicalUltraWideIds.contains(id);
    }

    @NonNull
    private static CameraSelection withMinimumZoom(@NonNull CameraSelection s, float minZoom) {
        return new CameraSelection(
                s.id,
                s.deviceId,
                s.physicalCameraId,
                s.facing,
                s.characteristics,
                s.recordingSize,
                s.sourceCropSize,
                s.cameraResolution,
                s.frameRate,
                s.fpsRange,
                s.regularFallbackPair,
                minZoom,
                s.maximumZoomRatio,
                s.hardwareMaximumZoomRatio,
                s.ultraWideLens,
                s.ultraWideNominalRatio,
                s.macroLens,
                s.macroDedicated,
                s.macroNominalRatio
        );
    }

    private void recordPreviewInterval(long intervalNs) {
        previewIntervalCount++;
        previewIntervalTotalNs += intervalNs;
        previewIntervalSquaredTotalNs += (double) intervalNs * intervalNs;
        if (previewIntervalMinimumNs == 0L || intervalNs < previewIntervalMinimumNs) {
            previewIntervalMinimumNs = intervalNs;
        }
        previewIntervalMaximumNs = Math.max(previewIntervalMaximumNs, intervalNs);
        if (intervalNs > FRAME_GAP_WARNING_NS) previewGapsOver50Ms++;
        if (intervalNs > FRAME_GAP_SEVERE_NS) previewGapsOver100Ms++;
    }

    private void logPreviewFrameMetrics(long nowNs, long elapsedNs) {
        long timestampDurationNs = previewTimestampLastNs - previewTimestampFirstNs;
        float timestampFps = timestampDurationNs > 0L && previewTimestampFrames > 1L
                ? (previewTimestampFrames - 1L) * 1_000_000_000f / timestampDurationNs
                : 0f;
        diagnostics.log("preview frame delivery: callbackFps="
                + previewFrames * 1_000_000_000f / elapsedNs
                + ", timestampFps=" + timestampFps
                + ", callbackIntervalMs={avg="
                + averageMs(previewIntervalTotalNs, previewIntervalCount)
                + ", min=" + nanosToMs(previewIntervalMinimumNs)
                + ", max=" + nanosToMs(previewIntervalMaximumNs)
                + ", jitter=" + standardDeviationMs(
                previewIntervalTotalNs,
                previewIntervalSquaredTotalNs,
                previewIntervalCount)
                + "}, gaps={over50ms=" + previewGapsOver50Ms
                + ", over100ms=" + previewGapsOver100Ms
                + "}, nonMonotonicTimestamps=" + previewTimestampNonMonotonic
                + ", viewState={shown=" + previewView.isShown()
                + ", alpha=" + previewView.getAlpha()
                + ", windowVisibility=" + previewView.getWindowVisibility() + "}");
        resetPreviewFrameMetrics();
        previewFpsStartedNs = nowNs;
    }

    private void recordCaptureSensorInterval(long intervalNs) {
        captureSensorIntervalCount++;
        captureSensorIntervalTotalNs += intervalNs;
        captureSensorIntervalSquaredTotalNs += (double) intervalNs * intervalNs;
        if (captureSensorIntervalMinimumNs == 0L
                || intervalNs < captureSensorIntervalMinimumNs) {
            captureSensorIntervalMinimumNs = intervalNs;
        }
        captureSensorIntervalMaximumNs = Math.max(captureSensorIntervalMaximumNs, intervalNs);
        if (intervalNs > FRAME_GAP_WARNING_NS) captureSensorGapsOver50Ms++;
        if (intervalNs > FRAME_GAP_SEVERE_NS) captureSensorGapsOver100Ms++;
    }

    private void resetPreviewFrameMetrics() {
        previewFpsStartedNs = 0L;
        previewFrames = 0L;
        previewLastCallbackNs = 0L;
        previewLastTimestampNs = 0L;
        previewIntervalCount = 0L;
        previewIntervalTotalNs = 0L;
        previewIntervalSquaredTotalNs = 0d;
        previewIntervalMinimumNs = 0L;
        previewIntervalMaximumNs = 0L;
        previewGapsOver50Ms = 0L;
        previewGapsOver100Ms = 0L;
        previewTimestampFrames = 0L;
        previewTimestampFirstNs = 0L;
        previewTimestampLastNs = 0L;
        previewTimestampNonMonotonic = 0L;
    }

    private void applyZoom(@NonNull CaptureRequest.Builder builder) {
        // Zoom is applied only after dual-active ended, see applyZoomRequest().
        float ratio = computeHardwareZoomTarget();
        lastAppliedHardwareZoomRatio = ratio;
        if (usesControlZoomRatio(characteristics)) {
            Range<Float> range = characteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
            if (range != null) {
                builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, clamp(ratio, range.getLower(), range.getUpper()));
                return;
            }
        }
        float legacyRatio = Math.max(1f, ratio);
        Rect activeArray = characteristics == null
                ? null
                : characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        if (activeArray == null) return;
        int[] crop = RoundVideoZoomMath.computeEvenScalerCropBounds(
                activeArray.left,
                activeArray.top,
                activeArray.right,
                activeArray.bottom,
                legacyRatio
        );
        if (crop == null) return;
        zoomCropRect.set(crop[0], crop[1], crop[2], crop[3]);
        builder.set(CaptureRequest.SCALER_CROP_REGION, zoomCropRect);
    }

    private void applyTorch(@NonNull CaptureRequest.Builder builder) {
        boolean enabled = torchEnabled && isTorchAvailable();
        int[] aeModes = characteristics == null
                ? null
                : characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES);
        if (contains(aeModes, CaptureRequest.CONTROL_AE_MODE_ON)) {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
        }
        builder.set(
                CaptureRequest.FLASH_MODE,
                enabled
                        ? CaptureRequest.FLASH_MODE_TORCH
                        : CaptureRequest.FLASH_MODE_OFF
        );
        if (torchVerificationPending) {
            diagnostics.log("torch request configured: requested=" + torchEnabled
                    + ", applied=" + enabled
                    + ", aeMode=" + builder.get(CaptureRequest.CONTROL_AE_MODE)
                    + ", flashMode=" + builder.get(CaptureRequest.FLASH_MODE)
                    + ", cameraId=" + cameraId);
        }
    }

    private void selectCameraAndSizes(@NonNull RoundVideoSession.CameraFacing facing)
            throws CameraAccessException {
        CameraSelection cached = selectionForFacing(facing);
        if (cached != null) {
            applySelection(cached);
            diagnostics.log("camera outputs restored from cache: id=" + cached.id
                    + ", facing=" + facing
                    + ", ultraWide=" + cached.ultraWideLens
                    + ", recording=" + cached.recordingSize
                    + ", fps=" + cached.frameRate.getValue());
            return;
        }
        resolveSessionFrameRatePolicy();
        int requiredFacing = facing == RoundVideoSession.CameraFacing.FRONT
                ? CameraCharacteristics.LENS_FACING_FRONT
                : CameraCharacteristics.LENS_FACING_BACK;
        ArrayList<CameraCandidate> acceptedCandidates = new ArrayList<>();
        CameraCandidate fallbackCandidate = null;
        CameraCandidate selectedCandidate = null;
        ArrayList<String> cameraIds = facing == RoundVideoSession.CameraFacing.BACK
                ? collectRearCameraIds()
                : new ArrayList<>(Arrays.asList(cameraManager.getCameraIdList()));
        for (String id : cameraIds) {
            CameraCharacteristics candidate;
            try {
                candidate = cameraManager.getCameraCharacteristics(id);
            } catch (CameraAccessException | RuntimeException e) {
                diagnostics.log("camera candidate probe failed: id=" + id + ", reason=" + e);
                continue;
            }
            Integer candidateFacing = candidate.get(CameraCharacteristics.LENS_FACING);
            if (candidateFacing == null || candidateFacing != requiredFacing) continue;
            StreamConfigurationMap candidateMap = candidate.get(
                    CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
            );
            if (candidateMap == null) {
                diagnostics.log("camera candidate rejected: id=" + id + ", reason=no stream map");
                continue;
            }
            Size[] candidateSizes = candidateMap.getOutputSizes(SurfaceTexture.class);
            if (candidateSizes == null || candidateSizes.length == 0) {
                diagnostics.log("camera candidate rejected: id=" + id
                        + ", reason=no SurfaceTexture outputs");
                continue;
            }
            try {
                OutputPair regularPair = chooseOutputPair(
                        candidateSizes,
                        sensorAspectRatio(candidate),
                        outputResolution,
                        requestedCameraResolution
                );
                FrameRatePlan frameRatePlan = resolveFrameRate(
                        id,
                        candidate,
                        candidateMap,
                        candidateSizes,
                        regularPair
                );
                CameraCandidate cameraCandidate = new CameraCandidate(
                        id,
                        candidate,
                        candidateSizes,
                        regularPair,
                        frameRatePlan
                );
                acceptedCandidates.add(cameraCandidate);
                diagnostics.log("camera candidate accepted: id=" + id
                        + ", facing=" + facing
                        + ", flashAvailable=" + hasFlashUnit(candidate)
                        + ", focalMm=" + readPrimaryFocalLengthMm(candidate)
                        + ", fps=" + frameRatePlan.frameRate.getValue()
                        + ", recording=" + frameRatePlan.outputPair.recording
                        + ", crop=" + frameRatePlan.outputPair.cropSize);
                if (fallbackCandidate == null
                        || isPreferredCameraCandidate(
                                cameraCandidate,
                                fallbackCandidate,
                                facing
                        )) {
                    fallbackCandidate = cameraCandidate;
                }
                if (requestedFrameRate == RoundVideoSession.FrameRate.FPS_30
                        || frameRatePlan.frameRate == requestedFrameRate) {
                    if (selectedCandidate == null
                            || isPreferredCameraCandidate(
                                    cameraCandidate,
                                    selectedCandidate,
                                    facing
                            )) {
                        selectedCandidate = cameraCandidate;
                    }
                }
            } catch (RuntimeException e) {
                diagnostics.log("camera candidate rejected: id=" + id
                        + ", reason=" + e);
            }
        }
        if (selectedCandidate == null
                || (fallbackCandidate != null
                        && selectedCandidate != fallbackCandidate
                        && isPreferredCameraCandidate(fallbackCandidate, selectedCandidate, facing))) {
            selectedCandidate = fallbackCandidate;
        }
        if (selectedCandidate == null) {
            throw new IllegalStateException("Requested camera is not available");
        }
        ArrayList<CameraCandidate> physicalCandidates = facing == RoundVideoSession.CameraFacing.BACK
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? collectPhysicalRearCandidates(selectedCandidate)
                : new ArrayList<>();
        CameraCharacteristics physicalMainRef = findMatchingPhysicalMainCharacteristics(
                selectedCandidate,
                physicalCandidates
        );
        if (facing == RoundVideoSession.CameraFacing.BACK) {
            backLogicalMainPhysicalId = findMatchingPhysicalMainId(selectedCandidate, physicalCandidates);
        }

        boolean frontFacing = facing == RoundVideoSession.CameraFacing.FRONT;
        boolean logicalUwBroken = isLogicalUltraWideBrokenForCamera(selectedCandidate.id);
        float logicalMinZoom = logicalUwBroken
                ? 1f
                : readLogicalMinimumZoomRatio(selectedCandidate.characteristics, frontFacing);
        float mainHwMaxZoom = readHardwareMaximumZoomRatio(selectedCandidate.characteristics, frontFacing);
        float mainReportedUiMax = RoundVideoZoomMath.getNativeUiZoomCeiling(frontFacing, mainHwMaxZoom);
        float resolvedMinZoom = logicalMinZoom;
        if (facing == RoundVideoSession.CameraFacing.BACK) {
            if (!discreteUltraWideDisabled) {
                backPreferLogicalUltraWide = !logicalUwBroken && logicalMinZoom <= 0.78f;
                CameraSelection discreteUw = findDiscreteOrPhysicalUltraWideSelection(
                        selectedCandidate,
                        acceptedCandidates,
                        physicalCandidates,
                        physicalMainRef,
                        mainReportedUiMax
                );
                if (discreteUw != null) {
                    backUltraWideSelection = discreteUw;
                    if (logicalMinZoom > 0.78f) {
                        resolvedMinZoom = discreteUw.ultraWideNominalRatio;
                        backUltraWideSelection = withMinimumZoom(discreteUw, resolvedMinZoom);
                    } else {
                        backUltraWideSelection = withMinimumZoom(discreteUw, logicalMinZoom);
                    }
                }
            }
            CameraSelection macroSel = findDiscreteOrPhysicalMacroSelection(
                    selectedCandidate,
                    acceptedCandidates,
                    physicalCandidates,
                    physicalMainRef,
                    mainReportedUiMax,
                    resolvedMinZoom
            );
            backMacroSelection = macroSel;
            backMacroSupported = macroSel != null;
        }

        String selectedId = selectedCandidate.id;
        CameraCharacteristics selectedCharacteristics = selectedCandidate.characteristics;
        Size[] sizes = selectedCandidate.sizes;
        OutputPair regularPair = selectedCandidate.regularPair;
        FrameRatePlan frameRatePlan = selectedCandidate.frameRatePlan;
        OutputPair pair = frameRatePlan.outputPair;
        CameraSelection mainSelection = new CameraSelection(
                selectedId,
                selectedId,
                null,
                facing,
                selectedCharacteristics,
                pair.recording,
                pair.cropSize,
                pair.cameraResolution,
                frameRatePlan.frameRate,
                frameRatePlan.fpsRange,
                regularPair,
                resolvedMinZoom,
                mainReportedUiMax,
                mainHwMaxZoom,
                false,
                1f,
                false,
                false,
                1f
        );
        cacheSelection(mainSelection);
        if (facing == RoundVideoSession.CameraFacing.BACK
                && requestedBackMacro
                && backMacroSelection != null) {
            applySelection(backMacroSelection);
        } else if (facing == RoundVideoSession.CameraFacing.BACK
                && requestedBackUltraWide
                && backUltraWideSelection != null) {
            applySelection(backUltraWideSelection);
        } else {
            applySelection(mainSelection);
        }
        long recordingMinFrameDurationNs = getMinimumFrameDurationNs(
                characteristics,
                recordingSize
        );
        diagnostics.log("camera outputs selected: output=" + outputSize + "x" + outputSize
                + ", displayRotation=" + displayRotationDegrees()
                + ", cameraMode=" + activeCameraResolution
                + (activeCameraResolution != requestedCameraResolution
                ? " (fallback from " + requestedCameraResolution + ")" : "")
                + ", crop=" + sourceCropSize
                + ", recording=" + recordingSize
                + ", zoomRange=" + minimumZoomRatio + ".." + maximumZoomRatio + " (hw=" + hardwareMaximumZoomRatio + ")"
                + ", ultraWide=" + activeBackUltraWide
                + ", macroSupported=" + (facing == RoundVideoSession.CameraFacing.BACK && backMacroSupported)
                + ", macroDedicated=" + (backMacroSelection != null && backMacroSelection.macroDedicated)
                + ", macroId=" + (backMacroSelection == null ? "none" : backMacroSelection.id)
                + ", macroActive=" + activeBackMacro
                + ", sensorAspect=" + sensorAspectRatio(characteristics)
                + ", recordingMinFrameDurationNs=" + recordingMinFrameDurationNs
                + ", fps=" + activeFrameRate.getValue()
                + ", fpsRange=" + activeFpsRange
                + ", timestampSource="
                + (isCameraTimestampRealtime() ? "REALTIME" : "UNKNOWN")
                + (activeFrameRate != requestedFrameRate
                ? " (fallback from " + requestedFrameRate.getValue() + ")" : ""));
        logCameraConfigurationOnce(facing, cameraId, characteristics, sizes);
    }

    @Nullable
    private CameraSelection selectionForFacing(@NonNull RoundVideoSession.CameraFacing facing) {
        if (facing == RoundVideoSession.CameraFacing.FRONT) {
            return frontSelection;
        }
        if (requestedBackMacro && backMacroSelection != null) {
            return backMacroSelection;
        }
        if (requestedBackUltraWide && backUltraWideSelection != null) {
            return backUltraWideSelection;
        }
        return backSelection;
    }

    private void cacheSelection(@NonNull CameraSelection selection) {
        if (selection.facing == RoundVideoSession.CameraFacing.FRONT) {
            frontSelection = selection;
        } else if (selection.macroLens) {
            backMacroSelection = selection;
        } else if (selection.ultraWideLens) {
            backUltraWideSelection = selection;
        } else {
            backSelection = selection;
        }
    }

    @NonNull
    private CameraSelection captureSelection() {
        return new CameraSelection(
                cameraId,
                deviceId != null ? deviceId : cameraId,
                activePhysicalCameraId,
                selectedFacing,
                characteristics,
                recordingSize,
                sourceCropSize,
                activeCameraResolution,
                activeFrameRate,
                activeFpsRange,
                regularFallbackPair,
                minimumZoomRatio,
                maximumZoomRatio,
                hardwareMaximumZoomRatio,
                activeBackUltraWide,
                ultraWideNominalRatio,
                activeBackMacro,
                activeBackMacroDedicated,
                macroNominalRatio
        );
    }

    private void applySelection(@NonNull CameraSelection selection) {
        cameraId = selection.id;
        deviceId = selection.deviceId;
        activePhysicalCameraId = selection.physicalCameraId;
        selectedFacing = selection.facing;
        characteristics = selection.characteristics;
        recordingSize = selection.recordingSize;
        sourceCropSize = selection.sourceCropSize;
        activeCameraResolution = selection.cameraResolution;
        activeFrameRate = selection.frameRate;
        activeFpsRange = selection.fpsRange;
        regularFallbackPair = selection.regularFallbackPair;
        minimumZoomRatio = selection.minimumZoomRatio;
        maximumZoomRatio = selection.maximumZoomRatio;
        hardwareMaximumZoomRatio = selection.hardwareMaximumZoomRatio;
        activeBackUltraWide = selection.ultraWideLens;
        ultraWideNominalRatio = selection.ultraWideNominalRatio;
        activeBackMacro = selection.macroLens;
        activeBackMacroDedicated = selection.macroLens && selection.macroDedicated;
        macroNominalRatio = selection.macroNominalRatio;
        frameRateFallbackAttempted = false;
        resetCaptureFpsMeasurement();
    }

    private void prepareDualActiveSupport() {
        if (dualDisabled) {
            return;
        }
        if (dualPairSupported) {
            dualActiveMode = true;
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            dualDisabled = true;
            diagnostics.log("camera dual-active capability: supported=false, reason=API<30");
            return;
        }
        if (isSamsungExynos()) {
            dualDisabled = true;
            diagnostics.log("camera dual-active capability: supported=false, reason=Samsung Exynos");
            return;
        }
        CameraSelection initial = captureSelection();
        RoundVideoSession.CameraFacing otherFacing = initial.facing
                == RoundVideoSession.CameraFacing.FRONT
                ? RoundVideoSession.CameraFacing.BACK
                : RoundVideoSession.CameraFacing.FRONT;
        try {
            selectCameraAndSizes(otherFacing);
            CameraSelection other = captureSelection();
            dualPairSupported = isConcurrentPair(initial.deviceId, other.deviceId);
            if (dualPairSupported && !isDualConfigurationCompatible(initial, other)) {
                dualPairSupported = false;
                diagnostics.log("camera dual-active capability rejected: incompatible frame rate, "
                        + "first=" + initial.recordingSize + "/" + initial.sourceCropSize
                        + ", second=" + other.recordingSize + "/" + other.sourceCropSize
                        + ", firstFps=" + initial.frameRate.getValue()
                        + ", secondFps=" + other.frameRate.getValue());
            }
            if (!dualPairSupported) dualDisabled = true;
            dualActiveMode = dualPairSupported;
            diagnostics.log("camera dual-active capability: supported="
                    + dualPairSupported
                    + ", pair=" + initial.deviceId + "+" + other.deviceId
                    + (dualPairSupported ? "" : ", reason=pair not advertised"));
        } catch (Exception e) {
            dualDisabled = true;
            diagnostics.log("camera dual-active capability unavailable: " + e);
        } finally {
            applySelection(initial);
        }
    }

    /**
     * The Exynos ISP driver (fimc_is) panics the kernel when a logical rear camera switches
     * physical sensors after the concurrent front camera was closed (bug 68614).
     */
    private static boolean isSamsungExynos() {
        if (!"samsung".equalsIgnoreCase(Build.MANUFACTURER)) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return "Samsung".equalsIgnoreCase(Build.SOC_MANUFACTURER);
        }
        String hardware = Build.HARDWARE == null ? "" : Build.HARDWARE.toLowerCase(Locale.US);
        return hardware.contains("exynos") || hardware.startsWith("s5e")
                || hardware.startsWith("universal");
    }

    /**
     * Concurrent streaming is only guaranteed at regular frame rates: the Pixel 11 HAL fails
     * both devices with CAMERA_DEVICE or hangs the camera service when the pair streams at
     * 60 fps (bug 68725).
     */
    private static boolean isDualConfigurationCompatible(
            @NonNull CameraSelection first,
            @NonNull CameraSelection second
    ) {
        return first.frameRate == second.frameRate
                && first.frameRate != RoundVideoSession.FrameRate.FPS_60;
    }

    private boolean isConcurrentPair(@NonNull String first, @NonNull String second)
            throws CameraAccessException {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false;
        Set<Set<String>> concurrentSets = cameraManager.getConcurrentCameraIds();
        for (Set<String> ids : concurrentSets) {
            if (ids.contains(first) && ids.contains(second)) return true;
        }
        return false;
    }

    private void resolveSessionFrameRatePolicy() throws CameraAccessException {
        if (frameRatePolicyResolved) return;
        frameRatePolicyResolved = true;
        if (requestedFrameRate != RoundVideoSession.FrameRate.FPS_60) return;
        boolean front = supports60FpsForFacing(RoundVideoSession.CameraFacing.FRONT);
        boolean back = supports60FpsForFacing(RoundVideoSession.CameraFacing.BACK);
        force30Fps = !front || !back;
        diagnostics.log("60 fps session capability: front=" + front
                + ", back=" + back
                + ", selected=" + (force30Fps ? 30 : 60));
    }

    private boolean supports60FpsForFacing(@NonNull RoundVideoSession.CameraFacing facing)
            throws CameraAccessException {
        int requiredFacing = facing == RoundVideoSession.CameraFacing.FRONT
                ? CameraCharacteristics.LENS_FACING_FRONT
                : CameraCharacteristics.LENS_FACING_BACK;
        CameraCandidate preferredCandidate = null;
        ArrayList<String> cameraIds = facing == RoundVideoSession.CameraFacing.BACK
                ? collectRearCameraIds()
                : new ArrayList<>(Arrays.asList(cameraManager.getCameraIdList()));
        for (String id : cameraIds) {
            CameraCharacteristics candidate;
            try {
                candidate = cameraManager.getCameraCharacteristics(id);
            } catch (CameraAccessException | RuntimeException e) {
                diagnostics.log("camera candidate probe failed: id=" + id + ", reason=" + e);
                continue;
            }
            Integer candidateFacing = candidate.get(CameraCharacteristics.LENS_FACING);
            if (candidateFacing == null || candidateFacing != requiredFacing) continue;
            StreamConfigurationMap map = candidate.get(
                    CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
            );
            if (map == null) continue;
            Size[] sizes = map.getOutputSizes(SurfaceTexture.class);
            if (sizes == null || sizes.length == 0) continue;
            try {
                OutputPair regularPair = chooseOutputPair(
                        sizes,
                        sensorAspectRatio(candidate),
                        outputResolution,
                        requestedCameraResolution
                );
                FrameRatePlan plan = resolveFrameRate(id, candidate, map, sizes, regularPair);
                CameraCandidate current = new CameraCandidate(id, candidate, sizes, regularPair, plan);
                if (preferredCandidate == null
                        || isPreferredCameraCandidate(current, preferredCandidate, facing)) {
                    preferredCandidate = current;
                }
            } catch (RuntimeException ignore) {
            }
        }
        return preferredCandidate != null
                && preferredCandidate.frameRatePlan.frameRate == RoundVideoSession.FrameRate.FPS_60;
    }

    private static float readLogicalMinimumZoomRatio(
            @NonNull CameraCharacteristics cameraCharacteristics,
            boolean frontFacing
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Range<Float> range = cameraCharacteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
            float threshold = frontFacing ? 0.85f : 0.98f;
            if (range != null && range.getLower() <= threshold) {
                return clamp(range.getLower(), 0.4f, 0.95f);
            }
        }
        return 1f;
    }

    private static float readPrimaryFocalLengthMm(@NonNull CameraCharacteristics cc) {
        Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
        boolean isFront = facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT;
        return RoundVideoZoomMath.pickPrimaryFocalLengthMm(
                cc.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS),
                isFront
        );
    }

    private static float readSensorPhysicalMajorAxisMm(@NonNull CameraCharacteristics cc) {
        SizeF size = cc.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
        if (size == null) return 0f;
        return Math.max(size.getWidth(), size.getHeight());
    }

    private static float estimateOpticalWideRatio(
            @NonNull CameraCharacteristics wide,
            @NonNull CameraCharacteristics main
    ) {
        return RoundVideoZoomMath.estimateOpticalWideRatio(
                readPrimaryFocalLengthMm(wide),
                readSensorPhysicalMajorAxisMm(wide),
                readActivePixelCount(wide),
                readPrimaryFocalLengthMm(main),
                readSensorPhysicalMajorAxisMm(main)
        );
    }

    private static float snapUltraWideRatio(float rawRatio) {
        return RoundVideoZoomMath.snapUltraWideRatio(rawRatio);
    }

    @Nullable
    private CameraSelection findDiscreteOrPhysicalUltraWideSelection(
            @NonNull CameraCandidate mainCandidate,
            @NonNull ArrayList<CameraCandidate> acceptedCandidates,
            @NonNull ArrayList<CameraCandidate> physicalCandidates,
            @NonNull CameraCharacteristics physicalMainRef,
            float mainReportedUiMax
    ) {
        CameraCandidate standalone = findUltraWideCandidate(
                mainCandidate,
                acceptedCandidates,
                mainCandidate.characteristics,
                brokenDiscreteUltraWideIds,
                true
        );
        if (standalone != null) {
            float opticalRatio = estimateOpticalWideRatio(
                    standalone.characteristics,
                    mainCandidate.characteristics
            );
            float nominalRatio = snapUltraWideRatio(opticalRatio);
            OutputPair uwPair = standalone.frameRatePlan.outputPair;
            diagnostics.log("discrete ultra-wide back lens detected: id="
                    + standalone.id
                    + ", nominal=" + nominalRatio
                    + ", rawOpticalRatio=" + opticalRatio
                    + ", mainId=" + mainCandidate.id);
            return new CameraSelection(
                    standalone.id,
                    standalone.id,
                    null,
                    RoundVideoSession.CameraFacing.BACK,
                    standalone.characteristics,
                    uwPair.recording,
                    uwPair.cropSize,
                    uwPair.cameraResolution,
                    standalone.frameRatePlan.frameRate,
                    standalone.frameRatePlan.fpsRange,
                    standalone.regularPair,
                    nominalRatio,
                    mainReportedUiMax,
                    readHardwareMaximumZoomRatio(standalone.characteristics, false),
                    true,
                    nominalRatio,
                    false,
                    false,
                    1f
            );
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && !physicalCandidates.isEmpty()) {
            CameraCandidate physUw = findUltraWideCandidate(
                    mainCandidate,
                    physicalCandidates,
                    physicalMainRef,
                    brokenDiscreteUltraWideIds,
                    false
            );
            if (physUw != null) {
                float opticalRatio = estimateOpticalWideRatio(physUw.characteristics, physicalMainRef);
                float nominalRatio = snapUltraWideRatio(opticalRatio);
                OutputPair uwPair = physUw.frameRatePlan.outputPair;
                diagnostics.log("physical ultra-wide sub-camera detected: id=" + physUw.id
                        + ", parent=" + mainCandidate.id
                        + ", nominal=" + nominalRatio
                        + ", rawOpticalRatio=" + opticalRatio);
                return new CameraSelection(
                        physUw.id,
                        mainCandidate.id,
                        physUw.id,
                        RoundVideoSession.CameraFacing.BACK,
                        physUw.characteristics,
                        uwPair.recording,
                        uwPair.cropSize,
                        uwPair.cameraResolution,
                        physUw.frameRatePlan.frameRate,
                        physUw.frameRatePlan.fpsRange,
                        physUw.regularPair,
                        nominalRatio,
                        mainReportedUiMax,
                        readHardwareMaximumZoomRatio(physUw.characteristics, false),
                        true,
                        nominalRatio,
                        false,
                        false,
                        1f
                );
            }
        }
        return null;
    }

    @NonNull
    private ArrayList<String> collectRearCameraIds() throws CameraAccessException {
        ArrayList<String> ids = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        for (String id : cameraManager.getCameraIdList()) {
            if (id != null && seen.add(id)) {
                ids.add(id);
            }
        }
        if (!hiddenRearIdsProbed) {
            hiddenRearIdsProbed = true;
            for (int probe = 0; probe <= 9; probe++) {
                String probeId = String.valueOf(probe);
                if (seen.contains(probeId)) continue;
                try {
                    CameraCharacteristics probeChars = cameraManager.getCameraCharacteristics(probeId);
                    Integer facing = probeChars.get(CameraCharacteristics.LENS_FACING);
                    if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                        extraHiddenRearIds.add(probeId);
                        diagnostics.log("hidden aux rear camera probed: id=" + probeId
                                + ", focalMm=" + readPrimaryFocalLengthMm(probeChars)
                                + ", minFocusD=" + readMinFocusDistanceDiopters(probeChars)
                                + ", activePx=" + readActivePixelCount(probeChars)
                                + ", afMacro=" + hasMacroAfMode(probeChars));
                    }
                } catch (CameraAccessException | RuntimeException e) {
                    diagnostics.log("hidden aux camera probe skipped: id=" + probeId + ", reason=" + e.getClass().getSimpleName());
                }
            }
        }
        for (int i = 0; i < extraHiddenRearIds.size(); i++) {
            String hiddenId = extraHiddenRearIds.get(i);
            if (seen.add(hiddenId)) {
                ids.add(hiddenId);
            }
        }
        return ids;
    }

    @Nullable
    private CameraSelection findDiscreteOrPhysicalMacroSelection(
            @NonNull CameraCandidate mainCandidate,
            @NonNull ArrayList<CameraCandidate> acceptedCandidates,
            @NonNull ArrayList<CameraCandidate> physicalCandidates,
            @NonNull CameraCharacteristics physicalMainRef,
            float mainReportedUiMax,
            float resolvedMinZoom
    ) {
        if (!discreteMacroDisabled) {
            CameraCandidate bestStandalone = findMacroCandidate(
                    mainCandidate,
                    acceptedCandidates,
                    mainCandidate.characteristics,
                    brokenDiscreteMacroIds,
                    true,
                    true
            );
            CameraCandidate bestPhysical = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    && !physicalCandidates.isEmpty()
                    ? findMacroCandidate(
                            mainCandidate,
                            physicalCandidates,
                            physicalMainRef,
                            brokenDiscreteMacroIds,
                            false,
                            false
                    )
                    : null;
            CameraCandidate chosen = null;
            boolean chosenIsPhysical = false;
            if (bestStandalone != null && bestPhysical != null) {
                float standaloneScore = scoreMacroCandidateForController(bestStandalone, mainCandidate, true);
                float physicalScore = scoreMacroCandidateForController(bestPhysical, mainCandidate, false);
                if (standaloneScore <= physicalScore) {
                    chosen = bestStandalone;
                } else {
                    chosen = bestPhysical;
                    chosenIsPhysical = true;
                }
            } else if (bestStandalone != null) {
                chosen = bestStandalone;
            } else if (bestPhysical != null) {
                chosen = bestPhysical;
                chosenIsPhysical = true;
            }
            if (chosen != null) {
                CameraCharacteristics refChars = chosenIsPhysical ? physicalMainRef : mainCandidate.characteristics;
                float opticalMag = RoundVideoZoomMath.estimateOpticalMagnificationVsMain(
                        readPrimaryFocalLengthMm(chosen.characteristics),
                        readSensorPhysicalMajorAxisMm(chosen.characteristics),
                        readPrimaryFocalLengthMm(refChars),
                        readSensorPhysicalMajorAxisMm(refChars)
                );
                float nominalMag = RoundVideoZoomMath.clamp(opticalMag, 1.0f, 3.0f);
                OutputPair macroPair = chosen.frameRatePlan.outputPair;
                diagnostics.log((chosenIsPhysical ? "physical macro sub-camera" : "discrete macro back lens")
                        + " detected: id=" + chosen.id
                        + (chosenIsPhysical ? ", parent=" + mainCandidate.id : "")
                        + ", minFocusD=" + readMinFocusDistanceDiopters(chosen.characteristics)
                        + ", opticalMag=" + nominalMag
                        + ", afMacro=" + hasMacroAfMode(chosen.characteristics)
                        + ", recording=" + macroPair.recording
                        + ", fps=" + chosen.frameRatePlan.frameRate.getValue());
                return new CameraSelection(
                        chosen.id,
                        chosenIsPhysical ? mainCandidate.id : chosen.id,
                        chosenIsPhysical ? chosen.id : null,
                        RoundVideoSession.CameraFacing.BACK,
                        chosen.characteristics,
                        macroPair.recording,
                        macroPair.cropSize,
                        macroPair.cameraResolution,
                        chosen.frameRatePlan.frameRate,
                        chosen.frameRatePlan.fpsRange,
                        chosen.regularPair,
                        resolvedMinZoom,
                        mainReportedUiMax,
                        readHardwareMaximumZoomRatio(chosen.characteristics, false),
                        false,
                        1f,
                        true,
                        true,
                        nominalMag
                );
            }
        }
        float mainMinFocusD = readMinFocusDistanceDiopters(mainCandidate.characteristics);
        boolean mainAfMacro = hasMacroAfMode(mainCandidate.characteristics);
        if (RoundVideoZoomMath.supportsMainSensorMacroFallback(mainMinFocusD, mainAfMacro)) {
            OutputPair pair = mainCandidate.frameRatePlan.outputPair;
            diagnostics.log("main sensor macro fallback detected: id=" + mainCandidate.id
                    + ", minFocusD=" + mainMinFocusD
                    + ", afMacro=" + mainAfMacro);
            return new CameraSelection(
                    mainCandidate.id,
                    mainCandidate.id,
                    null,
                    RoundVideoSession.CameraFacing.BACK,
                    mainCandidate.characteristics,
                    pair.recording,
                    pair.cropSize,
                    pair.cameraResolution,
                    mainCandidate.frameRatePlan.frameRate,
                    mainCandidate.frameRatePlan.fpsRange,
                    mainCandidate.regularPair,
                    resolvedMinZoom,
                    mainReportedUiMax,
                    readHardwareMaximumZoomRatio(mainCandidate.characteristics, false),
                    false,
                    1f,
                    true,
                    false,
                    1f
            );
        }
        return null;
    }

    @Nullable
    private CameraCandidate findMacroCandidate(
            @NonNull CameraCandidate mainCandidate,
            @NonNull ArrayList<CameraCandidate> candidates,
            @NonNull CameraCharacteristics mainRefCharacteristics,
            @NonNull HashSet<String> excludedIds,
            boolean requireBackwardCompatible,
            boolean standaloneDevice
    ) {
        String ultraWideId = backUltraWideSelection != null ? backUltraWideSelection.id : null;
        CameraCandidate best = null;
        float bestScore = Float.MAX_VALUE;
        for (int i = 0; i < candidates.size(); i++) {
            CameraCandidate candidate = candidates.get(i);
            if (candidate.id.equals(mainCandidate.id)
                    || candidate.id.equals(ultraWideId)
                    || excludedIds.contains(candidate.id)) {
                continue;
            }
            if (requireBackwardCompatible && !isBackwardCompatible(candidate.characteristics)) continue;
            // Skip logical multi-camera wrappers when picking a physical/discrete macro sensor.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Set<String> physIds = candidate.characteristics.getPhysicalCameraIds();
                if (physIds != null && !physIds.isEmpty()) continue;
            }
            Size rec = candidate.regularPair.recording;
            if (Math.min(rec.getWidth(), rec.getHeight()) < 480) continue;
            float opticalMag = RoundVideoZoomMath.estimateOpticalMagnificationVsMain(
                    readPrimaryFocalLengthMm(candidate.characteristics),
                    readSensorPhysicalMajorAxisMm(candidate.characteristics),
                    readPrimaryFocalLengthMm(mainRefCharacteristics),
                    readSensorPhysicalMajorAxisMm(mainRefCharacteristics)
            );
            if (!RoundVideoZoomMath.isLikelyDedicatedMacroSensor(
                    readMinFocusDistanceDiopters(candidate.characteristics),
                    readActivePixelCount(candidate.characteristics),
                    hasMacroAfMode(candidate.characteristics),
                    hasFlashUnit(candidate.characteristics),
                    opticalMag
            )) {
                continue;
            }
            float score = scoreMacroCandidateForController(candidate, mainCandidate, standaloneDevice);
            if (score < bestScore) {
                bestScore = score;
                best = candidate;
            }
        }
        return best;
    }

    private static float scoreMacroCandidateForController(
            @NonNull CameraCandidate candidate,
            @NonNull CameraCandidate mainCandidate,
            boolean standaloneDevice
    ) {
        return RoundVideoZoomMath.scoreMacroCandidate(
                candidate.frameRatePlan.frameRate == mainCandidate.frameRatePlan.frameRate,
                readMinFocusDistanceDiopters(candidate.characteristics),
                hasMacroAfMode(candidate.characteristics),
                standaloneDevice
        );
    }

    @Nullable
    private static CameraCandidate findUltraWideCandidate(
            @NonNull CameraCandidate mainCandidate,
            @NonNull ArrayList<CameraCandidate> candidates,
            @NonNull CameraCharacteristics mainRefCharacteristics,
            @NonNull HashSet<String> excludedIds,
            boolean requireBackwardCompatible
    ) {
        CameraCandidate best = null;
        float bestScore = Float.MAX_VALUE;
        for (int i = 0; i < candidates.size(); i++) {
            CameraCandidate candidate = candidates.get(i);
            if (candidate.id.equals(mainCandidate.id) || excludedIds.contains(candidate.id)) continue;
            if (requireBackwardCompatible && !isBackwardCompatible(candidate.characteristics)) continue;
            Size rec = candidate.regularPair.recording;
            if (Math.min(rec.getWidth(), rec.getHeight()) < 480) continue;
            float ratio = estimateOpticalWideRatio(candidate.characteristics, mainRefCharacteristics);
            if (!RoundVideoZoomMath.isValidUltraWideRatio(ratio)) continue;
            if (RoundVideoZoomMath.isLikelyDedicatedFixedMacroOverUltraWide(
                    ratio,
                    readMinFocusDistanceDiopters(candidate.characteristics),
                    readActivePixelCount(candidate.characteristics),
                    hasFlashUnit(candidate.characteristics),
                    hasMacroAfMode(candidate.characteristics)
            )) {
                continue;
            }
            float fpsPenalty = candidate.frameRatePlan.frameRate == mainCandidate.frameRatePlan.frameRate
                    ? 0f
                    : 10f;
            float score = fpsPenalty + Math.abs(ratio - 0.55f);
            if (score < bestScore) {
                bestScore = score;
                best = candidate;
            }
        }
        return best;
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
    @NonNull
    private ArrayList<CameraCandidate> collectPhysicalRearCandidates(
            @NonNull CameraCandidate mainCandidate
    ) {
        Set<String> physIds = mainCandidate.characteristics.getPhysicalCameraIds();
        if (physIds == null || physIds.isEmpty()) {
            return new ArrayList<>(0);
        }
        ArrayList<CameraCandidate> physicalCandidates = new ArrayList<>(physIds.size());
        for (String physId : physIds) {
            if (physId == null || physId.equals(mainCandidate.id)) continue;
            try {
                CameraCharacteristics physChars = cameraManager.getCameraCharacteristics(physId);
                Integer physFacing = physChars.get(CameraCharacteristics.LENS_FACING);
                if (physFacing == null || physFacing != CameraCharacteristics.LENS_FACING_BACK) continue;
                StreamConfigurationMap map = physChars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                if (map == null) continue;
                Size[] sizes = map.getOutputSizes(SurfaceTexture.class);
                if (sizes == null || sizes.length == 0) continue;
                OutputPair regularPair = chooseOutputPair(
                        sizes,
                        sensorAspectRatio(physChars),
                        outputResolution,
                        requestedCameraResolution
                );
                FrameRatePlan plan = resolveFrameRate(physId, physChars, map, sizes, regularPair);
                physicalCandidates.add(new CameraCandidate(physId, physChars, sizes, regularPair, plan));
            } catch (CameraAccessException | RuntimeException e) {
                diagnostics.log("physical camera candidate skipped: id=" + physId + ", reason=" + e);
            }
        }
        return physicalCandidates;
    }

    @NonNull
    private static CameraCharacteristics findMatchingPhysicalMainCharacteristics(
            @NonNull CameraCandidate mainCandidate,
            @NonNull ArrayList<CameraCandidate> physicalCandidates
    ) {
        CameraCharacteristics mainRef = mainCandidate.characteristics;
        float targetMainFocal = readPrimaryFocalLengthMm(mainCandidate.characteristics);
        float bestDiff = Float.MAX_VALUE;
        for (int i = 0; i < physicalCandidates.size(); i++) {
            CameraCharacteristics physChars = physicalCandidates.get(i).characteristics;
            float physFocal = readPrimaryFocalLengthMm(physChars);
            if (targetMainFocal > 0f && physFocal > 0f) {
                float diff = Math.abs(physFocal - targetMainFocal);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    mainRef = physChars;
                }
            }
        }
        return mainRef;
    }

    @Nullable
    private static String findMatchingPhysicalMainId(
            @NonNull CameraCandidate mainCandidate,
            @NonNull ArrayList<CameraCandidate> physicalCandidates
    ) {
        float targetMainFocal = readPrimaryFocalLengthMm(mainCandidate.characteristics);
        float bestDiff = Float.MAX_VALUE;
        String bestId = null;
        for (int i = 0; i < physicalCandidates.size(); i++) {
            CameraCandidate candidate = physicalCandidates.get(i);
            float physFocal = readPrimaryFocalLengthMm(candidate.characteristics);
            if (targetMainFocal > 0f && physFocal > 0f) {
                float diff = Math.abs(physFocal - targetMainFocal);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    bestId = candidate.id;
                }
            }
        }
        return bestId;
    }

    private static float readMinFocusDistanceDiopters(@NonNull CameraCharacteristics cc) {
        Float dist = cc.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
        return dist == null ? 0f : Math.max(0f, dist);
    }

    private static long readActivePixelCount(@NonNull CameraCharacteristics cc) {
        Rect activeArray = cc.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        if (activeArray == null || activeArray.width() <= 0 || activeArray.height() <= 0) {
            return 0L;
        }
        return (long) activeArray.width() * (long) activeArray.height();
    }

    private static boolean hasMacroAfMode(@Nullable CameraCharacteristics cc) {
        if (cc == null) return false;
        int[] modes = cc.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        return contains(modes, android.hardware.camera2.CameraMetadata.CONTROL_AF_MODE_MACRO);
    }

    private static boolean isBackwardCompatible(@NonNull CameraCharacteristics cc) {
        int[] caps = cc.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
        if (caps == null) return true;
        return contains(caps, CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE);
    }

    private static boolean isAeLockSupported(@Nullable CameraCharacteristics cameraCharacteristics) {
        return cameraCharacteristics != null
                && Boolean.TRUE.equals(cameraCharacteristics.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE));
    }

    private float readHardwareMaximumZoomRatio(
            @NonNull CameraCharacteristics cameraCharacteristics,
            boolean frontFacing
    ) {
        Float controlMax = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Range<Float> range = cameraCharacteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
            if (range != null) controlMax = range.getUpper();
        }
        Float scalerMax = cameraCharacteristics.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
        return RoundVideoZoomMath.resolveHardwareMaxZoom(
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R,
                controlMax,
                scalerMax,
                RoundVideoZoomMath.getMaxZoomRatioForFacing(frontFacing)
        );
    }

    private boolean isTorchAvailable() {
        if (activeFacing != RoundVideoSession.CameraFacing.BACK) {
            return false;
        }
        if (characteristics != null && hasFlashUnit(characteristics)) {
            return true;
        }
        return activePhysicalCameraId != null
                && backSelection != null
                && hasFlashUnit(backSelection.characteristics);
    }

    private boolean isCameraTimestampRealtime() {
        return isCameraTimestampRealtime(characteristics);
    }

    private static boolean isCameraTimestampRealtime(
            @Nullable CameraCharacteristics cameraCharacteristics
    ) {
        if (cameraCharacteristics == null) return false;
        Integer source = cameraCharacteristics.get(
                CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE
        );
        return source != null
                && source == CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME;
    }

    private static boolean isPreferredCameraCandidate(
            @NonNull CameraCandidate candidate,
            @NonNull CameraCandidate current,
            @NonNull RoundVideoSession.CameraFacing facing
    ) {
        if (facing != RoundVideoSession.CameraFacing.BACK) {
            return false;
        }
        boolean candidateFlash = hasFlashUnit(candidate.characteristics);
        boolean currentFlash = hasFlashUnit(current.characteristics);
        if (candidateFlash != currentFlash) {
            return candidateFlash;
        }
        float currentFocal = readPrimaryFocalLengthMm(current.characteristics);
        if ("0".equals(current.id) && currentFocal >= 3.0f) {
            return false;
        }
        float candidateFocal = readPrimaryFocalLengthMm(candidate.characteristics);
        return currentFocal > 0f && currentFocal < 3.0f
                && candidateFocal >= 3.0f && candidateFocal <= 10.5f;
    }

    private static boolean hasFlashUnit(@NonNull CameraCharacteristics characteristics) {
        return Boolean.TRUE.equals(
                characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)
        );
    }

    @NonNull
    private CameraInfo buildCameraInfo() {
        float[] evBounds = readExposureEvBounds(characteristics);
        boolean frontFacing = activeFacing == RoundVideoSession.CameraFacing.FRONT;
        return new CameraInfo(
                activeFacing,
                activeCameraResolution,
                activeFrameRate,
                recordingSize,
                minimumZoomRatio,
                maximumZoomRatio,
                RoundVideoZoomMath.getMaxZoomRatioForFacing(frontFacing),
                hardwareMaximumZoomRatio,
                isTorchAvailable(),
                isTapToFocusSupported(characteristics),
                isExposureSupported(characteristics),
                evBounds[0],
                evBounds[1],
                !frontFacing && backMacroSupported,
                !frontFacing && activeBackMacro,
                !frontFacing && backMacroSelection != null && backMacroSelection.macroDedicated
        );
    }

    private void setContinuousVideoAf(@NonNull CaptureRequest.Builder builder) {
        setContinuousVideoAf(builder, characteristics);
    }

    private void setContinuousVideoAf(
            @NonNull CaptureRequest.Builder builder,
            @Nullable CameraCharacteristics cameraCharacteristics
    ) {
        int[] modes = cameraCharacteristics == null
                ? null
                : cameraCharacteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        int afMode = RoundVideoFocusMath.chooseContinuousAfMode(modes, activeBackMacro);
        if (afMode >= 0) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, afMode);
        }
    }

    private static boolean isExposureSupported(@Nullable CameraCharacteristics cc) {
        if (cc == null) return false;
        Range<Integer> range = cc.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
        android.util.Rational step = cc.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
        return range != null && step != null
                && RoundVideoFocusMath.isExposureCompensationSupported(range.getLower(), range.getUpper(), step.floatValue());
    }

    @NonNull
    private static float[] readExposureEvBounds(@Nullable CameraCharacteristics cc) {
        if (cc == null) return new float[]{0f, 0f};
        Range<Integer> range = cc.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
        android.util.Rational step = cc.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
        if (range == null || step == null) return new float[]{0f, 0f};
        return RoundVideoFocusMath.computeExposureEvBounds(range.getLower(), range.getUpper(), step.floatValue());
    }

    private static int clampExposureIndex(int index, @Nullable CameraCharacteristics cc) {
        if (cc == null) return 0;
        Range<Integer> range = cc.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
        if (range == null) return 0;
        return Math.max(range.getLower(), Math.min(range.getUpper(), index));
    }

    private boolean hasActiveManualExposure() {
        return Math.abs(exposureNormalized) > 0.01f || exposureCompensationIndex != 0;
    }

    private void resetExposureState(boolean notifyCallback) {
        Handler handler = cameraHandler;
        if (handler != null) {
            handler.removeCallbacks(exposureRelockRunnable);
        }
        boolean changed = exposureCompensationIndex != 0
                || Math.abs(exposureNormalized) > 0.001f
                || exposureDragging
                || exposurePendingRelock;
        exposureNormalized = 0f;
        exposureCompensationIndex = 0;
        exposureDragging = false;
        exposurePendingRelock = false;
        if (notifyCallback && changed) {
            callback.onExposureChanged(0f, 0f);
        }
    }

    private void applyExposureNormalized(float normalized, boolean userDragging) {
        CameraCharacteristics cc = characteristics;
        if (!active || stopping || switchingCamera || !isExposureSupported(cc)) {
            return;
        }
        Range<Integer> range = cc.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
        android.util.Rational step = cc.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
        if (range == null || step == null) return;
        float stepEv = step.floatValue();
        int newIndex = RoundVideoFocusMath.normalizedToCompensationIndex(
                normalized,
                range.getLower(),
                range.getUpper(),
                stepEv
        );
        float newEv = RoundVideoFocusMath.compensationIndexToEv(newIndex, stepEv);
        boolean wasDragging = exposureDragging;
        exposureNormalized = normalized;
        exposureCompensationIndex = newIndex;
        exposureDragging = userDragging;

        Handler handler = cameraHandler;
        if (handler != null) {
            handler.removeCallbacks(exposureRelockRunnable);
            if (userDragging || Math.abs(normalized) > 0.02f) {
                handler.removeCallbacks(tapFocusResetRunnable);
            } else if (tapFocusActive && !tapFocusPermanentLock) {
                handler.postDelayed(tapFocusResetRunnable, TAP_FOCUS_HOLD_TIMEOUT_MS);
            }
            if (tapFocusPermanentLock && tapFocusAeLocked && !userDragging && isAeLockSupported(cc)) {
                exposurePendingRelock = true;
                handler.postDelayed(exposureRelockRunnable, EXPOSURE_RELOCK_DELAY_MS);
            } else if (userDragging) {
                exposurePendingRelock = false;
            }
        }
        if (captureSession != null && (userDragging || wasDragging || exposureCompensationIndex != 0 || Math.abs(normalized) < 0.02f)) {
            applyRepeatingRequest(true);
        }
        callback.onExposureChanged(exposureNormalized, newEv);
    }

    private void relockExposureIfPending() {
        exposurePendingRelock = false;
        if (!active || stopping || switchingCamera || !tapFocusActive
                || !tapFocusPermanentLock || !tapFocusAeLocked || exposureDragging) {
            return;
        }
        applyRepeatingRequest(true);
    }

    private void triggerTapToFocus(float nx, float ny, boolean permanentLock) {
        CameraCaptureSession session = captureSession;
        CameraDevice device = cameraDevice;
        Surface surface = recordingSurface;
        CameraCharacteristics cameraCharacteristics = characteristics;
        Size streamSize = recordingSize;
        Handler handler = cameraHandler;
        if (!active || stopping || switchingCamera
                || session == null || device == null || surface == null
                || cameraCharacteristics == null || streamSize == null || handler == null) {
            return;
        }
        if (!isTapToFocusSupported(cameraCharacteristics)) {
            return;
        }
        Rect activeArray = cameraCharacteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        if (activeArray == null || activeArray.width() <= 0 || activeArray.height() <= 0) {
            return;
        }
        Integer sensorOrientation = cameraCharacteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
        int sensorOrientationDegrees = sensorOrientation == null ? 0 : sensorOrientation;
        int displayRotation = displayRotationDegrees();
        boolean frontFacing = activeFacing == RoundVideoSession.CameraFacing.FRONT;
        boolean usesControlZoom = usesControlZoomRatio(cameraCharacteristics);
        float hwZoom = usesControlZoom
                ? clamp(lastAppliedHardwareZoomRatio, 0.25f, 20f)
                : Math.max(1f, lastAppliedHardwareZoomRatio);
        float digitalZoom = Math.max(1f, computeCurrentDigitalZoomRatio());
        MeteringRectangle afRect = RoundVideoFocusMath.createMeteringRectangle(
                nx,
                ny,
                displayRotation,
                sensorOrientationDegrees,
                frontFacing,
                streamSize.getWidth(),
                streamSize.getHeight(),
                sourceCropSize,
                activeArray,
                hwZoom,
                usesControlZoom,
                digitalZoom,
                RoundVideoFocusMath.DEFAULT_AF_BOX_FRACTION
        );
        if (afRect == null) {
            return;
        }
        MeteringRectangle[] afRegions = new MeteringRectangle[]{afRect};
        Integer maxAeRegions = cameraCharacteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE);
        MeteringRectangle[] aeRegions = null;
        if (maxAeRegions != null && maxAeRegions > 0) {
            MeteringRectangle aeRect = RoundVideoFocusMath.createMeteringRectangle(
                    nx,
                    ny,
                    displayRotation,
                    sensorOrientationDegrees,
                    frontFacing,
                    streamSize.getWidth(),
                    streamSize.getHeight(),
                    sourceCropSize,
                    activeArray,
                    hwZoom,
                    usesControlZoom,
                    digitalZoom,
                    RoundVideoFocusMath.DEFAULT_AE_BOX_FRACTION
            );
            if (aeRect != null) {
                aeRegions = new MeteringRectangle[]{aeRect};
            }
        }

        boolean wasActive = tapFocusActive;
        int generation = ++tapFocusGeneration;
        handler.removeCallbacks(tapFocusResetRunnable);
        resetExposureState(true);
        tapFocusActive = true;
        tapFocusPermanentLock = permanentLock;
        tapFocusAeLocked = permanentLock && isAeLockSupported(cameraCharacteristics);
        tapFocusAfRegions = afRegions;
        tapFocusAeRegions = aeRegions;
        tapFocusCompletionPending = true;
        tapFocusStartFrameNumber = -1L;
        tapFocusNx = nx;
        tapFocusNy = ny;

        try {
            CameraSelection selection = captureSelection();
            if (wasActive) {
                submitTapFocusCancelIfPossible();
            }
            int tapAfMode = RoundVideoFocusMath.chooseTapAfMode(
                    cameraCharacteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES),
                    activeBackMacro
            );
            CaptureRequest.Builder focusRepeating = createRepeatingRequestBuilder(
                    device,
                    surface,
                    selection,
                    true,
                    false,
                    torchVerificationPending
            );
            focusRepeating.set(CaptureRequest.CONTROL_AF_MODE, tapAfMode);
            focusRepeating.set(CaptureRequest.CONTROL_AF_REGIONS, afRegions);
            if (aeRegions != null) {
                focusRepeating.set(CaptureRequest.CONTROL_AE_REGIONS, aeRegions);
            }
            if (tapFocusAeLocked) {
                focusRepeating.set(CaptureRequest.CONTROL_AE_LOCK, Boolean.TRUE);
            } else if (isAeLockSupported(cameraCharacteristics)) {
                focusRepeating.set(CaptureRequest.CONTROL_AE_LOCK, Boolean.FALSE);
            }
            focusRepeating.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
            repeatingBuilder = focusRepeating;
            submitRepeatingRequest();

            CaptureRequest.Builder triggerBuilder = createRepeatingRequestBuilder(
                    device,
                    surface,
                    selection,
                    true,
                    false,
                    false
            );
            triggerBuilder.set(CaptureRequest.CONTROL_AF_MODE, tapAfMode);
            triggerBuilder.set(CaptureRequest.CONTROL_AF_REGIONS, afRegions);
            if (aeRegions != null) {
                triggerBuilder.set(CaptureRequest.CONTROL_AE_REGIONS, aeRegions);
            }
            if (tapFocusAeLocked) {
                triggerBuilder.set(CaptureRequest.CONTROL_AE_LOCK, Boolean.TRUE);
            }
            triggerBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START);
            triggerBuilder.setTag(new TapFocusTriggerTag(generation));
            session.capture(triggerBuilder.build(), captureCallback, handler);
            if (!permanentLock) {
                handler.postDelayed(tapFocusResetRunnable, TAP_FOCUS_HOLD_TIMEOUT_MS);
            }
            callback.onFocusLockChanged(permanentLock, nx, ny);
            diagnostics.log("tap-to-focus triggered: nx=" + nx
                    + ", ny=" + ny
                    + ", permanentLock=" + permanentLock
                    + ", aeLock=" + tapFocusAeLocked
                    + ", rect=" + afRect.getRect()
                    + ", generation=" + generation);
        } catch (CameraAccessException | IllegalArgumentException | IllegalStateException e) {
            diagnostics.log("tap-to-focus request rejected: " + e);
            resetTapFocusState();
        }
    }

    private void resetTapFocusIfCurrent(int generation) {
        if (!active || stopping || switchingCamera || !tapFocusActive
                || tapFocusPermanentLock || generation != tapFocusGeneration) {
            return;
        }
        if (exposureDragging) {
            return;
        }
        if (hasActiveManualExposure()) {
            // Release single-shot AF back to continuous video tracking while preserving
            // user exposure compensation & AE metering region for the rest of the clip.
            submitTapFocusCancelIfPossible();
            tapFocusCompletionPending = false;
            tapFocusAfRegions = null;
            applyRepeatingRequest(true);
            return;
        }
        submitTapFocusCancelIfPossible();
        resetTapFocusState();
        applyRepeatingRequest();
    }

    private void resetTapFocusState() {
        Handler handler = cameraHandler;
        if (handler != null) {
            handler.removeCallbacks(tapFocusResetRunnable);
        }
        boolean wasPermanentLock = tapFocusPermanentLock;
        float prevNx = tapFocusNx;
        float prevNy = tapFocusNy;
        tapFocusGeneration++;
        tapFocusActive = false;
        tapFocusPermanentLock = false;
        tapFocusAeLocked = false;
        tapFocusAfRegions = null;
        tapFocusAeRegions = null;
        tapFocusCompletionPending = false;
        tapFocusStartFrameNumber = -1L;
        if (wasPermanentLock) {
            callback.onFocusLockChanged(false, prevNx, prevNy);
        }
    }

    private void submitTapFocusCancelIfPossible() {
        CameraCaptureSession session = captureSession;
        CameraDevice device = cameraDevice;
        Surface surface = recordingSurface;
        Handler handler = cameraHandler;
        if (!active || session == null || device == null || surface == null || handler == null) {
            return;
        }
        try {
            CaptureRequest.Builder cancelBuilder = createRepeatingRequestBuilder(
                    device,
                    surface,
                    captureSelection(),
                    true,
                    false,
                    false
            );
            cancelBuilder.set(
                    CaptureRequest.CONTROL_AF_MODE,
                    RoundVideoFocusMath.chooseTapAfMode(
                            characteristics == null ? null : characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES),
                            activeBackMacro
                    )
            );
            cancelBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL);
            if (isAeLockSupported(characteristics)) {
                cancelBuilder.set(CaptureRequest.CONTROL_AE_LOCK, Boolean.FALSE);
            }
            session.capture(cancelBuilder.build(), captureCallback, handler);
        } catch (CameraAccessException | IllegalArgumentException | IllegalStateException e) {
            diagnostics.log("tap-to-focus cancel failed: " + e);
        }
    }

    private void checkTapFocusCompletion(@NonNull TotalCaptureResult result) {
        if (!active || stopping || switchingCamera || !tapFocusActive || !tapFocusCompletionPending) {
            return;
        }
        long startFrame = tapFocusStartFrameNumber;
        if (startFrame < 0L || result.getFrameNumber() < startFrame) {
            return;
        }
        Integer afState = result.get(CaptureResult.CONTROL_AF_STATE);
        if (afState == null) {
            return;
        }
        if (afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED
                || afState == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED) {
            tapFocusCompletionPending = false;
            boolean locked = afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED;
            diagnostics.log("tap-to-focus completed: nx=" + tapFocusNx
                    + ", ny=" + tapFocusNy
                    + ", locked=" + locked
                    + ", permanentLock=" + tapFocusPermanentLock
                    + ", generation=" + tapFocusGeneration
                    + ", frame=" + result.getFrameNumber());
            callback.onTapFocusCompleted(tapFocusNx, tapFocusNy, locked, tapFocusPermanentLock);
        }
    }

    private static boolean usesControlZoomRatio(@Nullable CameraCharacteristics cameraCharacteristics) {
        if (cameraCharacteristics == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return false;
        }
        Range<Float> range = cameraCharacteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
        return range != null && (range.getUpper() > 1.01f || range.getLower() < 0.98f);
    }

    private static boolean isTapToFocusSupported(@Nullable CameraCharacteristics cameraCharacteristics) {
        if (cameraCharacteristics == null) {
            return false;
        }
        int[] afModes = cameraCharacteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        Integer maxAfRegions = cameraCharacteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF);
        Float minFocusDistance = cameraCharacteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
        return RoundVideoFocusMath.supportsTapToFocus(
                afModes,
                maxAfRegions == null ? 0 : maxAfRegions,
                minFocusDistance
        );
    }

    @NonNull
    private FrameRatePlan resolveFrameRate(
            @NonNull String id,
            @NonNull CameraCharacteristics cameraCharacteristics,
            @NonNull StreamConfigurationMap map,
            @NonNull Size[] sizes,
            @NonNull OutputPair regularPair
    ) {
        Range<Integer>[] ranges = cameraCharacteristics.get(
                CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES
        );
        if (requestedFrameRate == RoundVideoSession.FrameRate.FPS_30 || force30Fps) {
            Range<Integer> range = findBestFpsRange(ranges, 30);
            diagnostics.log("fps selection: id=" + id
                    + ", requested=" + requestedFrameRate.getValue()
                    + ", mode=REGULAR, range=" + range
                    + (force30Fps ? ", reason=session-wide fallback" : ""));
            return new FrameRatePlan(
                    RoundVideoSession.FrameRate.FPS_30,
                    range,
                    regularPair
            );
        }
        final int targetFps = requestedFrameRate.getValue();
        Range<Integer> normalRange = findBestFpsRange(ranges, targetFps);
        if (normalRange != null) {
            Size[] fastSizes = filterSizesForFrameRate(map, sizes, targetFps);
            try {
                OutputPair pair = chooseOutputPair(
                        fastSizes,
                        sensorAspectRatio(cameraCharacteristics),
                        outputResolution,
                        requestedCameraResolution
                );
                diagnostics.log("fps selection: id=" + id
                        + ", requested=" + targetFps
                        + ", mode=REGULAR, range=" + normalRange
                        + ", compatibleSizes=" + Arrays.toString(fastSizes));
                return new FrameRatePlan(
                        RoundVideoSession.FrameRate.FPS_60,
                        normalRange,
                        pair
                );
            } catch (RuntimeException e) {
                diagnostics.log("fps selection: id=" + id
                        + ", regular " + targetFps + " fps rejected: no compatible output pair"
                        + ", compatibleSizes=" + Arrays.toString(fastSizes));
            }
        } else {
            diagnostics.log("fps selection: id=" + id
                    + ", regular " + targetFps + " fps rejected: advertisedRanges="
                    + Arrays.toString(ranges));
        }

        Range<Integer> fallbackRange = findBestFpsRange(ranges, 30);
        diagnostics.log("fps selection: id=" + id
                + ", requested=" + targetFps
                + ", fallback=30, range=" + fallbackRange);
        return new FrameRatePlan(
                RoundVideoSession.FrameRate.FPS_30,
                fallbackRange,
                regularPair
        );
    }

    private static boolean supportsFrameDuration(
            @NonNull StreamConfigurationMap map,
            @NonNull Size size,
            int targetFps
    ) {
        long minimumDurationNs = map.getOutputMinFrameDuration(SurfaceTexture.class, size);
        return minimumDurationNs <= 0L || minimumDurationNs <= 1_000_000_000L / targetFps;
    }

    private static long getMinimumFrameDurationNs(
            @NonNull CameraCharacteristics cameraCharacteristics,
            @NonNull Size size
    ) {
        StreamConfigurationMap map = cameraCharacteristics.get(
                CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
        );
        if (map == null) return -1L;
        try {
            return map.getOutputMinFrameDuration(SurfaceTexture.class, size);
        } catch (RuntimeException e) {
            return -1L;
        }
    }

    private void fallbackTo30Fps(
            @NonNull String reason,
            @Nullable Exception error
    ) {
        if (recorder != null && recorder.isStarted()) {
            reportError(new IllegalStateException(
                    "Unable to apply 30 fps fallback after recording started: " + reason,
                    error
            ));
            return;
        }
        if (frameRateFallbackAttempted) {
            reportError(error != null
                    ? error
                    : new IllegalStateException("30 fps fallback session failed"));
            return;
        }
        frameRateFallbackAttempted = true;
        force30Fps = true;
        closeCaptureSession();
        OutputPair pair = regularFallbackPair;
        if (pair == null) {
            reportError(new IllegalStateException("Regular camera fallback is unavailable", error));
            return;
        }
        activeFrameRate = RoundVideoSession.FrameRate.FPS_30;
        Range<Integer>[] ranges = characteristics == null
                ? null
                : characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        activeFpsRange = findBestFpsRange(ranges, 30);
        recordingSize = pair.recording;
        sourceCropSize = pair.cropSize;
        activeCameraResolution = pair.cameraResolution;
        frontSelection = null;
        backSelection = null;
        backUltraWideSelection = null;
        backMacroSelection = null;
        backMacroSupported = false;
        activeBackMacro = false;
        requestedBackMacro = false;
        activeBackMacroDedicated = false;
        backLogicalMainPhysicalId = null;
        disableDualActive("frame-rate fallback changed stream configuration", error);
        if (glProcessor != null) {
            glProcessor.stop();
            glProcessor = null;
        }
        if (recorder != null) {
            recorder.stop();
            recorder = null;
        }
        recordingSurface = null;
        try {
            createRecordingPipeline();
        } catch (Exception pipelineError) {
            reportError(pipelineError);
            return;
        }
        resetCaptureFpsMeasurement();
        diagnostics.log("60 fps fallback: reason=" + reason
                + (error == null ? "" : ", error=" + error)
                + ", recording=" + recordingSize
                + ", crop=" + sourceCropSize
                + ", fpsRange=" + activeFpsRange);
        Handler handler = cameraHandler;
        if (active && handler != null) handler.post(this::createCaptureSession);
    }

    /**
     * Picks the AE target range for the requested frame rate. A range topping out at the target
     * that may drop to half of it is preferred, so auto exposure lengthens the exposure in low
     * light instead of underexposing at a locked rate, without dropping to a choppy rate like
     * 8 fps of [8,30]. Weak front sensors often advertise only [10,30]-like ranges besides a
     * locked [30,30], so at 30 fps a range dropping lower is accepted next, the one with the
     * highest lower bound. The narrowest range containing the target is only the fallback.
     */
    @Nullable
    private static Range<Integer> findBestFpsRange(
            @Nullable Range<Integer>[] ranges,
            int targetFps
    ) {
        if (ranges == null) return null;
        int minimumFps = targetFps / 2;
        Range<Integer> variable = null;
        Range<Integer> lowVariable = null;
        Range<Integer> narrowest = null;
        for (Range<Integer> range : ranges) {
            if (!range.contains(targetFps)) continue;
            if (range.getUpper() == targetFps
                    && range.getLower() >= minimumFps
                    && (variable == null || range.getLower() < variable.getLower())) {
                variable = range;
            }
            if (targetFps <= 30
                    && range.getUpper() == targetFps
                    && range.getLower() < minimumFps
                    && (lowVariable == null || range.getLower() > lowVariable.getLower())) {
                lowVariable = range;
            }
            if (narrowest == null
                    || range.getLower() > narrowest.getLower()
                    || range.getLower().equals(narrowest.getLower())
                    && range.getUpper() < narrowest.getUpper()) {
                narrowest = range;
            }
        }
        if (variable != null) return variable;
        return lowVariable != null ? lowVariable : narrowest;
    }

    @NonNull
    private static Size[] filterSizesForFrameRate(
            @NonNull StreamConfigurationMap map,
            @NonNull Size[] sizes,
            int targetFps
    ) {
        ArrayList<Size> result = new ArrayList<>(sizes.length);
        for (Size size : sizes) {
            if (supportsFrameDuration(map, size, targetFps)) result.add(size);
        }
        return result.toArray(new Size[0]);
    }

    private void resetCaptureFpsMeasurement() {
        captureFpsFirstTimestampNs = 0L;
        captureFpsLastTimestampNs = 0L;
        captureFrames = 0L;
        captureLastCallbackNs = 0L;
        captureSensorIntervalCount = 0L;
        captureSensorIntervalTotalNs = 0L;
        captureSensorIntervalSquaredTotalNs = 0d;
        captureSensorIntervalMinimumNs = 0L;
        captureSensorIntervalMaximumNs = 0L;
        captureSensorGapsOver50Ms = 0L;
        captureSensorGapsOver100Ms = 0L;
        captureCallbackIntervalCount = 0L;
        captureCallbackIntervalTotalNs = 0L;
        captureCallbackIntervalMaximumNs = 0L;
    }

    private static float averageMs(long totalNs, long count) {
        return count == 0L ? 0f : totalNs / (float) count / 1_000_000f;
    }

    private static float nanosToMs(long valueNs) {
        return valueNs / 1_000_000f;
    }

    private static float standardDeviationMs(long totalNs, double squaredTotalNs, long count) {
        if (count == 0L) return 0f;
        double averageNs = totalNs / (double) count;
        double varianceNs = Math.max(0d, squaredTotalNs / count - averageNs * averageNs);
        return (float) (Math.sqrt(varianceNs) / 1_000_000d);
    }

    private void updatePreviewTransform() {
        if (!previewTransformEnabled) return;
        // The GL processor renders the preview already cropped and oriented.
        previewView.setTransform(new Matrix());
        int rotation = displayRotationDegrees();
        if (rotation != appliedDisplayRotation) postToCameraThread(this::applyDisplayRotation);
    }

    /** Rotation of the display from the device's natural orientation, in degrees. */
    private int displayRotationDegrees() {
        Display display = previewView.getDisplay();
        if (display == null) return 0;
        switch (display.getRotation()) {
            case Surface.ROTATION_90:
                return 90;
            case Surface.ROTATION_180:
                return 180;
            case Surface.ROTATION_270:
                return 270;
            default:
                return 0;
        }
    }

    private void applyDisplayRotation() {
        int rotation = displayRotationDegrees();
        if (rotation == appliedDisplayRotation || glProcessor == null) return;
        appliedDisplayRotation = rotation;
        glProcessor.setDisplayRotation(rotation);
        diagnostics.log("display rotation applied: degrees=" + rotation);
    }

    private void closeCameraAndSurfaces() {
        cancelCommonStartWait();
        Handler handler = cameraHandler;
        if (handler != null) {
            handler.removeCallbacks(applyZoomRunnable);
            handler.removeCallbacks(deferredZoomRepeatRunnable);
            handler.removeCallbacks(firstFrameTimeoutRunnable);
        }
        switchingCamera = false;
        switchingBackLens = false;
        pendingZoomUpdate = false;
        afterClose = AfterClose.NONE;
        // Opens still in flight are superseded: their devices are closed when they arrive.
        mainOpenRequest = null;
        warmOpenRequest = null;
        previewTransformEnabled = false;
        notifySwitchCompletion = false;
        awaitingSwitchPreviewFrame = false;
        repeatingBuilder = null;
        torchVerificationPending = false;
        pendingWarmSwitchFacing = null;
        closeCaptureSession();
        closeWarmCaptureSession();
        cameraDevice = null;
        warmCameraDevice = null;
        warmCameraSelection = null;
        if (!ownedDevices.isEmpty()) {
            cameraCloseRequestedNs = SystemClock.elapsedRealtimeNanos();
            diagnostics.log("closing camera devices: count=" + ownedDevices.size());
            for (CameraDevice device : new ArrayList<>(ownedDevices)) {
                closeDevice(device, AfterClose.NONE);
            }
        }
        if (glProcessor != null) {
            glProcessor.stop();
            glProcessor = null;
        }
        if (previewSurface != null) {
            previewSurface.release();
            previewSurface = null;
        }
        recordingSurface = null;
        secondaryRecordingSurface = null;
        dualActiveMode = false;
        activeDualSessionConfigured = false;
        warmDualSessionConfigured = false;
        activeInputSecondary = false;
    }

    private void closeCaptureSession() {
        resetTapFocusState();
        if (captureSession != null) {
            captureSession.close();
            captureSession = null;
        }
        repeatingBuilder = null;
    }

    private void closeWarmCaptureSession() {
        if (warmCaptureSession != null) {
            warmCaptureSession.close();
            warmCaptureSession = null;
        }
        warmRepeatingBuilder = null;
        warmDualSessionConfigured = false;
    }

    private void reportError(@NonNull Exception error) {
        diagnostics.error("camera error", error);
        callback.onError(error);
    }

    /**
     * Losing the camera after recording started, for example on eviction when the host goes to
     * the background, ends only the active segment so the recorded part can still be previewed.
     */
    private void reportCameraLoss(@NonNull Exception error) {
        if (recorder == null || !recorder.isStarted()) {
            reportError(error);
            return;
        }
        diagnostics.error("camera lost while recording", error);
        callback.onSegmentInterrupted(error);
    }

    private void logCameraConfigurationOnce(
            @NonNull RoundVideoSession.CameraFacing facing,
            @NonNull String id,
            @NonNull CameraCharacteristics cameraCharacteristics,
            @NonNull Size[] sizes
    ) {
        if (facing == RoundVideoSession.CameraFacing.FRONT) {
            if (frontConfigurationLogged) return;
            frontConfigurationLogged = true;
        } else {
            if (backConfigurationLogged) return;
            backConfigurationLogged = true;
        }
        Integer hardwareLevel = cameraCharacteristics.get(
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL
        );
        Integer sensorOrientation = cameraCharacteristics.get(
                CameraCharacteristics.SENSOR_ORIENTATION
        );
        Range<Integer>[] fpsRanges = cameraCharacteristics.get(
                CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES
        );
        int[] aeModes = cameraCharacteristics.get(
                CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES
        );
        Boolean flashAvailable = cameraCharacteristics.get(
                CameraCharacteristics.FLASH_INFO_AVAILABLE
        );
        Rect activeArray = cameraCharacteristics.get(
                CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE
        );
        diagnostics.log("camera capabilities: id=" + id
                + ", facing=" + facing
                + ", hardwareLevel=" + hardwareLevelName(hardwareLevel)
                + ", sensorOrientation=" + sensorOrientation
                + ", activeArray=" + activeArray
                + ", flashAvailable=" + flashAvailable
                + ", aeModes=" + Arrays.toString(aeModes)
                + ", fpsRanges=" + Arrays.toString(fpsRanges)
                + ", outputSizes=" + Arrays.toString(sizes));
    }

    @NonNull
    private static String hardwareLevelName(@Nullable Integer level) {
        if (level == null) return "unknown";
        if (level == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY) return "LEGACY";
        if (level == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED) return "LIMITED";
        if (level == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL) return "FULL";
        if (level == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3) return "LEVEL_3";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                && level == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL) {
            return "EXTERNAL";
        }
        return String.valueOf(level);
    }

    @NonNull
    private static String cameraErrorName(int error) {
        switch (error) {
            case CameraDevice.StateCallback.ERROR_CAMERA_IN_USE:
                return "CAMERA_IN_USE";
            case CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE:
                return "MAX_CAMERAS_IN_USE";
            case CameraDevice.StateCallback.ERROR_CAMERA_DISABLED:
                return "CAMERA_DISABLED";
            case CameraDevice.StateCallback.ERROR_CAMERA_DEVICE:
                return "CAMERA_DEVICE";
            case CameraDevice.StateCallback.ERROR_CAMERA_SERVICE:
                return "CAMERA_SERVICE";
            default:
                return "UNKNOWN";
        }
    }

    private static long elapsedMs(long startedNs) {
        return startedNs == 0
                ? -1
                : (SystemClock.elapsedRealtimeNanos() - startedNs) / 1_000_000L;
    }

    /**
     * Picks the single camera stream the GL processor crops the square from. Within a tier every
     * size whose short side fits the crop is a candidate; the one whose centre square keeps the
     * widest field of view wins. A stream wider than the sensor (16:9 off a 4:3 sensor) loses
     * rows top and bottom, and a short side above the crop loses the oversize, so a 4:3 or square
     * stream whose short side equals the crop keeps the whole sensor height, like the old
     * recorder did. Ties go to the smaller stream.
     */
    @NonNull
    private static OutputPair chooseOutputPair(
            @NonNull Size[] sizes,
            float sensorAspectRatio,
            @NonNull RoundVideoSession.OutputResolution outputResolution,
            @NonNull RoundVideoSession.CameraResolution requestedResolution
    ) {
        int preferredCrop = getSourceCropSize(outputResolution, requestedResolution);
        OutputPair preferred = chooseTierPair(
                sizes,
                sensorAspectRatio,
                preferredCrop,
                requestedResolution
        );
        if (preferred != null) return preferred;

        if (outputResolution == RoundVideoSession.OutputResolution.P360
                && requestedResolution == RoundVideoSession.CameraResolution.MEDIUM) {
            OutputPair mediumFallback = chooseTierPair(
                    sizes,
                    sensorAspectRatio,
                    480,
                    RoundVideoSession.CameraResolution.MEDIUM
            );
            if (mediumFallback != null) return mediumFallback;
        }

        int lowCrop = outputResolution.getSize();
        if (requestedResolution != RoundVideoSession.CameraResolution.LOW) {
            OutputPair low = chooseTierPair(
                    sizes,
                    sensorAspectRatio,
                    lowCrop,
                    RoundVideoSession.CameraResolution.LOW
            );
            if (low != null) return low;
        }

        Size recording = chooseFallbackRecordingSize(sizes, outputResolution.getSize());
        int cropSize = Math.min(shortSide(recording), MAXIMUM_SOURCE_SHORT_SIDE);
        return new OutputPair(
                recording,
                RoundVideoSession.CameraResolution.LOW,
                cropSize
        );
    }

    @Nullable
    private static OutputPair chooseTierPair(
            @NonNull Size[] sizes,
            float sensorAspectRatio,
            int cropSize,
            @NonNull RoundVideoSession.CameraResolution resolution
    ) {
        OutputPair best = null;
        float bestCoverage = 0f;
        for (Size recording : sizes) {
            if (!isValidTierSize(recording, cropSize)) continue;
            float coverage = squareFieldCoverage(recording, cropSize, sensorAspectRatio);
            if (best == null
                    || coverage > bestCoverage
                    || coverage == bestCoverage && area(recording) < area(best.recording)) {
                best = new OutputPair(recording, resolution, cropSize);
                bestCoverage = coverage;
            }
        }
        return best;
    }

    /**
     * Fraction of the sensor's short side that the centre {@code cropSize} square of
     * {@code stream} covers. Camera2 crops a stream to its own aspect ratio inside the crop
     * region, so a stream wider than the sensor keeps only {@code sensorAspect / streamAspect}
     * of the sensor height; a narrower or square stream keeps all of it.
     */
    private static float squareFieldCoverage(
            @NonNull Size stream,
            int cropSize,
            float sensorAspectRatio
    ) {
        float streamAspect = Math.max(stream.getWidth(), stream.getHeight())
                / (float) shortSide(stream);
        float heightFraction = Math.min(1f, sensorAspectRatio / streamAspect);
        return heightFraction * cropSize / shortSide(stream);
    }

    /** Long side over short side of the active sensor area; 4:3 when unknown. */
    private static float sensorAspectRatio(@Nullable CameraCharacteristics cameraCharacteristics) {
        Rect activeArray = cameraCharacteristics == null
                ? null
                : cameraCharacteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        if (activeArray == null || activeArray.width() <= 0 || activeArray.height() <= 0) {
            return 4f / 3f;
        }
        return Math.max(activeArray.width(), activeArray.height())
                / (float) Math.min(activeArray.width(), activeArray.height());
    }

    @NonNull
    private static Size chooseFallbackRecordingSize(@NonNull Size[] sizes, int outputSize) {
        Size best = null;
        for (Size size : sizes) {
            if (!isWithinAbsoluteLimit(size) || shortSide(size) < outputSize) continue;
            if (best == null || area(size) < area(best)) best = size;
        }
        if (best != null) return best;
        for (Size size : sizes) {
            if (!isWithinAbsoluteLimit(size)) continue;
            if (best == null
                    || shortSide(size) > shortSide(best)
                    || shortSide(size) == shortSide(best) && area(size) < area(best)) {
                best = size;
            }
        }
        if (best != null) return best;
        throw new IllegalStateException("Camera has no output at or below the bandwidth cap");
    }

    private static int getSourceCropSize(
            @NonNull RoundVideoSession.OutputResolution outputResolution,
            @NonNull RoundVideoSession.CameraResolution cameraResolution
    ) {
        if (cameraResolution == RoundVideoSession.CameraResolution.LOW) {
            return outputResolution.getSize();
        }
        if (outputResolution == RoundVideoSession.OutputResolution.P480) {
            return cameraResolution == RoundVideoSession.CameraResolution.HIGH ? 960 : 720;
        }
        return cameraResolution == RoundVideoSession.CameraResolution.HIGH ? 720 : 540;
    }

    private static boolean isValidTierSize(@NonNull Size size, int cropSize) {
        int maximumShortSide = cropSize
                + cropSize * MAXIMUM_CROP_OVERSIZE_PERCENT / 100;
        int maximumLongSide = Math.min(MAXIMUM_SOURCE_LONG_SIDE, cropSize * 2);
        int shortSide = shortSide(size);
        int longSide = Math.max(size.getWidth(), size.getHeight());
        return shortSide >= cropSize
                && shortSide <= maximumShortSide
                && longSide <= maximumLongSide;
    }

    private static boolean isWithinAbsoluteLimit(@NonNull Size size) {
        return shortSide(size) <= MAXIMUM_SOURCE_SHORT_SIDE
                && Math.max(size.getWidth(), size.getHeight()) <= MAXIMUM_SOURCE_LONG_SIDE;
    }

    private static int shortSide(Size size) {
        return Math.min(size.getWidth(), size.getHeight());
    }

    private static long area(Size size) {
        return (long) size.getWidth() * size.getHeight();
    }

    private static boolean contains(@Nullable int[] values, int target) {
        if (values == null) return false;
        for (int value : values) if (value == target) return true;
        return false;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static final class FrameRatePlan {
        final RoundVideoSession.FrameRate frameRate;
        final Range<Integer> fpsRange;
        final OutputPair outputPair;

        FrameRatePlan(
                @NonNull RoundVideoSession.FrameRate frameRate,
                @Nullable Range<Integer> fpsRange,
                @NonNull OutputPair outputPair
        ) {
            this.frameRate = frameRate;
            this.fpsRange = fpsRange;
            this.outputPair = outputPair;
        }
    }

    private static final class CameraCandidate {
        final String id;
        final CameraCharacteristics characteristics;
        final Size[] sizes;
        final OutputPair regularPair;
        final FrameRatePlan frameRatePlan;

        CameraCandidate(
                @NonNull String id,
                @NonNull CameraCharacteristics characteristics,
                @NonNull Size[] sizes,
                @NonNull OutputPair regularPair,
                @NonNull FrameRatePlan frameRatePlan
        ) {
            this.id = id;
            this.characteristics = characteristics;
            this.sizes = sizes;
            this.regularPair = regularPair;
            this.frameRatePlan = frameRatePlan;
        }
    }

    private static final class OutputPair {
        final Size recording;
        final RoundVideoSession.CameraResolution cameraResolution;
        final int cropSize;

        OutputPair(
                Size recording,
                RoundVideoSession.CameraResolution cameraResolution,
                int cropSize
        ) {
            this.recording = recording;
            this.cameraResolution = cameraResolution;
            this.cropSize = cropSize;
        }
    }

    private static final class TapFocusTriggerTag {
        final int generation;

        TapFocusTriggerTag(int generation) {
            this.generation = generation;
        }
    }
}
