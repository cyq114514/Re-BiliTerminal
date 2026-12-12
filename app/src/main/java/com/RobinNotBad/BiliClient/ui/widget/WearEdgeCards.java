package com.RobinNotBad.BiliClient.ui.widget;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

/** 每张页面的竖向卡片列表只装一次，不修改列表尺寸、触控或表冠。 */
public final class WearEdgeCards extends RecyclerView.OnScrollListener
        implements RecyclerView.OnChildAttachStateChangeListener, View.OnLayoutChangeListener,
        View.OnAttachStateChangeListener, ViewTreeObserver.OnWindowFocusChangeListener {
    public static final int MAX_SCALE = 20;
    public static final int MAX_FADE = 50;
    private final RecyclerView list;
    private final SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceListener = (sp, key) -> {
        if (key == null || SharedPreferencesUtil.DISABLE_ANIMATION.equals(key)
                || SharedPreferencesUtil.UI_ANIM_SCALE.equals(key)
                || SharedPreferencesUtil.LIST_EDGE_MOTION.equals(key)
                || SharedPreferencesUtil.LIST_EDGE_SCALE.equals(key)
                || SharedPreferencesUtil.LIST_EDGE_FADE.equals(key)) refresh();
    };
    private final Runnable frame = this::applyVisible;
    private boolean enabled;
    private float scaleAmount;
    private float fadeAmount;
    private RecyclerView.ItemAnimator waitingForAnimator;
    private ViewTreeObserver focusObserver;
    private boolean posted;

    static void install(RecyclerView list) {
        if (list.getTag(R.id.wear_edge_cards_controller) != null || !isSupported(list.getContext())
                || !isActivityContentList(list)) return;
        WearEdgeCards controller = new WearEdgeCards(list);
        list.setTag(R.id.wear_edge_cards_controller, controller);
        controller.refresh();
    }

    // 弹窗即使复用同一张行布局，也有自己的窗口，不属于 Activity 内容区。
    static boolean isActivityContentList(RecyclerView list) {
        Context context = list.getContext();
        while (context instanceof ContextWrapper && !(context instanceof Activity)) {
            Context base = ((ContextWrapper) context).getBaseContext();
            if (base == context) return false;
            context = base;
        }
        if (!(context instanceof Activity)) return false;
        Activity activity = (Activity) context;
        String name = activity.getClass().getName();
        if (name.contains(".activity.player.") || name.contains(".activity.video.shortvideo.")
                || name.endsWith(".DialogActivity") || name.endsWith(".ListChooseActivity")) return false;
        View content = activity.findViewById(android.R.id.content);
        for (View current = list; current != null; ) {
            if (current == content) return true;
            current = current.getParent() instanceof View ? (View) current.getParent() : null;
        }
        return false;
    }

    private WearEdgeCards(RecyclerView list) {
        this.list = list;
        list.addOnScrollListener(this);
        list.addOnChildAttachStateChangeListener(this);
        list.addOnLayoutChangeListener(this);
        list.addOnAttachStateChangeListener(this);
        focusObserver = list.getViewTreeObserver();
        focusObserver.addOnWindowFocusChangeListener(this);
        prefs.registerOnSharedPreferenceChangeListener(preferenceListener);
    }

    private void refresh() {
        Context context = list.getContext();
        boolean round = ScreenProfile.isRoundScreen(context);
        scaleAmount = strengthPercent(SharedPreferencesUtil.LIST_EDGE_SCALE, defaultScale(round), MAX_SCALE) / 100f;
        fadeAmount = strengthPercent(SharedPreferencesUtil.LIST_EDGE_FADE, defaultFade(round), MAX_FADE) / 100f;
        enabled = Build.VERSION.SDK_INT >= 26 && isSupported(context)
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.LIST_EDGE_MOTION, false)
                && DesignTokens.duration(DesignTokens.DURATION_STATE_MS) > 0
                && ValueAnimator.areAnimatorsEnabled()
                && (scaleAmount > 0 || fadeAmount > 0);
        if (enabled) schedule();
        else reset();
    }

    public static int defaultScale(boolean round) { return round ? 10 : 5; }
    public static int defaultFade(boolean round) { return round ? 45 : 30; }

    public static int strengthPercent(String key, int fallback, int maximum) {
        return clampPercent(SharedPreferencesUtil.getInt(key, fallback), maximum);
    }

    static int clampPercent(int value, int maximum) {
        return Math.max(0, Math.min(maximum, value));
    }

    @Override public void onViewAttachedToWindow(View view) { refresh(); }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        if (hasFocus) refresh();
    }

    @Override public void onViewDetachedFromWindow(View view) { release(); }

    private void release() {
        enabled = false;
        reset();
        list.removeOnScrollListener(this);
        list.removeOnChildAttachStateChangeListener(this);
        list.removeOnLayoutChangeListener(this);
        list.removeOnAttachStateChangeListener(this);
        if (focusObserver.isAlive()) focusObserver.removeOnWindowFocusChangeListener(this);
        else list.getViewTreeObserver().removeOnWindowFocusChangeListener(this);
        waitingForAnimator = null;
        list.setTag(R.id.wear_edge_cards_controller, null);
        prefs.unregisterOnSharedPreferenceChangeListener(preferenceListener);
    }

    public static boolean isSupported(Context context) {
        if (Build.VERSION.SDK_INT < 26) return false;
        if (context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_WATCH)) return true;
        WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null || wm.getDefaultDisplay() == null) return false;
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        int longer = Math.max(dm.widthPixels, dm.heightPixels);
        int shorter = Math.min(dm.widthPixels, dm.heightPixels);
        return shorter > 0 && longer <= 280 * dm.density && longer <= shorter * 1.12f;
    }

    @Override public void onScrolled(@NonNull RecyclerView recycler, int dx, int dy) { schedule(); }

    @Override public void onChildViewAttachedToWindow(@NonNull View view) { schedule(); }

    @Override public void onChildViewDetachedFromWindow(@NonNull View view) {
        if (view instanceof WearEdgeCardView) ((WearEdgeCardView) view).clearEdgeTransform();
    }

    @Override public void onLayoutChange(View view, int l, int t, int r, int b,
            int oldL, int oldT, int oldR, int oldB) { schedule(); }

    private void schedule() {
        if (!enabled || posted) return;
        posted = true;
        list.postOnAnimation(frame);
    }

    private void reset() {
        list.removeCallbacks(frame);
        posted = false;
        for (int i = 0; i < list.getChildCount(); i++) {
            View item = list.getChildAt(i);
            if (item instanceof WearEdgeCardView) ((WearEdgeCardView) item).clearEdgeTransform();
        }
    }

    private void applyVisible() {
        posted = false;
        if (!enabled) return;
        RecyclerView.LayoutManager layout = list.getLayoutManager();
        if (layout == null || !layout.canScrollVertically() || layout.canScrollHorizontally()
                || !list.isShown()) {
            reset();
            return;
        }
        // 让条目增删动画先完成，不抢同一个 View 的属性；这不是滚动动画。
        RecyclerView.ItemAnimator animator = list.getItemAnimator();
        if (animator != null && animator.isRunning()) {
            reset();
            if (waitingForAnimator != animator) {
                waitingForAnimator = animator;
                animator.isRunning(() -> {
                    if (waitingForAnimator != animator) return;
                    waitingForAnimator = null;
                    schedule();
                });
            }
            return;
        }
        // 应用开关由监听器处理，不必逐帧查 SP；同时留意系统运行中关掉动画。
        if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) {
            enabled = false;
            reset();
            return;
        }
        int top = list.getClipToPadding() ? list.getPaddingTop() : 0;
        int bottom = list.getHeight() - (list.getClipToPadding() ? list.getPaddingBottom() : 0);
        if (bottom <= top) return;
        boolean atStart = !list.canScrollVertically(-1);
        boolean atEnd = !list.canScrollVertically(1);
        for (int i = 0; i < list.getChildCount(); i++) {
            View view = list.getChildAt(i);
            if (!(view instanceof WearEdgeCardView)) continue;
            if (view.getBottom() <= top || view.getTop() >= bottom) {
                ((WearEdgeCardView) view).clearEdgeTransform();
                continue;
            }
            // 使用未变换的布局坐标。首尾不会在不可继续滚动时长期被压暗。
            float center = (view.getTop() + view.getBottom()) * 0.5f;
            float strength = edgeStrength(center, top, bottom, atStart, atEnd);
            WearEdgeCardView card = (WearEdgeCardView) view;
            if (strength == 0f) card.clearEdgeTransform();
            else card.setEdgeTransform(1f - scaleAmount * strength, 1f - fadeAmount * strength);
        }
    }

    static float edgeStrength(float center, int top, int bottom, boolean atStart, boolean atEnd) {
        if (bottom <= top) return 0f;
        float band = (bottom - top) * 15f / 100f;
        float nearest = Math.min(atStart ? band : center - top, atEnd ? band : bottom - center);
        float t = Math.max(0f, Math.min(1f, 1f - nearest / band));
        return t * t * (3f - 2f * t);
    }
}
