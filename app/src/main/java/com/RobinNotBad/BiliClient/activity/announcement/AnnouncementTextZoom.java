package com.RobinNotBad.BiliClient.activity.announcement;

import android.util.TypedValue;
import android.view.MotionEvent;
import android.widget.TextView;

/**
 * Q100 (@qqcumber100), Re-BiliTerminal #264. 公告正文的页面内缩放：双指捏合，或点「缩小文字 / 放大文字」按钮。
 *
 * <p>直接改 TextView 的字号而不是整块 View 的 scaleX/scaleY：后者会把文字放大成模糊的位图
 * 并让滚动高度错乱，改字号能正常重排、保持清晰，滚动区域也跟着更新。
 * 以进入页面时的字号为基准，允许 0.7~2.5 倍，缩小也能在一屏里看到更多公告内容。
 *
 * <p>这里自己按两指间距算缩放比例，而不是用系统的 ScaleGestureDetector：
 * 后者有约 27mm 的最小缩放跨度，手表屏幕本身才 3cm 多，两指根本张不到那个距离，
 * 在手表上等于捏合没反应。
 */
public final class AnnouncementTextZoom {
    public static final float MIN_SCALE = 0.7f;
    public static final float MAX_SCALE = 2.5f;
    /** 点按钮时每次调整的倍数。 */
    public static final float STEP = 0.1f;

    private final TextView target;
    private final float baseSizePx;
    private float scale = 1f;
    /** 当前触摸流是否正在被缩放接管：从第二指落下一直吃到全部手指抬起。 */
    private boolean consuming;
    /** 上一次两指间距；0 表示还没记录基准。 */
    private float lastSpan;

    public AnnouncementTextZoom(final TextView target) {
        this.target = target;
        this.baseSizePx = target == null ? 0f : target.getTextSize();
    }

    /**
     * 处理触摸事件。
     *
     * <p>只有两指按下/移动/抬起属于缩放，返回 true 由页面吞掉；
     * 单指点击、长按、滑动一律返回 false，交由页面照常处理（按钮可点、列表可滑）。
     */
    public boolean onTouchEvent(MotionEvent event) {
        if (target == null || event == null) return false;
        final int action = event.getActionMasked();
        final int count = event.getPointerCount();
        if (action == MotionEvent.ACTION_DOWN) {
            lastSpan = 0f;
            consuming = false;
            return false;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN && count >= 2) {
            lastSpan = span(event);
            consuming = true;
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (count >= 2) {
                float span = span(event);
                if (lastSpan > 0f && span > 0f) {
                    setScale(scale * (span / lastSpan));
                }
                lastSpan = span;
                consuming = true;
                return true;
            }
            return consuming;
        }
        if (action == MotionEvent.ACTION_POINTER_UP) {
            lastSpan = 0f;
            return consuming;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            lastSpan = 0f;
            if (consuming) {
                consuming = false;
                return true;
            }
            return false;
        }
        return consuming;
    }

    private static float span(MotionEvent event) {
        if (event.getPointerCount() < 2) return 0f;
        return (float) Math.hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1));
    }

    /** 当前缩放倍数（1 为原始字号）。 */
    public float scale() {
        return scale;
    }

    /** 是否正在缩放（或已接管本次触摸流直到抬指）。 */
    public boolean isConsuming() {
        return consuming;
    }

    /** 放大一档（点按钮）：取整到 1% 避免浮点累加误差卡在边界前。 */
    public void zoomIn() {
        setScale(Math.round((scale + STEP) * 100f) / 100f);
    }

    /** 缩小一档（点按钮）。 */
    public void zoomOut() {
        setScale(Math.round((scale - STEP) * 100f) / 100f);
    }

    /** 恢复原始字号。 */
    public void reset() {
        setScale(1f);
    }

    /** 设置缩放倍数并夹到允许范围；未变化时不重排。 */
    public void setScale(float value) {
        float next = clamp(value);
        if (Math.abs(next - scale) < 0.0001f) return;
        scale = next;
        apply();
    }

    /** 把任意倍数夹取到允许范围。 */
    public static float clamp(float value) {
        if (Float.isNaN(value)) return 1f;
        if (value < MIN_SCALE) return MIN_SCALE;
        if (value > MAX_SCALE) return MAX_SCALE;
        return value;
    }

    private void apply() {
        if (target == null) return;
        target.setTextSize(TypedValue.COMPLEX_UNIT_PX, baseSizePx * scale);
    }
}
