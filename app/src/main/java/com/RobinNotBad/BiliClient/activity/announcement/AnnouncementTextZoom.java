package com.RobinNotBad.BiliClient.activity.announcement;

import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.TextView;

/**
 * 公告正文的双指缩放（页面内缩放）。
 *
 * <p>直接改 TextView 的字号而不是整块 View 的 scaleX/scaleY：后者会把文字放大成模糊的位图
 * 并让滚动高度错乱，改字号能正常重排、保持清晰，滚动区域也跟着更新。
 * 以进入页面时的字号为基准，允许 0.7~2.5 倍，缩小也能在一屏里看到更多公告内容。
 */
public final class AnnouncementTextZoom {
    public static final float MIN_SCALE = 0.7f;
    public static final float MAX_SCALE = 2.5f;

    private final TextView target;
    private final float baseSizePx;
    private final ScaleGestureDetector detector;
    private float scale = 1f;

    public AnnouncementTextZoom(final TextView target) {
        this.target = target;
        this.baseSizePx = target == null ? 0f : target.getTextSize();
        this.detector = target == null ? null : new ScaleGestureDetector(target.getContext(),
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(ScaleGestureDetector detector) {
                        float next = clamp(scale * detector.getScaleFactor());
                        if (next != scale) {
                            scale = next;
                            apply();
                        }
                        return true;
                    }
                });
    }

    /** 把触摸事件交给缩放手势识别；只有真正处于缩放中才返回 true（其余事件照常下发给页面）。 */
    public boolean onTouchEvent(MotionEvent event) {
        return detector != null && event != null && detector.onTouchEvent(event);
    }

    /** 当前缩放倍数（1 为原始字号）。 */
    public float scale() {
        return scale;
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
