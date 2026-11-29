package org.telegram.utils.glass.source;

import android.graphics.Canvas;

import androidx.annotation.NonNull;

public interface GlassSource {
    int CAPTURE_MASK_BLURRED = 1;
    int CAPTURE_MASK_GLASS = 1 << 1;
    int CAPTURE_MASK_FROSTED = 1 << 2;
    int CAPTURE_MASK_FROSTED_FILTERED = 1 << 3;

    void draw(@NonNull Canvas canvas, float left, float top, float right, float bottom);

    default long getGenerationId() {
        return 0;
    }

    default int getCaptureSourceMask() {
        return 0;
    }
}
