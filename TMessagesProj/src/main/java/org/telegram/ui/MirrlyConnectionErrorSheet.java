package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.browser.Browser;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlyConnectionDiagnostics;
import org.telegram.messenger.mirrly.MirrlyConnectionWatchdog;
import org.telegram.messenger.mirrly.MirrlyEngineController;
import org.telegram.messenger.mirrly.MirrlyHaptics;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

/**
 * Native Telegram Frosted BottomSheet shown when proxy connection stalls or fails.
 * Explains the exact failure stage and offers Retry, Direct-via-VPN bypass (when VPN is active),
 * and one-tap sanitized diagnostic log submission to GitHub Issues.
 */
public final class MirrlyConnectionErrorSheet {

    private MirrlyConnectionErrorSheet() {
    }

    public static void show(@Nullable Context context, @NonNull MirrlyConnectionWatchdog.DiagnosisSnapshot snap) {
        show(context, null, snap);
    }

    public static void show(
            @Nullable Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull MirrlyConnectionWatchdog.DiagnosisSnapshot snap
    ) {
        if (context == null) {
            return;
        }
        if (context instanceof Activity) {
            Activity act = (Activity) context;
            if (act.isFinishing() || act.isDestroyed()) {
                return;
            }
        }

        final MirrlyUiKit.SheetScaffold scaffold = MirrlyUiKit.createSheetScaffold(
                context,
                resourcesProvider,
                R.drawable.msg_info,
                snap.title,
                LocaleController.formatString(R.string.MirrlyConnDiagStuckSub, Math.max(1L, snap.stuckDurationMs / 1000L)),
                true
        );

        int textBlack = Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider);
        int textGray = Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider);

        // Explanation card
        LinearLayout infoCard = new LinearLayout(context);
        infoCard.setOrientation(LinearLayout.VERTICAL);
        infoCard.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider, false));
        infoCard.setPadding(dp(14), dp(12), dp(14), dp(12));

        TextView detailView = new TextView(context);
        detailView.setText(snap.detail);
        detailView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        detailView.setLineSpacing(dp(2), 1.0f);
        detailView.setTextColor(textBlack);
        detailView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        infoCard.addView(detailView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        if (!TextUtils.isEmpty(snap.stageLine)) {
            TextView stageView = new TextView(context);
            stageView.setText(LocaleController.formatString(R.string.MirrlyConnDiagStageLine, snap.stageLine));
            stageView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f);
            stageView.setTextColor(textGray);
            stageView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            infoCard.addView(stageView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 8, 0, 0));
        }
        scaffold.body.addView(infoCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 14, 4, 14, 10));

        // Primary CTA: Retry connection
        ButtonWithCounterView retryBtn = new ButtonWithCounterView(context, true, resourcesProvider);
        retryBtn.setRound();
        retryBtn.setText(LocaleController.getString(R.string.MirrlyConnDiagRetryBtn), false);
        retryBtn.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            scaffold.sheet.dismiss();
            MirrlyConnectionWatchdog.resetCooldownForUserRetry();
            if (MirrlyConfig.autoPilotMode == 1) {
                MirrlyEngineController.triggerAutoPilotAsync(true);
            } else {
                MirrlyEngineController.hardRestartCurrentProxyAsync("manual_retry");
            }
            BulletinFactory.global()
                    .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyConnDiagRetryingToast))
                    .show();
        });
        scaffold.body.addView(retryBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 14, 0, 14, 8));

        // VPN direct bypass CTA when external VPN is active and proxy is enabled
        if (snap.vpnActive && SharedConfig.isProxyEnabled()) {
            ButtonWithCounterView directVpnBtn = new ButtonWithCounterView(context, false, resourcesProvider);
            directVpnBtn.setRound();
            directVpnBtn.setColor(Theme.multAlpha(Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider), 0.14f));
            directVpnBtn.setTextColor(Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider));
            directVpnBtn.setText(LocaleController.getString(R.string.MirrlyConnDiagDirectVpnBtn), false);
            directVpnBtn.setOnClickListener(v -> {
                MirrlyHaptics.performKeyboardTap(v);
                SharedPreferences.Editor editor = MessagesController.getGlobalMainSettings().edit();
                editor.putBoolean("proxy_enabled", false);
                editor.apply();
                if (SharedConfig.currentProxy != null && SharedConfig.currentProxy.settings != null) {
                    ConnectionsManager.setProxySettings(false, SharedConfig.currentProxy.settings);
                }
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
                scaffold.sheet.dismiss();
                BulletinFactory.global()
                        .createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyConnDiagDirectVpnToast))
                        .show();
            });
            scaffold.body.addView(directVpnBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44, 14, 0, 14, 8));
        }

        // Send log to GitHub Issues button
        ButtonWithCounterView sendIssueBtn = new ButtonWithCounterView(context, false, resourcesProvider);
        sendIssueBtn.setRound();
        sendIssueBtn.setColor(Theme.multAlpha(textBlack, 0.08f));
        sendIssueBtn.setTextColor(textBlack);
        sendIssueBtn.setText(LocaleController.getString(R.string.MirrlyConnDiagSendGithubBtn), false);
        sendIssueBtn.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            sendIssueBtn.setLoading(true);
            Utilities.globalQueue.postRunnable(() -> {
                MirrlyConnectionDiagnostics.IssuePayload payload = MirrlyConnectionDiagnostics.buildGitHubIssue(
                        context,
                        snap.code + " | " + snap.stageLine,
                        snap.stuckDurationMs
                );
                AndroidUtilities.runOnUIThread(() -> {
                    sendIssueBtn.setLoading(false);
                    if (payload.bodyTruncatedForUrl) {
                        AndroidUtilities.addToClipboard(payload.fullMarkdownBody);
                        BulletinFactory.global()
                                .createSimpleBulletin(R.raw.copy, LocaleController.getString(R.string.MirrlyConnDiagCopiedTruncatedToast))
                                .show();
                    }
                    scaffold.sheet.dismiss();
                    Browser.openUrl(context, payload.url);
                });
            });
        });
        scaffold.body.addView(sendIssueBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44, 14, 0, 14, 6));

        // Secondary rows: Copy full log + Share .txt file
        TextCell copyRow = new TextCell(context, resourcesProvider);
        copyRow.setColors(Theme.key_windowBackgroundWhiteGrayIcon, Theme.key_dialogTextBlack);
        copyRow.setTextAndIcon(LocaleController.getString(R.string.MirrlyConnDiagCopyFullLog), R.drawable.msg_copy, true);
        copyRow.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            Utilities.globalQueue.postRunnable(() -> {
                String report = MirrlyConnectionDiagnostics.buildFullConnectionReport(
                        context,
                        snap.code + " | " + snap.stageLine,
                        snap.stuckDurationMs
                );
                AndroidUtilities.runOnUIThread(() -> {
                    AndroidUtilities.addToClipboard(report);
                    BulletinFactory.of(scaffold.sheet.getContainer(), resourcesProvider)
                            .createSimpleBulletin(R.raw.copy, LocaleController.getString(R.string.MirrlyFeedbackCopiedToast))
                            .show();
                });
            });
        });
        scaffold.body.addView(copyRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextCell shareFileRow = new TextCell(context, resourcesProvider);
        shareFileRow.setColors(Theme.key_windowBackgroundWhiteGrayIcon, Theme.key_dialogTextBlack);
        shareFileRow.setTextAndIcon(LocaleController.getString(R.string.MirrlyConnDiagShareFile), R.drawable.msg_share, false);
        shareFileRow.setOnClickListener(v -> {
            MirrlyHaptics.performKeyboardTap(v);
            Utilities.globalQueue.postRunnable(() -> {
                String report = MirrlyConnectionDiagnostics.buildFullConnectionReport(
                        context,
                        snap.code + " | " + snap.stageLine,
                        snap.stuckDurationMs
                );
                AndroidUtilities.runOnUIThread(() -> {
                    scaffold.sheet.dismiss();
                    MirrlyConnectionDiagnostics.shareReportAsTextFile(context, report);
                });
            });
        });
        scaffold.body.addView(shareFileRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        scaffold.sheet.show();
    }
}
