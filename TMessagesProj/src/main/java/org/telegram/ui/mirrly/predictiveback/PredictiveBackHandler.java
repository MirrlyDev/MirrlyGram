package org.telegram.ui.mirrly.predictiveback;

public interface PredictiveBackHandler {
    void onBackProgress(float progress);

    void onBackCancelled();

    boolean onBackInvoked();
}
