package org.telegram.messenger.mirrly;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.exteragram.messenger.plugins.Plugin;
import com.exteragram.messenger.plugins.PluginsController;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.SimpleTextView;
import org.telegram.ui.Components.RLottieDrawable;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.glass.GlassTabView;
import org.telegram.ui.MainTabsLayout;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Runtime registry and metadata extractor for third-party plugin views injected into
 * {@link MainTabsLayout} (main bottom navigation bar).
 */
public final class MirrlyBottomBarPluginRegistry {

    public static final int PLUGIN_MODE_BAR = MirrlyInterfaceConfig.PLUGIN_MODE_BAR;
    public static final int PLUGIN_MODE_CIRCLE_ONLY = MirrlyInterfaceConfig.PLUGIN_MODE_CIRCLE_ONLY;
    public static final int PLUGIN_MODE_HIDDEN = MirrlyInterfaceConfig.PLUGIN_MODE_HIDDEN;

    private static final ThreadLocal<String> ACTIVE_HOOK_PLUGIN_ID = new ThreadLocal<>();

    public static final class DetectedPluginTab {
        @NonNull public final String key;
        @Nullable public final String pluginId;
        @Nullable public final String pluginName;
        @NonNull public final String label;
        @DrawableRes public final int iconRes;
        @Nullable public final GlassTabView.TabAnimation tabAnimation;
        @Nullable public final Drawable.ConstantState iconDrawableState;
        public final int mode;
        public final boolean attachedInBar;
        public final boolean pluginRequestedVisible;
        public final int orderIndex;

        public DetectedPluginTab(
                @NonNull String key,
                @Nullable String pluginId,
                @Nullable String pluginName,
                @NonNull String label,
                @DrawableRes int iconRes,
                @Nullable GlassTabView.TabAnimation tabAnimation,
                @Nullable Drawable.ConstantState iconDrawableState,
                int mode,
                boolean attachedInBar,
                boolean pluginRequestedVisible,
                int orderIndex
        ) {
            this.key = key;
            this.pluginId = pluginId;
            this.pluginName = pluginName;
            this.label = label;
            this.iconRes = iconRes;
            this.tabAnimation = tabAnimation;
            this.iconDrawableState = iconDrawableState;
            this.mode = mode;
            this.attachedInBar = attachedInBar;
            this.pluginRequestedVisible = pluginRequestedVisible;
            this.orderIndex = orderIndex;
        }
    }

    private static final class LiveExternalTab {
        @NonNull final WeakReference<View> viewRef;
        @NonNull String key;
        @Nullable String pluginId;
        @Nullable String pluginName;
        @NonNull String label = "";
        @DrawableRes int iconRes;
        @Nullable GlassTabView.TabAnimation tabAnimation;
        @Nullable Drawable.ConstantState iconDrawableState;
        boolean pluginRequestedVisible;
        boolean persisted;
        boolean persistedExplicit;
        int orderIndex;
        boolean hasExplicitIdentity;

        LiveExternalTab(@NonNull View view, @NonNull String initialKey) {
            this.viewRef = new WeakReference<>(view);
            this.key = initialKey;
        }
    }

    private static final Object LOCK = new Object();
    @Nullable private static WeakReference<MainTabsLayout> activeLayoutRef;
    private static final ArrayList<LiveExternalTab> LIVE_TABS = new ArrayList<>();
    private static int sessionSequenceCounter = 0;

    private MirrlyBottomBarPluginRegistry() {
    }

    @Nullable
    public static String enterPluginHookScope(@Nullable String pluginId) {
        String prev = ACTIVE_HOOK_PLUGIN_ID.get();
        if (pluginId != null && !pluginId.isEmpty()) {
            ACTIVE_HOOK_PLUGIN_ID.set(pluginId);
        }
        return prev;
    }

    public static void exitPluginHookScope(@Nullable String previousPluginId) {
        if (previousPluginId == null) {
            ACTIVE_HOOK_PLUGIN_ID.remove();
        } else {
            ACTIVE_HOOK_PLUGIN_ID.set(previousPluginId);
        }
    }

    @Nullable
    public static String getCurrentPluginHookId() {
        return ACTIVE_HOOK_PLUGIN_ID.get();
    }

    public static void attachMainLayout(@NonNull MainTabsLayout layout) {
        synchronized (LOCK) {
            MainTabsLayout prev = activeLayoutRef != null ? activeLayoutRef.get() : null;
            if (prev != layout) {
                LIVE_TABS.clear();
                sessionSequenceCounter = 0;
                activeLayoutRef = new WeakReference<>(layout);
            }
        }
    }

    public static void detachMainLayout(@NonNull MainTabsLayout layout) {
        synchronized (LOCK) {
            MainTabsLayout prev = activeLayoutRef != null ? activeLayoutRef.get() : null;
            if (prev == layout) {
                LIVE_TABS.clear();
                activeLayoutRef = null;
            }
        }
    }

    /**
     * Registers or updates an external view added into {@link MainTabsLayout}.
     * Returns true if registry metadata changed cleanly enough to warrant a UI/settings update.
     */
    public static boolean registerOrUpdateExternalView(
            @NonNull MainTabsLayout layout,
            @NonNull View view,
            int childOrder,
            @Nullable Boolean explicitRequestedVisible
    ) {
        boolean metadataChanged = false;
        String persistKey = null;
        String migrateFromKey = null;
        String persistLabel = null;
        String persistPluginId = null;

        synchronized (LOCK) {
            attachMainLayoutIfUnset(layout);
            cleanupDeadEntriesLocked();

            LiveExternalTab entry = findLiveEntryLocked(view);
            boolean isNew = entry == null;
            if (isNew) {
                String hookPluginId = getCurrentPluginHookId();
                entry = new LiveExternalTab(view, "");
                entry.pluginId = hookPluginId;
                entry.orderIndex = sessionSequenceCounter++;
                entry.pluginRequestedVisible = explicitRequestedVisible != null
                        ? explicitRequestedVisible
                        : (view.getVisibility() == View.VISIBLE);
                LIVE_TABS.add(entry);
            } else {
                if (entry.pluginId == null) {
                    String hookPluginId = getCurrentPluginHookId();
                    if (hookPluginId != null) {
                        entry.pluginId = hookPluginId;
                        metadataChanged = true;
                    }
                }
                if (explicitRequestedVisible != null && entry.pluginRequestedVisible != explicitRequestedVisible) {
                    entry.pluginRequestedVisible = explicitRequestedVisible;
                    metadataChanged = true;
                }
            }

            if (childOrder >= 0) {
                entry.orderIndex = childOrder;
            }

            if (entry.pluginId != null && TextUtils.isEmpty(entry.pluginName)) {
                entry.pluginName = resolvePluginDisplayName(entry.pluginId);
            }

            String prevKey = entry.key;
            String prevLabel = entry.label;
            int prevIconRes = entry.iconRes;
            GlassTabView.TabAnimation prevAnim = entry.tabAnimation;
            boolean wasPersistedExplicit = entry.persistedExplicit;

            extractVisualMetadata(view, entry);
            String resolvedKey = computeStableKeyLocked(view, entry);
            if (!resolvedKey.equals(prevKey)) {
                entry.key = resolvedKey;
                metadataChanged = true;
            }
            if (!TextUtils.equals(prevLabel, entry.label)
                    || prevIconRes != entry.iconRes
                    || prevAnim != entry.tabAnimation) {
                metadataChanged = true;
            }

            boolean shouldPersistNow = !TextUtils.isEmpty(entry.key)
                    && (entry.hasExplicitIdentity || entry.pluginRequestedVisible || !TextUtils.isEmpty(entry.label));
            if (shouldPersistNow && (!entry.persisted || !resolvedKey.equals(prevKey) || !TextUtils.equals(prevLabel, entry.label))) {
                if (entry.persisted && !wasPersistedExplicit && entry.hasExplicitIdentity && !TextUtils.isEmpty(prevKey) && !resolvedKey.equals(prevKey)) {
                    migrateFromKey = prevKey;
                }
                entry.persisted = true;
                entry.persistedExplicit = entry.hasExplicitIdentity;
                persistKey = entry.key;
                persistLabel = entry.label;
                persistPluginId = entry.pluginId;
                metadataChanged = true;
            } else if (isNew) {
                metadataChanged = true;
            }
        }

        if (migrateFromKey != null && persistKey != null) {
            MirrlyInterfaceConfig.migrateBottomBarPluginKey(migrateFromKey, persistKey, persistLabel, persistPluginId);
        } else if (persistKey != null) {
            MirrlyInterfaceConfig.recordDetectedBottomBarPlugin(persistKey, persistLabel, persistPluginId);
        }
        return metadataChanged;
    }

    public static void unregisterExternalView(@NonNull MainTabsLayout layout, @NonNull View view) {
        boolean removed = false;
        synchronized (LOCK) {
            MainTabsLayout active = activeLayoutRef != null ? activeLayoutRef.get() : null;
            if (active != null && active != layout) {
                return;
            }
            Iterator<LiveExternalTab> it = LIVE_TABS.iterator();
            while (it.hasNext()) {
                LiveExternalTab entry = it.next();
                View v = entry.viewRef.get();
                if (v == null || v == view) {
                    it.remove();
                    if (v == view) {
                        removed = true;
                    }
                }
            }
        }
        if (removed) {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyBottomBarConfigChanged);
        }
    }

    @Nullable
    public static String getKeyForView(@NonNull View view) {
        synchronized (LOCK) {
            cleanupDeadEntriesLocked();
            LiveExternalTab entry = findLiveEntryLocked(view);
            return entry != null && !entry.key.isEmpty() ? entry.key : null;
        }
    }

    public static boolean isRequestedVisible(@NonNull View view) {
        synchronized (LOCK) {
            cleanupDeadEntriesLocked();
            LiveExternalTab entry = findLiveEntryLocked(view);
            if (entry != null) {
                return entry.pluginRequestedVisible;
            }
        }
        return view.getVisibility() == View.VISIBLE;
    }

    public static boolean isExternalViewShownAsBarItem(@NonNull View view) {
        synchronized (LOCK) {
            cleanupDeadEntriesLocked();
            LiveExternalTab entry = findLiveEntryLocked(view);
            if (entry == null || !entry.pluginRequestedVisible || TextUtils.isEmpty(entry.key)) {
                return false;
            }
            if (!isLiveEntryActivePluginLocked(entry)) {
                return false;
            }
            return MirrlyInterfaceConfig.getBottomBarPluginMode(entry.key) == PLUGIN_MODE_BAR;
        }
    }

    public static boolean isExternalViewShownWhenCircleExpanded(@NonNull View view) {
        synchronized (LOCK) {
            cleanupDeadEntriesLocked();
            LiveExternalTab entry = findLiveEntryLocked(view);
            if (entry == null || !entry.pluginRequestedVisible || TextUtils.isEmpty(entry.key)) {
                return false;
            }
            if (!isLiveEntryActivePluginLocked(entry)) {
                return false;
            }
            int mode = MirrlyInterfaceConfig.getBottomBarPluginMode(entry.key);
            return mode == PLUGIN_MODE_BAR || mode == PLUGIN_MODE_CIRCLE_ONLY;
        }
    }

    public static int getBarVisiblePluginTabsCount() {
        return countActiveTabsByMode(PLUGIN_MODE_BAR);
    }

    public static int getCircleOnlyPluginTabsCount() {
        return countActiveTabsByMode(PLUGIN_MODE_CIRCLE_ONLY);
    }

    private static int countActiveTabsByMode(int targetMode) {
        ArrayList<DetectedPluginTab> tabs = getDetectedPluginTabs(true);
        int count = 0;
        for (int i = 0; i < tabs.size(); i++) {
            DetectedPluginTab tab = tabs.get(i);
            if (tab.attachedInBar && tab.pluginRequestedVisible && tab.mode == targetMode) {
                count++;
            }
        }
        return count;
    }

    @NonNull
    public static ArrayList<DetectedPluginTab> getDetectedPluginTabs(boolean includeDetachedActivePlugins) {
        Map<String, MirrlyInterfaceConfig.StoredPluginTab> storedMap = MirrlyInterfaceConfig.getStoredBottomBarPluginRecords();
        ArrayList<DetectedPluginTab> result = new ArrayList<>();
        LinkedHashMap<String, DetectedPluginTab> byKey = new LinkedHashMap<>();

        synchronized (LOCK) {
            cleanupDeadEntriesLocked();
            int unnamedIdx = 1;
            for (int i = 0; i < LIVE_TABS.size(); i++) {
                LiveExternalTab live = LIVE_TABS.get(i);
                View v = live.viewRef.get();
                if (v == null) {
                    continue;
                }
                if (live.pluginId != null && TextUtils.isEmpty(live.pluginName)) {
                    live.pluginName = resolvePluginDisplayName(live.pluginId);
                }
                if (TextUtils.isEmpty(live.key)) {
                    continue;
                }
                if (!isLiveEntryActivePluginLocked(live)) {
                    continue;
                }
                MirrlyInterfaceConfig.StoredPluginTab stored = storedMap.get(live.key);
                int mode = stored != null ? stored.mode : MirrlyInterfaceConfig.getBottomBarPluginMode(live.key);
                String label = resolveDisplayLabel(live.label, live.pluginName, stored != null ? stored.label : null, unnamedIdx++);
                DetectedPluginTab snapshot = new DetectedPluginTab(
                        live.key,
                        live.pluginId,
                        live.pluginName,
                        label,
                        live.iconRes,
                        live.tabAnimation,
                        live.iconDrawableState,
                        mode,
                        true,
                        live.pluginRequestedVisible,
                        live.orderIndex
                );
                byKey.put(live.key, snapshot);
            }
        }

        if (includeDetachedActivePlugins) {
            int idx = byKey.size() + 1;
            for (MirrlyInterfaceConfig.StoredPluginTab stored : storedMap.values()) {
                if (stored == null || TextUtils.isEmpty(stored.key) || byKey.containsKey(stored.key)) {
                    continue;
                }
                if (TextUtils.isEmpty(stored.pluginId) || !isPluginEnabled(stored.pluginId)) {
                    continue;
                }
                String pName = resolvePluginDisplayName(stored.pluginId);
                String label = resolveDisplayLabel(stored.label, pName, null, idx++);
                byKey.put(stored.key, new DetectedPluginTab(
                        stored.key,
                        stored.pluginId,
                        pName,
                        label,
                        0,
                        null,
                        null,
                        stored.mode,
                        false,
                        true,
                        idx
                ));
            }
        }

        result.addAll(byKey.values());
        return result;
    }

    @NonNull
    public static ArrayList<DetectedPluginTab> getCircleOnlyActiveTabs() {
        ArrayList<DetectedPluginTab> all = getDetectedPluginTabs(false);
        ArrayList<DetectedPluginTab> filtered = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            DetectedPluginTab tab = all.get(i);
            if (tab.attachedInBar && tab.pluginRequestedVisible && tab.mode == PLUGIN_MODE_CIRCLE_ONLY) {
                filtered.add(tab);
            }
        }
        return filtered;
    }

    @Nullable
    public static DetectedPluginTab findPrimaryCirclePluginTab() {
        ArrayList<DetectedPluginTab> all = getDetectedPluginTabs(false);
        DetectedPluginTab firstBar = null;
        for (int i = 0; i < all.size(); i++) {
            DetectedPluginTab tab = all.get(i);
            if (!tab.attachedInBar || !tab.pluginRequestedVisible) {
                continue;
            }
            if (tab.mode == PLUGIN_MODE_CIRCLE_ONLY) {
                return tab;
            }
            if (tab.mode == PLUGIN_MODE_BAR && firstBar == null) {
                firstBar = tab;
            }
        }
        return firstBar;
    }

    public static boolean performClick(@Nullable String key) {
        if (TextUtils.isEmpty(key)) {
            return false;
        }
        View target = null;
        synchronized (LOCK) {
            cleanupDeadEntriesLocked();
            for (int i = 0; i < LIVE_TABS.size(); i++) {
                LiveExternalTab live = LIVE_TABS.get(i);
                if (key.equals(live.key)) {
                    target = live.viewRef.get();
                    break;
                }
            }
        }
        if (target == null) {
            return false;
        }
        return target.performClick();
    }

    @Nullable
    public static Drawable buildPreviewDrawable(@NonNull Context context, @NonNull DetectedPluginTab tab) {
        if (tab.iconRes != 0) {
            try {
                Drawable d = context.getDrawable(tab.iconRes);
                if (d != null) {
                    return d.mutate();
                }
            } catch (Throwable ignored) {
            }
        }
        if (tab.tabAnimation != null && tab.tabAnimation.iconStatic > 0) {
            try {
                Drawable d = context.getDrawable(tab.tabAnimation.iconStatic);
                if (d != null) {
                    return d.mutate();
                }
            } catch (Throwable ignored) {
            }
        }
        if (tab.iconDrawableState != null) {
            try {
                Drawable d = tab.iconDrawableState.newDrawable(context.getResources());
                if (d != null && !(d instanceof RLottieDrawable)) {
                    return d.mutate();
                }
            } catch (Throwable ignored) {
            }
        }
        int mappedRes = mapTabAnimationToDrawableRes(tab.tabAnimation);
        if (mappedRes != 0) {
            try {
                Drawable d = context.getDrawable(mappedRes);
                if (d != null) {
                    return d.mutate();
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            Drawable d = context.getDrawable(R.drawable.msg_plugins);
            return d != null ? d.mutate() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @DrawableRes
    public static int resolveSettingsIconRes(@NonNull DetectedPluginTab tab) {
        if (tab.iconRes != 0) {
            return tab.iconRes;
        }
        if (tab.tabAnimation != null && tab.tabAnimation.iconStatic > 0) {
            return tab.tabAnimation.iconStatic;
        }
        int mapped = mapTabAnimationToDrawableRes(tab.tabAnimation);
        return mapped != 0 ? mapped : R.drawable.msg_plugins;
    }

    @DrawableRes
    private static int mapTabAnimationToDrawableRes(@Nullable GlassTabView.TabAnimation anim) {
        if (anim == null) {
            return 0;
        }
        if (anim.iconStatic > 0) {
            return anim.iconStatic;
        }
        switch (anim) {
            case CHATS:
                return R.drawable.mirrly_settings_chats;
            case CONTACTS:
                return R.drawable.msg_contacts;
            case NEWS:
                return R.drawable.tabs_news_24;
            case CALLS:
                return R.drawable.msg_calls;
            case SETTINGS:
                return R.drawable.msg_settings;
            case LINK:
                return R.drawable.tabs_link_24;
            default:
                return R.drawable.msg_plugins;
        }
    }

    private static void attachMainLayoutIfUnset(@NonNull MainTabsLayout layout) {
        MainTabsLayout active = activeLayoutRef != null ? activeLayoutRef.get() : null;
        if (active == null) {
            activeLayoutRef = new WeakReference<>(layout);
        }
    }

    @Nullable
    private static LiveExternalTab findLiveEntryLocked(@NonNull View view) {
        for (int i = 0; i < LIVE_TABS.size(); i++) {
            if (LIVE_TABS.get(i).viewRef.get() == view) {
                return LIVE_TABS.get(i);
            }
        }
        return null;
    }

    private static void cleanupDeadEntriesLocked() {
        Iterator<LiveExternalTab> it = LIVE_TABS.iterator();
        while (it.hasNext()) {
            if (it.next().viewRef.get() == null) {
                it.remove();
            }
        }
    }

    private static boolean isLiveEntryActivePluginLocked(@NonNull LiveExternalTab entry) {
        if (TextUtils.isEmpty(entry.pluginId)) {
            return true;
        }
        return isPluginEnabled(entry.pluginId);
    }

    private static boolean isPluginEnabled(@Nullable String pluginId) {
        if (TextUtils.isEmpty(pluginId) || !PluginsController.isPluginEngineSupported()) {
            return false;
        }
        try {
            if (!com.exteragram.messenger.ExteraConfig.INSTANCE.getPluginsEngine()
                    || com.exteragram.messenger.ExteraConfig.INSTANCE.getPluginsSafeMode()) {
                return false;
            }
            Map<String, Plugin> plugins = PluginsController.getInstance().getPlugins();
            if (plugins == null || (!PluginsController.getInstance().isInitialized() && plugins.isEmpty())) {
                return true;
            }
            Plugin p = plugins.get(pluginId);
            return p != null && p.isEnabled();
        } catch (Throwable ignored) {
            return true;
        }
    }

    @Nullable
    private static String resolvePluginDisplayName(@Nullable String pluginId) {
        if (TextUtils.isEmpty(pluginId) || !PluginsController.isPluginEngineSupported()) {
            return null;
        }
        try {
            Map<String, Plugin> map = PluginsController.getInstance().getPlugins();
            Plugin p = map != null ? map.get(pluginId) : null;
            if (p != null && !TextUtils.isEmpty(p.getName())) {
                return p.getName();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @NonNull
    private static String resolveDisplayLabel(
            @Nullable String liveLabel,
            @Nullable String pluginName,
            @Nullable String storedLabel,
            int fallbackIndex
    ) {
        if (!TextUtils.isEmpty(liveLabel)) {
            return liveLabel.trim();
        }
        if (!TextUtils.isEmpty(pluginName)) {
            return pluginName.trim();
        }
        if (!TextUtils.isEmpty(storedLabel)) {
            return storedLabel.trim();
        }
        return LocaleController.formatString(R.string.MirrlyInterfacePluginUnnamed, Math.max(1, fallbackIndex));
    }

    private static void extractVisualMetadata(@NonNull View view, @NonNull LiveExternalTab entry) {
        String extractedLabel = null;
        int extractedIconRes = 0;
        GlassTabView.TabAnimation extractedAnim = null;
        Drawable.ConstantState extractedState = null;

        if (view instanceof GlassTabView) {
            GlassTabView gtv = (GlassTabView) view;
            CharSequence txt = gtv.getTabText();
            if (!TextUtils.isEmpty(txt)) {
                extractedLabel = txt.toString().trim();
            }
            extractedIconRes = gtv.getStaticIconRes();
            extractedAnim = gtv.getTabAnimation();
            RLottieImageView iv = gtv.getImageView();
            if (iv != null && iv.getDrawable() != null) {
                Drawable d = iv.getDrawable();
                if (!(d instanceof RLottieDrawable)) {
                    extractedState = d.getConstantState();
                }
            }
        } else {
            extractedLabel = findFirstTextDfs(view, 0);
            ImageView iv = findFirstImageDfs(view, 0);
            if (iv != null && iv.getDrawable() != null) {
                Drawable d = iv.getDrawable();
                if (!(d instanceof RLottieDrawable)) {
                    extractedState = d.getConstantState();
                }
            }
        }

        if (TextUtils.isEmpty(extractedLabel) && !TextUtils.isEmpty(view.getContentDescription())) {
            extractedLabel = view.getContentDescription().toString().trim();
        }

        if (extractedLabel != null) {
            entry.label = extractedLabel;
        }
        if (extractedIconRes != 0) {
            entry.iconRes = extractedIconRes;
        }
        if (extractedAnim != null) {
            entry.tabAnimation = extractedAnim;
        }
        if (extractedState != null) {
            entry.iconDrawableState = extractedState;
        }
    }

    @Nullable
    private static String findFirstTextDfs(@NonNull View view, int depth) {
        if (depth > 4) {
            return null;
        }
        if (view instanceof TextView) {
            CharSequence cs = ((TextView) view).getText();
            if (!TextUtils.isEmpty(cs)) {
                return cs.toString().trim();
            }
        } else if (view instanceof SimpleTextView) {
            CharSequence cs = ((SimpleTextView) view).getText();
            if (!TextUtils.isEmpty(cs)) {
                return cs.toString().trim();
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            int count = Math.min(vg.getChildCount(), 16);
            for (int i = 0; i < count; i++) {
                String childText = findFirstTextDfs(vg.getChildAt(i), depth + 1);
                if (!TextUtils.isEmpty(childText)) {
                    return childText;
                }
            }
        }
        return null;
    }

    @Nullable
    private static ImageView findFirstImageDfs(@NonNull View view, int depth) {
        if (depth > 4) {
            return null;
        }
        if (view instanceof ImageView && ((ImageView) view).getDrawable() != null) {
            return (ImageView) view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            int count = Math.min(vg.getChildCount(), 16);
            for (int i = 0; i < count; i++) {
                ImageView iv = findFirstImageDfs(vg.getChildAt(i), depth + 1);
                if (iv != null) {
                    return iv;
                }
            }
        }
        return null;
    }

    @NonNull
    private static String computeStableKeyLocked(@NonNull View view, @NonNull LiveExternalTab entry) {
        String tagToken = extractTagToken(view);
        String resNameToken = extractResourceEntryName(view);
        String discriminator = !TextUtils.isEmpty(tagToken)
                ? tagToken
                : (!TextUtils.isEmpty(resNameToken) ? resNameToken : null);

        if (!TextUtils.isEmpty(entry.pluginId)) {
            entry.hasExplicitIdentity = true;
            if (!TextUtils.isEmpty(discriminator)) {
                return "p:" + entry.pluginId + ":" + discriminator;
            }
            int ordinalWithinPlugin = 0;
            for (int i = 0; i < LIVE_TABS.size(); i++) {
                LiveExternalTab other = LIVE_TABS.get(i);
                if (other == entry) {
                    break;
                }
                if (entry.pluginId.equals(other.pluginId)) {
                    ordinalWithinPlugin++;
                }
            }
            return "p:" + entry.pluginId + "#" + ordinalWithinPlugin;
        }

        if (!TextUtils.isEmpty(discriminator)) {
            entry.hasExplicitIdentity = true;
            return ensureUniqueKeyLocked(entry, "v:id:" + discriminator);
        }
        if (!TextUtils.isEmpty(entry.label)) {
            entry.hasExplicitIdentity = true;
            return ensureUniqueKeyLocked(entry, "v:lbl:" + entry.label.trim().toLowerCase(Locale.ROOT));
        }
        if (entry.iconRes != 0) {
            String iconEntry = resolveResourceNameByResId(view.getContext(), entry.iconRes);
            if (!TextUtils.isEmpty(iconEntry)) {
                entry.hasExplicitIdentity = true;
                return ensureUniqueKeyLocked(entry, "v:res:" + iconEntry);
            }
        }
        if (entry.tabAnimation != null) {
            entry.hasExplicitIdentity = true;
            return ensureUniqueKeyLocked(entry, "v:anim:" + entry.tabAnimation.name());
        }

        int sameClassOrdinal = 0;
        String cls = view.getClass().getSimpleName();
        for (int i = 0; i < LIVE_TABS.size(); i++) {
            LiveExternalTab other = LIVE_TABS.get(i);
            if (other == entry) {
                break;
            }
            View ov = other.viewRef.get();
            if (ov != null && cls.equals(ov.getClass().getSimpleName()) && !other.hasExplicitIdentity) {
                sameClassOrdinal++;
            }
        }
        entry.hasExplicitIdentity = false;
        return ensureUniqueKeyLocked(entry, "v:anon:" + cls + "#" + sameClassOrdinal);
    }

    @NonNull
    private static String ensureUniqueKeyLocked(@NonNull LiveExternalTab entry, @NonNull String baseKey) {
        int dupIndex = 0;
        String candidate = baseKey;
        while (isKeyUsedByOtherLocked(entry, candidate)) {
            dupIndex++;
            candidate = baseKey + "#" + dupIndex;
        }
        return candidate;
    }

    private static boolean isKeyUsedByOtherLocked(@NonNull LiveExternalTab self, @NonNull String candidate) {
        for (int i = 0; i < LIVE_TABS.size(); i++) {
            LiveExternalTab other = LIVE_TABS.get(i);
            if (other != self && other.viewRef.get() != null && candidate.equals(other.key)) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static String extractTagToken(@NonNull View view) {
        Object tag = view.getTag();
        if (tag instanceof CharSequence) {
            String s = tag.toString().trim();
            if (!s.isEmpty() && s.length() <= 120) {
                return "tag:" + s;
            }
        } else if (tag instanceof Number) {
            return "tag:" + tag;
        }
        return null;
    }

    @Nullable
    private static String extractResourceEntryName(@NonNull View view) {
        int id = view.getId();
        if (id == View.NO_ID) {
            return null;
        }
        return resolveResourceNameByResId(view.getContext(), id);
    }

    @Nullable
    private static String resolveResourceNameByResId(@Nullable Context context, int resId) {
        if (resId == 0 || resId == View.NO_ID) {
            return null;
        }
        Context ctx = context != null ? context : ApplicationLoader.applicationContext;
        if (ctx == null) {
            return null;
        }
        try {
            return ctx.getResources().getResourceEntryName(resId);
        } catch (Resources.NotFoundException ignored) {
            return null;
        }
    }
}
