package com.RobinNotBad.BiliClient.util;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.ScrollView;

import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.RecyclerView;

/**
 * 表冠滚动统一处理（重写版）。
 *
 * <p>旧实现把表冠事件交给「当前持有焦点的视图」，再由三个 Rotary 控件各自的 listener 消费。
 * 这在真上有两个致命问题：
 * <ol>
 *   <li>焦点常被搜索框 / 开关 / 顶栏按钮抢走，滚动容器收不到事件，转表冠没反应；</li>
 *   <li>即便收到，用的是 {@code smoothScrollBy}。表冠旋转是一连串密集的小 SCROLL 事件，
 *       每次都重新起一段平滑动画、又把上一段取消，结果只挪了几像素就停，看着像"卡住"。</li>
 * </ol>
 *
 * <p>新实现不依赖焦点：Activity 在 {@code dispatchGenericMotionEvent} 里主动拦截表冠滚动，
 * 直接找到页面里当前还能滚的容器用 {@link #scrollBy(View, int)} 即时跟手滚动。
 */
public final class RotaryScrollHelper {

    private RotaryScrollHelper() {
    }

    /** 表冠灵敏度为 0（用户没调过）时的默认倍率，避免"开了开关却完全不滚" */
    public static final float DEFAULT_MULTIPLIER = 1.0f;

    /** 是不是需要滚动处理的表冠事件 */
    public static boolean isRotaryScroll(MotionEvent ev) {
        return ev != null
                && ev.getAction() == MotionEvent.ACTION_SCROLL
                && (ev.getSource() & android.view.InputDevice.SOURCE_ROTARY_ENCODER) != 0;
    }

    /**
     * 在整棵视图树里找"当前最该被表冠滚动"的容器。
     *
     * <p>策略：
     * <ol>
     *   <li>先看焦点落在哪个容器里——用户正在操作的区域优先；焦点在 EditText 上直接放弃，
     *       不抢输入法；</li>
     *   <li>否则深度优先找第一个"可见且沿方向还能继续滚"的容器，跳过宽高为 0 的。</li>
     * </ol>
     *
     * @param direction 滚动方向：正数向下 / 负数向上（判断 canScrollVertically 用）
     */
    public static View findScrollTarget(View root, int direction) {
        if (root == null) return null;

        // 1) 焦点所在容器的祖先链里找可滚动容器
        View focused = root.findFocus();
        if (focused instanceof EditText) return null; // 正在输入，不抢
        for (View v = focused; v != null && v != root; v = v.getParent() instanceof View
                ? (View) v.getParent() : null) {
            if (canScroll(v, direction)) return v;
        }

        // 2) 焦点不在滚动容器里：整棵树找第一个可继续滚的容器
        return findFirstScrollable(root, direction);
    }

    private static View findFirstScrollable(View view, int direction) {
        if (view == null || view.getVisibility() != View.VISIBLE) return null;
        // 输入中的框整体跳过
        if (view instanceof EditText && view.isFocused()) return null;
        if (canScroll(view, direction)) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findFirstScrollable(group.getChildAt(i), direction);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** 这个 View 是不是可竖向滚动容器、且沿 direction 还有内容可滚 */
    private static boolean canScroll(View v, int direction) {
        if (v == null || v.getVisibility() != View.VISIBLE || v.getWidth() <= 0 || v.getHeight() <= 0) {
            return false;
        }
        if (v instanceof RecyclerView) {
            RecyclerView rv = (RecyclerView) v;
            return rv.canScrollVertically(direction);
        }
        if (v instanceof NestedScrollView) {
            return ((NestedScrollView) v).canScrollVertically(direction);
        }
        if (v instanceof ScrollView) {
            return ((ScrollView) v).canScrollVertically(direction);
        }
        if (v instanceof AbsListView) {
            return ((AbsListView) v).canScrollVertically(direction);
        }
        return false;
    }

    /**
     * 即时滚动（关键：不用 smoothScrollBy）。表冠每次 SCROLL 只走几像素，
     * scrollBy 立即生效、跟手；smoothScrollBy 会被下一次事件打断而几乎不动。
     */
    public static void scrollBy(View target, int dy) {
        if (target == null || dy == 0) return;
        if (target instanceof RecyclerView) {
            ((RecyclerView) target).scrollBy(0, dy);
        } else if (target instanceof NestedScrollView) {
            ((NestedScrollView) target).scrollBy(0, dy);
        } else if (target instanceof ScrollView) {
            ((ScrollView) target).scrollBy(0, dy);
        } else if (target instanceof AbsListView) {
            ((AbsListView) target).scrollBy(0, dy);
        }
    }
}
