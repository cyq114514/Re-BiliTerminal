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
     * 表冠事件是否应由 Activity 层「独占消费」：只滚竖直、不再走 super 默认分发。
     *
     * <p>修复反馈「有水平和竖直滚动时，表冠会同时滚动二者」：Activity 若先把 ACTION_SCROLL
     * 交给 super，系统会把它分发给整棵 view 树，HorizontalScrollView / 横向 RecyclerView 等
     * 会按 AXIS_SCROLL 一起滚动，随后基类又滚竖直，于是水平+竖直同时动。普通页面应独占消费，
     * 直接吃掉事件只滚竖直目标，不让水平容器收到。
     *
     * <p>播放器 / 看图页例外：它们自己用表冠缩放画面或滚「更多」列表，必须走 super 让自身
     * onGenericMotionEvent 收到，故 pageHandlesItself=true 时不独占。
     *
     * @param isRotary 是否表冠滚动事件
     * @param sdkOk 系统版本是否支持（O 及以上）
     * @param enabled 用户是否开启表冠滚动
     * @param pageHandlesItself 当前页面是否自己消费表冠（播放器/看图页）
     */
    public static boolean shouldConsumeRotaryAlone(boolean isRotary, boolean sdkOk,
                                                   boolean enabled, boolean pageHandlesItself) {
        return isRotary && sdkOk && enabled && !pageHandlesItself;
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

    /**
     * 表冠滚到列表边缘时是否触发刷新（纯函数，供单测钉死语义）。
     *
     * <p>触发条件：表冠沿 dy 方向「滚不动了」——当前方向没有可继续滚动的目标
     * (currentTarget == null)，但反方向仍能滚 (oppositeCanScroll == true)，
     * 说明这是一个内容已满、只是到了头的列表页，而不是设置页那种根本没有列表的静态页。
     * 此时应像手指下拉/上拉一样触发页面刷新。
     */
    public static boolean shouldRefreshOnCrownEdge(int dy, View currentTarget, boolean oppositeCanScroll) {
        return dy != 0 && currentTarget == null && oppositeCanScroll;
    }

    /**
     * 表冠边缘刷新的稳健判据（纯函数，供单测）：表冠沿 dy 方向"越过边缘"时是否应触发刷新。
     *
     * <p>相对于 {@link #shouldRefreshOnCrownEdge(int, View, boolean)} 依赖"当前方向找不到可滚容器"
     * 的间接推断，这里直接用滚动位置判断，避免 SwipeRefreshLayout 报告可滚、overscroll 几像素等
     * 导致旧判据失效（用户反馈"表冠边缘还是无法触发刷新"）。
     *
     * @param dy 表冠滚动方向（正=向下看后面，负=向上看前面）；0 不触发
     * @param scrollOffset 当前滚动容器的竖直偏移；0=顶部
     * @param scrollRange 当前容器还可向下滚动的最大距离
     * @param refreshCapable 当前页面是否具备刷新入口（列表基类 / SwipeRefreshLayout）
     * @return 向上越过顶部（dy<0 且 offset<=0）或向下越过底部（dy>0 且 offset>=range）时触发
     */
    public static boolean shouldRefreshAtScrollEdge(int dy, int scrollOffset,
                                                    int scrollRange, boolean refreshCapable) {
        if (dy == 0 || !refreshCapable) return false;
        if (dy < 0) return scrollOffset <= 0;              // 顶部继续上滚 → 下拉刷新
        return scrollRange >= 0 && scrollOffset >= scrollRange; // 底部继续下滚 → 上拉加载
    }

    /**
     * 表冠「过冲累积」判据（用户反馈：到边缘后仍无法触发刷新；改用「滚到边缘后继续拨、
     * 过冲超过阈值」的手感，与手表的「用力拨到底再触发」一致）。纯函数供单测。
     *
     * <p>设计：在边缘时（顶部 dy<0 offset<=0 / 底部 dy>0 offset>=range），把本次表冠的
     * 绝对滚动量累加进 {@code accumulated}；一旦 {@code accumulated >= threshold} 就触发
     * 刷新。不在边缘或方向朝内时，调用方应把累积清零（见
     * {@link #resetOverflowWhenLeavingEdge(int, int, int)}）。
     *
     * @param dy 表冠滚动方向像素量
     * @param scrollOffset 当前滚动位置
     * @param scrollRange 当前容器还可向下滚动的最大距离
     * @param refreshCapable 页面是否可刷新
     * @param accumulated 已累积的过冲量
     * @param threshold 触发阈值（像素），必须 >0
     * @return 累积后的过冲量；达到阈值时调用方触发刷新并清零
     */
    public static int accumulateEdgeOverflow(int dy, int scrollOffset, int scrollRange,
                                             boolean refreshCapable, int accumulated, int threshold) {
        if (!refreshCapable || threshold <= 0 || dy == 0) return accumulated;
        boolean pastTop = dy < 0 && scrollOffset <= 0;                 // 顶部继续上滚
        boolean pastBottom = dy > 0 && scrollRange >= 0 && scrollOffset >= scrollRange; // 底部继续下滚
        if (!pastTop && !pastBottom) return accumulated;
        return accumulated + Math.abs(dy);
    }

    /** 过冲量是否达到触发阈值（纯函数）。 */
    public static boolean overflowReached(int accumulated, int threshold) {
        return threshold > 0 && accumulated >= threshold;
    }

    /**
     * 读取并夹取用户自定义的表冠边缘刷新阈值（纯函数供单测）。
     * 用户在设置页输入任意整数，越界或 0 一律回落到默认值，避免过小（一拨就刷新）或
     * 过大（永远触发不了）导致手感异常。
     *
     * @param raw 用户原始输入
     * @return 夹取到 [MIN, MAX] 的阈值；raw<=0 时返回默认值
     */
    public static int clampCrownRefreshThreshold(int raw) {
        if (raw <= 0) return com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.CROWN_REFRESH_THRESHOLD_DEFAULT;
        return Math.max(com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.CROWN_REFRESH_THRESHOLD_MIN,
                Math.min(com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.CROWN_REFRESH_THRESHOLD_MAX, raw));
    }

    /**
     * 离开边缘或方向反转时是否应清零过冲累积（纯函数）。
     * 判据：不在可刷新的边缘继续朝外滚（即 {@link #shouldRefreshAtScrollEdge} 为 false）
     * 时清零，避免「滚到顶→反向滚一点→再滚回顶」把两次独立过冲累加起来误触发。
     */
    public static boolean resetOverflowWhenLeavingEdge(int dy, int scrollOffset,
                                                       int scrollRange, boolean refreshCapable) {
        return !shouldRefreshAtScrollEdge(dy, scrollOffset, scrollRange, refreshCapable);
    }

    /** 读取 View 当前的竖直滚动位置（供「滚动前后对比判断是否到边缘」用）。 */
    public static int verticalScrollOffset(View v) {
        if (v == null) return 0;
        if (v instanceof RecyclerView) return ((RecyclerView) v).computeVerticalScrollOffset();
        if (v instanceof ScrollView) return ((ScrollView) v).getScrollY();
        if (v instanceof NestedScrollView) return ((NestedScrollView) v).getScrollY();
        if (v instanceof AbsListView) return ((AbsListView) v).getScrollY();
        return 0;
    }

    /** 当前容器还可向下滚动的最大距离（computeVerticalScrollRange - extent - offset）。 */
    public static int verticalScrollRange(View v) {
        if (v == null) return 0;
        if (v instanceof RecyclerView) {
            RecyclerView rv = (RecyclerView) v;
            return Math.max(0, rv.computeVerticalScrollRange()
                    - rv.computeVerticalScrollExtent() - rv.computeVerticalScrollOffset());
        }
        if (v instanceof NestedScrollView) {
            NestedScrollView nsv = (NestedScrollView) v;
            int range = nsv.computeVerticalScrollRange();
            return Math.max(0, range - nsv.getHeight() - nsv.getScrollY());
        }
        //ScrollView / AbsListView 的 computeVerticalScrollRange() 是 protected，无法外部读取；
        //这些场景由旧判据（findScrollTarget null 推断）兜底，这里返回 0 表示「无底部余量」。
        return 0;
    }
}
