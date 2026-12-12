package com.RobinNotBad.BiliClient.ui.widget;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

/** 只由推荐页持有，不改表冠、布局、列表更新或触控事件。 */
public final class WearEdgeCards extends RecyclerView.OnScrollListener
        implements RecyclerView.OnChildAttachStateChangeListener, View.OnLayoutChangeListener {
    private final RecyclerView list;
    private final SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceListener = (sp, key) -> {
        if (key == null || SharedPreferencesUtil.DISABLE_ANIMATION.equals(key)
                || SharedPreferencesUtil.UI_ANIM_SCALE.equals(key)
                || SharedPreferencesUtil.RECOMMEND_EDGE_MOTION.equals(key)) refresh();
    };
    private final Runnable frame = this::applyVisible;
    private boolean enabled;
    private boolean round;
    private boolean posted;

    public WearEdgeCards(RecyclerView list) {
        this.list = list;
        list.addOnScrollListener(this);
        list.addOnChildAttachStateChangeListener(this);
        list.addOnLayoutChangeListener(this);
        prefs.registerOnSharedPreferenceChangeListener(preferenceListener);
    }

    public void refresh() {
        Context context = list.getContext();
        round = ScreenProfile.isRoundScreen(context);
        enabled = Build.VERSION.SDK_INT >= 26 && isSupported(context)
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.RECOMMEND_EDGE_MOTION, false)
                && DesignTokens.duration(DesignTokens.DURATION_STATE_MS) > 0
                && ValueAnimator.areAnimatorsEnabled()
                && list.getItemAnimator() == null;
        if (enabled) schedule();
        else reset();
    }

    public void release() {
        enabled = false;
        reset();
        list.removeOnScrollListener(this);
        list.removeOnChildAttachStateChangeListener(this);
        list.removeOnLayoutChangeListener(this);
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
            ((WearEdgeCardView) view).setEdgeTransform(
                    1f - (round ? 0.10f : 0.05f) * strength,
                    1f - (round ? 0.45f : 0.30f) * strength);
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
