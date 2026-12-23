package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.ImageLoader;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.browser.Browser;
import org.telegram.messenger.mirrly.MirrlyBotPostDispatcher;
import org.telegram.messenger.mirrly.MirrlyBotPostModels;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.BotChannelPostDraft;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.ScheduledBotPost;
import org.telegram.messenger.mirrly.MirrlyBotPostScheduler;
import org.telegram.messenger.mirrly.MirrlyBotPostStore;
import org.telegram.messenger.mirrly.MirrlyStandaloneBotStore;
import org.telegram.messenger.mirrly.MirrlyStandaloneBotStore.StandaloneBotSummary;
import org.telegram.messenger.mirrly.MirrlyVaultStorage;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_keyboard;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeDescription;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackgroundGradientDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.utils.wallpaper.drawable.MotionBackgroundDrawable;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.SectionsScrollView;
import org.telegram.ui.Components.WallpaperParallaxEffect;
import org.telegram.ui.Components.blur3.capture.IBlur3Capture;
import org.telegram.ui.Components.blur3.utils.Blur3Utils;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;
import org.telegram.ui.Stories.recorder.StoryEntry;

import java.io.File;
import java.util.ArrayList;

/**
 * Full-screen native Telegram chat preview for a bot channel post with frosted SimpleActionBar,
 * wallpaper gyroscope parallax, spring entrance on ChatMessageCell, compact bottom CTAs with
 * CellFlickerDrawable sweep, SuperRipple, and native BotWebView haptics.
 */
public class MirrlyBotPostPreviewActivity extends BaseFragment {

    private final BotChannelPostDraft draft;
    @Nullable
    private final String scheduledPostId;
    @Nullable
    private final MessageObject editingSourceMessage;
    @Nullable
    private Runnable onDoneCallback;

    private FrameLayout chatRoot;
    private WallpaperLayerView wallpaperView;
    private SectionsScrollView scrollView;
    private ChatMessageCell messageCell;
    private ButtonWithCounterView publishBtn;
    @Nullable
    private ButtonWithCounterView scheduleBtn;
    private LinearLayout bottomBar;

    @Nullable
    private WallpaperParallaxEffect parallaxEffect;
    private BackgroundGradientDrawable.Disposable backgroundGradientDisposable;
    private Drawable backgroundDrawable;
    private ColorDrawable compactBackground;
    private volatile boolean destroyed;
    private boolean isPublishing;
    private boolean playedMessageEntrance;

    public MirrlyBotPostPreviewActivity(@NonNull BotChannelPostDraft draft) {
        this(draft, null, null);
    }

    public MirrlyBotPostPreviewActivity(
            @NonNull BotChannelPostDraft draft,
            @Nullable String scheduledPostId
    ) {
        this(draft, scheduledPostId, null);
    }

    public MirrlyBotPostPreviewActivity(
            @NonNull BotChannelPostDraft draft,
            @Nullable String scheduledPostId,
            @Nullable MessageObject editingSourceMessage
    ) {
        this.draft = draft.copy();
        this.scheduledPostId = scheduledPostId;
        this.editingSourceMessage = editingMessageOrNull(editingSourceMessage);
    }

    @Nullable
    private static MessageObject editingMessageOrNull(@Nullable MessageObject msg) {
        return msg;
    }

    public void setOnDoneCallback(@Nullable Runnable onDoneCallback) {
        this.onDoneCallback = onDoneCallback;
    }

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    protected boolean useFadeDrawableForActionBar() {
        return true;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    @Override
    public boolean hasOwnBackground() {
        return true;
    }

    @Override
    protected SectionsScrollView getScrollViewForSimpleGlass() {
        return scrollView;
    }

    @Override
    public View createView(Context context) {
        destroyed = false;
        playedMessageEntrance = false;
        final Theme.ResourcesProvider rp = getResourceProvider();

        final int previewAccount = resolvePreviewAccount();
        final TLRPC.Chat channelChat = MessagesController.getInstance(previewAccount).getChat(draft.channelId);
        final String channelTitle = channelChat != null && !TextUtils.isEmpty(channelChat.title)
                ? channelChat.title
                : (!TextUtils.isEmpty(draft.channelTitle) ? draft.channelTitle : ("Channel " + draft.channelId));

        simpleActionBar.setBackButtonImage(R.drawable.ic_ab_back);
        simpleActionBar.setOccupyStatusBar(true);
        simpleActionBar.setTitle(channelTitle);
        simpleActionBar.setSubtitle(buildPreviewSubtitle());
        if (draft.isStandaloneBot() && simpleActionBar.getSubtitleTextView() != null) {
            simpleActionBar.getSubtitleTextView().setOnClickListener(v -> {
                AndroidUtilities.vibrateCursor(v);
                openBotTokenSettings();
            });
        }
        simpleActionBar.setTitleMinSideInset(dp(64));
        simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1 && !isPublishing) {
                    finishFragment();
                }
            }
        });

        BackupImageView avatarView = new BackupImageView(context);
        avatarView.setRoundRadius(dp(18));
        AvatarDrawable avatarDrawable = new AvatarDrawable();
        if (channelChat != null) {
            avatarDrawable.setInfo(previewAccount, channelChat);
            avatarView.setForUserOrChat(channelChat, avatarDrawable);
        } else {
            TLRPC.TL_channel fake = new TLRPC.TL_channel();
            fake.id = draft.channelId;
            fake.title = channelTitle;
            avatarDrawable.setInfo(fake);
            avatarView.setImageDrawable(avatarDrawable);
        }
        ScaleStateListAnimator.apply(avatarView, 0.04f, 1.3f);
        avatarView.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            if (SharedConfig.animationsEnabled()) {
                v.animate().scaleX(1.08f).scaleY(1.08f).setDuration(90)
                        .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f)
                                .setDuration(220)
                                .setInterpolator(new OvershootInterpolator(2.0f))
                                .start())
                        .start();
            }
        });
        simpleActionBar.addView(avatarView, LayoutHelper.createFrame(
                36, 36, Gravity.TOP | (LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT),
                LocaleController.isRTL ? 10 : 0, 0, LocaleController.isRTL ? 0 : 10, 0
        ));

        chatRoot = new FrameLayout(context) {
            @Override
            protected void onSizeChanged(int w, int h, int oldw, int oldh) {
                super.onSizeChanged(w, h, oldw, oldh);
                if (parallaxEffect != null && wallpaperView != null && w > 0 && h > 0) {
                    float scale = parallaxEffect.getScale(w, h);
                    wallpaperView.setScaleX(scale);
                    wallpaperView.setScaleY(scale);
                }
            }
        };

        wallpaperView = new WallpaperLayerView(context);
        chatRoot.addView(wallpaperView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        parallaxEffect = new WallpaperParallaxEffect(context);
        parallaxEffect.setCallback((offsetX, offsetY, angle) -> {
            if (wallpaperView != null) {
                wallpaperView.setTranslationX(offsetX);
                wallpaperView.setTranslationY(offsetY);
            }
        });

        LinearLayout scrollContent = new LinearLayout(context);
        scrollContent.setOrientation(LinearLayout.VERTICAL);
        scrollContent.setGravity(Gravity.CENTER_VERTICAL);

        scrollView = new SectionsScrollView(context, scrollContent, rp, false);
        scrollView.setDrawBackground(false);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setClipToPadding(false);
        scrollContent.setPadding(0, dp(12), 0, dp(88));

        messageCell = new ChatMessageCell(context, previewAccount, false, null, rp);
        messageCell.isChat = false;
        messageCell.setFullyDraw(true);
        messageCell.setDelegate(new ChatMessageCell.ChatMessageCellDelegate() {
            @Override
            public boolean canPerformActions() {
                return false;
            }

            @Override
            public void didPressBotButton(ChatMessageCell cell, TL_keyboard.KeyboardButtonProto button) {
                handlePreviewButtonTap(cell, button);
            }
        });

        final MessageObject baseMessageObj = buildPreviewMessageObject(previewAccount, channelChat, channelTitle, false);
        messageCell.setMessageObject(baseMessageObj, null, false, false, false);
        scrollContent.addView(messageCell, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        scrollView.addView(scrollContent, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
        ));
        chatRoot.addView(scrollView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        if (!playedMessageEntrance && SharedConfig.animationsEnabled()) {
            playedMessageEntrance = true;
            messageCell.setAlpha(0f);
            messageCell.setScaleX(0.95f);
            messageCell.setScaleY(0.95f);
            messageCell.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(260)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                    .start();
        }

        if (draft.hasMedia() && !TextUtils.isEmpty(draft.mediaPath)) {
            Utilities.globalQueue.postRunnable(() -> {
                TLRPC.MessageMedia resolvedMedia = buildLocalPreviewMedia(previewAccount);
                if (destroyed || resolvedMedia == null) {
                    return;
                }
                AndroidUtilities.runOnUIThread(() -> {
                    if (destroyed || messageCell == null) {
                        return;
                    }
                    MessageObject enriched = buildPreviewMessageObject(previewAccount, channelChat, channelTitle, false);
                    enriched.messageOwner.media = resolvedMedia;
                    enriched.messageOwner.flags |= 512;
                    enriched.messageOwner.attachPath = draft.mediaPath;
                    enriched.setType();
                    enriched.generateThumbs(false);
                    enriched.resetLayout();
                    messageCell.setMessageObject(enriched, null, false, false, false);
                    messageCell.requestLayout();
                });
            });
        }

        // Compact frosted bottom action bar (44dp pill CTAs)
        bottomBar = new LinearLayout(context);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setPadding(dp(10), dp(8), dp(10), dp(8));
        bottomBar.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(18, rp));

        if (draft.editingMessageId <= 0) {
            scheduleBtn = new ButtonWithCounterView(context, rp).setRound().setNeutral();
            scheduleBtn.setText(LocaleController.getString(R.string.MirrlyBotPostScheduleBtn), false);
            ScaleStateListAnimator.apply(scheduleBtn, 0.02f, 1.3f);
            scheduleBtn.setOnClickListener(v -> {
                AndroidUtilities.vibrateCursor(v);
                onSchedulePressed();
            });
            bottomBar.addView(scheduleBtn, LayoutHelper.createLinear(0, 44, 0.42f, 0, 0, 8, 0));
        }

        publishBtn = MirrlyUiKit.createFlickerButton(context, rp, true);
        publishBtn.setText(LocaleController.getString(draft.editingMessageId > 0
                ? R.string.MirrlyBotPostSaveChanges
                : R.string.MirrlyBotPostPublishNow), false);
        ScaleStateListAnimator.apply(publishBtn, 0.02f, 1.3f);
        publishBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            onPublishPressed();
        });
        bottomBar.addView(publishBtn, LayoutHelper.createLinear(
                0, 44, draft.editingMessageId <= 0 ? 0.58f : 1f));

        FrameLayout.LayoutParams bottomLp = LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                Gravity.BOTTOM, 12, 0, 12, 10);
        chatRoot.addView(bottomBar, bottomLp);

        ViewCompat.setOnApplyWindowInsetsListener(chatRoot, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            if (bottomBar != null && bottomBar.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) bottomBar.getLayoutParams();
                lp.bottomMargin = dp(10) + sys.bottom;
                bottomBar.setLayoutParams(lp);
            }
            return insets;
        });

        fragmentView = chatRoot;
        return fragmentView;
    }

    @Override
    protected void onViewCreated(View view) {
        super.onViewCreated(view);
        if (wallpaperView != null && scrollView != null && chatRoot != null) {
            getBaseSimpleGlass().setCapture((canvas, position) -> {
                Blur3Utils.captureRelativeParent(wallpaperView, canvas, position, wallpaperView, chatRoot);
                Blur3Utils.captureRelativeParent(scrollView, canvas, position, scrollView, chatRoot);
            });
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (parallaxEffect != null) {
            parallaxEffect.setEnabled(SharedConfig.animationsEnabled() && LiteMode.isEnabled(LiteMode.FLAG_PARTICLES));
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (parallaxEffect != null) {
            parallaxEffect.setEnabled(false);
        }
    }

    private int resolvePreviewAccount() {
        if (MessagesController.getInstance(currentAccount).getChat(draft.channelId) != null) {
            return currentAccount;
        }
        if (draft.botAccountId >= 0 && draft.botAccountId < UserConfig.MAX_ACCOUNT_COUNT
                && MessagesController.getInstance(draft.botAccountId).getChat(draft.channelId) != null) {
            return draft.botAccountId;
        }
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (UserConfig.getInstance(a).isClientActivated()
                    && MessagesController.getInstance(a).getChat(draft.channelId) != null) {
                return a;
            }
        }
        return currentAccount;
    }

    private MessageObject buildPreviewMessageObject(
            int previewAccount,
            @Nullable TLRPC.Chat channelChat,
            @NonNull String channelTitle,
            boolean copyEditingMedia
    ) {
        TLRPC.TL_message msg = new TLRPC.TL_message();
        msg.id = draft.editingMessageId > 0 ? draft.editingMessageId : 1;
        msg.dialog_id = -Math.abs(draft.channelId);
        TLRPC.TL_peerChannel peerChannel = new TLRPC.TL_peerChannel();
        peerChannel.channel_id = Math.abs(draft.channelId);
        msg.peer_id = peerChannel;
        msg.from_id = peerChannel;
        msg.post = true;
        msg.out = false;
        msg.views = 1;
        msg.flags = 256 | 1024 | 16384;
        msg.date = (int) (System.currentTimeMillis() / 1000L);
        msg.message = draft.text;
        msg.noforwards = draft.noForwards;

        ArrayList<TLRPC.MessageEntity> entities = MirrlyVaultStorage.decodeEntities(draft.entitiesBase64);
        if (entities != null && !entities.isEmpty()) {
            msg.entities = entities;
            msg.flags |= 128;
        }

        TLRPC.TL_replyInlineMarkup markup = MirrlyBotPostModels.toReplyInlineMarkup(draft.rows);
        if (markup != null) {
            msg.reply_markup = markup;
            msg.flags |= 64;
        }

        if (!draft.hasMedia() && editingSourceMessage != null && editingSourceMessage.messageOwner != null
                && editingSourceMessage.messageOwner.media != null) {
            msg.media = editingSourceMessage.messageOwner.media;
            msg.flags |= 512;
        } else if (!copyEditingMedia) {
            msg.media = new TLRPC.TL_messageMediaEmpty();
        }

        MessageObject obj = new MessageObject(previewAccount, msg, true, false);
        obj.customName = channelTitle;
        if (channelChat == null) {
            TLRPC.TL_channel stub = new TLRPC.TL_channel();
            stub.id = draft.channelId;
            stub.title = channelTitle;
            obj.customAvatarDrawable = new AvatarDrawable(stub, false);
        }
        obj.resetLayout();
        return obj;
    }

    @Nullable
    private TLRPC.MessageMedia buildLocalPreviewMedia(int previewAccount) {
        if (TextUtils.isEmpty(draft.mediaPath)) {
            return null;
        }
        try {
            if (draft.mediaType == MirrlyBotPostModels.MEDIA_PHOTO) {
                TLRPC.TL_photo photo = SendMessagesHelper.getInstance(previewAccount)
                        .generatePhotoSizes(draft.mediaPath, null);
                if (photo != null) {
                    TLRPC.TL_messageMediaPhoto mp = new TLRPC.TL_messageMediaPhoto();
                    mp.photo = photo;
                    return mp;
                }
            } else {
                TLRPC.TL_document doc = new TLRPC.TL_document();
                doc.id = 0;
                doc.size = Math.max(1L, draft.mediaSizeBytes > 0 ? draft.mediaSizeBytes : new File(draft.mediaPath).length());
                doc.date = (int) (System.currentTimeMillis() / 1000L);
                doc.file_reference = new byte[0];
                doc.mime_type = !TextUtils.isEmpty(draft.mediaMimeType) ? draft.mediaMimeType : "application/octet-stream";

                TLRPC.TL_documentAttributeFilename fn = new TLRPC.TL_documentAttributeFilename();
                fn.file_name = !TextUtils.isEmpty(draft.mediaFileName)
                        ? draft.mediaFileName
                        : new File(draft.mediaPath).getName();
                doc.attributes.add(fn);

                if (draft.mediaType == MirrlyBotPostModels.MEDIA_VIDEO) {
                    TLRPC.TL_documentAttributeVideo av = new TLRPC.TL_documentAttributeVideo();
                    av.w = draft.mediaWidth > 0 ? draft.mediaWidth : 1280;
                    av.h = draft.mediaHeight > 0 ? draft.mediaHeight : 720;
                    av.duration = Math.max(1, draft.mediaDurationSec);
                    av.supports_streaming = true;
                    doc.attributes.add(av);

                    Bitmap bmp = SendMessagesHelper.createVideoThumbnail(
                            draft.mediaPath, MediaStore.Video.Thumbnails.MINI_KIND);
                    if (bmp != null) {
                        TLRPC.PhotoSize thumb = ImageLoader.scaleAndSaveImage(bmp, 320, 320, 80, false);
                        if (thumb != null) {
                            doc.thumbs.add(thumb);
                            doc.flags |= 1;
                        }
                        bmp.recycle();
                    }
                } else if (draft.mediaType == MirrlyBotPostModels.MEDIA_GIF) {
                    doc.attributes.add(new TLRPC.TL_documentAttributeAnimated());
                    Bitmap bmp = ImageLoader.loadBitmap(draft.mediaPath, null, 320, 320, true);
                    if (bmp != null) {
                        TLRPC.PhotoSize thumb = ImageLoader.scaleAndSaveImage(bmp, 320, 320, 80, false);
                        if (thumb != null) {
                            doc.thumbs.add(thumb);
                            doc.flags |= 1;
                        }
                        bmp.recycle();
                    }
                } else if (draft.mediaType == MirrlyBotPostModels.MEDIA_AUDIO) {
                    TLRPC.TL_documentAttributeAudio aa = new TLRPC.TL_documentAttributeAudio();
                    aa.duration = Math.max(1, draft.mediaDurationSec);
                    aa.title = fn.file_name;
                    aa.flags |= 1;
                    doc.attributes.add(aa);
                }

                TLRPC.TL_messageMediaDocument md = new TLRPC.TL_messageMediaDocument();
                md.document = doc;
                return md;
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        return null;
    }

    private void handlePreviewButtonTap(@NonNull ChatMessageCell cell, @Nullable TL_keyboard.KeyboardButtonProto button) {
        String url = null;
        if (button instanceof TL_keyboard.KeyboardInlineButton) {
            TL_keyboard.KeyboardInlineButton kb = (TL_keyboard.KeyboardInlineButton) button;
            if (kb.type instanceof TL_keyboard.TL_inlineButtonTypeUrl) {
                url = ((TL_keyboard.TL_inlineButtonTypeUrl) kb.type).url;
            }
        }
        if (TextUtils.isEmpty(url)) {
            return;
        }
        final String targetUrl = url;
        AndroidUtilities.vibrateCursor(cell);

        ItemOptions opts = ItemOptions.makeOptions(this, cell);
        opts.setBlur(true);
        opts.addText(LocaleController.formatString(R.string.MirrlyBotPostPreviewUrlToast, targetUrl), 13);
        opts.addGap();
        opts.add(R.drawable.msg_openin, LocaleController.getString(R.string.MirrlyBotPostPreviewOpenLink), () -> {
            if (getParentActivity() != null) {
                Browser.openUrl(getParentActivity(), targetUrl);
            }
        });
        opts.add(R.drawable.msg_copy, LocaleController.getString(R.string.Copy), () -> {
            if (AndroidUtilities.addToClipboard(targetUrl)) {
                BulletinFactory.of(MirrlyBotPostPreviewActivity.this)
                        .createSimpleBulletin(R.raw.copy, LocaleController.getString(R.string.LinkCopied))
                        .show();
            }
        });
        opts.show();
    }

    private void triggerRippleFromView(@Nullable View source, float intensity) {
        if (source == null || !SharedConfig.animationsEnabled()) {
            return;
        }
        int[] loc = new int[2];
        source.getLocationInWindow(loc);
        float cx = loc[0] + source.getWidth() / 2f;
        float cy = loc[1] + source.getHeight() / 2f;
        LaunchActivity.makeRipple(cx, cy, intensity);
    }

    private boolean ensureStandaloneBotReadyBeforeSend() {
        if (!draft.isStandaloneBot()) {
            return true;
        }
        if (draft.standaloneBotId > 0L && MirrlyStandaloneBotStore.getInstance().hasBot(draft.standaloneBotId)) {
            return true;
        }
        BotWebViewVibrationEffect.APP_ERROR.vibrate();
        BulletinFactory.of(this)
                .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyBotPostErrTokenMissing))
                .show();
        openBotTokenSettings();
        return false;
    }

    private void openBotTokenSettings() {
        MirrlyBotTokenSettingsSheet.show(
                this,
                draft.channelId,
                draft.channelTitle,
                draft.channelUsername,
                draft.standaloneBotId,
                newBotId -> {
                    draft.standaloneBotId = newBotId;
                    if (simpleActionBar != null) {
                        simpleActionBar.setSubtitleAnimated(buildPreviewSubtitle());
                    }
                }
        );
    }

    @NonNull
    private String buildPreviewSubtitle() {
        if (draft.isStandaloneBot()) {
            StandaloneBotSummary bot = draft.standaloneBotId > 0L
                    ? MirrlyStandaloneBotStore.getInstance().getBotSummary(draft.standaloneBotId)
                    : null;
            if (bot != null) {
                String handle = !TextUtils.isEmpty(bot.username) ? bot.username : bot.displayHandle();
                if (handle.startsWith("@")) {
                    handle = handle.substring(1);
                }
                return LocaleController.formatString(R.string.MirrlyBotPostSendingAsDirect, handle);
            }
            return LocaleController.getString(R.string.MirrlyBotPostPreviewDraftOnly);
        }
        TLRPC.User botUser = UserConfig.getInstance(draft.botAccountId).getCurrentUser();
        String botHandle = botUser != null && !TextUtils.isEmpty(botUser.username)
                ? botUser.username
                : ("bot" + draft.botAccountId);
        return LocaleController.formatString(R.string.MirrlyBotPostPreviewSubtitle, botHandle);
    }

    private void onSchedulePressed() {
        if (isPublishing || getParentActivity() == null) {
            return;
        }
        if (!ensureStandaloneBotReadyBeforeSend()) {
            return;
        }
        MirrlyBotSchedulePickerSheet.show(this, 0L, targetMillis -> {
            ScheduledBotPost post = MirrlyBotPostScheduler.schedulePost(
                    getParentActivity(), draft, targetMillis, scheduledPostId);
            if (post == null) {
                BotWebViewVibrationEffect.APP_ERROR.vibrate();
                BulletinFactory.of(MirrlyBotPostPreviewActivity.this)
                        .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.ErrorOccurred))
                        .show();
                return;
            }
            if (TextUtils.isEmpty(scheduledPostId)) {
                MirrlyBotPostStore.getForDraft(draft).clearDraft(draft.channelId);
            }
            BotWebViewVibrationEffect.NOTIFICATION_SUCCESS.vibrate();
            triggerRippleFromView(scheduleBtn != null ? scheduleBtn : bottomBar, 1.25f);
            String timeStr = LocaleController.getInstance().getFormatterDay().format(post.scheduledAtMillis)
                    + ", " + LocaleController.formatDateForBan(post.scheduledAtMillis / 1000L);
            BulletinFactory.global()
                    .createSimpleBulletin(R.raw.done, LocaleController.formatString(R.string.MirrlyBotPostSchedQueuedToast, timeStr))
                    .show();
            if (onDoneCallback != null) {
                onDoneCallback.run();
            }
            finishFragment();
        });
    }

    private void onPublishPressed() {
        if (isPublishing || getParentActivity() == null) {
            return;
        }
        if (!ensureStandaloneBotReadyBeforeSend()) {
            return;
        }
        isPublishing = true;
        publishBtn.setLoading(true);
        if (scheduleBtn != null) {
            scheduleBtn.setEnabled(false);
            scheduleBtn.setAlpha(0.55f);
        }

        MirrlyBotPostDispatcher.publishOrEditDraft(draft, (msgId, err) -> {
            if (destroyed) {
                return;
            }
            isPublishing = false;
            if (msgId > 0) {
                if (!TextUtils.isEmpty(scheduledPostId)) {
                    MirrlyBotPostScheduler.deleteScheduledPost(
                            getParentActivity(), draft.botAccountId, scheduledPostId);
                } else if (draft.editingMessageId <= 0) {
                    MirrlyBotPostStore.getForDraft(draft).clearDraft(draft.channelId);
                }
                if (draft.botAccountId >= 0) {
                    NotificationCenter.getInstance(draft.botAccountId)
                            .postNotificationName(NotificationCenter.mirrlyBotPostStoreDidUpdate);
                }
                NotificationCenter.getGlobalInstance()
                        .postNotificationName(NotificationCenter.mirrlyBotPostStoreDidUpdate);

                BotWebViewVibrationEffect.NOTIFICATION_SUCCESS.vibrate();
                triggerRippleFromView(publishBtn, 1.4f);
                BulletinFactory.global()
                        .createSimpleBulletin(R.raw.done, LocaleController.getString(
                                draft.editingMessageId > 0
                                        ? R.string.MirrlyBotPostEditedDone
                                        : R.string.MirrlyBotPostPublishedDone))
                        .show();
                if (onDoneCallback != null) {
                    onDoneCallback.run();
                }
                finishFragment();
            } else {
                publishBtn.setLoading(false);
                if (scheduleBtn != null) {
                    scheduleBtn.setEnabled(true);
                    scheduleBtn.setAlpha(1f);
                }
                BotWebViewVibrationEffect.APP_ERROR.vibrate();
                AndroidUtilities.shakeViewSpring(publishBtn, 4f);
                String userMsg = mapDispatchError(err);
                BulletinFactory.of(MirrlyBotPostPreviewActivity.this)
                        .createSimpleBulletin(R.raw.error, userMsg)
                        .show();
            }
        });
    }

    @NonNull
    private String mapDispatchError(@Nullable String raw) {
        if (MirrlyBotPostDispatcher.ERR_STANDALONE_TOKEN_MISSING.equals(raw)) {
            return LocaleController.getString(R.string.MirrlyBotPostErrTokenMissing);
        }
        if (MirrlyBotPostDispatcher.ERR_PRIVATE_CHANNEL_NO_ACCESS.equals(raw)) {
            return LocaleController.getString(R.string.MirrlyBotPostErrPrivateNeedsIntro);
        }
        if (MirrlyBotPostDispatcher.ERR_BOT_API_TOO_LARGE.equals(raw)) {
            return LocaleController.getString(R.string.MirrlyBotPostErrTooLargeForBotApi);
        }
        if (raw != null && raw.toLowerCase().contains("unauthorized")) {
            return LocaleController.getString(R.string.MirrlyBotTokenRejected);
        }
        return !TextUtils.isEmpty(raw) ? raw : LocaleController.getString(R.string.ErrorOccurred);
    }

    private final class WallpaperLayerView extends View implements IBlur3Capture {
        WallpaperLayerView(@NonNull Context context) {
            super(context);
            setWillNotDraw(false);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            drawChatBackground(canvas, this);
        }

        @Override
        public void capture(Canvas canvas, RectF position) {
            drawChatBackground(canvas, this);
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (backgroundGradientDisposable != null) {
                backgroundGradientDisposable.dispose();
                backgroundGradientDisposable = null;
            }
        }
    }

    private void drawChatBackground(@NonNull Canvas canvas, @NonNull View target) {
        Drawable drawable = SharedConfig.compactMode
                ? getCompactBackground()
                : Theme.getCachedWallpaperNonBlocking();
        if (drawable == null) {
            canvas.drawColor(Theme.getColor(Theme.key_windowBackgroundWhite, getResourceProvider()));
            return;
        }
        if (drawable != backgroundDrawable && backgroundGradientDisposable != null) {
            backgroundGradientDisposable.dispose();
            backgroundGradientDisposable = null;
        }
        backgroundDrawable = drawable;
        if (drawable instanceof ChatBackgroundDrawable) {
            ((ChatBackgroundDrawable) drawable).onAttachedToWindow(target);
        }
        int w = target.getMeasuredWidth();
        int h = target.getMeasuredHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        if (drawable instanceof ColorDrawable || drawable instanceof GradientDrawable || drawable instanceof MotionBackgroundDrawable) {
            drawable.setBounds(0, 0, w, h);
            if (drawable instanceof BackgroundGradientDrawable) {
                backgroundGradientDisposable = ((BackgroundGradientDrawable) drawable).drawExactBoundsSize(canvas, target);
            } else {
                drawable.draw(canvas);
            }
        } else if (drawable instanceof BitmapDrawable) {
            BitmapDrawable bd = (BitmapDrawable) drawable;
            bd.setFilterBitmap(true);
            if (bd.getTileModeX() == Shader.TileMode.REPEAT) {
                canvas.save();
                float scale = 2.0f / AndroidUtilities.density;
                canvas.scale(scale, scale);
                bd.setBounds(0, 0, (int) Math.ceil(w / scale), (int) Math.ceil(h / scale));
                bd.draw(canvas);
                canvas.restore();
            } else {
                float sx = (float) w / Math.max(1, bd.getIntrinsicWidth());
                float sy = (float) h / Math.max(1, bd.getIntrinsicHeight());
                float scale = Math.max(sx, sy);
                int dw = (int) Math.ceil(bd.getIntrinsicWidth() * scale);
                int dh = (int) Math.ceil(bd.getIntrinsicHeight() * scale);
                int x = (w - dw) / 2;
                int y = (h - dh) / 2;
                canvas.save();
                canvas.clipRect(0, 0, w, h);
                bd.setBounds(x, y, x + dw, y + dh);
                bd.draw(canvas);
                canvas.restore();
            }
        } else {
            StoryEntry.drawBackgroundDrawable(canvas, drawable, w, h);
        }
    }

    private Drawable getCompactBackground() {
        int c = Theme.getColor(Theme.key_chat_compact_background, getResourceProvider());
        if (compactBackground == null || compactBackground.getColor() != c) {
            compactBackground = new ColorDrawable(c);
        }
        return compactBackground;
    }

    @Override
    public void onFragmentDestroy() {
        destroyed = true;
        if (parallaxEffect != null) {
            parallaxEffect.setEnabled(false);
            parallaxEffect.setCallback(null);
            parallaxEffect = null;
        }
        if (backgroundGradientDisposable != null) {
            backgroundGradientDisposable.dispose();
            backgroundGradientDisposable = null;
        }
        super.onFragmentDestroy();
    }

    @Override
    public ArrayList<ThemeDescription> getThemeDescriptions() {
        ArrayList<ThemeDescription> list = new ArrayList<>();
        if (simpleActionBar != null) {
            list.add(new ThemeDescription(simpleActionBar, 0, null, null, null, () -> {
                if (simpleActionBar != null) {
                    simpleActionBar.updateColors();
                }
            }, Theme.key_windowBackgroundWhiteBlackText));
        }
        return list;
    }
}
