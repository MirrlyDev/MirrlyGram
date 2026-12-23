package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlyEngineController;
import org.telegram.messenger.mirrly.MirrlyNetworkIdentityHelper;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.SlideChooseView;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

/**
 * Native Telegram FrostedBottomSheet visualizing live Smart Auto-Pilot calibration
 * phases, DC1-DC5 + media probe results, decision feed, and optional Wi-Fi location permission.
 */
public final class MirrlyAutoPilotSheet {

    private static final int REQUEST_LOCATION_CODE = 8842;

    private MirrlyAutoPilotSheet() {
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

        ScrollView scrollView = new ScrollView(context);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(14), dp(20), dp(18));
        scrollView.addView(root, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));

        int accentColor = Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider);
        int textBlack = Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider);
        int textGray = Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider);
        int dividerColor = Theme.getColor(Theme.key_divider, resourcesProvider);
        int cardBg = Theme.multAlpha(textBlack, 0.05f);

        // Header
        FrameLayout headerBox = new FrameLayout(context);
        RLottieImageView lottie = new RLottieImageView(context);
        lottie.setAutoRepeat(true);
        lottie.setAnimation(R.raw.utyan_private, 64, 64);
        lottie.playAnimation();
        headerBox.addView(lottie, LayoutHelper.createFrame(64, 64, Gravity.CENTER));
        root.addView(headerBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 72, 0, 0, 0, 4));

        TextView titleView = new TextView(context);
        titleView.setText(LocaleController.getString(R.string.MirrlyAutoPilotSheetTitle));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(textBlack);
        titleView.setGravity(Gravity.CENTER);
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        AnimatedTextView subtitleView = new AnimatedTextView(context, true, true, true);
        subtitleView.setTextSize(dp(13.5f));
        subtitleView.setTextColor(accentColor);
        subtitleView.setGravity(Gravity.CENTER);
        subtitleView.setText(LocaleController.getString(R.string.MirrlyAutoPilotSheetSubIdle), false);
        root.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 22, 0, 4, 0, 12));

        // 3-Mode Selector (Off / Full Auto / Emergency Rescue)
        SlideChooseView modeChooser = new SlideChooseView(context, resourcesProvider);
        modeChooser.setOptions(
                MirrlyConfig.autoPilotMode,
                LocaleController.getString(R.string.MirrlyAutoPilotModeOff),
                LocaleController.getString(R.string.MirrlyAutoPilotModeFull),
                LocaleController.getString(R.string.MirrlyAutoPilotModeRescue)
        );
        modeChooser.setCallback(index -> MirrlyConfig.setAutoPilotMode(index));
        root.addView(modeChooser, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Progress bar + 4 phases card
        LinearLayout progressCard = new LinearLayout(context);
        progressCard.setOrientation(LinearLayout.VERTICAL);
        progressCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        progressCard.setBackground(Theme.createRoundRectDrawable(dp(14), cardBg));

        ProgressBar progressBar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgress(0);
        GradientDrawable trackDrawable = new GradientDrawable();
        trackDrawable.setCornerRadius(dp(4));
        trackDrawable.setColor(Theme.multAlpha(accentColor, 0.18f));
        GradientDrawable fillDrawable = new GradientDrawable();
        fillDrawable.setCornerRadius(dp(4));
        fillDrawable.setColor(accentColor);
        LayerDrawable layers = new LayerDrawable(new android.graphics.drawable.Drawable[]{
                trackDrawable,
                new ClipDrawable(fillDrawable, Gravity.LEFT, ClipDrawable.HORIZONTAL)
        });
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        progressBar.setProgressDrawable(layers);
        progressCard.addView(progressBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 6, 0, 0, 0, 10));

        TextView[] phaseViews = new TextView[4];
        int[] phaseRes = new int[]{
                R.string.MirrlyAutoPilotPhase1,
                R.string.MirrlyAutoPilotPhase2,
                R.string.MirrlyAutoPilotPhase3,
                R.string.MirrlyAutoPilotPhase4
        };
        for (int i = 0; i < 4; i++) {
            TextView tv = new TextView(context);
            tv.setText("• " + LocaleController.getString(phaseRes[i]));
            tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            tv.setTextColor(textGray);
            tv.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            phaseViews[i] = tv;
            progressCard.addView(tv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, i == 0 ? 0 : 4, 0, 0));
        }
        root.addView(progressCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // DC matrix section
        TextView dcHeader = new TextView(context);
        dcHeader.setText(LocaleController.getString(R.string.MirrlyAutoPilotDcSection));
        dcHeader.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        dcHeader.setTypeface(AndroidUtilities.bold());
        dcHeader.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader, resourcesProvider));
        dcHeader.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        root.addView(dcHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

        LinearLayout dcCard = new LinearLayout(context);
        dcCard.setOrientation(LinearLayout.VERTICAL);
        dcCard.setPadding(dp(14), dp(10), dp(14), dp(10));
        dcCard.setBackground(Theme.createRoundRectDrawable(dp(14), cardBg));
        root.addView(dcCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Decision feed section
        TextView decHeader = new TextView(context);
        decHeader.setText(LocaleController.getString(R.string.MirrlyAutoPilotDecisionsSection));
        decHeader.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        decHeader.setTypeface(AndroidUtilities.bold());
        decHeader.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader, resourcesProvider));
        decHeader.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        root.addView(decHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

        LinearLayout decCard = new LinearLayout(context);
        decCard.setOrientation(LinearLayout.VERTICAL);
        decCard.setPadding(dp(14), dp(10), dp(14), dp(10));
        decCard.setBackground(Theme.createRoundRectDrawable(dp(14), cardBg));
        root.addView(decCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Location permission explanation card
        LinearLayout locCard = new LinearLayout(context);
        locCard.setOrientation(LinearLayout.VERTICAL);
        locCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        locCard.setBackground(Theme.createRoundRectDrawable(dp(14), cardBg));

        TextView locTitle = new TextView(context);
        locTitle.setText(LocaleController.getString(R.string.MirrlyAutoPilotLocationTitle));
        locTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        locTitle.setTypeface(AndroidUtilities.bold());
        locTitle.setTextColor(textBlack);
        locTitle.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        locCard.addView(locTitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView locDesc = new TextView(context);
        locDesc.setText(LocaleController.getString(R.string.MirrlyAutoPilotLocationDesc));
        locDesc.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        locDesc.setTextColor(textGray);
        locDesc.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        locCard.addView(locDesc, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 8));

        TextView locState = new TextView(context);
        boolean hasLoc = MirrlyNetworkIdentityHelper.hasLocationPermission(context);
        locState.setText(LocaleController.getString(hasLoc ? R.string.MirrlyAutoPilotLocationGranted : R.string.MirrlyAutoPilotLocationFallback));
        locState.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        locState.setTypeface(AndroidUtilities.bold());
        locState.setTextColor(hasLoc ? accentColor : textGray);
        locState.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        locCard.addView(locState, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        if (!hasLoc && context instanceof Activity) {
            ButtonWithCounterView locBtn = new ButtonWithCounterView(context, false, resourcesProvider);
            locBtn.setRound();
            locBtn.setColor(Theme.multAlpha(accentColor, 0.14f));
            locBtn.setTextColor(accentColor);
            locBtn.setText(LocaleController.getString(R.string.MirrlyAutoPilotLocationAllowBtn), false);
            locBtn.setOnClickListener(v -> ActivityCompat.requestPermissions(
                    (Activity) context,
                    new String[]{
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                    },
                    REQUEST_LOCATION_CODE
            ));
            locCard.addView(locBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 40, 0, 8, 0, 0));
        }
        root.addView(locCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        // Bottom actions: Recalibrate + Clear cache
        LinearLayout actionsRow = new LinearLayout(context);
        actionsRow.setOrientation(LinearLayout.HORIZONTAL);

        ButtonWithCounterView recalibrateBtn = new ButtonWithCounterView(context, true, resourcesProvider);
        recalibrateBtn.setRound();
        recalibrateBtn.setText(LocaleController.getString(R.string.MirrlyAutoPilotRecalibrateBtn), false);

        ButtonWithCounterView clearBtn = new ButtonWithCounterView(context, false, resourcesProvider);
        clearBtn.setRound();
        clearBtn.setColor(Theme.multAlpha(textBlack, 0.08f));
        clearBtn.setTextColor(textBlack);
        clearBtn.setText(LocaleController.getString(R.string.MirrlyAutoPilotClearCacheBtn), false);

        if (LocaleController.isRTL) {
            actionsRow.addView(clearBtn, LayoutHelper.createLinear(0, 46, 1f, 0, 0, 6, 0));
            actionsRow.addView(recalibrateBtn, LayoutHelper.createLinear(0, 46, 1.2f, 6, 0, 0, 0));
        } else {
            actionsRow.addView(recalibrateBtn, LayoutHelper.createLinear(0, 46, 1.2f, 0, 0, 6, 0));
            actionsRow.addView(clearBtn, LayoutHelper.createLinear(0, 46, 1f, 6, 0, 0, 0));
        }
        root.addView(actionsRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46));

        final BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, true, resourcesProvider, scrollView);

        Handler handler = new Handler(Looper.getMainLooper());
        final boolean[] alive = new boolean[]{true};
        final String[] lastJson = new String[]{""};
        final String[] lastAppliedTerminalKey = new String[]{""};

        Runnable renderRunnable = new Runnable() {
            @Override
            public void run() {
                if (!alive[0] || !sheet.isShowing()) {
                    return;
                }
                String json = MirrlyEngineController.getAutoCalibrationStatusJson();
                if (!TextUtils.equals(json, lastJson[0])) {
                    lastJson[0] = json;
                    bindStatusJson(context, json, accentColor, textBlack, textGray, dividerColor, subtitleView, progressBar, phaseViews, dcCard, decCard);
                    String terminalKey = MirrlyEngineController.extractTerminalCalibrationKey(json);
                    if (terminalKey != null && !TextUtils.equals(terminalKey, lastAppliedTerminalKey[0])) {
                        lastAppliedTerminalKey[0] = terminalKey;
                        MirrlyConfig.applyCalibratedProfileJson(json, false);
                    }
                }
                boolean isRunning = json != null && json.contains("\"state\":\"running\"");
                handler.postDelayed(this, isRunning ? 220L : 850L);
            }
        };

        recalibrateBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(recalibrateBtn);
            if (MirrlyConfig.autoPilotMode != 1) {
                MirrlyConfig.setAutoPilotMode(1);
                modeChooser.setOptions(
                        1,
                        LocaleController.getString(R.string.MirrlyAutoPilotModeOff),
                        LocaleController.getString(R.string.MirrlyAutoPilotModeFull),
                        LocaleController.getString(R.string.MirrlyAutoPilotModeRescue)
                );
                modeChooser.invalidate();
            }
            MirrlyEngineController.triggerAutoPilotAsync(true);
            BulletinFactory.of(sheet.getContainer(), resourcesProvider)
                    .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyAutoPilotRecalibStartedToast))
                    .show();
            handler.removeCallbacks(renderRunnable);
            handler.post(renderRunnable);
        });

        clearBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(clearBtn);
            MirrlyEngineController.resetAutoCalibrationCache();
            BulletinFactory.of(sheet.getContainer(), resourcesProvider)
                    .createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyAutoPilotCacheClearedToast))
                    .show();
            handler.removeCallbacks(renderRunnable);
            handler.post(renderRunnable);
        });

        sheet.setOnDismissListener(d -> {
            alive[0] = false;
            handler.removeCallbacksAndMessages(null);
        });
        handler.post(renderRunnable);
        sheet.show();
    }

    private static void bindStatusJson(
            Context context,
            String json,
            int accentColor,
            int textBlack,
            int textGray,
            int dividerColor,
            AnimatedTextView subtitleView,
            ProgressBar progressBar,
            TextView[] phaseViews,
            LinearLayout dcCard,
            LinearLayout decCard
    ) {
        if (TextUtils.isEmpty(json)) {
            return;
        }
        try {
            JSONObject obj = new JSONObject(json);
            String state = obj.optString("state", "idle");
            String phase = obj.optString("phase", "idle");
            int progress = Math.max(0, Math.min(100, obj.optInt("progress_percent", 0)));

            progressBar.setProgress(progress);
            String statusText;
            if ("running".equals(state)) {
                statusText = LocaleController.formatString(R.string.MirrlyAutoPilotStatusRunning, progress);
            } else if (MirrlyConfig.autoPilotMode == 2 && obj.optBoolean("emergency_rescue_applied", false)) {
                String rr = obj.optString("emergency_rescue_reason", "active");
                statusText = LocaleController.getString(R.string.MirrlyAutoPilotRescueRow) + ": " + rr;
            } else if (MirrlyConfig.autoPilotMode == 2) {
                statusText = LocaleController.getString(R.string.MirrlyAutoPilotModeRescue);
            } else if ("cached_ready".equals(state)) {
                statusText = LocaleController.getString(R.string.MirrlyAutoPilotStatusCached);
            } else if ("timed_out_partial_started".equals(state)) {
                statusText = LocaleController.getString(R.string.MirrlyAutoPilotStatusTimeout);
            } else if ("completed".equals(state)) {
                statusText = LocaleController.getString(R.string.MirrlyAutoPilotStatusDone);
            } else {
                statusText = LocaleController.getString(R.string.MirrlyAutoPilotStatusIdle);
            }
            subtitleView.setText(statusText, true);

            int currentIdx;
            switch (phase) {
                case "cache_check":
                case "ip_stack":
                    currentIdx = 0;
                    break;
                case "tls_dpi_matrix":
                    currentIdx = 1;
                    break;
                case "dc_and_media":
                    currentIdx = 2;
                    break;
                case "cellular_and_qos":
                case "qos_commit":
                    currentIdx = 3;
                    break;
                case "done":
                    currentIdx = 4;
                    break;
                default:
                    currentIdx = -1;
            }
            boolean doneAll = "completed".equals(state) || "cached_ready".equals(state) || "timed_out_partial_started".equals(state);
            for (int i = 0; i < phaseViews.length; i++) {
                boolean done = doneAll || currentIdx > i;
                boolean active = !doneAll && currentIdx == i && "running".equals(state);
                phaseViews[i].setTextColor(active ? accentColor : (done ? textBlack : textGray));
                phaseViews[i].setTypeface(active ? AndroidUtilities.bold() : null);
            }

            JSONObject profile = obj.optJSONObject("applied_profile");
            dcCard.removeAllViews();
            decCard.removeAllViews();

            JSONArray dcHealth = profile != null ? profile.optJSONArray("dc_health") : null;
            if (dcHealth == null || dcHealth.length() == 0) {
                TextView emptyDc = new TextView(context);
                emptyDc.setText(LocaleController.getString(R.string.MirrlyAutoPilotStatusIdle));
                emptyDc.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
                emptyDc.setTextColor(textGray);
                dcCard.addView(emptyDc);
            } else {
                for (int i = 0; i < dcHealth.length(); i++) {
                    JSONObject item = dcHealth.optJSONObject(i);
                    if (item == null) continue;
                    int dcId = item.optInt("dc_id", 0);
                    boolean isMedia = item.optBoolean("is_media", false);
                    boolean alive = item.optBoolean("alive", false);
                    long rtt = item.optLong("rtt_ms", -1L);
                    TextView tv = new TextView(context);
                    String label = "DC" + dcId + (isMedia ? " · Media" : " · Chat");
                    String right = alive && rtt >= 0 ? (rtt + " ms") : "offline";
                    tv.setText(label + "   —   " + right);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
                    tv.setTextColor(alive ? textBlack : textGray);
                    tv.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
                    dcCard.addView(tv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, i == 0 ? 0 : 4, 0, 0));
                }
            }

            JSONArray decisions = profile != null ? profile.optJSONArray("decisions") : null;
            if (decisions == null || decisions.length() == 0) {
                TextView emptyDec = new TextView(context);
                emptyDec.setText(LocaleController.getString(R.string.MirrlyAutoPilotDecisionsEmpty));
                emptyDec.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
                emptyDec.setTextColor(textGray);
                emptyDec.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
                decCard.addView(emptyDec);
            } else {
                for (int i = 0; i < decisions.length(); i++) {
                    JSONObject d = decisions.optJSONObject(i);
                    if (d == null) continue;
                    String decText = formatDecisionText(
                            d.optString("code", ""),
                            d.optString("setting", ""),
                            d.optString("value", ""),
                            d.optLong("metric_ms", -1L)
                    );
                    LinearLayout row = new LinearLayout(context);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    ImageView check = new ImageView(context);
                    check.setImageResource(R.drawable.msg_select);
                    check.setColorFilter(new PorterDuffColorFilter(accentColor, PorterDuff.Mode.SRC_IN));
                    TextView tv = new TextView(context);
                    tv.setText(decText);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
                    tv.setTextColor(textBlack);
                    tv.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
                    if (LocaleController.isRTL) {
                        row.addView(tv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 8, 0));
                        row.addView(check, LayoutHelper.createLinear(16, 16));
                    } else {
                        row.addView(check, LayoutHelper.createLinear(16, 16, 0, 0, 8, 0));
                        row.addView(tv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
                    }
                    decCard.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, i == 0 ? 0 : 6, 0, 0));
                    if (i + 1 < decisions.length()) {
                        View div = new View(context);
                        div.setBackgroundColor(dividerColor);
                        decCard.addView(div, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1, 0, 6, 0, 0));
                    }
                }
            }
        } catch (Throwable ignore) {
        }
    }

    private static String formatDecisionText(String code, String setting, String value, long metricMs) {
        switch (code) {
            case "ip_ipv4_only_blackhole":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecIpv4);
            case "ip_ipv6_first":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecIpv6);
            case "ip_dual_stack":
                return LocaleController.formatString(R.string.MirrlyAutoPilotDecDual, Math.max(0L, metricMs));
            case "http80_fallback_winner":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecHttp80);
            case "tls_padding_enabled":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecTlsPadOn);
            case "tls_padding_disabled":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecTlsPadOff);
            case "flowseal_per_dc_calibrated":
                return LocaleController.formatString(R.string.MirrlyAutoPilotDecPerDc, value);
            case "media_rescue_hardened":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecMedia);
            case "cellular_throttling_enabled":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecCellular);
            case "worker_media_gateway_selected":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecGateway);
            case "timeout_partial_commit":
                return LocaleController.getString(R.string.MirrlyAutoPilotDecTimeout);
            case "keepalive_nat_adapted":
                return LocaleController.formatString(R.string.MirrlyAutoPilotDecKeepalive, value);
            default:
                return LocaleController.formatString(R.string.MirrlyAutoPilotDecGeneric, setting, value);
        }
    }
}
