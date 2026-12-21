package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.app.Activity;
import android.content.Context;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Premium.StarParticlesView;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Native frosted bottom sheet shown once to previously installed MirrlyGram users
 * after resetting target proxy &amp; media defaults, letting them keep the optimal
 * profile or revert only those changed settings to their previous values.
 */
public final class MirrlyNetworkDefaultsSheet {

    private static WeakReference<BottomSheet> activeSheetRef;
    private static boolean launchCheckTriggered;
    private static int masqueWaitRetries = 0;

    private MirrlyNetworkDefaultsSheet() {
    }

    public static void maybeShowOnLaunch(@Nullable Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || launchCheckTriggered) {
            return;
        }
        if (!MirrlyConfig.isNetworkDefaultsNoticePending()) {
            return;
        }
        launchCheckTriggered = true;
        masqueWaitRetries = 0;
        scheduleCheck(activity, 550);
    }

    private static void scheduleCheck(@NonNull Activity activity, long delayMs) {
        AndroidUtilities.runOnUIThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) {
                launchCheckTriggered = false;
                return;
            }
            if (MirrlyMasqueSetupSheet.isShowing()
                    || MirrlyCrashReportSheet.isShowing()
                    || org.telegram.messenger.mirrly.crash.MirrlyCrashReportManager.hasPendingCrash()) {
                if (masqueWaitRetries++ < 15) {
                    scheduleCheck(activity, 1000);
                } else {
                    launchCheckTriggered = false;
                }
                return;
            }
            if (MirrlyConfig.isNetworkDefaultsNoticePending()) {
                show(activity, null);
            }
        }, delayMs);
    }

    public static void show(@Nullable Context context, @Nullable Theme.ResourcesProvider resourcesProvider) {
        if (context == null) {
            return;
        }
        if (context instanceof Activity) {
            Activity act = (Activity) context;
            if (act.isFinishing() || act.isDestroyed()) {
                return;
            }
        }
        BottomSheet existing = activeSheetRef != null ? activeSheetRef.get() : null;
        if (existing != null && existing.isShowing()) {
            return;
        }

        ScrollView scrollView = new ScrollView(context);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(12), dp(20), dp(18));
        scrollView.addView(root, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));

        FrameLayout headerBox = new FrameLayout(context);
        headerBox.setClipChildren(false);
        headerBox.setClipToPadding(false);

        final StarParticlesView particles = MirrlyUiKit.createHeaderParticles(context, resourcesProvider, false);
        headerBox.addView(particles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 90, Gravity.CENTER));

        final RLottieImageView iconView = new RLottieImageView(context);
        iconView.setAutoRepeat(true);
        iconView.setAnimation(R.raw.utyan_private, 70, 70);
        iconView.playAnimation();
        ScaleStateListAnimator.apply(iconView);
        iconView.setOnClickListener(v -> {
            AndroidUtilities.vibrate(iconView);
            iconView.playAnimation();
            particles.flingParticles(110f);
            iconView.animate().cancel();
            iconView.setScaleX(0.88f);
            iconView.setScaleY(0.88f);
            iconView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(420)
                    .setInterpolator(new OvershootInterpolator(2.2f))
                    .start();
        });
        headerBox.addView(iconView, LayoutHelper.createFrame(70, 70, Gravity.CENTER));
        root.addView(headerBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 90, 0, 0, 0, 2));

        TextView titleView = new TextView(context);
        titleView.setText(LocaleController.getString(R.string.MirrlyDefaultsNoticeTitle));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19.5f);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        TextView reasonView = new TextView(context);
        reasonView.setText(LocaleController.getString(R.string.MirrlyDefaultsNoticeReason));
        reasonView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        reasonView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        reasonView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        reasonView.setLineSpacing(dp(2), 1.0f);
        root.addView(reasonView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        LinearLayout listCard = new LinearLayout(context);
        listCard.setOrientation(LinearLayout.VERTICAL);
        listCard.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider, false));

        addChangeItem(listCard, context, resourcesProvider, R.drawable.msg_language,
                R.string.MirrlyDefaultsNoticeFlowsealTitle, R.string.MirrlyDefaultsNoticeFlowsealDesc, true);
        addChangeItem(listCard, context, resourcesProvider, R.drawable.msg_speed,
                R.string.MirrlyDefaultsNoticeCellularTitle, R.string.MirrlyDefaultsNoticeCellularDesc, true);
        addChangeItem(listCard, context, resourcesProvider, R.drawable.msg_media,
                R.string.MirrlyDefaultsNoticeMediaTitle, R.string.MirrlyDefaultsNoticeMediaDesc, true);
        addChangeItem(listCard, context, resourcesProvider, R.drawable.outline_shield_check,
                R.string.MirrlyDefaultsNoticeEngineTitle, R.string.MirrlyDefaultsNoticeEngineDesc, false);

        root.addView(listCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 16));

        final BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, scrollView);
        activeSheetRef = new WeakReference<>(sheet);
        final AtomicBoolean decided = new AtomicBoolean(false);

        ButtonWithCounterView acceptBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, false);
        acceptBtn.setText(LocaleController.getString(R.string.MirrlyDefaultsNoticeAcceptBtn), false);
        acceptBtn.setOnClickListener(v -> {
            if (decided.compareAndSet(false, true)) {
                AndroidUtilities.vibrateCursor(v);
                MirrlyConfig.acceptNetworkDefaultsNotice();
                sheet.dismiss();
            }
        });
        root.addView(acceptBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 8));

        ButtonWithCounterView revertBtn = new ButtonWithCounterView(context, false, resourcesProvider);
        revertBtn.setRound();
        revertBtn.setColor(Theme.multAlpha(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider), 0.08f));
        revertBtn.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        revertBtn.setText(LocaleController.getString(R.string.MirrlyDefaultsNoticeRevertBtn), false);
        revertBtn.setOnClickListener(v -> {
            if (decided.compareAndSet(false, true)) {
                AndroidUtilities.vibrateCursor(v);
                MirrlyConfig.declineAndRevertNetworkDefaultsNotice();
                sheet.dismiss();
                BulletinFactory.global().createSimpleBulletin(
                        R.raw.info,
                        LocaleController.getString(R.string.MirrlyDefaultsNoticeRevertedToast)
                ).show();
            }
        });
        root.addView(revertBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        final long[] shownAtMs = new long[]{0L};
        sheet.setOnDismissListener(d -> {
            boolean activityAlive = true;
            if (context instanceof Activity) {
                Activity a = (Activity) context;
                activityAlive = !a.isFinishing() && !a.isDestroyed();
            }
            boolean userSwipedAfterShow = shownAtMs[0] > 0L
                    && (android.os.SystemClock.elapsedRealtime() - shownAtMs[0]) >= 500L;
            if (activityAlive && userSwipedAfterShow && decided.compareAndSet(false, true)) {
                MirrlyConfig.acceptNetworkDefaultsNotice();
            }
        });
        shownAtMs[0] = android.os.SystemClock.elapsedRealtime();
        sheet.show();
    }

    private static void addChangeItem(
            @NonNull LinearLayout parent,
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @DrawableRes int iconRes,
            @StringRes int titleRes,
            @StringRes int descRes,
            boolean withDivider
    ) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        row.setPadding(dp(14), dp(10), dp(14), dp(10));

        ImageView iconView = new ImageView(context);
        iconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        iconView.setImageResource(iconRes);
        int accent = Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider);
        iconView.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleView = new TextView(context);
        titleView.setText(LocaleController.getString(titleRes));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        textCol.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView descView = new TextView(context);
        descView.setText(LocaleController.getString(descRes));
        descView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        descView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        descView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        textCol.addView(descView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 0));

        if (LocaleController.isRTL) {
            row.addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 12, 0));
            row.addView(iconView, LayoutHelper.createLinear(20, 20, Gravity.TOP, 0, 2, 0, 0));
        } else {
            row.addView(iconView, LayoutHelper.createLinear(20, 20, Gravity.TOP, 0, 2, 12, 0));
            row.addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        }

        parent.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        if (withDivider) {
            View divider = new View(context);
            divider.setBackgroundColor(Theme.getColor(Theme.key_divider, resourcesProvider));
            parent.addView(divider, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1, 14, 0, 14, 0));
        }
    }
}
