package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.graphics.ColorUtils;
import androidx.core.math.MathUtils;
import androidx.recyclerview.widget.DefaultItemAnimator;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.GlassContrastConfig;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.SimpleActionBarMenu;
import org.telegram.ui.ActionBar.SimpleTextView;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Cells.AppIconsSelectorCell;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Cells.ThemePreviewMessagesCell;
import org.telegram.ui.Components.AnimatedFloat;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerItemsEnterAnimator;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.SeekBarView;
import org.telegram.ui.Components.SlideChooseView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;
import org.telegram.ui.Components.ViewPagerFixed;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl;
import org.telegram.ui.Components.blur3.utils.Blur3Utils;
import org.telegram.utils.glass.BaseFragmentSimpleGlass;
import org.telegram.utils.glass.GlassCaptureSourceCanvas;
import org.telegram.utils.glass.GlassContrastHelper;
import org.telegram.utils.glass.GlassEngine;
import org.telegram.utils.glass.GlassSettings;
import org.telegram.utils.glass.positions.GlassPositionsArray;
import org.telegram.utils.glass.source.GlassSourceColor;
import org.telegram.utils.glass.source.GlassSourceRenderNode;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;

/**
 * 4-tab MirrlyGram customization studio:
 * 1) Presets &amp; JSON profile portability
 * 2) Complete Adaptive Text Contrast tuning (thresholds, gradient, halo, hysteresis, smoothing, screen zones)
 * 3) Liquid Glass &amp; optical shader parameters
 * 4) Chat appearance, typography, and app icon selector
 */
public class MirrlyCustomizationActivity extends BaseFragment implements NotificationCenter.NotificationCenterDelegate {

    public static final int TAB_PRESETS = 0;
    public static final int TAB_CONTRAST = 1;
    public static final int TAB_GLASS = 2;
    public static final int TAB_APPEARANCE = 3;
    private static final int TAB_COUNT = 4;

    private static final int ID_MENU_MORE = 10;

    // Tab 0: Presets & Transfer
    private static final int ID_PRESET_BALANCED = 100;
    private static final int ID_PRESET_ULTRA_CLEAR = 101;
    private static final int ID_PRESET_FROSTED_SOFT = 102;
    private static final int ID_PRESET_HIGH_CONTRAST = 103;
    private static final int ID_PRESET_STOCK = 104;
    private static final int ID_PRESET_CUSTOM_INFO = 105;
    private static final int ID_ACTION_EXPORT_JSON = 110;
    private static final int ID_ACTION_IMPORT_JSON = 111;
    private static final int ID_ACTION_RESET_ALL = 112;

    // Tab 1: Adaptive Contrast Engine
    private static final int ID_CONTRAST_ENABLE = 200;
    private static final int ID_CONTRAST_PROFILE_SELECTOR = 201;
    private static final int ID_SLIDER_CONTRAST_CROSSOVER = 202;
    private static final int ID_SLIDER_CONTRAST_BIAS = 203;
    private static final int ID_SLIDER_CONTRAST_MIN_RATIO = 204;
    private static final int ID_SLIDER_CONTRAST_ALPHA_INF = 205;
    private static final int ID_TOGGLE_CONTRAST_HW_BMP = 206;
    private static final int ID_TOGGLE_CONTRAST_NO_BLUR = 207;
    private static final int ID_TOGGLE_GRADIENT = 210;
    private static final int ID_SLIDER_GRADIENT_DELTA = 211;
    private static final int ID_SLIDER_GRADIENT_SPAN = 212;
    private static final int ID_SLIDER_GRADIENT_SOFTNESS = 213;
    private static final int ID_CONTRAST_HALO_SELECTOR = 220;
    private static final int ID_SLIDER_HALO_STRENGTH = 221;
    private static final int ID_SLIDER_HALO_RADIUS = 222;
    private static final int ID_TOGGLE_HALO_SUPPRESS_MIXED = 223;
    private static final int ID_SLIDER_HYSTERESIS = 230;
    private static final int ID_SLIDER_SMOOTH_MS = 231;
    private static final int ID_SLIDER_ACCENT_PRESERVE = 232;
    private static final int ID_ZONE_DIALOGS = 240;
    private static final int ID_ZONE_BOTTOM_BAR = 241;
    private static final int ID_ZONE_FOLDERS = 242;
    private static final int ID_ZONE_CHAT_TOP = 243;
    private static final int ID_ZONE_CHAT_INPUT = 244;
    private static final int ID_ZONE_PROFILE = 245;
    private static final int ID_ACTION_RESET_CONTRAST = 250;

    // Tab 2: Glass & Optics
    private static final int ID_TOGGLE_GLASS_BLUR = 300;
    private static final int ID_TOGGLE_GLASS_LIQUID = 301;
    private static final int ID_TOGGLE_LIQUID_GLASS_EVERYWHERE = 302;
    private static final int ID_GLASS_QUALITY_SELECTOR = 304;
    private static final int ID_GLASS_SLIDER_BLUR = 310;
    private static final int ID_GLASS_SLIDER_OPACITY = 311;
    private static final int ID_GLASS_SLIDER_DARK_OPACITY = 312;
    private static final int ID_GLASS_SLIDER_SATURATION = 313;
    private static final int ID_GLASS_SLIDER_REFRACT = 314;
    private static final int ID_GLASS_SLIDER_IOR = 315;
    private static final int ID_GLASS_SLIDER_THICKNESS = 316;
    private static final int ID_GLASS_SLIDER_RIM = 317;
    private static final int ID_GLASS_SLIDER_SHADOW = 318;
    private static final int ID_ACTION_RESET_GLASS = 330;

    // Tab 3: Appearance & Identity
    private static final int ID_CHAT_PREVIEW = 400;
    private static final int ID_BUBBLE_RADIUS_SLIDER = 401;
    private static final int ID_FONT_SIZE_SLIDER = 402;
    private static final int ID_TOGGLE_SYSTEM_EMOJI = 403;
    private static final int ID_TOGGLE_COMPACT_MODE = 404;
    private static final int ID_ACTION_OPEN_THEMES = 405;
    private static final int ID_APP_ICONS_SELECTOR = 406;
    private static final int ID_TOGGLE_LAUNCH_INTRO = 407;
    private static final int ID_LAUNCH_INTRO_STYLE_SELECTOR = 408;
    private static final int ID_ACTION_PREVIEW_LAUNCH_INTRO = 409;

    private final int initialTab;
    private final ArrayList<TabListView> listViews = new ArrayList<>();

    private FrameLayout rootLayout;
    private ViewPagerFixed pager;
    private FrameLayout tabsContainer;
    private MirrlyInterfaceSettingsActivity.IconTabSwitcher iconTabsView;
    private View listTopOverlay;
    private View navigationBarFadeView;
    private View studioBackdropView;
    private FrameLayout studioLabHost;
    private GlassPreviewCell studioPreviewCell;

    private int insetTop;
    private int insetBottom;
    private boolean hasResumedOnce = false;
    private int lastSubtitleTab = -1;
    private int lastBroadcastedBubbleRadius = 17;
    private int lastBroadcastedFontSize = 16;

    private boolean studioExpanded = true;
    private float studioExpandFraction = 1f;
    private ValueAnimator studioExpandAnimator;
    private float tab3HideFraction = 0f;

    public MirrlyCustomizationActivity() {
        this(TAB_PRESETS);
    }

    public MirrlyCustomizationActivity(int initialTab) {
        super();
        this.initialTab = Math.max(0, Math.min(TAB_COUNT - 1, initialTab));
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
    public boolean onFragmentCreate() {
        MirrlyConfig.load();
        GlassContrastConfig.ensureLoaded();
        lastBroadcastedBubbleRadius = SharedConfig.bubbleRadius;
        lastBroadcastedFontSize = SharedConfig.fontSize;
        NotificationCenter global = NotificationCenter.getGlobalInstance();
        global.addObserver(this, NotificationCenter.didSetNewTheme);
        global.addObserver(this, NotificationCenter.didSetNewWallpapper);
        global.addObserver(this, NotificationCenter.wallpapersNeedReload);
        global.addObserver(this, NotificationCenter.mirrlyGlassSettingsDidChange);
        return super.onFragmentCreate();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (studioPreviewCell != null) {
            studioPreviewCell.onGlassOrThemeOrContrastChanged();
        }
        if (!hasResumedOnce) {
            hasResumedOnce = true;
            return;
        }
        syncAllTabs(true);
    }

    @Override
    public void onPause() {
        super.onPause();
        MirrlyConfig.saveGlassSettings(false);
        GlassContrastConfig.saveAll();
    }

    @Override
    public void onFragmentDestroy() {
        MirrlyConfig.saveGlassSettings(false);
        GlassContrastConfig.saveAll();
        if (studioExpandAnimator != null) {
            studioExpandAnimator.cancel();
            studioExpandAnimator = null;
        }
        if (SharedConfig.bubbleRadius != lastBroadcastedBubbleRadius || SharedConfig.fontSize != lastBroadcastedFontSize) {
            lastBroadcastedBubbleRadius = SharedConfig.bubbleRadius;
            lastBroadcastedFontSize = SharedConfig.fontSize;
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.updateInterfaces, 0);
        }
        NotificationCenter global = NotificationCenter.getGlobalInstance();
        global.removeObserver(this, NotificationCenter.didSetNewTheme);
        global.removeObserver(this, NotificationCenter.didSetNewWallpapper);
        global.removeObserver(this, NotificationCenter.wallpapersNeedReload);
        global.removeObserver(this, NotificationCenter.mirrlyGlassSettingsDidChange);
        super.onFragmentDestroy();
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);

        simpleActionBar.setBackButtonImage(R.drawable.ic_ab_back);
        simpleActionBar.setTitle(LocaleController.getString(R.string.MirrlyCustomizationTitle));
        lastSubtitleTab = initialTab;
        simpleActionBar.setSubtitle(getTabTitle(initialTab));
        simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                } else if (id == ID_MENU_MORE) {
                    openMoreActionsMenu();
                }
            }
        });
        SimpleActionBarMenu menu = simpleActionBar.createMenu();
        if (menu != null) {
            menu.addItem(ID_MENU_MORE, R.drawable.ic_ab_other);
        }

        rootLayout = new FrameLayout(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                super.onMeasure(
                        MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(heightMeasureSpec), MeasureSpec.EXACTLY)
                );
            }

            @Override
            protected void dispatchDraw(@NonNull Canvas canvas) {
                super.dispatchDraw(canvas);
                if (!isPaused && pager != null && (pager.checkTabsAnimationInProgress() || pager.isManualScrolling())) {
                    glassEngine.invalidate();
                }
            }
        };
        ThemeBind.backgroundColor(rootLayout, Theme.key_windowBackgroundGray, getResourceProvider());

        pager = new ViewPagerFixed(context) {
            @Override
            protected float getAvailableTranslationX() {
                int w = getMeasuredWidth();
                return w > 0 ? w : super.getAvailableTranslationX();
            }

            @Override
            protected void onTabPageSelected(int position, boolean forward) {
                syncActiveTabUi(position, true);
            }

            @Override
            protected void onItemSelected(View currentPage, View oldPage, int position, int oldPosition) {
                syncActiveTabUi(position, true);
            }

            @Override
            protected void onTabScrollEnd(int position) {
                syncActiveTabUi(position, true);
                if (iconTabsView != null) {
                    iconTabsView.onPagerPositionChanged(position, position);
                }
            }

            @Override
            public void onTabAnimationUpdate(boolean manual) {
                float posAnim = getPositionAnimated();
                if (iconTabsView != null) {
                    iconTabsView.onPagerPositionChanged(posAnim, getCurrentPosition());
                }
                tab3HideFraction = MathUtils.clamp(posAnim - 2f, 0f, 1f);
                updateStudioPositionAndVisibility();
                if (!isPaused && GlassEngine.getCurrentGlassSettings().isBlurEnabled) {
                    glassEngine.invalidate();
                }
            }
        };
        pager.setAdapter(new PageAdapter());
        rootLayout.addView(pager, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.FILL));

        studioBackdropView = new View(context) {
            private final Paint solidPaint = new Paint();
            private final Paint fadePaint = new Paint();
            private LinearGradient fadeShader;
            private int lastBgColor;
            private int lastH;

            @Override
            protected void onDraw(@NonNull Canvas canvas) {
                int w = getWidth();
                int h = getHeight();
                if (w <= 0 || h <= 0) {
                    return;
                }
                int bg = Theme.getColor(Theme.key_windowBackgroundGray, getResourceProvider());
                int fadeH = Math.min(dp(12), h);
                int solidH = Math.max(0, h - fadeH);
                solidPaint.setColor(bg);
                if (solidH > 0) {
                    canvas.drawRect(0, 0, w, solidH, solidPaint);
                }
                if (fadeShader == null || lastBgColor != bg || lastH != fadeH) {
                    lastBgColor = bg;
                    lastH = fadeH;
                    fadeShader = new LinearGradient(0f, 0f, 0f, Math.max(1f, fadeH), bg, bg & 0x00FFFFFF, Shader.TileMode.CLAMP);
                    fadePaint.setShader(fadeShader);
                }
                canvas.save();
                canvas.translate(0f, solidH);
                canvas.drawRect(0, 0, w, fadeH, fadePaint);
                canvas.restore();
            }
        };
        rootLayout.addView(studioBackdropView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, dp(260), Gravity.TOP));

        studioLabHost = new FrameLayout(context);
        studioPreviewCell = new GlassPreviewCell(context, getResourceProvider(), () -> toggleStudioExpanded());
        studioLabHost.addView(studioPreviewCell, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        rootLayout.addView(studioLabHost, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));

        listTopOverlay = new View(context);
        rootLayout.addView(listTopOverlay, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 0, Gravity.TOP));

        navigationBarFadeView = new View(context);
        navigationBarFadeView.setVisibility(View.GONE);
        rootLayout.addView(navigationBarFadeView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 0, Gravity.BOTTOM));

        tabsContainer = new FrameLayout(context);
        iconTabsView = new MirrlyInterfaceSettingsActivity.IconTabSwitcher(
                context,
                resourceProvider,
                new int[]{
                        R.drawable.msg_palette,
                        R.drawable.msg_text_outlined,
                        R.drawable.msg_blur_radial,
                        R.drawable.msg_theme
                },
                new CharSequence[]{
                        getTabTitle(TAB_PRESETS),
                        getTabTitle(TAB_CONTRAST),
                        getTabTitle(TAB_GLASS),
                        getTabTitle(TAB_APPEARANCE)
                },
                index -> {
                    if (pager != null && pager.getCurrentPosition() != index) {
                        pager.scrollToPosition(index);
                    }
                }
        );
        if (initialTab != TAB_PRESETS) {
            pager.setPosition(initialTab);
            iconTabsView.setPositionImmediate(initialTab);
        } else {
            iconTabsView.setPositionImmediate(TAB_PRESETS);
        }
        tab3HideFraction = initialTab == TAB_APPEARANCE ? 1f : 0f;

        tabsContainer.addView(iconTabsView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 36 + 6 + 6));
        tabsContainer.setPadding(dp(4), dp(4), dp(4), dp(4));
        tabsContainer.setBackground(getBaseSimpleGlass().factory
                .create(tabsContainer)
                .setColorProvider(BlurredBackgroundProviderImpl.simpleActionBar(resourceProvider))
                .setPadding(dp(9.66f))
                .setRadius(dp(18))
        );

        getBaseSimpleGlass().setViews(rootLayout, pager, simpleActionBar, resourceProvider);
        getBaseSimpleGlass().setCapture((canvas, position) -> {
            if (studioBackdropView != null && studioBackdropView.getVisibility() == View.VISIBLE) {
                Blur3Utils.captureRelativeParent((c, pos) -> studioBackdropView.draw(c), canvas, position, studioBackdropView, rootLayout);
            }
            for (int a = 0, n = pager.getChildCount(); a < n; a++) {
                final View child = pager.getChildAt(a);
                if (child instanceof RecyclerListView) {
                    final RecyclerListView rv = (RecyclerListView) child;
                    Blur3Utils.captureRelativeParent(rv, canvas, position, rv, rootLayout);
                }
            }
            if (studioLabHost != null && studioLabHost.getVisibility() == View.VISIBLE && studioLabHost.getAlpha() > 0.01f) {
                Blur3Utils.captureRelativeParent((c, pos) -> studioLabHost.draw(c), canvas, position, studioLabHost, rootLayout);
            }
        });
        getBaseSimpleGlass().setClipView(null);
        rootLayout.addView(tabsContainer, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP, -4, 0, -4, 0));

        Drawable topFadeDrawable = getBaseSimpleGlass().createActionBarFadeDrawable(listTopOverlay);
        if (topFadeDrawable instanceof org.telegram.utils.glass.fade.GlassFadeBlurredDrawable) {
            ((org.telegram.utils.glass.fade.GlassFadeBlurredDrawable) topFadeDrawable).setOverlayAlpha(105);
        }
        listTopOverlay.setBackground(topFadeDrawable);
        navigationBarFadeView.setBackground(getBaseSimpleGlass().createNavigationBarFadeDrawable(navigationBarFadeView));
        simpleActionBar.setBackground(null);

        updateChromeGeometry();
        return fragmentView = rootLayout;
    }

    private void openMoreActionsMenu() {
        if (getParentActivity() == null || simpleActionBar == null) {
            return;
        }
        View anchor = simpleActionBar.getMenu() != null ? simpleActionBar.getMenu() : simpleActionBar;
        ItemOptions options = ItemOptions.makeOptions(this, anchor);
        options.add(R.drawable.msg_copy, LocaleController.getString(R.string.MirrlyCustomExportJson), this::handleExportJson);
        options.add(R.drawable.msg_share, LocaleController.getString(R.string.MirrlyCustomImportJson), this::handleImportJson);
        options.addGap();
        options.add(R.drawable.msg_reset, LocaleController.getString(R.string.MirrlyCustomResetAll), true, this::handleResetAll);
        options.show();
    }

    private void toggleStudioExpanded() {
        studioExpanded = !studioExpanded;
        if (studioExpandAnimator != null) {
            studioExpandAnimator.cancel();
        }
        float start = studioExpandFraction;
        float end = studioExpanded ? 1f : 0f;
        studioExpandAnimator = ValueAnimator.ofFloat(start, end);
        studioExpandAnimator.setDuration(260);
        studioExpandAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        studioExpandAnimator.addUpdateListener(anim -> {
            studioExpandFraction = (float) anim.getAnimatedValue();
            if (studioPreviewCell != null) {
                studioPreviewCell.setExpandFraction(studioExpandFraction);
            }
            updateChromeGeometry();
        });
        studioExpandAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                studioExpandFraction = end;
                if (studioPreviewCell != null) {
                    studioPreviewCell.setExpandFraction(end);
                }
                updateChromeGeometry();
            }
        });
        studioExpandAnimator.start();
    }

    private int getTopChromeHeightPx() {
        return insetTop + ActionBar.getCurrentActionBarHeight() + dp(44);
    }

    private int getCurrentStudioHeightPx() {
        return studioPreviewCell != null ? studioPreviewCell.computeTargetHeightPx(studioExpandFraction) : dp(192);
    }

    private void updateChromeGeometry() {
        int topChrome = getTopChromeHeightPx();
        int studioH = getCurrentStudioHeightPx();

        if (tabsContainer != null) {
            tabsContainer.setTranslationY(BaseFragmentSimpleGlass.getPillGlassTop(insetTop) - dp(9.66f));
        }
        if (listTopOverlay != null && listTopOverlay.getLayoutParams() != null) {
            ViewGroup.LayoutParams lp = listTopOverlay.getLayoutParams();
            if (lp.height != topChrome) {
                lp.height = topChrome;
                listTopOverlay.requestLayout();
            }
        }
        if (navigationBarFadeView != null && navigationBarFadeView.getLayoutParams() != null) {
            ViewGroup.LayoutParams navLp = navigationBarFadeView.getLayoutParams();
            int nextVis = insetBottom >= dp(40) ? View.VISIBLE : View.GONE;
            if (navigationBarFadeView.getVisibility() != nextVis) {
                navigationBarFadeView.setVisibility(nextVis);
            }
            if (navLp.height != insetBottom) {
                navLp.height = insetBottom;
                navigationBarFadeView.requestLayout();
            }
        }
        if (studioBackdropView != null && studioBackdropView.getLayoutParams() != null) {
            int backdropH = topChrome + studioH + dp(10);
            ViewGroup.LayoutParams bLp = studioBackdropView.getLayoutParams();
            if (bLp.height != backdropH) {
                bLp.height = backdropH;
                studioBackdropView.requestLayout();
            }
        }
        if (studioLabHost != null) {
            studioLabHost.setPadding(0, topChrome + dp(2), 0, 0);
        }
        updateStudioPositionAndVisibility();
        for (TabListView lv : listViews) {
            lv.checkInsets();
        }
    }

    private void updateStudioPositionAndVisibility() {
        if (studioLabHost == null || studioBackdropView == null) {
            return;
        }
        boolean hidden = tab3HideFraction >= 0.995f;
        float alpha = MathUtils.clamp(1f - tab3HideFraction * 1.15f, 0f, 1f);
        float shiftY = -(getCurrentStudioHeightPx() + dp(16)) * tab3HideFraction;
        studioLabHost.setVisibility(hidden ? View.GONE : View.VISIBLE);
        studioBackdropView.setVisibility(hidden ? View.GONE : View.VISIBLE);
        studioLabHost.setAlpha(alpha);
        studioBackdropView.setAlpha(alpha);
        studioLabHost.setTranslationY(shiftY);
        studioBackdropView.setTranslationY(shiftY);
    }

    @Override
    public void onInsets(int left, int top, int right, int bottom) {
        this.insetTop = top;
        this.insetBottom = bottom;
        updateChromeGeometry();
    }

    @Override
    public boolean isSwipeBackEnabled(MotionEvent event) {
        if (event != null && event.getY() <= ActionBar.getCurrentActionBarHeight() + dp(48)) {
            return true;
        }
        return pager == null || pager.getCurrentPosition() == 0;
    }

    private void syncActiveTabUi(int position, boolean animated) {
        if (position < 0 || position >= TAB_COUNT) {
            return;
        }
        if (iconTabsView != null) {
            iconTabsView.setTargetPosition(position);
        }
        if (simpleActionBar != null && lastSubtitleTab != position) {
            lastSubtitleTab = position;
            if (animated) {
                simpleActionBar.setSubtitleAnimated(getTabTitle(position));
            } else {
                simpleActionBar.setSubtitle(getTabTitle(position));
            }
        }
    }

    private CharSequence getTabTitle(int position) {
        switch (position) {
            case TAB_CONTRAST:
                return LocaleController.getString(R.string.MirrlyCustomTabContrast);
            case TAB_GLASS:
                return LocaleController.getString(R.string.MirrlyCustomTabGlass);
            case TAB_APPEARANCE:
                return LocaleController.getString(R.string.MirrlyCustomTabAppearance);
            case TAB_PRESETS:
            default:
                return LocaleController.getString(R.string.MirrlyCustomTabPresets);
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.didSetNewTheme || id == NotificationCenter.mirrlyGlassSettingsDidChange) {
            if (rootLayout != null) {
                ThemeBind.backgroundColor(rootLayout, Theme.key_windowBackgroundGray, getResourceProvider());
                rootLayout.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray, getResourceProvider()));
            }
            if (studioBackdropView != null) {
                studioBackdropView.invalidate();
            }
            if (studioPreviewCell != null) {
                studioPreviewCell.onGlassOrThemeOrContrastChanged();
            }
            if (simpleActionBar != null) {
                simpleActionBar.updateButtonsGlassColors();
                simpleActionBar.updateColors();
                simpleActionBar.invalidate();
            }
            if (tabsContainer != null) {
                tabsContainer.invalidate();
            }
            if (iconTabsView != null) {
                iconTabsView.updateColors();
            }
            onThemeUpdatedSmoothly();
        } else if (id == NotificationCenter.didSetNewWallpapper || id == NotificationCenter.wallpapersNeedReload) {
            if (studioPreviewCell != null) {
                studioPreviewCell.onGlassOrThemeOrContrastChanged();
            }
            invalidateChatPreviewOnly();
        }
    }

    private void syncAllTabs(boolean diff) {
        for (TabListView lv : listViews) {
            if (lv.adapter != null) {
                if (diff) {
                    lv.adapter.update(true);
                } else {
                    lv.adapter.updateWithoutNotify();
                }
            }
        }
    }

    private void syncTabWithoutNotify(int tabIndex) {
        for (TabListView lv : listViews) {
            if (lv.tabType == tabIndex && lv.adapter != null) {
                lv.adapter.updateWithoutNotify();
            }
        }
    }

    private void refreshVisibleControlsAfterChange(boolean animated) {
        if (studioPreviewCell != null) {
            studioPreviewCell.onGlassOrThemeOrContrastChanged();
        }
        if (simpleActionBar != null) {
            simpleActionBar.updateButtonsGlassColors();
            simpleActionBar.invalidate();
        }
        if (tabsContainer != null) {
            tabsContainer.invalidate();
        }
        if (iconTabsView != null) {
            iconTabsView.updateColors();
        }
        for (TabListView lv : listViews) {
            for (int i = 0; i < lv.getChildCount(); i++) {
                View child = lv.getChildAt(i);
                if (child instanceof SegmentSelectorCell) {
                    ((SegmentSelectorCell) child).syncFromConfig();
                    ((SegmentSelectorCell) child).updateEnabledState(animated);
                } else if (child instanceof StudioSliderCell) {
                    ((StudioSliderCell) child).updateEnabledState(animated);
                    ((StudioSliderCell) child).syncFromConfig(animated);
                } else if (child instanceof MirrlyUiKit.IconSwitchCell) {
                    syncSwitchView((MirrlyUiKit.IconSwitchCell) child);
                }
            }
        }
        glassEngine.invalidate();
    }

    private void syncSwitchView(MirrlyUiKit.IconSwitchCell cell) {
        switch (cell.boundItemId) {
            case ID_TOGGLE_GLASS_BLUR:
                cell.setChecked(MirrlyConfig.isGlassBlurEnabled());
                break;
            case ID_TOGGLE_GLASS_LIQUID:
                cell.setChecked(MirrlyConfig.isGlassLiquidEnabled());
                break;
            case ID_TOGGLE_LIQUID_GLASS_EVERYWHERE:
                cell.setChecked(MirrlyConfig.isLiquidGlassEverywhere());
                break;
            case ID_CONTRAST_ENABLE:
                cell.setChecked(GlassContrastConfig.isEnabled());
                break;
            case ID_TOGGLE_CONTRAST_HW_BMP:
                cell.setChecked(GlassContrastConfig.isHardwareBitmapSampling());
                break;
            case ID_TOGGLE_CONTRAST_NO_BLUR:
                cell.setChecked(GlassContrastConfig.isWorkWithoutBlur());
                break;
            case ID_TOGGLE_GRADIENT:
                cell.setChecked(GlassContrastConfig.isGradientEnabled());
                break;
            case ID_TOGGLE_HALO_SUPPRESS_MIXED:
                cell.setChecked(GlassContrastConfig.isSuppressMixedHalo());
                break;
            case ID_ZONE_DIALOGS:
                cell.setChecked(GlassContrastConfig.isZoneChecked(GlassContrastConfig.ZONE_DIALOGS_HEADER));
                break;
            case ID_ZONE_BOTTOM_BAR:
                cell.setChecked(GlassContrastConfig.isZoneChecked(GlassContrastConfig.ZONE_BOTTOM_TABS));
                break;
            case ID_ZONE_FOLDERS:
                cell.setChecked(GlassContrastConfig.isZoneChecked(GlassContrastConfig.ZONE_FOLDER_TABS));
                break;
            case ID_ZONE_CHAT_TOP:
                cell.setChecked(GlassContrastConfig.isZoneChecked(GlassContrastConfig.ZONE_CHAT_TOP_BARS));
                break;
            case ID_ZONE_CHAT_INPUT:
                cell.setChecked(GlassContrastConfig.isZoneChecked(GlassContrastConfig.ZONE_CHAT_INPUT));
                break;
            case ID_ZONE_PROFILE:
                cell.setChecked(GlassContrastConfig.isZoneChecked(GlassContrastConfig.ZONE_PROFILE_AND_SETTINGS));
                break;
            case ID_TOGGLE_SYSTEM_EMOJI:
                cell.setChecked(SharedConfig.useSystemEmoji);
                break;
            case ID_TOGGLE_COMPACT_MODE:
                cell.setChecked(SharedConfig.compactMode);
                break;
        }
    }

    // -------------------------------------------------------------------------
    // Tab Data Population
    // -------------------------------------------------------------------------

    private void fillItemsForTab(int tabType, ArrayList<UItem> items) {
        MirrlyConfig.load();
        GlassContrastConfig.ensureLoaded();
        switch (tabType) {
            case TAB_PRESETS:
                fillPresetsTab(items);
                break;
            case TAB_CONTRAST:
                fillContrastTab(items);
                break;
            case TAB_GLASS:
                fillGlassTab(items);
                break;
            case TAB_APPEARANCE:
                fillAppearanceTab(items);
                break;
        }
    }

    private void fillPresetsTab(ArrayList<UItem> items) {
        int currentPreset = GlassContrastConfig.detectStudioPreset();
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyCustomPresetsHeader)));
        items.add(MirrlyInterfaceSettingsActivity.QuickActionCell.Factory.of(
                ID_PRESET_BALANCED, "balanced", R.drawable.msg_blur_radial,
                LocaleController.getString(R.string.MirrlyPresetBalanced),
                LocaleController.getString(R.string.MirrlyPresetBalancedSub),
                currentPreset == GlassContrastConfig.STUDIO_PRESET_BALANCED
        ));
        items.add(MirrlyInterfaceSettingsActivity.QuickActionCell.Factory.of(
                ID_PRESET_ULTRA_CLEAR, "ultra_clear", R.drawable.msg_photo_settings,
                LocaleController.getString(R.string.MirrlyPresetUltraClear),
                LocaleController.getString(R.string.MirrlyPresetUltraClearSub),
                currentPreset == GlassContrastConfig.STUDIO_PRESET_ULTRA_CLEAR
        ));
        items.add(MirrlyInterfaceSettingsActivity.QuickActionCell.Factory.of(
                ID_PRESET_FROSTED_SOFT, "frosted", R.drawable.msg_blur_linear,
                LocaleController.getString(R.string.MirrlyPresetFrostedSoft),
                LocaleController.getString(R.string.MirrlyPresetFrostedSoftSub),
                currentPreset == GlassContrastConfig.STUDIO_PRESET_FROSTED_SOFT
        ));
        items.add(MirrlyInterfaceSettingsActivity.QuickActionCell.Factory.of(
                ID_PRESET_HIGH_CONTRAST, "high_contrast", R.drawable.msg_text_outlined,
                LocaleController.getString(R.string.MirrlyPresetHighContrast),
                LocaleController.getString(R.string.MirrlyPresetHighContrastSub),
                currentPreset == GlassContrastConfig.STUDIO_PRESET_HIGH_CONTRAST
        ));
        items.add(MirrlyInterfaceSettingsActivity.QuickActionCell.Factory.of(
                ID_PRESET_STOCK, "stock", R.drawable.msg_theme,
                LocaleController.getString(R.string.MirrlyPresetStock),
                LocaleController.getString(R.string.MirrlyPresetStockSub),
                currentPreset == GlassContrastConfig.STUDIO_PRESET_STOCK
        ));
        if (currentPreset == GlassContrastConfig.STUDIO_PRESET_CUSTOM) {
            items.add(MirrlyInterfaceSettingsActivity.QuickActionCell.Factory.of(
                    ID_PRESET_CUSTOM_INFO, "custom", R.drawable.msg_customize,
                    LocaleController.getString(R.string.MirrlyPresetCustom),
                    LocaleController.getString(R.string.MirrlyPresetCustomSub),
                    true
            ));
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyCustomPresetsHint)));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyCustomPortabilityHeader)));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(ID_ACTION_EXPORT_JSON, R.drawable.msg_copy, LocaleController.getString(R.string.MirrlyCustomExportJson), null).accent());
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(ID_ACTION_IMPORT_JSON, R.drawable.msg_share, LocaleController.getString(R.string.MirrlyCustomImportJson), null).accent());
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(ID_ACTION_RESET_ALL, R.drawable.msg_reset, LocaleController.getString(R.string.MirrlyCustomResetAll), null).red());
        items.add(UItem.asShadow(null));
    }

    private void fillContrastTab(ArrayList<UItem> items) {
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyContrastCoreHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_CONTRAST_ENABLE, R.drawable.msg_text_outlined,
                LocaleController.getString(R.string.MirrlyContrastEnable),
                GlassContrastConfig.isEnabled()
        ));
        items.add(SegmentSelectorCell.Factory.of(ID_CONTRAST_PROFILE_SELECTOR, this));
        items.add(StudioSliderCell.Factory.of(ID_SLIDER_CONTRAST_CROSSOVER, this));
        items.add(StudioSliderCell.Factory.of(ID_SLIDER_CONTRAST_BIAS, this));
        items.add(StudioSliderCell.Factory.of(ID_SLIDER_CONTRAST_MIN_RATIO, this));
        items.add(StudioSliderCell.Factory.of(ID_SLIDER_CONTRAST_ALPHA_INF, this));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_TOGGLE_CONTRAST_HW_BMP, R.drawable.msg_photos,
                LocaleController.getString(R.string.MirrlyContrastHwSampling),
                GlassContrastConfig.isHardwareBitmapSampling()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_TOGGLE_CONTRAST_NO_BLUR, R.drawable.msg_blur_off,
                LocaleController.getString(R.string.MirrlyContrastWorkNoBlur),
                GlassContrastConfig.isWorkWithoutBlur()
        ));
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyContrastGradientHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_TOGGLE_GRADIENT, R.drawable.msg_blur_linear,
                LocaleController.getString(R.string.MirrlyContrastGradToggle),
                GlassContrastConfig.isGradientEnabled()
        ));
        items.add(StudioSliderCell.Factory.of(ID_SLIDER_GRADIENT_DELTA, this));
        items.add(StudioSliderCell.Factory.of(ID_SLIDER_GRADIENT_SPAN, this));
        items.add(StudioSliderCell.Factory.of(ID_SLIDER_GRADIENT_SOFTNESS, this));
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyContrastHaloHeader)));
        items.add(SegmentSelectorCell.Factory.of(ID_CONTRAST_HALO_SELECTOR, this));
        items.add(StudioSliderCell.Factory.of(ID_SLIDER_HALO_STRENGTH, this));
        items.add(StudioSliderCell.Factory.of(ID_SLIDER_HALO_RADIUS, this));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_TOGGLE_HALO_SUPPRESS_MIXED, R.drawable.msg_customize,
                LocaleController.getString(R.string.MirrlyContrastHaloSuppressMixed),
                GlassContrastConfig.isSuppressMixedHalo()
        ));
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyContrastMotionHeader)));
        items.add(StudioSliderCell.Factory.of(ID_SLIDER_HYSTERESIS, this));
        items.add(StudioSliderCell.Factory.of(ID_SLIDER_SMOOTH_MS, this));
        items.add(StudioSliderCell.Factory.of(ID_SLIDER_ACCENT_PRESERVE, this));
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyContrastZonesHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(ID_ZONE_DIALOGS, R.drawable.mirrly_tab_home,
                LocaleController.getString(R.string.MirrlyContrastZoneDialogs),
                GlassContrastConfig.isZoneChecked(GlassContrastConfig.ZONE_DIALOGS_HEADER)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(ID_ZONE_BOTTOM_BAR, R.drawable.mirrly_tab_bottom_bar,
                LocaleController.getString(R.string.MirrlyContrastZoneBottomBar),
                GlassContrastConfig.isZoneChecked(GlassContrastConfig.ZONE_BOTTOM_TABS)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(ID_ZONE_FOLDERS, R.drawable.msg_tabs_mic1,
                LocaleController.getString(R.string.MirrlyContrastZoneFolders),
                GlassContrastConfig.isZoneChecked(GlassContrastConfig.ZONE_FOLDER_TABS)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(ID_ZONE_CHAT_TOP, R.drawable.mirrly_settings_chats,
                LocaleController.getString(R.string.MirrlyContrastZoneChatTop),
                GlassContrastConfig.isZoneChecked(GlassContrastConfig.ZONE_CHAT_TOP_BARS)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(ID_ZONE_CHAT_INPUT, R.drawable.mirrly_tab_msg_menu,
                LocaleController.getString(R.string.MirrlyContrastZoneChatInput),
                GlassContrastConfig.isZoneChecked(GlassContrastConfig.ZONE_CHAT_INPUT)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(ID_ZONE_PROFILE, R.drawable.msg_customize,
                LocaleController.getString(R.string.MirrlyContrastZoneProfile),
                GlassContrastConfig.isZoneChecked(GlassContrastConfig.ZONE_PROFILE_AND_SETTINGS)));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(ID_ACTION_RESET_CONTRAST, R.drawable.msg_reset, LocaleController.getString(R.string.MirrlyContrastReset), null).accent());
        items.add(UItem.asShadow(null));
    }

    private void fillGlassTab(ArrayList<UItem> items) {
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyGlassHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_TOGGLE_GLASS_BLUR, R.drawable.msg_blur_radial,
                LocaleController.getString(R.string.MirrlyGlassBlurToggle),
                MirrlyConfig.isGlassBlurEnabled()
        ));
        if (MirrlyConfig.isGlassLiquidSupported()) {
            items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                    ID_TOGGLE_GLASS_LIQUID, R.drawable.msg_blur_radial,
                    LocaleController.getString(R.string.MirrlyGlassLiquidToggle),
                    MirrlyConfig.isGlassLiquidEnabled()
            ));
            items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                    ID_TOGGLE_LIQUID_GLASS_EVERYWHERE, R.drawable.msg_blur_radial,
                    LocaleController.getString(R.string.MirrlyGlassEverywhereToggle),
                    MirrlyConfig.isLiquidGlassEverywhere()
            ));
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            items.add(SegmentSelectorCell.Factory.of(ID_GLASS_QUALITY_SELECTOR, this));
        }
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyGlassOpticsHeader)));
        items.add(StudioSliderCell.Factory.of(ID_GLASS_SLIDER_BLUR, this));
        items.add(StudioSliderCell.Factory.of(ID_GLASS_SLIDER_OPACITY, this));
        items.add(StudioSliderCell.Factory.of(ID_GLASS_SLIDER_DARK_OPACITY, this));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            items.add(StudioSliderCell.Factory.of(ID_GLASS_SLIDER_SATURATION, this));
        }
        if (MirrlyConfig.isGlassLiquidSupported()) {
            items.add(StudioSliderCell.Factory.of(ID_GLASS_SLIDER_REFRACT, this));
            items.add(StudioSliderCell.Factory.of(ID_GLASS_SLIDER_IOR, this));
            items.add(StudioSliderCell.Factory.of(ID_GLASS_SLIDER_THICKNESS, this));
        }
        items.add(StudioSliderCell.Factory.of(ID_GLASS_SLIDER_RIM, this));
        items.add(StudioSliderCell.Factory.of(ID_GLASS_SLIDER_SHADOW, this));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(ID_ACTION_RESET_GLASS, R.drawable.msg_reset, LocaleController.getString(R.string.MirrlyGlassReset), null).accent());
        items.add(UItem.asShadow(LocaleController.getString(
                MirrlyConfig.isGlassLiquidSupported()
                        ? R.string.MirrlyGlassHint
                        : R.string.MirrlyGlassLegacyHint
        )));
    }

    private void fillAppearanceTab(ArrayList<UItem> items) {
        items.add(ChatPreviewFactory.of(ID_CHAT_PREVIEW, this));
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyAppearanceLayoutHeader)));
        items.add(StudioSliderCell.Factory.of(ID_BUBBLE_RADIUS_SLIDER, this));
        items.add(StudioSliderCell.Factory.of(ID_FONT_SIZE_SLIDER, this));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_TOGGLE_SYSTEM_EMOJI, R.drawable.msg_photo_sticker,
                LocaleController.getString(R.string.MirrlyCustomizationSystemEmoji),
                SharedConfig.useSystemEmoji
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_TOGGLE_COMPACT_MODE, R.drawable.msg_customize,
                LocaleController.getString(R.string.MirrlyCustomizationCompactMode),
                SharedConfig.compactMode
        ));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(ID_ACTION_OPEN_THEMES, R.drawable.msg_theme, LocaleController.getString(R.string.MirrlyCustomizationOpenThemes), null).accent());
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyCustomizationAppIconHeader)));
        items.add(AppIconsCellFactory.of(ID_APP_ICONS_SELECTOR, this));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyCustomizationAppIconHint)));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyLaunchIntroHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_TOGGLE_LAUNCH_INTRO, R.drawable.msg_speed_fast,
                LocaleController.getString(R.string.MirrlyLaunchIntroEnable),
                MirrlyConfig.isLaunchIntroEnabled()
        ));
        items.add(SegmentSelectorCell.Factory.of(ID_LAUNCH_INTRO_STYLE_SELECTOR, this));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_ACTION_PREVIEW_LAUNCH_INTRO, R.drawable.msg_video,
                LocaleController.getString(R.string.MirrlyLaunchIntroPreview), null
        ).accent());
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyLaunchIntroHint)));
    }

    // -------------------------------------------------------------------------
    // Click & Slider Handlers
    // -------------------------------------------------------------------------

    private void onTabItemClick(TabListView sourceList, UItem item, View view) {
        if (item == null) {
            return;
        }
        switch (item.id) {
            // Presets
            case ID_PRESET_BALANCED:
                applyStudioPresetAndSync(GlassContrastConfig.STUDIO_PRESET_BALANCED, view);
                break;
            case ID_PRESET_ULTRA_CLEAR:
                applyStudioPresetAndSync(GlassContrastConfig.STUDIO_PRESET_ULTRA_CLEAR, view);
                break;
            case ID_PRESET_FROSTED_SOFT:
                applyStudioPresetAndSync(GlassContrastConfig.STUDIO_PRESET_FROSTED_SOFT, view);
                break;
            case ID_PRESET_HIGH_CONTRAST:
                applyStudioPresetAndSync(GlassContrastConfig.STUDIO_PRESET_HIGH_CONTRAST, view);
                break;
            case ID_PRESET_STOCK:
                applyStudioPresetAndSync(GlassContrastConfig.STUDIO_PRESET_STOCK, view);
                break;
            case ID_ACTION_EXPORT_JSON:
                performTactileTap(view);
                handleExportJson();
                break;
            case ID_ACTION_IMPORT_JSON:
                performTactileTap(view);
                handleImportJson();
                break;
            case ID_ACTION_RESET_ALL:
                performTactileTap(view);
                handleResetAll();
                break;

            // Adaptive Contrast switches
            case ID_CONTRAST_ENABLE: {
                boolean next = !GlassContrastConfig.isEnabled();
                GlassContrastConfig.setEnabled(next);
                setSwitchChecked(view, next);
                performTactileTap(view);
                syncAllTabs(false);
                refreshVisibleControlsAfterChange(true);
                break;
            }
            case ID_TOGGLE_CONTRAST_HW_BMP: {
                boolean next = !GlassContrastConfig.isHardwareBitmapSampling();
                GlassContrastConfig.setHardwareBitmapSampling(next);
                setSwitchChecked(view, next);
                performTactileTap(view);
                syncAllTabs(false);
                refreshVisibleControlsAfterChange(true);
                break;
            }
            case ID_TOGGLE_CONTRAST_NO_BLUR: {
                boolean next = !GlassContrastConfig.isWorkWithoutBlur();
                GlassContrastConfig.setWorkWithoutBlur(next);
                setSwitchChecked(view, next);
                performTactileTap(view);
                syncAllTabs(false);
                refreshVisibleControlsAfterChange(true);
                break;
            }
            case ID_TOGGLE_GRADIENT: {
                boolean next = !GlassContrastConfig.isGradientEnabled();
                GlassContrastConfig.setGradientEnabled(next);
                setSwitchChecked(view, next);
                performTactileTap(view);
                syncAllTabs(false);
                refreshVisibleControlsAfterChange(true);
                break;
            }
            case ID_TOGGLE_HALO_SUPPRESS_MIXED: {
                boolean next = !GlassContrastConfig.isSuppressMixedHalo();
                GlassContrastConfig.setSuppressMixedHalo(next);
                setSwitchChecked(view, next);
                performTactileTap(view);
                syncAllTabs(false);
                refreshVisibleControlsAfterChange(true);
                break;
            }
            case ID_ZONE_DIALOGS:
                toggleContrastZone(GlassContrastConfig.ZONE_DIALOGS_HEADER, view);
                break;
            case ID_ZONE_BOTTOM_BAR:
                toggleContrastZone(GlassContrastConfig.ZONE_BOTTOM_TABS, view);
                break;
            case ID_ZONE_FOLDERS:
                toggleContrastZone(GlassContrastConfig.ZONE_FOLDER_TABS, view);
                break;
            case ID_ZONE_CHAT_TOP:
                toggleContrastZone(GlassContrastConfig.ZONE_CHAT_TOP_BARS, view);
                break;
            case ID_ZONE_CHAT_INPUT:
                toggleContrastZone(GlassContrastConfig.ZONE_CHAT_INPUT, view);
                break;
            case ID_ZONE_PROFILE:
                toggleContrastZone(GlassContrastConfig.ZONE_PROFILE_AND_SETTINGS, view);
                break;
            case ID_ACTION_RESET_CONTRAST:
                GlassContrastConfig.resetContrastDefaults();
                performTactileTap(view);
                syncAllTabs(true);
                refreshVisibleControlsAfterChange(true);
                BulletinFactory.of(this)
                        .createSuccessBulletin(LocaleController.getString(R.string.MirrlyContrastResetDone))
                        .show();
                break;

            // Glass switches
            case ID_TOGGLE_GLASS_BLUR: {
                boolean next = !MirrlyConfig.isGlassBlurEnabled();
                MirrlyConfig.setGlassBlurEnabled(next);
                setSwitchChecked(view, next);
                performTactileTap(view);
                syncAllTabs(false);
                refreshVisibleControlsAfterChange(true);
                break;
            }
            case ID_TOGGLE_GLASS_LIQUID: {
                boolean next = !MirrlyConfig.isGlassLiquidEnabled();
                MirrlyConfig.setGlassLiquidEnabled(next);
                setSwitchChecked(view, next);
                performTactileTap(view);
                syncAllTabs(false);
                refreshVisibleControlsAfterChange(true);
                break;
            }
            case ID_TOGGLE_LIQUID_GLASS_EVERYWHERE: {
                boolean next = !MirrlyConfig.isLiquidGlassEverywhere();
                MirrlyConfig.setLiquidGlassEverywhere(next);
                setSwitchChecked(view, next);
                performTactileTap(view);
                syncAllTabs(false);
                refreshVisibleControlsAfterChange(true);
                break;
            }
            case ID_ACTION_RESET_GLASS:
                MirrlyConfig.resetGlassDefaults();
                performTactileTap(view);
                syncAllTabs(true);
                refreshVisibleControlsAfterChange(true);
                BulletinFactory.of(this)
                        .createSuccessBulletin(LocaleController.getString(R.string.MirrlyGlassResetDone))
                        .show();
                break;

            // Appearance switches & link
            case ID_TOGGLE_SYSTEM_EMOJI:
                SharedConfig.toggleUseSystemEmoji();
                setSwitchChecked(view, SharedConfig.useSystemEmoji);
                performTactileTap(view);
                Theme.createCommonMessageResources();
                relayoutChatPreviewBubbles(true);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.updateInterfaces, 0);
                syncTabWithoutNotify(TAB_APPEARANCE);
                break;
            case ID_TOGGLE_COMPACT_MODE:
                SharedConfig.toggleCompactMode();
                setSwitchChecked(view, SharedConfig.compactMode);
                performTactileTap(view);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.didSetNewWallpapper);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyGlassSettingsDidChange);
                relayoutChatPreviewBubbles(true);
                syncTabWithoutNotify(TAB_APPEARANCE);
                break;
            case ID_ACTION_OPEN_THEMES:
                performTactileTap(view);
                presentFragment(new ThemeActivity(ThemeActivity.THEME_TYPE_BASIC));
                break;
            case ID_TOGGLE_LAUNCH_INTRO: {
                boolean next = !MirrlyConfig.isLaunchIntroEnabled();
                MirrlyConfig.setLaunchIntroEnabled(next);
                setSwitchChecked(view, next);
                performTactileTap(view);
                syncTabWithoutNotify(TAB_APPEARANCE);
                refreshVisibleControlsAfterChange(true);
                break;
            }
            case ID_ACTION_PREVIEW_LAUNCH_INTRO:
                performTactileTap(view);
                if (!SharedConfig.animationsEnabled()) {
                    BulletinFactory.of(this)
                            .createErrorBulletin(LocaleController.getString(R.string.MirrlyLaunchIntroAnimationsDisabled))
                            .show();
                } else if (LaunchActivity.instance != null) {
                    LaunchActivity.instance.showMirrlyLaunchIntro(true);
                }
                break;
        }
    }

    private void setSwitchChecked(@Nullable View view, boolean checked) {
        if (view instanceof TextCell) {
            ((TextCell) view).setChecked(checked);
        }
    }

    private void toggleContrastZone(int zoneFlag, @Nullable View view) {
        boolean next = !GlassContrastConfig.isZoneChecked(zoneFlag);
        GlassContrastConfig.setZoneEnabled(zoneFlag, next);
        setSwitchChecked(view, next);
        performTactileTap(view);
        syncAllTabs(false);
        refreshVisibleControlsAfterChange(false);
    }

    private void applyStudioPresetAndSync(int preset, @Nullable View view) {
        GlassContrastConfig.applyStudioPreset(preset);
        performTactileTap(view);
        syncAllTabs(true);
        refreshVisibleControlsAfterChange(true);
    }

    private void handleExportJson() {
        String json = GlassContrastConfig.exportPresetJson();
        if (!TextUtils.isEmpty(json) && AndroidUtilities.addToClipboard(json)) {
            BulletinFactory.of(this)
                    .createCopyBulletin(LocaleController.getString(R.string.MirrlyCustomExportCopied))
                    .show();
        }
    }

    private void handleImportJson() {
        Context ctx = getParentActivity();
        if (ctx == null) {
            return;
        }
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        CharSequence clipText = null;
        if (cm != null && cm.hasPrimaryClip()) {
            ClipData data = cm.getPrimaryClip();
            if (data != null && data.getItemCount() > 0 && data.getItemAt(0) != null) {
                clipText = data.getItemAt(0).coerceToText(ctx);
            }
        }
        if (clipText != null && GlassContrastConfig.importPresetJson(clipText.toString())) {
            syncAllTabs(true);
            refreshVisibleControlsAfterChange(true);
            BulletinFactory.of(this)
                    .createSuccessBulletin(LocaleController.getString(R.string.MirrlyCustomImportApplied))
                    .show();
        } else {
            BulletinFactory.of(this)
                    .createErrorBulletin(LocaleController.getString(R.string.MirrlyCustomImportInvalid))
                    .show();
        }
    }

    private void handleResetAll() {
        GlassContrastConfig.applyStudioPreset(GlassContrastConfig.STUDIO_PRESET_BALANCED);
        syncAllTabs(true);
        refreshVisibleControlsAfterChange(true);
        BulletinFactory.of(this)
                .createSuccessBulletin(LocaleController.getString(R.string.MirrlyCustomResetAllDone))
                .show();
    }

    private void onSegmentSelected(int selectorId, int index) {
        switch (selectorId) {
            case ID_CONTRAST_PROFILE_SELECTOR:
                if (index <= GlassContrastConfig.CONTRAST_MODE_STRICT) {
                    GlassContrastConfig.applyContrastPreset(index);
                    syncAllTabs(true);
                    refreshVisibleControlsAfterChange(true);
                }
                break;
            case ID_CONTRAST_HALO_SELECTOR:
                if (GlassContrastConfig.getHaloMode() != index) {
                    GlassContrastConfig.setHaloMode(index);
                    syncAllTabs(false);
                    refreshVisibleControlsAfterChange(true);
                }
                break;
            case ID_GLASS_QUALITY_SELECTOR:
                if (MirrlyConfig.getGlassQualityProfile() != index) {
                    MirrlyConfig.setGlassQualityProfile(index);
                    syncAllTabs(false);
                    refreshVisibleControlsAfterChange(true);
                }
                break;
            case ID_LAUNCH_INTRO_STYLE_SELECTOR:
                if (MirrlyConfig.getLaunchIntroStyle() != index) {
                    MirrlyConfig.setLaunchIntroStyle(index);
                    syncTabWithoutNotify(TAB_APPEARANCE);
                    refreshVisibleControlsAfterChange(true);
                }
                break;
        }
    }

    private void onSliderChanged(int sliderId, int rawValue, boolean commitSync) {
        switch (sliderId) {
            // Contrast sliders
            case ID_SLIDER_CONTRAST_CROSSOVER:
                GlassContrastConfig.setCrossoverWcag(rawValue / 100f, commitSync);
                break;
            case ID_SLIDER_CONTRAST_BIAS:
                GlassContrastConfig.setPolarityBias(rawValue / 100f, commitSync);
                break;
            case ID_SLIDER_CONTRAST_MIN_RATIO:
                GlassContrastConfig.setMinContrastRatio(rawValue / 10f, commitSync);
                break;
            case ID_SLIDER_CONTRAST_ALPHA_INF:
                GlassContrastConfig.setAlphaInfluence(rawValue / 100f, commitSync);
                break;
            case ID_SLIDER_GRADIENT_DELTA:
                GlassContrastConfig.setGradientSensitivityDelta(rawValue / 100f, commitSync);
                break;
            case ID_SLIDER_GRADIENT_SPAN:
                GlassContrastConfig.setGradientMinSpanDp(rawValue, commitSync);
                break;
            case ID_SLIDER_GRADIENT_SOFTNESS:
                GlassContrastConfig.setGradientSoftness(rawValue / 100f, commitSync);
                break;
            case ID_SLIDER_HALO_STRENGTH:
                GlassContrastConfig.setHaloStrength(rawValue / 100f, commitSync);
                break;
            case ID_SLIDER_HALO_RADIUS:
                GlassContrastConfig.setHaloRadiusDp(rawValue / 100f, commitSync);
                break;
            case ID_SLIDER_HYSTERESIS:
                GlassContrastConfig.setHysteresisStrength(rawValue / 100f, commitSync);
                break;
            case ID_SLIDER_SMOOTH_MS:
                GlassContrastConfig.setTransitionSmoothMs(rawValue, commitSync);
                break;
            case ID_SLIDER_ACCENT_PRESERVE:
                GlassContrastConfig.setAccentPreservation(rawValue / 100f, commitSync);
                break;

            // Glass sliders
            case ID_GLASS_SLIDER_BLUR:
                MirrlyConfig.setGlassBlurScale(rawValue / 100f, commitSync);
                break;
            case ID_GLASS_SLIDER_OPACITY:
                MirrlyConfig.setGlassOpacityScale(rawValue / 100f, commitSync);
                break;
            case ID_GLASS_SLIDER_DARK_OPACITY:
                MirrlyConfig.setGlassDarkOpacityBoost(rawValue / 100f, commitSync);
                break;
            case ID_GLASS_SLIDER_SATURATION:
                MirrlyConfig.setGlassSaturationScale(rawValue / 100f, commitSync);
                break;
            case ID_GLASS_SLIDER_REFRACT:
                MirrlyConfig.setGlassRefractScale(rawValue / 100f, commitSync);
                break;
            case ID_GLASS_SLIDER_IOR:
                MirrlyConfig.setGlassRefractIndexScale(rawValue / 100f, commitSync);
                break;
            case ID_GLASS_SLIDER_THICKNESS:
                MirrlyConfig.setGlassThicknessDp(rawValue, commitSync);
                break;
            case ID_GLASS_SLIDER_RIM:
                MirrlyConfig.setGlassRimScale(rawValue / 100f, commitSync);
                break;
            case ID_GLASS_SLIDER_SHADOW:
                MirrlyConfig.setGlassShadowScale(rawValue / 100f, commitSync);
                break;

            // Appearance sliders
            case ID_BUBBLE_RADIUS_SLIDER:
                onBubbleRadiusChanged(rawValue, commitSync);
                return;
            case ID_FONT_SIZE_SLIDER:
                onFontSizeChanged(rawValue, commitSync);
                return;
        }

        if (studioPreviewCell != null) {
            studioPreviewCell.onGlassOrThemeOrContrastChanged();
        }
        if (simpleActionBar != null) {
            simpleActionBar.updateButtonsGlassColors();
            simpleActionBar.invalidate();
        }
        if (tabsContainer != null) {
            tabsContainer.invalidate();
        }
        if (commitSync) {
            MirrlyConfig.saveGlassSettings(false);
            MirrlyConfig.notifyGlassSettingsChangedGlobal();
            syncAllTabs(true);
            refreshVisibleControlsAfterChange(false);
        }
    }

    private void onBubbleRadiusChanged(int newRadius, boolean commitSync) {
        int oldRadius = SharedConfig.bubbleRadius;
        int clamped = Math.max(0, Math.min(17, newRadius));
        boolean crossedThreshold = (oldRadius >= 10) != (clamped >= 10);
        if (oldRadius != clamped) {
            SharedConfig.bubbleRadius = clamped;
            relayoutChatPreviewBubbles(crossedThreshold);
        }
        if (commitSync) {
            SharedPreferences.Editor editor = MessagesController.getGlobalMainSettings().edit();
            editor.putInt("bubbleRadius", clamped);
            editor.apply();
            relayoutChatPreviewBubbles(true);
            syncTabWithoutNotify(TAB_APPEARANCE);
            if (clamped != lastBroadcastedBubbleRadius) {
                lastBroadcastedBubbleRadius = clamped;
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.updateInterfaces, 0);
            }
        }
    }

    private void onFontSizeChanged(int newSize, boolean commitSync) {
        int clamped = Math.max(12, Math.min(24, newSize));
        if (SharedConfig.fontSize != clamped) {
            SharedConfig.fontSize = clamped;
            SharedConfig.fontSizeIsDefault = false;
            Theme.createCommonMessageResources();
            relayoutChatPreviewBubbles(true);
        }
        if (commitSync) {
            SharedPreferences.Editor editor = MessagesController.getGlobalMainSettings().edit();
            editor.putInt("fons_size", clamped);
            editor.apply();
            Theme.createCommonMessageResources();
            relayoutChatPreviewBubbles(true);
            syncTabWithoutNotify(TAB_APPEARANCE);
            if (clamped != lastBroadcastedFontSize) {
                lastBroadcastedFontSize = clamped;
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.updateInterfaces, 0);
            }
        }
    }

    private void invalidateChatPreviewOnly() {
        for (TabListView lv : listViews) {
            for (int i = 0; i < lv.getChildCount(); i++) {
                View child = lv.getChildAt(i);
                if (child instanceof ThemePreviewMessagesCell) {
                    ThemePreviewMessagesCell preview = (ThemePreviewMessagesCell) child;
                    preview.customAnimation = true;
                    preview.invalidate();
                }
            }
        }
    }

    private void onThemeUpdatedSmoothly() {
        syncAllTabs(false);
        for (TabListView lv : listViews) {
            for (int i = 0; i < lv.getChildCount(); i++) {
                View child = lv.getChildAt(i);
                if (child instanceof Theme.Colorable) {
                    ((Theme.Colorable) child).updateColors();
                } else if (child instanceof ThemePreviewMessagesCell) {
                    ThemePreviewMessagesCell preview = (ThemePreviewMessagesCell) child;
                    preview.customAnimation = true;
                    preview.invalidate();
                    ChatMessageCell[] cells = preview.getCells();
                    if (cells != null) {
                        for (ChatMessageCell cell : cells) {
                            if (cell != null) {
                                cell.invalidate();
                            }
                        }
                    }
                } else if (child instanceof AppIconsSelectorCell) {
                    AppIconsSelectorCell icons = (AppIconsSelectorCell) child;
                    for (int j = 0; j < icons.getChildCount(); j++) {
                        View iconChild = icons.getChildAt(j);
                        if (iconChild instanceof Theme.Colorable) {
                            ((Theme.Colorable) iconChild).updateColors();
                        }
                    }
                }
            }
            lv.invalidate();
        }
    }

    private void relayoutChatPreviewBubbles(boolean fullRelayout) {
        for (TabListView lv : listViews) {
            for (int i = 0; i < lv.getChildCount(); i++) {
                View child = lv.getChildAt(i);
                if (child instanceof ThemePreviewMessagesCell) {
                    ThemePreviewMessagesCell preview = (ThemePreviewMessagesCell) child;
                    ChatMessageCell[] cells = preview.getCells();
                    if (cells != null) {
                        for (ChatMessageCell cell : cells) {
                            if (cell != null) {
                                if (fullRelayout && cell.getMessageObject() != null) {
                                    cell.getMessageObject().resetLayout();
                                    cell.requestLayout();
                                }
                                cell.invalidate();
                            }
                        }
                    }
                    preview.invalidate();
                }
            }
        }
    }

    private void performTactileTap(@Nullable View view) {
        if (view != null) {
            AndroidUtilities.vibrateCursor(view);
        }
    }

    // -------------------------------------------------------------------------
    // ViewPager Adapter & Tab RecyclerView
    // -------------------------------------------------------------------------

    private class PageAdapter extends ViewPagerFixed.Adapter {
        @Override
        public int getItemCount() {
            return TAB_COUNT;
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
            return getTabTitle(position).toString();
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
            if (getItemAnimator() instanceof DefaultItemAnimator) {
                DefaultItemAnimator anim = (DefaultItemAnimator) getItemAnimator();
                anim.setDurations(320);
                anim.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
                anim.setDelayAnimations(false);
                anim.setSupportsChangeAnimations(false);
            }
            glassEngine.addScrolledView(this);

            enterAnimator = new RecyclerItemsEnterAnimator(this, true);
            setOnItemClickListener((view, position, x, y) -> {
                UItem item = adapter.getItem(position);
                if (item != null) {
                    onTabItemClick(this, item, view);
                }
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

        @Nullable
        @Override
        public BaseFragment getMirrlyHeroHost() {
            return MirrlyCustomizationActivity.this;
        }

        void checkInsets() {
            int extraStudio = tabType == TAB_APPEARANCE ? 0 : getCurrentStudioHeightPx();
            BaseFragmentSimpleGlass.setListViewParams(
                    this,
                    insetTop,
                    insetBottom,
                    ActionBar.getCurrentActionBarHeight() + dp(44) + extraStudio,
                    0
            );
        }
    }

    // -------------------------------------------------------------------------
    // Sticky Interactive Live Studio Preview Card (Glass + Adaptive Contrast)
    // -------------------------------------------------------------------------

    private static class GlassPreviewCell extends FrameLayout implements Theme.Colorable {

        private static final int STAGE_EXPANDED_H_DP = 132;
        private static final int FOOTER_H_DP = 56;
        private static final int OUTER_PAD_V_DP = 10;

        private final Theme.ResourcesProvider resourcesProvider;
        private final Runnable onToggleExpand;
        private final LinearLayout cardSurface;
        private final FrameLayout stageContainer;
        private final GlassBackdropSceneView sceneView;
        private final FrameLayout pillView;
        private final ImageView pillSearchIcon;
        private final SimpleTextView pillTitleView;
        private final SimpleTextView pillAccentView;
        private final ImageView pillGlassIcon;
        private final ImageView chipView;

        private final LinearLayout footerColumn;
        private final LinearLayout sceneChipsRow;
        private final TextView[] sceneChipViews = new TextView[GlassBackdropSceneView.SCENE_COUNT];
        private final FrameLayout collapseBtn;
        private final ChevronView collapseChevron;
        private final AnimatedTextView telemetryTextView;

        private final GlassSourceColor staticColorSource = new GlassSourceColor();
        private final BlurredBackgroundDrawable pillDrawable;
        private final BlurredBackgroundDrawable chipDrawable;
        @Nullable
        private final Api31GlassPipeline glassPipeline;

        private final GlassContrastHelper.HorizontalAdaptiveBand titleBand = new GlassContrastHelper.HorizontalAdaptiveBand();
        private final GlassContrastHelper.HorizontalAdaptiveBand accentBand = new GlassContrastHelper.HorizontalAdaptiveBand();
        private final Paint cardStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cardBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private boolean sceneDirty = true;
        private int lastGlassGeneration = -1;
        private int currentScene = GlassBackdropSceneView.SCENE_WALLPAPER;
        private float expandFraction = 1f;
        private int stageTargetW;

        GlassPreviewCell(@NonNull Context context, Theme.ResourcesProvider resourcesProvider, Runnable onToggleExpand) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            this.onToggleExpand = onToggleExpand;
            setWillNotDraw(false);
            setPadding(dp(12), dp(4), dp(12), dp(6));

            staticColorSource.setColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider));

            BlurredBackgroundDrawableViewFactory factory;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                glassPipeline = new Api31GlassPipeline(staticColorSource);
                factory = glassPipeline.factory;
            } else {
                glassPipeline = null;
                factory = new BlurredBackgroundDrawableViewFactory(staticColorSource);
            }

            cardSurface = new LinearLayout(context) {
                @Override
                protected void dispatchDraw(@NonNull Canvas canvas) {
                    int surface = Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider);
                    cardBgPaint.setColor(surface);
                    canvas.drawRoundRect(0, 0, getWidth(), getHeight(), dp(16), dp(16), cardBgPaint);
                    super.dispatchDraw(canvas);
                    cardStrokePaint.setStyle(Paint.Style.STROKE);
                    cardStrokePaint.setStrokeWidth(dpf2(0.8f));
                    cardStrokePaint.setColor(ColorUtils.setAlphaComponent(
                            Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider), 0x2C));
                    float inset = dpf2(0.4f);
                    canvas.drawRoundRect(inset, inset, getWidth() - inset, getHeight() - inset,
                            dp(16) - inset, dp(16) - inset, cardStrokePaint);
                }
            };
            cardSurface.setOrientation(LinearLayout.VERTICAL);
            cardSurface.setWillNotDraw(false);
            cardSurface.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(16));
                }
            });
            cardSurface.setClipToOutline(true);

            stageContainer = new FrameLayout(context) {
                @Override
                protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                    int w = MeasureSpec.getSize(widthMeasureSpec);
                    int h = Math.max(0, Math.round(dp(STAGE_EXPANDED_H_DP) * expandFraction));
                    setMeasuredDimension(w, h);
                    stageTargetW = w;
                    if (w > 0 && h > 0) {
                        sceneView.measure(
                                MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                                MeasureSpec.makeMeasureSpec(dp(STAGE_EXPANDED_H_DP), MeasureSpec.EXACTLY)
                        );
                        int gap = dp(10);
                        int chipSize = dp(46);
                        int pillW = Math.min(dp(256), Math.max(dp(168), w - chipSize - gap - dp(24)));
                        int pillH = dp(52);
                        pillView.measure(
                                MeasureSpec.makeMeasureSpec(pillW, MeasureSpec.EXACTLY),
                                MeasureSpec.makeMeasureSpec(pillH, MeasureSpec.EXACTLY)
                        );
                        chipView.measure(
                                MeasureSpec.makeMeasureSpec(chipSize, MeasureSpec.EXACTLY),
                                MeasureSpec.makeMeasureSpec(chipSize, MeasureSpec.EXACTLY)
                        );
                    }
                }

                @Override
                protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                    int w = right - left;
                    int h = dp(STAGE_EXPANDED_H_DP);
                    if (w <= 0) {
                        return;
                    }
                    sceneView.layout(0, 0, w, h);
                    positionOverlayViews(w, h);
                }

                @Override
                protected void dispatchDraw(@NonNull Canvas canvas) {
                    if (getHeight() <= 1 || expandFraction <= 0.02f) {
                        return;
                    }
                    if (glassPipeline != null && getWidth() > 0) {
                        GlassEngine.getCurrentGlassSettings();
                        int curGen = GlassEngine.getGlassSettingsGenerationId();
                        if (sceneDirty || lastGlassGeneration != curGen) {
                            lastGlassGeneration = curGen;
                            sceneView.ensureSnapshotDrawable();
                            glassPipeline.updateCaptureAndDrawables(this, sceneView, pillDrawable, chipDrawable);
                            sampleAndApplyAdaptiveColors();
                            sceneDirty = false;
                        }
                    } else if (sceneDirty) {
                        sceneView.ensureSnapshotDrawable();
                        sampleAndApplyAdaptiveColors();
                        sceneDirty = false;
                    }
                    canvas.save();
                    canvas.clipRect(0, 0, getWidth(), getHeight());
                    super.dispatchDraw(canvas);
                    canvas.restore();
                }
            };
            stageContainer.setWillNotDraw(false);
            stageContainer.setClipChildren(true);

            sceneView = new GlassBackdropSceneView(context, resourcesProvider, () -> {
                sceneDirty = true;
                stageContainer.invalidate();
            });
            stageContainer.addView(sceneView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, STAGE_EXPANDED_H_DP));

            pillView = new FrameLayout(context);
            pillDrawable = factory.create(pillView, BlurredBackgroundProviderImpl.topPanel(resourcesProvider));
            pillDrawable.setRadius(dp(26), dp(26), dp(26), dp(26), false);
            pillView.setBackground(pillDrawable);
            pillView.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    pillDrawable.getOutline(outline);
                }
            });
            pillView.setClipToOutline(true);

            LinearLayout pillContent = new LinearLayout(context);
            pillContent.setOrientation(LinearLayout.HORIZONTAL);
            pillContent.setGravity(Gravity.CENTER_VERTICAL);
            pillContent.setPadding(dp(12), 0, dp(12), 0);

            pillSearchIcon = new ImageView(context);
            pillSearchIcon.setImageResource(R.drawable.msg_search);
            pillSearchIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);

            LinearLayout textCol = new LinearLayout(context);
            textCol.setOrientation(LinearLayout.VERTICAL);
            textCol.setGravity(Gravity.CENTER);
            textCol.setPadding(dp(8), 0, dp(8), 0);

            pillTitleView = new SimpleTextView(context);
            pillTitleView.setText(LocaleController.getString(R.string.MirrlyGlassPreviewTitle));
            pillTitleView.setTextSize(14);
            pillTitleView.setTypeface(AndroidUtilities.bold());
            pillTitleView.setGravity(Gravity.CENTER);
            textCol.addView(pillTitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 19));

            pillAccentView = new SimpleTextView(context);
            pillAccentView.setText(LocaleController.getString(R.string.MirrlyCustomPreviewSub));
            pillAccentView.setTextSize(11);
            pillAccentView.setGravity(Gravity.CENTER);
            textCol.addView(pillAccentView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 15));

            pillGlassIcon = new ImageView(context);
            pillGlassIcon.setImageResource(R.drawable.msg_blur_radial);
            pillGlassIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);

            pillContent.addView(pillSearchIcon, LayoutHelper.createLinear(18, 18));
            pillContent.addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
            pillContent.addView(pillGlassIcon, LayoutHelper.createLinear(18, 18));
            pillView.addView(pillContent, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

            chipView = new ImageView(context);
            chipDrawable = factory.create(chipView, BlurredBackgroundProviderImpl.topPanel(resourcesProvider));
            chipDrawable.setRadius(dp(23), dp(23), dp(23), dp(23), false);
            chipView.setBackground(chipDrawable);
            chipView.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    chipDrawable.getOutline(outline);
                }
            });
            chipView.setClipToOutline(true);
            chipView.setImageResource(R.drawable.msg_palette);
            chipView.setScaleType(ImageView.ScaleType.CENTER);

            stageContainer.addView(pillView, LayoutHelper.createFrame(240, 52, Gravity.CENTER));
            stageContainer.addView(chipView, LayoutHelper.createFrame(46, 46, Gravity.CENTER));
            cardSurface.addView(stageContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            // Footer: scene test selector chips + live contrast telemetry + collapse chevron
            footerColumn = new LinearLayout(context);
            footerColumn.setOrientation(LinearLayout.VERTICAL);
            footerColumn.setPadding(dp(8), dp(5), dp(8), dp(6));

            FrameLayout topFooterRow = new FrameLayout(context);
            HorizontalScrollView chipScroll = new HorizontalScrollView(context);
            chipScroll.setHorizontalScrollBarEnabled(false);
            chipScroll.setOverScrollMode(OVER_SCROLL_NEVER);
            MirrlyUiKit.attachDisallowInterceptTouch(chipScroll);

            sceneChipsRow = new LinearLayout(context);
            sceneChipsRow.setOrientation(LinearLayout.HORIZONTAL);
            sceneChipsRow.setGravity(Gravity.CENTER_VERTICAL);
            int[] chipLabels = new int[]{
                    R.string.MirrlyCustomSceneWallpaper,
                    R.string.MirrlyCustomSceneSplit,
                    R.string.MirrlyCustomScenePhoto,
                    R.string.MirrlyCustomSceneNeon,
                    R.string.MirrlyCustomSceneContrastFlip
            };
            for (int i = 0; i < sceneChipViews.length; i++) {
                final int sceneIndex = i;
                TextView chip = new TextView(context);
                chip.setText(LocaleController.getString(chipLabels[i]));
                chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
                chip.setTypeface(AndroidUtilities.bold());
                chip.setSingleLine(true);
                chip.setGravity(Gravity.CENTER);
                chip.setPadding(dp(10), dp(4), dp(10), dp(4));
                ScaleStateListAnimator.apply(chip, 0.06f, 1.2f);
                chip.setOnClickListener(v -> {
                    AndroidUtilities.vibrateCursor(v);
                    selectScene(sceneIndex);
                });
                sceneChipViews[i] = chip;
                sceneChipsRow.addView(chip, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 24, 0, 0, 5, 0));
            }
            chipScroll.addView(sceneChipsRow, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.MATCH_PARENT));

            collapseBtn = new FrameLayout(context);
            collapseBtn.setContentDescription(LocaleController.getString(R.string.MirrlyCustomPreviewCollapse));
            ScaleStateListAnimator.apply(collapseBtn, 0.08f, 1.3f);
            collapseBtn.setOnClickListener(v -> {
                AndroidUtilities.vibrateCursor(v);
                if (this.onToggleExpand != null) {
                    this.onToggleExpand.run();
                }
            });
            collapseChevron = new ChevronView(context);
            collapseBtn.addView(collapseChevron, LayoutHelper.createFrame(18, 18, Gravity.CENTER));

            boolean rtl = LocaleController.isRTL;
            topFooterRow.addView(chipScroll, LayoutHelper.createFrame(
                    LayoutHelper.MATCH_PARENT, 26,
                    Gravity.CENTER_VERTICAL,
                    rtl ? 32 : 0, 0, rtl ? 0 : 32, 0
            ));
            topFooterRow.addView(collapseBtn, LayoutHelper.createFrame(
                    28, 26,
                    (rtl ? Gravity.LEFT : Gravity.RIGHT) | Gravity.CENTER_VERTICAL
            ));
            footerColumn.addView(topFooterRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 26));

            telemetryTextView = new AnimatedTextView(context, false, true, false);
            telemetryTextView.setAnimationProperties(0.25f, 0, 140, CubicBezierInterpolator.EASE_OUT_QUINT);
            telemetryTextView.setTextSize(dp(11.5f));
            telemetryTextView.setTypeface(AndroidUtilities.getTypeface(AndroidUtilities.TYPEFACE_ROBOTO_MONO));
            telemetryTextView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            telemetryTextView.setPadding(dp(4), dp(2), dp(4), 0);
            footerColumn.addView(telemetryTextView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 19, 0, 2, 0, 0));

            cardSurface.addView(footerColumn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, FOOTER_H_DP));
            addView(cardSurface, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            refreshSceneChipStyles();
            onGlassOrThemeOrContrastChanged();
        }

        int computeTargetHeightPx(float frac) {
            return dp(OUTER_PAD_V_DP + FOOTER_H_DP) + Math.round(dp(STAGE_EXPANDED_H_DP) * frac);
        }

        void setExpandFraction(float fraction) {
            this.expandFraction = MathUtils.clamp(fraction, 0f, 1f);
            collapseChevron.setProgress(this.expandFraction);
            collapseBtn.setContentDescription(LocaleController.getString(
                    this.expandFraction > 0.5f ? R.string.MirrlyCustomPreviewCollapse : R.string.MirrlyCustomPreviewExpand));
            stageContainer.setAlpha(MathUtils.clamp((this.expandFraction - 0.1f) / 0.9f, 0f, 1f));
            stageContainer.requestLayout();
            requestLayout();
        }

        private void selectScene(int sceneIndex) {
            if (currentScene == sceneIndex) {
                if (sceneIndex == GlassBackdropSceneView.SCENE_CONTRAST_FLIP) {
                    sceneView.flipContrastTone();
                } else {
                    sceneView.resetPan();
                }
            } else {
                currentScene = sceneIndex;
                sceneView.setScene(sceneIndex);
            }
            refreshSceneChipStyles();
            sceneDirty = true;
            stageContainer.invalidate();
        }

        private void refreshSceneChipStyles() {
            int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
            int grayText = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);
            boolean dark = Theme.isCurrentThemeDark();
            for (int i = 0; i < sceneChipViews.length; i++) {
                TextView tv = sceneChipViews[i];
                if (tv == null) {
                    continue;
                }
                boolean selected = i == currentScene;
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(12));
                if (selected) {
                    bg.setColor(ColorUtils.setAlphaComponent(accent, dark ? 0x3D : 0x26));
                    bg.setStroke(Math.max(1, dp(0.8f)), ColorUtils.setAlphaComponent(accent, 0x70));
                    tv.setTextColor(accent);
                } else {
                    bg.setColor(ColorUtils.setAlphaComponent(grayText, dark ? 0x1E : 0x14));
                    tv.setTextColor(grayText);
                }
                tv.setBackground(bg);
            }
            collapseChevron.setColor(grayText);
            if (telemetryTextView != null) {
                telemetryTextView.setTextColor(grayText, false);
            }
        }

        private void positionOverlayViews(int w, int h) {
            if (w <= 0 || h <= 0) {
                return;
            }
            int gap = dp(10);
            int pillW = pillView.getMeasuredWidth() > 0
                    ? pillView.getMeasuredWidth()
                    : Math.min(dp(256), Math.max(dp(168), w - dp(46) - gap - dp(24)));
            int pillH = pillView.getMeasuredHeight() > 0 ? pillView.getMeasuredHeight() : dp(52);
            int chipSize = chipView.getMeasuredWidth() > 0 ? chipView.getMeasuredWidth() : dp(46);
            int totalW = pillW + gap + chipSize;
            int startX = (w - totalW) / 2;

            int pillLeft = LocaleController.isRTL ? (startX + chipSize + gap) : startX;
            int pillTop = (h - pillH) / 2 - dp(4);
            int chipLeft = LocaleController.isRTL ? startX : (startX + pillW + gap);
            int chipTop = (h - chipSize) / 2 - dp(4);

            pillView.layout(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH);
            chipView.layout(chipLeft, chipTop, chipLeft + chipSize, chipTop + chipSize);

            pillDrawable.setBounds(0, 0, pillW, pillH);
            pillDrawable.setSourceOffset(pillLeft, pillTop);
            chipDrawable.setBounds(0, 0, chipSize, chipSize);
            chipDrawable.setSourceOffset(chipLeft, chipTop);

            if (glassPipeline != null) {
                glassPipeline.updatePositions(w, h, pillLeft, pillTop, pillLeft + pillW, pillTop + pillH,
                        chipLeft, chipTop, chipLeft + chipSize, chipTop + chipSize);
                sceneDirty = true;
            }
            sampleAndApplyAdaptiveColors();
        }

        private void sampleAndApplyAdaptiveColors() {
            int sw = sceneView.getWidth();
            int sh = sceneView.getHeight();
            if (sw <= 0 || sh <= 0) {
                return;
            }
            Drawable snapshot = sceneView.getSnapshotDrawable();
            boolean blurOn = MirrlyConfig.isGlassBlurEnabled();
            int basePillBg = BlurredBackgroundProviderImpl.topPanel(resourcesProvider).getBackgroundColor();
            int effectivePillBg = blurOn
                    ? basePillBg
                    : Theme.multAlpha(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider), 0.92f);
            boolean liquidOn = MirrlyConfig.isGlassLiquidEnabled();
            float fallbackLuma = sceneView.getAverageBackdropLuminance();

            int baseTitle = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            int baseAccent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);

            if (!GlassContrastConfig.isEnabled() || (!blurOn && !GlassContrastConfig.isWorkWithoutBlur())) {
                pillTitleView.clearAdaptiveHorizontalGradient();
                pillTitleView.setGlassOpticalHaloStrength(0f);
                pillTitleView.setTextColor(baseTitle);

                pillAccentView.clearAdaptiveHorizontalGradient();
                pillAccentView.setGlassOpticalHaloStrength(0f);
                pillAccentView.setTextColor(baseAccent);

                pillSearchIcon.setColorFilter(GlassContrastHelper.getCachedSrcInFilter(baseTitle));
                pillGlassIcon.setColorFilter(GlassContrastHelper.getCachedSrcInFilter(baseAccent));
                chipView.setColorFilter(GlassContrastHelper.getCachedSrcInFilter(baseTitle));

                float compWcag = GlassContrastHelper.computeCompositeWcagLuminance(effectivePillBg, fallbackLuma);
                float cr = GlassContrastHelper.computeContrastRatio(baseTitle, compWcag);
                updateTelemetryText(compWcag, cr, LocaleController.getString(R.string.MirrlyCustomModeStatic), effectivePillBg);
                return;
            }

            if (pillTitleView.getWidth() > 0 && pillTitleView.getHeight() > 0) {
                float sx = Math.max(0f, pillTitleView.getTextStartX());
                float tw = Math.max(pillTitleView.getTextWidth(), dp(32));
                GlassContrastHelper.computeHorizontalAdaptiveBand(
                        pillTitleView, null,
                        sx, 0f, Math.min(pillTitleView.getWidth(), sx + tw), pillTitleView.getHeight(),
                        effectivePillBg, baseTitle, null, snapshot, sw, sh, fallbackLuma, resourcesProvider,
                        false, false, liquidOn, titleBand
                );
                pillTitleView.setGlassOpticalHaloStrength(titleBand.haloStrength);
                pillTitleView.setTextColor(titleBand.solidColor);
                pillTitleView.setAdaptiveHorizontalGradient(titleBand, sx);
            }

            if (pillAccentView.getWidth() > 0 && pillAccentView.getHeight() > 0) {
                float ax = Math.max(0f, pillAccentView.getTextStartX());
                float aw = Math.max(pillAccentView.getTextWidth(), dp(24));
                GlassContrastHelper.computeHorizontalAdaptiveBand(
                        pillAccentView, null,
                        ax, 0f, Math.min(pillAccentView.getWidth(), ax + aw), pillAccentView.getHeight(),
                        effectivePillBg, baseAccent, null, snapshot, sw, sh, fallbackLuma, resourcesProvider,
                        true, true, liquidOn, accentBand
                );
                pillAccentView.setGlassOpticalHaloStrength(accentBand.haloStrength);
                pillAccentView.setTextColor(accentBand.solidColor);
                pillAccentView.setAdaptiveHorizontalGradient(accentBand, ax);
            }

            int searchColor = pillSearchIcon.getWidth() > 0
                    ? GlassContrastHelper.estimateIconAdaptiveColor(
                    pillSearchIcon, null, effectivePillBg, baseTitle,
                    null, snapshot, sw, sh, fallbackLuma, resourcesProvider, false, liquidOn)
                    : titleBand.solidColor;
            int glassIconColor = pillGlassIcon.getWidth() > 0
                    ? GlassContrastHelper.estimateIconAdaptiveColor(
                    pillGlassIcon, null, effectivePillBg, baseAccent,
                    null, snapshot, sw, sh, fallbackLuma, resourcesProvider, true, liquidOn)
                    : accentBand.solidColor;
            int chipIconColor = chipView.getWidth() > 0
                    ? GlassContrastHelper.estimateIconAdaptiveColor(
                    chipView, null, effectivePillBg, baseTitle,
                    null, snapshot, sw, sh, fallbackLuma, resourcesProvider, false, liquidOn)
                    : titleBand.solidColor;

            pillSearchIcon.setColorFilter(GlassContrastHelper.getCachedSrcInFilter(searchColor));
            pillGlassIcon.setColorFilter(GlassContrastHelper.getCachedSrcInFilter(glassIconColor));
            chipView.setColorFilter(GlassContrastHelper.getCachedSrcInFilter(chipIconColor));

            String modeLabel;
            if (titleBand.useGradient) {
                modeLabel = LocaleController.getString(R.string.MirrlyCustomModeGrad5x);
            } else if (GlassContrastHelper.computeRelativeLuminance(titleBand.solidColor) >= GlassContrastConfig.getEffectiveCrossoverWcag()) {
                modeLabel = LocaleController.getString(R.string.MirrlyCustomModeLightInk);
            } else {
                modeLabel = LocaleController.getString(R.string.MirrlyCustomModeDarkInk);
            }
            updateTelemetryText(titleBand.avgWcagLuma, titleBand.minContrastRatio, modeLabel, effectivePillBg);
        }

        private void updateTelemetryText(float wcagL, float contrastRatio, String modeLabel, int pillBgColor) {
            if (telemetryTextView == null) {
                return;
            }
            int alphaPct = Math.round((Color.alpha(pillBgColor) / 255f) * 100f);
            String txt = LocaleController.formatString(
                    R.string.MirrlyCustomTelemetryFmt,
                    wcagL,
                    Math.max(1f, contrastRatio),
                    modeLabel,
                    alphaPct
            );
            telemetryTextView.setText(txt, true);
        }

        void onGlassOrThemeOrContrastChanged() {
            staticColorSource.setColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider));
            sceneView.refreshThemeColors();
            pillDrawable.updateColors();
            chipDrawable.updateColors();
            refreshSceneChipStyles();
            sceneDirty = true;
            pillView.invalidate();
            chipView.invalidate();
            stageContainer.invalidate();
            cardSurface.invalidate();
            sampleAndApplyAdaptiveColors();
        }

        @Override
        public void updateColors() {
            onGlassOrThemeOrContrastChanged();
        }

        @Override
        public void addColorKeys(HashSet<Integer> colors) {
            colors.add(Theme.key_windowBackgroundWhite);
            colors.add(Theme.key_windowBackgroundWhiteBlackText);
            colors.add(Theme.key_windowBackgroundWhiteValueText);
            colors.add(Theme.key_windowBackgroundWhiteGrayText);
            colors.add(Theme.key_windowBackgroundWhiteBlueText4);
        }

        private static final class ChevronView extends View {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path path = new Path();
            private float progress = 1f;

            ChevronView(Context context) {
                super(context);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dpf2(1.8f));
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
            }

            void setColor(int color) {
                paint.setColor(color);
                invalidate();
            }

            void setProgress(float p) {
                this.progress = MathUtils.clamp(p, 0f, 1f);
                invalidate();
            }

            @Override
            protected void onDraw(@NonNull Canvas canvas) {
                float cx = getWidth() * 0.5f;
                float cy = getHeight() * 0.5f;
                float halfW = dp(4.5f);
                float dy = AndroidUtilities.lerp(dp(2.5f), -dp(2.5f), progress);
                path.rewind();
                path.moveTo(cx - halfW, cy - dy);
                path.lineTo(cx, cy + dy);
                path.lineTo(cx + halfW, cy - dy);
                canvas.drawPath(path, paint);
            }
        }

        @RequiresApi(api = Build.VERSION_CODES.S)
        private static final class Api31GlassPipeline {
            final GlassCaptureSourceCanvas captureCanvas = new GlassCaptureSourceCanvas();
            final GlassSourceRenderNode glassSource;
            final GlassSourceRenderNode frostedSource;
            final BlurredBackgroundDrawableViewFactory factory;
            final GlassPositionsArray positions = new GlassPositionsArray(2);

            Api31GlassPipeline(GlassSourceColor fallbackColor) {
                glassSource = new GlassSourceRenderNode(fallbackColor);
                glassSource.setUnderSource(fallbackColor);
                glassSource.setGlassCaptureSourceCanvas(captureCanvas, GlassCaptureSourceCanvas.SourceIndex.GLASS);

                frostedSource = new GlassSourceRenderNode(fallbackColor);
                frostedSource.setUnderSource(fallbackColor);
                frostedSource.setGlassCaptureSourceCanvas(captureCanvas, GlassCaptureSourceCanvas.SourceIndex.FROSTED_GLASS);

                factory = new BlurredBackgroundDrawableViewFactory(glassSource, frostedSource, fallbackColor);
                factory.setLiquidGlassEffectAllowed(true);
            }

            void updatePositions(int w, int h, int l1, int t1, int r1, int b1, int l2, int t2, int r2, int b2) {
                int pad = dp(28);
                positions.clear();
                positions.add(Math.max(0, l1 - pad), Math.max(0, t1 - pad), Math.min(w, r1 + pad), Math.min(h, b1 + pad));
                positions.add(Math.max(0, l2 - pad), Math.max(0, t2 - pad), Math.min(w, r2 + pad), Math.min(h, b2 + pad));
                captureCanvas.setPositions(positions);
            }

            void updateCaptureAndDrawables(
                    View root,
                    View sceneView,
                    BlurredBackgroundDrawable pillDrawable,
                    BlurredBackgroundDrawable chipDrawable
            ) {
                captureCanvas.setRootView(root);
                captureCanvas.setAllowDownsample(true);
                captureCanvas.setOffset(0, 0);
                captureCanvas.setCapture((canvas, pos) -> sceneView.draw(canvas));
                if (GlassEngine.getCurrentGlassSettings().isBlurEnabled) {
                    captureCanvas.invalidate();
                }
                GlassSettings currentSettings = GlassEngine.getCurrentGlassSettings();
                pillDrawable.setGlassSettings(currentSettings);
                chipDrawable.setGlassSettings(currentSettings);
                pillDrawable.invalidateDisplayList();
                pillDrawable.updateDisplayList();
                chipDrawable.invalidateDisplayList();
                chipDrawable.updateDisplayList();
            }
        }
    }

    /**
     * Multi-scene interactive draggable backdrop that renders into an isolated tiny snapshot Bitmap
     * so {@link GlassContrastHelper} directly samples the live pixels beneath overlay text and icons.
     */
    private static class GlassBackdropSceneView extends View {

        static final int SCENE_WALLPAPER = 0;
        static final int SCENE_SPLIT = 1;
        static final int SCENE_PHOTO = 2;
        static final int SCENE_NEON = 3;
        static final int SCENE_CONTRAST_FLIP = 4;
        static final int SCENE_COUNT = 5;

        private final Theme.ResourcesProvider resourcesProvider;
        private final Runnable onSceneDirty;
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shapePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stripePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hintBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hintRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint hintTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF tmpRect = new RectF();

        private int scene = SCENE_WALLPAPER;
        private boolean flipInverted = false;
        private LinearGradient bgGradient;
        private int gradW, gradH, colorA, colorB, accent1, accent2, accent3, surfaceBg;
        private float panX, panY;
        private float downX, downY, startPanX, startPanY;
        private boolean hasInteracted;
        private final AnimatedFloat hintAlpha = new AnimatedFloat(this, 0, 260, CubicBezierInterpolator.EASE_OUT_QUINT);

        private Bitmap snapshotBmp;
        private Canvas snapshotCanvas;
        private BitmapDrawable snapshotDrawable;
        private Bitmap photoAssetSw;
        private Bitmap photoAssetHw;
        private BitmapDrawable photoDrawable;
        private boolean snapshotDirty = true;
        private boolean lastPhotoHwPref = true;

        GlassBackdropSceneView(
                @NonNull Context context,
                Theme.ResourcesProvider resourcesProvider,
                @NonNull Runnable onSceneDirty
        ) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            this.onSceneDirty = onSceneDirty;
            hintRimPaint.setStyle(Paint.Style.STROKE);
            hintRimPaint.setStrokeWidth(dpf2(0.5f));
            hintTextPaint.setTextSize(dp(11f));
            hintTextPaint.setTypeface(AndroidUtilities.bold());
            hintTextPaint.setTextAlign(Paint.Align.CENTER);
            refreshThemeColors();
        }

        void setScene(int sceneIndex) {
            this.scene = Math.max(0, Math.min(SCENE_COUNT - 1, sceneIndex));
            panX = 0f;
            panY = 0f;
            bgGradient = null;
            snapshotDirty = true;
            invalidate();
        }

        void flipContrastTone() {
            flipInverted = !flipInverted;
            snapshotDirty = true;
            invalidate();
        }

        void resetPan() {
            panX = 0f;
            panY = 0f;
            snapshotDirty = true;
            invalidate();
        }

        float getAverageBackdropLuminance() {
            switch (scene) {
                case SCENE_SPLIT:
                    return 0.50f;
                case SCENE_PHOTO:
                    return 0.44f;
                case SCENE_NEON:
                    return 0.38f;
                case SCENE_CONTRAST_FLIP:
                    return flipInverted ? 0.84f : 0.14f;
                case SCENE_WALLPAPER:
                default:
                    return GlassContrastHelper.resolveThemeBackdropLuminance(
                            resourcesProvider,
                            Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider)
                    );
            }
        }

        @Nullable
        Drawable getSnapshotDrawable() {
            if (scene == SCENE_PHOTO) {
                ensurePhotoAsset();
                return photoDrawable;
            }
            return snapshotDrawable;
        }

        void ensureSnapshotDrawable() {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            if (scene == SCENE_PHOTO) {
                ensurePhotoAsset();
            }
            boolean curHwPref = GlassContrastConfig.isHardwareBitmapSampling();
            if (lastPhotoHwPref != curHwPref) {
                lastPhotoHwPref = curHwPref;
                if (photoDrawable != null && photoAssetSw != null) {
                    Bitmap target = (curHwPref && photoAssetHw != null && !photoAssetHw.isRecycled()) ? photoAssetHw : photoAssetSw;
                    photoDrawable = new BitmapDrawable(getResources(), target);
                }
            }
            if (!snapshotDirty && snapshotBmp != null) {
                return;
            }
            snapshotDirty = false;
            int sw = 180;
            int sh = 90;
            if (snapshotBmp == null || snapshotBmp.isRecycled()) {
                snapshotBmp = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
                snapshotCanvas = new Canvas(snapshotBmp);
                snapshotDrawable = new BitmapDrawable(getResources(), snapshotBmp);
            }
            snapshotBmp.eraseColor(Color.TRANSPARENT);
            snapshotCanvas.save();
            snapshotCanvas.scale(sw / (float) w, sh / (float) h);
            drawScenePrimitives(snapshotCanvas, w, h, false);
            snapshotCanvas.restore();
        }

        private void ensurePhotoAsset() {
            if (photoAssetSw != null && !photoAssetSw.isRecycled()) {
                return;
            }
            int pw = 320;
            int ph = 180;
            photoAssetSw = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(photoAssetSw);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            // Rich photographic sky -> sunlit peaks -> deep forest -> cabin glow
            p.setShader(new LinearGradient(0, 0, pw, ph,
                    new int[]{0xFFEBF4FF, 0xFFB8DAFF, 0xFF285340, 0xFF0E1621},
                    new float[]{0f, 0.42f, 0.68f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, pw, ph, p);
            p.setShader(null);
            p.setColor(0xFFFFFFFF);
            c.drawCircle(pw * 0.24f, ph * 0.28f, 34f, p);
            c.drawCircle(pw * 0.34f, ph * 0.32f, 26f, p);
            p.setColor(0xFF10241A);
            c.drawRect(pw * 0.52f, ph * 0.48f, pw, ph, p);
            p.setColor(0xFFFFB74D);
            c.drawCircle(pw * 0.72f, ph * 0.65f, 18f, p);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    photoAssetHw = photoAssetSw.copy(Bitmap.Config.HARDWARE, false);
                } catch (Throwable ignore) {
                    photoAssetHw = null;
                }
            }
            Bitmap target = (GlassContrastConfig.isHardwareBitmapSampling() && photoAssetHw != null) ? photoAssetHw : photoAssetSw;
            photoDrawable = new BitmapDrawable(getResources(), target);
            lastPhotoHwPref = GlassContrastConfig.isHardwareBitmapSampling();
        }

        void refreshThemeColors() {
            boolean night = resourcesProvider != null ? resourcesProvider.isDark() : Theme.isCurrentThemeDark();
            int wp = Theme.getColor(Theme.key_chat_wallpaper, resourcesProvider);
            int wp1 = Theme.getColor(Theme.key_chat_wallpaper_gradient_to1, resourcesProvider);
            int wp2 = Theme.getColor(Theme.key_chat_wallpaper_gradient_to2, resourcesProvider);
            int linkAccent = Theme.getColor(Theme.key_windowBackgroundWhiteValueText, resourcesProvider);
            int outBubble = Theme.getColor(Theme.key_chat_outBubble, resourcesProvider);
            int inBubble = Theme.getColor(Theme.key_chat_inBubble, resourcesProvider);

            if (Color.alpha(wp) == 0) {
                colorA = night ? 0xFF151E27 : 0xFFD9E6F2;
                colorB = night ? 0xFF1D2C3D : 0xFF9AC58E;
            } else {
                colorA = wp;
                colorB = Color.alpha(wp1) != 0 ? wp1
                        : (Color.alpha(wp2) != 0 ? wp2 : ColorUtils.blendARGB(wp, night ? 0xFF0D141C : 0xFFB8D4EC, 0.45f));
            }
            accent1 = Color.alpha(linkAccent) != 0 ? linkAccent : (night ? 0xFF64A9FF : 0xFF3390EC);
            accent2 = Color.alpha(wp2) != 0 ? wp2 : ColorUtils.blendARGB(accent1, night ? 0xFF8EC5FF : 0xFF6BB5FF, 0.35f);
            accent3 = Color.alpha(outBubble) != 0 && outBubble != colorA
                    ? outBubble
                    : ColorUtils.blendARGB(accent1, night ? 0xFF9C7BF5 : 0xFF5C6BC0, 0.45f);
            surfaceBg = Color.alpha(inBubble) != 0
                    ? inBubble
                    : Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider);
            bgGradient = null;
            snapshotDirty = true;
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            bgGradient = null;
            snapshotDirty = true;
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            float limitX = Math.max(dp(90), getWidth() * 0.45f);
            float limitY = Math.max(dp(40), getHeight() * 0.25f);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = event.getX();
                    downY = event.getY();
                    startPanX = panX;
                    startPanY = panY;
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    if (!hasInteracted) {
                        hasInteracted = true;
                        hintAlpha.set(0f, false);
                    }
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = event.getX() - downX;
                    float dy = event.getY() - downY;
                    panX = Utilities.clamp(startPanX + dx, limitX, -limitX);
                    panY = Utilities.clamp(startPanY + dy, limitY, -limitY);
                    snapshotDirty = true;
                    invalidate();
                    onSceneDirty.run();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(false);
                    }
                    return true;
            }
            return super.onTouchEvent(event);
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            drawScenePrimitives(canvas, w, h, true);
        }

        private void drawScenePrimitives(Canvas canvas, float w, float h, boolean drawHint) {
            switch (scene) {
                case SCENE_SPLIT: {
                    float splitX = MathUtils.clamp(w * 0.5f + panX, dp(12), w - dp(12));
                    shapePaint.setShader(null);
                    shapePaint.setColor(0xFFFAFAFC);
                    canvas.drawRect(0, 0, splitX, h, shapePaint);
                    shapePaint.setColor(0xFF0A0D14);
                    canvas.drawRect(splitX, 0, w, h, shapePaint);

                    // Accent stripes & dark/light checker blocks to test per-word edge crossing
                    shapePaint.setColor(0xFF2B6EF2);
                    canvas.drawRect(splitX - dp(2), 0, splitX + dp(2), h, shapePaint);
                    shapePaint.setColor(0xFF141923);
                    canvas.drawRoundRect(splitX - dp(84), dp(14), splitX - dp(44), dp(42), dp(8), dp(8), shapePaint);
                    shapePaint.setColor(0xFFF3F6FA);
                    canvas.drawRoundRect(splitX + dp(44), dp(14), splitX + dp(84), dp(42), dp(8), dp(8), shapePaint);
                    break;
                }
                case SCENE_PHOTO: {
                    ensurePhotoAsset();
                    if (photoAssetSw != null && !photoAssetSw.isRecycled()) {
                        canvas.save();
                        canvas.translate(panX * 0.45f, panY * 0.45f);
                        bgPaint.setShader(null);
                        canvas.drawBitmap(photoAssetSw, null, new RectF(-dp(24), -dp(14), w + dp(24), h + dp(14)), null);
                        canvas.restore();
                    }
                    break;
                }
                case SCENE_NEON: {
                    if (bgGradient == null || gradW != (int) w || gradH != (int) h) {
                        gradW = (int) w;
                        gradH = (int) h;
                        bgGradient = new LinearGradient(0, 0, w, h,
                                new int[]{0xFF0E1325, 0xFF3E1C8A, 0xFF0C7B93, 0xFFF50057},
                                new float[]{0f, 0.35f, 0.72f, 1f}, Shader.TileMode.CLAMP);
                    }
                    bgPaint.setShader(bgGradient);
                    canvas.drawRect(0, 0, w, h, bgPaint);

                    canvas.save();
                    canvas.translate(panX, panY);
                    shapePaint.setColor(0xE600E5FF);
                    canvas.drawCircle(w * 0.25f, h * 0.45f, dp(34), shapePaint);
                    shapePaint.setColor(0xE6FFAB00);
                    canvas.drawCircle(w * 0.68f, h * 0.38f, dp(30), shapePaint);
                    shapePaint.setColor(0xE676FF03);
                    canvas.drawCircle(w * 0.48f, h * 0.75f, dp(24), shapePaint);
                    stripePaint.setStrokeWidth(dp(5));
                    stripePaint.setColor(0xB8FF4081);
                    for (int i = -3; i <= 5; i++) {
                        float sx = i * dp(38);
                        canvas.drawLine(sx, -h * 0.4f, sx + h * 0.8f, h * 1.4f, stripePaint);
                    }
                    canvas.restore();
                    break;
                }
                case SCENE_CONTRAST_FLIP: {
                    shapePaint.setShader(null);
                    int base = flipInverted ? 0xFFF6F8FC : 0xFF0B0E14;
                    int midLow = 0xFF5D6674;   // ~WCAG L 0.14
                    int midCross = 0xFF727B8A; // ~WCAG L 0.19
                    shapePaint.setColor(base);
                    canvas.drawRect(0, 0, w, h, shapePaint);
                    canvas.save();
                    canvas.translate(panX, panY);
                    shapePaint.setColor(midLow);
                    canvas.drawRoundRect(dp(18), dp(16), w * 0.48f, h - dp(16), dp(12), dp(12), shapePaint);
                    shapePaint.setColor(midCross);
                    canvas.drawRoundRect(w * 0.52f, dp(16), w - dp(18), h - dp(16), dp(12), dp(12), shapePaint);
                    canvas.restore();
                    break;
                }
                case SCENE_WALLPAPER:
                default: {
                    Drawable wp = Theme.getCachedWallpaperNonBlocking();
                    if (wp instanceof BitmapDrawable) {
                        Bitmap bmp = ((BitmapDrawable) wp).getBitmap();
                        if (bmp != null && !bmp.isRecycled()) {
                            canvas.save();
                            canvas.translate(panX * 0.35f, panY * 0.35f);
                            canvas.drawBitmap(bmp, null, new RectF(-dp(24), -dp(16), w + dp(24), h + dp(16)), null);
                            canvas.restore();
                        }
                    } else {
                        if (bgGradient == null || gradW != (int) w || gradH != (int) h) {
                            gradW = (int) w;
                            gradH = (int) h;
                            bgGradient = new LinearGradient(0, 0, w, h, colorA, colorB, Shader.TileMode.CLAMP);
                        }
                        bgPaint.setShader(bgGradient);
                        canvas.drawRect(0, 0, w, h, bgPaint);
                    }
                    canvas.save();
                    canvas.translate(panX, panY);
                    shapePaint.setColor(ColorUtils.setAlphaComponent(accent1, 0xCC));
                    canvas.drawCircle(w * 0.24f, h * 0.42f, dp(30), shapePaint);
                    shapePaint.setColor(ColorUtils.setAlphaComponent(accent3, 0xCC));
                    canvas.drawCircle(w * 0.68f, h * 0.34f, dp(26), shapePaint);
                    stripePaint.setStrokeWidth(dp(4));
                    stripePaint.setColor(ColorUtils.setAlphaComponent(accent2, 0x99));
                    for (int i = -3; i <= 5; i++) {
                        float sx = i * dp(44);
                        canvas.drawLine(sx, -h * 0.4f, sx + h * 0.8f, h * 1.4f, stripePaint);
                    }
                    float bubbleR = dp(10);
                    shapePaint.setColor(ColorUtils.blendARGB(surfaceBg, Color.WHITE, Theme.isCurrentThemeNight() ? 0.14f : 0.78f));
                    tmpRect.set(dp(18), dp(18), w * 0.54f, dp(46));
                    canvas.drawRoundRect(tmpRect, bubbleR, bubbleR, shapePaint);
                    shapePaint.setColor(accent1);
                    tmpRect.set(w * 0.46f, h - dp(54), w - dp(18), h - dp(24));
                    canvas.drawRoundRect(tmpRect, bubbleR, bubbleR, shapePaint);
                    canvas.restore();
                    break;
                }
            }

            if (drawHint) {
                float ha = hintAlpha.set(hasInteracted ? 0f : 1f);
                if (ha > 0.02f) {
                    String hint = LocaleController.getString(R.string.MirrlyGlassPreviewHint);
                    float tw = hintTextPaint.measureText(hint) + dp(18);
                    float left = (w - tw) / 2f;
                    float top = h - dp(22);
                    hintBgPaint.setColor(ColorUtils.setAlphaComponent(0xFF0E1117, (int) (0x86 * ha)));
                    tmpRect.set(left, top, left + tw, top + dp(17));
                    canvas.drawRoundRect(tmpRect, dp(8.5f), dp(8.5f), hintBgPaint);
                    float rimInset = dpf2(0.25f);
                    tmpRect.inset(rimInset, rimInset);
                    hintRimPaint.setColor(ColorUtils.setAlphaComponent(Color.WHITE, (int) (0x2E * ha)));
                    canvas.drawRoundRect(tmpRect, dp(8.5f) - rimInset, dp(8.5f) - rimInset, hintRimPaint);
                    hintTextPaint.setColor(ColorUtils.setAlphaComponent(0xFFF5F7FB, (int) (255 * ha)));
                    canvas.drawText(hint, w / 2f, top + dp(12f), hintTextPaint);
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Reusable Multi-Option Segment Cell (Quality, Contrast Profile, Halo Mode)
    // -------------------------------------------------------------------------

    private static class SegmentSelectorCell extends LinearLayout implements Theme.Colorable {

        private final Theme.ResourcesProvider resourcesProvider;
        private final TextView titleView;
        private final SlideChooseView slideView;
        private WeakReference<MirrlyCustomizationActivity> hostRef;
        private int boundId = -1;
        private boolean controlEnabled = true;

        SegmentSelectorCell(@NonNull Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setOrientation(VERTICAL);

            titleView = new TextView(context);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
            titleView.setSingleLine(true);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            addView(titleView, LayoutHelper.createLinear(
                    LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                    LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT,
                    18, 10, 18, 0
            ));

            slideView = new SlideChooseView(context, resourcesProvider);
            MirrlyUiKit.attachDisallowInterceptTouch(slideView);
            slideView.setCallback(new SlideChooseView.Callback() {
                @Override
                public void onOptionSelected(int index) {
                    if (!controlEnabled) {
                        syncFromConfig();
                        return;
                    }
                    MirrlyCustomizationActivity host = hostRef != null ? hostRef.get() : null;
                    if (host != null) {
                        host.onSegmentSelected(boundId, index);
                    }
                }
            });
            addView(slideView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, -2, 0, 2));
        }

        void bind(int id, MirrlyCustomizationActivity host) {
            this.boundId = id;
            this.hostRef = new WeakReference<>(host);
            syncFromConfig();
            updateEnabledState(false);
        }

        void syncFromConfig() {
            if (boundId == ID_CONTRAST_PROFILE_SELECTOR) {
                titleView.setText(LocaleController.getString(R.string.MirrlyContrastProfileTitle));
                slideView.setOptions(GlassContrastConfig.getContrastMode(),
                        LocaleController.getString(R.string.MirrlyContrastProfileSoft),
                        LocaleController.getString(R.string.MirrlyContrastProfileBalanced),
                        LocaleController.getString(R.string.MirrlyContrastProfileStrict),
                        LocaleController.getString(R.string.MirrlyContrastProfileCustom));
            } else if (boundId == ID_CONTRAST_HALO_SELECTOR) {
                titleView.setText(LocaleController.getString(R.string.MirrlyContrastHaloModeTitle));
                slideView.setOptions(GlassContrastConfig.getHaloMode(),
                        LocaleController.getString(R.string.MirrlyContrastHaloOff),
                        LocaleController.getString(R.string.MirrlyContrastHaloDarkMixed),
                        LocaleController.getString(R.string.MirrlyContrastHaloAuto),
                        LocaleController.getString(R.string.MirrlyContrastHaloAlways));
            } else if (boundId == ID_GLASS_QUALITY_SELECTOR) {
                titleView.setText(LocaleController.getString(R.string.MirrlyGlassQualityTitle));
                slideView.setOptions(MirrlyConfig.getGlassQualityProfile(),
                        LocaleController.getString(R.string.MirrlyGlassQualityEco),
                        LocaleController.getString(R.string.MirrlyGlassQualityBalanced),
                        LocaleController.getString(R.string.MirrlyGlassQualityMax));
            } else if (boundId == ID_LAUNCH_INTRO_STYLE_SELECTOR) {
                titleView.setText(LocaleController.getString(R.string.MirrlyLaunchIntroStyleTitle));
                slideView.setOptions(MirrlyConfig.getLaunchIntroStyle(),
                        LocaleController.getString(R.string.MirrlyLaunchIntroStyleSignature),
                        LocaleController.getString(R.string.MirrlyLaunchIntroStyleMinimal));
            }
        }

        void updateEnabledState(boolean animated) {
            boolean enabled;
            if (boundId == ID_GLASS_QUALITY_SELECTOR) {
                enabled = MirrlyConfig.isGlassBlurEnabled();
            } else if (boundId == ID_LAUNCH_INTRO_STYLE_SELECTOR) {
                enabled = MirrlyConfig.isLaunchIntroEnabled();
            } else {
                enabled = GlassContrastConfig.isEnabled();
            }
            controlEnabled = enabled;
            slideView.setEnabled(enabled);
            float targetAlpha = enabled ? 1.0f : 0.42f;
            if (animated && SharedConfig.animationsEnabled()) {
                animate().alpha(targetAlpha).setDuration(200).setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT).start();
            } else {
                animate().cancel();
                setAlpha(targetAlpha);
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    heightMeasureSpec
            );
        }

        @Override
        public void updateColors() {
            titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            slideView.invalidate();
        }

        public static class Factory extends UItem.UItemFactory<SegmentSelectorCell> {
            static {
                setup(new Factory());
            }

            @Override
            public SegmentSelectorCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                return new SegmentSelectorCell(context, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                MirrlyCustomizationActivity host = item.object instanceof WeakReference && ((WeakReference<?>) item.object).get() instanceof MirrlyCustomizationActivity
                        ? (MirrlyCustomizationActivity) ((WeakReference<?>) item.object).get() : null;
                ((SegmentSelectorCell) view).bind(item.id, host);
            }

            @Override
            public boolean isClickable() {
                return false;
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id;
            }

            static UItem of(int id, MirrlyCustomizationActivity host) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.object = new WeakReference<>(host);
                return item;
            }
        }
    }

    // -------------------------------------------------------------------------
    // Unified Descriptor-Driven Precision Studio Slider Cell
    // -------------------------------------------------------------------------

    private static class StudioSliderCell extends FrameLayout implements Theme.Colorable {

        private static final int FMT_PERCENT = 0;
        private static final int FMT_SIGNED_PERCENT = 1;
        private static final int FMT_DP = 2;
        private static final int FMT_DECIMAL_2 = 3;
        private static final int FMT_DECIMAL_2_DP = 4;
        private static final int FMT_CONTRAST_RATIO = 5;
        private static final int FMT_MS = 6;
        private static final int FMT_IOR = 7;

        private final Theme.ResourcesProvider resourcesProvider;
        private final TextView titleView;
        private final AnimatedTextView valueText;
        private final SeekBarView sizeBar;
        private WeakReference<MirrlyCustomizationActivity> hostRef;

        private int boundSliderId = -1;
        private int minValue = 0;
        private int maxValue = 100;
        private int stepValue = 1;
        private int formatKind = FMT_PERCENT;
        private boolean sliderEnabled = true;
        private int lastReportedValue = Integer.MIN_VALUE;
        private int themedOuterColor;

        StudioSliderCell(@NonNull Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setWillNotDraw(false);

            titleView = new TextView(context);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
            titleView.setSingleLine(true);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            addView(titleView, LayoutHelper.createFrame(
                    LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                    (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.TOP,
                    LocaleController.isRTL ? 88 : 18, 10,
                    LocaleController.isRTL ? 18 : 88, 0
            ));

            valueText = new AnimatedTextView(context, false, true, true);
            valueText.setAnimationProperties(.3f, 0, 200, CubicBezierInterpolator.EASE_OUT_QUINT);
            valueText.setTextSize(dp(14));
            valueText.setTypeface(AndroidUtilities.bold());
            valueText.setGravity(LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT);
            valueText.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteValueText, resourcesProvider));
            valueText.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(valueText, LayoutHelper.createFrame(
                    66, 22,
                    (LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP,
                    18, 10, 18, 0
            ));

            sizeBar = new SeekBarView(context, resourcesProvider) {
                @Override
                public boolean onTouchEvent(MotionEvent event) {
                    if (!sliderEnabled) {
                        return false;
                    }
                    if (event.getAction() == MotionEvent.ACTION_DOWN && getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    return super.onTouchEvent(event);
                }
            };
            sizeBar.setReportChanges(true);
            sizeBar.setDelegate(new SeekBarView.SeekBarViewDelegate() {
                @Override
                public void onSeekBarDrag(boolean stop, float progress) {
                    if (!sliderEnabled) {
                        return;
                    }
                    int raw = minValue + Math.round(((maxValue - minValue) * Utilities.clamp01(progress)) / (float) stepValue) * stepValue;
                    raw = Math.max(minValue, Math.min(maxValue, raw));
                    if (raw != lastReportedValue) {
                        AndroidUtilities.vibrateCursor(sizeBar);
                        lastReportedValue = raw;
                        valueText.setText(formatValue(raw), true);
                    }
                    MirrlyCustomizationActivity host = hostRef != null ? hostRef.get() : null;
                    if (host != null) {
                        host.onSliderChanged(boundSliderId, raw, stop);
                    }
                }

                @Override
                public CharSequence getContentDescription() {
                    return titleView.getText();
                }

                @Override
                public int getStepsCount() {
                    return Math.max(1, (maxValue - minValue) / stepValue);
                }
            });
            addView(sizeBar, LayoutHelper.createFrame(
                    LayoutHelper.MATCH_PARENT, 34,
                    Gravity.BOTTOM,
                    8, 0, 8, 2
            ));
        }

        void bindSlider(int sliderId, MirrlyCustomizationActivity host) {
            this.hostRef = new WeakReference<>(host);
            if (this.boundSliderId == sliderId) {
                updateEnabledState(false);
                syncFromConfig(false);
                return;
            }
            this.boundSliderId = sliderId;
            int separators = 0;
            switch (sliderId) {
                // Contrast sliders
                case ID_SLIDER_CONTRAST_CROSSOVER:
                    titleView.setText(LocaleController.getString(R.string.MirrlyContrastCrossover));
                    minValue = 10; maxValue = 30; stepValue = 1; formatKind = FMT_DECIMAL_2;
                    break;
                case ID_SLIDER_CONTRAST_BIAS:
                    titleView.setText(LocaleController.getString(R.string.MirrlyContrastBias));
                    minValue = -100; maxValue = 100; stepValue = 5; formatKind = FMT_SIGNED_PERCENT;
                    break;
                case ID_SLIDER_CONTRAST_MIN_RATIO:
                    titleView.setText(LocaleController.getString(R.string.MirrlyContrastMinRatio));
                    minValue = 30; maxValue = 70; stepValue = 1; formatKind = FMT_CONTRAST_RATIO;
                    break;
                case ID_SLIDER_CONTRAST_ALPHA_INF:
                    titleView.setText(LocaleController.getString(R.string.MirrlyContrastAlphaInfluence));
                    minValue = 0; maxValue = 100; stepValue = 5; formatKind = FMT_PERCENT;
                    break;
                case ID_SLIDER_GRADIENT_DELTA:
                    titleView.setText(LocaleController.getString(R.string.MirrlyContrastGradDelta));
                    minValue = 2; maxValue = 25; stepValue = 1; formatKind = FMT_DECIMAL_2;
                    break;
                case ID_SLIDER_GRADIENT_SPAN:
                    titleView.setText(LocaleController.getString(R.string.MirrlyContrastGradSpan));
                    minValue = 12; maxValue = 48; stepValue = 2; formatKind = FMT_DP;
                    break;
                case ID_SLIDER_GRADIENT_SOFTNESS:
                    titleView.setText(LocaleController.getString(R.string.MirrlyContrastGradSoftness));
                    minValue = 0; maxValue = 100; stepValue = 5; formatKind = FMT_PERCENT;
                    break;
                case ID_SLIDER_HALO_STRENGTH:
                    titleView.setText(LocaleController.getString(R.string.MirrlyContrastHaloStrength));
                    minValue = 0; maxValue = 100; stepValue = 5; formatKind = FMT_PERCENT;
                    break;
                case ID_SLIDER_HALO_RADIUS:
                    titleView.setText(LocaleController.getString(R.string.MirrlyContrastHaloRadius));
                    minValue = 50; maxValue = 250; stepValue = 5; formatKind = FMT_DECIMAL_2_DP;
                    break;
                case ID_SLIDER_HYSTERESIS:
                    titleView.setText(LocaleController.getString(R.string.MirrlyContrastHysteresis));
                    minValue = 0; maxValue = 100; stepValue = 5; formatKind = FMT_PERCENT;
                    break;
                case ID_SLIDER_SMOOTH_MS:
                    titleView.setText(LocaleController.getString(R.string.MirrlyContrastSmoothMs));
                    minValue = 0; maxValue = 350; stepValue = 10; formatKind = FMT_MS;
                    break;
                case ID_SLIDER_ACCENT_PRESERVE:
                    titleView.setText(LocaleController.getString(R.string.MirrlyContrastAccentPreserve));
                    minValue = 0; maxValue = 100; stepValue = 5; formatKind = FMT_PERCENT;
                    break;

                // Glass sliders
                case ID_GLASS_SLIDER_BLUR:
                    titleView.setText(LocaleController.getString(R.string.MirrlyGlassParamBlur));
                    minValue = 25; maxValue = 200; stepValue = 5; formatKind = FMT_PERCENT;
                    break;
                case ID_GLASS_SLIDER_OPACITY:
                    titleView.setText(LocaleController.getString(R.string.MirrlyGlassParamOpacity));
                    minValue = 10; maxValue = 140; stepValue = 5; formatKind = FMT_PERCENT;
                    break;
                case ID_GLASS_SLIDER_DARK_OPACITY:
                    titleView.setText(LocaleController.getString(R.string.MirrlyGlassParamDarkOpacity));
                    minValue = -30; maxValue = 40; stepValue = 5; formatKind = FMT_SIGNED_PERCENT;
                    break;
                case ID_GLASS_SLIDER_SATURATION:
                    titleView.setText(LocaleController.getString(R.string.MirrlyGlassParamSaturation));
                    minValue = 0; maxValue = 200; stepValue = 5; formatKind = FMT_PERCENT;
                    break;
                case ID_GLASS_SLIDER_REFRACT:
                    titleView.setText(LocaleController.getString(R.string.MirrlyGlassParamRefraction));
                    minValue = 0; maxValue = 200; stepValue = 5; formatKind = FMT_PERCENT;
                    break;
                case ID_GLASS_SLIDER_IOR:
                    titleView.setText(LocaleController.getString(R.string.MirrlyGlassParamIor));
                    minValue = 70; maxValue = 150; stepValue = 5; formatKind = FMT_IOR;
                    break;
                case ID_GLASS_SLIDER_THICKNESS:
                    titleView.setText(LocaleController.getString(R.string.MirrlyGlassParamThickness));
                    minValue = 2; maxValue = 24; stepValue = 1; formatKind = FMT_DP;
                    separators = maxValue - minValue + 1;
                    break;
                case ID_GLASS_SLIDER_RIM:
                    titleView.setText(LocaleController.getString(R.string.MirrlyGlassParamRim));
                    minValue = 0; maxValue = 200; stepValue = 5; formatKind = FMT_PERCENT;
                    break;
                case ID_GLASS_SLIDER_SHADOW:
                    titleView.setText(LocaleController.getString(R.string.MirrlyGlassParamShadow));
                    minValue = 0; maxValue = 200; stepValue = 5; formatKind = FMT_PERCENT;
                    break;

                // Appearance sliders
                case ID_BUBBLE_RADIUS_SLIDER:
                    titleView.setText(LocaleController.getString(R.string.MirrlyCustomizationBubbleRadius));
                    minValue = 0; maxValue = 17; stepValue = 1; formatKind = FMT_DP;
                    separators = maxValue - minValue + 1;
                    break;
                case ID_FONT_SIZE_SLIDER:
                    titleView.setText(LocaleController.getString(R.string.MirrlyCustomizationFontSize));
                    minValue = 12; maxValue = 24; stepValue = 1; formatKind = FMT_DP;
                    separators = maxValue - minValue + 1;
                    break;
            }
            sizeBar.setSeparatorsCount(separators);
            updateEnabledState(false);
            syncFromConfig(false);
        }

        private int readCurrentValue() {
            switch (boundSliderId) {
                case ID_SLIDER_CONTRAST_CROSSOVER:
                    return Math.round(GlassContrastConfig.getCrossoverWcag() * 100f);
                case ID_SLIDER_CONTRAST_BIAS:
                    return Math.round(GlassContrastConfig.getPolarityBias() * 100f);
                case ID_SLIDER_CONTRAST_MIN_RATIO:
                    return Math.round(GlassContrastConfig.getMinContrastRatio() * 10f);
                case ID_SLIDER_CONTRAST_ALPHA_INF:
                    return Math.round(GlassContrastConfig.getAlphaInfluence() * 100f);
                case ID_SLIDER_GRADIENT_DELTA:
                    return Math.round(GlassContrastConfig.getGradientSensitivityDelta() * 100f);
                case ID_SLIDER_GRADIENT_SPAN:
                    return GlassContrastConfig.getGradientMinSpanDp();
                case ID_SLIDER_GRADIENT_SOFTNESS:
                    return Math.round(GlassContrastConfig.getGradientSoftness() * 100f);
                case ID_SLIDER_HALO_STRENGTH:
                    return Math.round(GlassContrastConfig.getHaloStrength() * 100f);
                case ID_SLIDER_HALO_RADIUS:
                    return Math.round(GlassContrastConfig.getHaloRadiusDp() * 100f);
                case ID_SLIDER_HYSTERESIS:
                    return Math.round(GlassContrastConfig.getHysteresisStrength() * 100f);
                case ID_SLIDER_SMOOTH_MS:
                    return GlassContrastConfig.getTransitionSmoothMs();
                case ID_SLIDER_ACCENT_PRESERVE:
                    return Math.round(GlassContrastConfig.getAccentPreservation() * 100f);
                case ID_GLASS_SLIDER_BLUR:
                    return Math.round(MirrlyConfig.getGlassBlurScale() * 100f);
                case ID_GLASS_SLIDER_OPACITY:
                    return Math.round(MirrlyConfig.getGlassOpacityScale() * 100f);
                case ID_GLASS_SLIDER_DARK_OPACITY:
                    return Math.round(MirrlyConfig.getGlassDarkOpacityBoost() * 100f);
                case ID_GLASS_SLIDER_SATURATION:
                    return Math.round(MirrlyConfig.getGlassSaturationScale() * 100f);
                case ID_GLASS_SLIDER_REFRACT:
                    return Math.round(MirrlyConfig.getGlassRefractScale() * 100f);
                case ID_GLASS_SLIDER_IOR:
                    return Math.round(MirrlyConfig.getGlassRefractIndexScale() * 100f);
                case ID_GLASS_SLIDER_THICKNESS:
                    return MirrlyConfig.getGlassThicknessDp();
                case ID_GLASS_SLIDER_RIM:
                    return Math.round(MirrlyConfig.getGlassRimScale() * 100f);
                case ID_GLASS_SLIDER_SHADOW:
                    return Math.round(MirrlyConfig.getGlassShadowScale() * 100f);
                case ID_BUBBLE_RADIUS_SLIDER:
                    return SharedConfig.bubbleRadius;
                case ID_FONT_SIZE_SLIDER:
                    return SharedConfig.fontSize;
                default:
                    return minValue;
            }
        }

        private boolean computeEnabled() {
            if (boundSliderId == ID_BUBBLE_RADIUS_SLIDER || boundSliderId == ID_FONT_SIZE_SLIDER
                    || boundSliderId == ID_GLASS_SLIDER_RIM || boundSliderId == ID_GLASS_SLIDER_SHADOW) {
                return true;
            }
            if (boundSliderId >= 200 && boundSliderId < 300) {
                if (!GlassContrastConfig.isEnabled()) {
                    return false;
                }
                if (boundSliderId == ID_SLIDER_GRADIENT_DELTA
                        || boundSliderId == ID_SLIDER_GRADIENT_SPAN
                        || boundSliderId == ID_SLIDER_GRADIENT_SOFTNESS) {
                    return GlassContrastConfig.isGradientEnabled();
                }
                if (boundSliderId == ID_SLIDER_HALO_STRENGTH || boundSliderId == ID_SLIDER_HALO_RADIUS) {
                    return GlassContrastConfig.getHaloMode() != GlassContrastConfig.HALO_MODE_OFF;
                }
                return true;
            }
            if (!MirrlyConfig.isGlassBlurEnabled()) {
                return false;
            }
            if (boundSliderId == ID_GLASS_SLIDER_REFRACT
                    || boundSliderId == ID_GLASS_SLIDER_IOR
                    || boundSliderId == ID_GLASS_SLIDER_THICKNESS) {
                return MirrlyConfig.isGlassLiquidEnabled();
            }
            return true;
        }

        void updateEnabledState(boolean animated) {
            boolean nextEnabled = computeEnabled();
            sliderEnabled = nextEnabled;
            float targetAlpha = nextEnabled ? 1.0f : 0.42f;
            if (animated && SharedConfig.animationsEnabled()) {
                animate().alpha(targetAlpha).setDuration(200).setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT).start();
            } else {
                animate().cancel();
                setAlpha(targetAlpha);
            }
        }

        void syncFromConfig(boolean animated) {
            if (sizeBar == null || sizeBar.isDragging() || boundSliderId < 0) {
                return;
            }
            int current = Math.max(minValue, Math.min(maxValue, readCurrentValue()));
            lastReportedValue = current;
            float progress = (current - minValue) / (float) Math.max(1, maxValue - minValue);
            sizeBar.setProgress(progress, animated);
            valueText.setText(formatValue(current), animated);
        }

        private String formatValue(int val) {
            switch (formatKind) {
                case FMT_SIGNED_PERCENT:
                    return (val > 0 ? "+" : "") + val + "%";
                case FMT_DP:
                    return val + " dp";
                case FMT_DECIMAL_2:
                    return String.format(Locale.US, "%.2f", val / 100f);
                case FMT_DECIMAL_2_DP:
                    return String.format(Locale.US, "%.2f dp", val / 100f);
                case FMT_CONTRAST_RATIO:
                    return String.format(Locale.US, "%.1f:1", val / 10f);
                case FMT_MS:
                    return val + " ms";
                case FMT_IOR:
                    return String.format(Locale.US, "%.2f", 1.5f * (val / 100f));
                case FMT_PERCENT:
                default:
                    return val + "%";
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(dp(64), MeasureSpec.EXACTLY)
            );
            if (sizeBar != null && !sizeBar.isDragging() && boundSliderId >= 0) {
                int current = Math.max(minValue, Math.min(maxValue, readCurrentValue()));
                float progress = (current - minValue) / (float) Math.max(1, maxValue - minValue);
                sizeBar.setProgress(progress, false);
            }
        }

        @Override
        public void updateColors() {
            int outer = Theme.getColor(Theme.key_player_progress, resourcesProvider);
            if (outer != themedOuterColor) {
                themedOuterColor = outer;
                sizeBar.setOuterColor(outer);
            }
            titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            valueText.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteValueText, resourcesProvider), false);
            sizeBar.invalidate();
            invalidate();
        }

        @Override
        public void addColorKeys(HashSet<Integer> colors) {
            colors.add(Theme.key_player_progress);
            colors.add(Theme.key_windowBackgroundWhiteBlackText);
            colors.add(Theme.key_windowBackgroundWhiteValueText);
        }

        public static class Factory extends UItem.UItemFactory<StudioSliderCell> {
            static {
                setup(new Factory());
            }

            @Override
            public StudioSliderCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                return new StudioSliderCell(context, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                MirrlyCustomizationActivity host = item.object instanceof WeakReference && ((WeakReference<?>) item.object).get() instanceof MirrlyCustomizationActivity
                        ? (MirrlyCustomizationActivity) ((WeakReference<?>) item.object).get() : null;
                ((StudioSliderCell) view).bindSlider(item.id, host);
            }

            @Override
            public boolean isClickable() {
                return false;
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id;
            }

            static UItem of(int id, MirrlyCustomizationActivity host) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.object = new WeakReference<>(host);
                return item;
            }
        }
    }

    // -------------------------------------------------------------------------
    // Native Preview Cell Factories (Tab 3: Chat Appearance & App Icons)
    // -------------------------------------------------------------------------

    public static class ChatPreviewFactory extends UItem.UItemFactory<ThemePreviewMessagesCell> {
        static {
            setup(new ChatPreviewFactory());
        }

        @Override
        public ThemePreviewMessagesCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
            BaseFragment host = listView instanceof MirrlyUiKit.HeroCardView.HostProvider
                    ? ((MirrlyUiKit.HeroCardView.HostProvider) listView).getMirrlyHeroHost()
                    : null;
            ThemePreviewMessagesCell cell = new ThemePreviewMessagesCell(
                    context,
                    host != null ? host.getParentLayout() : null,
                    1,
                    0,
                    resourcesProvider
            ) {
                @Override
                public boolean onInterceptTouchEvent(MotionEvent ev) {
                    return false;
                }

                @Override
                public boolean onTouchEvent(MotionEvent event) {
                    return false;
                }
            };
            cell.customAnimation = true;
            cell.setLayoutParams(new RecyclerListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            cell.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(16));
                }
            });
            cell.setClipToOutline(true);
            return cell;
        }

        @Override
        public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
            view.invalidate();
        }

        @Override
        public boolean isClickable() {
            return false;
        }

        @Override
        public boolean equals(UItem a, UItem b) {
            return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
        }

        @Override
        public boolean contentsEquals(UItem a, UItem b) {
            return true;
        }

        public static UItem of(int id, MirrlyCustomizationActivity host) {
            UItem item = UItem.ofFactory(ChatPreviewFactory.class);
            item.id = id;
            item.object = new WeakReference<>(host);
            return item;
        }
    }

    public static class AppIconsCellFactory extends UItem.UItemFactory<AppIconsSelectorCell> {
        static {
            setup(new AppIconsCellFactory());
        }

        @Override
        public AppIconsSelectorCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
            BaseFragment fragment = null;
            if (listView instanceof MirrlyUiKit.HeroCardView.HostProvider) {
                fragment = ((MirrlyUiKit.HeroCardView.HostProvider) listView).getMirrlyHeroHost();
            }
            AppIconsSelectorCell cell = new AppIconsSelectorCell(context, fragment, currentAccount);
            cell.setLayoutParams(new RecyclerListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return cell;
        }

        @Override
        public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
        }

        @Override
        public boolean isClickable() {
            return false;
        }

        @Override
        public boolean equals(UItem a, UItem b) {
            return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
        }

        @Override
        public boolean contentsEquals(UItem a, UItem b) {
            return true;
        }

        public static UItem of(int id, MirrlyCustomizationActivity host) {
            UItem item = UItem.ofFactory(AppIconsCellFactory.class);
            item.id = id;
            item.object = new WeakReference<>(host);
            return item;
        }
    }
}
