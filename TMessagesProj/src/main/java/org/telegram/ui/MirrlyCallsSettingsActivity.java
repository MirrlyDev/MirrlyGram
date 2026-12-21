package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.voip.CallAudioDevice;
import org.telegram.messenger.voip.Instance;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.SimpleActionBarMenu;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerItemsEnterAnimator;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.SlideChooseView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;
import org.telegram.ui.Components.ViewPagerFixed;
import org.telegram.ui.Components.WallpaperParallaxEffect;
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl;
import org.telegram.ui.Components.blur3.utils.Blur3Utils;
import org.telegram.ui.Components.voip.VoIPHelper;
import org.telegram.utils.glass.BaseFragmentSimpleGlass;
import org.telegram.utils.glass.GlassEngine;

import java.util.ArrayList;
import java.util.Locale;

import me.vkryl.core.reference.ReferenceList;

/**
 * Multi-tabbed Calls &amp; Voice settings screen focused on audio/video quality and call behavior.
 * MASQUE built-in VPN tunnel settings live in {@link MirrlyVpnSettingsActivity}.
 */
public class MirrlyCallsSettingsActivity extends BaseFragment
        implements NotificationCenter.NotificationCenterDelegate {

    public static final int TAB_MEDIA = 0;
    public static final int TAB_BEHAVIOR = 1;

    private static final int MENU_MORE = 1;
    private static final int ID_HERO = 1;
    private static final int ID_OPEN_VPN_SETTINGS = 30;
    private static final int ID_VPN_LINK_SHADOW = 31;

    // Tab 1 (Audio & Video) item IDs
    private static final int ID_AUDIO_QUALITY_SLIDE = 40;
    private static final int ID_AUDIO_CUSTOM_ROW = 41;
    private static final int ID_AUDIO_SHADOW = 42;
    private static final int ID_VIDEO_QUALITY_SLIDE = 43;
    private static final int ID_VIDEO_CUSTOM_ROW = 44;
    private static final int ID_VIDEO_SHADOW = 46;
    private static final int ID_CALL_NS = 61;
    private static final int ID_CALL_AEC = 62;
    private static final int ID_CALL_AGC = 63;
    private static final int ID_CALL_DISABLE_SYS_AUDIO = 65;
    private static final int ID_AUDIO_CAPS_SHADOW = 66;

    // Tab 2 (Network & Behavior) item IDs
    private static final int ID_STUN_ROW = 72;
    private static final int ID_TIMEOUT_BOOST_ROW = 74;
    private static final int ID_NETWORK_SHADOW = 75;
    private static final int ID_CONFIRM_MODE_ROW = 80;
    private static final int ID_CONFIRM_GROUP_TOGGLE = 81;
    private static final int ID_GROUP_START_MUTED = 82;
    private static final int ID_BEHAVIOR_SHADOW = 83;

    private final int initialTab;
    private ViewPagerFixed pager;
    private ViewPagerFixed.TabsView tabsView;
    private FrameLayout tabsContainer;
    private View listTopOverlay;
    private ActionBarMenuItem moreMenuItem;
    private final ReferenceList<TabListView> listViews = new ReferenceList<>();
    private WallpaperParallaxEffect parallaxEffect;

    private int insetTop;
    private int insetBottom;

    public MirrlyCallsSettingsActivity() {
        this(TAB_MEDIA);
    }

    public MirrlyCallsSettingsActivity(int initialTab) {
        super();
        this.initialTab = Math.max(TAB_MEDIA, Math.min(TAB_BEHAVIOR, initialTab));
    }

    @NonNull
    public static String getShortHubBadge() {
        MirrlyConfig.load();
        return "Opus " + MirrlyConfig.getCallAudioBitrateKbps() + "k";
    }

    @Override
    public boolean onFragmentCreate() {
        MirrlyConfig.load();
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyMasqueStateChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyCallSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        if (parallaxEffect != null) {
            parallaxEffect.setEnabled(false);
            parallaxEffect.setCallback(null);
        }
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyMasqueStateChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyCallSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        super.onFragmentDestroy();
    }

    @Override
    public void onResume() {
        super.onResume();
        updateParallaxState(true);
        updateAllTabAdapters(false);
    }

    @Override
    public void onPause() {
        super.onPause();
        updateParallaxState(false);
    }

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    protected boolean useFadeDrawableForActionBar() {
        return false;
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
    public View createView(Context context) {
        simpleActionBar.setBackButtonImage(R.drawable.ic_ab_back);
        simpleActionBar.setTitle(LocaleController.getString(R.string.MirrlyCallsTitle));
        simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                } else if (id == MENU_MORE) {
                    showOverflowMenu();
                }
            }
        });
        SimpleActionBarMenu menu = simpleActionBar.createMenu();
        moreMenuItem = menu.addItem(MENU_MORE, R.drawable.ic_ab_other, getResourceProvider());

        FrameLayout frameLayout = new FrameLayout(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                super.onMeasure(
                        MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(heightMeasureSpec), MeasureSpec.EXACTLY)
                );
            }

            @Override
            protected void dispatchDraw(Canvas canvas) {
                super.dispatchDraw(canvas);
                if (hasRunningHeroAnimationUnderTabs()
                        || (pager != null && (pager.checkTabsAnimationInProgress() || isPagerTranslating()))
                        || (tabsView != null && tabsView.isAnimatingIndicator())) {
                    glassEngine.invalidate();
                }
            }
        };
        ThemeBind.backgroundColor(frameLayout, Theme.key_windowBackgroundGray, getResourceProvider());

        parallaxEffect = new WallpaperParallaxEffect(context);
        parallaxEffect.setCallback((offsetX, offsetY, angle) -> applyHeroParallax(offsetX * 0.45f, offsetY * 0.45f));

        pager = new ViewPagerFixed(context);
        pager.setAdapter(new PageAdapter());
        if (initialTab != TAB_MEDIA) {
            pager.setPosition(initialTab);
        }

        tabsContainer = new FrameLayout(context);
        tabsView = pager.createTabsView(true, ViewPagerFixed.SELECTOR_TYPE_BUBBLE_STYLE);
        frameLayout.addView(pager, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.FILL));

        listTopOverlay = new View(context);
        frameLayout.addView(listTopOverlay, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 0, Gravity.TOP));
        ViewGroup.LayoutParams overlayLp = listTopOverlay.getLayoutParams();
        overlayLp.height = insetTop + ActionBar.getCurrentActionBarHeight() + dp(46);

        navigationBarFadeView = new View(context);
        navigationBarFadeView.setVisibility(insetBottom >= dp(40) ? View.VISIBLE : View.GONE);
        frameLayout.addView(navigationBarFadeView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, Math.max(0, insetBottom), Gravity.BOTTOM));

        tabsContainer.setTranslationY(BaseFragmentSimpleGlass.getPillGlassTop(insetTop) - dp(9.66f));
        tabsContainer.addView(tabsView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 36 + 6 + 6));
        tabsContainer.setPadding(dp(4), dp(4), dp(4), dp(4));
        tabsContainer.setBackground(getBaseSimpleGlass().factory
                .create(tabsContainer)
                .setColorProvider(BlurredBackgroundProviderImpl.simpleActionBar(resourceProvider))
                .setPadding(dp(9.66f))
                .setRadius(dp(18))
        );

        getBaseSimpleGlass().setViews(frameLayout, pager, simpleActionBar, resourceProvider);
        getBaseSimpleGlass().setCapture((canvas, position) -> {
            for (int a = 0, n = pager.getChildCount(); a < n; a++) {
                final View child = pager.getChildAt(a);
                if (child instanceof RecyclerListView) {
                    final RecyclerListView rv = (RecyclerListView) child;
                    Blur3Utils.captureRelativeParent(rv, canvas, position, rv, frameLayout);
                }
            }
        });
        getBaseSimpleGlass().setClipView(null);
        frameLayout.addView(tabsContainer, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP, -4, 0, -4, 0));
        Drawable topFadeDrawable = getBaseSimpleGlass().createActionBarFadeDrawable(listTopOverlay);
        if (topFadeDrawable instanceof org.telegram.utils.glass.fade.GlassFadeBlurredDrawable) {
            ((org.telegram.utils.glass.fade.GlassFadeBlurredDrawable) topFadeDrawable).setOverlayAlpha(105);
        }
        listTopOverlay.setBackground(topFadeDrawable);
        navigationBarFadeView.setBackground(getBaseSimpleGlass().createNavigationBarFadeDrawable(navigationBarFadeView));
        simpleActionBar.setBackground(null);

        return fragmentView = frameLayout;
    }

    private boolean isPagerTranslating() {
        if (pager == null) {
            return false;
        }
        View[] pages = pager.getViewPages();
        if (pages == null) {
            return false;
        }
        if (pages.length > 1 && pages[1] != null && pages[1].getVisibility() == View.VISIBLE) {
            return true;
        }
        return pages.length > 0 && pages[0] != null && pages[0].getTranslationX() != 0f;
    }

    private boolean hasRunningHeroAnimationUnderTabs() {
        if (isPaused || pager == null || !GlassEngine.getCurrentGlassSettings().isBlurEnabled) {
            return false;
        }
        int pagerW = pager.getWidth();
        if (pagerW <= 0) {
            return false;
        }
        float topGlassBottom = Math.max(
                tabsContainer != null ? tabsContainer.getY() + tabsContainer.getHeight() : 0f,
                listTopOverlay != null ? listTopOverlay.getHeight() : 0f
        );
        if (topGlassBottom <= 0f) {
            return false;
        }
        for (int a = 0, n = pager.getChildCount(); a < n; a++) {
            View page = pager.getChildAt(a);
            if (!(page instanceof TabListView) || page.getVisibility() != View.VISIBLE) {
                continue;
            }
            float pageLeft = page.getX();
            if (pageLeft >= pagerW || pageLeft + page.getWidth() <= 0f) {
                continue;
            }
            TabListView lv = (TabListView) page;
            for (int i = 0, count = lv.getChildCount(); i < count; i++) {
                View child = lv.getChildAt(i);
                if (child instanceof MirrlyUiKit.HeroCardView) {
                    MirrlyUiKit.HeroCardView hero = (MirrlyUiKit.HeroCardView) child;
                    if (!hero.isIdleAnimationRunning()) {
                        continue;
                    }
                    float heroTop = lv.getY() + hero.getY();
                    float heroBottom = heroTop + hero.getHeight();
                    if (heroBottom > 0f && heroTop < topGlassBottom) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void updateParallaxState(boolean active) {
        if (parallaxEffect == null) {
            return;
        }
        boolean enable = active
                && !finishing
                && SharedConfig.animationsEnabled()
                && LiteMode.isEnabled(LiteMode.FLAG_PARTICLES);
        parallaxEffect.setEnabled(enable);
    }

    private void applyHeroParallax(float offsetX, float offsetY) {
        for (TabListView lv : listViews) {
            for (int i = 0, count = lv.getChildCount(); i < count; i++) {
                View child = lv.getChildAt(i);
                if (child instanceof MirrlyUiKit.HeroCardView) {
                    ((MirrlyUiKit.HeroCardView) child).setParallaxOffset(offsetX, offsetY);
                }
            }
        }
    }

    private boolean isTouchInsideInteractiveControl(@NonNull View root, @NonNull MotionEvent ev) {
        return findInteractiveChildAt(root, ev.getRawX(), ev.getRawY());
    }

    private boolean findInteractiveChildAt(@Nullable View view, float rawX, float rawY) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return false;
        }
        if (view instanceof SlideChooseView || view instanceof MirrlyUiKit.SegmentedCardCell) {
            int[] loc = new int[2];
            view.getLocationOnScreen(loc);
            return rawX >= loc[0] && rawX <= loc[0] + view.getWidth()
                    && rawY >= loc[1] && rawY <= loc[1] + view.getHeight();
        }
        if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for (int i = vg.getChildCount() - 1; i >= 0; i--) {
                if (findInteractiveChildAt(vg.getChildAt(i), rawX, rawY)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public boolean isSwipeBackEnabled(MotionEvent event) {
        if (event != null && event.getY() <= AndroidUtilities.statusBarHeight + ActionBar.getCurrentActionBarHeight() + dp(52)) {
            return true;
        }
        if (event != null && pager != null && isTouchInsideInteractiveControl(pager, event)) {
            return false;
        }
        return pager == null || pager.getCurrentPosition() == 0;
    }

    @Override
    public void onInsets(int left, int top, int right, int bottom) {
        this.insetTop = top;
        this.insetBottom = bottom;

        if (tabsContainer != null) {
            tabsContainer.setTranslationY(BaseFragmentSimpleGlass.getPillGlassTop(insetTop) - dp(9.66f));
        }
        if (listTopOverlay != null) {
            ViewGroup.LayoutParams lp = listTopOverlay.getLayoutParams();
            lp.height = insetTop + ActionBar.getCurrentActionBarHeight() + dp(46);
            listTopOverlay.requestLayout();
        }
        if (navigationBarFadeView != null) {
            ViewGroup.LayoutParams navLp = navigationBarFadeView.getLayoutParams();
            int nextVisibility = bottom >= dp(40) ? View.VISIBLE : View.GONE;
            if (navigationBarFadeView.getVisibility() != nextVisibility) {
                navigationBarFadeView.setVisibility(nextVisibility);
            }
            if (navLp != null && navLp.height != bottom) {
                navLp.height = bottom;
                navigationBarFadeView.requestLayout();
            }
        }
        for (TabListView lv : listViews) {
            lv.checkInsets();
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.didSetNewTheme) {
            for (TabListView lv : listViews) {
                if (lv.adapter != null) {
                    lv.adapter.updateWithoutNotify();
                }
                for (int i = 0; i < lv.getChildCount(); i++) {
                    View child = lv.getChildAt(i);
                    if (child instanceof Theme.Colorable) {
                        ((Theme.Colorable) child).updateColors();
                    }
                }
                lv.invalidate();
            }
            return;
        }
        if (id == NotificationCenter.mirrlyMasqueStateChanged
                || id == NotificationCenter.mirrlyCallSettingsChanged
                || id == NotificationCenter.proxySettingsChanged) {
            updateAllTabAdapters(true);
        }
    }

    private void updateAllTabAdapters(boolean animated) {
        for (TabListView lv : listViews) {
            if (lv.adapter != null) {
                lv.adapter.update(animated);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Overflow Menu & Reset
    // -------------------------------------------------------------------------

    private void showOverflowMenu() {
        View anchor = moreMenuItem != null ? moreMenuItem : simpleActionBar;
        ItemOptions options = ItemOptions.makeOptions(this, anchor);
        options.add(R.drawable.outline_shield_check, LocaleController.getString(R.string.MirrlyCallsOpenVpnLink), () ->
                presentFragment(new MirrlyVpnSettingsActivity()));
        options.add(R.drawable.msg_reset, LocaleController.getString(R.string.MirrlyCallsMenuReset), true, this::confirmResetAll);
        options.setBlur(true);
        options.show();
    }

    private void confirmResetAll() {
        MirrlyUiKit.confirmDangerAction(
                this,
                getResourceProvider(),
                LocaleController.getString(R.string.MirrlyCallsResetConfirmTitle),
                LocaleController.getString(R.string.MirrlyCallsResetConfirmMsg),
                LocaleController.getString(R.string.MirrlyCallsResetConfirmBtn),
                () -> {
                    MirrlyConfig.resetCallsToDefaults();
                    updateAllTabAdapters(true);
                    BulletinFactory.of(this)
                            .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyCallsResetDoneToast))
                            .show();
                }
        );
    }

    // -------------------------------------------------------------------------
    // ViewPager & Tab Lists
    // -------------------------------------------------------------------------

    private class PageAdapter extends ViewPagerFixed.Adapter {
        @Override
        public int getItemCount() {
            return 2;
        }

        @Override
        public int getItemViewType(int position) {
            return position;
        }

        @Override
        public View createView(int viewType) {
            TabListView listView = new TabListView(getContext(), viewType);
            listViews.add(listView);
            return listView;
        }

        @Override
        public void bindView(View view, int position, int viewType) {
            ((TabListView) view).checkInsets();
        }

        @Override
        public String getItemTitle(int position) {
            if (position == TAB_BEHAVIOR) {
                return LocaleController.getString(R.string.MirrlyCallsTabBehavior);
            }
            return LocaleController.getString(R.string.MirrlyCallsTabMedia);
        }
    }

    private class TabListView extends UniversalRecyclerView implements MirrlyUiKit.HeroCardView.HostProvider {

        final int tabType;
        private final RecyclerItemsEnterAnimator enterAnimator;
        private boolean enterAnimated = false;

        TabListView(Context context, int tabType) {
            super(
                    context,
                    currentAccount,
                    classGuid,
                    false,
                    (items, adapter) -> fillItemsForTab(tabType, items),
                    null,
                    null,
                    resourceProvider
            );
            this.tabType = tabType;
            setCaptureSectionsDecoratorAllowed(true);
            adapter.setApplyBackground(false);
            setSections();
            setSectionsDrawBackground(true);
            setClipToPadding(false);
            glassEngine.addScrolledView(this);

            DefaultItemAnimator animator = new DefaultItemAnimator();
            animator.setSupportsChangeAnimations(false);
            animator.setDelayAnimations(false);
            animator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            animator.setDurations(260);
            setItemAnimator(animator);

            enterAnimator = new RecyclerItemsEnterAnimator(this, true);

            addOnScrollListener(new RecyclerView.OnScrollListener() {
                @Override
                public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                    if (Math.abs(dy) < dp(5)) {
                        return;
                    }
                    for (int i = 0, count = getChildCount(); i < count; i++) {
                        View child = getChildAt(i);
                        if (child instanceof MirrlyUiKit.HeroCardView) {
                            ((MirrlyUiKit.HeroCardView) child).onListScrolled(dy);
                        }
                    }
                }
            });

            addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
                @Override
                public void onChildViewAttachedToWindow(@NonNull View view) {
                    if (view instanceof SlideChooseView || view instanceof MirrlyUiKit.SegmentedCardCell) {
                        MirrlyUiKit.attachDisallowInterceptTouch(view);
                    }
                }

                @Override
                public void onChildViewDetachedFromWindow(@NonNull View view) {
                }
            });

            setOnItemClickListener((view, position, x, y) -> {
                UItem item = adapter.getItem(position);
                if (item != null) {
                    onTabItemClick(this, item, view);
                }
            });
            setOnItemLongClickListener((view, position, x, y) -> {
                UItem item = adapter.getItem(position);
                return item != null && onTabItemLongClick(this, item, view);
            });
            checkInsets();
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (!enterAnimated && SharedConfig.animationsEnabled()) {
                enterAnimated = true;
                enterAnimator.showItemsAnimated(0);
            }
        }

        void checkInsets() {
            BaseFragmentSimpleGlass.setListViewParams(
                    this,
                    insetTop,
                    insetBottom,
                    ActionBar.getCurrentActionBarHeight() + dp(46),
                    0
            );
        }

        @Nullable
        @Override
        public BaseFragment getMirrlyHeroHost() {
            return MirrlyCallsSettingsActivity.this;
        }
    }

    // -------------------------------------------------------------------------
    // Tab Content Builders
    // -------------------------------------------------------------------------

    private void fillItemsForTab(int tabType, ArrayList<UItem> items) {
        if (tabType == TAB_BEHAVIOR) {
            fillBehaviorTab(items);
        } else {
            fillMediaTab(items);
        }
    }

    private void fillMediaTab(ArrayList<UItem> items) {
        int opusKbps = MirrlyConfig.getCallAudioBitrateKbps();
        int videoKbps = MirrlyConfig.getCallVideoBitrateKbps();
        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                        R.raw.utyan_call,
                        false,
                        LocaleController.getString(R.string.MirrlyCallsTitle),
                        new CharSequence[]{
                                "Opus " + opusKbps + " kbps · WebRTC " + videoKbps + " kbps",
                                CallAudioDevice.getModeName(currentAccount)
                        },
                        "Opus " + opusKbps + "k"
                )
        ));

        // 1. Voice Bitrate (Opus)
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyCallsAudioQualityHeader)));
        String[] audioLabels = new String[]{
                LocaleController.getString(R.string.MirrlyCallsAudioQ0),
                LocaleController.getString(R.string.MirrlyCallsAudioQ1),
                LocaleController.getString(R.string.MirrlyCallsAudioQ2),
                LocaleController.getString(R.string.MirrlyCallsAudioQ3)
        };
        items.add(makeSlideItem(
                ID_AUDIO_QUALITY_SLIDE,
                audioLabels,
                MirrlyConfig.getCallAudioQuality(),
                pos -> {
                    MirrlyConfig.setCallAudioCustomKbps(0);
                    MirrlyConfig.setCallAudioQuality(pos);
                    updateAllTabAdapters(true);
                }
        ));
        int customAudio = MirrlyConfig.getCallAudioCustomKbps();
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_AUDIO_CUSTOM_ROW,
                LocaleController.getString(R.string.MirrlyCallsCustomKbpsRow),
                customAudio > 0
                        ? LocaleController.formatString(R.string.MirrlyCallsCustomKbpsValue, customAudio)
                        : LocaleController.formatString(R.string.MirrlyCallsCustomKbpsOff, MirrlyConfig.getCallAudioBitrateKbps())
        ));
        items.add(UItem.asShadow(ID_AUDIO_SHADOW, LocaleController.getString(R.string.MirrlyCallsAudioQualityHint)));

        // 2. Video & Screen Bitrate
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyCallsVideoQualityHeader)));
        String[] videoLabels = new String[]{
                LocaleController.getString(R.string.MirrlyCallsVideoQ0),
                LocaleController.getString(R.string.MirrlyCallsVideoQ1),
                LocaleController.getString(R.string.MirrlyCallsVideoQ2)
        };
        items.add(makeSlideItem(
                ID_VIDEO_QUALITY_SLIDE,
                videoLabels,
                MirrlyConfig.getCallVideoQuality(),
                pos -> {
                    MirrlyConfig.setCallVideoCustomKbps(0);
                    MirrlyConfig.setCallVideoQuality(pos);
                    updateAllTabAdapters(true);
                }
        ));
        int customVideo = MirrlyConfig.getCallVideoCustomKbps();
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_VIDEO_CUSTOM_ROW,
                LocaleController.getString(R.string.MirrlyCallsVideoCustomKbpsRow),
                customVideo > 0
                        ? LocaleController.formatString(R.string.MirrlyCallsVideoCustomKbpsValue, customVideo)
                        : LocaleController.formatString(R.string.MirrlyCallsVideoCustomKbpsOff, MirrlyConfig.getCallVideoBitrateKbps())
        ));
        items.add(UItem.asShadow(ID_VIDEO_SHADOW, LocaleController.getString(R.string.MirrlyCallsVideoQualityHint)));

        // 3. Microphone DSP
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyCallsDspHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_CALL_NS,
                LocaleController.getString(R.string.MirrlyCallsNsToggle),
                MirrlyConfig.isCallNoiseSuppressionEnabled()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_CALL_AEC,
                LocaleController.getString(R.string.MirrlyCallsAecToggle),
                MirrlyConfig.isCallEchoCancellationEnabled()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_CALL_AGC,
                LocaleController.getString(R.string.MirrlyCallsAgcToggle),
                MirrlyConfig.isCallAutoGainControlEnabled()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_CALL_DISABLE_SYS_AUDIO,
                LocaleController.getString(R.string.MirrlyCallsDisableSysAudioToggle),
                SharedConfig.disableVoiceAudioEffects
        ));
        items.add(UItem.asShadow(
                ID_AUDIO_CAPS_SHADOW,
                buildHardwareCapsSummary() + "\n" + LocaleController.getString(R.string.MirrlyCallsDspMediaHint)
        ));
    }

    private void fillBehaviorTab(ArrayList<UItem> items) {
        // 0. Link to Built-in VPN (MASQUE)
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_OPEN_VPN_SETTINGS,
                R.drawable.outline_shield_check,
                LocaleController.getString(R.string.MirrlyCallsOpenVpnLink),
                MirrlyVpnSettingsActivity.formatNetworkRowStatusBadge(),
                LocaleController.getString(R.string.MirrlyCallsOpenVpnLinkSub)
        ).accent());
        items.add(UItem.asShadow(ID_VPN_LINK_SHADOW, null));

        // 1. ICE & Transport Policy
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyCallsNetworkHeader)));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_STUN_ROW,
                LocaleController.getString(R.string.MirrlyCallsStunRow),
                getStunLabel(MirrlyConfig.getCallStunMarkingMode())
        ));
        int boostSec = MirrlyConfig.getCallTimeoutBoostSec();
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_TIMEOUT_BOOST_ROW,
                LocaleController.getString(R.string.MirrlyCallsTimeoutBoostRow),
                boostSec <= 0
                        ? LocaleController.getString(R.string.MirrlyCallsTimeoutBoostOff)
                        : LocaleController.formatString(R.string.MirrlyCallsTimeoutBoostFormat, boostSec)
        ));
        items.add(UItem.asShadow(ID_NETWORK_SHADOW, LocaleController.getString(R.string.MirrlyCallsNetworkHint)));

        // 2. Call Confirmation & Join Behavior
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyCallsBehaviorHeader)));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_CONFIRM_MODE_ROW,
                LocaleController.getString(R.string.MirrlyCallsConfirmModeRow),
                getConfirmModeLabel(MirrlyConfig.getCallConfirmMode())
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_CONFIRM_GROUP_TOGGLE,
                LocaleController.getString(R.string.MirrlyCallsConfirmGroupToggle),
                MirrlyConfig.isCallConfirmGroupEnabled()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_GROUP_START_MUTED,
                LocaleController.getString(R.string.MirrlyCallsGroupStartMutedToggle),
                MirrlyConfig.isCallGroupStartMutedEnabled()
        ));
        items.add(UItem.asShadow(ID_BEHAVIOR_SHADOW, LocaleController.getString(R.string.MirrlyCallsBehaviorHint)));
    }

    private static UItem makeSlideItem(int id, String[] choices, int chosen, Utilities.Callback<Integer> callback) {
        UItem item = UItem.asSlideView(choices, chosen, callback);
        item.id = id;
        return item;
    }

    // -------------------------------------------------------------------------
    // Click & Long Click Handling
    // -------------------------------------------------------------------------

    private void onTabItemClick(@NonNull TabListView lv, @NonNull UItem item, @Nullable View view) {
        switch (item.id) {
            case ID_OPEN_VPN_SETTINGS:
                presentFragment(new MirrlyVpnSettingsActivity());
                break;

            case ID_HERO:
                showOverflowMenu();
                break;

            case ID_AUDIO_CUSTOM_ROW:
                MirrlyCallsSheets.showBitrateSliderSheet(this, getResourceProvider(), false, () -> updateAllTabAdapters(true));
                break;

            case ID_VIDEO_CUSTOM_ROW:
                MirrlyCallsSheets.showBitrateSliderSheet(this, getResourceProvider(), true, () -> updateAllTabAdapters(true));
                break;

            case ID_CALL_NS:
                MirrlyConfig.setCallNoiseSuppressionEnabled(!MirrlyConfig.isCallNoiseSuppressionEnabled());
                updateAllTabAdapters(true);
                break;

            case ID_CALL_AEC:
                MirrlyConfig.setCallEchoCancellationEnabled(!MirrlyConfig.isCallEchoCancellationEnabled());
                updateAllTabAdapters(true);
                break;

            case ID_CALL_AGC:
                MirrlyConfig.setCallAutoGainControlEnabled(!MirrlyConfig.isCallAutoGainControlEnabled());
                updateAllTabAdapters(true);
                break;

            case ID_CALL_DISABLE_SYS_AUDIO:
                SharedConfig.toggleDisableVoiceAudioEffects();
                MirrlyConfig.postCallSettingsChanged();
                updateAllTabAdapters(true);
                break;

            case ID_STUN_ROW:
                showStunMenu(lv, view);
                break;

            case ID_TIMEOUT_BOOST_ROW:
                MirrlyCallsSheets.showTimeoutBoostSheet(this, getResourceProvider(), () -> updateAllTabAdapters(true));
                break;

            case ID_CONFIRM_MODE_ROW:
                showConfirmModeMenu(lv, view);
                break;

            case ID_CONFIRM_GROUP_TOGGLE:
                MirrlyConfig.setCallConfirmGroupEnabled(!MirrlyConfig.isCallConfirmGroupEnabled());
                updateAllTabAdapters(true);
                break;

            case ID_GROUP_START_MUTED:
                MirrlyConfig.setCallGroupStartMutedEnabled(!MirrlyConfig.isCallGroupStartMutedEnabled());
                updateAllTabAdapters(true);
                break;
        }
    }

    private boolean onTabItemLongClick(@NonNull TabListView lv, @NonNull UItem item, @Nullable View view) {
        if (item.id == ID_HERO) {
            showOverflowMenu();
            return true;
        }
        return false;
    }

    // -------------------------------------------------------------------------
    // Inline Frosted ItemOptions Menus
    // -------------------------------------------------------------------------

    private void showStunMenu(@NonNull TabListView lv, @Nullable View anchor) {
        if (anchor == null) return;
        int current = MirrlyConfig.getCallStunMarkingMode();
        ItemOptions options = makeRowOptions(lv, anchor);
        final int[] values = {
                MirrlyConfig.CALL_STUN_AUTO,
                MirrlyConfig.CALL_STUN_ON,
                MirrlyConfig.CALL_STUN_OFF
        };
        for (int val : values) {
            options.addChecked(current == val, getStunLabel(val), () -> {
                MirrlyConfig.setCallStunMarkingMode(val);
                updateAllTabAdapters(true);
            });
        }
        options.show();
    }

    private void showConfirmModeMenu(@NonNull TabListView lv, @Nullable View anchor) {
        if (anchor == null) return;
        int current = MirrlyConfig.getCallConfirmMode();
        ItemOptions options = makeRowOptions(lv, anchor);
        final int[] values = {
                MirrlyConfig.CALL_CONFIRM_OFF,
                MirrlyConfig.CALL_CONFIRM_ALL,
                MirrlyConfig.CALL_CONFIRM_VIDEO_ONLY
        };
        for (int val : values) {
            options.addChecked(current == val, getConfirmModeLabel(val), () -> {
                MirrlyConfig.setCallConfirmMode(val);
                updateAllTabAdapters(true);
            });
        }
        options.show();
    }

    @NonNull
    private ItemOptions makeRowOptions(@NonNull TabListView lv, @NonNull View anchor) {
        ItemOptions options = ItemOptions.makeOptions(this, anchor);
        options.setScrimViewBackground(lv.getClipBackground(anchor));
        return options;
    }

    // -------------------------------------------------------------------------
    // Formatting & Labels Helpers
    // -------------------------------------------------------------------------

    @NonNull
    private String buildHardwareCapsSummary() {
        boolean hwAec = false;
        boolean hwNs = false;
        try {
            hwAec = AcousticEchoCanceler.isAvailable();
        } catch (Throwable ignore) {
        }
        try {
            hwNs = NoiseSuppressor.isAvailable();
        } catch (Throwable ignore) {
        }
        String avail = LocaleController.getString(R.string.MirrlyCallsAvailable);
        String unavail = LocaleController.getString(R.string.MirrlyCallsUnavailable);
        String activeMode = CallAudioDevice.getModeName(currentAccount);
        return LocaleController.formatString(
                R.string.MirrlyCallsMediaAudioCapsText,
                hwAec ? avail : unavail,
                hwNs ? avail : unavail,
                activeMode
        );
    }

    @NonNull
    private static String getStunLabel(int mode) {
        if (mode == MirrlyConfig.CALL_STUN_ON) {
            return LocaleController.getString(R.string.MirrlyCallsStunOn);
        }
        if (mode == MirrlyConfig.CALL_STUN_OFF) {
            return LocaleController.getString(R.string.MirrlyCallsStunOff);
        }
        return LocaleController.getString(R.string.MirrlyCallsStunAuto);
    }

    @NonNull
    private static String getConfirmModeLabel(int mode) {
        if (mode == MirrlyConfig.CALL_CONFIRM_ALL) {
            return LocaleController.getString(R.string.MirrlyCallsConfirmAll);
        }
        if (mode == MirrlyConfig.CALL_CONFIRM_VIDEO_ONLY) {
            return LocaleController.getString(R.string.MirrlyCallsConfirmVideoOnly);
        }
        return LocaleController.getString(R.string.MirrlyCallsConfirmOff);
    }
}
