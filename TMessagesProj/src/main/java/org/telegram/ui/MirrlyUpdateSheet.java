package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.app.Activity;
import android.content.Context;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.widget.NestedScrollView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.browser.Browser;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateDownloader;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateManager;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateModels.DownloadPhase;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateModels.DownloadStatus;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateModels.ReleaseAsset;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateModels.ReleaseInfo;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.LineProgressView;
import org.telegram.ui.Components.Premium.StarParticlesView;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.util.Locale;

/**
 * Native frosted bottom sheet displaying available MirrlyGram GitHub release updates,
 * direct VirusTotal report link, APK download progress into public Downloads,
 * SHA-256 + release-signature verification, and installer launch.
 */
public final class MirrlyUpdateSheet implements NotificationCenter.NotificationCenterDelegate {

    private static java.lang.ref.WeakReference<BottomSheet> activeSheetRef;

    private final Activity activity;
    @Nullable private final Theme.ResourcesProvider resourcesProvider;
    private ReleaseInfo releaseInfo;
    private ReleaseAsset selectedAsset;
    private BottomSheet sheet;

    private AnimatedTextView metaTextView;
    private LinearLayout vtCard;
    private TextView vtBadgeView;
    private TextView changelogView;
    private LinearLayout progressBox;
    private AnimatedTextView progressLabel;
    private LineProgressView progressBar;
    private TextView statusNoteView;
    private ButtonWithCounterView primaryBtn;
    private ButtonWithCounterView secondaryBtn;

    private DownloadPhase lastNotifiedErrorPhase = DownloadPhase.IDLE;

    private MirrlyUpdateSheet(
            @NonNull Activity activity,
            @NonNull ReleaseInfo releaseInfo,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        this.activity = activity;
        this.releaseInfo = releaseInfo;
        this.resourcesProvider = resourcesProvider;
        this.selectedAsset = releaseInfo.recommendedAsset != null
                ? releaseInfo.recommendedAsset
                : (releaseInfo.assets.isEmpty() ? null : releaseInfo.assets.get(0));
    }

    public static void show(
            @Nullable Activity activity,
            @Nullable ReleaseInfo info,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || info == null) {
            return;
        }
        BottomSheet existing = activeSheetRef != null ? activeSheetRef.get() : null;
        if (existing != null && existing.isShowing()) {
            return;
        }
        new MirrlyUpdateSheet(activity, info, resourcesProvider).buildAndShow();
    }

    private void buildAndShow() {
        Context context = activity;
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(14), dp(20), dp(18));

        FrameLayout headerBox = new FrameLayout(context);
        headerBox.setClipChildren(false);
        headerBox.setClipToPadding(false);

        final StarParticlesView particles = MirrlyUiKit.createHeaderParticles(context, resourcesProvider, false);
        headerBox.addView(particles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 98, Gravity.CENTER));

        RLottieImageView iconView = new RLottieImageView(context);
        iconView.setAutoRepeat(true);
        iconView.setAnimation(R.raw.boosts, 72, 72);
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
                    .setDuration(400)
                    .setInterpolator(new OvershootInterpolator(2.2f))
                    .start();
        });
        headerBox.addView(iconView, LayoutHelper.createFrame(72, 72, Gravity.CENTER));
        root.addView(headerBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 98, 0, 0, 0, 2));

        TextView titleView = new TextView(context);
        titleView.setText(LocaleController.getString(R.string.MirrlyUpdateSheetTitle));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 4));

        metaTextView = new AnimatedTextView(context, true, true, true);
        metaTextView.setTextSize(dp(13.5f));
        metaTextView.setGravity(Gravity.CENTER);
        metaTextView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        ScaleStateListAnimator.apply(metaTextView, 0.02f, 1.0f);
        metaTextView.setOnClickListener(v -> {
            if (releaseInfo.assets.size() > 1) {
                showArchPickerMenu(v);
            }
        });
        root.addView(metaTextView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 24, 0, 0, 0, 12));

        vtCard = buildVirusTotalCard(context);
        root.addView(vtCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        NestedScrollView changelogScroll = new NestedScrollView(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int maxH = dp(190);
                int mode = MeasureSpec.getMode(heightMeasureSpec);
                int size = MeasureSpec.getSize(heightMeasureSpec);
                int boundedH = (mode == MeasureSpec.UNSPECIFIED) ? maxH : Math.min(size, maxH);
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(boundedH, MeasureSpec.AT_MOST));
            }
        };
        changelogScroll.setVerticalScrollBarEnabled(false);

        changelogView = new TextView(context);
        changelogView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        changelogView.setLineSpacing(dp(2.5f), 1f);
        changelogView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        changelogView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        changelogScroll.addView(changelogView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        root.addView(changelogScroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 14));

        progressBox = new LinearLayout(context);
        progressBox.setOrientation(LinearLayout.VERTICAL);
        progressBox.setPadding(dp(14), dp(10), dp(14), dp(10));
        progressBox.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, resourcesProvider));

        progressLabel = new AnimatedTextView(context, true, true, true);
        progressLabel.setTextSize(dp(13));
        progressLabel.setTypeface(AndroidUtilities.bold());
        progressLabel.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        progressLabel.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        progressBox.addView(progressLabel, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 20));

        progressBar = new LineProgressView(context);
        progressBar.setProgressColor(Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider));
        progressBar.setBackColor(Theme.multAlpha(Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider), 0.18f));
        progressBox.addView(progressBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 4, 0, 8, 0, 2));

        statusNoteView = new TextView(context);
        statusNoteView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        statusNoteView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        statusNoteView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        progressBox.addView(statusNoteView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 0));

        root.addView(progressBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        primaryBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, true);
        primaryBtn.setOnClickListener(v -> onPrimaryAction());
        root.addView(primaryBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 8));

        secondaryBtn = new ButtonWithCounterView(context, resourcesProvider).setRound().setNeutral();
        secondaryBtn.setOnClickListener(v -> onSecondaryAction());
        root.addView(secondaryBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 0));

        sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, root);
        activeSheetRef = new java.lang.ref.WeakReference<>(sheet);
        sheet.setOnShowListener(d -> {
            NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyUpdateDownloadProgress);
            NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyUpdateStateChanged);
            bindUiState(false);
        });
        sheet.setOnDismissListener(d -> {
            NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyUpdateDownloadProgress);
            NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyUpdateStateChanged);
            BottomSheet current = activeSheetRef != null ? activeSheetRef.get() : null;
            if (current == sheet) {
                activeSheetRef = null;
            }
        });

        bindUiState(false);
        sheet.show();
    }

    private LinearLayout buildVirusTotalCard(@NonNull Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(14), dp(11), dp(14), dp(11));
        card.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider, true));
        ScaleStateListAnimator.apply(card, 0.02f, 1.0f);

        ImageView shieldIcon = new ImageView(context);
        shieldIcon.setImageResource(R.drawable.outline_shield_check);
        shieldIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        shieldIcon.setColorFilter(new PorterDuffColorFilter(
                Theme.getColor(Theme.key_color_green, resourcesProvider),
                PorterDuff.Mode.SRC_IN
        ));

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView vtTitle = new TextView(context);
        vtTitle.setText(LocaleController.getString(R.string.MirrlyUpdateVirusTotalTitle));
        vtTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        vtTitle.setTypeface(AndroidUtilities.bold());
        vtTitle.setSingleLine(true);
        vtTitle.setEllipsize(TextUtils.TruncateAt.END);
        vtTitle.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        vtTitle.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        textCol.addView(vtTitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView vtSub = new TextView(context);
        vtSub.setText(LocaleController.getString(R.string.MirrlyUpdateVirusTotalSub));
        vtSub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        vtSub.setSingleLine(true);
        vtSub.setEllipsize(TextUtils.TruncateAt.END);
        vtSub.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        vtSub.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        textCol.addView(vtSub, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 1, 0, 0));

        vtBadgeView = new TextView(context);
        vtBadgeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f);
        vtBadgeView.setTypeface(AndroidUtilities.bold());
        vtBadgeView.setSingleLine(true);
        vtBadgeView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider));

        if (LocaleController.isRTL) {
            card.addView(vtBadgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL, 0, 0, 10, 0));
            card.addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 0, 0, 10, 0));
            card.addView(shieldIcon, LayoutHelper.createLinear(22, 22, Gravity.CENTER_VERTICAL));
        } else {
            card.addView(shieldIcon, LayoutHelper.createLinear(22, 22, Gravity.CENTER_VERTICAL, 0, 0, 12, 0));
            card.addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL));
            card.addView(vtBadgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL, 10, 0, 0, 0));
        }

        card.setOnClickListener(v -> openVirusTotalReport());
        card.setOnLongClickListener(v -> {
            showVirusTotalOptions(v);
            return true;
        });
        return card;
    }

    private void bindUiState(boolean animated) {
        if (selectedAsset != null) {
            String sizeText = selectedAsset.sizeBytes > 0
                    ? AndroidUtilities.formatFileSize(selectedAsset.sizeBytes)
                    : "";
            String meta = !sizeText.isEmpty()
                    ? LocaleController.formatString(R.string.MirrlyUpdateMetaLine, releaseInfo.versionName, sizeText, selectedAsset.arch.abiName)
                    : ("v" + releaseInfo.versionName + " • " + selectedAsset.arch.abiName);
            metaTextView.setText(meta, animated);

            if (!TextUtils.isEmpty(selectedAsset.virusTotalStats)) {
                vtBadgeView.setText(LocaleController.formatString(R.string.MirrlyUpdateVirusTotalStatsBadge, selectedAsset.virusTotalStats));
            } else {
                vtBadgeView.setText(LocaleController.getString(R.string.MirrlyUpdateVirusTotalBadge));
            }
            vtCard.setVisibility(View.VISIBLE);
        } else {
            metaTextView.setText("v" + releaseInfo.versionName, animated);
            vtCard.setVisibility(View.GONE);
        }

        String changelog = !TextUtils.isEmpty(releaseInfo.cleanChangelog)
                ? releaseInfo.cleanChangelog
                : LocaleController.getString(R.string.MirrlyUpdateChangelogEmpty);
        changelogView.setText(changelog);

        DownloadStatus status = MirrlyUpdateDownloader.getStatus();
        boolean matchesSelected = selectedAsset != null && TextUtils.equals(selectedAsset.name, status.assetName);
        if (!matchesSelected && (status.phase == DownloadPhase.READY || status.phase == DownloadPhase.ERROR)) {
            status = DownloadStatus.idle();
        }

        switch (status.phase) {
            case DOWNLOADING: {
                lastNotifiedErrorPhase = DownloadPhase.IDLE;
                progressBox.setVisibility(View.VISIBLE);
                progressBar.setVisibility(View.VISIBLE);
                progressLabel.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
                int pct = Math.max(0, Math.min(100, Math.round(status.progress * 100f)));
                progressLabel.setText(LocaleController.formatString(R.string.MirrlyUpdateProgressFmt, pct), animated);
                progressBar.setProgress(status.progress, animated);

                StringBuilder details = new StringBuilder();
                if (status.downloadedBytes > 0) {
                    details.append(AndroidUtilities.formatFileSize(status.downloadedBytes));
                    if (status.totalBytes > 0) {
                        details.append(" / ").append(AndroidUtilities.formatFileSize(status.totalBytes));
                    }
                }
                if (status.speedBytesPerSec > 0) {
                    if (details.length() > 0) {
                        details.append(" • ");
                    }
                    details.append(AndroidUtilities.formatFileSize(status.speedBytesPerSec)).append("/s");
                }
                if (status.etaSeconds > 0) {
                    if (details.length() > 0) {
                        details.append(" • ");
                    }
                    details.append(LocaleController.formatShortDuration((int) Math.min(Integer.MAX_VALUE, status.etaSeconds)));
                }
                statusNoteView.setVisibility(details.length() > 0 ? View.VISIBLE : View.GONE);
                statusNoteView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
                statusNoteView.setText(details.toString());

                primaryBtn.setText(LocaleController.getString(R.string.MirrlyUpdateBtnCancel), animated);
                secondaryBtn.setText(LocaleController.getString(R.string.MirrlyUpdateBtnLater), animated);
                break;
            }
            case VERIFYING: {
                lastNotifiedErrorPhase = DownloadPhase.IDLE;
                progressBox.setVisibility(View.VISIBLE);
                progressBar.setVisibility(View.GONE);
                progressLabel.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
                progressLabel.setText(LocaleController.getString(R.string.MirrlyUpdateVerifying), animated);
                statusNoteView.setVisibility(View.GONE);
                primaryBtn.setText(LocaleController.getString(R.string.MirrlyUpdateBtnCancel), animated);
                secondaryBtn.setText(LocaleController.getString(R.string.MirrlyUpdateBtnLater), animated);
                break;
            }
            case READY: {
                lastNotifiedErrorPhase = DownloadPhase.IDLE;
                progressBox.setVisibility(View.VISIBLE);
                progressBar.setVisibility(View.GONE);
                String savedText = !TextUtils.isEmpty(status.publicDisplayPath)
                        ? LocaleController.formatString(R.string.MirrlyUpdateSavedVerified, status.publicDisplayPath)
                        : LocaleController.getString(R.string.MirrlyUpdateSavedCacheOnly);
                progressLabel.setText(savedText, animated);
                progressLabel.setTextColor(Theme.getColor(Theme.key_color_green, resourcesProvider));
                statusNoteView.setVisibility(!TextUtils.isEmpty(status.verifiedSha256) ? View.VISIBLE : View.GONE);
                statusNoteView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
                if (!TextUtils.isEmpty(status.verifiedSha256)) {
                    String shortSha = status.verifiedSha256.length() > 16
                            ? status.verifiedSha256.substring(0, 8) + "..." + status.verifiedSha256.substring(status.verifiedSha256.length() - 8)
                            : status.verifiedSha256;
                    statusNoteView.setText("SHA-256: " + shortSha);
                }

                primaryBtn.setText(LocaleController.getString(R.string.MirrlyUpdateBtnInstall), animated);
                secondaryBtn.setText(LocaleController.getString(R.string.MirrlyUpdateBtnOpenDownloads), animated);
                break;
            }
            case ERROR: {
                progressBox.setVisibility(View.VISIBLE);
                progressBar.setVisibility(View.GONE);
                progressLabel.setTextColor(Theme.getColor(Theme.key_text_RedRegular, resourcesProvider));
                progressLabel.setText(
                        !TextUtils.isEmpty(status.errorMessage)
                                ? status.errorMessage
                                : LocaleController.getString(R.string.MirrlyUpdateErrNetwork),
                        animated
                );
                statusNoteView.setVisibility(View.GONE);
                primaryBtn.setText(LocaleController.getString(R.string.MirrlyUpdateBtnRetry), animated);
                secondaryBtn.setText(LocaleController.getString(R.string.MirrlyUpdateBtnOpenGithub), animated);

                if (lastNotifiedErrorPhase != DownloadPhase.ERROR) {
                    lastNotifiedErrorPhase = DownloadPhase.ERROR;
                    AndroidUtilities.shakeViewSpring(progressBox, -4);
                    BotWebViewVibrationEffect.APP_ERROR.vibrate();
                }
                break;
            }
            case IDLE:
            default: {
                lastNotifiedErrorPhase = DownloadPhase.IDLE;
                progressBox.setVisibility(View.GONE);
                progressLabel.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
                primaryBtn.setText(LocaleController.getString(R.string.MirrlyUpdateBtnDownload), animated);
                secondaryBtn.setText(LocaleController.getString(R.string.MirrlyUpdateBtnLater), animated);
                break;
            }
        }
    }

    private void onPrimaryAction() {
        AndroidUtilities.vibrateCursor(primaryBtn);
        DownloadStatus status = MirrlyUpdateDownloader.getStatus();
        if (status.phase == DownloadPhase.DOWNLOADING || status.phase == DownloadPhase.VERIFYING) {
            MirrlyUpdateDownloader.cancelDownload();
            return;
        }
        if (status.phase == DownloadPhase.READY
                && selectedAsset != null
                && TextUtils.equals(selectedAsset.name, status.assetName)
                && !TextUtils.isEmpty(status.stagedFilePath)) {
            if (!MirrlyUpdateDownloader.triggerInstall(activity, status.stagedFilePath)
                    && sheet != null
                    && sheet.getContainer() != null
                    && (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O
                            || activity.getPackageManager().canRequestPackageInstalls())) {
                BulletinFactory.of(sheet.getContainer(), resourcesProvider)
                        .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.ApkInstallFailed))
                        .show();
            }
            return;
        }
        if (selectedAsset == null) {
            Browser.openUrl(activity, releaseInfo.htmlUrl);
            sheet.dismiss();
            return;
        }
        MirrlyUpdateDownloader.startDownload(activity, selectedAsset);
    }

    private void onSecondaryAction() {
        AndroidUtilities.vibrateCursor(secondaryBtn);
        DownloadStatus status = MirrlyUpdateDownloader.getStatus();
        if (status.phase == DownloadPhase.READY && selectedAsset != null && TextUtils.equals(selectedAsset.name, status.assetName)) {
            MirrlyUpdateDownloader.openDownloadsFolder(activity);
            return;
        }
        if (status.phase == DownloadPhase.ERROR) {
            Browser.openUrl(activity, releaseInfo.htmlUrl);
            return;
        }
        MirrlyUpdateManager.getInstance().ignoreVersion(activity, releaseInfo.versionName);
        sheet.dismiss();
    }

    private void openVirusTotalReport() {
        if (selectedAsset == null) {
            return;
        }
        AndroidUtilities.vibrateCursor(vtCard);
        DownloadStatus status = MirrlyUpdateDownloader.getStatus();
        String verifiedSha = TextUtils.equals(selectedAsset.name, status.assetName) ? status.verifiedSha256 : null;
        Browser.openUrl(activity, selectedAsset.resolveVirusTotalUrl(verifiedSha));
    }

    private void showVirusTotalOptions(@NonNull View anchor) {
        if (selectedAsset == null || sheet == null || sheet.getContainer() == null) {
            return;
        }
        DownloadStatus status = MirrlyUpdateDownloader.getStatus();
        String verifiedSha = TextUtils.equals(selectedAsset.name, status.assetName) ? status.verifiedSha256 : null;
        String vtUrl = selectedAsset.resolveVirusTotalUrl(verifiedSha);
        String shaToCopy = !TextUtils.isEmpty(verifiedSha) ? verifiedSha : selectedAsset.expectedSha256;

        ItemOptions options = ItemOptions.makeOptions(sheet.getContainer(), resourcesProvider, anchor);
        options.add(R.drawable.msg_openin, LocaleController.getString(R.string.MirrlyAboutOpenLink), () -> Browser.openUrl(activity, vtUrl));
        options.add(R.drawable.msg_copy, LocaleController.getString(R.string.MirrlyUpdateCopyVtLink), () ->
                MirrlyUiKit.copyTextWithBulletin(
                        null,
                        vtUrl,
                        LocaleController.getString(R.string.MirrlyAboutLinkCopied),
                        sheet,
                        resourcesProvider
                )
        );
        if (!TextUtils.isEmpty(shaToCopy)) {
            options.add(R.drawable.msg_copy, LocaleController.getString(R.string.MirrlyUpdateCopySha256), () ->
                    MirrlyUiKit.copyTextWithBulletin(
                            null,
                            shaToCopy,
                            LocaleController.getString(R.string.MirrlyUpdateShaCopied),
                            sheet,
                            resourcesProvider
                    )
            );
        }
        options.setBlur(true).show();
    }

    private void showArchPickerMenu(@NonNull View anchor) {
        if (sheet == null || sheet.getContainer() == null || releaseInfo.assets.size() <= 1) {
            return;
        }
        ItemOptions options = ItemOptions.makeOptions(sheet.getContainer(), resourcesProvider, anchor);
        for (ReleaseAsset asset : releaseInfo.assets) {
            String sizeText = asset.sizeBytes > 0 ? AndroidUtilities.formatFileSize(asset.sizeBytes) : "";
            String label = !sizeText.isEmpty() ? (asset.arch.abiName + " (" + sizeText + ")") : asset.arch.abiName;
            options.addChecked(
                    selectedAsset != null && TextUtils.equals(selectedAsset.name, asset.name),
                    label,
                    () -> {
                        selectedAsset = asset;
                        bindUiState(true);
                    }
            );
        }
        options.setBlur(true).show();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (sheet == null || !sheet.isShowing()) {
            return;
        }
        if (id == NotificationCenter.mirrlyUpdateStateChanged) {
            ReleaseInfo latest = MirrlyUpdateManager.getInstance().getCachedReleaseInfo();
            if (latest != null) {
                boolean versionChanged = releaseInfo == null || !TextUtils.equals(releaseInfo.versionName, latest.versionName);
                releaseInfo = latest;
                if (versionChanged || selectedAsset == null) {
                    selectedAsset = latest.recommendedAsset != null
                            ? latest.recommendedAsset
                            : (latest.assets.isEmpty() ? null : latest.assets.get(0));
                }
            }
            bindUiState(true);
        } else if (id == NotificationCenter.mirrlyUpdateDownloadProgress) {
            bindUiState(true);
        }
    }
}
