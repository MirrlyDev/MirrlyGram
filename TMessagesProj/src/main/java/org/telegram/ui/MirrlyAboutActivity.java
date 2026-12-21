package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.browser.Browser;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlyFeedbackHelper;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateManager;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateModels.ReleaseInfo;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.IconBackgroundColors;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Premium.StarParticlesView;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.RecyclerItemsEnterAnimator;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;
import org.telegram.ui.Components.ViewPagerFixed;
import org.telegram.ui.Components.WallpaperParallaxEffect;
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl;
import org.telegram.ui.Components.blur3.utils.Blur3Utils;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;
import org.telegram.utils.glass.BaseFragmentSimpleGlass;
import org.telegram.utils.glass.GlassEngine;

import java.util.ArrayList;
import java.util.HashSet;

import me.vkryl.core.reference.ReferenceList;

/**
 * Native Telegram-styled "About Mirrlygram" screen featuring glass pill tabs,
 * interactive 3D branded emblem with StarParticlesView, SuperRipple, CellFlickerDrawable,
 * WallpaperParallaxEffect, FireworksOverlay easter egg, and GNU GPLv3 licensing.
 */
public class MirrlyAboutActivity extends BaseFragment implements NotificationCenter.NotificationCenterDelegate {

    public static final int TAB_PROJECT = 0;
    public static final int TAB_PROJECTS = 1;
    public static final int TAB_SUPPORT = 2;

    private static final int ID_HERO = 1;
    private static final int ID_OPEN_ENGINE_SETTINGS = 3;
    private static final int ID_OPEN_CLIENT_REPO = 4;
    private static final int ID_OPEN_PROXY_REPO = 5;
    private static final int ID_OPEN_CHANNEL = 6;
    private static final int ID_DEV_INFO = 7;
    private static final int ID_OPEN_LICENSE = 8;
    private static final int ID_JUMP_SUPPORT = 9;
    private static final int ID_CHECK_UPDATES = 10;
    private static final int ID_AUTO_CHECK_UPDATES = 11;
    private static final int ID_OPEN_FEEDBACK = 12;
    private static final int ID_OPEN_ONBOARDING = 13;
    private static final int ID_LAST_CRASH_REPORT = 14;

    private static final int ID_DONATE_CLOUDTIPS = 21;
    private static final int ID_DONATE_YANDEX = 22;
    private static final int ID_DONATE_DALINK = 23;
    private static final int ID_DONATE_CRYPTO_TON = 24;
    private static final int ID_DONATE_CRYPTO_TRON = 25;
    private static final int ID_DONATE_CRYPTO_ETH = 26;

    private static final int ID_ECO_ZAPRET = 31;
    private static final int ID_ECO_PROXY = 32;
    private static final int ID_ECO_TGPROXY = 33;
    private static final int ID_ECO_MIRRLY = 34;
    private static final int ID_ECO_BENCH = 35;
    private static final int ID_ECO_ENGINE = 36;
    private static final int ID_ECO_PORTAL = 37;

    private static final String URL_MIRRLYDEV_PORTAL = "https://joycecurcirt539-dot.github.io/Mirrly-TG-Proxy-Web/";

    private static final String CRYPTO_ADDR_TON = "UQB7l819Ov3h35PGVn2O35xiDZhMSenXbTVyDFYmA22OOOiN";
    private static final String CRYPTO_ADDR_TRON = "TJM5rwzE3YDn6txr9mA85BkVpoaQ1gNHdX";
    private static final String CRYPTO_ADDR_ETH = "0x8b84c9364e9098EB001815ad6ccDcf0Ac336c2D6";

    private static final String URL_CLIENT_REPO = MirrlyFeedbackHelper.URL_CLIENT_REPO;
    private static final String URL_PROXY_REPO = MirrlyFeedbackHelper.URL_PROXY_REPO;
    private static final String URL_TG_CHANNEL = MirrlyFeedbackHelper.URL_TG_CHANNEL;
    private static final String URL_GITHUB_PROFILE = MirrlyFeedbackHelper.URL_GITHUB_PROFILE;
    private static final String URL_GPL_V3 = MirrlyFeedbackHelper.URL_GPL_V3;
    private static final String URL_CLOUDTIPS = "https://pay.cloudtips.ru/p/e8c24aee";
    private static final String URL_YANDEX_TIPS = "https://tips.yandex.ru/guest/payment/3754149";
    private static final String URL_DALINK = "https://dalink.to/cartneyzix";

    private enum DonationOption {
        CLOUDTIPS(
                ID_DONATE_CLOUDTIPS,
                0xFF5A8FE6,
                0xFF4277D4,
                R.drawable.mirrly_donate_cloudtips,
                R.string.MirrlyDonateCloudtipsTitle,
                R.string.MirrlyDonateCloudtipsDesc,
                URL_CLOUDTIPS,
                "pay.cloudtips.ru",
                "pay.cloudtips.ru/p/e8c24aee"
        ),
        YANDEX_TIPS(
                ID_DONATE_YANDEX,
                0xFFFCDA00,
                0xFFF2C600,
                R.drawable.mirrly_donate_yandex,
                R.string.MirrlyDonateYandexTitle,
                R.string.MirrlyDonateYandexDesc,
                URL_YANDEX_TIPS,
                "tips.yandex.ru",
                "tips.yandex.ru/guest/payment/3754149"
        ),
        DALINK(
                ID_DONATE_DALINK,
                0xFFFA9C05,
                0xFFE86A05,
                R.drawable.mirrly_donate_dalink,
                R.string.MirrlyDonateDalinkTitle,
                R.string.MirrlyDonateDalinkDesc,
                URL_DALINK,
                "dalink.to",
                "dalink.to/cartneyzix"
        );

        final int id;
        final int topColor;
        final int bottomColor;
        @DrawableRes final int iconRes;
        @StringRes final int titleRes;
        @StringRes final int descRes;
        final String url;
        final String shortDomain;
        final String displayUrl;

        DonationOption(
                int id,
                int topColor,
                int bottomColor,
                @DrawableRes int iconRes,
                @StringRes int titleRes,
                @StringRes int descRes,
                String url,
                String shortDomain,
                String displayUrl
        ) {
            this.id = id;
            this.topColor = topColor;
            this.bottomColor = bottomColor;
            this.iconRes = iconRes;
            this.titleRes = titleRes;
            this.descRes = descRes;
            this.url = url;
            this.shortDomain = shortDomain;
            this.displayUrl = displayUrl;
        }

        @Nullable
        static DonationOption byId(int id) {
            for (DonationOption option : values()) {
                if (option.id == id) {
                    return option;
                }
            }
            return null;
        }
    }

    private enum CryptoDonationOption {
        TON(
                ID_DONATE_CRYPTO_TON,
                0xFF0098EA,
                0xFF0077B6,
                R.drawable.mirrly_donate_ton,
                R.string.MirrlyDonateCryptoTonTitle,
                "TON",
                CRYPTO_ADDR_TON
        ),
        TRON(
                ID_DONATE_CRYPTO_TRON,
                0xFFEF233C,
                0xFFC1121F,
                R.drawable.mirrly_donate_tron,
                R.string.MirrlyDonateCryptoTronTitle,
                "TRC20",
                CRYPTO_ADDR_TRON
        ),
        ETH(
                ID_DONATE_CRYPTO_ETH,
                0xFF627EEA,
                0xFF475EC4,
                R.drawable.mirrly_donate_eth,
                R.string.MirrlyDonateCryptoEthTitle,
                "ERC20",
                CRYPTO_ADDR_ETH
        );

        final int id;
        final int topColor;
        final int bottomColor;
        @DrawableRes final int iconRes;
        @StringRes final int titleRes;
        final String networkBadge;
        final String address;

        CryptoDonationOption(
                int id,
                int topColor,
                int bottomColor,
                @DrawableRes int iconRes,
                @StringRes int titleRes,
                String networkBadge,
                String address
        ) {
            this.id = id;
            this.topColor = topColor;
            this.bottomColor = bottomColor;
            this.iconRes = iconRes;
            this.titleRes = titleRes;
            this.networkBadge = networkBadge;
            this.address = address;
        }

        String shortAddress() {
            if (address.length() <= 18) {
                return address;
            }
            return address.substring(0, 8) + "…" + address.substring(address.length() - 6);
        }

        @Nullable
        static CryptoDonationOption byId(int id) {
            for (CryptoDonationOption option : values()) {
                if (option.id == id) {
                    return option;
                }
            }
            return null;
        }
    }

    private enum EcosystemProject {
        ZAPRET(ID_ECO_ZAPRET, "Zapret Mirrly GUI", "Windows", 0xFF38BDF8, R.drawable.mirrly_app_zapret, R.string.MirrlyEcoDescZapret, "https://github.com/joycecurcirt539-dot/zapret-mirrly-gui/releases/latest", true),
        PROXY(ID_ECO_PROXY, "Mirrly Proxy", "Windows", 0xFF00C853, R.drawable.mirrly_app_proxy, R.string.MirrlyEcoDescProxy, "https://github.com/joycecurcirt539-dot/Mirrly-Proxy/releases/latest", true),
        TGPROXY(ID_ECO_TGPROXY, "Mirrly TG Proxy", "Android", 0xFF26A5E4, R.drawable.mirrly_app_tgproxy, R.string.MirrlyEcoDescTgProxy, "https://github.com/joycecurcirt539-dot/Mirrly-TG-Proxy/releases/latest", false),
        MIRRLY(ID_ECO_MIRRLY, "Mirrly", "Windows", 0xFF60A5FA, R.drawable.mirrly_app_mirrly, R.string.MirrlyEcoDescMirrly, "https://github.com/joycecurcirt539-dot/Mirrly/releases/latest", true),
        BENCH(ID_ECO_BENCH, "MirrlyBench", "Android · PC", 0xFFF59E0B, R.drawable.mirrly_app_bench, R.string.MirrlyEcoDescBench, "https://github.com/joycecurcirt539-dot/MirrlyBench/releases/latest", true),
        ENGINE(ID_ECO_ENGINE, "mirrlyengine", "Rust · 5 OS", 0xFFDEA584, R.drawable.mirrly_app_engine, R.string.MirrlyEcoDescEngine, "https://github.com/joycecurcirt539-dot/mirrlyengine", false);

        final int id;
        final String title;
        final String platform;
        final int accentColor;
        @DrawableRes final int iconRes;
        @StringRes final int descRes;
        final String url;
        final boolean highlightSendToPc;

        EcosystemProject(int id, String title, String platform, int accentColor, @DrawableRes int iconRes, @StringRes int descRes, String url, boolean highlightSendToPc) {
            this.id = id;
            this.title = title;
            this.platform = platform;
            this.accentColor = accentColor;
            this.iconRes = iconRes;
            this.descRes = descRes;
            this.url = url;
            this.highlightSendToPc = highlightSendToPc;
        }

        @Nullable
        static EcosystemProject byId(int id) {
            for (EcosystemProject p : values()) {
                if (p.id == id) {
                    return p;
                }
            }
            return null;
        }
    }

    private final int initialTab;
    private boolean autoTriggerUpdateCheck;
    private ViewPagerFixed pager;
    private ViewPagerFixed.TabsView tabsView;
    private FrameLayout tabsContainer;
    private View listTopOverlay;
    private final ReferenceList<TabListView> listViews = new ReferenceList<>();
    private WallpaperParallaxEffect parallaxEffect;

    private int insetTop;
    private int insetBottom;

    public MirrlyAboutActivity() {
        this(TAB_PROJECT);
    }

    public MirrlyAboutActivity(int initialTab) {
        this(initialTab, false);
    }

    public MirrlyAboutActivity(int initialTab, boolean autoTriggerUpdateCheck) {
        super();
        if (initialTab == TAB_SUPPORT || initialTab == TAB_PROJECTS) {
            this.initialTab = initialTab;
        } else {
            this.initialTab = TAB_PROJECT;
        }
        this.autoTriggerUpdateCheck = autoTriggerUpdateCheck;
    }

    @Override
    public boolean onFragmentCreate() {
        MirrlyConfig.load();
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyUpdateStateChanged);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        if (parallaxEffect != null) {
            parallaxEffect.setEnabled(false);
            parallaxEffect.setCallback(null);
        }
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyUpdateStateChanged);
        super.onFragmentDestroy();
    }

    @Override
    public void onResume() {
        super.onResume();
        updateParallaxState(true);
        if (autoTriggerUpdateCheck) {
            autoTriggerUpdateCheck = false;
            AndroidUtilities.runOnUIThread(this::triggerUpdateCheck, 200);
        }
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
    public View createView(Context context) {
        simpleActionBar.setBackButtonImage(R.drawable.ic_ab_back);
        simpleActionBar.setTitle(LocaleController.getString(R.string.MirrlyAboutTitle));
        simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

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
        if (initialTab != TAB_PROJECT) {
            pager.setPosition(initialTab);
        }

        tabsContainer = new FrameLayout(context);
        tabsView = pager.createTabsView(true, ViewPagerFixed.SELECTOR_TYPE_BUBBLE_STYLE);
        frameLayout.addView(pager, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.FILL));

        listTopOverlay = new View(context);
        frameLayout.addView(listTopOverlay, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 0, Gravity.TOP));
        ViewGroup.LayoutParams overlayLp = listTopOverlay.getLayoutParams();
        overlayLp.height = insetTop + ActionBar.getCurrentActionBarHeight() + dp(44);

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
        android.graphics.drawable.Drawable topFadeDrawable = getBaseSimpleGlass().createActionBarFadeDrawable(listTopOverlay);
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

    @Override
    public boolean isSwipeBackEnabled(MotionEvent event) {
        if (event != null && event.getY() <= ActionBar.getCurrentActionBarHeight() + dp(48)) {
            return true;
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
            lp.height = insetTop + ActionBar.getCurrentActionBarHeight() + dp(44);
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
        if (id == NotificationCenter.proxySettingsChanged || id == NotificationCenter.mirrlyUpdateStateChanged) {
            for (TabListView lv : listViews) {
                if (lv.adapter != null) {
                    lv.adapter.update(true);
                }
            }
        } else if (id == NotificationCenter.didSetNewTheme) {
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
        }
    }

    private class PageAdapter extends ViewPagerFixed.Adapter {
        @Override
        public int getItemCount() {
            return 3;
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
            if (position == TAB_PROJECTS) {
                return LocaleController.getString(R.string.MirrlyAboutTabProjects);
            }
            if (position == TAB_SUPPORT) {
                return LocaleController.getString(R.string.MirrlyAboutTabSupport);
            }
            return LocaleController.getString(R.string.MirrlyAboutTabProject);
        }
    }

    private class TabListView extends UniversalRecyclerView implements MirrlyUiKit.HeroCardView.HostProvider {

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
            setCaptureSectionsDecoratorAllowed(true);
            adapter.setApplyBackground(false);
            setSections();
            setSectionsDrawBackground(true);
            setClipToPadding(false);
            if (getItemAnimator() instanceof DefaultItemAnimator) {
                DefaultItemAnimator anim = (DefaultItemAnimator) getItemAnimator();
                anim.setDurations(350);
                anim.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
                anim.setDelayAnimations(false);
                anim.setSupportsChangeAnimations(false);
            }
            glassEngine.addScrolledView(this);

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
                    ActionBar.getCurrentActionBarHeight() + dp(42),
                    0
            );
        }

        @Nullable
        @Override
        public BaseFragment getMirrlyHeroHost() {
            return MirrlyAboutActivity.this;
        }
    }

    private void fillItemsForTab(int tabType, ArrayList<UItem> items) {
        if (tabType == TAB_SUPPORT) {
            fillSupportItems(items);
        } else if (tabType == TAB_PROJECTS) {
            fillProjectsItems(items);
        } else {
            fillProjectItems(items);
        }
    }

    private void fillProjectsItems(ArrayList<UItem> items) {
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyEcoSectionPc)));
        items.add(EcosystemProjectCell.Factory.of(EcosystemProject.ZAPRET, true));
        items.add(EcosystemProjectCell.Factory.of(EcosystemProject.PROXY, false));
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyEcoSectionAndroid)));
        items.add(EcosystemProjectCell.Factory.of(EcosystemProject.TGPROXY, false));
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyEcoSectionTools)));
        items.add(EcosystemProjectCell.Factory.of(EcosystemProject.MIRRLY, true));
        items.add(EcosystemProjectCell.Factory.of(EcosystemProject.BENCH, true));
        items.add(EcosystemProjectCell.Factory.of(EcosystemProject.ENGINE, false));
        items.add(UItem.asShadow(null));

        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_ECO_PORTAL,
                0xFF0EA5E9,
                0xFF0284C7,
                R.drawable.msg_openin,
                LocaleController.getString(R.string.MirrlyEcoPortalTitle),
                LocaleController.getString(R.string.MirrlyEcoPortalSub),
                "Web"
        ));
        items.add(UItem.asShadow(null));
    }

    private void fillProjectItems(ArrayList<UItem> items) {
        MirrlyUiKit.EngineSnapshot snapshot = MirrlyUiKit.EngineSnapshot.capture();
        String versionLine = MirrlyUiKit.formatClientVersion();
        CharSequence[] heroSubtitles = new CharSequence[]{
                versionLine + " • " + LocaleController.getString(R.string.MirrlyAboutHeroSubtitle),
                snapshot.getHeroEngineLine(),
                "GNU GPLv3 • MirrlyDev (R1Xern)"
        };

        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_BRAND,
                        0,
                        false,
                        LocaleController.getString(R.string.AppName),
                        heroSubtitles,
                        "Mirrlygram • GNU GPLv3"
                )
        ));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyAboutClientHeader)));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_OPEN_ENGINE_SETTINGS,
                0xFF8A68F7,
                0xFF5B4CE6,
                R.drawable.mirrly_about_settings,
                LocaleController.getString(R.string.MirrlyAboutOpenEngineSettings),
                LocaleController.getString(R.string.MirrlyAboutOpenEngineSettingsSub),
                snapshot.getShortBadge()
        ));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_OPEN_CLIENT_REPO,
                IconBackgroundColors.BLUE_DEEP.top,
                IconBackgroundColors.BLUE_DEEP.bottom,
                R.drawable.mirrly_about_source,
                LocaleController.getString(R.string.MirrlyAboutClientRepoTitle),
                LocaleController.getString(R.string.MirrlyAboutClientRepoSub),
                "GitHub"
        ));
        MirrlyUpdateManager updateManager = MirrlyUpdateManager.getInstance();
        ReleaseInfo cachedUpdate = updateManager.getCachedReleaseInfo();
        String updateBadge;
        if (updateManager.isChecking()) {
            updateBadge = LocaleController.getString(R.string.MirrlyUpdateCheckingBadge);
        } else if (cachedUpdate != null && cachedUpdate.isUpdateAvailable) {
            updateBadge = LocaleController.formatString(R.string.MirrlyUpdateRowAvailableBadge, cachedUpdate.versionName);
        } else {
            updateBadge = MirrlyUpdateManager.getCurrentVersionName(getParentActivity());
        }
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_CHECK_UPDATES,
                IconBackgroundColors.BLUE.top,
                IconBackgroundColors.BLUE.bottom,
                R.drawable.msg_retry,
                LocaleController.getString(R.string.MirrlyUpdateRowTitle),
                LocaleController.getString(R.string.MirrlyUpdateRowSub),
                updateBadge
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_AUTO_CHECK_UPDATES,
                R.drawable.mirrly_about_autoupdate,
                LocaleController.getString(R.string.MirrlyUpdateAutoCheck),
                MirrlyConfig.isAutoCheckUpdates()
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyAboutClientDesc)));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyAboutProxyHeader)));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_OPEN_PROXY_REPO,
                IconBackgroundColors.CYAN.top,
                IconBackgroundColors.CYAN.bottom,
                R.drawable.mirrly_about_proxy,
                LocaleController.getString(R.string.MirrlyAboutProxyRepoTitle),
                LocaleController.getString(R.string.MirrlyAboutProxyRepoSub),
                "GitHub"
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyAboutProxyDesc)));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyAboutDevHeader)));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_OPEN_CHANNEL,
                IconBackgroundColors.BLUE_LIGHT.top,
                IconBackgroundColors.BLUE_LIGHT.bottom,
                R.drawable.mirrly_about_channel,
                LocaleController.getString(R.string.MirrlyAboutChannelTitle),
                LocaleController.getString(R.string.MirrlyAboutChannelSub),
                "@WhyOKyHb"
        ));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_DEV_INFO,
                0xFF5E6E7E,
                0xFF3E4C5A,
                R.drawable.mirrly_about_github,
                LocaleController.getString(R.string.MirrlyAboutDevTitle),
                LocaleController.getString(R.string.MirrlyAboutDevSub),
                "GitHub"
        ));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_OPEN_LICENSE,
                IconBackgroundColors.GREEN.top,
                IconBackgroundColors.GREEN.bottom,
                R.drawable.mirrly_about_license,
                LocaleController.getString(R.string.MirrlyAboutLicenseTitle),
                LocaleController.getString(R.string.MirrlyAboutLicenseSub),
                "GPLv3"
        ));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_JUMP_SUPPORT,
                IconBackgroundColors.RED.top,
                IconBackgroundColors.RED.bottom,
                R.drawable.mirrly_about_support,
                LocaleController.getString(R.string.MirrlyAboutSupportJumpTitle),
                LocaleController.getString(R.string.MirrlyAboutSupportJumpSub)
        ));
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_OPEN_FEEDBACK,
                0xFFEF5350,
                0xFFD32F2F,
                R.drawable.mirrly_settings_bug,
                LocaleController.getString(R.string.MirrlyHubFeedbackTitle),
                LocaleController.getString(R.string.MirrlyAboutFeedbackSub),
                "GitHub"
        ));
        org.telegram.messenger.mirrly.crash.MirrlyCrashReport lastCrash =
                org.telegram.messenger.mirrly.crash.MirrlyCrashReportManager.getLastCrash(getParentActivity());
        if (lastCrash != null) {
            items.add(SettingsActivity.SettingCell.Factory.of(
                    ID_LAST_CRASH_REPORT,
                    0xFFFF7043,
                    0xFFE64A19,
                    R.drawable.mirrly_settings_bug,
                    LocaleController.getString(R.string.MirrlyCrashLastReportTitle),
                    lastCrash.getShortExceptionClass(),
                    "Log"
            ));
        }
        items.add(SettingsActivity.SettingCell.Factory.of(
                ID_OPEN_ONBOARDING,
                0xFF22B573,
                0xFF148554,
                R.drawable.outline_question_mark,
                LocaleController.getString(R.string.MirrlyHubOnboardingTitle),
                LocaleController.getString(R.string.MirrlyAboutGuideSub)
        ));

        items.add(UItem.asCenterShadow(LocaleController.getString(R.string.MirrlyAboutVersionFooter)));
    }

    private void fillSupportItems(ArrayList<UItem> items) {
        CharSequence[] supportSubtitles = new CharSequence[]{
                LocaleController.getString(R.string.MirrlyAboutSupportHeroSub),
                LocaleController.getString(R.string.MirrlyAboutSupportCycle1),
                LocaleController.getString(R.string.MirrlyAboutSupportCycle2)
        };

        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_BRAND_GLITTER,
                        R.drawable.mirrly_support_emblem,
                        true,
                        LocaleController.getString(R.string.MirrlyAboutSupportHeroTitle),
                        supportSubtitles,
                        "Mirrlygram • GNU GPLv3"
                )
        ));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyAboutDonateMethodsHeader)));
        DonationOption[] options = DonationOption.values();
        for (int i = 0; i < options.length; i++) {
            DonationOption option = options[i];
            items.add(DonationMethodCell.Factory.of(
                    option.id,
                    option.topColor,
                    option.bottomColor,
                    option.iconRes,
                    LocaleController.getString(option.titleRes),
                    LocaleController.getString(option.descRes),
                    option.shortDomain,
                    i < options.length - 1
            ));
        }

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyAboutDonateCryptoHeader)));
        CryptoDonationOption[] cryptoOptions = CryptoDonationOption.values();
        for (int i = 0; i < cryptoOptions.length; i++) {
            CryptoDonationOption crypto = cryptoOptions[i];
            items.add(DonationMethodCell.Factory.of(
                    crypto.id,
                    crypto.topColor,
                    crypto.bottomColor,
                    crypto.iconRes,
                    LocaleController.getString(crypto.titleRes),
                    crypto.shortAddress(),
                    crypto.networkBadge,
                    i < cryptoOptions.length - 1
            ));
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyAboutSupportDesc)));
    }

    private void onTabItemClick(TabListView listView, UItem item, View view) {
        if (item.id == ID_OPEN_ENGINE_SETTINGS) {
            presentFragment(new MirrlyGramSettingsActivity());
            return;
        }
        if (item.id == ID_CHECK_UPDATES) {
            triggerUpdateCheck();
            return;
        }
        if (item.id == ID_AUTO_CHECK_UPDATES) {
            boolean next = !MirrlyConfig.isAutoCheckUpdates();
            MirrlyConfig.setAutoCheckUpdates(next);
            if (view instanceof MirrlyUiKit.IconSwitchCell) {
                ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
            }
            if (listView != null && listView.adapter != null) {
                listView.adapter.updateWithoutNotify();
            }
            MirrlyUpdateManager.getInstance().onAutoCheckSettingToggled(getParentActivity(), next);
            return;
        }
        if (item.id == ID_JUMP_SUPPORT) {
            if (tabsView != null) {
                tabsView.scrollToTab(TAB_SUPPORT, TAB_SUPPORT);
            } else if (pager != null) {
                pager.setPosition(TAB_SUPPORT);
            }
            return;
        }
        if (item.id == ID_OPEN_LICENSE) {
            showLicenseSheet();
            return;
        }
        if (item.id == ID_OPEN_FEEDBACK) {
            MirrlyFeedbackSheet.show(this, MirrlyFeedbackHelper.TYPE_BUG);
            return;
        }
        if (item.id == ID_LAST_CRASH_REPORT) {
            org.telegram.messenger.mirrly.crash.MirrlyCrashReport lastCrash =
                    org.telegram.messenger.mirrly.crash.MirrlyCrashReportManager.getLastCrash(getParentActivity());
            if (lastCrash != null) {
                MirrlyCrashReportSheet.show(getParentActivity(), this, lastCrash, true, () -> {
                    for (TabListView lv : listViews) {
                        if (lv.adapter != null) {
                            lv.adapter.update(true);
                        }
                    }
                });
            }
            return;
        }
        if (item.id == ID_OPEN_ONBOARDING) {
            presentFragment(new MirrlyOnboardingActivity(false));
            return;
        }
        DonationOption donation = DonationOption.byId(item.id);
        if (donation != null) {
            showDonateMethodSheet(donation);
            return;
        }
        CryptoDonationOption crypto = CryptoDonationOption.byId(item.id);
        if (crypto != null) {
            showCryptoDonateSheet(crypto);
            return;
        }
        EcosystemProject eco = EcosystemProject.byId(item.id);
        if (eco != null) {
            showEcosystemProjectSheet(eco);
            return;
        }
        if (item.id == ID_ECO_PORTAL) {
            openExternalUrl(URL_MIRRLYDEV_PORTAL);
            return;
        }
        String url = resolveUrlById(item.id);
        if (!TextUtils.isEmpty(url)) {
            openExternalUrl(url);
        }
    }

    private boolean onTabItemLongClick(TabListView listView, UItem item, View view) {
        CryptoDonationOption crypto = CryptoDonationOption.byId(item.id);
        if (crypto != null) {
            ItemOptions.makeOptions(this, view)
                    .add(R.drawable.msg_copy, LocaleController.getString(R.string.MirrlyDonateCryptoCopyAddress), () -> copyCryptoAddressWithBulletin(crypto.address, null))
                    .add(R.drawable.msg_share, LocaleController.getString(R.string.MirrlyDonateCryptoShareAddress), () -> shareCryptoAddress(crypto))
                    .setScrimViewBackground(listView.getClipBackground(view))
                    .setBlur(true)
                    .show();
            return true;
        }
        EcosystemProject eco = EcosystemProject.byId(item.id);
        if (eco != null) {
            ItemOptions.makeOptions(this, view)
                    .add(R.drawable.msg_openin, LocaleController.getString(R.string.MirrlyEcoOpenRelease), () -> openExternalUrl(eco.url))
                    .add(R.drawable.msg_share, LocaleController.getString(R.string.MirrlyEcoSendToPc), () -> shareEcosystemProject(eco))
                    .add(R.drawable.msg_copy, LocaleController.getString(R.string.MirrlyAboutCopyLink), () -> copyUrlWithBulletin(eco.url, null))
                    .setScrimViewBackground(listView.getClipBackground(view))
                    .setBlur(true)
                    .show();
            return true;
        }
        String url = resolveUrlById(item.id);
        if (TextUtils.isEmpty(url)) {
            return false;
        }
        ItemOptions.makeOptions(this, view)
                .add(R.drawable.msg_openin, LocaleController.getString(R.string.MirrlyAboutOpenLink), () -> openExternalUrl(url))
                .add(R.drawable.msg_copy, LocaleController.getString(R.string.MirrlyAboutCopyLink), () -> copyUrlWithBulletin(url, null))
                .setScrimViewBackground(listView.getClipBackground(view))
                .setBlur(true)
                .show();
        return true;
    }

    @Nullable
    private static String resolveUrlById(int id) {
        DonationOption donation = DonationOption.byId(id);
        if (donation != null) {
            return donation.url;
        }
        switch (id) {
            case ID_OPEN_CLIENT_REPO:
                return URL_CLIENT_REPO;
            case ID_OPEN_FEEDBACK:
                return MirrlyFeedbackHelper.URL_ISSUES_CHOOSE;
            case ID_CHECK_UPDATES:
                return URL_CLIENT_REPO + "/releases";
            case ID_OPEN_PROXY_REPO:
                return URL_PROXY_REPO;
            case ID_OPEN_CHANNEL:
                return URL_TG_CHANNEL;
            case ID_DEV_INFO:
                return URL_GITHUB_PROFILE;
            case ID_OPEN_LICENSE:
                return URL_GPL_V3;
            default:
                return null;
        }
    }

    private void triggerUpdateCheck() {
        if (getParentActivity() == null) {
            return;
        }
        ReleaseInfo cached = MirrlyUpdateManager.getInstance().getCachedReleaseInfo();
        if (cached != null && cached.isUpdateAvailable) {
            MirrlyUpdateSheet.show(getParentActivity(), cached, resourceProvider);
            MirrlyUpdateManager.getInstance().checkForUpdates(getParentActivity(), true, null);
            return;
        }
        BulletinFactory.of(this).createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyUpdateCheckingToast)).show();
        MirrlyUpdateManager.getInstance().checkForUpdates(getParentActivity(), true, (success, info, errorMessage) -> {
            if (getParentActivity() == null || isFinishing() || getFragmentView() == null) {
                return;
            }
            if (success && info != null && info.isUpdateAvailable) {
                MirrlyUpdateSheet.show(getParentActivity(), info, resourceProvider);
            } else if (success) {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyUpdateLatestToast)).show();
            } else {
                String msg = !TextUtils.isEmpty(errorMessage) ? errorMessage : "";
                BulletinFactory.of(this).createSimpleBulletin(R.raw.error, LocaleController.formatString(R.string.MirrlyUpdateCheckFailedToast, msg)).show();
            }
        });
    }

    private void openExternalUrl(String url) {
        if (getParentActivity() == null || TextUtils.isEmpty(url)) {
            return;
        }
        Browser.openUrl(getParentActivity(), url);
    }

    private void copyUrlWithBulletin(String url, @Nullable BottomSheet sheet) {
        MirrlyUiKit.copyTextWithBulletin(
                this,
                url,
                LocaleController.getString(R.string.MirrlyAboutLinkCopied),
                sheet,
                resourceProvider
        );
    }

    private void copyCryptoAddressWithBulletin(String address, @Nullable BottomSheet sheet) {
        MirrlyUiKit.copyTextWithBulletin(
                this,
                address,
                LocaleController.getString(R.string.MirrlyDonateCryptoAddressCopied),
                sheet,
                resourceProvider
        );
    }

    private void shareCryptoAddress(CryptoDonationOption option) {
        if (getParentActivity() == null) {
            return;
        }
        try {
            Intent shareIntent = new Intent(Intent.ACTION_SEND);
            shareIntent.setType("text/plain");
            shareIntent.putExtra(
                    Intent.EXTRA_TEXT,
                    LocaleController.getString(option.titleRes) + " (" + option.networkBadge + "): " + option.address
            );
            getParentActivity().startActivity(Intent.createChooser(shareIntent, LocaleController.getString(R.string.MirrlyDonateCryptoShareAddress)));
        } catch (Exception ignore) {
        }
    }

    private void showCryptoDonateSheet(CryptoDonationOption option) {
        if (getParentActivity() == null) {
            return;
        }
        Context context = getParentActivity();

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(14), dp(20), dp(18));

        FrameLayout headerBox = new FrameLayout(context);
        headerBox.setClipChildren(false);
        headerBox.setClipToPadding(false);

        final StarParticlesView sheetParticles = MirrlyUiKit.createHeaderParticles(context, resourceProvider, true);
        headerBox.addView(sheetParticles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 108, Gravity.CENTER));

        RLottieImageView iconView = new RLottieImageView(context);
        iconView.setAutoRepeat(true);
        iconView.setAnimation(R.raw.gift, 76, 76);
        iconView.playAnimation();
        ScaleStateListAnimator.apply(iconView);
        iconView.setOnClickListener(v -> {
            AndroidUtilities.vibrate(iconView);
            iconView.playAnimation();
            sheetParticles.flingParticles(105f);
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
        headerBox.addView(iconView, LayoutHelper.createFrame(76, 76, Gravity.CENTER));
        root.addView(headerBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 108, 0, 0, 0, 2));

        TextView titleView = new TextView(context);
        titleView.setText(LocaleController.getString(option.titleRes));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourceProvider));
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

        TextView badgeView = new TextView(context);
        badgeView.setText(option.networkBadge);
        badgeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        badgeView.setTypeface(AndroidUtilities.bold());
        badgeView.setPadding(dp(10), dp(3), dp(10), dp(3));
        badgeView.setTextColor(option.topColor);
        badgeView.setBackground(Theme.createRoundRectDrawable(dp(10), Theme.multAlpha(option.topColor, 0.14f)));
        root.addView(badgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 12));

        final BottomSheet[] sheetHolder = new BottomSheet[1];

        TextView addressView = new TextView(context);
        addressView.setText(option.address);
        addressView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        addressView.setTypeface(Typeface.MONOSPACE);
        addressView.setGravity(Gravity.CENTER);
        addressView.setTextIsSelectable(true);
        addressView.setLineSpacing(dp(2), 1f);
        addressView.setPadding(dp(14), dp(12), dp(14), dp(12));
        addressView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourceProvider));
        addressView.setBackground(Theme.createRoundRectDrawable(dp(12), Theme.getColor(Theme.key_windowBackgroundGray, resourceProvider)));
        addressView.setOnClickListener(v -> copyCryptoAddressWithBulletin(option.address, sheetHolder[0]));
        root.addView(addressView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        TextView warningView = new TextView(context);
        warningView.setText(LocaleController.getString(R.string.MirrlyDonateCryptoNetworkWarning));
        warningView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        warningView.setLineSpacing(dp(2), 1f);
        warningView.setGravity(Gravity.CENTER);
        warningView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourceProvider));
        root.addView(warningView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4, 0, 4, 16));

        ButtonWithCounterView copyBtn = MirrlyUiKit.createFlickerButton(context, resourceProvider, true);
        copyBtn.setText(LocaleController.getString(R.string.MirrlyDonateCryptoCopyAddress), false);
        copyBtn.setOnClickListener(v -> copyCryptoAddressWithBulletin(option.address, sheetHolder[0]));
        root.addView(copyBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 8));

        ButtonWithCounterView shareBtn = new ButtonWithCounterView(context, resourceProvider).setRound().setNeutral();
        shareBtn.setText(LocaleController.getString(R.string.MirrlyDonateCryptoShareAddress), false);
        shareBtn.setOnClickListener(v -> shareCryptoAddress(option));
        root.addView(shareBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 0));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourceProvider, root);
        sheetHolder[0] = sheet;
        showDialog(sheet);
    }

    private void shareEcosystemProject(EcosystemProject project) {
        if (getParentActivity() == null) {
            return;
        }
        try {
            Intent shareIntent = new Intent(Intent.ACTION_SEND);
            shareIntent.setType("text/plain");
            shareIntent.putExtra(Intent.EXTRA_TEXT, project.title + " (" + project.platform + "): " + project.url);
            getParentActivity().startActivity(Intent.createChooser(shareIntent, LocaleController.getString(R.string.MirrlyEcoSendToPc)));
        } catch (Exception ignore) {
        }
    }

    private void showEcosystemProjectSheet(EcosystemProject project) {
        if (getParentActivity() == null) {
            return;
        }
        Context context = getParentActivity();
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(18), dp(20), dp(18));

        ImageView iconView = new ImageView(context);
        iconView.setImageResource(project.iconRes);
        iconView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iconView.setClipToOutline(true);
        iconView.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(16));
            }
        });
        root.addView(iconView, LayoutHelper.createLinear(68, 68, Gravity.CENTER_HORIZONTAL, 0, 2, 0, 12));

        TextView titleView = new TextView(context);
        titleView.setText(project.title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourceProvider));
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

        TextView badgeView = new TextView(context);
        badgeView.setText(project.platform);
        badgeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        badgeView.setTypeface(AndroidUtilities.bold());
        badgeView.setPadding(dp(10), dp(3), dp(10), dp(3));
        badgeView.setTextColor(project.accentColor);
        badgeView.setBackground(Theme.createRoundRectDrawable(dp(10), Theme.multAlpha(project.accentColor, 0.14f)));
        root.addView(badgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 12));

        TextView descView = new TextView(context);
        descView.setText(LocaleController.getString(project.descRes));
        descView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        descView.setLineSpacing(dp(2), 1f);
        descView.setGravity(Gravity.CENTER);
        descView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourceProvider));
        root.addView(descView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4, 0, 4, 18));

        final BottomSheet[] sheetHolder = new BottomSheet[1];

        ButtonWithCounterView openBtn = MirrlyUiKit.createFlickerButton(context, resourceProvider, true);
        openBtn.setText(LocaleController.getString(R.string.MirrlyEcoOpenRelease), false);
        openBtn.setOnClickListener(v -> {
            if (sheetHolder[0] != null) {
                sheetHolder[0].dismiss();
            }
            openExternalUrl(project.url);
        });
        root.addView(openBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 8));

        ButtonWithCounterView sendBtn = new ButtonWithCounterView(context, resourceProvider).setRound().setNeutral();
        sendBtn.setText(LocaleController.getString(R.string.MirrlyEcoSendToPc), false);
        sendBtn.setOnClickListener(v -> shareEcosystemProject(project));
        root.addView(sendBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 0));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourceProvider, root);
        sheetHolder[0] = sheet;
        showDialog(sheet);
    }

    private void showDonateMethodSheet(DonationOption option) {
        showUrlActionSheet(
                R.raw.gift,
                LocaleController.getString(option.titleRes),
                option.displayUrl,
                LocaleController.getString(option.descRes),
                LocaleController.getString(R.string.MirrlyDonateProceed),
                option.url,
                true
        );
    }

    private void showLicenseSheet() {
        showUrlActionSheet(
                R.raw.info,
                LocaleController.getString(R.string.MirrlyAboutLicenseSheetTitle),
                "gnu.org/licenses/gpl-3.0",
                LocaleController.getString(R.string.MirrlyAboutLicenseSheetDesc),
                LocaleController.getString(R.string.MirrlyAboutOpenLicenseText),
                URL_GPL_V3,
                false
        );
    }

    private void showUrlActionSheet(
            int lottieRes,
            CharSequence title,
            String displayUrl,
            CharSequence desc,
            CharSequence primaryButtonText,
            String targetUrl,
            boolean highlightCta
    ) {
        if (getParentActivity() == null) {
            return;
        }
        Context context = getParentActivity();

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(14), dp(20), dp(18));

        FrameLayout headerBox = new FrameLayout(context);
        headerBox.setClipChildren(false);
        headerBox.setClipToPadding(false);

        final StarParticlesView sheetParticles = MirrlyUiKit.createHeaderParticles(context, resourceProvider, highlightCta);
        headerBox.addView(sheetParticles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 108, Gravity.CENTER));

        RLottieImageView iconView = new RLottieImageView(context);
        iconView.setAutoRepeat(true);
        iconView.setAnimation(lottieRes, 76, 76);
        iconView.playAnimation();
        ScaleStateListAnimator.apply(iconView);
        iconView.setOnClickListener(v -> {
            AndroidUtilities.vibrate(iconView);
            iconView.playAnimation();
            sheetParticles.flingParticles(105f);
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
        headerBox.addView(iconView, LayoutHelper.createFrame(76, 76, Gravity.CENTER));
        root.addView(headerBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 108, 0, 0, 0, 2));

        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourceProvider));
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 4));

        final BottomSheet[] sheetHolder = new BottomSheet[1];

        TextView urlBadge = new TextView(context);
        urlBadge.setText(displayUrl);
        urlBadge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        urlBadge.setGravity(Gravity.CENTER);
        urlBadge.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourceProvider));
        urlBadge.setOnClickListener(v -> copyUrlWithBulletin(targetUrl, sheetHolder[0]));
        root.addView(urlBadge, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        TextView descView = new TextView(context);
        descView.setText(desc);
        descView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        descView.setLineSpacing(dp(2), 1f);
        descView.setGravity(Gravity.CENTER);
        descView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourceProvider));
        root.addView(descView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4, 0, 4, 18));

        ButtonWithCounterView proceedBtn = MirrlyUiKit.createFlickerButton(context, resourceProvider, highlightCta);
        proceedBtn.setText(primaryButtonText, false);
        proceedBtn.setOnClickListener(v -> {
            if (sheetHolder[0] != null) {
                sheetHolder[0].dismiss();
            }
            openExternalUrl(targetUrl);
        });
        root.addView(proceedBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 8));

        ButtonWithCounterView copyBtn = new ButtonWithCounterView(context, resourceProvider).setRound().setNeutral();
        copyBtn.setText(LocaleController.getString(R.string.MirrlyAboutCopyLink), false);
        copyBtn.setOnClickListener(v -> copyUrlWithBulletin(targetUrl, sheetHolder[0]));
        root.addView(copyBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 0));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourceProvider, root);
        sheetHolder[0] = sheet;
        showDialog(sheet);
    }

    /**
     * Native SettingCell-inspired donation card with gradient badge,
     * multi-line method description, short domain label, and divider support.
     */
    private static class DonationMethodCell extends LinearLayout implements Theme.Colorable {

        private final Theme.ResourcesProvider resourcesProvider;
        private final SettingsActivity.SettingCell.Background iconBackground;
        private final ImageView iconView;
        private final TextView titleView;
        private final TextView domainView;
        private final TextView descView;
        private boolean needDivider;

        DonationMethodCell(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setOrientation(HORIZONTAL);
            setWillNotDraw(false);
            setPadding(dp(18), dp(12), dp(18), dp(12));

            FrameLayout iconLayout = new FrameLayout(context);
            iconLayout.setBackground(iconBackground = new SettingsActivity.SettingCell.Background());

            iconView = new ImageView(context);
            iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iconLayout.addView(iconView, LayoutHelper.createFrame(24, 24, Gravity.CENTER));

            LinearLayout textColumn = new LinearLayout(context);
            textColumn.setOrientation(VERTICAL);

            LinearLayout titleRow = new LinearLayout(context);
            titleRow.setOrientation(HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);

            titleView = new TextView(context);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            titleView.setTypeface(AndroidUtilities.bold());
            titleView.setSingleLine(true);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

            domainView = new TextView(context);
            domainView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            domainView.setSingleLine(true);
            domainView.setEllipsize(TextUtils.TruncateAt.END);

            if (LocaleController.isRTL) {
                titleRow.addView(domainView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
                titleRow.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL));
            } else {
                titleRow.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL));
                titleRow.addView(domainView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL, 8, 0, 0, 0));
            }

            textColumn.addView(titleRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 3));

            descView = new TextView(context);
            descView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
            descView.setLineSpacing(dp(2), 1f);
            descView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            textColumn.addView(descView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            if (LocaleController.isRTL) {
                addView(textColumn, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
                addView(iconLayout, LayoutHelper.createLinear(28, 28, Gravity.TOP | Gravity.RIGHT, 16, 2, 0, 0));
            } else {
                addView(iconLayout, LayoutHelper.createLinear(28, 28, Gravity.TOP | Gravity.LEFT, 0, 2, 16, 0));
                addView(textColumn, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
            }
            updateColors();
        }

        void set(int topColor, int bottomColor, int iconRes, CharSequence title, CharSequence desc, CharSequence domain, boolean divider) {
            iconBackground.setColor(topColor, bottomColor);
            iconView.setImageResource(iconRes);
            titleView.setText(title);
            descView.setText(desc);
            domainView.setText(domain);
            needDivider = divider;
            updateColors();
            invalidate();
        }

        @Override
        public void updateColors() {
            titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            descView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
            domainView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider));
            iconBackground.setDrawBorder(resourcesProvider != null ? resourcesProvider.isDark() : Theme.isCurrentThemeDark());
        }

        @Override
        public void addColorKeys(HashSet<Integer> colors) {
            colors.add(Theme.key_windowBackgroundWhiteBlackText);
            colors.add(Theme.key_windowBackgroundWhiteGrayText);
            colors.add(Theme.key_windowBackgroundWhiteBlueText4);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (needDivider) {
                Paint paint = resourcesProvider != null ? resourcesProvider.getPaint(Theme.key_paint_divider) : null;
                if (paint == null) {
                    paint = Theme.dividerPaint;
                }
                int left = LocaleController.isRTL ? 0 : dp(62);
                int right = getMeasuredWidth() - (LocaleController.isRTL ? dp(62) : 0);
                canvas.drawLine(left, getMeasuredHeight() - 1, right, getMeasuredHeight() - 1, paint);
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    heightMeasureSpec
            );
        }

        public static class Factory extends UItem.UItemFactory<DonationMethodCell> {
            static {
                setup(new Factory());
            }

            @Override
            public DonationMethodCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                return new DonationMethodCell(context, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                int iconColorTop = (int) item.longValue;
                int iconColorBottom = (int) (item.longValue >>> 32);
                ((DonationMethodCell) view).set(
                        iconColorTop,
                        iconColorBottom,
                        item.iconResId,
                        item.text,
                        item.subtext,
                        item.textValue,
                        !item.hideDivider
                );
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return a != null && b != null
                        && a.id == b.id
                        && a.viewType == b.viewType
                        && a.iconResId == b.iconResId
                        && a.longValue == b.longValue
                        && a.hideDivider == b.hideDivider
                        && TextUtils.equals(a.text, b.text)
                        && TextUtils.equals(a.subtext, b.subtext)
                        && TextUtils.equals(a.textValue, b.textValue);
            }

            public static UItem of(
                    int id,
                    int topColor,
                    int bottomColor,
                    @DrawableRes int iconRes,
                    CharSequence title,
                    CharSequence desc,
                    CharSequence domain,
                    boolean divider
            ) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.iconResId = iconRes;
                item.text = title;
                item.subtext = desc;
                item.textValue = domain;
                item.hideDivider = !divider;
                item.longValue = ((long) bottomColor << 32) | (topColor & 0xFFFFFFFFL);
                return item;
            }
        }
    }

    private static class EcosystemProjectCell extends LinearLayout implements Theme.Colorable {
        private final Theme.ResourcesProvider resourcesProvider;
        private final ImageView iconView;
        private final TextView titleView;
        private final TextView badgeView;
        private final TextView descView;
        private int accentColor;
        private boolean needDivider;

        EcosystemProjectCell(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setOrientation(HORIZONTAL);
            setWillNotDraw(false);
            setPadding(dp(16), dp(12), dp(16), dp(12));

            iconView = new ImageView(context);
            iconView.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iconView.setClipToOutline(true);
            iconView.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(10));
                }
            });

            LinearLayout textColumn = new LinearLayout(context);
            textColumn.setOrientation(VERTICAL);

            LinearLayout titleRow = new LinearLayout(context);
            titleRow.setOrientation(HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);

            titleView = new TextView(context);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
            titleView.setTypeface(AndroidUtilities.bold());
            titleView.setSingleLine(true);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

            badgeView = new TextView(context);
            badgeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
            badgeView.setTypeface(AndroidUtilities.bold());
            badgeView.setPadding(dp(7), dp(2), dp(7), dp(2));
            badgeView.setSingleLine(true);

            if (LocaleController.isRTL) {
                titleRow.addView(badgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
                titleRow.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL));
            } else {
                titleRow.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL));
                titleRow.addView(badgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL, 8, 0, 0, 0));
            }

            textColumn.addView(titleRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 3));

            descView = new TextView(context);
            descView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            descView.setLineSpacing(dp(1.5f), 1f);
            descView.setMaxLines(2);
            descView.setEllipsize(TextUtils.TruncateAt.END);
            descView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            textColumn.addView(descView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            if (LocaleController.isRTL) {
                addView(textColumn, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL));
                addView(iconView, LayoutHelper.createLinear(40, 40, Gravity.CENTER_VERTICAL, 14, 0, 0, 0));
            } else {
                addView(iconView, LayoutHelper.createLinear(40, 40, Gravity.CENTER_VERTICAL, 0, 0, 14, 0));
                addView(textColumn, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL));
            }
            updateColors();
        }

        void set(EcosystemProject project, boolean divider) {
            this.accentColor = project.accentColor;
            this.needDivider = divider;
            iconView.setImageResource(project.iconRes);
            titleView.setText(project.title);
            badgeView.setText(project.platform);
            descView.setText(LocaleController.getString(project.descRes));
            updateColors();
            invalidate();
        }

        @Override
        public void updateColors() {
            titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            descView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
            if (accentColor != 0) {
                badgeView.setTextColor(accentColor);
                badgeView.setBackground(Theme.createRoundRectDrawable(dp(6), Theme.multAlpha(accentColor, 0.14f)));
            }
        }

        @Override
        public void addColorKeys(HashSet<Integer> colors) {
            colors.add(Theme.key_windowBackgroundWhiteBlackText);
            colors.add(Theme.key_windowBackgroundWhiteGrayText);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (needDivider) {
                Paint paint = resourcesProvider != null ? resourcesProvider.getPaint(Theme.key_paint_divider) : null;
                if (paint == null) {
                    paint = Theme.dividerPaint;
                }
                int left = LocaleController.isRTL ? 0 : dp(70);
                int right = getMeasuredWidth() - (LocaleController.isRTL ? dp(70) : 0);
                canvas.drawLine(left, getMeasuredHeight() - 1, right, getMeasuredHeight() - 1, paint);
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    heightMeasureSpec
            );
        }

        public static class Factory extends UItem.UItemFactory<EcosystemProjectCell> {
            static {
                setup(new Factory());
            }

            @Override
            public EcosystemProjectCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                return new EcosystemProjectCell(context, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                EcosystemProject project = EcosystemProject.byId(item.id);
                if (project != null) {
                    ((EcosystemProjectCell) view).set(project, !item.hideDivider);
                }
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.hideDivider == b.hideDivider;
            }

            public static UItem of(EcosystemProject project, boolean divider) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = project.id;
                item.hideDivider = !divider;
                return item;
            }
        }
    }
}
