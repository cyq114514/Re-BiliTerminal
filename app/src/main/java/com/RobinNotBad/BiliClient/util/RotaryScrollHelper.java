package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.ScrollView;

import androidx.core.view.ViewConfigurationCompat;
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
 *
 * <p>2026-12-20 全局表冠复核：
 * <ul>
 *   <li>事件源判断统一收敛到 {@link #isRotaryScroll(MotionEvent)}：官方推荐按位判断
 *       {@code SOURCE_ROTARY_ENCODER}（{@code isFromSource}），原来各控件/页面写的
 *       {@code getSource() == SOURCE_ROTARY_ENCODER} 在厂商给 source 叠加 class 位时会失效；</li>
 *   <li>兼容个别全智能手表把表冠上报成普通指针滚动（无 ROTARY 位、非鼠标非触屏）的情况；</li>
 *   <li>像素换算统一走 {@link #rotaryDeltaPx(MotionEvent, Context, float)}（官方口径
 *       {@code -axis * scaledVerticalScrollFactor}，项目沿用 ×2 灵敏度）；</li>
 *   <li>小轴值表冠事件可用 {@link #takeSteps(float[], float, float)} 累积成整数步，
 *       给播放页调音量 / 滚歌词这类离散操作使用。</li>
 * </ul>
 */
public final class RotaryScrollHelper {

    private RotaryScrollHelper() {
    }

    /** 表冠灵敏度为 0（用户没调过）时的默认倍率，避免"开了开关却完全不滚" */
    public static final float DEFAULT_MULTIPLIER = 1.0f;

    /** 是不是需要滚动处理的表冠事件 */
    public static boolean isRotaryScroll(MotionEvent ev) {
        if (ev == null || ev.getAction() != MotionEvent.ACTION_SCROLL) return false;
        int source = ev.getSource();
        boolean fromMouse = ev.isFromSource(InputDevice.SOURCE_MOUSE);
        boolean fromTouch = ev.isFromSource(InputDevice.SOURCE_TOUCHSCREEN);
        if (isRotaryEventSource(source, ev.getAxisValue(MotionEvent.AXIS_SCROLL), fromMouse, fromTouch)) {
            return true;
        }
        //OPPO ColorOS Watch 等国产 ROM：表冠伪装成鼠标纵向滚动（无 ROTARY 标志）
        return isCrownDevice(ev.getDevice()) && isMouseStyleRotaryEvent(source, ev.getAxisValue(MotionEvent.AXIS_VSCROLL),
                ev.getPointerCount(), fromTouch);
    }

    /**
     * OPPO（ColorOS Watch）等国产圆屏手表表冠：上报形态与普通鼠标滚轮相同
     * （{@code ACTION_SCROLL + SOURCE_MOUSE + AXIS_VSCROLL}，无 SOURCE_ROTARY_ENCODER 位，
     * 单指 pointerCount==1；OPPO 设备名常见 {@code oplus_crown}）。
     *
     * <p>社区实测（cnwearoverlay compatibility）：OPPO 转换就是把这组事件复制并写入 AXIS_SCROLL，
     * 原值不缩放不取反；这里直接按同样口径识别，再统一走 {@link #rotaryAxisValue(MotionEvent)}。
     * 纯函数便于 JVM 单测。
     */
    public static boolean isMouseStyleRotaryEvent(int source, float vscroll,
                                                  int pointerCount, boolean fromTouchscreen) {
        if (fromTouchscreen) return false;
        if ((source & InputDevice.SOURCE_MOUSE) != InputDevice.SOURCE_MOUSE) return false;
        if ((source & InputDevice.SOURCE_ROTARY_ENCODER) != 0) return false;
        if (pointerCount != 1) return false;
        return vscroll != 0f && !Float.isNaN(vscroll) && !Float.isInfinite(vscroll);
    }

    /**
     * 读取表冠轴值：标准表冠在 {@code AXIS_SCROLL}；OPPO/部分国产 ROM 表冠在
     * {@code AXIS_VSCROLL}（个别实现用 {@code AXIS_HSCROLL}）。逐级回退并过滤 NaN/Inf。
     */
    public static float rotaryAxisValue(MotionEvent ev) {
        if (ev == null) return 0f;
        float axis = ev.getAxisValue(MotionEvent.AXIS_SCROLL);
        if (axis == 0f || Float.isNaN(axis) || Float.isInfinite(axis)) axis = ev.getAxisValue(MotionEvent.AXIS_VSCROLL);
        if (axis == 0f || Float.isNaN(axis) || Float.isInfinite(axis)) axis = ev.getAxisValue(MotionEvent.AXIS_HSCROLL);
        if (Float.isNaN(axis) || Float.isInfinite(axis)) return 0f;
        return axis;
    }

    /**
     * 设备是否带表冠/旋转编码器硬件：输入设备名含 crown/rotary/bezel（OPPO 为 {@code oplus_crown}）
     * 或 source 含 {@code SOURCE_ROTARY_ENCODER}。用于"没手动设置过开关时"自动启用表冠适配，
     * 覆盖 OPPO / 华为 / 小米 / 小天才等非 Wear OS 圆屏全智能手表。
     */
    public static boolean hasRotaryHardware(Context context) {
        if (context == null) return false;
        try {
            android.hardware.input.InputManager im = (android.hardware.input.InputManager)
                    context.getSystemService(Context.INPUT_SERVICE);
            if (im == null) return false;
            int[] ids = im.getInputDeviceIds();
            if (ids == null) return false;
            for (int id : ids) {
                InputDevice dev = im.getInputDevice(id);
                if (dev == null) continue;
                if (isCrownDevice(dev)) return true;
                if ((dev.getSources() & InputDevice.SOURCE_ROTARY_ENCODER) != 0) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * 表冠滚动是否启用：用户显式设置过 {@code ui_rotatory_enable} 就按用户值；
     * 没设置过时，检测到表冠硬件（含 OPPO 的 oplus_crown 等）默认开启，不用到处找开关。
     */
    static boolean crownName(String name) {
        String n = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
        return n.contains("crown") || n.contains("rotary") || n.contains("bezel") || n.contains("表冠");
    }

    private static boolean isCrownDevice(InputDevice dev) {
        return dev != null && crownName(dev.getName());
    }

    public static boolean isRotaryEnabled(Context context) {
        if (context == null) return false;
        try {
            return SharedPreferencesUtil.isSet("ui_rotatory_enable")
                    ? SharedPreferencesUtil.getBoolean("ui_rotatory_enable", false) : hasRotaryHardware(context);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 纯函数：表冠事件源判定（便于 JVM 单测）。
     *
     * <p>标准 Wear OS / Android 手表：{@code source} 含 {@code SOURCE_ROTARY_ENCODER} 位
     * （必须按位判断，厂商可能叠加 {@code SOURCE_CLASS_POINTER} 等 class 位）。
     * 兼容：部分厂商手表把表冠上报成普通指针滚动，没有 ROTARY 位，特征是非鼠标、非触屏、
     * 有 AXIS_SCROLL 值且属于 pointer 类（或未知源 0）。
     */
    public static boolean isRotaryEventSource(int source, float axisScroll,
                                              boolean fromMouse, boolean fromTouchscreen) {
        if ((source & InputDevice.SOURCE_ROTARY_ENCODER) != 0) return true;
        return !fromMouse && !fromTouchscreen && axisScroll != 0f
                && ((source & InputDevice.SOURCE_CLASS_POINTER) != 0 || source == 0);
    }

    /**
     * 表冠一格换算成多少滚动像素。
     *
     * <p>官方示例：{@code delta = -axis * scaledVerticalScrollFactor}；项目沿用旧实现的 ×2 灵敏度，
     * 再乘用户设置的倍率（{@code multiplier}）。
     */
    public static float rotaryDeltaPx(MotionEvent ev, Context context, float multiplier) {
        if (ev == null || context == null) return 0f;
        float axis = rotaryAxisValue(ev);
        if (axis == 0f) return 0f;
        float multiple = multiplier > 0f ? multiplier : DEFAULT_MULTIPLIER;
        float factor = ViewConfigurationCompat.getScaledVerticalScrollFactor(
                ViewConfiguration.get(context), context);
        return -axis * factor * 2f * multiple;
    }

    /**
     * 把连续小轴值的表冠事件累积成整数步（调音量 / 滚歌词等离散操作用）。
     *
     * <p>表冠每次上报的 axis 可能小于 1（或连续小数）；未满一步的余量存在 {@code state[0]}
     * 里跨事件累积，避免小事件被 {@code Math.round} 吞掉。向零取整，正负方向对称。
     *
     * @param state 长度 ≥1 的持久化累加器（初值 0）
     * @param axis  本次事件的 AXIS_SCROLL
     * @param step  一步对应的 axis 量（默认 1，即一格一步）
     * @return 本次应执行的整数步（可负可正）
     */
    public static int takeSteps(float[] state, float axis, float step) {
        if (state == null || state.length == 0 || axis == 0f || Float.isNaN(axis) || Float.isInfinite(axis)) return 0;
        if (step <= 0f) step = 1f;
        state[0] += axis;
        int steps = (int) (state[0] / step);
        state[0] -= steps * step;
        return steps;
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
}
