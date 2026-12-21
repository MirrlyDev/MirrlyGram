package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.MimeTypeMap;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.DefaultItemAnimator;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.ImageLoader;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.mirrly.MirrlyBotPostDispatcher;
import org.telegram.messenger.mirrly.MirrlyBotPostModels;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.BotButtonRowSpec;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.BotButtonSpec;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.BotChannelPostDraft;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.ButtonTemplate;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.PresetLabels;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.ScheduledBotPost;
import org.telegram.messenger.mirrly.MirrlyBotPostStore;
import org.telegram.messenger.mirrly.MirrlyBotPostStore.EffectivePreset;
import org.telegram.messenger.mirrly.MirrlyBotSessionHelper;
import org.telegram.messenger.mirrly.MirrlyStandaloneBotStore;
import org.telegram.messenger.mirrly.MirrlyStandaloneBotStore.StandaloneBotSummary;
import org.telegram.messenger.mirrly.MirrlyVaultStorage;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_stars;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.SimpleActionBarMenu;
import org.telegram.ui.ActionBar.SimpleActionBarMenuItem;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.ActionBar.ThemeDescription;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Components.AIEditorAlert;
import org.telegram.ui.Components.AnimatedEmojiDrawable;
import org.telegram.ui.Components.AnimatedEmojiSpan;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ChatAttachAlert;
import org.telegram.ui.Components.ChatAttachAlertDocumentLayout;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.EditTextCaption;
import org.telegram.ui.Components.FormattedDateSpan;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.OutlineTextContainerView;
import org.telegram.ui.Components.QuoteSpan;
import org.telegram.ui.Components.RecyclerItemsEnterAnimator;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.Switch;
import org.telegram.ui.Components.TextStyleSpan;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.URLSpanReplacement;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;
import org.telegram.ui.Components.voip.CellFlickerDrawable;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;
import org.telegram.utils.code.highlight.CodeHighlighting;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;

/**
 * Full-screen native Telegram channel post composer built on SimpleActionBar +
 * BaseFragmentSimpleGlass + UniversalRecyclerView sections, with compact inline
 * presets, CellFlickerDrawable colored button pills, AnimatedTextView odometers,
 * collapsible media limit tip, and tactile native controls.
 */
public class MirrlyBotPostEditorActivity extends BaseFragment {

    private static final int ID_QUEUE = 1;
    private static final int ID_TEMPLATES = 2;
    private static final int ID_BOT_SETTINGS = 3;
    private static final int REQ_PICK_DOCUMENT = 8911;

    private static final int ITEM_BOT_SECTION = 9;
    private static final int ITEM_TEXT_SECTION = 10;
    private static final int ITEM_MEDIA_SECTION = 11;
    private static final int ITEM_BUTTONS_SECTION = 12;
    private static final int ITEM_OPT_SILENT = 20;
    private static final int ITEM_OPT_NO_PREVIEW = 21;
    private static final int ITEM_OPT_NO_FORWARDS = 22;
    private static final int ITEM_BOTTOM_SPACE = 30;

    private final long channelId;
    private final boolean isEditMode;
    @Nullable
    private final MessageObject editingSourceMessage;
    private final ArrayList<Integer> availableBotAccounts = new ArrayList<>();

    private BotChannelPostDraft draft;
    private boolean skipDraftSaveOnExit;
    private boolean showMediaLimitHint;

    private FrameLayout rootLayout;
    private UniversalRecyclerView listView;
    private RecyclerItemsEnterAnimator enterAnimator;
    private boolean enterAnimated;

    private LinearLayout botSection;
    private ImageView botSectionIcon;
    private TextView botSectionTitleView;
    private TextView botSectionSubView;
    private TextView botSectionActionBtn;

    private LinearLayout textSection;
    private AnimatedTextView charCounterView;
    private EditTextCaption captionEdit;
    private HorizontalScrollView premiumFmtContainer;
    private Switch premiumFmtSwitch;
    private boolean premiumFormattingEnabled;
    @Nullable
    private SelectAnimatedEmojiDialog.SelectAnimatedEmojiDialogWindow selectEmojiWindow;

    private LinearLayout mediaSection;
    private View mediaAttachRow;
    private LinearLayout mediaAttachedRow;
    private ImageView mediaThumbView;
    private TextView mediaNameView;
    private TextView mediaMetaView;
    private ImageView mediaReplaceBtn;
    private ImageView mediaRemoveBtn;

    private LinearLayout buttonsSection;
    private AnimatedTextView buttonsCountView;
    private LinearLayout buttonsRowsContainer;
    private TextView emptyButtonsHint;
    private LinearLayout addRowAction;
    private LinearLayout presetsRow;

    private LinearLayout bottomBar;
    private ButtonWithCounterView previewBtn;
    @Nullable
    private SimpleActionBarMenuItem queueMenuItem;
    @Nullable
    private SimpleActionBarMenuItem templatesMenuItem;
    @Nullable
    private AnimatedTextView queueBadgeView;

    @Nullable
    private ChatAttachAlert chatAttachAlert;
    private boolean observerRegistered;

    private final NotificationCenter.NotificationCenterDelegate storeObserver = this::onStoreUpdated;

    private void onStoreUpdated(int id, int acc, Object... args) {
        if (id == NotificationCenter.mirrlyBotPostStoreDidUpdate) {
            if (draft != null && draft.isStandaloneBot()) {
                if (draft.standaloneBotId <= 0L || !MirrlyStandaloneBotStore.getInstance().hasBot(draft.standaloneBotId)) {
                    draft.standaloneBotId = MirrlyStandaloneBotStore.getInstance().getSelectedBotIdForChannel(channelId);
                }
                if (simpleActionBar != null) {
                    simpleActionBar.setSubtitle(buildBotSubtitle());
                }
                refreshBotStatusBar();
            }
            updateQueueBadge();
        }
    }

    public MirrlyBotPostEditorActivity(
            int botAccountId,
            long channelId,
            @Nullable String channelTitle,
            @Nullable String channelUsername
    ) {
        this(botAccountId, 0L, channelId, channelTitle, channelUsername, null);
    }

    public MirrlyBotPostEditorActivity(
            int botAccountId,
            long channelId,
            @Nullable String channelTitle,
            @Nullable String channelUsername,
            @Nullable MessageObject editingMessage
    ) {
        this(botAccountId, 0L, channelId, channelTitle, channelUsername, editingMessage);
    }

    public MirrlyBotPostEditorActivity(
            int botAccountId,
            long standaloneBotId,
            long channelId,
            @Nullable String channelTitle,
            @Nullable String channelUsername,
            @Nullable MessageObject editingMessage
    ) {
        this.channelId = Math.abs(channelId);
        this.editingSourceMessage = editingMessage;
        this.isEditMode = editingMessage != null && editingMessage.getId() > 0;
        if (botAccountId >= 0) {
            this.availableBotAccounts.add(botAccountId);
        }

        final long initialStandaloneId = (standaloneBotId > 0L)
                ? standaloneBotId
                : (botAccountId == MirrlyBotPostModels.BOT_ACCOUNT_STANDALONE
                ? MirrlyStandaloneBotStore.getInstance().getSelectedBotIdForChannel(this.channelId)
                : 0L);

        if (isEditMode && editingMessage.messageOwner != null) {
            BotChannelPostDraft editDraft = new BotChannelPostDraft();
            editDraft.botAccountId = botAccountId;
            editDraft.standaloneBotId = initialStandaloneId;
            editDraft.channelId = this.channelId;
            editDraft.channelTitle = channelTitle != null ? channelTitle : "";
            editDraft.channelUsername = channelUsername != null ? channelUsername : "";
            editDraft.editingMessageId = editingMessage.getId();
            editDraft.text = editingMessage.messageOwner.message != null ? editingMessage.messageOwner.message : "";
            editDraft.entitiesBase64 = MirrlyVaultStorage.encodeEntities(editingMessage.messageOwner.entities);
            editDraft.noForwards = editingMessage.messageOwner.noforwards;
            editDraft.rows.addAll(MirrlyBotPostModels.fromReplyMarkup(editingMessage.messageOwner.reply_markup));
            editDraft.mediaType = inferEditingMediaType(editingMessage);
            this.draft = editDraft;
        } else {
            BotChannelPostDraft saved = MirrlyBotPostStore.getForContext(botAccountId, initialStandaloneId)
                    .getDraft(this.channelId);
            if (saved != null) {
                this.draft = saved;
                this.draft.botAccountId = botAccountId;
                if (initialStandaloneId > 0L) {
                    this.draft.standaloneBotId = initialStandaloneId;
                } else if (this.draft.standaloneBotId > 0L
                        && !MirrlyStandaloneBotStore.getInstance().hasBot(this.draft.standaloneBotId)) {
                    this.draft.standaloneBotId = MirrlyStandaloneBotStore.getInstance().getSelectedBotIdForChannel(this.channelId);
                }
            } else {
                this.draft = new BotChannelPostDraft();
                this.draft.botAccountId = botAccountId;
                this.draft.standaloneBotId = initialStandaloneId;
                this.draft.channelId = this.channelId;
            }
            if (!TextUtils.isEmpty(channelTitle)) {
                this.draft.channelTitle = channelTitle;
            }
            if (!TextUtils.isEmpty(channelUsername)) {
                this.draft.channelUsername = channelUsername;
            }
        }
    }

    public void setAvailableBotAccounts(@Nullable ArrayList<Integer> accounts) {
        availableBotAccounts.clear();
        if (accounts != null) {
            for (int i = 0; i < accounts.size(); i++) {
                int acc = accounts.get(i);
                if (!availableBotAccounts.contains(acc)) {
                    availableBotAccounts.add(acc);
                }
            }
        }
        if (!availableBotAccounts.contains(draft.botAccountId)) {
            availableBotAccounts.add(0, draft.botAccountId);
        }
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
    protected RecyclerListView getListViewForSimpleGlass() {
        return listView;
    }

    @Override
    public boolean onFragmentCreate() {
        super.onFragmentCreate();
        if (!observerRegistered) {
            observerRegistered = true;
            NotificationCenter.getGlobalInstance().addObserver(storeObserver, NotificationCenter.mirrlyBotPostStoreDidUpdate);
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                NotificationCenter.getInstance(a).addObserver(storeObserver, NotificationCenter.mirrlyBotPostStoreDidUpdate);
            }
        }
        return true;
    }

    @Override
    public View createView(Context context) {
        final Theme.ResourcesProvider rp = getResourceProvider();

        simpleActionBar.setBackButtonImage(R.drawable.ic_ab_back);
        simpleActionBar.setOccupyStatusBar(true);
        simpleActionBar.setTitle(LocaleController.getString(
                isEditMode ? R.string.MirrlyBotPostEditorEditTitle : R.string.MirrlyBotPostEditorTitle));
        simpleActionBar.setSubtitle(buildBotSubtitle());
        simpleActionBar.setTitlesAlpha(1f);
        bindBotSwitcherListeners();
        simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                } else if (id == ID_QUEUE) {
                    MirrlyBotScheduleQueueSheet.show(
                            MirrlyBotPostEditorActivity.this, draft.botAccountId, channelId, null);
                } else if (id == ID_TEMPLATES && templatesMenuItem != null) {
                    showTemplatesMenu(templatesMenuItem);
                } else if (id == ID_BOT_SETTINGS) {
                    openBotTokenSettingsSheet();
                }
            }
        });

        SimpleActionBarMenu menu = simpleActionBar.createMenu();
        if (!isEditMode) {
            queueMenuItem = menu.addItem(ID_QUEUE, R.drawable.input_schedule);
            queueBadgeView = new AnimatedTextView(context, false, true, true);
            queueBadgeView.setTextSize(dp(10.5f));
            queueBadgeView.setTypeface(AndroidUtilities.bold());
            queueBadgeView.setTextColor(Theme.getColor(Theme.key_featuredStickers_buttonText, rp));
            queueBadgeView.setGravity(Gravity.CENTER);
            queueBadgeView.setPadding(dp(4), 0, dp(4), 0);
            queueBadgeView.setBackground(Theme.createRoundRectDrawable(
                    dp(8), Theme.getColor(Theme.key_featuredStickers_addButton, rp)));
            queueMenuItem.addView(queueBadgeView, LayoutHelper.createFrame(
                    LayoutHelper.WRAP_CONTENT, 16, Gravity.TOP | Gravity.RIGHT, 0, 5, 4, 0));
        }
        templatesMenuItem = menu.addItem(ID_TEMPLATES, R.drawable.msg_list);
        if (draft.isStandaloneBot()) {
            menu.addItem(ID_BOT_SETTINGS, R.drawable.msg_settings);
        }

        buildComposerSections(context, rp);

        rootLayout = new FrameLayout(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                super.onMeasure(
                        MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(heightMeasureSpec), MeasureSpec.EXACTLY)
                );
            }
        };
        ThemeBind.backgroundColor(rootLayout, Theme.key_windowBackgroundGray, rp);

        listView = new UniversalRecyclerView(
                this,
                this::fillItems,
                this::onListItemClick,
                null
        ) {
            @Override
            protected void onAttachedToWindow() {
                super.onAttachedToWindow();
                if (!enterAnimated && SharedConfig.animationsEnabled() && enterAnimator != null) {
                    enterAnimated = true;
                    enterAnimator.showItemsAnimated(0);
                }
            }
        };
        listView.doNotDetachViews(true);
        listView.setCaptureSectionsDecoratorAllowed(true);
        listView.adapter.setApplyBackground(false);
        listView.setSections();
        listView.setSectionsDrawBackground(true);
        listView.setClipToPadding(false);
        if (listView.getItemAnimator() instanceof DefaultItemAnimator) {
            DefaultItemAnimator anim = (DefaultItemAnimator) listView.getItemAnimator();
            anim.setDurations(280);
            anim.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            anim.setDelayAnimations(false);
            anim.setSupportsChangeAnimations(false);
        }
        enterAnimator = new RecyclerItemsEnterAnimator(listView, true);
        rootLayout.addView(listView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        // Compact floating 44dp shimmer CTA
        bottomBar = new LinearLayout(context);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setPadding(dp(10), dp(8), dp(10), dp(8));
        bottomBar.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(18, rp));

        previewBtn = MirrlyUiKit.createFlickerButton(context, rp, true);
        previewBtn.setText(LocaleController.getString(R.string.MirrlyBotPostPreviewAction), false);
        ScaleStateListAnimator.apply(previewBtn, 0.02f, 1.3f);
        previewBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            onPreviewClicked();
        });
        bottomBar.addView(previewBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44));

        FrameLayout.LayoutParams bottomLp = LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                Gravity.BOTTOM, 12, 0, 12, 10);
        rootLayout.addView(bottomBar, bottomLp);

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            if (bottomBar != null && bottomBar.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) bottomBar.getLayoutParams();
                lp.bottomMargin = dp(10) + sys.bottom;
                bottomBar.setLayoutParams(lp);
            }
            if (listView != null) {
                listView.setPadding(
                        listView.getPaddingLeft(),
                        listView.getPaddingTop(),
                        listView.getPaddingRight(),
                        Math.max(listView.getPaddingBottom(), sys.bottom)
                );
            }
            return insets;
        });

        refreshBotStatusBar();
        refreshMediaSection();
        refreshButtonsGrid();
        updateCharCounter(false);
        updateQueueBadge();
        listView.adapter.update(false);

        fragmentView = rootLayout;
        return fragmentView;
    }

    private void buildComposerSections(@NonNull Context context, @Nullable Theme.ResourcesProvider rp) {
        int headerColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader, rp);
        int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueButton, rp);
        int textBlack = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, rp);
        int grayText = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, rp);

        // 0. Compact Standalone Bot Token settings strip
        botSection = new LinearLayout(context);
        botSection.setOrientation(LinearLayout.HORIZONTAL);
        botSection.setGravity(Gravity.CENTER_VERTICAL);
        botSection.setPadding(dp(16), dp(8), dp(14), dp(8));
        botSection.setBackground(Theme.getSelectorDrawable(false));
        botSection.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            openBotTokenSettingsSheet();
        });

        botSectionIcon = new ImageView(context);
        botSectionIcon.setImageResource(R.drawable.msg_folders_bots);
        botSectionIcon.setScaleType(ImageView.ScaleType.CENTER);

        LinearLayout botTextCol = new LinearLayout(context);
        botTextCol.setOrientation(LinearLayout.VERTICAL);

        botSectionTitleView = new TextView(context);
        botSectionTitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        botSectionTitleView.setTypeface(AndroidUtilities.bold());
        botSectionTitleView.setTextColor(textBlack);
        botSectionTitleView.setSingleLine(true);
        botSectionTitleView.setEllipsize(TextUtils.TruncateAt.END);
        botSectionTitleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

        botSectionSubView = new TextView(context);
        botSectionSubView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        botSectionSubView.setTextColor(grayText);
        botSectionSubView.setSingleLine(true);
        botSectionSubView.setEllipsize(TextUtils.TruncateAt.END);
        botSectionSubView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

        botTextCol.addView(botSectionTitleView, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        botTextCol.addView(botSectionSubView, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 1, 0, 0));

        botSectionActionBtn = new TextView(context);
        botSectionActionBtn.setText(LocaleController.getString(R.string.MirrlyBotPostConnectBtn));
        botSectionActionBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f);
        botSectionActionBtn.setTypeface(AndroidUtilities.bold());
        botSectionActionBtn.setTextColor(accent);
        botSectionActionBtn.setGravity(Gravity.CENTER);
        botSectionActionBtn.setPadding(dp(10), dp(4), dp(10), dp(4));
        botSectionActionBtn.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(8, rp, true));
        ScaleStateListAnimator.apply(botSectionActionBtn, 0.03f, 1.25f);
        botSectionActionBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            openBotTokenSettingsSheet();
        });

        if (LocaleController.isRTL) {
            botSection.addView(botSectionActionBtn, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, 28, 0, 0, 8, 0));
            botSection.addView(botTextCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
            botSection.addView(botSectionIcon, LayoutHelper.createLinear(22, 22, 10, 0, 0, 0));
        } else {
            botSection.addView(botSectionIcon, LayoutHelper.createLinear(22, 22, 0, 0, 10, 0));
            botSection.addView(botTextCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
            botSection.addView(botSectionActionBtn, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, 28, 8, 0, 0, 0));
        }

        // 1. Text / Caption section
        textSection = new LinearLayout(context);
        textSection.setOrientation(LinearLayout.VERTICAL);

        LinearLayout textHeaderRow = new LinearLayout(context);
        textHeaderRow.setOrientation(LinearLayout.HORIZONTAL);
        textHeaderRow.setGravity(Gravity.CENTER_VERTICAL);
        textHeaderRow.setPadding(dp(16), dp(10), dp(16), dp(2));

        TextView textHeader = new TextView(context);
        textHeader.setText(LocaleController.getString(R.string.MirrlyBotPostTextHeader));
        textHeader.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        textHeader.setTypeface(AndroidUtilities.bold());
        textHeader.setTextColor(headerColor);
        textHeader.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

        LinearLayout aiFixChip = new LinearLayout(context);
        aiFixChip.setOrientation(LinearLayout.HORIZONTAL);
        aiFixChip.setGravity(Gravity.CENTER_VERTICAL);
        aiFixChip.setPadding(dp(8), dp(2), dp(8), dp(2));
        aiFixChip.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(7, rp, true));
        ScaleStateListAnimator.apply(aiFixChip, 0.03f, 1.25f);

        ImageView aiIcon = new ImageView(context);
        aiIcon.setImageResource(R.drawable.menu_proofread);
        aiIcon.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));

        TextView aiLabel = new TextView(context);
        aiLabel.setText(LocaleController.getString(R.string.MirrlyBotPostAiFix));
        aiLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        aiLabel.setTypeface(AndroidUtilities.bold());
        aiLabel.setTextColor(accent);
        aiLabel.setSingleLine(true);

        if (LocaleController.isRTL) {
            aiFixChip.addView(aiLabel, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 4, 0));
            aiFixChip.addView(aiIcon, LayoutHelper.createLinear(13, 13));
        } else {
            aiFixChip.addView(aiIcon, LayoutHelper.createLinear(13, 13, 0, 0, 4, 0));
            aiFixChip.addView(aiLabel, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        }
        aiFixChip.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            openAiProofreadDialog(v);
        });

        charCounterView = new AnimatedTextView(context, false, true, true);
        charCounterView.setTextSize(dp(12));
        charCounterView.setTypeface(AndroidUtilities.bold());
        charCounterView.setGravity(LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT);
        charCounterView.setAnimationProperties(0.28f, 0, 180, CubicBezierInterpolator.EASE_OUT_QUINT);

        if (LocaleController.isRTL) {
            textHeaderRow.addView(charCounterView, LayoutHelper.createLinear(86, 18));
            textHeaderRow.addView(aiFixChip, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, 24, 6, 0, 6, 0));
            textHeaderRow.addView(textHeader, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        } else {
            textHeaderRow.addView(textHeader, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
            textHeaderRow.addView(aiFixChip, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, 24, 6, 0, 6, 0));
            textHeaderRow.addView(charCounterView, LayoutHelper.createLinear(86, 18));
        }
        textSection.addView(textHeaderRow, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        captionEdit = new EditTextCaption(context, rp);
        captionEdit.setAllowTextEntitiesIntersection(true);
        captionEdit.setHint(LocaleController.getString(R.string.MirrlyBotPostTextHint));
        captionEdit.setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteHintText, rp));
        captionEdit.setTextColor(textBlack);
        captionEdit.setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated, rp));
        captionEdit.setCursorSize(dp(19));
        captionEdit.setCursorWidth(1.5f);
        captionEdit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        captionEdit.setBackground(null);
        captionEdit.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.TOP);
        captionEdit.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        captionEdit.setMinLines(2);
        captionEdit.setMaxLines(9);
        captionEdit.setPadding(dp(16), dp(4), dp(16), dp(6));
        restoreTextAndEntitiesIntoCaptionEdit();
        captionEdit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updateCharCounter(true);
            }
        });
        textSection.addView(captionEdit, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        HorizontalScrollView fmtScroll = new HorizontalScrollView(context);
        fmtScroll.setHorizontalScrollBarEnabled(false);
        fmtScroll.setClipToPadding(false);
        fmtScroll.setPadding(dp(14), dp(2), dp(14), dp(6));
        MirrlyUiKit.attachDisallowInterceptTouch(fmtScroll);

        LinearLayout fmtRow = new LinearLayout(context);
        fmtRow.setOrientation(LinearLayout.HORIZONTAL);
        fmtScroll.addView(fmtRow, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT,
                HorizontalScrollView.LayoutParams.WRAP_CONTENT
        ));

        addFormatChip(context, fmtRow, "B", Typeface.BOLD, rp, () -> captionEdit.makeSelectedBold());
        addFormatChip(context, fmtRow, "I", Typeface.ITALIC, rp, () -> captionEdit.makeSelectedItalic());
        addFormatChip(context, fmtRow, "U", Typeface.NORMAL, rp, () -> captionEdit.makeSelectedUnderline());
        addFormatChip(context, fmtRow, "S", Typeface.NORMAL, rp, () -> captionEdit.makeSelectedStrike());
        addFormatChip(context, fmtRow, "||", Typeface.BOLD, rp, () -> captionEdit.makeSelectedSpoiler());
        addFormatChip(context, fmtRow, "</>", Typeface.BOLD, rp, () -> captionEdit.makeSelectedMono());
        addFormatChip(context, fmtRow, "\"\"", Typeface.BOLD, rp, () -> captionEdit.makeSelectedQuote());
        addFormatChip(context, fmtRow, LocaleController.getString(R.string.CreateLink), Typeface.BOLD, rp, () -> captionEdit.makeSelectedUrl());
        addFormatChip(context, fmtRow, LocaleController.getString(R.string.MirrlyBotPostFmtReset), Typeface.NORMAL, rp, () -> captionEdit.makeSelectedRegular());

        textSection.addView(fmtScroll, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        premiumFormattingEnabled = MessagesController.getGlobalMainSettings()
                .getBoolean("mirrly_bot_premium_fmt", false) || hasPremiumEntitiesInDraft();

        View fmtHairline = new View(context);
        fmtHairline.setBackgroundColor(Theme.getColor(Theme.key_divider, rp));
        textSection.addView(fmtHairline, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, 1, 16, 2, 16, 0));

        LinearLayout premiumSwitchRow = new LinearLayout(context);
        premiumSwitchRow.setOrientation(LinearLayout.HORIZONTAL);
        premiumSwitchRow.setGravity(Gravity.CENTER_VERTICAL);
        premiumSwitchRow.setBackground(Theme.getSelectorDrawable(false));
        premiumSwitchRow.setPadding(dp(16), dp(6), dp(16), dp(6));

        LinearLayout premiumLabelCluster = new LinearLayout(context);
        premiumLabelCluster.setOrientation(LinearLayout.HORIZONTAL);
        premiumLabelCluster.setGravity(Gravity.CENTER_VERTICAL | (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT));

        TextView premiumToggleTitle = new TextView(context);
        premiumToggleTitle.setText(LocaleController.getString(R.string.MirrlyBotPostPremiumToggle));
        premiumToggleTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f);
        premiumToggleTitle.setTypeface(AndroidUtilities.bold());
        premiumToggleTitle.setTextColor(textBlack);
        premiumToggleTitle.setSingleLine(true);

        FrameLayout premiumInfoHit = new FrameLayout(context);
        premiumInfoHit.setPadding(dp(5), dp(5), dp(5), dp(5));
        ScaleStateListAnimator.apply(premiumInfoHit, 0.05f, 1.3f);
        ImageView premiumInfoIcon = new ImageView(context);
        premiumInfoIcon.setImageResource(R.drawable.msg_info);
        premiumInfoIcon.setColorFilter(new PorterDuffColorFilter(grayText, PorterDuff.Mode.SRC_IN));
        premiumInfoHit.addView(premiumInfoIcon, LayoutHelper.createFrame(14, 14, Gravity.CENTER));
        premiumInfoHit.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            BulletinFactory.of(MirrlyBotPostEditorActivity.this)
                    .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyBotPostPremiumBotNote))
                    .show();
        });

        if (LocaleController.isRTL) {
            premiumLabelCluster.addView(premiumInfoHit, LayoutHelper.createLinear(26, 26, 0, 0, 4, 0));
            premiumLabelCluster.addView(premiumToggleTitle, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        } else {
            premiumLabelCluster.addView(premiumToggleTitle, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 2, 0));
            premiumLabelCluster.addView(premiumInfoHit, LayoutHelper.createLinear(26, 26));
        }

        premiumFmtSwitch = new Switch(context, rp);
        premiumFmtSwitch.setChecked(premiumFormattingEnabled, false);

        if (LocaleController.isRTL) {
            premiumSwitchRow.addView(premiumFmtSwitch, LayoutHelper.createLinear(37, 20, 0, 0, 12, 0));
            premiumSwitchRow.addView(premiumLabelCluster, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        } else {
            premiumSwitchRow.addView(premiumLabelCluster, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
            premiumSwitchRow.addView(premiumFmtSwitch, LayoutHelper.createLinear(37, 20, 12, 0, 0, 0));
        }
        premiumSwitchRow.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            setPremiumFormattingEnabled(!premiumFormattingEnabled, true);
        });
        textSection.addView(premiumSwitchRow, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        premiumFmtContainer = new HorizontalScrollView(context);
        premiumFmtContainer.setHorizontalScrollBarEnabled(false);
        premiumFmtContainer.setClipToPadding(false);
        premiumFmtContainer.setPadding(dp(14), dp(2), dp(14), dp(10));
        premiumFmtContainer.setVisibility(premiumFormattingEnabled ? View.VISIBLE : View.GONE);
        MirrlyUiKit.attachDisallowInterceptTouch(premiumFmtContainer);

        LinearLayout premiumFmtRow = new LinearLayout(context);
        premiumFmtRow.setOrientation(LinearLayout.HORIZONTAL);
        premiumFmtContainer.addView(premiumFmtRow, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT,
                HorizontalScrollView.LayoutParams.WRAP_CONTENT
        ));

        final View[] customEmojiChipHolder = new View[1];
        customEmojiChipHolder[0] = addFormatChip(
                context,
                premiumFmtRow,
                LocaleController.getString(R.string.MirrlyBotPostFmtCustomEmoji),
                Typeface.BOLD,
                R.drawable.msg_emoji_smiles,
                rp,
                () -> {
                    if (customEmojiChipHolder[0] != null) {
                        openCustomEmojiPicker(customEmojiChipHolder[0]);
                    }
                }
        );
        addFormatChip(context, premiumFmtRow, LocaleController.getString(R.string.MirrlyBotPostFmtCollapseQuote),
                Typeface.BOLD, 0, rp, () -> captionEdit.makeSelectedQuote(true));
        addFormatChip(context, premiumFmtRow, LocaleController.getString(R.string.MirrlyBotPostFmtDate),
                Typeface.BOLD, 0, rp, this::applySelectedDate);
        addFormatChip(context, premiumFmtRow, LocaleController.getString(R.string.MirrlyBotPostFmtCodeBlock),
                Typeface.BOLD, 0, rp, this::applySelectedCodeBlock);

        textSection.addView(premiumFmtContainer, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // 2. Single Media section (compact badge toggle replaces wall of prose)
        mediaSection = new LinearLayout(context);
        mediaSection.setOrientation(LinearLayout.VERTICAL);

        LinearLayout mediaHeaderRow = new LinearLayout(context);
        mediaHeaderRow.setOrientation(LinearLayout.HORIZONTAL);
        mediaHeaderRow.setGravity(Gravity.CENTER_VERTICAL);
        mediaHeaderRow.setPadding(dp(16), dp(10), dp(14), dp(2));

        TextView mediaHeader = new TextView(context);
        mediaHeader.setText(LocaleController.getString(R.string.MirrlyBotPostMediaHeader));
        mediaHeader.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        mediaHeader.setTypeface(AndroidUtilities.bold());
        mediaHeader.setTextColor(headerColor);
        mediaHeader.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        mediaHeaderRow.addView(mediaHeader, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        LinearLayout limitChip = new LinearLayout(context);
        limitChip.setOrientation(LinearLayout.HORIZONTAL);
        limitChip.setGravity(Gravity.CENTER_VERTICAL);
        limitChip.setPadding(dp(8), dp(2), dp(8), dp(2));
        limitChip.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(7, rp, true));
        ScaleStateListAnimator.apply(limitChip, 0.03f, 1.2f);

        ImageView limitInfoIcon = new ImageView(context);
        limitInfoIcon.setImageResource(R.drawable.msg_info);
        limitInfoIcon.setColorFilter(new PorterDuffColorFilter(grayText, PorterDuff.Mode.SRC_IN));
        limitChip.addView(limitInfoIcon, LayoutHelper.createLinear(13, 13, 0, 0, 4, 0));

        TextView limitChipText = new TextView(context);
        limitChipText.setText(LocaleController.getString(R.string.MirrlyBotPostMediaLimitBadge));
        limitChipText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        limitChipText.setTypeface(AndroidUtilities.bold());
        limitChipText.setTextColor(grayText);
        limitChip.addView(limitChipText, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        limitChip.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            showMediaLimitHint = !showMediaLimitHint;
            listView.adapter.update(true);
        });
        mediaHeaderRow.addView(limitChip, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        mediaSection.addView(mediaHeaderRow, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        LinearLayout attachRow = new LinearLayout(context);
        attachRow.setOrientation(LinearLayout.HORIZONTAL);
        attachRow.setGravity(Gravity.CENTER_VERTICAL);
        attachRow.setPadding(dp(16), dp(8), dp(16), dp(10));
        attachRow.setBackground(Theme.getSelectorDrawable(false));
        ImageView attachIcon = new ImageView(context);
        attachIcon.setImageResource(R.drawable.msg_input_attach2);
        attachIcon.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));
        attachRow.addView(attachIcon, LayoutHelper.createLinear(20, 20, 0, 0, 10, 0));
        TextView attachLabel = new TextView(context);
        attachLabel.setText(LocaleController.getString(R.string.MirrlyBotPostMediaAttach));
        attachLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        attachLabel.setTextColor(accent);
        attachRow.addView(attachLabel, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        attachRow.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            openSingleMediaPicker();
        });
        mediaAttachRow = attachRow;
        mediaSection.addView(mediaAttachRow, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        mediaAttachedRow = new LinearLayout(context);
        mediaAttachedRow.setOrientation(LinearLayout.HORIZONTAL);
        mediaAttachedRow.setGravity(Gravity.CENTER_VERTICAL);
        mediaAttachedRow.setPadding(dp(16), dp(6), dp(10), dp(10));

        mediaThumbView = new ImageView(context);
        mediaThumbView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mediaThumbView.setBackground(Theme.createRoundRectDrawable(
                dp(9), MirrlyUiKit.resolveTranslucentSurfaceColor(rp)));
        mediaThumbView.setClipToOutline(true);
        mediaAttachedRow.addView(mediaThumbView, LayoutHelper.createLinear(36, 36, 0, 0, 10, 0));

        LinearLayout mediaMetaCol = new LinearLayout(context);
        mediaMetaCol.setOrientation(LinearLayout.VERTICAL);
        mediaNameView = new TextView(context);
        mediaNameView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        mediaNameView.setTypeface(AndroidUtilities.bold());
        mediaNameView.setTextColor(textBlack);
        mediaNameView.setSingleLine(true);
        mediaNameView.setEllipsize(TextUtils.TruncateAt.END);
        mediaMetaView = new TextView(context);
        mediaMetaView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        mediaMetaView.setTextColor(grayText);
        mediaMetaView.setSingleLine(true);
        mediaMetaCol.addView(mediaNameView, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        mediaMetaCol.addView(mediaMetaView, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 1, 0, 0));
        mediaAttachedRow.addView(mediaMetaCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        mediaReplaceBtn = new ImageView(context);
        mediaReplaceBtn.setScaleType(ImageView.ScaleType.CENTER);
        mediaReplaceBtn.setImageResource(R.drawable.msg_edit);
        mediaReplaceBtn.setColorFilter(new PorterDuffColorFilter(
                Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon, rp), PorterDuff.Mode.SRC_IN));
        mediaReplaceBtn.setBackground(Theme.createSelectorDrawable(
                Theme.getColor(Theme.key_listSelector, rp), 1));
        ScaleStateListAnimator.apply(mediaReplaceBtn, 0.04f, 1.2f);
        mediaReplaceBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            openSingleMediaPicker();
        });
        mediaAttachedRow.addView(mediaReplaceBtn, LayoutHelper.createLinear(34, 34));

        mediaRemoveBtn = new ImageView(context);
        mediaRemoveBtn.setScaleType(ImageView.ScaleType.CENTER);
        mediaRemoveBtn.setImageResource(R.drawable.msg_delete);
        mediaRemoveBtn.setColorFilter(new PorterDuffColorFilter(
                Theme.getColor(Theme.key_text_RedRegular, rp), PorterDuff.Mode.SRC_IN));
        mediaRemoveBtn.setBackground(Theme.createSelectorDrawable(
                Theme.getColor(Theme.key_listSelector, rp), 1));
        ScaleStateListAnimator.apply(mediaRemoveBtn, 0.04f, 1.2f);
        mediaRemoveBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            clearSelectedMedia();
        });
        mediaAttachedRow.addView(mediaRemoveBtn, LayoutHelper.createLinear(34, 34));
        mediaSection.addView(mediaAttachedRow, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // 3. Inline buttons + built-in 1-tap Telegram presets section
        buttonsSection = new LinearLayout(context);
        buttonsSection.setOrientation(LinearLayout.VERTICAL);

        LinearLayout buttonsHeaderRow = new LinearLayout(context);
        buttonsHeaderRow.setOrientation(LinearLayout.HORIZONTAL);
        buttonsHeaderRow.setGravity(Gravity.CENTER_VERTICAL);
        buttonsHeaderRow.setPadding(dp(16), dp(10), dp(16), dp(4));

        TextView buttonsHeader = new TextView(context);
        buttonsHeader.setText(LocaleController.getString(R.string.MirrlyBotPostButtonsHeader));
        buttonsHeader.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        buttonsHeader.setTypeface(AndroidUtilities.bold());
        buttonsHeader.setTextColor(headerColor);
        buttonsHeader.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

        buttonsCountView = new AnimatedTextView(context, true, true, true);
        buttonsCountView.setTextSize(dp(12));
        buttonsCountView.setTypeface(AndroidUtilities.bold());
        buttonsCountView.setTextColor(grayText);
        buttonsCountView.setGravity(LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT);
        buttonsCountView.setAnimationProperties(0.28f, 0, 180, CubicBezierInterpolator.EASE_OUT_QUINT);

        buttonsHeaderRow.addView(buttonsHeader, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        buttonsHeaderRow.addView(buttonsCountView, LayoutHelper.createLinear(112, 18));
        buttonsSection.addView(buttonsHeaderRow, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        emptyButtonsHint = new TextView(context);
        emptyButtonsHint.setText(LocaleController.getString(R.string.MirrlyBotPostEmptyInlineHint));
        emptyButtonsHint.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        emptyButtonsHint.setTextColor(grayText);
        emptyButtonsHint.setPadding(dp(16), dp(2), dp(16), dp(4));
        emptyButtonsHint.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        buttonsSection.addView(emptyButtonsHint, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        buttonsRowsContainer = new LinearLayout(context);
        buttonsRowsContainer.setOrientation(LinearLayout.VERTICAL);
        buttonsRowsContainer.setPadding(dp(12), dp(2), dp(12), dp(2));
        buttonsSection.addView(buttonsRowsContainer, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addRowAction = new LinearLayout(context);
        addRowAction.setOrientation(LinearLayout.HORIZONTAL);
        addRowAction.setGravity(Gravity.CENTER_VERTICAL);
        addRowAction.setPadding(dp(16), dp(8), dp(16), dp(8));
        addRowAction.setBackground(Theme.getSelectorDrawable(false));
        ImageView addRowIcon = new ImageView(context);
        addRowIcon.setImageResource(R.drawable.msg_add);
        addRowIcon.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));
        addRowAction.addView(addRowIcon, LayoutHelper.createLinear(20, 20, 0, 0, 10, 0));
        TextView addRowLabel = new TextView(context);
        addRowLabel.setText(LocaleController.getString(R.string.MirrlyBotPostAddRow));
        addRowLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        addRowLabel.setTextColor(accent);
        addRowAction.addView(addRowLabel, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        addRowAction.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            addButtonToNewRow();
        });
        buttonsSection.addView(addRowAction, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        View divider = new View(context);
        divider.setBackgroundColor(MirrlyUiKit.resolveSurfaceHairlineColor(rp));
        buttonsSection.addView(divider, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, 1, 14, 0, 14, 0));

        TextView presetsTitle = new TextView(context);
        presetsTitle.setText(LocaleController.getString(R.string.MirrlyBotPostPresetsRowTitle));
        presetsTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        presetsTitle.setTypeface(AndroidUtilities.bold());
        presetsTitle.setTextColor(grayText);
        presetsTitle.setPadding(dp(16), dp(6), dp(16), dp(4));
        presetsTitle.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        buttonsSection.addView(presetsTitle, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        HorizontalScrollView presetsScroll = new HorizontalScrollView(context);
        presetsScroll.setHorizontalScrollBarEnabled(false);
        presetsScroll.setClipToPadding(false);
        presetsScroll.setPadding(dp(12), 0, dp(12), dp(10));
        MirrlyUiKit.attachDisallowInterceptTouch(presetsScroll);

        presetsRow = new LinearLayout(context);
        presetsRow.setOrientation(LinearLayout.HORIZONTAL);
        presetsRow.setGravity(Gravity.CENTER_VERTICAL);
        presetsScroll.addView(presetsRow, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT,
                HorizontalScrollView.LayoutParams.WRAP_CONTENT
        ));
        buttonsSection.addView(presetsScroll, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        if (draft.isStandaloneBot() && botSection != null) {
            UItem botItem = UItem.asCustom(ITEM_BOT_SECTION, botSection);
            botItem.intValue = LayoutHelper.WRAP_CONTENT;
            items.add(botItem);
            items.add(UItem.asShadow(null));
        }

        if (textSection != null) {
            UItem textItem = UItem.asCustom(ITEM_TEXT_SECTION, textSection);
            textItem.intValue = LayoutHelper.WRAP_CONTENT;
            items.add(textItem);
        }

        if (!isEditMode || hasEffectiveMedia()) {
            items.add(UItem.asShadow(null));
            UItem mediaItem = UItem.asCustom(ITEM_MEDIA_SECTION, mediaSection);
            mediaItem.intValue = LayoutHelper.WRAP_CONTENT;
            items.add(mediaItem);
            items.add(UItem.asShadow(showMediaLimitHint
                    ? LocaleController.getString(R.string.MirrlyBotPostMediaSingleLimitInfo)
                    : null));
        } else {
            items.add(UItem.asShadow(null));
        }

        if (buttonsSection != null) {
            UItem buttonsItem = UItem.asCustom(ITEM_BUTTONS_SECTION, buttonsSection);
            buttonsItem.intValue = LayoutHelper.WRAP_CONTENT;
            items.add(buttonsItem);
        }

        boolean showNoPreview = !hasEffectiveMedia();
        if (!isEditMode || showNoPreview) {
            items.add(UItem.asShadow(null));
            items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyBotPostOptionsHeader)));
            if (!isEditMode) {
                items.add(UItem.asCheck(ITEM_OPT_SILENT, LocaleController.getString(R.string.MirrlyBotPostOptionSilent))
                        .setChecked(draft.silent));
            }
            if (showNoPreview) {
                items.add(UItem.asCheck(ITEM_OPT_NO_PREVIEW, LocaleController.getString(R.string.MirrlyBotPostOptionNoPreview))
                        .setChecked(draft.noWebpage));
            }
            if (!isEditMode) {
                items.add(UItem.asCheck(ITEM_OPT_NO_FORWARDS, LocaleController.getString(R.string.MirrlyBotPostOptionNoForwards))
                        .setChecked(draft.noForwards));
            }
        }

        items.add(UItem.asShadow(null));
        items.add(UItem.asSpace(ITEM_BOTTOM_SPACE, dp(66)));
    }

    private void onListItemClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        if (item.id == ITEM_OPT_SILENT) {
            draft.silent = !draft.silent;
            AndroidUtilities.vibrateCursor(view);
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(draft.silent);
            }
        } else if (item.id == ITEM_OPT_NO_PREVIEW) {
            draft.noWebpage = !draft.noWebpage;
            AndroidUtilities.vibrateCursor(view);
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(draft.noWebpage);
            }
        } else if (item.id == ITEM_OPT_NO_FORWARDS) {
            draft.noForwards = !draft.noForwards;
            AndroidUtilities.vibrateCursor(view);
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(draft.noForwards);
            }
        }
    }

    private View addFormatChip(
            @NonNull Context context,
            @NonNull LinearLayout row,
            @NonNull String label,
            int typefaceStyle,
            @Nullable Theme.ResourcesProvider rp,
            @NonNull Runnable action
    ) {
        return addFormatChip(context, row, label, typefaceStyle, 0, rp, action);
    }

    private View addFormatChip(
            @NonNull Context context,
            @NonNull LinearLayout row,
            @NonNull String label,
            int typefaceStyle,
            int iconResId,
            @Nullable Theme.ResourcesProvider rp,
            @NonNull Runnable action
    ) {
        int fg = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, rp);
        if (iconResId == 0) {
            TextView chip = new TextView(context);
            chip.setText(label);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
            chip.setTypeface(typefaceStyle == Typeface.BOLD ? AndroidUtilities.bold()
                    : Typeface.create(Typeface.DEFAULT, typefaceStyle));
            chip.setTextColor(fg);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(10), 0, dp(10), 0);
            chip.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(8, rp, true));
            ScaleStateListAnimator.apply(chip, 0.03f, 1.2f);
            chip.setOnClickListener(v -> {
                AndroidUtilities.vibrateCursor(v);
                action.run();
            });
            row.addView(chip, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, 28, 0, 0, 6, 0));
            return chip;
        }

        LinearLayout chip = new LinearLayout(context);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(9), 0, dp(10), 0);
        chip.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(8, rp, true));
        ScaleStateListAnimator.apply(chip, 0.03f, 1.2f);

        ImageView icon = new ImageView(context);
        icon.setImageResource(iconResId);
        icon.setColorFilter(new PorterDuffColorFilter(
                Theme.getColor(Theme.key_windowBackgroundWhiteBlueButton, rp), PorterDuff.Mode.SRC_IN));

        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        tv.setTypeface(typefaceStyle == Typeface.BOLD ? AndroidUtilities.bold()
                : Typeface.create(Typeface.DEFAULT, typefaceStyle));
        tv.setTextColor(fg);
        tv.setSingleLine(true);

        if (LocaleController.isRTL) {
            chip.addView(tv, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 5, 0));
            chip.addView(icon, LayoutHelper.createLinear(14, 14));
        } else {
            chip.addView(icon, LayoutHelper.createLinear(14, 14, 0, 0, 5, 0));
            chip.addView(tv, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        }
        chip.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            action.run();
        });
        row.addView(chip, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, 28, 0, 0, 6, 0));
        return chip;
    }

    private int findActivePersonalAccount() {
        int current = UserConfig.selectedAccount;
        if (current >= 0 && current < UserConfig.MAX_ACCOUNT_COUNT
                && UserConfig.getInstance(current).isClientActivated()
                && !MirrlyBotSessionHelper.isBotSession(current)) {
            return current;
        }
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            UserConfig uc = UserConfig.getInstance(a);
            if (uc.isClientActivated() && !MirrlyBotSessionHelper.isBotSession(a)) {
                return a;
            }
        }
        return -1;
    }

    private boolean hasPremiumEntitiesInDraft() {
        ArrayList<TLRPC.MessageEntity> entities = MirrlyVaultStorage.decodeEntities(draft != null ? draft.entitiesBase64 : null);
        if (entities == null || entities.isEmpty()) {
            return false;
        }
        for (int i = 0; i < entities.size(); i++) {
            TLRPC.MessageEntity entity = entities.get(i);
            if (entity instanceof TLRPC.TL_messageEntityCustomEmoji
                    || entity instanceof TLRPC.TL_messageEntityFormattedDate
                    || entity instanceof TLRPC.TL_messageEntityPre
                    || (entity instanceof TLRPC.TL_messageEntityBlockquote && ((TLRPC.TL_messageEntityBlockquote) entity).collapsed)) {
                return true;
            }
        }
        return false;
    }

    private void setPremiumFormattingEnabled(boolean enabled, boolean animated) {
        premiumFormattingEnabled = enabled;
        MessagesController.getGlobalMainSettings().edit()
                .putBoolean("mirrly_bot_premium_fmt", enabled)
                .apply();
        if (premiumFmtSwitch != null) {
            premiumFmtSwitch.setChecked(enabled, animated && SharedConfig.animationsEnabled());
        }
        if (premiumFmtContainer == null) {
            return;
        }
        premiumFmtContainer.animate().cancel();
        if (!animated || !SharedConfig.animationsEnabled()) {
            premiumFmtContainer.setAlpha(enabled ? 1f : 0f);
            premiumFmtContainer.setTranslationY(0f);
            premiumFmtContainer.setVisibility(enabled ? View.VISIBLE : View.GONE);
            return;
        }
        if (enabled) {
            premiumFmtContainer.setVisibility(View.VISIBLE);
            premiumFmtContainer.setAlpha(0f);
            premiumFmtContainer.setTranslationY(-dp(6));
            premiumFmtContainer.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(220)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                    .withEndAction(null)
                    .start();
        } else {
            if (selectEmojiWindow != null) {
                selectEmojiWindow.dismiss();
                selectEmojiWindow = null;
            }
            premiumFmtContainer.animate()
                    .alpha(0f)
                    .translationY(-dp(4))
                    .setDuration(170)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                    .withEndAction(() -> {
                        if (!premiumFormattingEnabled && premiumFmtContainer != null) {
                            premiumFmtContainer.setVisibility(View.GONE);
                        }
                    })
                    .start();
        }
    }

    private void openAiProofreadDialog(@NonNull View anchor) {
        Editable current = captionEdit != null ? captionEdit.getText() : null;
        if (current == null || TextUtils.getTrimmedLength(current) == 0) {
            if (captionEdit != null) {
                AndroidUtilities.shakeViewSpring(captionEdit, 4f);
                captionEdit.requestFocus();
            }
            BotWebViewVibrationEffect.APP_ERROR.vibrate();
            BulletinFactory.of(this)
                    .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.MirrlyBotPostErrEmpty))
                    .show();
            return;
        }
        int personalAccount = findActivePersonalAccount();
        if (personalAccount < 0) {
            BotWebViewVibrationEffect.APP_ERROR.vibrate();
            BulletinFactory.of(this)
                    .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyBotPostAiNeedsPersonalAccount))
                    .show();
            return;
        }
        Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        int selStart = captionEdit.getSelectionStart();
        int selEnd = captionEdit.getSelectionEnd();
        if (selStart > selEnd) {
            int tmp = selStart;
            selStart = selEnd;
            selEnd = tmp;
        }
        final boolean hasSelection = selStart >= 0 && selEnd > selStart && selEnd <= current.length();
        final int applyStart = hasSelection ? selStart : 0;
        final int applyEnd = hasSelection ? selEnd : current.length();
        final CharSequence targetText = current.subSequence(applyStart, applyEnd);

        AIEditorAlert alert = new AIEditorAlert(personalAccount, activity, getResourceProvider());
        alert.setText(targetText);
        alert.selectInitialTab(AIEditorAlert.TAB_FIX);
        alert.setOnUse(corrected -> {
            if (captionEdit == null || corrected == null) {
                return;
            }
            Editable editable = captionEdit.getText();
            if (editable == null) {
                return;
            }
            int safeStart = Math.max(0, Math.min(applyStart, editable.length()));
            int safeEnd = Math.max(safeStart, Math.min(applyEnd, editable.length()));
            editable.replace(safeStart, safeEnd, corrected);
            captionEdit.setSelection(safeStart, Math.min(editable.length(), safeStart + corrected.length()));
            syncTextAndEntitiesFromEditor();
            updateCharCounter(true);
            BotWebViewVibrationEffect.SELECTION_CHANGE.vibrate();
        });
        alert.show();
    }

    private void openCustomEmojiPicker(@NonNull View anchor) {
        if (selectEmojiWindow != null) {
            selectEmojiWindow.dismiss();
            selectEmojiWindow = null;
            return;
        }
        Activity activity = getParentActivity();
        if (activity == null || captionEdit == null) {
            return;
        }
        int personalAccount = findActivePersonalAccount();
        int emojiAccount = personalAccount >= 0 ? personalAccount : draft.botAccountId;
        Theme.ResourcesProvider rp = getResourceProvider();

        final SelectAnimatedEmojiDialog.SelectAnimatedEmojiDialogWindow[] windowHolder =
                new SelectAnimatedEmojiDialog.SelectAnimatedEmojiDialogWindow[1];
        SelectAnimatedEmojiDialog dialog = new SelectAnimatedEmojiDialog(
                emojiAccount,
                null,
                activity,
                false,
                null,
                SelectAnimatedEmojiDialog.TYPE_AI_STYLE_ICON,
                true,
                rp,
                16,
                Theme.getColor(Theme.key_windowBackgroundWhiteBlueIcon, rp)
        ) {
            @Override
            protected void onEmojiSelected(View emojiView, Long documentId, TLRPC.Document document,
                                           TL_stars.TL_starGiftUnique gift, Integer until) {
                if (documentId == null && document == null) {
                    return;
                }
                insertCustomEmojiAtCursor(documentId, document);
                if (windowHolder[0] != null) {
                    windowHolder[0].dismiss();
                }
            }
        };
        dialog.setSaveState(1);

        SelectAnimatedEmojiDialog.SelectAnimatedEmojiDialogWindow window =
                new SelectAnimatedEmojiDialog.SelectAnimatedEmojiDialogWindow(
                        dialog, LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT) {
                    @Override
                    public void dismiss() {
                        super.dismiss();
                        if (selectEmojiWindow == this) {
                            selectEmojiWindow = null;
                        }
                    }
                };
        windowHolder[0] = window;
        selectEmojiWindow = window;

        int[] loc = new int[2];
        anchor.getLocationInWindow(loc);
        int estHeight = (int) Math.min(dp(330), AndroidUtilities.displaySize.y * 0.55f);
        boolean openAbove = loc[1] + anchor.getHeight() + estHeight > AndroidUtilities.displaySize.y - dp(24);
        int yoff = openAbove ? -(estHeight + anchor.getHeight() + dp(6)) : dp(4);
        window.showAsDropDown(anchor, 0, yoff);
        window.dimBehind();
    }

    private void insertCustomEmojiAtCursor(@Nullable Long documentId, @Nullable TLRPC.Document document) {
        if (captionEdit == null) {
            return;
        }
        TLRPC.Document resolvedDoc = document;
        if (resolvedDoc == null && documentId != null && documentId != 0L) {
            int personalAccount = findActivePersonalAccount();
            int acc = personalAccount >= 0 ? personalAccount : draft.botAccountId;
            resolvedDoc = AnimatedEmojiDrawable.findDocument(acc, documentId);
        }
        String fallback = MessageObject.findAnimatedEmojiEmoticon(resolvedDoc, "\uD83D\uDE00");
        if (TextUtils.isEmpty(fallback)) {
            fallback = "\uD83D\uDE00";
        }
        SpannableStringBuilder emojiText = new SpannableStringBuilder(fallback);
        AnimatedEmojiSpan span = resolvedDoc != null
                ? new AnimatedEmojiSpan(resolvedDoc, captionEdit.getPaint().getFontMetricsInt())
                : new AnimatedEmojiSpan(documentId != null ? documentId : 0L, captionEdit.getPaint().getFontMetricsInt());
        span.cacheType = AnimatedEmojiDrawable.getCacheTypeForEnterView();
        emojiText.setSpan(span, 0, emojiText.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

        Editable editable = captionEdit.getText();
        if (editable == null) {
            captionEdit.setText(emojiText);
            captionEdit.setSelection(emojiText.length());
        } else {
            int start = Math.max(0, captionEdit.getSelectionStart());
            int end = Math.max(start, captionEdit.getSelectionEnd());
            if (start > editable.length()) {
                start = editable.length();
            }
            if (end > editable.length()) {
                end = editable.length();
            }
            editable.replace(start, end, emojiText);
            captionEdit.setSelection(Math.min(editable.length(), start + emojiText.length()));
        }
        syncTextAndEntitiesFromEditor();
        updateCharCounter(true);
        BotWebViewVibrationEffect.SELECTION_CHANGE.vibrate();
    }

    private void applySelectedDate() {
        if (captionEdit == null) {
            return;
        }
        Editable editable = captionEdit.getText();
        if (editable == null || editable.length() == 0) {
            AndroidUtilities.shakeViewSpring(captionEdit, 4f);
            BotWebViewVibrationEffect.APP_ERROR.vibrate();
            captionEdit.requestFocus();
            return;
        }
        int start = Math.max(0, captionEdit.getSelectionStart());
        int end = Math.max(0, captionEdit.getSelectionEnd());
        if (start > end) {
            int tmp = start;
            start = end;
            end = tmp;
        }
        if (start == end) {
            String str = editable.toString();
            int len = str.length();
            int probe = start >= len ? len - 1 : start;
            if (probe >= 0 && Character.isWhitespace(str.charAt(probe)) && start > 0 && !Character.isWhitespace(str.charAt(start - 1))) {
                probe = start - 1;
            }
            if (probe >= 0 && !Character.isWhitespace(str.charAt(probe))) {
                int wStart = probe;
                int wEnd = probe + 1;
                while (wStart > 0 && !Character.isWhitespace(str.charAt(wStart - 1))) {
                    wStart--;
                }
                while (wEnd < len && !Character.isWhitespace(str.charAt(wEnd))) {
                    wEnd++;
                }
                captionEdit.setSelection(wStart, wEnd);
                start = wStart;
                end = wEnd;
            }
        }
        if (start >= end) {
            AndroidUtilities.shakeViewSpring(captionEdit, 4f);
            BotWebViewVibrationEffect.APP_ERROR.vibrate();
            captionEdit.requestFocus();
            return;
        }
        captionEdit.makeSelectedDate();
    }

    private void applySelectedCodeBlock() {
        if (captionEdit == null) {
            return;
        }
        Editable editable = captionEdit.getText();
        if (editable == null || editable.length() == 0) {
            AndroidUtilities.shakeViewSpring(captionEdit, 4f);
            BotWebViewVibrationEffect.APP_ERROR.vibrate();
            captionEdit.requestFocus();
            return;
        }
        int start = Math.max(0, captionEdit.getSelectionStart());
        int end = Math.max(0, captionEdit.getSelectionEnd());
        if (start > end) {
            int tmp = start;
            start = end;
            end = tmp;
        }
        if (start == end) {
            String str = editable.toString();
            int lineStart = str.lastIndexOf('\n', Math.max(0, start - 1)) + 1;
            int nextNl = str.indexOf('\n', start);
            int lineEnd = nextNl >= 0 ? nextNl : str.length();
            if (lineStart < lineEnd) {
                start = lineStart;
                end = lineEnd;
                captionEdit.setSelection(start, end);
            } else {
                AndroidUtilities.shakeViewSpring(captionEdit, 4f);
                BotWebViewVibrationEffect.APP_ERROR.vibrate();
                return;
            }
        }
        CodeHighlighting.Span[] existing = editable.getSpans(start, end, CodeHighlighting.Span.class);
        if (existing != null && existing.length > 0) {
            for (int i = 0; i < existing.length; i++) {
                editable.removeSpan(existing[i]);
            }
        } else {
            TextStyleSpan[] styles = editable.getSpans(start, end, TextStyleSpan.class);
            if (styles != null) {
                for (int i = 0; i < styles.length; i++) {
                    if ((styles[i].getStyleFlags() & TextStyleSpan.FLAG_STYLE_MONO) != 0) {
                        editable.removeSpan(styles[i]);
                    }
                }
            }
            editable.setSpan(
                    new CodeHighlighting.Span(true, 0, null, "", editable.subSequence(start, end).toString()),
                    start,
                    end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            );
        }
        syncTextAndEntitiesFromEditor();
    }

    private void restoreTextAndEntitiesIntoCaptionEdit() {
        String rawText = draft.text != null ? draft.text : "";
        ArrayList<TLRPC.MessageEntity> entities = MirrlyVaultStorage.decodeEntities(draft.entitiesBase64);
        SpannableStringBuilder sb = new SpannableStringBuilder(rawText);
        if (entities != null && !entities.isEmpty() && sb.length() > 0) {
            MediaDataController.sortEntities(entities);
            try {
                for (int i = 0; i < entities.size(); i++) {
                    TLRPC.MessageEntity entity = entities.get(i);
                    if (entity == null || entity.offset < 0 || entity.length <= 0 || entity.offset + entity.length > sb.length()) {
                        continue;
                    }
                    int start = entity.offset;
                    int end = entity.offset + entity.length;
                    if (entity instanceof TLRPC.TL_messageEntityBold) {
                        TextStyleSpan.TextStyleRun run = new TextStyleSpan.TextStyleRun();
                        run.flags |= TextStyleSpan.FLAG_STYLE_BOLD;
                        MediaDataController.addStyleToText(new TextStyleSpan(run), start, end, sb, true);
                    } else if (entity instanceof TLRPC.TL_messageEntityItalic) {
                        TextStyleSpan.TextStyleRun run = new TextStyleSpan.TextStyleRun();
                        run.flags |= TextStyleSpan.FLAG_STYLE_ITALIC;
                        MediaDataController.addStyleToText(new TextStyleSpan(run), start, end, sb, true);
                    } else if (entity instanceof TLRPC.TL_messageEntityUnderline) {
                        TextStyleSpan.TextStyleRun run = new TextStyleSpan.TextStyleRun();
                        run.flags |= TextStyleSpan.FLAG_STYLE_UNDERLINE;
                        MediaDataController.addStyleToText(new TextStyleSpan(run), start, end, sb, true);
                    } else if (entity instanceof TLRPC.TL_messageEntityStrike) {
                        TextStyleSpan.TextStyleRun run = new TextStyleSpan.TextStyleRun();
                        run.flags |= TextStyleSpan.FLAG_STYLE_STRIKE;
                        MediaDataController.addStyleToText(new TextStyleSpan(run), start, end, sb, true);
                    } else if (entity instanceof TLRPC.TL_messageEntitySpoiler) {
                        TextStyleSpan.TextStyleRun run = new TextStyleSpan.TextStyleRun();
                        run.flags |= TextStyleSpan.FLAG_STYLE_SPOILER;
                        MediaDataController.addStyleToText(new TextStyleSpan(run), start, end, sb, true);
                    } else if (entity instanceof TLRPC.TL_messageEntityCode) {
                        TextStyleSpan.TextStyleRun run = new TextStyleSpan.TextStyleRun();
                        run.flags |= TextStyleSpan.FLAG_STYLE_MONO;
                        MediaDataController.addStyleToText(new TextStyleSpan(run), start, end, sb, true);
                    } else if (entity instanceof TLRPC.TL_messageEntityTextUrl) {
                        sb.setSpan(new URLSpanReplacement(entity.url), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    } else if (entity instanceof TLRPC.TL_messageEntityFormattedDate) {
                        TLRPC.TL_messageEntityFormattedDate dateEntity = (TLRPC.TL_messageEntityFormattedDate) entity;
                        TextStyleSpan.TextStyleRun run = new TextStyleSpan.TextStyleRun();
                        run.flags |= TextStyleSpan.FLAG_STYLE_URL;
                        run.start = start;
                        run.end = end;
                        run.urlEntity = entity;
                        sb.setSpan(new FormattedDateSpan(sb.subSequence(start, end).toString(), run, dateEntity),
                                start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    } else if (entity instanceof TLRPC.TL_messageEntityPre) {
                        TLRPC.TL_messageEntityPre preEntity = (TLRPC.TL_messageEntityPre) entity;
                        sb.setSpan(new CodeHighlighting.Span(true, 0, null,
                                preEntity.language != null ? preEntity.language : "",
                                sb.subSequence(start, end).toString()), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    } else if (entity instanceof TLRPC.TL_messageEntityCustomEmoji) {
                        TLRPC.TL_messageEntityCustomEmoji emojiEntity = (TLRPC.TL_messageEntityCustomEmoji) entity;
                        AnimatedEmojiSpan span = emojiEntity.document != null
                                ? new AnimatedEmojiSpan(emojiEntity.document, captionEdit.getPaint().getFontMetricsInt())
                                : new AnimatedEmojiSpan(emojiEntity.document_id, captionEdit.getPaint().getFontMetricsInt());
                        span.cacheType = AnimatedEmojiDrawable.getCacheTypeForEnterView();
                        sb.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                }
                QuoteSpan.mergeQuotes(sb, entities);
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
        CharSequence replaced = Emoji.replaceEmoji(sb, captionEdit.getPaint().getFontMetricsInt(), false, null);
        captionEdit.setText(replaced != null ? replaced : sb);
        captionEdit.setSelection(captionEdit.length());
    }

    private int resolveValidMediaAccount() {
        if (draft != null && draft.botAccountId >= 0 && draft.botAccountId < UserConfig.MAX_ACCOUNT_COUNT) {
            return draft.botAccountId;
        }
        int personal = findActivePersonalAccount();
        if (personal >= 0 && personal < UserConfig.MAX_ACCOUNT_COUNT) {
            return personal;
        }
        int sel = UserConfig.selectedAccount;
        return (sel >= 0 && sel < UserConfig.MAX_ACCOUNT_COUNT) ? sel : 0;
    }

    private void syncTextAndEntitiesFromEditor() {
        Editable raw = captionEdit != null ? captionEdit.getText() : null;
        if (raw == null || raw.length() == 0) {
            draft.text = "";
            draft.entitiesBase64 = "";
            return;
        }
        CharSequence[] holder = new CharSequence[]{new SpannableStringBuilder(raw)};
        ArrayList<TLRPC.MessageEntity> entities = MediaDataController.getInstance(resolveValidMediaAccount())
                .getEntities(holder, true);
        draft.text = holder[0] != null ? holder[0].toString() : raw.toString();
        draft.entitiesBase64 = MirrlyVaultStorage.encodeEntities(entities);
    }

    private boolean hasEffectiveMedia() {
        return draft.mediaType != MirrlyBotPostModels.MEDIA_NONE;
    }

    private void updateCharCounter(boolean animated) {
        if (charCounterView == null || captionEdit == null) {
            return;
        }
        int len = captionEdit.length();
        int max = hasEffectiveMedia() ? MirrlyBotPostModels.MAX_CAPTION_LENGTH : MirrlyBotPostModels.MAX_TEXT_LENGTH;
        charCounterView.setText(String.format(Locale.US, "%d / %d", len, max),
                animated && SharedConfig.animationsEnabled());
        int colorKey = len > max ? Theme.key_text_RedBold : Theme.key_windowBackgroundWhiteGrayText;
        charCounterView.setTextColor(Theme.getColor(colorKey, getResourceProvider()));
    }

    private void refreshMediaSection() {
        if (mediaSection == null) {
            return;
        }
        boolean attached = hasEffectiveMedia();
        mediaAttachRow.setVisibility(!attached && !isEditMode ? View.VISIBLE : View.GONE);
        mediaAttachedRow.setVisibility(attached ? View.VISIBLE : View.GONE);

        if (attached) {
            mediaReplaceBtn.setVisibility(isEditMode ? View.GONE : View.VISIBLE);
            mediaRemoveBtn.setVisibility(isEditMode ? View.GONE : View.VISIBLE);

            String displayName = !TextUtils.isEmpty(draft.mediaFileName)
                    ? draft.mediaFileName
                    : LocaleController.getString(R.string.MirrlyBotPostMediaHeader);
            mediaNameView.setText(LocaleController.formatString(R.string.MirrlyBotPostMediaAttached, displayName));
            String meta = draft.mediaSizeBytes > 0 ? AndroidUtilities.formatFileSize(draft.mediaSizeBytes) : "";
            mediaMetaView.setVisibility(TextUtils.isEmpty(meta) ? View.GONE : View.VISIBLE);
            mediaMetaView.setText(meta);

            loadMediaThumbnailPreview();
        }
        updateCharCounter(true);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    private void loadMediaThumbnailPreview() {
        if (mediaThumbView == null) {
            return;
        }
        final int tint = Theme.getColor(Theme.key_windowBackgroundWhiteBlueButton, getResourceProvider());
        final String path = draft.mediaPath;
        if (TextUtils.isEmpty(path)) {
            mediaThumbView.setScaleType(ImageView.ScaleType.CENTER);
            mediaThumbView.setColorFilter(new PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN));
            mediaThumbView.setImageResource(iconResForMediaType(draft.mediaType));
            return;
        }
        if (draft.mediaType == MirrlyBotPostModels.MEDIA_PHOTO || draft.mediaType == MirrlyBotPostModels.MEDIA_GIF) {
            mediaThumbView.setColorFilter(null);
            mediaThumbView.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Bitmap bmp = ImageLoader.loadBitmap(path, null, dp(64), dp(64), true);
            if (bmp != null) {
                mediaThumbView.setImageBitmap(bmp);
                return;
            }
        } else if (draft.mediaType == MirrlyBotPostModels.MEDIA_VIDEO) {
            Bitmap bmp = SendMessagesHelper.createVideoThumbnail(path, MediaStore.Video.Thumbnails.MINI_KIND);
            if (bmp != null) {
                mediaThumbView.setColorFilter(null);
                mediaThumbView.setScaleType(ImageView.ScaleType.CENTER_CROP);
                mediaThumbView.setImageBitmap(bmp);
                return;
            }
        }
        mediaThumbView.setScaleType(ImageView.ScaleType.CENTER);
        mediaThumbView.setColorFilter(new PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN));
        mediaThumbView.setImageResource(iconResForMediaType(draft.mediaType));
    }

    private static int iconResForMediaType(int type) {
        switch (type) {
            case MirrlyBotPostModels.MEDIA_PHOTO:
                return R.drawable.msg_photos;
            case MirrlyBotPostModels.MEDIA_VIDEO:
                return R.drawable.msg_video;
            case MirrlyBotPostModels.MEDIA_GIF:
                return R.drawable.msg_gif;
            default:
                return R.drawable.files_folder;
        }
    }

    private void clearSelectedMedia() {
        if (!TextUtils.isEmpty(draft.mediaPath)) {
            MirrlyBotPostStore.getInstance(draft.botAccountId).deleteOwnedMediaFileQuietly(draft.mediaPath);
        }
        draft.mediaPath = "";
        draft.mediaType = MirrlyBotPostModels.MEDIA_NONE;
        draft.mediaMimeType = "";
        draft.mediaFileName = "";
        draft.mediaSizeBytes = 0L;
        draft.mediaDurationSec = 0;
        draft.mediaWidth = 0;
        draft.mediaHeight = 0;
        refreshMediaSection();
    }

    private void openSingleMediaPicker() {
        Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        if (chatAttachAlert == null) {
            chatAttachAlert = new ChatAttachAlert(activity, this, false, false);
            chatAttachAlert.enablePollAttachMode(
                    (1 << ChatAttachAlert.LAYOUT_TYPE_DOCUMENTS) | (1 << ChatAttachAlert.LAYOUT_TYPE_MUSIC)
            );
            chatAttachAlert.setMaxSelectedPhotos(1, false);
            chatAttachAlert.setAllowEnterCaption(false);

            chatAttachAlert.setDelegate(new ChatAttachAlert.ChatAttachViewDelegate() {
                @Override
                public void didPressedButton(int button, boolean arg, boolean notify, int scheduleDate, int scheduleRepeatPeriod, long effectId, boolean invertMedia, boolean forceDocument, long payStars) {
                    if (chatAttachAlert == null) {
                        return;
                    }
                    if (button == 8 || button == 7 || (button == 4 && !chatAttachAlert.getPhotoLayout().getSelectedPhotos().isEmpty())) {
                        HashMap<Object, Object> selectedPhotos = chatAttachAlert.getPhotoLayout().getSelectedPhotos();
                        ArrayList<Object> selectedOrder = chatAttachAlert.getPhotoLayout().getSelectedPhotosOrder();
                        chatAttachAlert.dismiss(true);
                        if (!selectedPhotos.isEmpty()) {
                            if (selectedPhotos.size() > 1) {
                                BulletinFactory.of(MirrlyBotPostEditorActivity.this)
                                        .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyBotPostMediaMultiRejected))
                                        .show();
                            }
                            Object key = !selectedOrder.isEmpty() ? selectedOrder.get(0) : selectedPhotos.keySet().iterator().next();
                            Object entryObj = selectedPhotos.get(key);
                            if (entryObj instanceof MediaController.PhotoEntry) {
                                applySelectedPhotoEntry((MediaController.PhotoEntry) entryObj, button == 4 || forceDocument);
                            }
                        }
                    } else {
                        chatAttachAlert.dismissWithButtonClick(button);
                    }
                }
            });

            chatAttachAlert.setDocumentsDelegate(new ChatAttachAlertDocumentLayout.DocumentSelectActivityDelegate() {
                @Override
                public void didSelectFiles(ArrayList<String> files, String caption, ArrayList<TLRPC.MessageEntity> entities, ArrayList<MessageObject> fmessages, boolean notify, int scheduleDate, int scheduleRepeatPeriod, long effectId, boolean invertMedia, long payStars) {
                    if (chatAttachAlert != null) {
                        chatAttachAlert.dismiss(true);
                    }
                    if (files != null && !files.isEmpty()) {
                        if (files.size() > 1) {
                            BulletinFactory.of(MirrlyBotPostEditorActivity.this)
                                    .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyBotPostMediaMultiRejected))
                                    .show();
                        }
                        applySelectedDocumentPath(files.get(0), null);
                    }
                }

                @Override
                public void didSelectPhotos(ArrayList<SendMessagesHelper.SendingMediaInfo> photos, boolean notify, int scheduleDate, int scheduleRepeatPeriod, long payStars) {
                    if (chatAttachAlert != null) {
                        chatAttachAlert.dismiss(true);
                    }
                    if (photos != null && !photos.isEmpty()) {
                        if (photos.size() > 1) {
                            BulletinFactory.of(MirrlyBotPostEditorActivity.this)
                                    .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyBotPostMediaMultiRejected))
                                    .show();
                        }
                        SendMessagesHelper.SendingMediaInfo info = photos.get(0);
                        String path = !TextUtils.isEmpty(info.imagePath) ? info.imagePath : info.path;
                        if (!TextUtils.isEmpty(path)) {
                            applySelectedFileDirect(
                                    path,
                                    info.isVideo ? MirrlyBotPostModels.MEDIA_VIDEO : MirrlyBotPostModels.MEDIA_PHOTO,
                                    info.isVideo ? "video/mp4" : "image/jpeg",
                                    new File(path).getName(),
                                    0,
                                    0,
                                    0
                            );
                        }
                    }
                }

                @Override
                public void startDocumentSelectActivity() {
                    if (chatAttachAlert != null) {
                        chatAttachAlert.dismiss(true);
                    }
                    try {
                        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        intent.setType("*/*");
                        startActivityForResult(intent, REQ_PICK_DOCUMENT);
                    } catch (Throwable t) {
                        FileLog.e(t);
                    }
                }
            });

            chatAttachAlert.setAudioSelectDelegate((audios, caption, notify, scheduleDate, scheduleRepeatPeriod, effectId, invertMedia, payStars) -> {
                if (chatAttachAlert != null) {
                    chatAttachAlert.dismiss(true);
                }
                if (audios != null && !audios.isEmpty()) {
                    if (audios.size() > 1) {
                        BulletinFactory.of(MirrlyBotPostEditorActivity.this)
                                .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyBotPostMediaMultiRejected))
                                .show();
                    }
                    MessageObject ao = audios.get(0);
                    String path = ao != null && ao.messageOwner != null ? ao.messageOwner.attachPath : null;
                    if (!TextUtils.isEmpty(path)) {
                        String title = ao.getMusicTitle();
                        applySelectedFileDirect(
                                path,
                                MirrlyBotPostModels.MEDIA_AUDIO,
                                "audio/mpeg",
                                !TextUtils.isEmpty(title) ? title : new File(path).getName(),
                                (int) ao.getDuration(),
                                0,
                                0
                        );
                    }
                }
            });
        }
        chatAttachAlert.init();
        chatAttachAlert.show();
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        super.onActivityResultFragment(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_DOCUMENT && resultCode == Activity.RESULT_OK && data != null) {
            Uri uri = data.getData();
            Activity act = getParentActivity();
            if (uri == null || act == null) {
                return;
            }
            String copied = MirrlyBotPostStore.getInstance(draft.botAccountId)
                    .copyMediaToPrivateStore(act, uri.toString());
            if (!TextUtils.isEmpty(copied)) {
                String mime = act.getContentResolver().getType(uri);
                String name = queryUriFileName(act, uri);
                applySelectedFileDirect(
                        copied,
                        inferMediaTypeFromMimeOrName(mime, copied),
                        mime,
                        !TextUtils.isEmpty(name) ? name : new File(copied).getName(),
                        0,
                        0,
                        0
                );
            }
        }
    }

    private void applySelectedPhotoEntry(@NonNull MediaController.PhotoEntry entry, boolean forceDoc) {
        String path = !entry.isVideo && !TextUtils.isEmpty(entry.imagePath) ? entry.imagePath : entry.path;
        if (TextUtils.isEmpty(path)) {
            return;
        }
        boolean isGif = path.toLowerCase(Locale.ROOT).endsWith(".gif");
        int type = forceDoc ? MirrlyBotPostModels.MEDIA_DOCUMENT
                : (isGif ? MirrlyBotPostModels.MEDIA_GIF
                : (entry.isVideo ? MirrlyBotPostModels.MEDIA_VIDEO : MirrlyBotPostModels.MEDIA_PHOTO));
        String mime = forceDoc ? "application/octet-stream"
                : (isGif ? "image/gif" : (entry.isVideo ? "video/mp4" : "image/jpeg"));
        applySelectedFileDirect(path, type, mime, new File(path).getName(), entry.duration, entry.width, entry.height);
    }

    private void applySelectedDocumentPath(@NonNull String path, @Nullable String overrideMime) {
        String mime = overrideMime;
        if (TextUtils.isEmpty(mime)) {
            String ext = MimeTypeMap.getFileExtensionFromUrl(Uri.fromFile(new File(path)).toString());
            if (!TextUtils.isEmpty(ext)) {
                mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.toLowerCase(Locale.ROOT));
            }
        }
        applySelectedFileDirect(
                path,
                MirrlyBotPostModels.MEDIA_DOCUMENT,
                mime,
                new File(path).getName(),
                0,
                0,
                0
        );
    }

    private void applySelectedFileDirect(
            @NonNull String path,
            int mediaType,
            @Nullable String mimeType,
            @NonNull String fileName,
            int durationSec,
            int width,
            int height
    ) {
        File f = new File(path);
        long size = f.exists() ? f.length() : 0L;
        if (!TextUtils.isEmpty(draft.mediaPath) && !path.equals(draft.mediaPath)) {
            MirrlyBotPostStore.getInstance(draft.botAccountId).deleteOwnedMediaFileQuietly(draft.mediaPath);
        }
        draft.mediaPath = path;
        draft.mediaType = mediaType;
        draft.mediaMimeType = mimeType != null ? mimeType : "";
        draft.mediaFileName = fileName;
        draft.mediaSizeBytes = size;
        draft.mediaDurationSec = durationSec;
        draft.mediaWidth = width;
        draft.mediaHeight = height;

        if ((mediaType == MirrlyBotPostModels.MEDIA_VIDEO || mediaType == MirrlyBotPostModels.MEDIA_AUDIO) && durationSec == 0) {
            try {
                MediaMetadataRetriever mmr = new MediaMetadataRetriever();
                mmr.setDataSource(path);
                String dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (!TextUtils.isEmpty(dur)) {
                    draft.mediaDurationSec = Math.max(0, (int) (Long.parseLong(dur) / 1000L));
                }
                mmr.release();
            } catch (Throwable ignore) {
            }
        }
        refreshMediaSection();
    }

    private static int inferMediaTypeFromMimeOrName(@Nullable String mime, @NonNull String path) {
        String m = mime != null ? mime.toLowerCase(Locale.ROOT) : "";
        String p = path.toLowerCase(Locale.ROOT);
        if (m.contains("gif") || p.endsWith(".gif")) {
            return MirrlyBotPostModels.MEDIA_GIF;
        }
        if (m.startsWith("image/")) {
            return MirrlyBotPostModels.MEDIA_PHOTO;
        }
        if (m.startsWith("video/")) {
            return MirrlyBotPostModels.MEDIA_VIDEO;
        }
        if (m.startsWith("audio/")) {
            return MirrlyBotPostModels.MEDIA_AUDIO;
        }
        return MirrlyBotPostModels.MEDIA_DOCUMENT;
    }

    @Nullable
    private static String queryUriFileName(@NonNull Context ctx, @NonNull Uri uri) {
        try (Cursor cursor = ctx.getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    return cursor.getString(idx);
                }
            }
        } catch (Throwable ignore) {
        }
        return null;
    }

    private static int inferEditingMediaType(@NonNull MessageObject msg) {
        if (msg.isPhoto()) return MirrlyBotPostModels.MEDIA_PHOTO;
        if (msg.isVideo()) return MirrlyBotPostModels.MEDIA_VIDEO;
        if (msg.isGif()) return MirrlyBotPostModels.MEDIA_GIF;
        if (msg.isMusic()) return MirrlyBotPostModels.MEDIA_AUDIO;
        if (msg.isDocument()) return MirrlyBotPostModels.MEDIA_DOCUMENT;
        return MirrlyBotPostModels.MEDIA_NONE;
    }

    private void refreshButtonsGrid() {
        if (buttonsRowsContainer == null || getParentActivity() == null) {
            return;
        }
        Context context = getParentActivity();
        Theme.ResourcesProvider rp = getResourceProvider();
        buttonsRowsContainer.removeAllViews();

        for (int i = draft.rows.size() - 1; i >= 0; i--) {
            if (draft.rows.get(i).buttons.isEmpty()) {
                draft.rows.remove(i);
            }
        }

        int total = draft.getTotalButtonCount();
        buttonsCountView.setText(
                LocaleController.formatPluralString("MirrlyBotPostButtonCount", total, total),
                SharedConfig.animationsEnabled()
        );
        if (emptyButtonsHint != null) {
            emptyButtonsHint.setVisibility(total == 0 ? View.VISIBLE : View.GONE);
        }

        for (int r = 0; r < draft.rows.size(); r++) {
            final int rowIdx = r;
            BotButtonRowSpec rowSpec = draft.rows.get(r);
            LinearLayout rowView = new LinearLayout(context);
            rowView.setOrientation(LinearLayout.HORIZONTAL);
            rowView.setGravity(Gravity.CENTER_VERTICAL);

            for (int c = 0; c < rowSpec.buttons.size(); c++) {
                final int colIdx = c;
                final BotButtonSpec spec = rowSpec.buttons.get(c);
                FlickerPillButtonView pill = new FlickerPillButtonView(context, spec.style != MirrlyBotPostModels.STYLE_DEFAULT);
                pill.setText(spec.text);
                pill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
                pill.setTypeface(AndroidUtilities.bold());
                pill.setTextColor(MirrlyBotButtonEditorSheet.resolveButtonStyleTextColor(spec.style, rp));
                pill.setGravity(Gravity.CENTER);
                pill.setSingleLine(true);
                pill.setEllipsize(TextUtils.TruncateAt.END);
                pill.setPadding(dp(10), 0, dp(10), 0);

                GradientDrawable pillBg = new GradientDrawable();
                pillBg.setCornerRadius(dp(9));
                pillBg.setColor(MirrlyBotButtonEditorSheet.resolveButtonStyleBgColor(spec.style, rp));
                pillBg.setStroke(dp(0.5f), MirrlyUiKit.resolveSurfaceHairlineColor(rp));
                pill.setBackground(pillBg);
                ScaleStateListAnimator.apply(pill, 0.03f, 1.3f);

                pill.setOnClickListener(v -> {
                    AndroidUtilities.vibrateCursor(v);
                    MirrlyBotButtonEditorSheet.show(
                            MirrlyBotPostEditorActivity.this,
                            spec,
                            colIdx,
                            rowSpec.buttons.size(),
                            draft.channelUsername,
                            updated -> {
                                rowSpec.buttons.set(colIdx, updated);
                                refreshButtonsGrid();
                            },
                            delta -> {
                                int newIdx = colIdx + delta;
                                if (newIdx >= 0 && newIdx < rowSpec.buttons.size()) {
                                    BotButtonSpec moved = rowSpec.buttons.remove(colIdx);
                                    rowSpec.buttons.add(newIdx, moved);
                                    refreshButtonsGrid();
                                }
                            },
                            () -> {
                                rowSpec.buttons.remove(colIdx);
                                refreshButtonsGrid();
                            }
                    );
                });

                boolean hasMoreInRow = c < rowSpec.buttons.size() - 1
                        || (rowSpec.buttons.size() < MirrlyBotPostModels.MAX_BUTTONS_PER_ROW
                        && total < MirrlyBotPostModels.MAX_TOTAL_BUTTONS);
                rowView.addView(pill, LayoutHelper.createLinear(
                        0, 34, 1f, 0, 0, hasMoreInRow ? 6 : 0, 0));
            }

            if (rowSpec.buttons.size() < MirrlyBotPostModels.MAX_BUTTONS_PER_ROW
                    && total < MirrlyBotPostModels.MAX_TOTAL_BUTTONS) {
                ImageView addInRow = new ImageView(context);
                addInRow.setScaleType(ImageView.ScaleType.CENTER);
                addInRow.setImageResource(R.drawable.msg_add);
                addInRow.setColorFilter(new PorterDuffColorFilter(
                        Theme.getColor(Theme.key_windowBackgroundWhiteBlueButton, rp), PorterDuff.Mode.SRC_IN));
                addInRow.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(9, rp, true));
                ScaleStateListAnimator.apply(addInRow, 0.04f, 1.3f);
                addInRow.setOnClickListener(v -> {
                    AndroidUtilities.vibrateCursor(v);
                    MirrlyBotButtonEditorSheet.show(
                            MirrlyBotPostEditorActivity.this,
                            null,
                            rowSpec.buttons.size(),
                            rowSpec.buttons.size(),
                            draft.channelUsername,
                            created -> {
                                draft.rows.get(rowIdx).buttons.add(created);
                                refreshButtonsGrid();
                            },
                            null,
                            null
                    );
                });
                rowView.addView(addInRow, LayoutHelper.createLinear(34, 34));
            }

            buttonsRowsContainer.addView(rowView, LayoutHelper.createLinear(
                    LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));
        }

        boolean canAddMore = total < MirrlyBotPostModels.MAX_TOTAL_BUTTONS;
        addRowAction.setEnabled(canAddMore);
        addRowAction.setAlpha(canAddMore ? 1f : 0.45f);

        rebuildPresetsStrip(context, rp);
    }

    private void rebuildPresetsStrip(@NonNull Context context, @Nullable Theme.ResourcesProvider rp) {
        if (presetsRow == null) {
            return;
        }
        presetsRow.removeAllViews();

        addNewPresetChip(context, rp);

        MirrlyBotPostStore store = MirrlyBotPostStore.getInstance(draft.botAccountId);
        ArrayList<EffectivePreset> presets = store.buildEffectivePresets(
                draft.channelUsername, buildLocalizedPresetLabels());
        for (int i = 0; i < presets.size(); i++) {
            final EffectivePreset preset = presets.get(i);
            int dotStyle = (!preset.rawRows.isEmpty() && !preset.rawRows.get(0).buttons.isEmpty())
                    ? preset.rawRows.get(0).buttons.get(0).style
                    : MirrlyBotPostModels.STYLE_DEFAULT;
            addPresetChip(
                    context,
                    preset.title,
                    dotStyle,
                    rp,
                    () -> applyPresetRows(MirrlyBotPostModels.resolvePresetRows(preset.rawRows, draft.channelUsername)),
                    anchor -> showPresetContextMenu(anchor, preset)
            );
        }
    }

    private void addNewPresetChip(@NonNull Context context, @Nullable Theme.ResourcesProvider rp) {
        int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueButton, rp);
        LinearLayout chip = new LinearLayout(context);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(9), 0, dp(10), 0);
        chip.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(9, rp, true));
        ScaleStateListAnimator.apply(chip, 0.03f, 1.25f);

        ImageView plusIcon = new ImageView(context);
        plusIcon.setImageResource(R.drawable.msg_add);
        plusIcon.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));

        TextView tv = new TextView(context);
        tv.setText(LocaleController.getString(R.string.MirrlyBotPostPresetAdd));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        tv.setTypeface(AndroidUtilities.bold());
        tv.setTextColor(accent);
        tv.setSingleLine(true);

        if (LocaleController.isRTL) {
            chip.addView(tv, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 5, 0));
            chip.addView(plusIcon, LayoutHelper.createLinear(14, 14));
        } else {
            chip.addView(plusIcon, LayoutHelper.createLinear(14, 14, 0, 0, 5, 0));
            chip.addView(tv, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        }

        chip.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            openNewPresetEditorSheet();
        });
        presetsRow.addView(chip, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, 30, 0, 0, 6, 0));
    }

    private void applyPresetRows(@NonNull ArrayList<BotButtonRowSpec> sourceRows) {
        draft.rows.clear();
        for (int r = 0; r < sourceRows.size(); r++) {
            draft.rows.add(sourceRows.get(r).copy());
        }
        refreshButtonsGrid();
        if (buttonsRowsContainer != null && SharedConfig.animationsEnabled()) {
            buttonsRowsContainer.setAlpha(0.7f);
            buttonsRowsContainer.setScaleX(0.98f);
            buttonsRowsContainer.animate().alpha(1f).scaleX(1f)
                    .setDuration(200)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                    .start();
        }
    }

    private void addPresetChip(
            @NonNull Context context,
            @NonNull String label,
            int styleForDot,
            @Nullable Theme.ResourcesProvider rp,
            @NonNull Runnable onClick,
            @Nullable org.telegram.messenger.Utilities.Callback<View> onLongClick
    ) {
        LinearLayout chip = new LinearLayout(context);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(10), 0, dp(10), 0);
        chip.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(9, rp, true));
        ScaleStateListAnimator.apply(chip, 0.03f, 1.25f);

        View dot = new View(context);
        dot.setBackground(Theme.createCircleDrawable(dp(7),
                MirrlyBotButtonEditorSheet.resolveButtonStyleBgColor(styleForDot, rp)));

        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        tv.setTypeface(AndroidUtilities.bold());
        tv.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, rp));
        tv.setSingleLine(true);

        if (LocaleController.isRTL) {
            chip.addView(tv, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 6, 0));
            chip.addView(dot, LayoutHelper.createLinear(7, 7));
        } else {
            chip.addView(dot, LayoutHelper.createLinear(7, 7, 0, 0, 6, 0));
            chip.addView(tv, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        }

        chip.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            onClick.run();
        });
        if (onLongClick != null) {
            chip.setOnLongClickListener(v -> {
                BotWebViewVibrationEffect.SELECTION_CHANGE.vibrate();
                onLongClick.run(v);
                return true;
            });
        }
        presetsRow.addView(chip, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, 30, 0, 0, 6, 0));
    }

    private void showPresetContextMenu(@NonNull View anchor, @NonNull EffectivePreset preset) {
        Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        Theme.ResourcesProvider rp = getResourceProvider();
        MirrlyBotPostStore store = MirrlyBotPostStore.getInstance(draft.botAccountId);

        ItemOptions opts = ItemOptions.makeOptions(this, anchor);
        opts.setBlur(true);
        opts.add(R.drawable.msg_select, LocaleController.getString(R.string.MirrlyBotPostPresetApply), () -> {
            AndroidUtilities.vibrateCursor(anchor);
            applyPresetRows(MirrlyBotPostModels.resolvePresetRows(preset.rawRows, draft.channelUsername));
        });
        opts.add(R.drawable.msg_edit, LocaleController.getString(R.string.MirrlyBotPostPresetEdit),
                () -> openEditPresetEditorSheet(preset));
        opts.add(R.drawable.msg_copy, LocaleController.getString(R.string.MirrlyBotPostPresetDuplicate), () -> {
            store.saveOrUpdateTemplate(null, preset.title + " (2)", preset.rawRows);
            rebuildPresetsStrip(activity, rp);
            BulletinFactory.of(MirrlyBotPostEditorActivity.this)
                    .createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyBotPostPresetSaved))
                    .show();
        });
        if (preset.isBuiltin && preset.isCustomized) {
            opts.add(R.drawable.msg_reset, LocaleController.getString(R.string.MirrlyBotPostPresetReset), () -> {
                store.resetBuiltinPreset(preset.id);
                rebuildPresetsStrip(activity, rp);
            });
        }
        opts.add(
                R.drawable.msg_delete,
                LocaleController.getString(preset.isBuiltin
                        ? R.string.MirrlyBotPostPresetHide
                        : R.string.MirrlyBotPostPresetDelete),
                true,
                () -> {
                    if (preset.isBuiltin) {
                        store.hideBuiltinPreset(preset.id);
                    } else {
                        store.deleteTemplate(preset.id);
                    }
                    rebuildPresetsStrip(activity, rp);
                }
        );
        if (store.hasCustomizedBuiltins()) {
            opts.addGap();
            opts.add(R.drawable.msg_reset, LocaleController.getString(R.string.MirrlyBotPostPresetRestoreDefaults), () -> {
                store.restoreDefaultBuiltinPresets();
                rebuildPresetsStrip(activity, rp);
            });
        }
        opts.show();
    }

    private void openNewPresetEditorSheet() {
        Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        Theme.ResourcesProvider rp = getResourceProvider();
        MirrlyBotPresetEditorSheet.show(
                this,
                null,
                null,
                draft.channelUsername,
                false,
                false,
                (name, rows) -> {
                    MirrlyBotPostStore.getInstance(draft.botAccountId)
                            .saveOrUpdateTemplate(null, name, rows);
                    rebuildPresetsStrip(activity, rp);
                    BulletinFactory.of(MirrlyBotPostEditorActivity.this)
                            .createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyBotPostPresetSaved))
                            .show();
                },
                null
        );
    }

    private void openEditPresetEditorSheet(@NonNull EffectivePreset preset) {
        Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        Theme.ResourcesProvider rp = getResourceProvider();
        MirrlyBotPostStore store = MirrlyBotPostStore.getInstance(draft.botAccountId);
        MirrlyBotPresetEditorSheet.show(
                this,
                preset.title,
                preset.rawRows,
                draft.channelUsername,
                preset.isBuiltin,
                true,
                (name, rows) -> {
                    if (preset.isBuiltin) {
                        store.saveBuiltinPresetOverride(preset.id, name, rows);
                    } else {
                        store.saveOrUpdateTemplate(preset.id, name, rows);
                    }
                    rebuildPresetsStrip(activity, rp);
                    BulletinFactory.of(MirrlyBotPostEditorActivity.this)
                            .createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyBotPostPresetSaved))
                            .show();
                },
                () -> {
                    if (preset.isBuiltin) {
                        store.resetBuiltinPreset(preset.id);
                    } else {
                        store.deleteTemplate(preset.id);
                    }
                    rebuildPresetsStrip(activity, rp);
                }
        );
    }

    @NonNull
    private PresetLabels buildLocalizedPresetLabels() {
        return new PresetLabels(
                LocaleController.getString(R.string.MirrlyBotPostPresetOpenChannel),
                LocaleController.getString(R.string.MirrlyBotPostPresetReadMore),
                LocaleController.getString(R.string.MirrlyBotPostPresetDiscussShare),
                LocaleController.getString(R.string.MirrlyBotPostPresetPromo),
                LocaleController.getString(R.string.MirrlyBotPostPresetAlert),
                LocaleController.getString(R.string.MirrlyBotPostBtnOpenChannel),
                LocaleController.getString(R.string.MirrlyBotPostBtnDetails),
                LocaleController.getString(R.string.MirrlyBotPostBtnDiscuss),
                LocaleController.getString(R.string.MirrlyBotPostBtnShare),
                LocaleController.getString(R.string.MirrlyBotPostBtnJoin),
                LocaleController.getString(R.string.MirrlyBotPostBtnImportant)
        );
    }

    private void addButtonToNewRow() {
        if (draft.getTotalButtonCount() >= MirrlyBotPostModels.MAX_TOTAL_BUTTONS) {
            BotWebViewVibrationEffect.APP_ERROR.vibrate();
            BulletinFactory.of(this)
                    .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.MirrlyBotPostErrTooManyButtons))
                    .show();
            return;
        }
        MirrlyBotButtonEditorSheet.show(
                this,
                null,
                0,
                0,
                draft.channelUsername,
                created -> {
                    BotButtonRowSpec newRow = new BotButtonRowSpec();
                    newRow.buttons.add(created);
                    draft.rows.add(newRow);
                    refreshButtonsGrid();
                },
                null,
                null
        );
    }

    private void onPreviewClicked() {
        syncTextAndEntitiesFromEditor();
        MirrlyBotPostModels.ValidationError err = MirrlyBotPostModels.validateDraft(draft);
        if (err != MirrlyBotPostModels.ValidationError.OK) {
            showValidationError(err);
            return;
        }
        BotWebViewVibrationEffect.SELECTION_CHANGE.vibrate();
        if (!isEditMode) {
            MirrlyBotPostStore.getInstance(draft.botAccountId).saveDraft(draft);
        }
        MirrlyBotPostPreviewActivity preview = new MirrlyBotPostPreviewActivity(
                draft, null, editingSourceMessage);
        preview.setOnDoneCallback(() -> {
            skipDraftSaveOnExit = true;
            finishFragment(false);
        });
        presentFragment(preview);
    }

    private void showValidationError(@NonNull MirrlyBotPostModels.ValidationError err) {
        String msg;
        View targetSection;
        switch (err) {
            case TEXT_TOO_LONG:
                msg = LocaleController.formatString(
                        R.string.MirrlyBotPostErrTextLimit, draft.getMaxAllowedTextLength());
                targetSection = textSection;
                break;
            case TOO_MANY_BUTTONS:
            case ROW_TOO_WIDE:
                msg = LocaleController.getString(R.string.MirrlyBotPostErrTooManyButtons);
                targetSection = buttonsSection;
                break;
            case EMPTY_BUTTON_TEXT:
            case BUTTON_TEXT_TOO_LONG:
                msg = LocaleController.getString(R.string.MirrlyBotPostErrEmptyButtonText);
                targetSection = buttonsSection;
                break;
            case INVALID_BUTTON_URL:
                msg = LocaleController.getString(R.string.MirrlyBotPostErrBadButtonUrl);
                targetSection = buttonsSection;
                break;
            case EMPTY_CONTENT:
            default:
                msg = LocaleController.getString(R.string.MirrlyBotPostErrEmpty);
                targetSection = textSection;
                break;
        }
        BotWebViewVibrationEffect.APP_ERROR.vibrate();
        if (targetSection != null) {
            AndroidUtilities.shakeViewSpring(targetSection, 4f);
        }
        BulletinFactory.of(this).createSimpleBulletin(R.raw.error, msg).show();
    }

    private void showTemplatesMenu(@NonNull View anchor) {
        MirrlyBotPostStore store = MirrlyBotPostStore.getInstance(draft.botAccountId);
        ItemOptions opts = ItemOptions.makeOptions(this, anchor);
        opts.setBlur(true);
        opts.add(R.drawable.msg_add, LocaleController.getString(R.string.MirrlyBotPostPresetNewTitle),
                this::openNewPresetEditorSheet);
        if (draft.getTotalButtonCount() > 0) {
            opts.add(R.drawable.msg_copy, LocaleController.getString(R.string.MirrlyBotPostSaveTemplate),
                    this::showSaveTemplateSheet);
        }
        ArrayList<ButtonTemplate> templates = store.getTemplates();
        opts.addGap();
        if (templates.isEmpty()) {
            opts.addText(LocaleController.getString(R.string.MirrlyBotPostTemplatesEmpty), 13);
        } else {
            for (int i = 0; i < templates.size(); i++) {
                ButtonTemplate tpl = templates.get(i);
                opts.add(R.drawable.msg_list, tpl.name, () ->
                        applyPresetRows(MirrlyBotPostModels.resolvePresetRows(tpl.rows, draft.channelUsername)));
            }
        }
        if (store.hasCustomizedBuiltins()) {
            opts.addGap();
            opts.add(R.drawable.msg_reset, LocaleController.getString(R.string.MirrlyBotPostPresetRestoreDefaults), () -> {
                store.restoreDefaultBuiltinPresets();
                if (getParentActivity() != null) {
                    rebuildPresetsStrip(getParentActivity(), getResourceProvider());
                }
            });
        }
        opts.show();
    }

    private void showSaveTemplateSheet() {
        Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        Theme.ResourcesProvider rp = getResourceProvider();
        MirrlyUiKit.FrostedBottomSheet sheet = new MirrlyUiKit.FrostedBottomSheet(activity, true, rp);
        sheet.setApplyBottomPadding(false);

        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, dp(8), 0, dp(12));

        TextView header = new TextView(activity);
        header.setText(LocaleController.getString(R.string.MirrlyBotPostSaveTemplate));
        header.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        header.setTypeface(AndroidUtilities.bold());
        header.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, rp));
        header.setPadding(dp(18), dp(6), dp(18), dp(4));
        header.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        container.addView(header, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        OutlineTextContainerView outline = new OutlineTextContainerView(activity, rp);
        outline.setText(LocaleController.getString(R.string.MirrlyBotPostTemplateNameHint));
        EditTextBoldCursor edit = new EditTextBoldCursor(activity);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        edit.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, rp));
        edit.setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated, rp));
        edit.setCursorSize(dp(19));
        edit.setCursorWidth(1.5f);
        edit.setBackground(null);
        edit.setSingleLine(true);
        edit.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        edit.setPadding(dp(14), dp(11), dp(14), dp(11));
        edit.setOnFocusChangeListener((v, hasFocus) -> outline.animateSelection(hasFocus ? 1f : 0f));
        outline.attachEditText(edit);
        outline.addView(edit, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));
        container.addView(outline, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 6, 16, 10));

        ButtonWithCounterView saveBtn = MirrlyUiKit.createFlickerButton(activity, rp, true);
        saveBtn.setText(LocaleController.getString(R.string.MirrlyBotPostSaveChanges), false);
        ScaleStateListAnimator.apply(saveBtn, 0.02f, 1.3f);
        saveBtn.setOnClickListener(v -> {
            String name = edit.getText() != null ? edit.getText().toString().trim() : "";
            if (name.isEmpty()) {
                outline.animateError(1f);
                AndroidUtilities.shakeViewSpring(outline, 4f);
                BotWebViewVibrationEffect.APP_ERROR.vibrate();
                return;
            }
            BotWebViewVibrationEffect.SELECTION_CHANGE.vibrate();
            MirrlyBotPostStore.getInstance(draft.botAccountId).saveTemplate(name, draft.rows);
            rebuildPresetsStrip(activity, rp);
            sheet.dismiss();
            BulletinFactory.of(MirrlyBotPostEditorActivity.this)
                    .createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyBotPostTemplateSaved))
                    .show();
        });
        container.addView(saveBtn, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, 44, 16, 2, 16, 4));

        sheet.setCustomView(container);
        sheet.setOnShowListener(d -> AndroidUtilities.runOnUIThread(() -> {
            edit.requestFocus();
            AndroidUtilities.showKeyboard(edit);
        }, 80));
        sheet.show();
    }

    private void bindBotSwitcherListeners() {
        if (simpleActionBar == null || isEditMode) {
            return;
        }
        if (!draft.isStandaloneBot() && availableBotAccounts.size() <= 1) {
            return;
        }
        View.OnClickListener switcherClick = v -> {
            AndroidUtilities.vibrateCursor(v);
            if (draft.isStandaloneBot()) {
                openBotTokenSettingsSheet();
            } else {
                showBotSwitcherPopup(v);
            }
        };
        View subView = simpleActionBar.getSubtitleTextView();
        if (subView != null) {
            subView.setOnClickListener(switcherClick);
        }
        View titleView = simpleActionBar.getTitleTextView();
        if (titleView != null) {
            titleView.setOnClickListener(switcherClick);
        }
    }

    private void openBotTokenSettingsSheet() {
        MirrlyBotTokenSettingsSheet.show(
                this,
                channelId,
                draft.channelTitle,
                draft.channelUsername,
                draft.standaloneBotId,
                newBotId -> {
                    draft.botAccountId = MirrlyBotPostModels.BOT_ACCOUNT_STANDALONE;
                    draft.standaloneBotId = newBotId;
                    if (simpleActionBar != null) {
                        simpleActionBar.setSubtitleAnimated(buildBotSubtitle());
                    }
                    refreshBotStatusBar();
                    updateQueueBadge();
                }
        );
    }

    private void refreshBotStatusBar() {
        if (botSection == null || !draft.isStandaloneBot()) {
            return;
        }
        Theme.ResourcesProvider rp = getResourceProvider();
        int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueButton, rp);
        int textBlack = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, rp);
        int grayText = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, rp);
        int greenText = Theme.getColor(Theme.key_windowBackgroundWhiteGreenText, rp);
        int redText = Theme.getColor(Theme.key_text_RedRegular, rp);

        StandaloneBotSummary bot = draft.standaloneBotId > 0L
                ? MirrlyStandaloneBotStore.getInstance().getBotSummary(draft.standaloneBotId)
                : null;
        if (bot == null) {
            botSectionIcon.setColorFilter(new PorterDuffColorFilter(redText, PorterDuff.Mode.SRC_IN));
            botSectionTitleView.setText(LocaleController.getString(R.string.MirrlyBotPostConnectNeeded));
            botSectionTitleView.setTextColor(redText);
            botSectionSubView.setText(LocaleController.getString(R.string.MirrlyBotTokenStatusDirect));
            botSectionSubView.setTextColor(grayText);
        } else {
            boolean adminOk = bot.isVerifiedForChannel(channelId);
            botSectionIcon.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));
            botSectionTitleView.setText(bot.displayHandle());
            botSectionTitleView.setTextColor(textBlack);
            botSectionSubView.setText(LocaleController.getString(
                    adminOk ? R.string.MirrlyBotTokenStatusVerified : R.string.MirrlyBotTokenStatusDirect));
            botSectionSubView.setTextColor(adminOk ? greenText : grayText);
        }
    }

    private void showBotSwitcherPopup(@NonNull View anchor) {
        ItemOptions opts = ItemOptions.makeOptions(this, anchor);
        opts.setBlur(true);
        for (int i = 0; i < availableBotAccounts.size(); i++) {
            final int botAcc = availableBotAccounts.get(i);
            TLRPC.User u = UserConfig.getInstance(botAcc).getCurrentUser();
            String label = u != null && !TextUtils.isEmpty(u.username) ? ("@" + u.username) : ("Bot #" + botAcc);
            opts.addChecked(botAcc == draft.botAccountId, label, () -> {
                if (botAcc != draft.botAccountId) {
                    draft.botAccountId = botAcc;
                    simpleActionBar.setSubtitleAnimated(buildBotSubtitle());
                    bindBotSwitcherListeners();
                    updateQueueBadge();
                    if (getParentActivity() != null) {
                        rebuildPresetsStrip(getParentActivity(), getResourceProvider());
                    }
                }
            });
        }
        opts.show();
    }

    @NonNull
    private String buildBotSubtitle() {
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
            return LocaleController.getString(R.string.MirrlyBotPostStandaloneNoBot);
        }
        if (draft.botAccountId < 0) {
            return LocaleController.getString(R.string.MirrlyBotPostStandaloneNoBot);
        }
        TLRPC.User u = UserConfig.getInstance(draft.botAccountId).getCurrentUser();
        String handle = u != null && !TextUtils.isEmpty(u.username) ? u.username : ("bot" + draft.botAccountId);
        String base = LocaleController.formatString(R.string.MirrlyBotPostSendingAs, handle);
        if (!isEditMode && availableBotAccounts.size() > 1) {
            return base + " ▾";
        }
        return base;
    }

    private void updateQueueBadge() {
        if (queueBadgeView == null) {
            return;
        }
        ArrayList<ScheduledBotPost> posts = MirrlyBotPostStore.getScheduledPostsForChannelAcrossBots(channelId);
        int count = posts.size();
        queueBadgeView.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
        if (count > 0) {
            queueBadgeView.setText(String.valueOf(count), SharedConfig.animationsEnabled());
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (selectEmojiWindow != null) {
            selectEmojiWindow.dismiss();
            selectEmojiWindow = null;
        }
        if (!isEditMode && !skipDraftSaveOnExit) {
            syncTextAndEntitiesFromEditor();
            MirrlyBotPostStore.getInstance(draft.botAccountId).saveDraft(draft);
        }
    }

    @Override
    public void onFragmentDestroy() {
        if (selectEmojiWindow != null) {
            selectEmojiWindow.dismiss();
            selectEmojiWindow = null;
        }
        if (observerRegistered) {
            observerRegistered = false;
            NotificationCenter.getGlobalInstance().removeObserver(storeObserver, NotificationCenter.mirrlyBotPostStoreDidUpdate);
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                NotificationCenter.getInstance(a).removeObserver(storeObserver, NotificationCenter.mirrlyBotPostStoreDidUpdate);
            }
        }
        if (chatAttachAlert != null) {
            chatAttachAlert.dismiss();
            chatAttachAlert = null;
        }
        if (!isEditMode && !skipDraftSaveOnExit && captionEdit != null) {
            syncTextAndEntitiesFromEditor();
            if (draft.hasMedia() || !TextUtils.isEmpty(draft.text) || draft.getTotalButtonCount() > 0) {
                MirrlyBotPostStore.getInstance(draft.botAccountId).saveDraft(draft);
            }
        }
        super.onFragmentDestroy();
    }

    @Override
    public ArrayList<ThemeDescription> getThemeDescriptions() {
        ArrayList<ThemeDescription> list = new ArrayList<>();
        list.add(new ThemeDescription(rootLayout, ThemeDescription.FLAG_BACKGROUND, null, null, null, null, Theme.key_windowBackgroundGray));
        if (simpleActionBar != null) {
            list.add(new ThemeDescription(simpleActionBar, 0, null, null, null, () -> {
                if (simpleActionBar != null) {
                    simpleActionBar.updateColors();
                }
            }, Theme.key_windowBackgroundWhiteBlackText));
        }
        if (listView != null) {
            list.add(new ThemeDescription(listView, 0, new Class[]{View.class}, null, null, () -> {
                if (listView != null && listView.adapter != null) {
                    listView.adapter.update(false);
                }
            }, Theme.key_windowBackgroundWhite));
        }
        return list;
    }

    private static final class FlickerPillButtonView extends TextView {
        @Nullable
        private final CellFlickerDrawable flicker;
        private final Path clipPath = new Path();

        FlickerPillButtonView(@NonNull Context context, boolean drawFlicker) {
            super(context);
            if (drawFlicker) {
                flicker = new CellFlickerDrawable(34, 72, 140);
                flicker.drawFrame = false;
                flicker.repeatProgress = 3.2f;
                flicker.animationSpeedScale = 0.85f;
            } else {
                flicker = null;
            }
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (flicker != null) {
                flicker.setParentWidth(w);
                clipPath.rewind();
                AndroidUtilities.rectTmp.set(0, 0, w, h);
                clipPath.addRoundRect(AndroidUtilities.rectTmp, dp(9), dp(9), Path.Direction.CW);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (flicker != null && SharedConfig.animationsEnabled() && LiteMode.isEnabled(LiteMode.FLAG_PARTICLES)) {
                canvas.save();
                canvas.clipPath(clipPath);
                AndroidUtilities.rectTmp.set(0, 0, getWidth(), getHeight());
                flicker.draw(canvas, AndroidUtilities.rectTmp, dp(9), this);
                canvas.restore();
            }
        }
    }
}
