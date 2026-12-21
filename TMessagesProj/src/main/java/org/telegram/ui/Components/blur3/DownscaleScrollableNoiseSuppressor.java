package org.telegram.ui.Components.blur3;

import static org.telegram.messenger.AndroidUtilities.dpf2;

import android.graphics.Canvas;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.utils.RenderNodeEffects;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.blur3.capture.IBlur3Capture;
import org.telegram.utils.glass.GlassEngine;
import org.telegram.utils.glass.GlassPowerController;
import org.telegram.utils.glass.GlassSettings;
import org.telegram.utils.glass.positions.GlassPositionsArray;

import java.util.ArrayList;
import java.util.List;

@RequiresApi(api = Build.VERSION_CODES.S)
public class DownscaleScrollableNoiseSuppressor {
    public boolean isLiquidGlassEnabled;
    private int lastGlassSettingsGeneration = -1;
    public final boolean allowNoiseSuppress;
    private final boolean simpleMode;
    private int k;
    private boolean frostedRequired = true;
    private boolean resultNodesUsed = false;
    private boolean resultNodesDirty = true;
    private int lastUpdatedCount;

    public DownscaleScrollableNoiseSuppressor() {
        this(true, false);
    }

    public DownscaleScrollableNoiseSuppressor(boolean simple, boolean allowNoiseSuppress) {
        final GlassSettings gs = GlassEngine.getCurrentGlassSettings();
        isLiquidGlassEnabled = gs.isLiquidGlassEnabled;
        lastGlassSettingsGeneration = GlassEngine.getGlassSettingsGenerationId();
        simpleMode = simple;
        this.allowNoiseSuppress = allowNoiseSuppress;
        k = GlassPowerController.getNoiseSuppressorCaptureDivisor(allowNoiseSuppress, isLiquidGlassEnabled);

        resultRenderNodes = new RenderNode[(isLiquidGlassEnabled || !simpleMode) ? 2 : 1];
        for (int a = 0; a < resultRenderNodes.length; a++) {
            resultRenderNodes[a] = new RenderNode(null);
        }
    }

    public void setFrostedRequired(boolean required) {
        if (this.frostedRequired != required) {
            this.frostedRequired = required;
            if (required) {
                lastHash = 0;
                resultNodesDirty = true;
            }
        }
    }

    public int getLastUpdatedCount() {
        return lastUpdatedCount;
    }

    private void syncGlassSettings() {
        final GlassSettings gs = GlassEngine.getCurrentGlassSettings();
        final int gen = GlassEngine.getGlassSettingsGenerationId();
        if (lastGlassSettingsGeneration != gen || isLiquidGlassEnabled != gs.isLiquidGlassEnabled) {
            lastGlassSettingsGeneration = gen;
            isLiquidGlassEnabled = gs.isLiquidGlassEnabled;
            k = GlassPowerController.getNoiseSuppressorCaptureDivisor(allowNoiseSuppress, isLiquidGlassEnabled);
            if ((isLiquidGlassEnabled || !simpleMode) && resultRenderNodes.length < 2) {
                resultRenderNodes = new RenderNode[] {
                    resultRenderNodes[0],
                    new RenderNode(null)
                };
            }
            for (int a = 0; a < rectRenderNodes.size(); a++) {
                final SourcePart sp = rectRenderNodes.get(a);
                sp.applyGlassEffects(gs);
                sp.lastHash = 0;
            }
            lastHash = 0;
            resultNodesDirty = true;
        }
    }

    public static final int DRAW_GLASS = -2;
    public static final int DRAW_FROSTED_GLASS = -3;
    public static final int DRAW_FROSTED_GLASS_NO_SATURATION = -4;

    public void draw(Canvas canvas, int index) {
        if (!canvas.isHardwareAccelerated()) {
            throw new IllegalStateException();
        }
        resultNodesUsed = true;
        if (index == DRAW_FROSTED_GLASS) {
            frostedRequired = true;
        }
        if (resultNodesDirty) {
            drawInline(canvas, index);
            return;
        }

        if (!isLiquidGlassEnabled && simpleMode) {
            if (!resultRenderNodes[0].hasDisplayList()) {
                drawInline(canvas, index);
                return;
            }
            canvas.drawRenderNode(resultRenderNodes[0]);
            return;
        }

        if (index == DRAW_GLASS) {
            final RenderNode target = resultRenderNodes[isLiquidGlassEnabled ? 0 : 1];
            if (!target.hasDisplayList()) {
                drawInline(canvas, index);
                return;
            }
            canvas.drawRenderNode(target);
        } else if (index == DRAW_FROSTED_GLASS_NO_SATURATION) {
            if (!resultRenderNodes[0].hasDisplayList()) {
                drawInline(canvas, index);
                return;
            }
            canvas.drawRenderNode(resultRenderNodes[0]);
        } else if (index == DRAW_FROSTED_GLASS) {
            if (isLiquidGlassEnabled && resultRenderNodes.length > 1 && !resultRenderNodes[1].hasDisplayList()) {
                drawInline(canvas, index);
                return;
            }
            canvas.drawRenderNode(resultRenderNodes[1]);
        }
    }

    private int resolveSubIndex(int index) {
        if (!isLiquidGlassEnabled && simpleMode) {
            return 0;
        } else if (index == DRAW_GLASS) {
            return isLiquidGlassEnabled ? 0 : 1;
        } else if (index == DRAW_FROSTED_GLASS_NO_SATURATION) {
            return 3;
        } else if (index == DRAW_FROSTED_GLASS) {
            return 1;
        }
        return -1;
    }

    public boolean hasLostDisplayLists;
    public void drawInline(Canvas canvas, int index) {
        final int a = resolveSubIndex(index);
        if (a < 0) {
            return;
        }

        for (int b = 0; b < rectRenderNodesCount; b++) {
            final SourcePart sourcePart = rectRenderNodes.get(b);
            if (canvas.quickReject(sourcePart.position.left, sourcePart.position.top, sourcePart.position.right, sourcePart.position.bottom)) {
                continue;
            }

            canvas.save();
            canvas.translate(sourcePart.position.left, sourcePart.position.top);
            final RenderNode rn = getRenderNode(a, b);
            final DownscaledRenderNode directGlass = (isLiquidGlassEnabled && (a == 0 || a == 3) && sourcePart.renderNodesForGlass != null && sourcePart.renderNodesForGlass.directUnscaledOutput)
                    ? sourcePart.renderNodesForGlass : null;
            if (directGlass != null) {
                canvas.scale(directGlass.scaleRevX, directGlass.scaleRevY);
            }

            if (!rn.hasDisplayList()) {
                hasLostDisplayLists = true;
            }

            canvas.drawRenderNode(rn);
            canvas.restore();
        }
    }

    public void drawDownsampled(Canvas canvas, int index, RectF boundsRelativeRoot, int targetDownsample, float targetOriginX, float targetOriginY) {
        final int a = resolveSubIndex(index);
        if (a < 0 || targetDownsample <= 0) {
            return;
        }
        final float invTarget = 1f / targetDownsample;
        final float outset = targetDownsample * 2f;
        final float minL = boundsRelativeRoot.left - outset;
        final float minT = boundsRelativeRoot.top - outset;
        final float maxR = boundsRelativeRoot.right + outset;
        final float maxB = boundsRelativeRoot.bottom + outset;

        for (int b = 0; b < rectRenderNodesCount; b++) {
            final SourcePart sourcePart = rectRenderNodes.get(b);
            final Rect p = sourcePart.position;
            if (p.right <= minL || p.left >= maxR || p.bottom <= minT || p.top >= maxB) {
                continue;
            }

            canvas.save();
            canvas.translate((p.left - targetOriginX) * invTarget, (p.top - targetOriginY) * invTarget);
            final RenderNode rn = getRenderNode(a, b);
            final DownscaledRenderNode directGlass = (isLiquidGlassEnabled && (a == 0 || a == 3) && sourcePart.renderNodesForGlass != null && sourcePart.renderNodesForGlass.directUnscaledOutput)
                    ? sourcePart.renderNodesForGlass : null;
            if (directGlass != null) {
                final float sx = directGlass.scaleRevX * invTarget;
                final float sy = directGlass.scaleRevY * invTarget;
                if (Math.abs(sx - 1f) > 0.0005f || Math.abs(sy - 1f) > 0.0005f) {
                    canvas.scale(sx, sy);
                }
            } else {
                canvas.scale(invTarget, invTarget);
            }

            if (!rn.hasDisplayList()) {
                hasLostDisplayLists = true;
            }

            canvas.drawRenderNode(rn);
            canvas.restore();
        }
    }

    /** How many pixels of the screen are in a pixel of what {@link #drawInline} draws; on the grid of the screen, positions are on a 16 px one. */
    public int getDownsample(int index) {
        if (rectRenderNodesCount == 0) {
            return 1;
        }
        final SourcePart sourcePart = rectRenderNodes.get(0);
        final boolean glass = isLiquidGlassEnabled
                && (index == DRAW_GLASS || index == DRAW_FROSTED_GLASS_NO_SATURATION)
                && sourcePart.renderNodesForGlass != null;
        return Math.max(1, glass ? sourcePart.renderNodesForGlass.scaleX : sourcePart.renderNodesForBlur.scaleX);
    }

    public class DownscaledRenderNode {
        private final RenderNode renderNodeOriginalWithOffset = new RenderNode(null);
        private final RenderNode[] renderNodeDownsampled;
        private final RenderNode[] renderNodeRestored;
        private final boolean simpleMode;
        private final boolean directUnscaledOutput;

        private int scaleX, scaleY;
        private float scaleRevX = 1f, scaleRevY = 1f;
        private int lastInputDownsample = 1;
        private float scrollX, scrollY;

        public DownscaledRenderNode(String name, int subeffects) {
            this(name, subeffects, false);
        }

        public DownscaledRenderNode(String name, int subeffects, boolean simpleModeNotAllowed) {
            renderNodeDownsampled = new RenderNode[1 + subeffects];
            for (int a = 0; a < (subeffects + 1); a++) {
                renderNodeDownsampled[a] = new RenderNode(name + "_down_" + subeffects);
            }
            directUnscaledOutput = simpleModeNotAllowed && !allowNoiseSuppress && subeffects == 0;
            if (!directUnscaledOutput && (subeffects > 0 || simpleModeNotAllowed)) {
                renderNodeRestored = new RenderNode[1 + subeffects];
                for (int a = 0; a < (subeffects + 1); a++) {
                    renderNodeRestored[a] = new RenderNode(null);
                }
            } else {
                renderNodeRestored = renderNodeDownsampled;
            }
            simpleMode = !directUnscaledOutput && (renderNodeRestored == renderNodeDownsampled);
            scaleX = scaleY = 1;
        }

        public void setPrimaryEffect(RenderEffect renderEffect) {
            renderNodeDownsampled[0].setRenderEffect(renderEffect);
        }

        public void setPrimaryEffectBlur(float radius) {
            final float downsampledRadiusX = Math.max(1f, downscaleRadius(radius, scaleX));
            final float downsampledRadiusY = Math.max(1f, downscaleRadius(radius, scaleY));
            setPrimaryEffect(RenderEffect.createBlurEffect(
                downsampledRadiusX,
                downsampledRadiusY,
                Shader.TileMode.CLAMP
            ));
        }

        public void setPrimaryEffectBlur(float radius, RenderEffect secondEffect) {
            final float downsampledRadiusX = Math.max(1f, downscaleRadius(radius, scaleX));
            final float downsampledRadiusY = Math.max(1f, downscaleRadius(radius, scaleY));

            setPrimaryEffect(RenderEffect.createChainEffect(RenderEffect.createBlurEffect(
                downsampledRadiusX,
                downsampledRadiusY,
                Shader.TileMode.CLAMP
            ), secondEffect));
        }

        public void setSecondaryEffect(int index, RenderEffect renderEffect) {
            renderNodeDownsampled[1 + index].setRenderEffect(renderEffect);
        }

        long lastHash;

        public void invalidateRenderNodes(RenderNode renderNode, int fullWidth, int fullHeight, int inputDownsample) {
            final int originalWidth = renderNode.getWidth();
            final int originalHeight = renderNode.getHeight();
            if (originalWidth <= 0 || originalHeight <= 0 || fullWidth <= 0 || fullHeight <= 0) {
                return;
            }
            lastInputDownsample = Math.max(1, inputDownsample);

            final int downsampledWidth = Math.max(1, Math.round((float) fullWidth / scaleX));
            final int downsampledHeight = Math.max(1, Math.round((float) fullHeight / scaleY));

            final float scaleToDownX = (float) downsampledWidth / originalWidth;
            final float scaleToDownY = (float) downsampledHeight / originalHeight;

            final float scaleRevX = (float) fullWidth / downsampledWidth;
            final float scaleRevY = (float) fullHeight / downsampledHeight;
            this.scaleRevX = scaleRevX;
            this.scaleRevY = scaleRevY;

            Canvas canvas;

            long hash = 0;
            hash = MediaDataController.calcHash(hash, renderNode.getUniqueId());
            hash = MediaDataController.calcHash(hash, downsampledWidth);
            hash = MediaDataController.calcHash(hash, downsampledHeight);
            hash = MediaDataController.calcHash(hash, originalWidth);
            hash = MediaDataController.calcHash(hash, originalHeight);
            hash = MediaDataController.calcHash(hash, fullWidth);
            hash = MediaDataController.calcHash(hash, fullHeight);
            hash = MediaDataController.calcHash(hash, lastInputDownsample);

            boolean ignoreHashCheck = (allowNoiseSuppress && !renderNodeOriginalWithOffset.hasDisplayList())
                || !renderNodeDownsampled[0].hasDisplayList();

            for (int a = 0; a < renderNodeDownsampled.length; a++) {
                ignoreHashCheck |= !renderNodeDownsampled[a].hasDisplayList();
                if (!simpleMode && !directUnscaledOutput) {
                    ignoreHashCheck |= !renderNodeRestored[a].hasDisplayList();
                }
            }

            if (lastHash == hash && !ignoreHashCheck) {
                return;
            }
            lastHash = hash;

            if (allowNoiseSuppress) {
                renderNodeOriginalWithOffset.setPosition(0, 0, originalWidth, originalHeight);
                canvas = renderNodeOriginalWithOffset.beginRecording(originalWidth, originalHeight);
                canvas.drawRenderNode(renderNode);
                renderNodeOriginalWithOffset.endRecording();
            }

            for (int a = 0; a < renderNodeDownsampled.length; a++) {
                renderNodeDownsampled[a].setPosition(0, 0, downsampledWidth, downsampledHeight);
                canvas = renderNodeDownsampled[a].beginRecording(downsampledWidth, downsampledHeight);
                if (a > 0) {
                    canvas.drawRenderNode(renderNodeDownsampled[0]);
                } else {
                    canvas.scale(scaleToDownX, scaleToDownY);
                    canvas.drawRenderNode(allowNoiseSuppress ? renderNodeOriginalWithOffset : renderNode);
                }
                renderNodeDownsampled[a].endRecording();

                if (simpleMode) {
                    renderNodeDownsampled[a].setScaleX(scaleRevX);
                    renderNodeDownsampled[a].setScaleY(scaleRevY);
                    renderNodeDownsampled[a].setPivotX(0);
                    renderNodeDownsampled[a].setPivotY(0);
                } else if (!directUnscaledOutput) {
                    renderNodeRestored[a].setPosition(0, 0, fullWidth, fullHeight);
                    canvas = renderNodeRestored[a].beginRecording(fullWidth, fullHeight);
                    canvas.scale(scaleRevX, scaleRevY);
                    canvas.drawRenderNode(renderNodeDownsampled[a]);
                    renderNodeRestored[a].endRecording();
                }
            }
        }

        public void setScale(int scaleX, int scaleY) {
            if (this.scaleX != scaleX || this.scaleY != scaleY) {
                this.scaleX = scaleX;
                this.scaleY = scaleY;
                this.lastHash = 0;
            }
        }

        public void onScrolled(float dx, float dy) {
            scrollX = scaleX >= 2 ? ((scrollX + dx) % scaleX) : 0;
            scrollY = scaleY >= 2 ? ((scrollY + dy) % scaleY) : 0;

            if (allowNoiseSuppress) {
                final float invInput = 1f / Math.max(1, lastInputDownsample);
                renderNodeOriginalWithOffset.setTranslationX(scrollX * invInput);
                renderNodeOriginalWithOffset.setTranslationY(scrollY * invInput);

                for (RenderNode renderNode : renderNodeRestored) {
                    renderNode.setTranslationX(-scrollX);
                    renderNode.setTranslationY(-scrollY);
                }
            }
        }
    }


    // https://cs.android.com/android/platform/superproject/main/+/main:frameworks/base/libs/hwui/jni/RenderEffect.cpp;drc=61197364367c9e404c7da6900658f1b16c42d0da;l=39
    // https://cs.android.com/android/platform/superproject/main/+/main:frameworks/base/libs/hwui/utils/Blur.cpp;drc=61197364367c9e404c7da6900658f1b16c42d0da;l=29

    // This constant approximates the scaling done in the software path's
    // "high quality" mode, in SkBlurMask::Blur() (1 / sqrt(3)).
    public static final float BLUR_SIGMA_SCALE = 0.57735f;

    public static float convertRadiusToSigma(float radius) {
        return radius > 0 ? BLUR_SIGMA_SCALE * radius + 0.5f : 0.0f;
    }

    public static float convertSigmaToRadius(float sigma) {
        return sigma > .5f ? (sigma - 0.5f) / BLUR_SIGMA_SCALE : 0.0f;
    }

    public static float downscaleRadius(float radius, float scale) {
        return Math.max(1, convertSigmaToRadius(convertRadiusToSigma(radius) / scale));
    }


    public static final float MAX_RADIUS_FOR_FAST_BLUR = 2.595f; // convertSigmaToRadius(2) - 0.031f;


    public void onScrolled(float dx, float dy) {
        for (int a = 0; a < rectRenderNodesCount; a++) {
            final SourcePart sourcePart = rectRenderNodes.get(a);
            sourcePart.renderNodesForBlur.onScrolled(dx, dy);
            if (sourcePart.renderNodesForGlass != null) {
                sourcePart.renderNodesForGlass.onScrolled(dx, dy);
            }
        }
    }



    /**
     * Glass Mode: [0] - weak blur, saturation up.      [1] - strong blur, saturation up
     * Blur Mode:  [0] - strong blur, no color matrix.  [1] - strong blur, saturation up
     * */
    private RenderNode[] resultRenderNodes;
    private int lastResultWidth, lastResultHeight;

    long lastHash;

    private void recordSingleResultRenderNode(int a, int width, int height) {
        RenderNode renderNode = resultRenderNodes[a];
        renderNode.setPosition(0, 0, width, height);
        Canvas canvas = renderNode.beginRecording(width, height);

        for (int b = 0; b < rectRenderNodesCount; b++) {
            final SourcePart sourcePart = rectRenderNodes.get(b);
            canvas.save();
            canvas.translate(sourcePart.position.left, sourcePart.position.top);

            final RenderNode rn = getRenderNode(a, b);
            final DownscaledRenderNode directGlass = (isLiquidGlassEnabled && (a == 0 || a == 3) && sourcePart.renderNodesForGlass != null && sourcePart.renderNodesForGlass.directUnscaledOutput)
                    ? sourcePart.renderNodesForGlass : null;
            if (directGlass != null) {
                canvas.scale(directGlass.scaleRevX, directGlass.scaleRevY);
            }
            canvas.drawRenderNode(rn);
            canvas.restore();
        }

        renderNode.endRecording();
    }

    private boolean invalidateResultRenderNodes(int width, int height) {
        lastResultWidth = width;
        lastResultHeight = height;
        boolean ignoreHashCheck = false;
        long hash = 0;

        hash = MediaDataController.calcHash(hash, width);
        hash = MediaDataController.calcHash(hash, height);
        hash = MediaDataController.calcHash(hash, frostedRequired ? 1 : 0);

        final int activeCount = (isLiquidGlassEnabled && !frostedRequired) ? 1 : resultRenderNodes.length;
        for (int a = 0; a < activeCount; a++) {
            RenderNode renderNode = resultRenderNodes[a];
            hash = MediaDataController.calcHash(hash, renderNode.getUniqueId());
            for (int b = 0; b < rectRenderNodesCount; b++) {
                final SourcePart sourcePart = rectRenderNodes.get(b);
                final RenderNode rn = getRenderNode(a, b);

                hash = MediaDataController.calcHash(hash, sourcePart.position.left);
                hash = MediaDataController.calcHash(hash, sourcePart.position.top);
                hash = MediaDataController.calcHash(hash, sourcePart.position.right);
                hash = MediaDataController.calcHash(hash, sourcePart.position.bottom);
                hash = MediaDataController.calcHash(hash, rn.getUniqueId());
            }
            if (!renderNode.hasDisplayList()) {
                ignoreHashCheck = true;
            }
        }

        if (hash == lastHash && !ignoreHashCheck) {
            return false;
        }

        lastHash = hash;

        for (int a = 0; a < activeCount; a++) {
            recordSingleResultRenderNode(a, width, height);
        }
        if (isLiquidGlassEnabled && !frostedRequired && resultRenderNodes.length > 1) {
            resultRenderNodes[1].discardDisplayList();
        }
        resultNodesDirty = false;

        return true;
    }

    private RenderNode getRenderNode(int a, int b) {
        final SourcePart sourcePart = rectRenderNodes.get(b);
        if (isLiquidGlassEnabled && sourcePart.renderNodesForGlass != null) {
            if (a == 3) {
                return (sourcePart.renderNodesForGlass.renderNodeRestored[0]);
            } else if (a == 0) {
                return (sourcePart.renderNodesForGlass.renderNodeRestored[sourcePart.renderNodesForGlass.renderNodeRestored.length - 1]);
            } else {
                sourcePart.ensureFrostedReady();
                return (sourcePart.renderNodesForBlur.renderNodeRestored[0]);
            }
        } else {
            return (sourcePart.renderNodesForBlur.renderNodeRestored[Math.min(a, sourcePart.renderNodesForBlur.renderNodeRestored.length - 1)]);
        }
    }

    private final RectF tmpRectF = new RectF();
    private final Blur3HashImpl builder = new Blur3HashImpl();

    public boolean invalidateResultRenderNodes(IBlur3Capture capture, int width, int height) {
        syncGlassSettings();
        int updatedCount = 0;
        for (int a = 0; a < rectRenderNodesCount; a++) {
            final SourcePart sourcePart = rectRenderNodes.get(a);
            final Rect position = sourcePart.position;
            tmpRectF.set(position);

            builder.start();
            capture.captureCalculateHash(builder, tmpRectF);
            final long hash = builder.get();

            if (!builder.isUnsupported() && sourcePart.lastHash == hash && sourcePart.renderNode.hasDisplayList()) {
                if (frostedRequired && sourcePart.frostedDirty) {
                    sourcePart.ensureFrostedReady();
                    updatedCount++;
                }
                continue;
            }

            sourcePart.lastHash = hash;

            Canvas c = beginRecordingRect(a);
            c.save();
            c.translate(-position.left, -position.top);

            capture.capture(c, tmpRectF);
            c.restore();
            endRecordingRect();

            updatedCount++;
        }

        lastUpdatedCount = updatedCount;
        lastResultWidth = width;
        lastResultHeight = height;
        if (updatedCount > 0) {
            resultNodesDirty = true;
            if (resultNodesUsed) {
                return invalidateResultRenderNodes(width, height);
            }
            return true;
        }
        if (resultNodesUsed && resultNodesDirty) {
            return invalidateResultRenderNodes(width, height);
        }
        return false;
    }

    private class SourcePart {
        final RenderNode renderNode = new RenderNode(null);
        final DownscaledRenderNode renderNodesForBlur;
        @Nullable DownscaledRenderNode renderNodesForGlass;
        final Rect position = new Rect();
        long lastHash;
        boolean frostedDirty = true;

        private SourcePart() {
            if (isLiquidGlassEnabled) {
                renderNodesForGlass = new DownscaledRenderNode("glass", simpleMode ? 0 : 1, true);
                renderNodesForBlur = new DownscaledRenderNode("blur", simpleMode ? 0 : 1);
            } else {
                renderNodesForBlur = new DownscaledRenderNode("blur", simpleMode ? 0 : 1);
                renderNodesForGlass = null;
            }
            applyGlassEffects(GlassEngine.getCurrentGlassSettings());
        }

        private void applyGlassEffects(GlassSettings gs) {
            final float blurScale = Math.max(0.25f, Math.min(2.0f, gs.blurScale));
            final RenderEffect satEffect = RenderNodeEffects.getConfiguredSaturationRenderEffect();
            final float glassBlur = Math.max(0.5f, dpf2(6f) * blurScale);
            final float frostedBlur = Math.max(1.0f, dpf2(isLiquidGlassEnabled ? (40f - 1.66f) : 40f) * blurScale);
            final int glassDownsample = GlassPowerController.getNoiseSuppressorGlassDownsample();
            final int blurDownsample = GlassPowerController.getNoiseSuppressorBlurDownsample(simpleMode, allowNoiseSuppress, isLiquidGlassEnabled);

            if (isLiquidGlassEnabled) {
                if (renderNodesForGlass == null) {
                    renderNodesForGlass = new DownscaledRenderNode("glass", simpleMode ? 0 : 1, true);
                }
                renderNodesForGlass.setScale(glassDownsample, glassDownsample);
                if (simpleMode) {
                    renderNodesForGlass.setPrimaryEffectBlur(glassBlur, satEffect);
                } else {
                    renderNodesForGlass.setPrimaryEffectBlur(glassBlur);
                    renderNodesForGlass.setSecondaryEffect(0, satEffect);
                }
                renderNodesForBlur.setScale(blurDownsample, blurDownsample);
                renderNodesForBlur.setPrimaryEffectBlur(frostedBlur);
            } else if (simpleMode) {
                renderNodesForGlass = null;
                renderNodesForBlur.setScale(blurDownsample, blurDownsample);
                renderNodesForBlur.setPrimaryEffectBlur(frostedBlur, satEffect);
            } else {
                renderNodesForGlass = null;
                renderNodesForBlur.setScale(blurDownsample, blurDownsample);
                renderNodesForBlur.setPrimaryEffectBlur(frostedBlur);
                renderNodesForBlur.setSecondaryEffect(0, satEffect);
            }
            frostedDirty = true;
        }


        private void setPosition(RectF position) {
            this.position.left = roundDown(position.left, 16);
            this.position.top = roundDown(position.top, 16);
            this.position.right = roundUp(position.right, 16);
            this.position.bottom = roundUp(position.bottom, 16);
        }

        public void invalidate() {
            final int fullW = position.width();
            final int fullH = position.height();
            if (renderNodesForGlass != null) {
                renderNodesForGlass.invalidateRenderNodes(renderNode, fullW, fullH, k);
                if (frostedRequired) {
                    final RenderNode blurInput = allowNoiseSuppress
                            ? renderNodesForGlass.renderNodeRestored[0]
                            : renderNodesForGlass.renderNodeDownsampled[0];
                    final int blurInputDownsample = allowNoiseSuppress ? 1 : renderNodesForGlass.scaleX;
                    renderNodesForBlur.invalidateRenderNodes(blurInput, fullW, fullH, blurInputDownsample);
                    frostedDirty = false;
                } else {
                    frostedDirty = true;
                }
            } else {
                renderNodesForBlur.invalidateRenderNodes(renderNode, fullW, fullH, k);
                frostedDirty = false;
            }
        }

        public void ensureFrostedReady() {
            if (!frostedDirty || renderNodesForGlass == null) {
                return;
            }
            final RenderNode blurInput = allowNoiseSuppress
                    ? renderNodesForGlass.renderNodeRestored[0]
                    : renderNodesForGlass.renderNodeDownsampled[0];
            if (!blurInput.hasDisplayList()) {
                return;
            }
            final int blurInputDownsample = allowNoiseSuppress ? 1 : renderNodesForGlass.scaleX;
            renderNodesForBlur.invalidateRenderNodes(blurInput, position.width(), position.height(), blurInputDownsample);
            frostedDirty = false;
        }
    }

    private static int roundDown(float value, int N) {
        return Math.round(value - value % N);
    }

    public static int roundUp(float value, int N) {
        return Math.round(value + (N - value % N));
    }


    private final ArrayList<SourcePart> rectRenderNodes = new ArrayList<>();
    private int rectRenderNodesCount;

    public int getRenderNodesCount() {
        return rectRenderNodesCount;
    }

    public void setupRenderNodes(GlassPositionsArray positions) {
        syncGlassSettings();
        resultNodesDirty = true;
        rectRenderNodesCount = positions.size();

        while (rectRenderNodesCount > rectRenderNodes.size()) {
            rectRenderNodes.add(new SourcePart());
        }

        for (int a = 0; a < rectRenderNodesCount; a++) {
            rectRenderNodes.get(a).setPosition(positions.get(a));
        }
    }

    public void setupRenderNodes(List<RectF> positions, int count) {
        syncGlassSettings();
        resultNodesDirty = true;
        rectRenderNodesCount = count;

        while (rectRenderNodesCount > rectRenderNodes.size()) {
            rectRenderNodes.add(new SourcePart());
        }

        for (int a = 0; a < rectRenderNodesCount; a++) {
            rectRenderNodes.get(a).setPosition(positions.get(a));
        }
    }

    private int recordingIndex;
    private Rect recordingPos;

    private RecordingCanvas beginRecordingRect(int index) {
        if (recordingPos != null) {
            throw new IllegalStateException();
        }


        final SourcePart sourcePart = rectRenderNodes.get(index);
        Rect rectF = sourcePart.position;

        recordingPos = rectF;
        recordingIndex = index;

        final int width = Math.max(1, rectF.width() / Math.max(1, k));
        final int height = Math.max(1, rectF.height() / Math.max(1, k));

        sourcePart.renderNode.setPosition(0, 0, width, height);
        RecordingCanvas c = sourcePart.renderNode.beginRecording(width, height);
        c.scale(1f / k, 1f / k);
        return c;
    }

    private void endRecordingRect() {
        if (recordingPos == null) {
            throw new IllegalStateException();
        }

        final SourcePart sourcePart = rectRenderNodes.get(recordingIndex);
        sourcePart.renderNode.endRecording();
        sourcePart.invalidate();

        recordingPos = null;
    }

    public void drawDebugPositions(Canvas canvas) {
        for (int b = 0; b < rectRenderNodesCount; b++) {
            final SourcePart sourcePart = rectRenderNodes.get(b);
            canvas.drawRect(sourcePart.position, Theme.DEBUG_GREEN_STROKE);
        }
    }
}
