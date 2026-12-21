package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.mirrly.MirrlyBotPostModels;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.ScheduledBotPost;
import org.telegram.messenger.mirrly.MirrlyBotPostScheduler;
import org.telegram.messenger.mirrly.MirrlyBotPostStore;
import org.telegram.messenger.mirrly.MirrlyStandaloneBotStore;
import org.telegram.messenger.mirrly.MirrlyStandaloneBotStore.StandaloneBotSummary;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.Premium.StarParticlesView;

import java.util.ArrayList;

/**
 * Native Telegram FrostedBottomSheet showing locally queued/missed bot channel posts
 * with per-item ItemOptions controls and Doze battery exemption status.
 */
public final class MirrlyBotScheduleQueueSheet {

    private MirrlyBotScheduleQueueSheet() {
    }

    public static void show(
            @Nullable BaseFragment fragment,
            int botAccountId,
            long channelId,
            @Nullable String highlightPostId
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        final Context context = fragment.getParentActivity();
        final Theme.ResourcesProvider rp = fragment.getResourceProvider();

        final MirrlyUiKit.FrostedBottomSheet sheet = new MirrlyUiKit.FrostedBottomSheet(context, false, rp);
        sheet.setApplyBottomPadding(false);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, dp(6), 0, dp(12));

        HeaderCell header = new HeaderCell(context, rp);
        header.setText(LocaleController.getString(R.string.MirrlyBotPostQueueTitle));
        root.addView(header, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Battery optimization banner (visible only when Doze exemption missing & pending posts exist)
        LinearLayout batteryBanner = new LinearLayout(context);
        batteryBanner.setOrientation(LinearLayout.HORIZONTAL);
        batteryBanner.setGravity(Gravity.CENTER_VERTICAL);
        batteryBanner.setPadding(dp(14), dp(10), dp(14), dp(10));
        int warnColor = Theme.getColor(Theme.key_color_orange, rp);
        if (warnColor == 0) {
            warnColor = Color.parseColor("#E68A00");
        }
        GradientDrawable warnBg = new GradientDrawable();
        warnBg.setCornerRadius(dp(12));
        warnBg.setColor(Theme.multAlpha(warnColor, 0.12f));
        warnBg.setStroke(dp(0.5f), Theme.multAlpha(warnColor, 0.35f));
        batteryBanner.setBackground(warnBg);

        ImageView warnIcon = new ImageView(context);
        warnIcon.setImageResource(R.drawable.msg_info);
        warnIcon.setColorFilter(new PorterDuffColorFilter(warnColor, PorterDuff.Mode.SRC_IN));
        batteryBanner.addView(warnIcon, LayoutHelper.createLinear(20, 20, 0, 0, 10, 0));

        TextView warnText = new TextView(context);
        warnText.setText(LocaleController.getString(R.string.MirrlyBotPostQueueBatteryWarn));
        warnText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        warnText.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, rp));
        batteryBanner.addView(warnText, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        TextView allowBtn = new TextView(context);
        allowBtn.setText(LocaleController.getString(R.string.MirrlyBotPostQueueBatteryAction));
        allowBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        allowBtn.setTypeface(AndroidUtilities.bold());
        allowBtn.setTextColor(Theme.getColor(Theme.key_featuredStickers_buttonText, rp));
        allowBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        allowBtn.setBackground(Theme.createRoundRectDrawable(
                dp(8), Theme.getColor(Theme.key_featuredStickers_addButton, rp)));
        ScaleStateListAnimator.apply(allowBtn, 0.03f, 1.0f);
        allowBtn.setOnClickListener(v -> requestBatteryExemption(context));
        batteryBanner.addView(allowBtn, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 10, 0, 0, 0));

        root.addView(batteryBanner, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 4, 16, 8));

        // Animated empty state (StarParticlesView + interactive Utyan RLottie + compact label)
        FrameLayout emptyContainer = new FrameLayout(context);
        final StarParticlesView[] emptyParticles = new StarParticlesView[1];
        if (SharedConfig.animationsEnabled() && LiteMode.isEnabled(LiteMode.FLAG_PARTICLES)) {
            emptyParticles[0] = MirrlyUiKit.createHeaderParticles(context, rp, false);
            emptyContainer.addView(emptyParticles[0], LayoutHelper.createFrame(
                    LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        }

        LinearLayout emptyContent = new LinearLayout(context);
        emptyContent.setOrientation(LinearLayout.VERTICAL);
        emptyContent.setGravity(Gravity.CENTER);
        emptyContent.setPadding(dp(24), dp(22), dp(24), dp(22));

        RLottieImageView emptyLottie = new RLottieImageView(context);
        emptyLottie.setAnimation(R.raw.utyan_schedule, 68, 68);
        emptyLottie.setAutoRepeat(false);
        ScaleStateListAnimator.apply(emptyLottie, 0.04f, 1.3f);
        emptyLottie.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            emptyLottie.playAnimation();
            if (emptyParticles[0] != null) {
                emptyParticles[0].flingParticles(110f);
            }
            if (SharedConfig.animationsEnabled()) {
                v.animate().scaleX(1.12f).scaleY(1.12f).setDuration(90)
                        .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f)
                                .setDuration(240)
                                .setInterpolator(new OvershootInterpolator(2.2f))
                                .start())
                        .start();
            }
        });
        emptyContent.addView(emptyLottie, LayoutHelper.createLinear(68, 68));

        TextView emptyView = new TextView(context);
        emptyView.setText(LocaleController.getString(R.string.MirrlyBotPostQueueEmpty));
        emptyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        emptyView.setTextColor(Theme.getColor(Theme.key_dialogTextGray2, rp));
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(0, dp(10), 0, 0);
        emptyContent.addView(emptyView, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        emptyContainer.addView(emptyContent, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER));

        RecyclerListView listView = new RecyclerListView(context, rp);
        listView.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        listView.setVerticalScrollBarEnabled(false);
        listView.setClipToPadding(false);
        listView.setPadding(dp(16), dp(2), dp(16), dp(8));
        if (listView.getItemAnimator() instanceof DefaultItemAnimator) {
            DefaultItemAnimator animator = (DefaultItemAnimator) listView.getItemAnimator();
            animator.setSupportsChangeAnimations(false);
            animator.setAddDuration(240);
            animator.setRemoveDuration(200);
            animator.setMoveDuration(240);
            animator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        }

        final ArrayList<ScheduledBotPost> items = new ArrayList<>();
        final int[] listHeight = new int[]{dp(320)};

        final RecyclerListView.SelectionAdapter adapter = new RecyclerListView.SelectionAdapter() {
            @Override
            public boolean isEnabled(RecyclerView.ViewHolder holder) {
                return true;
            }

            @Override
            public int getItemCount() {
                return items.size();
            }

            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                QueueRowView row = new QueueRowView(context, rp);
                row.setLayoutParams(new RecyclerView.LayoutParams(
                        RecyclerView.LayoutParams.MATCH_PARENT,
                        RecyclerView.LayoutParams.WRAP_CONTENT
                ));
                return new RecyclerListView.Holder(row);
            }

            @Override
            public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
                if (position < 0 || position >= items.size()) {
                    return;
                }
                ScheduledBotPost post = items.get(position);
                ((QueueRowView) holder.itemView).bind(
                        post,
                        channelId == 0,
                        !TextUtils.isEmpty(highlightPostId) && highlightPostId.equals(post.id)
                );
            }
        };
        listView.setAdapter(adapter);

        FrameLayout listContainer = new FrameLayout(context);
        listContainer.addView(emptyContainer, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, 186, Gravity.CENTER));
        listContainer.addView(listView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        root.addView(listContainer, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final Runnable reload = () -> {
            items.clear();
            ArrayList<ScheduledBotPost> loaded = channelId != 0L
                    ? MirrlyBotPostStore.getScheduledPostsForChannelAcrossBots(channelId)
                    : MirrlyBotPostStore.getAllScheduledPostsAcrossAccounts();
            items.addAll(loaded);
            adapter.notifyDataSetChanged();

            boolean empty = items.isEmpty();
            emptyContainer.setVisibility(empty ? View.VISIBLE : View.GONE);
            if (empty && SharedConfig.animationsEnabled()) {
                emptyLottie.playAnimation();
            }
            listView.setVisibility(empty ? View.GONE : View.VISIBLE);

            boolean hasActiveWait = false;
            for (int i = 0; i < items.size(); i++) {
                int st = items.get(i).state;
                if (st == MirrlyBotPostModels.STATE_PENDING || st == MirrlyBotPostModels.STATE_WAITING_NETWORK) {
                    hasActiveWait = true;
                    break;
                }
            }
            batteryBanner.setVisibility(hasActiveWait && !isIgnoringBatteryOptimizations(context)
                    ? View.VISIBLE : View.GONE);

            ViewGroup.LayoutParams lp = listView.getLayoutParams();
            if (lp != null) {
                int maxH = Math.min(dp(380), Math.round(AndroidUtilities.displaySize.y * 0.55f));
                lp.height = items.size() <= 4 ? ViewGroup.LayoutParams.WRAP_CONTENT : maxH;
                listView.setLayoutParams(lp);
            }
        };

        listView.setOnItemClickListener((view, position) -> {
            if (position < 0 || position >= items.size()) {
                return;
            }
            ScheduledBotPost post = items.get(position);
            vFeedback(view);
            ItemOptions opts = ItemOptions.makeOptions(sheet.getContainer(), rp, view);
            opts.setBlur(true);
            opts.setScrimViewBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, rp));
            opts.add(R.drawable.msg_send, LocaleController.getString(R.string.MirrlyBotPostQueuePublishNow), () -> {
                MirrlyBotPostScheduler.publishScheduledPostNow(context, post.draft.botAccountId, post.id, (msgId, err) -> {
                    if (msgId > 0) {
                        BulletinFactory.of(sheet.getContainer(), rp)
                                .createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyBotPostPublishedDone))
                                .show();
                    } else if (!TextUtils.isEmpty(err)) {
                        BulletinFactory.of(sheet.getContainer(), rp)
                                .createSimpleBulletin(R.raw.error, err)
                                .show();
                    }
                    reload.run();
                });
            });
            opts.add(R.drawable.msg_calendar2, LocaleController.getString(R.string.MirrlyBotPostQueueReschedule), () -> {
                MirrlyBotSchedulePickerSheet.show(fragment, post.scheduledAtMillis, newMillis -> {
                    MirrlyBotPostScheduler.reschedulePost(context, post.draft.botAccountId, post.id, newMillis);
                    reload.run();
                });
            });
            opts.add(R.drawable.msg_view_file, LocaleController.getString(R.string.MirrlyBotPostQueuePreview), () -> {
                sheet.dismiss();
                fragment.presentFragment(new MirrlyBotPostPreviewActivity(post.draft, post.id));
            });
            opts.add(R.drawable.msg_delete, LocaleController.getString(R.string.MirrlyBotPostQueueDelete), true, () -> {
                MirrlyBotPostScheduler.deleteScheduledPost(context, post.draft.botAccountId, post.id);
                reload.run();
            });
            opts.show();
        });

        final NotificationCenter.NotificationCenterDelegate storeObserver = (id, acc, args) -> {
            if (id == NotificationCenter.mirrlyBotPostStoreDidUpdate) {
                reload.run();
            }
        };
        NotificationCenter.getGlobalInstance().addObserver(storeObserver, NotificationCenter.mirrlyBotPostStoreDidUpdate);
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            NotificationCenter.getInstance(a).addObserver(storeObserver, NotificationCenter.mirrlyBotPostStoreDidUpdate);
        }
        sheet.setOnDismissListener(d -> {
            NotificationCenter.getGlobalInstance().removeObserver(storeObserver, NotificationCenter.mirrlyBotPostStoreDidUpdate);
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                NotificationCenter.getInstance(a).removeObserver(storeObserver, NotificationCenter.mirrlyBotPostStoreDidUpdate);
            }
        });

        reload.run();
        sheet.setCustomView(root);
        sheet.show();
    }

    private static void vFeedback(@NonNull View view) {
        AndroidUtilities.vibrateCursor(view);
    }

    private static boolean isIgnoringBatteryOptimizations(@NonNull Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true;
        }
        try {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(context.getPackageName());
        } catch (Throwable ignore) {
            return true;
        }
    }

    private static void requestBatteryExemption(@NonNull Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return;
        }
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + context.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private static final class QueueRowView extends FrameLayout {

        private final Theme.ResourcesProvider rp;
        private final LinearLayout card;
        private final TextView timeView;
        private final TextView stateBadge;
        private final TextView titlePreview;
        private final TextView metaView;

        QueueRowView(@NonNull Context context, @Nullable Theme.ResourcesProvider rp) {
            super(context);
            this.rp = rp;
            setPadding(0, dp(3), 0, dp(3));

            card = new LinearLayout(context);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12), dp(8), dp(12), dp(8));
            card.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, rp));
            ScaleStateListAnimator.apply(card, 0.02f, 1.3f);

            LinearLayout topRow = new LinearLayout(context);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            timeView = new TextView(context);
            timeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            timeView.setTypeface(AndroidUtilities.bold());
            timeView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, rp));

            stateBadge = new TextView(context);
            stateBadge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
            stateBadge.setTypeface(AndroidUtilities.bold());
            stateBadge.setPadding(dp(8), dp(2), dp(8), dp(2));

            topRow.addView(timeView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
            topRow.addView(stateBadge, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 8, 0, 0, 0));
            card.addView(topRow, LayoutHelper.createLinear(
                    LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            titlePreview = new TextView(context);
            titlePreview.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
            titlePreview.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, rp));
            titlePreview.setMaxLines(2);
            titlePreview.setEllipsize(TextUtils.TruncateAt.END);
            titlePreview.setPadding(0, dp(4), 0, dp(2));
            card.addView(titlePreview, LayoutHelper.createLinear(
                    LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            metaView = new TextView(context);
            metaView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            metaView.setTextColor(Theme.getColor(Theme.key_dialogTextGray2, rp));
            metaView.setSingleLine(true);
            metaView.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(metaView, LayoutHelper.createLinear(
                    LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            addView(card, LayoutHelper.createFrame(
                    LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }

        void bind(@NonNull ScheduledBotPost post, boolean showChannelName, boolean highlighted) {
            String timePart = LocaleController.getInstance().getFormatterDay().format(post.scheduledAtMillis);
            String datePart = LocaleController.formatDateForBan(post.scheduledAtMillis / 1000L);
            timeView.setText(timePart + ", " + datePart);

            int stateColor;
            int stateLabelRes;
            switch (post.state) {
                case MirrlyBotPostModels.STATE_WAITING_NETWORK:
                    stateColor = Theme.getColor(Theme.key_botKeyboard_button_primary, rp);
                    stateLabelRes = R.string.MirrlyBotPostStateWaitingNet;
                    break;
                case MirrlyBotPostModels.STATE_SENDING:
                    stateColor = Theme.getColor(Theme.key_botKeyboard_button_primary, rp);
                    stateLabelRes = R.string.MirrlyBotPostStateSending;
                    break;
                case MirrlyBotPostModels.STATE_MISSED_OVERDUE:
                    stateColor = Theme.getColor(Theme.key_text_RedRegular, rp);
                    stateLabelRes = R.string.MirrlyBotPostStateMissed;
                    break;
                case MirrlyBotPostModels.STATE_FAILED:
                    stateColor = Theme.getColor(Theme.key_text_RedRegular, rp);
                    stateLabelRes = R.string.MirrlyBotPostStateFailed;
                    break;
                case MirrlyBotPostModels.STATE_PENDING:
                default:
                    stateColor = Theme.getColor(Theme.key_botKeyboard_button_success, rp);
                    stateLabelRes = R.string.MirrlyBotPostStatePending;
                    break;
            }
            stateBadge.setText(LocaleController.getString(stateLabelRes));
            stateBadge.setTextColor(stateColor);
            stateBadge.setBackground(Theme.createRoundRectDrawable(
                    dp(7), Theme.multAlpha(stateColor, 0.14f)));

            String snippet = !TextUtils.isEmpty(post.draft.text)
                    ? post.draft.text.replace('\n', ' ').trim()
                    : (!TextUtils.isEmpty(post.draft.mediaFileName) ? post.draft.mediaFileName : post.draft.channelTitle);
            titlePreview.setText(snippet);

            int btnCount = post.draft.getTotalButtonCount();
            StringBuilder meta = new StringBuilder();
            if (showChannelName && !TextUtils.isEmpty(post.draft.channelTitle)) {
                meta.append(post.draft.channelTitle);
            }
            if (post.draft.isStandaloneBot()) {
                StandaloneBotSummary summary = post.draft.standaloneBotId > 0L
                        ? MirrlyStandaloneBotStore.getInstance().getBotSummary(post.draft.standaloneBotId)
                        : null;
                if (summary != null) {
                    if (meta.length() > 0) meta.append(" · ");
                    meta.append(summary.displayHandle());
                }
            } else {
                TLRPC.User botUser = UserConfig.getInstance(post.draft.botAccountId).getCurrentUser();
                if (botUser != null && !TextUtils.isEmpty(botUser.username)) {
                    if (meta.length() > 0) meta.append(" · ");
                    meta.append("@").append(botUser.username);
                }
            }
            if (btnCount > 0) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(LocaleController.formatPluralString("MirrlyBotPostButtonCount", btnCount, btnCount));
            }
            if (post.draft.hasMedia()) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(LocaleController.getString(R.string.MirrlyBotPostMediaHeader));
            }
            if (!TextUtils.isEmpty(post.lastError) && (post.state == MirrlyBotPostModels.STATE_FAILED
                    || post.state == MirrlyBotPostModels.STATE_MISSED_OVERDUE)) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(post.lastError);
            }
            metaView.setText(meta.toString());

            if (highlighted) {
                int accent = Theme.getColor(Theme.key_featuredStickers_addButton, rp);
                GradientDrawable gd = new GradientDrawable();
                gd.setCornerRadius(dp(12));
                gd.setColor(MirrlyUiKit.resolveTranslucentSurfaceColor(rp));
                gd.setStroke(dp(1.5f), ColorUtils.setAlphaComponent(accent, 0xCC));
                card.setBackground(gd);
            } else {
                card.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, rp));
            }
        }
    }
}
