package org.telegram.utils.glass;

import org.telegram.messenger.mirrly.GlassContrastConfig;
import org.telegram.messenger.mirrly.MirrlyConfig;

import java.util.Objects;

public class GlassSettings {

    public final boolean isBlurEnabled;
    public final boolean isLiquidGlassEnabled;
    public final boolean isLiquidGlassEverywhere;
    public final float blurScale;
    public final float opacityScale;
    public final float darkOpacityBoost;
    public final float saturationScale;
    public final float refractScale;
    public final float refractIndexScale;
    public final int thicknessDp;
    public final float rimScale;
    public final float shadowScale;
    public final int qualityProfile;
    public final int thermalTier;
    public final int contrastGenerationId;

    public GlassSettings(boolean isBlurEnabled, boolean isLiquidGlassEnabled) {
        this(isBlurEnabled, isLiquidGlassEnabled, true, 1.0f, 1.0f, 0.0f, 1.0f, 1.0f, 1.0f, 11, 1.0f, 1.0f, MirrlyConfig.GLASS_QUALITY_BALANCED, GlassPowerController.THERMAL_NORMAL, 1);
    }

    public GlassSettings(
            boolean isBlurEnabled,
            boolean isLiquidGlassEnabled,
            float blurScale,
            float opacityScale,
            float saturationScale,
            float refractScale,
            int thicknessDp,
            float rimScale
    ) {
        this(isBlurEnabled, isLiquidGlassEnabled, true, blurScale, opacityScale, 0.0f, saturationScale, refractScale, 1.0f, thicknessDp, rimScale, 1.0f, MirrlyConfig.GLASS_QUALITY_BALANCED, GlassPowerController.THERMAL_NORMAL, 1);
    }

    public GlassSettings(
            boolean isBlurEnabled,
            boolean isLiquidGlassEnabled,
            boolean isLiquidGlassEverywhere,
            float blurScale,
            float opacityScale,
            float saturationScale,
            float refractScale,
            int thicknessDp,
            float rimScale
    ) {
        this(isBlurEnabled, isLiquidGlassEnabled, isLiquidGlassEverywhere, blurScale, opacityScale, 0.0f, saturationScale, refractScale, 1.0f, thicknessDp, rimScale, 1.0f, MirrlyConfig.GLASS_QUALITY_BALANCED, GlassPowerController.THERMAL_NORMAL, 1);
    }

    public GlassSettings(
            boolean isBlurEnabled,
            boolean isLiquidGlassEnabled,
            boolean isLiquidGlassEverywhere,
            float blurScale,
            float opacityScale,
            float saturationScale,
            float refractScale,
            int thicknessDp,
            float rimScale,
            int qualityProfile,
            int thermalTier
    ) {
        this(isBlurEnabled, isLiquidGlassEnabled, isLiquidGlassEverywhere, blurScale, opacityScale, 0.0f, saturationScale, refractScale, 1.0f, thicknessDp, rimScale, 1.0f, qualityProfile, thermalTier, 1);
    }

    public GlassSettings(
            boolean isBlurEnabled,
            boolean isLiquidGlassEnabled,
            boolean isLiquidGlassEverywhere,
            float blurScale,
            float opacityScale,
            float darkOpacityBoost,
            float saturationScale,
            float refractScale,
            float refractIndexScale,
            int thicknessDp,
            float rimScale,
            float shadowScale,
            int qualityProfile,
            int thermalTier,
            int contrastGenerationId
    ) {
        this.isBlurEnabled = isBlurEnabled;
        this.isLiquidGlassEnabled = isLiquidGlassEnabled;
        this.isLiquidGlassEverywhere = isLiquidGlassEverywhere;
        this.blurScale = blurScale;
        this.opacityScale = opacityScale;
        this.darkOpacityBoost = darkOpacityBoost;
        this.saturationScale = saturationScale;
        this.refractScale = refractScale;
        this.refractIndexScale = refractIndexScale;
        this.thicknessDp = thicknessDp;
        this.rimScale = rimScale;
        this.shadowScale = shadowScale;
        this.qualityProfile = qualityProfile;
        this.thermalTier = thermalTier;
        this.contrastGenerationId = contrastGenerationId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof GlassSettings)) return false;
        GlassSettings settings = (GlassSettings) o;
        return isBlurEnabled == settings.isBlurEnabled
                && isLiquidGlassEnabled == settings.isLiquidGlassEnabled
                && isLiquidGlassEverywhere == settings.isLiquidGlassEverywhere
                && Float.compare(settings.blurScale, blurScale) == 0
                && Float.compare(settings.opacityScale, opacityScale) == 0
                && Float.compare(settings.darkOpacityBoost, darkOpacityBoost) == 0
                && Float.compare(settings.saturationScale, saturationScale) == 0
                && Float.compare(settings.refractScale, refractScale) == 0
                && Float.compare(settings.refractIndexScale, refractIndexScale) == 0
                && thicknessDp == settings.thicknessDp
                && Float.compare(settings.rimScale, rimScale) == 0
                && Float.compare(settings.shadowScale, shadowScale) == 0
                && qualityProfile == settings.qualityProfile
                && thermalTier == settings.thermalTier
                && contrastGenerationId == settings.contrastGenerationId;
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                isBlurEnabled,
                isLiquidGlassEnabled,
                isLiquidGlassEverywhere,
                blurScale,
                opacityScale,
                darkOpacityBoost,
                saturationScale,
                refractScale,
                refractIndexScale,
                thicknessDp,
                rimScale,
                shadowScale,
                qualityProfile,
                thermalTier,
                contrastGenerationId
        );
    }
}
