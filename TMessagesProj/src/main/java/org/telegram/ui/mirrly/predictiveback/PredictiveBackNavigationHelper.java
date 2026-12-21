package org.telegram.ui.mirrly.predictiveback;

import android.view.View;
import android.view.ViewTreeObserver;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import org.telegram.ui.ActionBar.ActionBarLayout;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.INavigationLayout;
import org.telegram.ui.Components.GroupCallPip;
import org.telegram.ui.DialogsActivity;
import org.telegram.ui.LaunchActivity;
import org.telegram.ui.MainTabsActivity;

import java.util.function.BooleanSupplier;

@RequiresApi(33)
public final class PredictiveBackNavigationHelper implements ViewTreeObserver.OnPreDrawListener,
        ViewTreeObserver.OnWindowFocusChangeListener {

    private final LaunchActivity activity;
    private final View decorView;
    @Nullable
    private final OnBackInvokedCallback animatedCallback;
    private final OnBackInvokedCallback simpleCallback;
    private final BooleanSupplier canUseSystemBack;
    @Nullable
    private OnBackInvokedCallback registeredCallback;
    private boolean registered;
    private boolean gestureInProgress;
    private boolean detached;

    public PredictiveBackNavigationHelper(LaunchActivity activity, @Nullable OnBackInvokedCallback animatedCallback, OnBackInvokedCallback simpleCallback, BooleanSupplier isSwitchingAccount) {
        this.activity = activity;
        this.decorView = activity.getWindow().getDecorView();
        this.animatedCallback = animatedCallback;
        this.simpleCallback = simpleCallback;
        this.canUseSystemBack = () -> !isSwitchingAccount.getAsBoolean() && canUseSystemBack(activity);
        decorView.getViewTreeObserver().addOnPreDrawListener(this);
        decorView.getViewTreeObserver().addOnWindowFocusChangeListener(this);
        update();
    }

    private static boolean canUseSystemBack(LaunchActivity activity) {
        INavigationLayout layout = activity.getActionBarLayout();
        if (!(layout instanceof ActionBarLayout) || !((ActionBarLayout) layout).canUseSystemBack()
                || hasFragments(activity.getLayersActionBarLayout()) || hasFragments(activity.getRightActionBarLayout())
                || GroupCallPip.onBackPressed() || !activity.onBackPressed(false)) {
            return false;
        }
        BaseFragment fragment = layout.getLastFragment();
        if (fragment instanceof MainTabsActivity) {
            return ((MainTabsActivity) fragment).canUseSystemBack();
        }
        return fragment instanceof DialogsActivity && ((DialogsActivity) fragment).canUseSystemBack();
    }

    private static boolean hasFragments(INavigationLayout layout) {
        return layout != null && !layout.getFragmentStack().isEmpty();
    }

    public static void invalidate() {
        LaunchActivity activity = LaunchActivity.instance;
        if (activity != null) {
            activity.getWindow().getDecorView().invalidate();
        }
    }

    public void setGestureInProgress(boolean inProgress) {
        gestureInProgress = inProgress;
        if (!inProgress) decorView.invalidate();
    }

    public void update() {
        if (detached || gestureInProgress || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        boolean shouldRegister = !canUseSystemBack.getAsBoolean();
        OnBackInvokedCallback desiredCallback = shouldRegister
                ? ((animatedCallback != null && PredictiveBackAnimationHelper.isEnabled()) ? animatedCallback : simpleCallback)
                : null;
        if (registeredCallback == desiredCallback) {
            return;
        }
        if (registeredCallback != null) {
            activity.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(registeredCallback);
            registeredCallback = null;
        }
        if (desiredCallback != null) {
            activity.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, desiredCallback);
            registeredCallback = desiredCallback;
        }
        registered = registeredCallback != null;
    }

    @Override
    public boolean onPreDraw() {
        update();
        return true;
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        if (hasFocus) update();
    }

    public void detach() {
        detached = true;
        ViewTreeObserver observer = decorView.getViewTreeObserver();
        if (observer.isAlive()) {
            observer.removeOnPreDrawListener(this);
            observer.removeOnWindowFocusChangeListener(this);
        }
        if (registeredCallback != null) {
            activity.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(registeredCallback);
            registeredCallback = null;
        }
        registered = false;
    }
}
