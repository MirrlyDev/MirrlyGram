package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlyHaptics;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.BackgroundGradientDrawable;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.utils.wallpaper.drawable.MotionBackgroundDrawable;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.SeekBarView;
import org.telegram.ui.Components.SlideChooseView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundColorProvider;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;
import org.telegram.utils.glass.GlassContrastHelper;
import org.telegram.utils.glass.source.GlassSourceColor;
import org.telegram.utils.recorder.round.RoundVideoSession;
import org.telegram.utils.settings.SharedSettings;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Chats and media behavior sub-screen with compact overview rows and frosted configurator sheets.
 */
public class MirrlyChatsSettingsActivity extends MirrlyBaseSettingsFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_HERO = 1;
    private static final int ID_CONFIRM_MEDIA_SEND = 10;
    private static final int ID_CONFIRM_CONFIGURE = 11;
    private static final int ID_FORWARD_WITHOUT_AUTHOR = 12;
    private static final int ID_FORWARD_HIDE_CAPTION = 13;
    private static final int ID_FORWARD_OPEN_MULTI_SELECT = 14;

    private static final int ID_ROUND_START_CAMERA = 20;
    private static final int ID_ROUND_STUDIO = 21;
    private static final int ID_ROUND_ZOOM_PILL = 22;

    private static final int ID_SOUNDS_GLOBAL_OFF_BANNER = 40;
    private static final int ID_IN_CHAT_SEND_SOUND = 41;
    private static final int ID_IN_CHAT_RECEIVE_SOUND = 42;
    private static final int ID_SOUNDS_CONFIGURE = 43;

    private static final int ID_OWN_TAG_PREVIEW = 60;
    private static final int ID_SHOW_OWN_CHAT_TAG = 61;
    private static final int ID_OWN_CHAT_TAG_STYLE = 62;
    private static final int ID_TAG_CONFIGURE = 63;

    private static final int[] ROUND_STUDIO_BITRATES = {
            600_000, 800_000, 1_000_000, 1_200_000, 1_400_000, 1_600_000,
            1_800_000, 2_000_000, 2_200_000, 2_400_000, 2_600_000, 2_800_000, 3_000_000
    };
    private static final int[] SOUND_COOLDOWN_STEPS = {0, 350, 700, 1500};
    private static final int SOUND_VOL_MIN = 10;
    private static final int SOUND_VOL_STEP = 5;
    private static final int SOUND_VOL_STEPS = 18; // 10% .. 100%

    private static final float TAG_SIZE_MIN_SP = 10.0f;
    private static final float TAG_SIZE_STEP_SP = 0.5f;
    private static final int TAG_SIZE_STEPS = 8; // 10.0 .. 14.0 sp

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewWallpapper);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyChatTagSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyChatsSettingsChanged);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewWallpapper);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyChatTagSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyChatsSettingsChanged);
        super.onFragmentDestroy();
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshList(true);
    }

    @Override
    protected CharSequence getScreenTitle() {
        return LocaleController.getString(R.string.MirrlySettingsChatsTitle);
    }

    private CharSequence[] buildHeroSubtitles() {
        int active = countActiveFeatures();
        if (active <= 0) {
            return new CharSequence[]{LocaleController.getString(R.string.MirrlyChatsHeroPill)};
        }
        return new CharSequence[]{LocaleController.formatPluralString("MirrlyChatsActiveCount", active)};
    }

    private int countActiveFeatures() {
        int count = 0;
        if (MirrlyConfig.confirmMediaSend) count++;
        if (MirrlyConfig.forwardWithoutAuthor) count++;
        if (MirrlyConfig.forwardOpenInMultiSelect) count++;
        if (MirrlyConfig.getRoundVideoCameraPolicy() != MirrlyConfig.ROUND_CAMERA_FRONT) count++;
        if (MirrlyConfig.isInChatSendSoundEnabled() || MirrlyConfig.isInChatReceiveSoundEnabled()) count++;
        if (MirrlyConfig.isShowOwnChatTagEnabled()) count++;
        return count;
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        MirrlyConfig.load();

        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                        R.raw.utyan_gallery,
                        false,
                        LocaleController.getString(R.string.MirrlySettingsChatsTitle),
                        buildHeroSubtitles(),
                        LocaleController.getString(R.string.MirrlyChatsHeroEasterEgg)
                )
        ));

        // 1. Send Confirmations & Forwarding
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyChatsBehaviorHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_CONFIRM_MEDIA_SEND,
                R.drawable.msg_sticker,
                LocaleController.getString(R.string.MirrlyChatsConfirmMedia),
                MirrlyConfig.confirmMediaSend
        ));
        if (MirrlyConfig.confirmMediaSend) {
            items.add(makeSubButton(
                    ID_CONFIRM_CONFIGURE,
                    R.drawable.msg_photo_settings,
                    LocaleController.getString(R.string.MirrlyChatsConfirmConfigure),
                    formatConfirmModeBadge(),
                    formatConfirmTypesSummary()
            ));
        }
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_FORWARD_WITHOUT_AUTHOR,
                R.drawable.msg_forward,
                LocaleController.getString(R.string.MirrlyForwardWithoutAuthor),
                MirrlyConfig.forwardWithoutAuthor
        ));
        if (MirrlyConfig.forwardWithoutAuthor) {
            items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                    ID_FORWARD_HIDE_CAPTION,
                    R.drawable.msg_view_file,
                    LocaleController.getString(R.string.MirrlyForwardHideCaption),
                    MirrlyConfig.forwardHideCaption
            ));
        }
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_FORWARD_OPEN_MULTI_SELECT,
                R.drawable.msg_select,
                LocaleController.getString(R.string.MirrlyForwardOpenMultiSelect),
                MirrlyConfig.forwardOpenInMultiSelect
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyForwardActionsHint)));

        // 2. Round Video Messages
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyRoundHeader)));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_ROUND_START_CAMERA,
                R.drawable.outline_attach_camera_24,
                LocaleController.getString(R.string.MirrlyRoundStartCameraRow),
                formatRoundCameraPolicy()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_ROUND_ZOOM_PILL,
                R.drawable.msg_zoomin,
                LocaleController.getString(R.string.MirrlyRoundZoomPillToggle),
                MirrlyConfig.isRoundVideoZoomPillEnabled()
        ));
        items.add(makeSubButton(
                ID_ROUND_STUDIO,
                R.drawable.msg_videocall,
                LocaleController.getString(R.string.MirrlyRoundStudioRow),
                formatRoundStudioValue(),
                formatRoundStudioSubtext()
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyRoundHint)));

        // 3. In-Chat Sounds
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyChatsSoundsHeader)));
        final boolean systemInChatSoundOn = getNotificationsController().isInChatSoundEnabledSetting();
        if (!systemInChatSoundOn && (MirrlyConfig.isInChatSendSoundEnabled() || MirrlyConfig.isInChatReceiveSoundEnabled())) {
            UItem warn = makeSubButton(
                    ID_SOUNDS_GLOBAL_OFF_BANNER,
                    R.drawable.msg_tone_on,
                    LocaleController.getString(R.string.MirrlySoundsGlobalOffBtn),
                    null,
                    LocaleController.getString(R.string.MirrlySoundsGlobalOffSub)
            );
            warn.red = true;
            items.add(warn);
        }
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_IN_CHAT_SEND_SOUND,
                R.drawable.msg_send,
                LocaleController.getString(R.string.MirrlyChatsSendSound),
                MirrlyConfig.isInChatSendSoundEnabled()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_IN_CHAT_RECEIVE_SOUND,
                R.drawable.msg_notifications,
                LocaleController.getString(R.string.MirrlyChatsReceiveSound),
                MirrlyConfig.isInChatReceiveSoundEnabled()
        ));
        items.add(makeSubButton(
                ID_SOUNDS_CONFIGURE,
                R.drawable.msg_tone_on,
                LocaleController.getString(R.string.MirrlySoundsConfigureRow),
                formatSoundsValue(),
                formatSoundsSubtext()
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyChatsSoundsHint)));

        // 4. Own Chat Tag & Preview
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyChatsTagsHeader)));
        items.add(OwnTagPreviewCell.Factory.of(ID_OWN_TAG_PREVIEW));
        items.add(UItem.asShadow(null));

        final boolean showOwnTag = MirrlyConfig.isShowOwnChatTagEnabled();
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_SHOW_OWN_CHAT_TAG,
                R.drawable.filled_crown_on,
                LocaleController.getString(R.string.MirrlyChatsShowOwnTag),
                showOwnTag
        ));
        if (showOwnTag) {
            items.add(MirrlyUiKit.SegmentedCardCell.Factory.of(
                    ID_OWN_CHAT_TAG_STYLE,
                    new MirrlyUiKit.SegmentedSpec(
                            R.drawable.msg_blur_radial,
                            LocaleController.getString(R.string.MirrlyChatsOwnTagStylePill),
                            R.drawable.msg_customize,
                            LocaleController.getString(R.string.MirrlyChatsOwnTagStyleInside),
                            MirrlyConfig.getOwnChatTagStyle() == MirrlyConfig.OWN_CHAT_TAG_INSIDE_BUBBLE ? 1 : 0,
                            index -> MirrlyConfig.setOwnChatTagStyle(
                                    index == 1 ? MirrlyConfig.OWN_CHAT_TAG_INSIDE_BUBBLE : MirrlyConfig.OWN_CHAT_TAG_PILL_ABOVE
                            )
                    )
            ));
            items.add(makeSubButton(
                    ID_TAG_CONFIGURE,
                    R.drawable.msg_palette,
                    LocaleController.getString(R.string.MirrlyTagConfigureRow),
                    formatOwnTagSummaryValue(),
                    formatOwnTagSubtext()
            ));
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyChatsTagsHint)));
    }

    private static UItem makeSubButton(
            int id,
            @DrawableRes int iconResId,
            CharSequence title,
            @Nullable CharSequence value,
            @Nullable CharSequence subtext
    ) {
        return MirrlyUiKit.ValueRowCell.Factory.of(id, iconResId, title, value, subtext);
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        if (item.id == ID_CONFIRM_MEDIA_SEND) {
            boolean next = !MirrlyConfig.confirmMediaSend;
            MirrlyConfig.setConfirmMediaSend(next);
            if (view instanceof TextCell) ((TextCell) view).setChecked(next);
            refreshList(true);
        } else if (item.id == ID_CONFIRM_CONFIGURE) {
            showConfirmMediaSheet();
        } else if (item.id == ID_FORWARD_WITHOUT_AUTHOR) {
            boolean next = !MirrlyConfig.forwardWithoutAuthor;
            MirrlyConfig.setForwardWithoutAuthor(next);
            if (view instanceof MirrlyUiKit.IconSwitchCell) ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
            else if (view instanceof TextCell) ((TextCell) view).setChecked(next);
            refreshList(true);
        } else if (item.id == ID_FORWARD_HIDE_CAPTION) {
            boolean next = !MirrlyConfig.forwardHideCaption;
            MirrlyConfig.setForwardHideCaption(next);
            if (view instanceof MirrlyUiKit.IconSwitchCell) ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
            else if (view instanceof TextCell) ((TextCell) view).setChecked(next);
            refreshList(true);
        } else if (item.id == ID_FORWARD_OPEN_MULTI_SELECT) {
            boolean next = !MirrlyConfig.forwardOpenInMultiSelect;
            MirrlyConfig.setForwardOpenInMultiSelect(next);
            if (view instanceof MirrlyUiKit.IconSwitchCell) ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
            else if (view instanceof TextCell) ((TextCell) view).setChecked(next);
            refreshList(true);
        } else if (item.id == ID_ROUND_START_CAMERA) {
            showRoundCameraPicker(view);
        } else if (item.id == ID_ROUND_ZOOM_PILL) {
            boolean next = !MirrlyConfig.isRoundVideoZoomPillEnabled();
            MirrlyConfig.setRoundVideoZoomPillEnabled(next);
            if (view instanceof MirrlyUiKit.IconSwitchCell) ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
            else if (view instanceof TextCell) ((TextCell) view).setChecked(next);
            refreshList(true);
        } else if (item.id == ID_ROUND_STUDIO) {
            showRoundVideoStudioSheet();
        } else if (item.id == ID_SOUNDS_GLOBAL_OFF_BANNER) {
            getNotificationsController().enableInChatSoundFromMirrly();
            BulletinFactory.of(this)
                    .createSimpleBulletin(R.raw.sound_on, LocaleController.getString(R.string.MirrlySoundsEnabledToast))
                    .show();
            refreshList(true);
        } else if (item.id == ID_IN_CHAT_SEND_SOUND) {
            boolean next = !MirrlyConfig.isInChatSendSoundEnabled();
            MirrlyConfig.setInChatSendSound(next);
            if (view instanceof TextCell) ((TextCell) view).setChecked(next);
            refreshList(true);
        } else if (item.id == ID_IN_CHAT_RECEIVE_SOUND) {
            boolean next = !MirrlyConfig.isInChatReceiveSoundEnabled();
            MirrlyConfig.setInChatReceiveSound(next);
            if (view instanceof TextCell) ((TextCell) view).setChecked(next);
            refreshList(true);
        } else if (item.id == ID_SOUNDS_CONFIGURE) {
            showInChatSoundsSheet();
        } else if (item.id == ID_SHOW_OWN_CHAT_TAG) {
            boolean next = !MirrlyConfig.isShowOwnChatTagEnabled();
            MirrlyConfig.setShowOwnChatTag(next);
            if (view instanceof TextCell) ((TextCell) view).setChecked(next);
            refreshList(true);
        } else if (item.id == ID_TAG_CONFIGURE) {
            showOwnTagSheet();
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (listView == null || listView.adapter == null) {
            return;
        }
        if (id == NotificationCenter.didSetNewTheme) {
            listView.adapter.updateWithoutNotify();
            for (int i = 0; i < listView.getChildCount(); i++) {
                View child = listView.getChildAt(i);
                if (child instanceof Theme.Colorable) {
                    ((Theme.Colorable) child).updateColors();
                }
            }
            listView.invalidate();
        } else if (id == NotificationCenter.mirrlyChatsSettingsChanged) {
            refreshList(true);
        } else if (id == NotificationCenter.didSetNewWallpapper || id == NotificationCenter.mirrlyChatTagSettingsChanged) {
            refreshList(true);
            refreshOwnTagPreviews(id == NotificationCenter.didSetNewWallpapper, true);
        }
    }

    private void refreshList(boolean animated) {
        refreshHeroSubtitles(buildHeroSubtitles(), animated);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(animated);
        }
    }

    private void refreshOwnTagPreviews(boolean refreshWallpaper, boolean animated) {
        if (listView == null) {
            return;
        }
        for (int i = 0; i < listView.getChildCount(); i++) {
            View child = listView.getChildAt(i);
            if (child instanceof OwnTagPreviewCell) {
                ((OwnTagPreviewCell) child).refreshPreview(refreshWallpaper, animated);
            }
        }
    }

    // =========================================================================================
    // Summary formatters
    // =========================================================================================

    private String formatConfirmModeBadge() {
        return LocaleController.getString(
                MirrlyConfig.getConfirmMediaMode() == MirrlyConfig.CONFIRM_MODE_DIALOG
                        ? R.string.MirrlyConfirmModeDialog
                        : R.string.MirrlyConfirmModeSheet
        );
    }

    private String formatConfirmTypesSummary() {
        int mask = MirrlyConfig.getConfirmMediaTypesMask();
        ArrayList<String> labels = new ArrayList<>(5);
        if ((mask & MirrlyConfig.CONFIRM_TYPE_STICKERS) != 0) labels.add(LocaleController.getString(R.string.MirrlyShortStickers));
        if ((mask & MirrlyConfig.CONFIRM_TYPE_GIFS) != 0) labels.add(LocaleController.getString(R.string.MirrlyShortGifs));
        if ((mask & MirrlyConfig.CONFIRM_TYPE_VOICE) != 0) labels.add(LocaleController.getString(R.string.MirrlyShortVoice));
        if ((mask & MirrlyConfig.CONFIRM_TYPE_ROUND_VIDEO) != 0) labels.add(LocaleController.getString(R.string.MirrlyShortRounds));
        if ((mask & MirrlyConfig.CONFIRM_TYPE_MEDIA_ATTACH) != 0) labels.add(LocaleController.getString(R.string.MirrlyShortAttach));
        return labels.isEmpty() ? LocaleController.getString(R.string.MirrlyShortStickers) : TextUtils.join(", ", labels);
    }

    private String formatRoundCameraPolicy() {
        int policy = MirrlyConfig.getRoundVideoCameraPolicy();
        if (policy == MirrlyConfig.ROUND_CAMERA_BACK) {
            return LocaleController.getString(R.string.MirrlyRoundCameraBack);
        }
        if (policy == MirrlyConfig.ROUND_CAMERA_LAST) {
            return LocaleController.getString(R.string.MirrlyRoundCameraLast);
        }
        return LocaleController.getString(R.string.MirrlyRoundCameraFront);
    }

    private String formatRoundStudioValue() {
        int res = SharedSettings.roundVideoOutputResolution.get().getSize();
        return res + "p";
    }

    private String formatRoundStudioSubtext() {
        int fps = SharedSettings.roundVideoFrameRate.get().getValue();
        int kbps = Math.round(SharedSettings.roundVideoVideoBitrate.get() / 1000f);
        RoundVideoSession.CameraResolution cam = SharedSettings.roundVideoCameraResolution.get();
        int camResStr = cam == RoundVideoSession.CameraResolution.LOW ? R.string.MirrlyRoundQualityLow
                : cam == RoundVideoSession.CameraResolution.MEDIUM ? R.string.MirrlyRoundQualityMed
                : R.string.MirrlyRoundQualityHigh;
        return fps + " FPS · " + kbps + "k · " + LocaleController.getString(R.string.MirrlyRoundSensorShort) + ": " + LocaleController.getString(camResStr);
    }

    private String formatSoundsValue() {
        return MirrlyConfig.getInChatSoundVolumePercent() + "%";
    }

    private String formatSoundsSubtext() {
        int stream = MirrlyConfig.getInChatSoundStream();
        int streamStr = stream == MirrlyConfig.CHAT_SOUND_STREAM_MUSIC ? R.string.MirrlySoundsStreamMedia
                : stream == MirrlyConfig.CHAT_SOUND_STREAM_NOTIFICATION ? R.string.MirrlySoundsStreamNotif
                : R.string.MirrlySoundsStreamSystem;
        String cooldown = MirrlyConfig.getInChatSoundCooldownMs() + " ms";
        return LocaleController.getString(streamStr) + " · " + cooldown;
    }

    private String formatOwnTagSummaryValue() {
        return String.format(Locale.US, "%.1f sp", MirrlyConfig.getOwnChatTagTextSizeSp());
    }

    private String formatOwnTagSubtext() {
        int mode = MirrlyConfig.getOwnChatTagColorMode();
        int modeStr = mode == MirrlyConfig.OWN_TAG_COLOR_ACCENT ? R.string.MirrlyTagColorAccent
                : mode == MirrlyConfig.OWN_TAG_COLOR_NEUTRAL ? R.string.MirrlyTagColorNeutral
                : mode == MirrlyConfig.OWN_TAG_COLOR_GLASS ? R.string.MirrlyTagColorGlass
                : R.string.MirrlyTagColorAuto;
        String custom = MirrlyConfig.getOwnChatTagCustomLabel();
        if (TextUtils.isEmpty(custom)) {
            return LocaleController.getString(modeStr);
        }
        return LocaleController.getString(modeStr) + " · " + custom;
    }

    // =========================================================================================
    // Quick Pickers & Frosted Bottom Sheets
    // =========================================================================================

    private void showRoundCameraPicker(@Nullable View anchor) {
        if (anchor == null) {
            return;
        }
        int current = MirrlyConfig.getRoundVideoCameraPolicy();
        ItemOptions.makeOptions(this, anchor)
                .addChecked(
                        current == MirrlyConfig.ROUND_CAMERA_FRONT,
                        LocaleController.getString(R.string.MirrlyRoundCameraFront),
                        () -> {
                            MirrlyConfig.setRoundVideoCameraPolicy(MirrlyConfig.ROUND_CAMERA_FRONT);
                            refreshList(true);
                        }
                )
                .addChecked(
                        current == MirrlyConfig.ROUND_CAMERA_BACK,
                        LocaleController.getString(R.string.MirrlyRoundCameraBack),
                        () -> {
                            MirrlyConfig.setRoundVideoCameraPolicy(MirrlyConfig.ROUND_CAMERA_BACK);
                            refreshList(true);
                        }
                )
                .addChecked(
                        current == MirrlyConfig.ROUND_CAMERA_LAST,
                        LocaleController.getString(R.string.MirrlyRoundCameraLast),
                        () -> {
                            MirrlyConfig.setRoundVideoCameraPolicy(MirrlyConfig.ROUND_CAMERA_LAST);
                            refreshList(true);
                        }
                )
                .setDimAlpha(0)
                .show();
    }

    private void showConfirmMediaSheet() {
        Context context = getParentActivity();
        if (context == null) return;

        MirrlyUiKit.SheetScaffold scaffold = createSheetScaffold(
                context,
                R.drawable.msg_sticker,
                LocaleController.getString(R.string.MirrlyConfirmMediaSheetTitle),
                formatConfirmTypesSummary(),
                false
        );

        final MirrlyUiKit.IconSwitchCell[] cells = new MirrlyUiKit.IconSwitchCell[5];
        final int[] flags = {
                MirrlyConfig.CONFIRM_TYPE_STICKERS,
                MirrlyConfig.CONFIRM_TYPE_GIFS,
                MirrlyConfig.CONFIRM_TYPE_VOICE,
                MirrlyConfig.CONFIRM_TYPE_ROUND_VIDEO,
                MirrlyConfig.CONFIRM_TYPE_MEDIA_ATTACH
        };
        final int[] icons = {
                R.drawable.msg_sticker,
                R.drawable.msg_gif,
                R.drawable.msg_voice_unmuted,
                R.drawable.outline_attach_camera_24,
                R.drawable.msg_gallery
        };
        final int[] titles = {
                R.string.MirrlyConfirmTypeStickers,
                R.string.MirrlyConfirmTypeGifs,
                R.string.MirrlyConfirmTypeVoice,
                R.string.MirrlyConfirmTypeRound,
                R.string.MirrlyConfirmTypeAttach
        };

        Runnable syncUi = () -> {
            int mask = MirrlyConfig.getConfirmMediaTypesMask();
            for (int i = 0; i < cells.length; i++) {
                cells[i].setChecked((mask & flags[i]) != 0);
            }
            scaffold.subtitleView.setText(formatConfirmTypesSummary(), true);
        };

        LinearLayout presetsRow = createChipsRow(context);
        addPresetChip(presetsRow, LocaleController.getString(R.string.MirrlyConfirmAllPreset), () -> {
            MirrlyConfig.setConfirmMediaTypesMask(MirrlyConfig.CONFIRM_TYPES_ALL);
            syncUi.run();
        });
        addPresetChip(presetsRow, LocaleController.getString(R.string.MirrlyConfirmDefaultPreset), () -> {
            MirrlyConfig.setConfirmMediaTypesMask(MirrlyConfig.CONFIRM_TYPES_DEFAULT);
            syncUi.run();
        });
        scaffold.body.addView(presetsRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 8));

        addSheetSectionLabel(scaffold.body, LocaleController.getString(R.string.MirrlyConfirmTypesHeader));
        for (int i = 0; i < flags.length; i++) {
            final int flag = flags[i];
            final int idx = i;
            MirrlyUiKit.IconSwitchCell cell = new MirrlyUiKit.IconSwitchCell(context, getResourceProvider());
            cell.setTextAndCheckAndIcon(
                    LocaleController.getString(titles[i]),
                    MirrlyConfig.isConfirmMediaTypeEnabled(flag),
                    icons[i],
                    i < flags.length - 1
            );
            cell.setOnClickListener(v -> {
                boolean current = MirrlyConfig.isConfirmMediaTypeEnabled(flag);
                int currentMask = MirrlyConfig.getConfirmMediaTypesMask();
                if (current && Integer.bitCount(currentMask) <= 1) {
                    AndroidUtilities.shakeViewSpring(cells[idx], -6);
                    MirrlyHaptics.performKeyboardTap(cells[idx]);
                    BulletinFactory.of(scaffold.sheet.getContainer(), getResourceProvider())
                            .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.MirrlyConfirmNeedOneToast))
                            .show();
                    return;
                }
                MirrlyConfig.setConfirmMediaTypeEnabled(flag, !current);
                syncUi.run();
            });
            cells[i] = cell;
            scaffold.body.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }

        addSheetSectionLabel(scaffold.body, LocaleController.getString(R.string.MirrlyConfirmModeHeader));
        addSheetSlideChooser(
                scaffold.body,
                MirrlyConfig.getConfirmMediaMode() == MirrlyConfig.CONFIRM_MODE_DIALOG ? 1 : 0,
                new String[]{
                        LocaleController.getString(R.string.MirrlyConfirmModeSheet),
                        LocaleController.getString(R.string.MirrlyConfirmModeDialog)
                },
                idx -> MirrlyConfig.setConfirmMediaMode(idx == 1 ? MirrlyConfig.CONFIRM_MODE_DIALOG : MirrlyConfig.CONFIRM_MODE_FROSTED_SHEET)
        );

        addSheetSwitchRow(
                scaffold.body,
                R.drawable.msg_archive,
                LocaleController.getString(R.string.MirrlyConfirmSkipSaved),
                MirrlyConfig.isConfirmSkipSavedMessages(),
                false,
                enabled -> MirrlyConfig.setConfirmSkipSavedMessages(enabled)
        );

        scaffold.sheet.show();
    }

    private void showRoundVideoStudioSheet() {
        Context context = getParentActivity();
        if (context == null) return;

        MirrlyUiKit.SheetScaffold scaffold = createSheetScaffold(
                context,
                R.drawable.msg_videocall,
                LocaleController.getString(R.string.MirrlyRoundStudioTitle),
                formatRoundStudioValue(),
                false
        );

        final SlideChooseView[] resChooser = new SlideChooseView[1];
        final SlideChooseView[] sensorChooser = new SlideChooseView[1];
        final SlideChooseView[] fpsChooser = new SlideChooseView[1];
        final SlideChooseView[] zoomModeChooser = new SlideChooseView[1];
        final SeekBarView[] bitrateSeek = new SeekBarView[1];
        final AnimatedTextView[] bitrateVal = new AnimatedTextView[1];
        final MirrlyUiKit.IconSwitchCell[] compSwitch = new MirrlyUiKit.IconSwitchCell[1];
        final String[] resOptions = new String[]{"360p", "480p"};
        final String[] sensorOptions = new String[]{
                LocaleController.getString(R.string.MirrlyRoundQualityLow),
                LocaleController.getString(R.string.MirrlyRoundQualityMed),
                LocaleController.getString(R.string.MirrlyRoundQualityHigh)
        };
        final String[] fpsOptions = new String[]{"30 FPS", "60 FPS"};
        final String[] zoomModeOptions = new String[]{
                LocaleController.getString(R.string.RoundVideoZoomModeAuto),
                LocaleController.getString(R.string.RoundVideoZoomModeGl)
        };

        Runnable syncUi = () -> {
            if (resChooser[0] != null) {
                int rIdx = SharedSettings.roundVideoOutputResolution.get() == RoundVideoSession.OutputResolution.P360 ? 0 : 1;
                resChooser[0].setOptions(rIdx, resOptions);
                resChooser[0].invalidate();
            }
            if (sensorChooser[0] != null) {
                RoundVideoSession.CameraResolution cam = SharedSettings.roundVideoCameraResolution.get();
                int cIdx = cam == RoundVideoSession.CameraResolution.LOW ? 0
                        : cam == RoundVideoSession.CameraResolution.MEDIUM ? 1 : 2;
                sensorChooser[0].setOptions(cIdx, sensorOptions);
                sensorChooser[0].invalidate();
            }
            if (fpsChooser[0] != null) {
                int fIdx = SharedSettings.roundVideoFrameRate.get() == RoundVideoSession.FrameRate.FPS_60 ? 1 : 0;
                fpsChooser[0].setOptions(fIdx, fpsOptions);
                fpsChooser[0].invalidate();
            }
            if (zoomModeChooser[0] != null) {
                int zIdx = SharedSettings.roundVideoZoomMode.get() == RoundVideoSession.ZoomMode.GL_ONLY ? 1 : 0;
                zoomModeChooser[0].setOptions(zIdx, zoomModeOptions);
                zoomModeChooser[0].invalidate();
            }
            if (bitrateSeek[0] != null && bitrateVal[0] != null) {
                int bps = SharedSettings.roundVideoVideoBitrate.get();
                int idx = nearestBitrateIndex(bps);
                bitrateSeek[0].setProgress(idx / (float) (ROUND_STUDIO_BITRATES.length - 1));
                bitrateVal[0].setText(LocaleController.formatString(R.string.MirrlyRoundBitrateValue, Math.round(bps / 1000f)), true);
            }
            if (compSwitch[0] != null) {
                compSwitch[0].setChecked(SharedSettings.roundVideoComposition.get());
            }
            scaffold.subtitleView.setText(formatRoundStudioValue(), true);
            refreshList(true);
        };

        LinearLayout presetsRow = createChipsRow(context);
        addPresetChip(presetsRow, LocaleController.getString(R.string.MirrlyRoundPresetEco), () -> {
            SharedSettings.roundVideoOutputResolution.set(RoundVideoSession.OutputResolution.P360);
            SharedSettings.roundVideoCameraResolution.set(RoundVideoSession.CameraResolution.LOW);
            SharedSettings.roundVideoFrameRate.set(RoundVideoSession.FrameRate.FPS_30);
            SharedSettings.roundVideoVideoBitrate.set(800_000);
            syncUi.run();
        });
        addPresetChip(presetsRow, LocaleController.getString(R.string.MirrlyRoundPresetBalanced), () -> {
            SharedSettings.roundVideoOutputResolution.set(RoundVideoSession.OutputResolution.P480);
            SharedSettings.roundVideoCameraResolution.set(RoundVideoSession.CameraResolution.HIGH);
            SharedSettings.roundVideoFrameRate.set(RoundVideoSession.FrameRate.FPS_30);
            SharedSettings.roundVideoVideoBitrate.set(1_200_000);
            syncUi.run();
        });
        addPresetChip(presetsRow, LocaleController.getString(R.string.MirrlyRoundPresetHigh), () -> {
            SharedSettings.roundVideoOutputResolution.set(RoundVideoSession.OutputResolution.P480);
            SharedSettings.roundVideoCameraResolution.set(RoundVideoSession.CameraResolution.HIGH);
            SharedSettings.roundVideoFrameRate.set(RoundVideoSession.FrameRate.FPS_30);
            SharedSettings.roundVideoVideoBitrate.set(1_600_000);
            syncUi.run();
        });
        addPresetChip(presetsRow, LocaleController.getString(R.string.MirrlyRoundPresetStudio), () -> {
            SharedSettings.roundVideoOutputResolution.set(RoundVideoSession.OutputResolution.P480);
            SharedSettings.roundVideoCameraResolution.set(RoundVideoSession.CameraResolution.HIGH);
            SharedSettings.roundVideoFrameRate.set(RoundVideoSession.FrameRate.FPS_60);
            SharedSettings.roundVideoVideoBitrate.set(2_400_000);
            syncUi.run();
        });
        scaffold.body.addView(presetsRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 8));

        addSheetSectionLabel(scaffold.body, LocaleController.getString(R.string.MirrlyRoundResolutionTitle));
        resChooser[0] = addSheetSlideChooser(
                scaffold.body,
                SharedSettings.roundVideoOutputResolution.get() == RoundVideoSession.OutputResolution.P360 ? 0 : 1,
                resOptions,
                idx -> {
                    SharedSettings.roundVideoOutputResolution.set(idx == 0 ? RoundVideoSession.OutputResolution.P360 : RoundVideoSession.OutputResolution.P480);
                    scaffold.subtitleView.setText(formatRoundStudioValue(), true);
                    refreshList(true);
                }
        );

        addSheetSectionLabel(scaffold.body, LocaleController.getString(R.string.MirrlyRoundSensorTitle));
        RoundVideoSession.CameraResolution curCam = SharedSettings.roundVideoCameraResolution.get();
        sensorChooser[0] = addSheetSlideChooser(
                scaffold.body,
                curCam == RoundVideoSession.CameraResolution.LOW ? 0 : curCam == RoundVideoSession.CameraResolution.MEDIUM ? 1 : 2,
                sensorOptions,
                idx -> {
                    SharedSettings.roundVideoCameraResolution.set(
                            idx == 0 ? RoundVideoSession.CameraResolution.LOW
                                    : idx == 1 ? RoundVideoSession.CameraResolution.MEDIUM
                                    : RoundVideoSession.CameraResolution.HIGH
                    );
                    refreshList(true);
                }
        );

        addSheetSectionLabel(scaffold.body, LocaleController.getString(R.string.MirrlyRoundFpsTitle));
        fpsChooser[0] = addSheetSlideChooser(
                scaffold.body,
                SharedSettings.roundVideoFrameRate.get() == RoundVideoSession.FrameRate.FPS_60 ? 1 : 0,
                fpsOptions,
                idx -> {
                    SharedSettings.roundVideoFrameRate.set(idx == 1 ? RoundVideoSession.FrameRate.FPS_60 : RoundVideoSession.FrameRate.FPS_30);
                    scaffold.subtitleView.setText(formatRoundStudioValue(), true);
                    refreshList(true);
                }
        );

        addSheetSectionLabel(scaffold.body, LocaleController.getString(R.string.RoundVideoZoomMode));
        zoomModeChooser[0] = addSheetSlideChooser(
                scaffold.body,
                SharedSettings.roundVideoZoomMode.get() == RoundVideoSession.ZoomMode.GL_ONLY ? 1 : 0,
                zoomModeOptions,
                idx -> {
                    SharedSettings.roundVideoZoomMode.set(idx == 1 ? RoundVideoSession.ZoomMode.GL_ONLY : RoundVideoSession.ZoomMode.AUTO);
                    refreshList(true);
                }
        );

        int initBitrateIdx = nearestBitrateIndex(SharedSettings.roundVideoVideoBitrate.get());
        MirrlyUiKit.SliderRowRefs slider = addSheetSliderRow(
                scaffold.body,
                LocaleController.getString(R.string.MirrlyRoundBitrateLabel),
                LocaleController.formatString(R.string.MirrlyRoundBitrateValue, Math.round(SharedSettings.roundVideoVideoBitrate.get() / 1000f)),
                ROUND_STUDIO_BITRATES.length,
                initBitrateIdx / (float) (ROUND_STUDIO_BITRATES.length - 1),
                (stop, progress) -> {
                    int idx = Math.max(0, Math.min(ROUND_STUDIO_BITRATES.length - 1, Math.round(progress * (ROUND_STUDIO_BITRATES.length - 1))));
                    int bps = ROUND_STUDIO_BITRATES[idx];
                    SharedSettings.roundVideoVideoBitrate.set(bps);
                    if (bitrateVal[0] != null) {
                        bitrateVal[0].setText(LocaleController.formatString(R.string.MirrlyRoundBitrateValue, Math.round(bps / 1000f)), !stop);
                    }
                    if (stop) {
                        scaffold.subtitleView.setText(formatRoundStudioValue(), true);
                        refreshList(true);
                    }
                }
        );
        bitrateSeek[0] = slider.seekBar;
        bitrateVal[0] = slider.valueView;

        compSwitch[0] = addSheetSwitchRow(
                scaffold.body,
                R.drawable.msg_camera,
                LocaleController.getString(R.string.MirrlyRoundCompositionToggle),
                SharedSettings.roundVideoComposition.get(),
                false,
                enabled -> {
                    SharedSettings.roundVideoComposition.set(enabled);
                    refreshList(true);
                }
        );

        addSheetButton(scaffold.body, LocaleController.getString(R.string.MirrlyRoundZoomTutorialReplay), true, false, () -> {
            MirrlyConfig.resetRoundVideoZoomTutorial();
            BulletinFactory.of(scaffold.sheet.getContainer(), getResourceProvider())
                    .createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyRoundZoomTutorialReplayToast))
                    .show();
        });

        addSheetButton(scaffold.body, LocaleController.getString(R.string.MirrlyRoundResetBtn), true, false, () -> {
            SharedSettings.roundVideoOutputResolution.set(RoundVideoSession.OutputResolution.P480);
            SharedSettings.roundVideoCameraResolution.set(RoundVideoSession.CameraResolution.HIGH);
            SharedSettings.roundVideoFrameRate.set(RoundVideoSession.FrameRate.FPS_30);
            SharedSettings.roundVideoVideoBitrate.set(1_200_000);
            SharedSettings.roundVideoZoomMode.set(RoundVideoSession.ZoomMode.AUTO);
            SharedSettings.roundVideoComposition.set(true);
            MirrlyConfig.setRoundVideoCameraPolicy(MirrlyConfig.ROUND_CAMERA_FRONT);
            syncUi.run();
            BulletinFactory.of(scaffold.sheet.getContainer(), getResourceProvider())
                    .createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyRoundResetToast))
                    .show();
        });

        scaffold.sheet.show();
    }

    private static int nearestBitrateIndex(int bps) {
        int bestIdx = 3;
        int bestDiff = Integer.MAX_VALUE;
        for (int i = 0; i < ROUND_STUDIO_BITRATES.length; i++) {
            int diff = Math.abs(ROUND_STUDIO_BITRATES[i] - bps);
            if (diff < bestDiff) {
                bestDiff = diff;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private void showInChatSoundsSheet() {
        Context context = getParentActivity();
        if (context == null) return;

        MirrlyUiKit.SheetScaffold scaffold = createSheetScaffold(
                context,
                R.drawable.msg_tone_on,
                LocaleController.getString(R.string.MirrlySoundsSheetTitle),
                formatSoundsValue() + " · " + formatSoundsSubtext(),
                false
        );

        final TextCell[] sysBannerHolder = new TextCell[1];
        if (!getNotificationsController().isInChatSoundEnabledSetting()) {
            TextCell sysBtn = addSheetButton(
                    scaffold.body,
                    LocaleController.getString(R.string.MirrlySoundsGlobalOffBtn),
                    false,
                    true,
                    () -> {
                        getNotificationsController().enableInChatSoundFromMirrly();
                        if (sysBannerHolder[0] != null) {
                            sysBannerHolder[0].setVisibility(View.GONE);
                        }
                        BulletinFactory.of(scaffold.sheet.getContainer(), getResourceProvider())
                                .createSimpleBulletin(R.raw.sound_on, LocaleController.getString(R.string.MirrlySoundsEnabledToast))
                                .show();
                    }
            );
            sysBtn.setSubtitle(LocaleController.getString(R.string.MirrlySoundsGlobalOffSub));
            sysBannerHolder[0] = sysBtn;
        }

        addSheetSwitchRow(
                scaffold.body,
                R.drawable.msg_send,
                LocaleController.getString(R.string.MirrlyChatsSendSound),
                MirrlyConfig.isInChatSendSoundEnabled(),
                true,
                MirrlyConfig::setInChatSendSound
        );
        addSheetSwitchRow(
                scaffold.body,
                R.drawable.msg_notifications,
                LocaleController.getString(R.string.MirrlyChatsReceiveSound),
                MirrlyConfig.isInChatReceiveSoundEnabled(),
                true,
                MirrlyConfig::setInChatReceiveSound
        );
        addSheetSwitchRow(
                scaffold.body,
                R.drawable.msg_contacts,
                LocaleController.getString(R.string.MirrlySoundsPrivateOnly),
                MirrlyConfig.isInChatReceiveOnlyPrivate(),
                false,
                MirrlyConfig::setInChatReceiveOnlyPrivate
        );

        int initVolIdx = Math.max(0, Math.min(SOUND_VOL_STEPS,
                Math.round((MirrlyConfig.getInChatSoundVolumePercent() - SOUND_VOL_MIN) / (float) SOUND_VOL_STEP)));
        final AnimatedTextView[] volValRef = new AnimatedTextView[1];
        MirrlyUiKit.SliderRowRefs volSlider = addSheetSliderRow(
                scaffold.body,
                LocaleController.getString(R.string.MirrlySoundsVolumeLabel),
                MirrlyConfig.getInChatSoundVolumePercent() + "%",
                SOUND_VOL_STEPS + 1,
                initVolIdx / (float) SOUND_VOL_STEPS,
                (stop, progress) -> {
                    int idx = Math.max(0, Math.min(SOUND_VOL_STEPS, Math.round(progress * SOUND_VOL_STEPS)));
                    int pct = SOUND_VOL_MIN + idx * SOUND_VOL_STEP;
                    MirrlyConfig.setInChatSoundVolumePercent(pct);
                    if (volValRef[0] != null) {
                        volValRef[0].setText(pct + "%", !stop);
                    }
                    if (stop) {
                        scaffold.subtitleView.setText(formatSoundsValue() + " · " + formatSoundsSubtext(), true);
                    }
                }
        );
        volValRef[0] = volSlider.valueView;

        addSheetSectionLabel(scaffold.body, LocaleController.getString(R.string.MirrlySoundsStreamTitle));
        int curStream = MirrlyConfig.getInChatSoundStream();
        int streamIdx = curStream == MirrlyConfig.CHAT_SOUND_STREAM_MUSIC ? 1
                : curStream == MirrlyConfig.CHAT_SOUND_STREAM_NOTIFICATION ? 2 : 0;
        addSheetSlideChooser(
                scaffold.body,
                streamIdx,
                new String[]{
                        LocaleController.getString(R.string.MirrlySoundsStreamSystem),
                        LocaleController.getString(R.string.MirrlySoundsStreamMedia),
                        LocaleController.getString(R.string.MirrlySoundsStreamNotif)
                },
                idx -> {
                    int nextStream = idx == 1 ? MirrlyConfig.CHAT_SOUND_STREAM_MUSIC
                            : idx == 2 ? MirrlyConfig.CHAT_SOUND_STREAM_NOTIFICATION
                            : MirrlyConfig.CHAT_SOUND_STREAM_SYSTEM;
                    MirrlyConfig.setInChatSoundStream(nextStream);
                    scaffold.subtitleView.setText(formatSoundsValue() + " · " + formatSoundsSubtext(), true);
                }
        );

        addSheetSectionLabel(scaffold.body, LocaleController.getString(R.string.MirrlySoundsCooldownTitle));
        int cdIdx = nearestCooldownIndex(MirrlyConfig.getInChatSoundCooldownMs());
        addSheetSlideChooser(
                scaffold.body,
                cdIdx,
                new String[]{"0 ms", "350 ms", "700 ms", "1500 ms"},
                idx -> {
                    MirrlyConfig.setInChatSoundCooldownMs(SOUND_COOLDOWN_STEPS[idx]);
                    scaffold.subtitleView.setText(formatSoundsValue() + " · " + formatSoundsSubtext(), true);
                }
        );

        ButtonWithCounterView testBtn = MirrlyUiKit.createFlickerButton(context, getResourceProvider(), true);
        testBtn.setRound();
        testBtn.setText(LocaleController.getString(R.string.MirrlySoundsTestBtn), false);
        testBtn.setOnClickListener(v -> {
            if (!getNotificationsController().isInChatSoundEnabledSetting()) {
                getNotificationsController().enableInChatSoundFromMirrly();
                if (sysBannerHolder[0] != null) {
                    sysBannerHolder[0].setVisibility(View.GONE);
                }
            }
            getNotificationsController().playMirrlyTestChatSound();
        });
        scaffold.body.addView(testBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 16, 12, 16, 4));

        scaffold.sheet.show();
    }

    private static int nearestCooldownIndex(int ms) {
        int best = 1;
        int bestDiff = Integer.MAX_VALUE;
        for (int i = 0; i < SOUND_COOLDOWN_STEPS.length; i++) {
            int diff = Math.abs(SOUND_COOLDOWN_STEPS[i] - ms);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = i;
            }
        }
        return best;
    }

    private void showOwnTagSheet() {
        Context context = getParentActivity();
        if (context == null) return;

        MirrlyUiKit.SheetScaffold scaffold = createSheetScaffold(
                context,
                R.drawable.filled_crown_on,
                LocaleController.getString(R.string.MirrlyTagSheetTitle),
                formatOwnTagSubtext(),
                true
        );

        addSheetSectionLabel(scaffold.body, LocaleController.getString(R.string.MirrlyChatsTagsHeader));
        addSheetSlideChooser(
                scaffold.body,
                MirrlyConfig.getOwnChatTagStyle() == MirrlyConfig.OWN_CHAT_TAG_INSIDE_BUBBLE ? 1 : 0,
                new String[]{
                        LocaleController.getString(R.string.MirrlyChatsOwnTagStylePill),
                        LocaleController.getString(R.string.MirrlyChatsOwnTagStyleInside)
                },
                idx -> MirrlyConfig.setOwnChatTagStyle(
                        idx == 1 ? MirrlyConfig.OWN_CHAT_TAG_INSIDE_BUBBLE : MirrlyConfig.OWN_CHAT_TAG_PILL_ABOVE
                )
        );

        addSheetSwitchRow(
                scaffold.body,
                R.drawable.msg_message,
                LocaleController.getString(R.string.MirrlyTagFrequencyAll),
                MirrlyConfig.isOwnChatTagAllMessages(),
                true,
                MirrlyConfig::setOwnChatTagAllMessages
        );
        addSheetSwitchRow(
                scaffold.body,
                R.drawable.msg_sticker,
                LocaleController.getString(R.string.MirrlyTagShowBubbleless),
                MirrlyConfig.isOwnChatTagShowOnBubbleless(),
                true,
                MirrlyConfig::setOwnChatTagShowOnBubbleless
        );
        addSheetSwitchRow(
                scaffold.body,
                R.drawable.msg_blur_radial,
                LocaleController.getString(R.string.MirrlyTagPillBorder),
                MirrlyConfig.isOwnChatTagPillBorder(),
                false,
                MirrlyConfig::setOwnChatTagPillBorder
        );

        addSheetSectionLabel(scaffold.body, LocaleController.getString(R.string.MirrlyTagColorTitle));
        int colorIdx = Math.max(0, Math.min(3, MirrlyConfig.getOwnChatTagColorMode()));
        addSheetSlideChooser(
                scaffold.body,
                colorIdx,
                new String[]{
                        LocaleController.getString(R.string.MirrlyTagColorAuto),
                        LocaleController.getString(R.string.MirrlyTagColorAccent),
                        LocaleController.getString(R.string.MirrlyTagColorNeutral),
                        LocaleController.getString(R.string.MirrlyTagColorGlass)
                },
                idx -> {
                    MirrlyConfig.setOwnChatTagColorMode(idx);
                    scaffold.subtitleView.setText(formatOwnTagSubtext(), true);
                }
        );

        int initSizeIdx = Math.max(0, Math.min(TAG_SIZE_STEPS,
                Math.round((MirrlyConfig.getOwnChatTagTextSizeSp() - TAG_SIZE_MIN_SP) / TAG_SIZE_STEP_SP)));
        final AnimatedTextView[] sizeValRef = new AnimatedTextView[1];
        MirrlyUiKit.SliderRowRefs sizeSlider = addSheetSliderRow(
                scaffold.body,
                LocaleController.getString(R.string.MirrlyTagSizeTitle),
                String.format(Locale.US, "%.1f sp", MirrlyConfig.getOwnChatTagTextSizeSp()),
                TAG_SIZE_STEPS + 1,
                initSizeIdx / (float) TAG_SIZE_STEPS,
                (stop, progress) -> {
                    int idx = Math.max(0, Math.min(TAG_SIZE_STEPS, Math.round(progress * TAG_SIZE_STEPS)));
                    float sp = TAG_SIZE_MIN_SP + idx * TAG_SIZE_STEP_SP;
                    MirrlyConfig.setOwnChatTagTextSizeSp(sp);
                    if (sizeValRef[0] != null) {
                        sizeValRef[0].setText(String.format(Locale.US, "%.1f sp", sp), !stop);
                    }
                }
        );
        sizeValRef[0] = sizeSlider.valueView;

        addSheetSectionLabel(scaffold.body, LocaleController.getString(R.string.MirrlyTagCustomLabelTitle));
        LinearLayout labelRow = new LinearLayout(context);
        labelRow.setOrientation(LinearLayout.HORIZONTAL);
        labelRow.setGravity(Gravity.CENTER_VERTICAL);
        labelRow.setPadding(dp(16), dp(4), dp(16), dp(4));

        FrameLayout labelBox = new FrameLayout(context);
        labelBox.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, getResourceProvider(), false));
        labelBox.setPadding(dp(12), dp(8), dp(12), dp(8));

        EditTextBoldCursor labelEdit = createSheetInput(
                context,
                LocaleController.getString(R.string.MirrlyTagCustomLabelInputHint),
                MirrlyConfig.getOwnChatTagCustomLabel(),
                24,
                false
        );
        labelBox.addView(labelEdit, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL));

        ImageView applyBtn = new ImageView(context);
        applyBtn.setScaleType(ImageView.ScaleType.CENTER);
        applyBtn.setImageResource(R.drawable.msg_select);
        applyBtn.setBackground(Theme.createCircleDrawable(dp(38), Theme.getColor(Theme.key_featuredStickers_addButton, getResourceProvider())));
        applyBtn.setColorFilter(new PorterDuffColorFilter(Theme.getColor(Theme.key_featuredStickers_buttonText, getResourceProvider()), PorterDuff.Mode.SRC_IN));
        ScaleStateListAnimator.apply(applyBtn, 0.05f, 1.3f);

        ImageView clearBtn = new ImageView(context);
        clearBtn.setScaleType(ImageView.ScaleType.CENTER);
        clearBtn.setImageResource(R.drawable.msg_delete);
        clearBtn.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(19, getResourceProvider(), true));
        clearBtn.setColorFilter(new PorterDuffColorFilter(Theme.getColor(Theme.key_text_RedRegular, getResourceProvider()), PorterDuff.Mode.SRC_IN));
        clearBtn.setVisibility(TextUtils.isEmpty(MirrlyConfig.getOwnChatTagCustomLabel()) ? View.GONE : View.VISIBLE);

        Runnable applyLabel = () -> {
            String next = labelEdit.getText() != null ? labelEdit.getText().toString().trim() : "";
            MirrlyConfig.setOwnChatTagCustomLabel(next);
            clearBtn.setVisibility(TextUtils.isEmpty(next) ? View.GONE : View.VISIBLE);
            scaffold.subtitleView.setText(formatOwnTagSubtext(), true);
            AndroidUtilities.hideKeyboard(labelEdit);
        };
        applyBtn.setOnClickListener(v -> applyLabel.run());
        clearBtn.setOnClickListener(v -> {
            labelEdit.setText("");
            MirrlyConfig.setOwnChatTagCustomLabel("");
            clearBtn.setVisibility(View.GONE);
            scaffold.subtitleView.setText(formatOwnTagSubtext(), true);
        });
        labelEdit.setOnEditorActionListener((tv, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                applyLabel.run();
                return true;
            }
            return false;
        });

        if (LocaleController.isRTL) {
            labelRow.addView(applyBtn, LayoutHelper.createLinear(38, 38, 0, 0, 6, 0));
            labelRow.addView(clearBtn, LayoutHelper.createLinear(38, 38, 0, 0, 6, 0));
            labelRow.addView(labelBox, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        } else {
            labelRow.addView(labelBox, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 6, 0));
            labelRow.addView(clearBtn, LayoutHelper.createLinear(38, 38, 0, 0, 6, 0));
            labelRow.addView(applyBtn, LayoutHelper.createLinear(38, 38));
        }
        scaffold.body.addView(labelRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView labelHint = new TextView(context);
        labelHint.setText(LocaleController.getString(R.string.MirrlyTagCustomLabelHint));
        labelHint.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        labelHint.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, getResourceProvider()));
        labelHint.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        labelHint.setPadding(dp(18), dp(2), dp(18), dp(6));
        scaffold.body.addView(labelHint, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addSheetSwitchRow(
                scaffold.body,
                R.drawable.msg_edit,
                LocaleController.getString(R.string.MirrlyTagOverrideRank),
                MirrlyConfig.isOwnChatTagOverrideRank(),
                false,
                MirrlyConfig::setOwnChatTagOverrideRank
        );

        scaffold.sheet.setOnDismissListener(d -> {
            String next = labelEdit.getText() != null ? labelEdit.getText().toString().trim() : "";
            if (!TextUtils.equals(next, MirrlyConfig.getOwnChatTagCustomLabel())) {
                MirrlyConfig.setOwnChatTagCustomLabel(next);
            }
            AndroidUtilities.hideKeyboard(labelEdit);
        });

        scaffold.sheet.show();
    }

    // =========================================================================================
    // Delegated Frosted Sheet Building Blocks (Shared via MirrlyUiKit)
    // =========================================================================================

    private MirrlyUiKit.SheetScaffold createSheetScaffold(
            @NonNull Context context,
            @DrawableRes int iconResId,
            @NonNull CharSequence title,
            @Nullable CharSequence subtitle,
            boolean needKeyboardFocus
    ) {
        return MirrlyUiKit.createSheetScaffold(context, getResourceProvider(), iconResId, title, subtitle, needKeyboardFocus);
    }

    private void addSheetSectionLabel(@NonNull LinearLayout body, @NonNull CharSequence text) {
        MirrlyUiKit.addSheetSectionLabel(body, getResourceProvider(), text);
    }

    private MirrlyUiKit.IconSwitchCell addSheetSwitchRow(
            @NonNull LinearLayout body,
            @DrawableRes int iconResId,
            @NonNull CharSequence title,
            boolean initialChecked,
            boolean divider,
            @NonNull Utilities.Callback<Boolean> onToggle
    ) {
        return MirrlyUiKit.addSheetSwitchRow(body, getResourceProvider(), iconResId, title, initialChecked, divider, onToggle);
    }

    private SlideChooseView addSheetSlideChooser(
            @NonNull LinearLayout body,
            int selectedIndex,
            @NonNull String[] options,
            @NonNull Utilities.Callback<Integer> onSelected
    ) {
        return MirrlyUiKit.addSheetSlideChooser(body, getResourceProvider(), selectedIndex, options, onSelected);
    }

    private MirrlyUiKit.SliderRowRefs addSheetSliderRow(
            @NonNull LinearLayout body,
            @NonNull CharSequence label,
            @NonNull CharSequence initialValue,
            int stepsCount,
            float initialProgress,
            @NonNull SeekBarView.SeekBarViewDelegate delegate
    ) {
        return MirrlyUiKit.addSheetSliderRow(body, getResourceProvider(), label, initialValue, stepsCount, initialProgress, delegate);
    }

    private TextCell addSheetButton(
            @NonNull LinearLayout body,
            @NonNull CharSequence text,
            boolean accent,
            boolean red,
            @NonNull Runnable onClick
    ) {
        return MirrlyUiKit.addSheetButton(body, getResourceProvider(), text, accent, red, onClick);
    }

    private LinearLayout createChipsRow(@NonNull Context context) {
        return MirrlyUiKit.createChipsRow(context);
    }

    private void addPresetChip(@NonNull LinearLayout row, @NonNull CharSequence label, @NonNull Runnable onClick) {
        MirrlyUiKit.addPresetChip(row, getResourceProvider(), label, onClick);
    }

    private EditTextBoldCursor createSheetInput(
            @NonNull Context context,
            @Nullable String hint,
            @Nullable String initialValue,
            int maxLen,
            boolean uriInput
    ) {
        return MirrlyUiKit.createSheetInput(context, getResourceProvider(), hint, initialValue, maxLen, uriInput);
    }

    // =========================================================================================
    // Live Interactive Own-Tag Preview Cell (Multi-Role + Series / Bubbleless Scenarios)
    // =========================================================================================

    private static class OwnTagPreviewCell extends FrameLayout implements Theme.Colorable {

        private static final int ROLE_OWNER = 0;
        private static final int ROLE_ADMIN = 1;
        private static final int ROLE_MEMBER = 2;
        private static final int ROLE_COUNT = 3;

        private static final int SCENARIO_SERIES = 0;
        private static final int SCENARIO_BUBBLELESS = 1;
        private static final long PREVIEW_CHAT_ID = 1000001L;

        private final int currentAccount;
        @Nullable
        private final Theme.ResourcesProvider resourcesProvider;

        private final FrameLayout previewContainer;
        private final LinearLayout messagesContainer;
        private final LinearLayout roleChip;
        private final View roleDotView;
        private final AnimatedTextView roleTextView;
        private final LinearLayout scenarioChip;
        private final AnimatedTextView scenarioTextView;
        private final TextView hiddenHintView;

        private final ChatMessageCell firstMessageCell;
        private final ChatMessageCell secondMessageCell;

        private final GlassSourceColor glassColorSource = new GlassSourceColor();
        private final BlurredBackgroundDrawableViewFactory glassFactory;
        private final BlurredBackgroundDrawable roleChipGlass;
        private final BlurredBackgroundDrawable scenarioChipGlass;

        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF borderRect = new RectF();
        private final Rect savedDrawableBounds = new Rect();

        @Nullable
        private Drawable wallpaperDrawable;
        @Nullable
        private BackgroundGradientDrawable.Disposable bgDisposable;
        private boolean wallpaperLoadRequested;

        private int previewRole = ROLE_OWNER;
        private int previewScenario = SCENARIO_SERIES;
        private int backdropColor;
        private float backdropLuminance;

        private MessageObject firstMessageObject;
        private MessageObject secondMessageObject;

        public OwnTagPreviewCell(Context context, int currentAccount, @Nullable Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.currentAccount = currentAccount;
            this.resourcesProvider = resourcesProvider;
            this.glassFactory = new BlurredBackgroundDrawableViewFactory(glassColorSource);

            setPadding(dp(10), dp(10), dp(10), dp(10));
            setClipToPadding(false);

            previewContainer = new FrameLayout(context) {
                @Override
                protected void dispatchDraw(Canvas canvas) {
                    drawChatWallpaper(canvas, getWidth(), getHeight());
                    super.dispatchDraw(canvas);
                    final float radius = dp(14);
                    borderRect.set(0.5f, 0.5f, getWidth() - 0.5f, getHeight() - 0.5f);
                    canvas.drawRoundRect(borderRect, radius, radius, borderPaint);
                }

                @Override
                protected void onDetachedFromWindow() {
                    disposeWallpaper();
                    super.onDetachedFromWindow();
                }
            };
            previewContainer.setClipToOutline(true);
            previewContainer.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(14));
                }
            });
            previewContainer.setClickable(true);
            previewContainer.setFocusable(true);
            previewContainer.setOnClickListener(v -> cycleRole());
            addView(previewContainer, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            messagesContainer = new LinearLayout(context) {
                @Override
                public boolean onInterceptTouchEvent(MotionEvent ev) {
                    return true;
                }
            };
            messagesContainer.setOrientation(LinearLayout.VERTICAL);
            messagesContainer.setClipChildren(false);
            messagesContainer.setClipToPadding(false);
            messagesContainer.setPadding(0, dp(38), 0, dp(10));
            messagesContainer.setClickable(true);
            messagesContainer.setOnClickListener(v -> cycleRole());
            previewContainer.addView(messagesContainer, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            final ChatMessageCell.ChatMessageCellDelegate cellDelegate = new ChatMessageCell.ChatMessageCellDelegate() {
                @Override
                public boolean isOwner(long uid) {
                    return previewRole == ROLE_OWNER;
                }

                @Override
                public boolean isAdmin(long uid) {
                    return previewRole == ROLE_ADMIN;
                }

                @Override
                public String getSelfChatRank(long chatId) {
                    return resolvePreviewGroupRank();
                }

                @Override
                public float getChatBackdropLuminance() {
                    return backdropLuminance;
                }
            };

            firstMessageCell = createPreviewMessageCell(context, cellDelegate);
            secondMessageCell = createPreviewMessageCell(context, cellDelegate);
            messagesContainer.addView(firstMessageCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            messagesContainer.addView(secondMessageCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            hiddenHintView = new TextView(context);
            hiddenHintView.setText(LocaleController.getString(R.string.MirrlyTagPreviewHiddenHint));
            hiddenHintView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
            hiddenHintView.setGravity(Gravity.CENTER);
            hiddenHintView.setPadding(dp(12), dp(4), dp(12), dp(4));
            hiddenHintView.setVisibility(GONE);
            messagesContainer.addView(hiddenHintView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 12, 6, 12, 0));

            BlurredBackgroundColorProvider chipColorProvider = createChipColorProvider();

            roleChip = new LinearLayout(context);
            roleChip.setOrientation(LinearLayout.HORIZONTAL);
            roleChip.setGravity(Gravity.CENTER_VERTICAL);
            roleChip.setPadding(dp(9), dp(4), dp(10), dp(4));
            roleChip.setClickable(true);
            roleChip.setFocusable(true);
            roleChip.setOnClickListener(v -> cycleRole());
            ScaleStateListAnimator.apply(roleChip, 0.06f, 1.5f);
            MirrlyUiKit.attachDisallowInterceptTouch(roleChip);

            roleChipGlass = glassFactory.create(roleChip, chipColorProvider).setRadius(dp(13));
            roleChip.setBackground(roleChipGlass);

            dotStrokePaint.setStyle(Paint.Style.STROKE);
            dotStrokePaint.setStrokeWidth(AndroidUtilities.dpf2(1f));
            roleDotView = new View(context) {
                @Override
                protected void onDraw(Canvas canvas) {
                    final float cx = getWidth() * 0.5f;
                    final float cy = getHeight() * 0.5f;
                    final float r = AndroidUtilities.dpf2(3.5f);
                    canvas.drawCircle(cx, cy, r, dotPaint);
                    canvas.drawCircle(cx, cy, r, dotStrokePaint);
                }
            };
            roleChip.addView(roleDotView, LayoutHelper.createLinear(8, 8, Gravity.CENTER_VERTICAL, 0, 0, 6, 0));

            roleTextView = new AnimatedTextView(context, false, true, true);
            roleTextView.setTextSize(dp(12));
            roleTextView.setTypeface(AndroidUtilities.bold());
            roleTextView.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
            roleTextView.setAnimationProperties(0.4f, 0L, 260L, CubicBezierInterpolator.EASE_OUT_QUINT);
            roleChip.addView(roleTextView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 18, Gravity.CENTER_VERTICAL));

            previewContainer.addView(roleChip, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 26, Gravity.TOP | Gravity.LEFT, 10, 10, 10, 0));

            scenarioChip = new LinearLayout(context);
            scenarioChip.setOrientation(LinearLayout.HORIZONTAL);
            scenarioChip.setGravity(Gravity.CENTER_VERTICAL);
            scenarioChip.setPadding(dp(10), dp(4), dp(10), dp(4));
            scenarioChip.setClickable(true);
            scenarioChip.setFocusable(true);
            scenarioChip.setOnClickListener(v -> toggleScenario());
            ScaleStateListAnimator.apply(scenarioChip, 0.06f, 1.5f);
            MirrlyUiKit.attachDisallowInterceptTouch(scenarioChip);

            scenarioChipGlass = glassFactory.create(scenarioChip, chipColorProvider).setRadius(dp(13));
            scenarioChip.setBackground(scenarioChipGlass);

            scenarioTextView = new AnimatedTextView(context, false, true, true);
            scenarioTextView.setTextSize(dp(12));
            scenarioTextView.setTypeface(AndroidUtilities.bold());
            scenarioTextView.setGravity(Gravity.CENTER);
            scenarioTextView.setAnimationProperties(0.4f, 0L, 220L, CubicBezierInterpolator.EASE_OUT_QUINT);
            scenarioChip.addView(scenarioTextView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 18, Gravity.CENTER_VERTICAL));

            previewContainer.addView(scenarioChip, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 26, Gravity.TOP | Gravity.RIGHT, 10, 10, 10, 0));

            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(AndroidUtilities.dpf2(1f));

            refreshPreview(true, false);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    heightMeasureSpec
            );
        }

        private BlurredBackgroundColorProvider createChipColorProvider() {
            return new BlurredBackgroundColorProvider() {
                @Override
                public int getShadowColor() {
                    return backdropLuminance < 0.50f ? 0x28000000 : 0x18000000;
                }

                @Override
                public int getBackgroundColor() {
                    if (backdropLuminance < 0.50f) {
                        return ColorUtils.setAlphaComponent(0xFF14181E, 0xA6);
                    }
                    return ColorUtils.setAlphaComponent(0xFFF6F8FA, 0xCC);
                }

                @Override
                public int getStrokeColorTop() {
                    return backdropLuminance < 0.50f ? 0x38FFFFFF : 0x16000000;
                }

                @Override
                public int getStrokeColorBottom() {
                    return backdropLuminance < 0.50f ? 0x14FFFFFF : 0x22000000;
                }
            };
        }

        private ChatMessageCell createPreviewMessageCell(Context context, ChatMessageCell.ChatMessageCellDelegate delegate) {
            ChatMessageCell cell = new ChatMessageCell(context, currentAccount, false, null, resourcesProvider);
            cell.allowOwnTagInPreview = true;
            cell.isChat = true;
            cell.setFullyDraw(true);
            cell.setDelegate(delegate);
            cell.setSelfChatTagGlassFactory(glassFactory);
            cell.setClickable(false);
            cell.setLongClickable(false);
            return cell;
        }

        private void cycleRole() {
            previewRole = (previewRole + 1) % ROLE_COUNT;
            MirrlyHaptics.performKeyboardTap(this);
            refreshPreview(false, true);
        }

        private void toggleScenario() {
            previewScenario = previewScenario == SCENARIO_SERIES ? SCENARIO_BUBBLELESS : SCENARIO_SERIES;
            MirrlyHaptics.performKeyboardTap(scenarioChip);
            refreshPreview(false, true);
        }

        private String resolveRoleTitle() {
            if (previewRole == ROLE_OWNER) {
                return LocaleController.getString(R.string.ChatTagOwner);
            }
            if (previewRole == ROLE_ADMIN) {
                return LocaleController.getString(R.string.ChatTagAdmin);
            }
            return LocaleController.getString(R.string.MirrlyChatsPreviewRoleMember);
        }

        @Nullable
        private String resolvePreviewGroupRank() {
            if (previewRole == ROLE_OWNER) {
                return LocaleController.getString(R.string.ChatTagOwner);
            }
            if (previewRole == ROLE_ADMIN) {
                return LocaleController.getString(R.string.ChatTagAdmin);
            }
            return null;
        }

        private int resolveRoleAccentColor() {
            if (previewRole == ROLE_OWNER) {
                return Theme.getColor(Theme.key_chat_tagCreator, resourcesProvider);
            }
            if (previewRole == ROLE_ADMIN) {
                return Theme.getColor(Theme.key_chat_tagAdmin, resourcesProvider);
            }
            return backdropLuminance < 0.50f ? 0xFFB0B8C4 : 0xFF6B7280;
        }

        private void ensureWallpaperAndBackdrop() {
            Drawable cached = Theme.getCachedWallpaperNonBlocking();
            if (cached == null && !wallpaperLoadRequested) {
                wallpaperLoadRequested = true;
                Theme.loadWallpaper(true);
                cached = Theme.getCachedWallpaperNonBlocking();
            }
            if (cached != wallpaperDrawable) {
                disposeWallpaper();
                wallpaperDrawable = cached;
            }
            backdropColor = computeBackdropColor(wallpaperDrawable);
            backdropLuminance = GlassContrastHelper.computeLuminance(backdropColor);
            glassColorSource.setColor(backdropColor);
        }

        private int computeBackdropColor(@Nullable Drawable drawable) {
            if (SharedConfig.compactMode) {
                return Theme.getColor(Theme.key_chat_compact_background, resourcesProvider);
            }
            if (drawable instanceof ColorDrawable) {
                return ColorUtils.setAlphaComponent(((ColorDrawable) drawable).getColor(), 0xFF);
            }
            if (drawable instanceof BackgroundGradientDrawable) {
                int[] colors = ((BackgroundGradientDrawable) drawable).getColorsList();
                if (colors != null && colors.length > 0) {
                    return ColorUtils.setAlphaComponent(
                            colors.length > 1 ? AndroidUtilities.getAverageColor(colors[0], colors[1]) : colors[0],
                            0xFF
                    );
                }
            }
            if (drawable instanceof MotionBackgroundDrawable) {
                int[] colors = ((MotionBackgroundDrawable) drawable).getColors();
                if (colors != null && colors.length > 0) {
                    int blended = colors[0];
                    if (colors.length > 1) {
                        blended = AndroidUtilities.getAverageColor(blended, colors[1]);
                    }
                    return ColorUtils.setAlphaComponent(blended, 0xFF);
                }
            }
            if (drawable instanceof BitmapDrawable) {
                Bitmap bitmap = ((BitmapDrawable) drawable).getBitmap();
                if (bitmap != null && !bitmap.isRecycled()) {
                    return ColorUtils.setAlphaComponent(AndroidUtilities.calcBitmapColor(bitmap), 0xFF);
                }
            }
            int wallpaperFallback = Theme.getColor(Theme.key_chat_wallpaper, resourcesProvider);
            if ((wallpaperFallback >>> 24) == 0) {
                wallpaperFallback = Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider);
            }
            return ColorUtils.setAlphaComponent(wallpaperFallback, 0xFF);
        }

        private void drawChatWallpaper(Canvas canvas, int width, int height) {
            if (width <= 0 || height <= 0) {
                return;
            }
            if (SharedConfig.compactMode) {
                canvas.drawColor(Theme.getColor(Theme.key_chat_compact_background, resourcesProvider));
                return;
            }
            if (wallpaperDrawable == null) {
                wallpaperDrawable = Theme.getCachedWallpaperNonBlocking();
            }
            if (wallpaperDrawable == null) {
                canvas.drawColor(backdropColor);
                return;
            }
            wallpaperDrawable.copyBounds(savedDrawableBounds);
            if (wallpaperDrawable instanceof BackgroundGradientDrawable) {
                wallpaperDrawable.setBounds(0, 0, width, height);
                BackgroundGradientDrawable gradientDrawable = (BackgroundGradientDrawable) wallpaperDrawable;
                bgDisposable = gradientDrawable.drawExactBoundsSize(canvas, previewContainer, 0.5f);
            } else if (wallpaperDrawable instanceof BitmapDrawable) {
                int iw = wallpaperDrawable.getIntrinsicWidth();
                int ih = wallpaperDrawable.getIntrinsicHeight();
                if (iw > 0 && ih > 0) {
                    float scale = Math.max((float) width / iw, (float) height / ih);
                    int sw = Math.round(iw * scale);
                    int sh = Math.round(ih * scale);
                    int dx = (width - sw) / 2;
                    int dy = (height - sh) / 2;
                    wallpaperDrawable.setBounds(dx, dy, dx + sw, dy + sh);
                } else {
                    wallpaperDrawable.setBounds(0, 0, width, height);
                }
                wallpaperDrawable.draw(canvas);
            } else {
                wallpaperDrawable.setBounds(0, 0, width, height);
                wallpaperDrawable.draw(canvas);
            }
            wallpaperDrawable.setBounds(savedDrawableBounds);
        }

        private void disposeWallpaper() {
            if (bgDisposable != null) {
                bgDisposable.dispose();
                bgDisposable = null;
            }
        }

        private void ensurePreviewMessages() {
            long selfId = UserConfig.getInstance(currentAccount).getClientUserId();
            if (selfId <= 0) {
                selfId = 1L;
            }
            TLRPC.User currentUser = UserConfig.getInstance(currentAccount).getCurrentUser();
            if (currentUser != null && MessagesController.getInstance(currentAccount).getUser(currentUser.id) == null) {
                MessagesController.getInstance(currentAccount).putUser(currentUser, true);
            }
            final String groupRank = resolvePreviewGroupRank();
            final int now = (int) (System.currentTimeMillis() / 1000L);
            final String text1 = previewScenario == SCENARIO_BUBBLELESS
                    ? LocaleController.getString(R.string.MirrlyChatsPreviewMsgSticker)
                    : LocaleController.getString(R.string.MirrlyChatsPreviewMsg1);
            final String text2 = previewScenario == SCENARIO_BUBBLELESS
                    ? "\uD83D\uDC4D"
                    : LocaleController.getString(R.string.MirrlyChatsPreviewMsg2);

            TLRPC.TL_message msg1 = createOutgoingMessage(1001, selfId, now - 60, text1, groupRank);
            firstMessageObject = new MessageObject(currentAccount, msg1, true, false);
            firstMessageObject.sendPreview = true;

            TLRPC.TL_message msg2 = createOutgoingMessage(1002, selfId, now - 30, text2, groupRank);
            secondMessageObject = new MessageObject(currentAccount, msg2, true, false);
            secondMessageObject.sendPreview = true;
        }

        private TLRPC.TL_message createOutgoingMessage(int id, long selfId, int date, String text, @Nullable String rank) {
            TLRPC.TL_message msg = new TLRPC.TL_message();
            msg.id = id;
            msg.flags = 259;
            msg.out = true;
            msg.unread = false;
            msg.dialog_id = -PREVIEW_CHAT_ID;
            msg.peer_id = new TLRPC.TL_peerChannel();
            msg.peer_id.channel_id = PREVIEW_CHAT_ID;
            msg.from_id = new TLRPC.TL_peerUser();
            msg.from_id.user_id = selfId;
            msg.date = date;
            msg.message = text;
            msg.from_rank = rank;
            msg.media = new TLRPC.TL_messageMediaEmpty();
            return msg;
        }

        private void updateChipVisuals(boolean animated) {
            final int roleColor = ColorUtils.setAlphaComponent(resolveRoleAccentColor(), 0xFF);
            final int chipBg = roleChipGlass != null
                    ? Theme.multAlpha(Theme.getColor(Theme.key_windowBackgroundWhite), MirrlyConfig.getEffectiveGlassAlpha(0.32f))
                    : 0;
            final float chipWcag = GlassContrastHelper.computeCompositeWcagLuminance(chipBg, backdropLuminance);
            final int resolvedText = GlassContrastHelper.resolveAdaptiveColorFromWcag(
                    Theme.getColor(Theme.key_windowBackgroundWhiteBlackText), chipWcag, false, false);
            final boolean isDarkChipText = GlassContrastHelper.computeRelativeLuminance(resolvedText) < 0.179f;
            dotPaint.setColor(roleColor);
            dotStrokePaint.setColor(isDarkChipText ? 0x26000000 : 0x33FFFFFF);
            borderPaint.setColor(isDarkChipText ? 0x18000000 : 0x22FFFFFF);
            roleDotView.invalidate();

            roleTextView.setTextColor(resolvedText);
            GlassContrastHelper.applyOpticalTextHalo(roleTextView.getPaint(), resolvedText, isDarkChipText ? 0f : 0.55f);
            final String chipLabel = LocaleController.formatString(R.string.MirrlyChatsPreviewRolePrefix, resolveRoleTitle());
            if (!TextUtils.equals(roleTextView.getText(), chipLabel)) {
                roleTextView.setText(chipLabel, animated);
            }

            scenarioTextView.setTextColor(resolvedText);
            GlassContrastHelper.applyOpticalTextHalo(scenarioTextView.getPaint(), resolvedText, isDarkChipText ? 0f : 0.55f);
            final String scenarioLabel = LocaleController.getString(
                    previewScenario == SCENARIO_BUBBLELESS ? R.string.MirrlyTagPreviewScenarioMedia : R.string.MirrlyTagPreviewScenarioText
            );
            if (!TextUtils.equals(scenarioTextView.getText(), scenarioLabel)) {
                scenarioTextView.setText(scenarioLabel, animated);
            }

            final boolean showHiddenMemberHint = MirrlyConfig.isShowOwnChatTagEnabled()
                    && previewRole == ROLE_MEMBER
                    && TextUtils.isEmpty(MirrlyConfig.getOwnChatTagCustomLabel());
            hiddenHintView.setVisibility(showHiddenMemberHint ? VISIBLE : GONE);
            hiddenHintView.setTextColor(resolvedText);
            GlassContrastHelper.applyOpticalTextHalo(hiddenHintView.getPaint(), resolvedText, isDarkChipText ? 0f : 0.45f);

            if (roleChipGlass != null) roleChipGlass.invalidateSelf();
            if (scenarioChipGlass != null) scenarioChipGlass.invalidateSelf();
        }

        public void refreshPreview(boolean refreshWallpaper, boolean animated) {
            if (refreshWallpaper || wallpaperDrawable == null) {
                ensureWallpaperAndBackdrop();
            }
            updateChipVisuals(animated);
            ensurePreviewMessages();

            final boolean series = previewScenario == SCENARIO_SERIES;
            firstMessageCell.forceResetMessageObject();
            firstMessageCell.setMessageObject(firstMessageObject, null, series, false, false);
            firstMessageCell.invalidate();

            secondMessageCell.forceResetMessageObject();
            secondMessageCell.setMessageObject(secondMessageObject, null, false, series, false);
            secondMessageCell.invalidate();

            previewContainer.invalidate();
            requestLayout();
        }

        @Override
        public void updateColors() {
            refreshPreview(true, false);
        }

        public static final class Factory extends UItem.UItemFactory<OwnTagPreviewCell> {
            static {
                setup(new Factory());
            }

            @Override
            public OwnTagPreviewCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                return new OwnTagPreviewCell(context, currentAccount, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                if (view instanceof OwnTagPreviewCell) {
                    ((OwnTagPreviewCell) view).refreshPreview(true, false);
                }
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return false;
            }

            public static UItem of(int id) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                return item;
            }
        }
    }
}
