package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.os.Build;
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

import com.RobinNotBad.BiliClient.BiliTerminal;

import java.util.Locale;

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

    /** 表冠适配灵敏度：默认 100%，用户可在 50%~150% 间调节（±50） */
    public static final int SENSITIVITY_DEFAULT = 100;
    public static final int SENSITIVITY_MIN = 50;
    public static final int SENSITIVITY_MAX = 150;

    /**
     * 可能是表冠上报的全部滚动轴：Wear OS/标准编码器用 AXIS_SCROLL；OPPO 等伪装鼠标用
     * AXIS_VSCROLL；部分国产 ROM 用 AXIS_HSCROLL / AXIS_WHEEL；老华为等个别固件落在通用轴。
     */
    private static final int[] CROWN_AXES = {
            MotionEvent.AXIS_SCROLL, MotionEvent.AXIS_VSCROLL, MotionEvent.AXIS_HSCROLL,
            MotionEvent.AXIS_WHEEL,
            MotionEvent.AXIS_GENERIC_1, MotionEvent.AXIS_GENERIC_2, MotionEvent.AXIS_GENERIC_3,
            MotionEvent.AXIS_GENERIC_4, MotionEvent.AXIS_GENERIC_5, MotionEvent.AXIS_GENERIC_6,
            MotionEvent.AXIS_GENERIC_7, MotionEvent.AXIS_GENERIC_8, MotionEvent.AXIS_GENERIC_9,
            MotionEvent.AXIS_GENERIC_10, MotionEvent.AXIS_GENERIC_11, MotionEvent.AXIS_GENERIC_12,
            MotionEvent.AXIS_GENERIC_13, MotionEvent.AXIS_GENERIC_14, MotionEvent.AXIS_GENERIC_15,
            MotionEvent.AXIS_GENERIC_16
    };

    /** 是不是需要滚动处理的表冠事件 */
    public static boolean isRotaryScroll(MotionEvent ev) {
        if (ev == null || ev.getAction() != MotionEvent.ACTION_SCROLL) return false;
        float anyAxis = rotaryAxisValue(ev);
        if (anyAxis == 0f) return false;
        int source = ev.getSource();
        boolean fromMouse = ev.isFromSource(InputDevice.SOURCE_MOUSE);
        boolean fromTouch = ev.isFromSource(InputDevice.SOURCE_TOUCHSCREEN);
        if (isRotaryEventSource(source, anyAxis, fromMouse, fromTouch)) {
            return true;
        }
        //OPPO ColorOS Watch 等国产 ROM：表冠伪装成鼠标纵向滚动（无 ROTARY 标志）。
        //只在确认是表冠设备/手表时接受，避免手机上接蓝牙鼠标滚轮被当成表冠独占消费。
        return (isCrownDevice(ev.getDevice()) || isWatchBuild())
                && isMouseStyleRotaryEvent(source, anyAxis, ev.getPointerCount(), fromTouch);
    }

    /** 输入设备名是否明确是表冠（OPPO 为 {@code oplus_crown}，Wear OS 常见 rotary/bezel） */
    public static boolean crownName(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        return n.contains("crown") || n.contains("rotary") || n.contains("bezel") || n.contains("表冠");
    }

    private static boolean isCrownDevice(InputDevice dev) {
        return dev != null && crownName(dev.getName());
    }

    private static volatile Boolean watchBuildCache;

    /** 当前是否运行在手表形态（Wear OS 或国产全智能手表）：用于接受无表冠设备名的鼠标式上报 */
    public static boolean isWatchBuild() {
        Boolean cached = watchBuildCache;
        if (cached != null) return cached;
        boolean watch = false;
        try {
            Context context = BiliTerminal.context;
            if (context != null && context.getPackageManager() != null) {
                watch = context.getPackageManager()
                        .hasSystemFeature("android.hardware.type.watch");
            }
        } catch (Throwable ignored) {
        }
        if (!watch) {
            String id = (Build.MANUFACTURER + " " + Build.BRAND + " " + Build.MODEL + " "
                    + Build.DEVICE + " " + Build.PRODUCT).toLowerCase(Locale.ROOT);
            watch = id.contains("watch") || id.contains("oww") || id.contains("imoo")
                    || id.contains("xtc") || id.contains("leo-bx") || id.contains("dido");
        }
        watchBuildCache = watch;
        return watch;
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
        for (int axis : CROWN_AXES) {
            float value = ev.getAxisValue(axis);
            if (value != 0f && !Float.isNaN(value) && !Float.isInfinite(value)) return value;
        }
        return 0f;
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
     * 没设置过一律默认开启（所有品牌手表开箱即用，避免个别品牌输入设备名不叫 crown 时默认失效）。
     * 非手表设备不会收到 ROTARY 源事件，鼠标滚轮也被 {@link #isWatchBuild()} 拦在表冠识别之外。
     */
    public static boolean isRotaryEnabled(Context context) {
        if (context == null) return false;
        try {
            return !SharedPreferencesUtil.isSet("ui_rotatory_enable")
                    || SharedPreferencesUtil.getBoolean("ui_rotatory_enable", true);
        } catch (Throwable t) {
            return true;
        }
    }

    public static int clampSensitivity(int percent) {
        if (percent < SENSITIVITY_MIN) return SENSITIVITY_MIN;
        if (percent > SENSITIVITY_MAX) return SENSITIVITY_MAX;
        return percent;
    }

    /**
     * 当前表冠适配灵敏度（百分比，50~150，默认 100）。
     *
     * <p>新键 {@code ui_rotatory_sensitivity} 没设置时兼容旧版两个倍率键
     * （{@code ui_rotatory_recycler} / {@code ui_rotatory_scroll}）：旧 1.0 视为 100%，
     * 旧 0 或非法值按默认 100%；旧 2.0 及以上封顶 150%。
     */
    public static int sensitivityPercent() {
        try {
            if (SharedPreferencesUtil.isSet(SharedPreferencesUtil.ROTARY_SENSITIVITY)) {
                return clampSensitivity(SharedPreferencesUtil.getInt(
                        SharedPreferencesUtil.ROTARY_SENSITIVITY, SENSITIVITY_DEFAULT));
            }
            float legacy = SharedPreferencesUtil.getFloat("ui_rotatory_recycler", 0f);
            if (legacy <= 0f) legacy = SharedPreferencesUtil.getFloat("ui_rotatory_scroll", 0f);
            if (legacy > 0f && !Float.isNaN(legacy) && !Float.isInfinite(legacy)) {
                return clampSensitivity(Math.round(legacy * 100f));
            }
        } catch (Throwable ignored) {
        }
        return SENSITIVITY_DEFAULT;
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
     * 表冠一格换算成多少滚动像素（与 {@link #rotaryDeltaPx} 同口径，方向与表冠轴值一致）。
     *
     * <p>各厂商表冠上报密度差异极大：Wear OS 官方口径是「轴值 × 纵向滚动因子」，
     * 华为 HarmonyOS/旧 Wear 按硬件采样频率上报角度，小米 Vela 每事件只有几像素，
     * OPPO ColorOS Watch 把表冠伪装成鼠标纵向滚动、小角度内就有大量事件。
     * 播放页这类离散步进（音量档位/歌词行/菜单项）不能再直接拿轴值当步数，
     * 必须和普通页面一样先折算成像素，再按「一行/一项/一档约多少 dp」累积，
     * 这样各品牌手感和普通列表滚动一致。
     */
    public static float rotaryStepPixels(MotionEvent ev, Context context, float multiplier) {
        if (ev == null || context == null) return 0f;
        float axis = rotaryAxisValue(ev);
        if (axis == 0f) return 0f;
        float multiple = multiplier > 0f ? multiplier : DEFAULT_MULTIPLIER;
        float factor = ViewConfigurationCompat.getScaledVerticalScrollFactor(
                ViewConfiguration.get(context), context);
        return axis * factor * 2f * multiple;
    }

    /** 普通页面滚动用的像素增量：与 {@link #rotaryStepPixels} 符号相反（沿用旧实现）。 */
    public static float rotaryDeltaPx(MotionEvent ev, Context context, float multiplier) {
        return -rotaryStepPixels(ev, context, multiplier);
    }

    /** 当前表冠灵敏度倍率（普通列表滚动、播放页离散步进、缩放步进统一从这里取）。 */
    public static float userScrollMultiplier() {
        return sensitivityPercent() / 100f;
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
        if (state == null || state.length == 0 || axis == 0f) return 0;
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
        if (focused instanceof EditText) {
            //多行编辑框自己可滚（如固定高度文本框）优先滚它；否则继续找外层页面滚动容器，
            //修复复制页等「多行 EditText 持焦时表冠完全失效」。单行输入框由 BaseActivity 先行让位。
            if (canScroll(focused, direction)) return focused;
            return findFirstScrollable(root, direction);
        }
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
        if (v instanceof android.webkit.WebView) {
            return ((android.webkit.WebView) v).canScrollVertically(direction);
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
        } else if (target instanceof android.webkit.WebView) {
            ((android.webkit.WebView) target).scrollBy(0, dy);
        } else {
            //多行 EditText / 其它可滚 View：View.scrollBy 直接偏移内容
            target.scrollBy(0, dy);
        }
    }
}
