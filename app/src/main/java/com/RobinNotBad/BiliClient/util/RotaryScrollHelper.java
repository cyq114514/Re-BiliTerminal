package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.content.ContextWrapper;
import android.text.Layout;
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
 *
 * <p>2026-12-31 离散表圈平滑：仅对「离散整格」的真实表圈输入（{@link #shouldFrameSmooth}：
 * 带 ROTARY 源且轴值为整数格，如三星 Galaxy Watch Classic 每格只发一个 ±1 事件）启用
 * 逐帧平滑（{@link ScrollSmoother}）；数字表冠的小数连续流、鼠标式爆发与合成/注入事件
 * （无 InputDevice）均保持原即时滚动，不改变原有手感与确定性测试断言。
 */
public final class RotaryScrollHelper {

    private RotaryScrollHelper() {
    }

    /** 表冠灵敏度为 0（用户没调过）时的默认倍率，避免"开了开关却完全不滚" */
    public static final float DEFAULT_MULTIPLIER = 1.0f;

    /** 表冠灵敏度范围：10%~150%（输入数字，不带百分号），超限自动取最小/最大 */
    public static final int SENSITIVITY_DEFAULT = 100;
    public static final int SENSITIVITY_MIN = 10;
    // The old global integer and float multipliers must retain their original range.
    public static final int LEGACY_SENSITIVITY_MIN = 50;
    public static final int SENSITIVITY_MAX = 150;

    /**
     * 表冠灵敏度，按使用场景分三档，默认均为 100%（沿用旧版）：
     * <ul>
     *   <li>{@link RotaryPage#DETAIL} 详情：视频详情、动态内页、图文详情；</li>
     *   <li>{@link RotaryPage#COMMENT} 评论：上面这些页面的评论区（含独立评论页）；</li>
     *   <li>{@link RotaryPage#GENERAL} 通用：其余页面（列表、搜索、设置、播放器音量/歌词、Qookie 更多等）；画面缩放仍由独立设置控制。</li>
     * </ul>
     *
     * <p>每一档独立一个键 {@code ui_rotatory_sensitivity_<id>}，互不影响；
     * 旧版全局键 {@code ui_rotatory_sensitivity} 与旧倍率键 {@code ui_rotatory_recycler} /
     * {@code ui_rotatory_scroll} 仅作为升级兼容兜底保留。
     */
    public enum RotaryPage {
        DETAIL("detail", "详情", SENSITIVITY_DEFAULT),
        COMMENT("comment", "评论", SENSITIVITY_DEFAULT),
        GENERAL("general", "通用", SENSITIVITY_DEFAULT);

        public final String id;
        public final String label;
        public final int defaultPercent;

        RotaryPage(String id, String label, int defaultPercent) {
            this.id = id;
            this.label = label;
            this.defaultPercent = defaultPercent;
        }

        /** 该页面在共享偏好里的灵敏度键 */
        public String prefKey() {
            return "ui_rotatory_sensitivity_" + id;
        }
    }

    /** 兼容旧调用：无页面信息时按「通用」口径取灵敏度（默认 100%）。 */
    public static int sensitivityPercent() {
        return sensitivityPercent(RotaryPage.GENERAL);
    }

    /** 指定档位的表冠灵敏度百分比（10~150），未设置时读旧全局键或默认值。 */
    public static int sensitivityPercent(RotaryPage page) {
        if (page == null) page = RotaryPage.GENERAL;
        try {
            String key = page.prefKey();
            if (SharedPreferencesUtil.isSet(key)) {
                return clampSensitivity(SharedPreferencesUtil.getInt(key, page.defaultPercent));
            }
            //升级兼容：旧全局键 / 旧倍率键只作兜底，用户一旦单独设置过该档位就以新键为准
            if (SharedPreferencesUtil.isSet(SharedPreferencesUtil.ROTARY_SENSITIVITY)) {
                return clampLegacySensitivity(SharedPreferencesUtil.getInt(
                        SharedPreferencesUtil.ROTARY_SENSITIVITY, page.defaultPercent));
            }
            float legacy = SharedPreferencesUtil.getFloat("ui_rotatory_recycler", 0f);
            if (legacy <= 0f) legacy = SharedPreferencesUtil.getFloat("ui_rotatory_scroll", 0f);
            if (legacy > 0f && !Float.isNaN(legacy) && !Float.isInfinite(legacy)) {
                return clampLegacySensitivity(Math.round(legacy * 100f));
            }
        } catch (Throwable ignored) {
        }
        return page.defaultPercent;
    }

    /** Existing generic, non-zoom crown consumers follow the general sensitivity. */
    public static float userScrollMultiplier() {
        return scrollMultiplier(RotaryPage.GENERAL);
    }

    /** 指定页面的滚动倍率（百分比 / 100）。 */
    public static float scrollMultiplier(RotaryPage page) {
        return sensitivityPercent(page) / 100f;
    }

    /** 根据页面 / Activity 实例判定所属灵敏度档位（按类名匹配，避免工具类反向依赖页面）。 */
    public static RotaryPage pageOf(Object pageOrActivity) {
        return pageOrActivity == null ? RotaryPage.GENERAL
                : pageOfClassName(pageOrActivity.getClass().getName());
    }

    /** 按页面类名判定所属灵敏度档位（纯函数，便于单测）。 */
    public static RotaryPage pageOfClassName(String name) {
        if (name == null) return RotaryPage.GENERAL;
        //独立评论页（从详情页点进单条评论 / 回复列表）
        if (name.endsWith(".reply.ReplyInfoActivity")) return RotaryPage.COMMENT;
        //详情：视频详情、动态内页（单条动态）、图文详情
        if (name.endsWith(".video.info.VideoInfoActivity")
                || name.endsWith(".dynamic.DynamicInfoActivity")
                || name.endsWith(".article.OpusInfoActivity")) return RotaryPage.DETAIL;
        //其余滚动页面（列表、搜索、设置、Qookie 更多等）统一走「通用」；播放器/看图的独立缩放不使用此倍率
        return RotaryPage.GENERAL;
    }

    /**
     * 结合滚动容器本身再判一次：详情页里的评论区（ReplyFragment 等）用的是
     * {@code ReplyAdapter}，命中就按「评论」档，否则沿用页面自身判定。
     */
    public static RotaryPage pageOfScrollTarget(View target, RotaryPage fallback) {
        if (target instanceof RecyclerView) {
            RecyclerView.Adapter<?> adapter = ((RecyclerView) target).getAdapter();
            if (adapter != null) return pageOfAdapterName(adapter.getClass().getName(), fallback);
        }
        return fallback == null ? RotaryPage.GENERAL : fallback;
    }

    /** 按适配器类名细化档位：评论/回复列表一律按「评论」档（纯函数，便于单测）。 */
    public static RotaryPage pageOfAdapterName(String adapterName, RotaryPage fallback) {
        if (adapterName != null && adapterName.endsWith(".ReplyAdapter")) return RotaryPage.COMMENT;
        return fallback == null ? RotaryPage.GENERAL : fallback;
    }

    /** 从 View 的 Context（可能是 ContextThemeWrapper）解出当前页面并取倍率。 */
    public static float scrollMultiplierForContext(Context context) {
        Context ctx = context;
        while (ctx instanceof ContextWrapper && !(ctx instanceof android.app.Activity)) {
            Context base = ((ContextWrapper) ctx).getBaseContext();
            if (base == null || base == ctx) break;
            ctx = base;
        }
        return scrollMultiplier(pageOf(ctx));
    }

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
        int source = ev.getSource();
        boolean fromMouse = ev.isFromSource(InputDevice.SOURCE_MOUSE);
        boolean fromTouch = ev.isFromSource(InputDevice.SOURCE_TOUCHSCREEN);
        // Standard encoders and positively identified crowns may carry vendor-specific axes.
        if ((source & InputDevice.SOURCE_ROTARY_ENCODER) != 0) {
            return rotaryAxisValue(ev) != 0f;
        }
        if (isCrownDevice(ev.getDevice())) {
            float anyAxis = rotaryAxisValue(ev);
            return isRotaryEventSource(source, anyAxis, fromMouse, fromTouch)
                    || isMouseStyleRotaryEvent(source, anyAxis, ev.getPointerCount(), fromTouch);
        }
        // Keep the old non-mouse AXIS_SCROLL fallback. Watch-shaped hardware alone cannot
        // tell a physical Bluetooth mouse from a crown that reports SOURCE_MOUSE.
        float axis = ev.getAxisValue(MotionEvent.AXIS_SCROLL);
        return !Float.isNaN(axis) && !Float.isInfinite(axis)
                && isRotaryEventSource(source, axis, fromMouse, fromTouch);
    }

    /** 输入设备名是否明确是表冠（OPPO 为 {@code oplus_crown}，Wear OS 常见 rotary/bezel） */
    public static boolean crownName(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        return n.contains("crown") || n.contains("rotary") || n.contains("bezel") || n.contains("表冠");
    }

    private static boolean isCrownDevice(InputDevice dev) {
        return dev != null && crownName(dev.getName());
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
     * 普通鼠标设备不经过表冠滚动，即使连接在手表上也不例外。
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

    public static int clampLegacySensitivity(int percent) {
        return Math.max(LEGACY_SENSITIVITY_MIN, Math.min(SENSITIVITY_MAX, percent));
    }

    /** Activity-level pixel carry belongs to one actual target, scope, direction and setting.
     *  A different page, target, reversal or sensitivity never inherits a prior pulse. */
    public static final class ScrollAccumulator {
        private Object scope, target;
        private float remainder;
        private int direction, percent;

        public void reset() {
            scope = target = null;
            remainder = 0f;
            direction = percent = 0;
        }

        public int take(Object nextScope, Object nextTarget, int nextPercent, float deltaPx) {
            if (nextScope == null || nextTarget == null || deltaPx == 0f
                    || Float.isNaN(deltaPx) || Float.isInfinite(deltaPx)) {
                reset();
                return 0;
            }
            int nextDirection = deltaPx > 0f ? 1 : -1;
            if (scope != nextScope || target != nextTarget || direction != nextDirection
                    || percent != nextPercent) {
                remainder = 0f;
                scope = nextScope;
                target = nextTarget;
                direction = nextDirection;
                percent = nextPercent;
            }
            float total = deltaPx + remainder;
            // Round symmetrically, but never apply a pixel against this pulse's direction.
            int rounded = total >= 0f ? Math.round(total) : -Math.round(-total);
            if (Integer.signum(rounded) != nextDirection) rounded = 0;
            remainder = total - rounded;
            return rounded;
        }
    }

    /**
     * 表冠滚动平滑器：把一次事件的像素量分摊到多帧，消除「一格一跳」的鼠标滚轮感。
     *
     * <p>三星 Galaxy Watch Classic 等物理分度表圈每转一格（15°）只上报一个整数整格事件，
     * 直接 {@link #scrollBy(View, int)} 一次跳 2×滚动因子像素，观感像鼠标滚轮一格一条。
     * 这里只服务这类离散整格输入（入口由 {@link #shouldFrameSmooth} 把关）：事件到达先走
     * 一步（零延迟跟手），剩余量逐帧按 {@link #FOLLOW} 追赶，连续事件只累加到同一个
     * pending，不会重启动画。
     *
     * <p>余量归属与 {@link ScrollAccumulator} 一致：scope、target、灵敏度、方向任一变化
     * 都会丢弃旧余量，避免上一目标/反方向的残留跑出来。
     */
    public static final class ScrollSmoother {
        /** 每帧追赶剩余量的比例（0.5 = 每帧走一半，约 5 帧收尾） */
        public static final float FOLLOW = 0.5f;
        /** 待滚像素上限，防止异常爆发事件堆积出很长的收尾动画 */
        public static final float MAX_PENDING_PX = 480f;

        private Object scope, target;
        private int percent, direction;
        private float pending;

        public void reset() {
            scope = target = null;
            percent = 0;
            direction = 0;
            pending = 0f;
        }

        public Object scope() {
            return scope;
        }

        public Object target() {
            return target;
        }

        public int direction() {
            return direction;
        }

        public float pending() {
            return pending;
        }

        public boolean hasPending() {
            return Math.abs(pending) >= 1f;
        }

        /** 累加本次事件的整数像素量；返回是否仍有待滚量。 */
        public boolean add(Object scope, Object target, int percent, int deltaPx) {
            if (scope == null || target == null || deltaPx == 0) {
                reset();
                return false;
            }
            int nextDirection = deltaPx > 0 ? 1 : -1;
            if (this.scope != scope || this.target != target || this.percent != percent
                    || this.direction != nextDirection) {
                pending = 0f;
                this.scope = scope;
                this.target = target;
                this.percent = percent;
                this.direction = nextDirection;
            }
            pending += deltaPx;
            if (pending > MAX_PENDING_PX) pending = MAX_PENDING_PX;
            if (pending < -MAX_PENDING_PX) pending = -MAX_PENDING_PX;
            return hasPending();
        }

        /** 本帧应滚动的像素（带方向）；返回 0 表示没有待滚量。 */
        public int nextStep() {
            if (!hasPending() || direction == 0) return 0;
            int magnitude = Math.round(Math.abs(pending) * FOLLOW);
            if (magnitude < 1) magnitude = 1;
            if (magnitude > Math.abs(pending)) magnitude = (int) Math.abs(pending);
            return direction * magnitude;
        }

        /** 扣减本帧已滚动量；余量不足 1 像素时归零。方向不符视为异常并清空。 */
        public void consume(int applied) {
            if (applied == 0 || Integer.signum(applied) != direction) {
                pending = 0f;
                return;
            }
            pending -= applied;
            if (Math.abs(pending) < 1f) pending = 0f;
        }
    }

    /**
     * 轴值是否像「离散整格」输入：物理分度表圈每格一个整数事件（±1、±2…），
     * 数字表冠多为小数连续流（如 0.1 / 0.25）。仅这类输入值得做逐帧平滑。
     */
    public static boolean isDiscreteDetentAxis(float axis) {
        float abs = Math.abs(axis);
        return abs >= 0.5f && Math.abs(abs - Math.round(abs)) <= 0.05f;
    }

    /**
     * 事件是否适合逐帧平滑：仅「真实输入设备 + 标准 ROTARY 源 + 离散整格轴值」走平滑
     * （如 Galaxy Watch Classic 物理表圈）；数字表冠连续小数流、鼠标式回报、合成/注入事件
     * （无 InputDevice）都保持一次性即时滚动，避免影响其他品牌原有手感与确定性测试断言。
     */
    public static boolean shouldFrameSmooth(MotionEvent ev) {
        return ev != null
                && ev.getDevice() != null
                && ev.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
                && isDiscreteDetentAxis(rotaryAxisValue(ev));
    }

    /**
     * 平滑帧用：目标容器是否还能沿 direction 继续滚（含 EditText 自身滚动）。
     * 与 {@link #canScroll} 的区别是支持多行输入框作为目标。
     */
    public static boolean canScrollForCrown(View v, int direction) {
        if (v instanceof EditText) {
            if (v.getVisibility() != View.VISIBLE || v.getWidth() <= 0 || v.getHeight() <= 0) {
                return false;
            }
            int offset = v.getScrollY();
            if (direction < 0) return offset > 0;
            return offset < editorScrollMax((EditText) v);
        }
        return canScroll(v, direction);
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

    /** 普通竖向滚动使用系统滚动因子；播放器档位独立保留表冠原始刻度。 */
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
        if (state == null || state.length == 0 || axis == 0f
                || Float.isNaN(axis) || Float.isInfinite(axis)) return 0;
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
        if (focused instanceof EditText) return null; // Non-editor callers keep the original focus rule.
        for (View v = focused; v != null && v != root; v = v.getParent() instanceof View
                ? (View) v.getParent() : null) {
            if (canScroll(v, direction)) return v;
        }

        // 2) 焦点不在滚动容器里：整棵树找第一个可继续滚的容器
        return findFirstScrollable(root, direction);
    }

    /**
     * For a focused multiline editor, scroll only the editor or its own ancestors inside
     * the activity's scope. Never move an unrelated list while the user is editing.
     */
    public static View findEditorScrollTarget(View root, EditText editor, int direction) {
        if (root == null || editor == null || direction == 0) return null;
        int offset = editor.getScrollY();
        if (editor.getWidth() > 0 && editor.getHeight() > 0
                && (direction < 0 ? offset > 0 : offset < editorScrollMax(editor))) {
            return editor;
        }
        for (View v = editor; v != root && v.getParent() instanceof View; ) {
            v = (View) v.getParent();
            if (canScroll(v, direction)) return v;
        }
        return null;
    }

    private static int editorScrollMax(EditText editor) {
        Layout layout = editor.getLayout();
        if (layout == null) return 0;
        int available = editor.getHeight() - editor.getTotalPaddingTop() - editor.getTotalPaddingBottom();
        return Math.max(0, layout.getHeight() - Math.max(0, available));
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
        } else if (target instanceof EditText) {
            EditText editor = (EditText) target;
            long next = (long) editor.getScrollY() + dy;
            int bounded = (int) Math.max(0, Math.min(editorScrollMax(editor), next));
            editor.scrollTo(editor.getScrollX(), bounded);
        }
    }
}
